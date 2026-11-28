package com.mlevngr.inknote

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mlevngr.inknote.assets.AssetIntents
import com.mlevngr.inknote.library.NoteLibrary
import com.mlevngr.inknote.library.NoteLibrary.FolderLocation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Entry point for "Share → Mote" from other apps. The user picks a new or recent note; the
 * editor then copies the shared files into it (with the sender's read grant forwarded) and
 * appends any shared text.
 */
class ShareReceiverActivity : AppCompatActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val share = readShare(intent)
        if (share == null) {
            Toast.makeText(this, R.string.share_nothing, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        // Recreation (rotation) would show a second dialog; the first one is already gone.
        if (savedInstanceState != null) {
            finish()
            return
        }
        io.execute {
            val library = NoteLibrary(this)
            val notes = runCatching { recentNotes(library) }.getOrDefault(emptyList())
            main.post { if (!isFinishing && !isDestroyed) showPicker(library, share, notes) }
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun showPicker(library: NoteLibrary, share: SharedContent, notes: List<NoteTarget>) {
        val labels = listOf(getString(R.string.share_new_note)) + notes.map(NoteTarget::label)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.share_to_mote)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) createNoteAndOpen(library, share)
                else openEditor(notes[which - 1].location, notes[which - 1].name, share)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { if (!isChangingConfigurations) finish() }
            .show()
    }

    private fun createNoteAndOpen(library: NoteLibrary, share: SharedContent) {
        runCatching { library.createNote(FolderLocation.Root, newNoteName(share)) }
            .onSuccess { openEditor(FolderLocation.Root, it.name, share) }
            .onFailure {
                Toast.makeText(
                    this,
                    getString(R.string.share_failed, it.message ?: getString(R.string.unknown_error)),
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    private fun openEditor(location: FolderLocation, noteName: String, share: SharedContent) {
        val editor = EditorActivity.intent(this, location, noteName)
            .putParcelableArrayListExtra(EditorActivity.EXTRA_IMPORT_URIS, ArrayList(share.uris))
            .putExtra(EditorActivity.EXTRA_SHARED_TEXT, share.text)
        if (share.uris.isNotEmpty()) {
            // Forward the sender's temporary read grant to the editor that does the copying.
            editor.clipData = ClipData.newRawUri(null, share.uris.first()).apply {
                share.uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            editor.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(editor)
    }

    private fun newNoteName(share: SharedContent): String {
        share.subject?.lineSequence()?.firstOrNull()?.trim()?.takeIf(String::isNotEmpty)
            ?.let { return it.take(MAX_NAME_LENGTH) }
        share.uris.firstOrNull()?.let(::displayName)?.substringBeforeLast('.')?.trim()
            ?.takeIf(String::isNotEmpty)?.let { return it.take(MAX_NAME_LENGTH) }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.getDefault()).format(Date())
        return getString(R.string.share_note_name, stamp)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    private fun recentNotes(library: NoteLibrary): List<NoteTarget> =
        (listOf(FolderLocation.Root) + library.listFolderLocations())
            .flatMap { location ->
                runCatching { library.list(location) }.getOrDefault(emptyList())
                    .filter { it.type == NoteLibrary.EntryType.Note }
                    .map { NoteTarget(location, it.name, it.modifiedAt) }
            }
            .sortedByDescending(NoteTarget::modifiedAt)
            .take(MAX_LISTED_NOTES)

    private data class NoteTarget(val location: FolderLocation, val name: String, val modifiedAt: Long) {
        val label: String get() =
            if (location.names.isEmpty()) name else "${location.displayPath} / $name"
    }

    private data class SharedContent(val uris: List<Uri>, val text: String?, val subject: String?)

    private fun readShare(intent: Intent?): SharedContent? {
        intent ?: return null
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            )
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    .orEmpty().filterNotNull()
            else -> return null
        }
            // file:// shares could name Mote's own private files; only accept content URIs from
            // other apps, never Mote's own FileProvider.
            .filter { it.scheme == "content" && it.authority != AssetIntents.authority(this) }
            .distinct()
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf(String::isNotBlank)
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf(String::isNotBlank)
        if (uris.isEmpty() && text == null) return null
        return SharedContent(uris, text, subject)
    }

    private companion object {
        const val MAX_LISTED_NOTES = 100
        const val MAX_NAME_LENGTH = 60
    }
}

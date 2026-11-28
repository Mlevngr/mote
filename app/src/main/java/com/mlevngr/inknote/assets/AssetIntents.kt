package com.mlevngr.inknote.assets

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/** Opens or shares a note's private asset through a read-only, per-request content URI. */
object AssetIntents {
    fun authority(context: Context): String = "${context.packageName}.files"

    fun uriFor(context: Context, file: File, label: String): Uri =
        FileProvider.getUriForFile(context, authority(context), file, displayName(label, file.name))

    /** @return false when no installed app can open this file type. */
    fun open(context: Context, file: File, label: String): Boolean {
        val uri = uriFor(context, file, label)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun share(context: Context, file: File, label: String) {
        val uri = uriFor(context, file, label)
        val intent = Intent(Intent.ACTION_SEND)
            .setType(mimeType(file))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // ClipData lets the share sheet preview the file and carries the grant on Android 10+.
        intent.clipData = ClipData.newUri(context.contentResolver, label, uri)
        context.startActivity(Intent.createChooser(intent, null))
    }

    fun mimeType(file: File): String {
        val extension = file.extension.lowercase()
        if (extension == "pdf") return "application/pdf"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: "application/octet-stream"
    }

    /**
     * Assets are stored as `<uuid>.<ext>`; other apps should see the name the user knows,
     * keeping the real extension so they can recognise the type.
     */
    internal fun displayName(label: String, storedName: String): String {
        val extension = storedName.substringAfterLast('.', "").lowercase()
        val cleaned = label
            .map { if (it == '/' || it == '\\' || it < ' ') '_' else it }
            .joinToString("")
            .trim()
            .trim('.')
            .take(MAX_NAME_LENGTH)
            .ifBlank { return storedName }
        if (extension.isEmpty() || cleaned.lowercase().endsWith(".$extension")) return cleaned
        return "$cleaned.$extension"
    }

    private const val MAX_NAME_LENGTH = 120
}

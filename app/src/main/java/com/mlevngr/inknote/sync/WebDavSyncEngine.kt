package com.mlevngr.inknote.sync

import com.mlevngr.inknote.storage.VaultOperationLock
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Raised before any file is touched when a sync would delete a large share of the library.
 * This usually means the other side was wiped, unmounted or replaced, not that the user
 * deleted most notes; callers must ask the user before retrying with `allowMassDeletion`.
 */
class SyncMassDeletionException(
    val localDeletions: Int,
    val remoteDeletions: Int,
    val trackedFiles: Int
) : IllegalStateException(
    buildString {
        append("同步已暂停：")
        if (localDeletions > 0) append("本次将删除本机 $localDeletions 个文件")
        if (localDeletions > 0 && remoteDeletions > 0) append("，")
        if (remoteDeletions > 0) append("本次将删除远端 $remoteDeletions 个文件")
        append("（共 $trackedFiles 个已同步文件）。为防止误删，请在同步设置页手动同步并确认。")
    }
)

class WebDavSyncEngine(
    private val root: File,
    private val state: WebDavSyncState,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val conflictNotes = mutableMapOf<String, File>()
    private val hashes = mutableMapOf<String, String>()

    fun sync(
        transport: WebDavRemote,
        identity: String,
        allowMassDeletion: Boolean = false
    ): WebDavSyncReport = VaultOperationLock.withLock {
        syncUnlocked(transport, identity, allowMassDeletion)
    }

    private fun syncUnlocked(
        transport: WebDavRemote,
        identity: String,
        allowMassDeletion: Boolean
    ): WebDavSyncReport {
        root.mkdirs()
        conflictNotes.clear()
        hashes.clear()
        ensureFolderMarkers()
        transport.ensureRoot()
        val remote = transport.listFiles().associateBy(RemoteFile::path)
        val local = localFiles()
        val previous = state.load(identity)
        if (!allowMassDeletion) guardAgainstMassDeletion(local, remote, previous)

        // Records are updated per file and flushed periodically, so an interrupted sync
        // resumes from what actually happened instead of re-judging finished files.
        val records = previous.toMutableMap()
        var pendingFlush = 0
        fun record(path: String, value: WebDavSyncRecord?) {
            if (value == null) records.remove(path) else records[path] = value
            if (++pendingFlush >= FLUSH_INTERVAL) {
                state.save(identity, records)
                pendingFlush = 0
            }
        }

        var uploaded = 0
        var downloaded = 0
        var deletedLocal = 0
        var deletedRemote = 0
        var conflicts = 0
        var deferred = 0

        try {
            (local.keys + remote.keys + previous.keys).toSortedSet().forEach { path ->
                val localFile = local[path]
                val remoteFile = remote[path]
                val previousRecord = previous[path]
                try {
                    when {
                        localFile != null && remoteFile != null -> {
                            val localHash = hash(path, localFile)
                            val localChanged = previousRecord != null && previousRecord.localHash != localHash
                            val remoteChanged = previousRecord != null &&
                                previousRecord.remoteVersion != remoteFile.version
                            when {
                                previousRecord == null || (localChanged && remoteChanged) -> {
                                    val remoteCopy = downloadTemporary(transport, path)
                                    if (sha256(remoteCopy) == localHash) {
                                        remoteCopy.delete()
                                        record(path, WebDavSyncRecord(localHash, remoteFile.version))
                                    } else {
                                        preserveConflict(path, remoteCopy)
                                        conflicts++
                                        val uploadedFile = transport.upload(
                                            path, localFile, RemoteExpectation.Matches(remoteFile.version)
                                        )
                                        uploaded++
                                        record(path, WebDavSyncRecord(localHash, uploadedFile.version))
                                    }
                                }
                                remoteChanged -> {
                                    transport.download(path, localFile)
                                    hashes.remove(path)
                                    downloaded++
                                    record(path, WebDavSyncRecord(sha256(localFile), remoteFile.version))
                                }
                                localChanged -> {
                                    val uploadedFile = transport.upload(
                                        path, localFile, RemoteExpectation.Matches(remoteFile.version)
                                    )
                                    uploaded++
                                    record(path, WebDavSyncRecord(localHash, uploadedFile.version))
                                }
                                else -> Unit
                            }
                        }
                        localFile != null && previousRecord != null -> {
                            val localHash = hash(path, localFile)
                            if (localHash == previousRecord.localHash) {
                                if (localFile.delete()) {
                                    deletedLocal++
                                    pruneEmptyParents(localFile.parentFile)
                                }
                                record(path, null)
                            } else {
                                val uploadedFile = transport.upload(path, localFile, RemoteExpectation.Absent)
                                uploaded++
                                conflicts++
                                record(path, WebDavSyncRecord(localHash, uploadedFile.version))
                            }
                        }
                        localFile != null -> {
                            val localHash = hash(path, localFile)
                            val uploadedFile = transport.upload(path, localFile, RemoteExpectation.Absent)
                            uploaded++
                            record(path, WebDavSyncRecord(localHash, uploadedFile.version))
                        }
                        remoteFile != null && previousRecord != null -> {
                            if (remoteFile.version != previousRecord.remoteVersion) {
                                preserveConflict(path, downloadTemporary(transport, path))
                                conflicts++
                            }
                            transport.delete(path, RemoteExpectation.Matches(remoteFile.version))
                            deletedRemote++
                            record(path, null)
                        }
                        remoteFile != null -> {
                            val destination = SyncPathPolicy.resolve(root, path)
                            transport.download(path, destination)
                            downloaded++
                            record(path, WebDavSyncRecord(sha256(destination), remoteFile.version))
                        }
                        else -> record(path, null)
                    }
                } catch (_: RemoteChangedException) {
                    // The remote file changed after it was listed. Keep the previous record so
                    // the next sync compares both sides again instead of overwriting it.
                    deferred++
                }
            }
            localFiles()
                .filterKeys { it !in local && it !in records }
                .forEach { (path, file) ->
                    try {
                        val uploadedFile = transport.upload(path, file, RemoteExpectation.Absent)
                        uploaded++
                        record(path, WebDavSyncRecord(sha256(file), uploadedFile.version))
                    } catch (_: RemoteChangedException) {
                        deferred++
                    }
                }
        } finally {
            state.save(identity, records)
        }
        return WebDavSyncReport(
            transport.endpoint,
            uploaded,
            downloaded,
            deletedLocal,
            deletedRemote,
            conflicts,
            deferred
        )
    }

    private fun guardAgainstMassDeletion(
        local: Map<String, File>,
        remote: Map<String, RemoteFile>,
        previous: Map<String, WebDavSyncRecord>
    ) {
        val tracked = previous.keys.count(::countsTowardsMassDeletion)
        if (tracked == 0) return
        var localDeletions = 0
        var remoteDeletions = 0
        previous.forEach { (path, record) ->
            if (!countsTowardsMassDeletion(path)) return@forEach
            val localFile = local[path]
            val remoteFile = remote[path]
            if (localFile != null && remoteFile == null && hash(path, localFile) == record.localHash) {
                localDeletions++
            }
            if (localFile == null && remoteFile != null && remoteFile.version == record.remoteVersion) {
                remoteDeletions++
            }
        }
        if (isMassDeletion(localDeletions, tracked) || isMassDeletion(remoteDeletions, tracked)) {
            throw SyncMassDeletionException(localDeletions, remoteDeletions, tracked)
        }
    }

    private fun isMassDeletion(deletions: Int, tracked: Int): Boolean =
        deletions >= MASS_DELETION_MIN_FILES && deletions * 2 >= tracked

    /** Emptying the trash or removing folder markers is routine and must not trip the guard. */
    private fun countsTowardsMassDeletion(path: String): Boolean =
        !path.startsWith("$TRASH_DIRECTORY/") && path.substringAfterLast('/') != FOLDER_MARKER

    private fun hash(path: String, file: File): String = hashes.getOrPut(path) { sha256(file) }

    private fun localFiles(): Map<String, File> = root.walkTopDown()
        .filter(File::isFile)
        .filterNot { isTemporary(it.name) }
        .associateBy { it.relativeTo(root).invariantSeparatorsPath }

    private fun ensureFolderMarkers() {
        root.walkTopDown()
            .filter(File::isDirectory)
            .filter { it != root && isLibraryFolder(it) }
            .forEach { folder ->
                File(folder, FOLDER_MARKER).apply {
                    if (!exists()) writeText("")
                }
            }
    }

    private fun isLibraryFolder(directory: File): Boolean {
        var current: File? = directory
        while (current != null && current != root) {
            if (current.name.startsWith('.') || File(current, NOTE_FILE).isFile) return false
            current = current.parentFile
        }
        return current == root
    }

    private fun downloadTemporary(transport: WebDavRemote, path: String): File {
        val staging = File(root.parentFile, SYNC_STAGING).apply { mkdirs() }
        val temporary = File.createTempFile("remote-", ".tmp", staging)
        transport.download(path, temporary)
        return temporary
    }

    private fun preserveConflict(path: String, remoteCopy: File) {
        val segments = SyncPathPolicy.normalize(path).split('/')
        val noteIndex = segments.indexOfFirst { it.endsWith(NOTE_SUFFIX) }
        val destination = if (noteIndex >= 0) {
            val notePath = segments.take(noteIndex + 1).joinToString("/")
            val originalNote = File(root, notePath.replace('/', File.separatorChar))
            val conflictNote = conflictNotes.getOrPut(notePath) {
                uniqueConflict(
                    File(root, segments.take(noteIndex).joinToString(File.separator)),
                    originalNote.name.removeSuffix(NOTE_SUFFIX),
                    NOTE_SUFFIX
                ).also { conflict ->
                    if (originalNote.isDirectory) originalNote.copyRecursively(conflict, overwrite = false)
                }
            }
            File(conflictNote, segments.drop(noteIndex + 1).joinToString(File.separator))
        } else {
            val original = SyncPathPolicy.resolve(root, path)
            uniqueConflict(requireNotNull(original.parentFile), original.nameWithoutExtension,
                original.extension.takeIf(String::isNotEmpty)?.let { ".$it" }.orEmpty())
        }
        destination.parentFile?.mkdirs()
        remoteCopy.copyTo(destination, overwrite = true)
        remoteCopy.delete()
    }

    private fun uniqueConflict(parent: File, baseName: String, suffix: String): File {
        parent.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(now()))
        var candidate = File(parent, "$baseName (同步冲突 $stamp)$suffix")
        var counter = 2
        while (candidate.exists()) {
            candidate = File(parent, "$baseName (同步冲突 $stamp-$counter)$suffix")
            counter++
        }
        return candidate
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun pruneEmptyParents(start: File?) {
        var directory = start
        while (directory != null && directory != root && directory.list().isNullOrEmpty()) {
            if (!directory.delete()) return
            directory = directory.parentFile
        }
    }

    internal companion object {
        private const val SYNC_STAGING = ".webdav-staging"
        private const val NOTE_SUFFIX = ".note"
        private const val NOTE_FILE = "note.md"
        private const val FOLDER_MARKER = ".mote-folder"
        private const val TRASH_DIRECTORY = ".trash"
        private const val FLUSH_INTERVAL = 20
        private const val MASS_DELETION_MIN_FILES = 5

        /** AtomicFileWriter leaves `<name>.tmp-<random>.part` behind if the process dies mid-write. */
        // Android's File.createTempFile uses a signed random int, so allow a leading '-'.
        private val ATOMIC_WRITER_PART = Regex(".+\\.tmp--?\\d+\\.part")

        fun isTemporary(name: String): Boolean =
            name.endsWith(".tmp") || ATOMIC_WRITER_PART.matches(name)
    }
}

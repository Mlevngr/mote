package com.mlevngr.inknote.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WebDavSyncEngineTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun uploadsLocalOnlyFilesAndPersistsTheirVersion() {
        val fixture = fixture()
        fixture.local("Ideas.note/note.md", "local")

        val report = fixture.sync()

        assertEquals("local", fixture.remote.text("Ideas.note/note.md"))
        assertEquals(1, report.uploaded)
        assertTrue(fixture.records().containsKey("Ideas.note/note.md"))
    }

    @Test fun initialSharedFolderMigrationKeepsMarkdownAssetsAndFolderMetadataTogether() {
        val fixture = fixture()
        fixture.local("Work.folder/.mote-folder-color", "purple")
        fixture.local("Work.folder/Plan.note/note.md", "![photo](assets/photo.jpg)")
        fixture.local("Work.folder/Plan.note/assets/photo.jpg", "image bytes")

        val report = fixture.sync()

        assertEquals("purple", fixture.remote.text("Work.folder/.mote-folder-color"))
        assertEquals(
            "![photo](assets/photo.jpg)",
            fixture.remote.text("Work.folder/Plan.note/note.md")
        )
        assertEquals("image bytes", fixture.remote.text("Work.folder/Plan.note/assets/photo.jpg"))
        assertEquals(4, report.uploaded)
    }

    @Test fun preservesEmptyFoldersWithAnInternalMarkerFile() {
        val fixture = fixture()
        File(fixture.root, "Empty.folder").mkdirs()

        fixture.sync()

        assertEquals("", fixture.remote.text("Empty.folder/.mote-folder"))
    }

    @Test fun downloadsRemoteOnlyFilesWithoutTrustingRemotePaths() {
        val fixture = fixture()
        fixture.remote.put("Inbox.note/note.md", "remote")

        val report = fixture.sync()

        assertEquals("remote", fixture.file("Inbox.note/note.md").readText())
        assertEquals(1, report.downloaded)
    }

    @Test fun downloadsRemoteChangesAndUploadsLocalChanges() {
        val fixture = fixture()
        fixture.local("A.note/note.md", "one")
        fixture.local("B.note/note.md", "one")
        fixture.sync()
        fixture.remote.put("A.note/note.md", "remote two")
        fixture.local("B.note/note.md", "local two")

        val report = fixture.sync()

        assertEquals("remote two", fixture.file("A.note/note.md").readText())
        assertEquals("local two", fixture.remote.text("B.note/note.md"))
        assertEquals(1, report.downloaded)
        assertEquals(1, report.uploaded)
    }

    @Test fun concurrentChangesCreateConflictCopyAndKeepLocalAtOriginalPath() {
        val fixture = fixture(now = 1_700_000_000_000L)
        fixture.local("Ideas.note/note.md", "base")
        fixture.sync()
        fixture.local("Ideas.note/note.md", "local edit")
        fixture.remote.put("Ideas.note/note.md", "remote edit")

        val report = fixture.sync()

        assertEquals("local edit", fixture.remote.text("Ideas.note/note.md"))
        val conflict = fixture.root.listFiles().orEmpty().single { "同步冲突" in it.name }
        assertEquals("remote edit", File(conflict, "note.md").readText())
        assertEquals("remote edit", fixture.remote.text("${conflict.name}/note.md"))
        assertEquals(1, report.conflicts)
    }

    @Test fun localDeletionRemovesPreviouslySynchronizedRemoteFile() {
        val fixture = fixture()
        fixture.local("Old.note/note.md", "old")
        fixture.sync()
        fixture.file("Old.note/note.md").delete()

        val report = fixture.sync()

        assertFalse(fixture.remote.contains("Old.note/note.md"))
        assertEquals(1, report.deletedRemote)
    }

    @Test fun remoteDeletionRemovesAnUnchangedLocalFileInsteadOfResurrectingIt() {
        val fixture = fixture()
        fixture.local("Old.note/note.md", "old")
        fixture.sync()
        fixture.remote.delete("Old.note/note.md")

        val report = fixture.sync()

        assertFalse(fixture.file("Old.note/note.md").exists())
        assertFalse(fixture.file("Old.note").exists())
        assertEquals(1, report.deletedLocal)
    }

    @Test fun remoteDeletionAndLocalEditKeepsTheEditAndReportsAConflict() {
        val fixture = fixture()
        fixture.local("Draft.note/note.md", "base")
        fixture.sync()
        fixture.remote.delete("Draft.note/note.md")
        fixture.local("Draft.note/note.md", "keep me")

        val report = fixture.sync()

        assertEquals("keep me", fixture.remote.text("Draft.note/note.md"))
        assertEquals(1, report.conflicts)
    }

    @Test fun localDeletionAndRemoteEditPreservesTheRemoteEditAsAConflictCopy() {
        val fixture = fixture(now = 1_700_000_000_000L)
        fixture.local("Draft.note/note.md", "base")
        fixture.sync()
        fixture.file("Draft.note/note.md").delete()
        fixture.remote.put("Draft.note/note.md", "remote edit")

        val report = fixture.sync()

        val conflict = fixture.root.listFiles().orEmpty().single { "同步冲突" in it.name }
        assertEquals("remote edit", File(conflict, "note.md").readText())
        assertFalse(fixture.remote.contains("Draft.note/note.md"))
        assertEquals(1, report.conflicts)
    }

    @Test fun multipleConflictingFilesInOneNoteShareOneConflictCopy() {
        val fixture = fixture(now = 1_700_000_000_000L)
        fixture.local("Draft.note/note.md", "base")
        fixture.local("Draft.note/assets/photo.txt", "base asset")
        fixture.sync()
        fixture.local("Draft.note/note.md", "local text")
        fixture.local("Draft.note/assets/photo.txt", "local asset")
        fixture.remote.put("Draft.note/note.md", "remote text")
        fixture.remote.put("Draft.note/assets/photo.txt", "remote asset")

        fixture.sync()

        val conflicts = fixture.root.listFiles().orEmpty().filter { "同步冲突" in it.name }
        assertEquals(1, conflicts.size)
        assertEquals("remote text", File(conflicts.single(), "note.md").readText())
        assertEquals("remote asset", File(conflicts.single(), "assets/photo.txt").readText())
    }

    @Test fun remoteWipeIsRefusedBeforeAnyLocalFileIsDeleted() {
        val fixture = fixture()
        repeat(6) { fixture.local("N$it.note/note.md", "note $it") }
        fixture.sync()
        fixture.remote.clear()

        val error = assertThrows(SyncMassDeletionException::class.java) { fixture.sync() }

        assertEquals(6, error.localDeletions)
        repeat(6) { assertEquals("note $it", fixture.file("N$it.note/note.md").readText()) }
        assertEquals(6, fixture.records().size)
    }

    @Test fun confirmedMassDeletionProceeds() {
        val fixture = fixture()
        repeat(6) { fixture.local("N$it.note/note.md", "note $it") }
        fixture.sync()
        fixture.remote.clear()

        val report = fixture.sync(allowMassDeletion = true)

        assertEquals(6, report.deletedLocal)
        assertFalse(fixture.file("N0.note").exists())
    }

    @Test fun localWipeIsRefusedBeforeAnyRemoteFileIsDeleted() {
        val fixture = fixture()
        repeat(6) { fixture.local("N$it.note/note.md", "note $it") }
        fixture.sync()
        fixture.root.listFiles().orEmpty().forEach { it.deleteRecursively() }

        val error = assertThrows(SyncMassDeletionException::class.java) { fixture.sync() }

        assertEquals(6, error.remoteDeletions)
        repeat(6) { assertTrue(fixture.remote.contains("N$it.note/note.md")) }
    }

    @Test fun deletingAFewNotesOrEmptyingTheTrashDoesNotTripTheGuard() {
        val fixture = fixture()
        repeat(6) { fixture.local("N$it.note/note.md", "note $it") }
        repeat(10) { fixture.local(".trash/t$it.trash/payload/note.md", "old $it") }
        fixture.sync()
        fixture.remote.delete("N0.note/note.md")
        repeat(10) { fixture.remote.delete(".trash/t$it.trash/payload/note.md") }

        val report = fixture.sync()

        assertEquals(11, report.deletedLocal)
    }

    @Test fun interruptedSyncKeepsProgressAndDoesNotCreateFalseConflicts() {
        val fixture = fixture()
        fixture.local("A.note/note.md", "a1")
        fixture.local("B.note/note.md", "b1")
        fixture.sync()
        fixture.local("A.note/note.md", "a2")
        fixture.local("B.note/note.md", "b2")
        fixture.remote.failUploadsOf = "B.note/note.md"

        assertThrows(java.io.IOException::class.java) { fixture.sync() }
        fixture.remote.failUploadsOf = null
        val report = fixture.sync()

        assertEquals(0, report.conflicts)
        assertEquals(1, report.uploaded)
        assertEquals("a2", fixture.remote.text("A.note/note.md"))
        assertEquals("b2", fixture.remote.text("B.note/note.md"))
        assertTrue(fixture.root.listFiles().orEmpty().none { "同步冲突" in it.name })
    }

    @Test fun identicalEditsOnBothSidesAreNotAConflict() {
        val fixture = fixture()
        fixture.local("A.note/note.md", "base")
        fixture.sync()
        fixture.local("A.note/note.md", "same edit")
        fixture.remote.put("A.note/note.md", "same edit")

        val report = fixture.sync()

        assertEquals(0, report.conflicts)
        assertEquals(0, report.uploaded)
        assertTrue(fixture.root.listFiles().orEmpty().none { "同步冲突" in it.name })
    }

    @Test fun leftoverAtomicWriterPartFilesAreNotUploaded() {
        val fixture = fixture()
        fixture.local("A.note/note.md", "a")
        fixture.local("A.note/note.md.tmp-123456.part", "half written")
        fixture.local("A.note/note.md.tmp--98765.part", "half written")
        fixture.local("A.note/assets/archive.part", "real attachment")

        fixture.sync()

        assertFalse(fixture.remote.contains("A.note/note.md.tmp-123456.part"))
        assertFalse(fixture.remote.contains("A.note/note.md.tmp--98765.part"))
        assertTrue(fixture.remote.contains("A.note/assets/archive.part"))
    }

    @Test fun remoteEditDuringSyncIsNotOverwrittenAndIsResolvedNextTime() {
        val fixture = fixture(now = 1_700_000_000_000L)
        fixture.local("A.note/note.md", "base")
        fixture.sync()
        fixture.local("A.note/note.md", "local edit")
        fixture.remote.beforeWrite = { path ->
            if (path == "A.note/note.md") fixture.remote.put(path, "remote edit during sync")
            fixture.remote.beforeWrite = null
        }

        val first = fixture.sync()

        assertEquals(1, first.deferred)
        assertEquals("remote edit during sync", fixture.remote.text("A.note/note.md"))
        val second = fixture.sync()
        assertEquals(1, second.conflicts)
        assertEquals("local edit", fixture.remote.text("A.note/note.md"))
        val conflict = fixture.root.listFiles().orEmpty().single { "同步冲突" in it.name }
        assertEquals("remote edit during sync", File(conflict, "note.md").readText())
    }

    @Test fun strongEtagDetectionIgnoresWeakAndFallbackVersions() {
        assertTrue(WebDavTransport.isStrongEtag("\"abc\""))
        assertFalse(WebDavTransport.isStrongEtag("W/\"abc\""))
        assertFalse(WebDavTransport.isStrongEtag("1700000000:42"))
    }

    private fun fixture(now: Long = 1L): Fixture {
        val root = temporaryFolder.newFolder("notes-${System.nanoTime()}")
        val state = WebDavSyncState(File(root.parentFile, "state-${System.nanoTime()}.properties"))
        return Fixture(root, state, FakeRemote(), now)
    }

    private class Fixture(
        val root: File,
        private val state: WebDavSyncState,
        val remote: FakeRemote,
        private val now: Long
    ) {
        private val identity = "http://nas/\n\nuser\nMote"
        private val engine = WebDavSyncEngine(root, state) { now }
        fun file(path: String) = SyncPathPolicy.resolve(root, path)
        fun local(path: String, text: String) = file(path).apply { parentFile?.mkdirs(); writeText(text) }
        fun sync(allowMassDeletion: Boolean = false) = engine.sync(remote, identity, allowMassDeletion)
        fun records() = state.load(identity)
    }

    private class FakeRemote : WebDavRemote {
        override val endpoint = WebDavEndpoint(WebDavEndpoint.Kind.Internal, "http://nas/")
        private val data = mutableMapOf<String, Pair<String, Int>>()
        private var version = 0
        override fun ensureRoot() = Unit
        override fun listFiles() = data.map { (path, value) ->
            RemoteFile(path, "v${value.second}", 0, value.first.toByteArray().size.toLong())
        }
        override fun download(path: String, destination: File) {
            destination.parentFile?.mkdirs()
            destination.writeText(requireNotNull(data[path]).first)
        }
        var failUploadsOf: String? = null
        var beforeWrite: ((String) -> Unit)? = null
        override fun upload(path: String, source: File, expectation: RemoteExpectation?): RemoteFile {
            if (path == failUploadsOf) throw java.io.IOException("network down")
            beforeWrite?.invoke(path)
            check(path, expectation)
            put(path, source.readText())
            val value = requireNotNull(data[path])
            return RemoteFile(path, "v${value.second}", 0, source.length())
        }
        override fun delete(path: String, expectation: RemoteExpectation?) {
            beforeWrite?.invoke(path)
            check(path, expectation)
            data.remove(path)
        }
        private fun check(path: String, expectation: RemoteExpectation?) {
            val current = data[path]?.let { "v${it.second}" }
            when (expectation) {
                RemoteExpectation.Absent -> if (current != null) throw RemoteChangedException(path)
                is RemoteExpectation.Matches ->
                    if (current != expectation.version) throw RemoteChangedException(path)
                null -> Unit
            }
        }
        fun clear() = data.clear()
        fun put(path: String, text: String) { data[path] = text to ++version }
        fun text(path: String) = requireNotNull(data[path]).first
        fun contains(path: String) = path in data
    }
}

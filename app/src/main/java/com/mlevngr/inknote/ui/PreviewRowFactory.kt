package com.mlevngr.inknote.ui

import com.mlevngr.inknote.assets.NoteWorkspace
import com.mlevngr.inknote.markdown.MarkdownAssetParser
import com.mlevngr.inknote.markdown.PreviewBlock
import com.mlevngr.inknote.pdf.PdfDocumentSource

class PreviewRowFactory(private val workspace: NoteWorkspace) {
    fun create(markdown: String): List<PreviewRow> = MarkdownAssetParser.parse(markdown).flatMap { block ->
        when (block) {
            is PreviewBlock.Markdown -> listOf(PreviewRow.Markdown(block.source))
            is PreviewBlock.Image -> {
                val file = workspace.resolveAsset(block.relativePath)
                if (file == null) {
                    listOf(PreviewRow.Error("Missing image: ${block.relativePath}"))
                } else {
                    listOf(PreviewRow.Image(file, block.alt))
                }
            }
            is PreviewBlock.Pdf -> {
                val file = workspace.resolveAsset(block.relativePath)
                if (file == null) {
                    listOf(PreviewRow.Error("Missing PDF: ${block.relativePath}"))
                } else {
                    runCatching {
                        val pageCount = PdfPageCountCache.pageCount(file) { PdfDocumentSource(file).use { it.pageCount } }
                        List(pageCount) { page ->
                            PreviewRow.PdfPage(
                                file = file,
                                label = block.label.ifBlank { file.name },
                                pageIndex = page,
                                pageCount = pageCount,
                                instanceKey = block.instanceId?.let { "pdf:$it" }
                            )
                        }
                    }.getOrElse {
                        listOf(PreviewRow.Error("Cannot preview PDF: ${block.label}"))
                    }
                }
            }
            is PreviewBlock.Attachment -> {
                val file = workspace.resolveAsset(block.relativePath)
                if (file == null) {
                    listOf(PreviewRow.Error("Missing attachment: ${block.relativePath}"))
                } else {
                    listOf(PreviewRow.Attachment(file, block.label.ifBlank { file.name }))
                }
            }
        }
    }
}

/**
 * Rows are rebuilt on every structural edit; opening each PdfRenderer just to count pages made
 * editing notes with several PDFs sluggish. Keyed by path, size and modification time so a
 * replaced file is counted again.
 */
internal object PdfPageCountCache {
    private const val MAX_ENTRIES = 64
    private val counts = object : LinkedHashMap<String, Int>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>): Boolean =
            size > MAX_ENTRIES
    }

    fun pageCount(file: java.io.File, count: () -> Int): Int {
        val key = "${file.path}:${file.length()}:${file.lastModified()}"
        synchronized(counts) { counts[key] }?.let { return it }
        val value = count()
        synchronized(counts) { counts[key] = value }
        return value
    }

    internal fun clear() = synchronized(counts) { counts.clear() }
}

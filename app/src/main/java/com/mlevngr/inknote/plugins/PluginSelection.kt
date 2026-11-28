package com.mlevngr.inknote.plugins

/** A character range in the note's full Markdown, as sent to plugins. */
data class PluginSelectionRange(val start: Int, val end: Int)

object PluginSelection {
    /**
     * Maps a selection inside the line being edited to offsets in the whole note.
     * Returns null when nothing is selected or the editor text is out of sync with the document.
     */
    fun inDocument(
        lines: List<String>,
        lineIndex: Int,
        editorSource: String,
        selectionStart: Int,
        selectionEnd: Int
    ): PluginSelectionRange? {
        if (lineIndex !in lines.indices || lines[lineIndex] != editorSource) return null
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        if (start < 0 || end > editorSource.length || start == end) return null
        if (editorSource.substring(start, end).isBlank()) return null
        var lineOffset = 0
        for (index in 0 until lineIndex) lineOffset += lines[index].length + 1
        return PluginSelectionRange(lineOffset + start, lineOffset + end)
    }
}

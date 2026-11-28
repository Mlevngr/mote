package com.mlevngr.inknote.plugins

import com.mlevngr.inknote.plugins.LineDiff.Kind
import com.mlevngr.inknote.plugins.LineDiff.PreviewItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineDiffTest {
    @Test fun identicalTextHasNoChanges() {
        val diff = LineDiff.diff("a\nb", "a\nb")
        assertTrue(diff.all { it.kind == Kind.Same })
        assertTrue(LineDiff.preview(diff).isEmpty())
    }

    @Test fun replacedLineShowsRemovalThenAddition() {
        val diff = LineDiff.diff("a\nold\nc", "a\nnew\nc")
        assertEquals(
            listOf(
                LineDiff.Line(Kind.Same, "a"),
                LineDiff.Line(Kind.Removed, "old"),
                LineDiff.Line(Kind.Added, "new"),
                LineDiff.Line(Kind.Same, "c")
            ),
            diff
        )
    }

    @Test fun insertionsInTheMiddleKeepMatchingLinesAligned() {
        val diff = LineDiff.diff("# T\nx\ny", "# T\n## Summary\nx\n- y")
        assertEquals(1, diff.count { it.kind == Kind.Removed })
        assertEquals(2, diff.count { it.kind == Kind.Added })
        assertEquals(listOf("# T", "x"), diff.filter { it.kind == Kind.Same }.map { it.text })
    }

    @Test fun previewFoldsUnchangedLinesOutsideTheContext() {
        val original = (1..20).joinToString("\n") { "line $it" }
        val proposed = original.replace("line 10", "changed")
        val preview = LineDiff.preview(LineDiff.diff(original, proposed), context = 2)

        assertEquals(PreviewItem.Folded(7), preview.first())
        assertEquals(PreviewItem.Folded(8), preview.last())
        assertEquals(6, preview.count { it is PreviewItem.Change })
    }

    @Test fun selectionMapsToOffsetsInTheWholeNote() {
        val lines = listOf("# Title", "Hello brave world", "end")
        val range = PluginSelection.inDocument(lines, 1, "Hello brave world", 11, 6)

        assertEquals(PluginSelectionRange(14, 19), range)
        assertEquals("brave", lines.joinToString("\n").substring(range!!.start, range.end))
    }

    @Test fun emptyBlankOrStaleSelectionsAreIgnored() {
        val lines = listOf("abc def")
        assertNull(PluginSelection.inDocument(lines, 0, "abc def", 2, 2))
        assertNull(PluginSelection.inDocument(lines, 0, "abc def", 3, 4))
        assertNull(PluginSelection.inDocument(lines, 0, "abc deff", 0, 3))
        assertNull(PluginSelection.inDocument(lines, 3, "abc def", 0, 3))
    }
}

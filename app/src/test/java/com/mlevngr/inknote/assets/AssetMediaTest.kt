package com.mlevngr.inknote.assets

import com.mlevngr.inknote.ui.PdfPageCountCache
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AssetMediaTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun sampleSizeKeepsImagesAtLeastTwiceTheTargetWidth() {
        assertEquals(1, AssetImageDecoder.sampleSize(1000, 800, 600, Int.MAX_VALUE))
        assertEquals(2, AssetImageDecoder.sampleSize(4000, 3000, 1080, Int.MAX_VALUE))
        assertEquals(4, AssetImageDecoder.sampleSize(8000, 6000, 1080, Int.MAX_VALUE))
    }

    @Test fun sampleSizeAlsoRespectsATargetHeight() {
        // A tall screenshot drawn into a short thumbnail area.
        assertEquals(16, AssetImageDecoder.sampleSize(1080, 20000, 1080, 1000))
    }

    @Test fun sampleSizeIgnoresUnknownBounds() {
        assertEquals(1, AssetImageDecoder.sampleSize(0, 0, 1080, 1000))
        assertEquals(1, AssetImageDecoder.sampleSize(1000, 1000, 0, 1000))
    }

    @Test fun displayNameUsesTheLabelAndKeepsTheStoredExtension() {
        assertEquals("课程讲义.pdf", AssetIntents.displayName("课程讲义", "1b2c.pdf"))
        assertEquals("资料包.zip", AssetIntents.displayName("资料包.zip", "1b2c.zip"))
        assertEquals("Report.PDF", AssetIntents.displayName("Report.PDF", "1b2c.pdf"))
    }

    @Test fun displayNameRemovesPathSeparatorsAndFallsBackToTheStoredName() {
        assertEquals("a_b_c.txt", AssetIntents.displayName("a/b\\c", "x.txt"))
        assertEquals("x.txt", AssetIntents.displayName("  ..  ", "x.txt"))
        assertEquals("notes", AssetIntents.displayName("notes", "uuid"))
    }

    @Test fun pdfPageCountIsReusedUntilTheFileChanges() {
        PdfPageCountCache.clear()
        val file = temporaryFolder.newFile("doc.pdf").apply { writeText("v1") }
        var opened = 0

        assertEquals(3, PdfPageCountCache.pageCount(file) { opened++; 3 })
        assertEquals(3, PdfPageCountCache.pageCount(file) { opened++; 3 })
        assertEquals(1, opened)

        file.writeText("version two")
        assertEquals(5, PdfPageCountCache.pageCount(file) { opened++; 5 })
        assertEquals(2, opened)
    }
}

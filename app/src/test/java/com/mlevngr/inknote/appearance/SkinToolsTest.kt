package com.mlevngr.inknote.appearance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkinToolsTest {
    @Test fun hslRoundTripsEveryPresetColor() {
        SkinPresets.all.flatMap { it.light.values + it.dark.values }.distinct().forEach { color ->
            val back = SkinColorMath.fromHsl(SkinColorMath.toHsl(color))
            listOf(16, 8, 0).forEach { shift ->
                val difference = ((color ushr shift) and 255) - ((back ushr shift) and 255)
                assertTrue("${SkinColor.hex(color)} -> ${SkinColor.hex(back)}", kotlin.math.abs(difference) <= 1)
            }
        }
    }

    @Test fun contrastMatchesWcagReferenceValues() {
        assertEquals(21.0, SkinColorMath.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.01)
        assertEquals(1.0, SkinColorMath.contrast(0xFF777777.toInt(), 0xFF777777.toInt()), 0.001)
        assertEquals(4.48, SkinColorMath.contrast(0xFF777777.toInt(), 0xFFFFFFFF.toInt()), 0.02)
    }

    @Test fun everyPresetIsReadableInBothModes() {
        SkinPresets.all.forEach { skin ->
            listOf(skin.light, skin.dark).forEach { palette ->
                assertEquals("${skin.name}: ${SkinContrast.issues(palette)}", emptyList<SkinContrastIssue>(),
                    SkinContrast.issues(palette))
            }
        }
    }

    @Test fun unreadableTextIsReported() {
        val palette = Skin.Default.light.copy(text = 0xFFEEEEEE.toInt())
        val issue = SkinContrast.issues(palette).single()
        assertEquals(SkinContrast.INDEX_TEXT, issue.index)
        assertEquals(4.5, issue.minimum, 0.0)
    }

    @Test fun generatedCounterpartsAreReadable() {
        SkinPresets.all.filter { it !== SkinPresets.HighContrast }.forEach { skin ->
            val dark = SkinGenerator.counterpart(skin.light, toDark = true)
            val light = SkinGenerator.counterpart(skin.dark, toDark = false)
            assertEquals("${skin.name} dark", emptyList<SkinContrastIssue>(), SkinContrast.issues(dark))
            assertEquals("${skin.name} light", emptyList<SkinContrastIssue>(), SkinContrast.issues(light))
            assertTrue(SkinColor.luminance(dark.background) < 0.02)
            assertTrue(SkinColor.luminance(light.background) > 0.9)
        }
    }

    @Test fun generatedDarkPaletteKeepsHeadingHues() {
        val source = Skin.Default.light
        val dark = SkinGenerator.counterpart(source, toDark = true)
        source.headings.zip(dark.headings).forEach { (before, after) ->
            val difference = kotlin.math.abs(SkinColorMath.toHsl(before).hue - SkinColorMath.toHsl(after).hue)
            assertTrue(minOf(difference, 360f - difference) < 4f)
        }
    }
}

class SkinLibraryCodecTest {
    private val warm = SkinPresets.WarmPaper
    private val green = SkinPresets.SoftGreen

    @Test fun libraryRoundTripsThroughStorage() {
        val stored = SkinLibraryCodec.join(listOf(warm, green).map(SkinJson::encode))
        assertEquals(listOf(warm, green), SkinLibraryCodec.decode(SkinLibraryCodec.split(stored)))
        assertEquals(emptyList<Skin>(), SkinLibraryCodec.decode(SkinLibraryCodec.split("")))
    }

    @Test fun corruptEntriesAreSkippedInsteadOfLosingTheLibrary() {
        val stored = SkinLibraryCodec.join(listOf(SkinJson.encode(warm), "{broken", SkinJson.encode(green)))
        assertEquals(listOf(warm, green), SkinLibraryCodec.decode(SkinLibraryCodec.split(stored)))
    }

    @Test fun savingANewSkinWithATakenNameAddsASuffix() {
        val (library, saved) = SkinLibraryCodec.upsert(listOf(warm), green.copy(name = warm.name), replacing = null)
        assertEquals("暖纸 (2)", saved.name)
        assertEquals(listOf(warm, saved), library)
    }

    @Test fun editingReplacesInPlaceAndMayKeepItsOwnName() {
        val edited = warm.copy(light = warm.light.copy(accent = 0xFF123456.toInt()))
        val (library, saved) = SkinLibraryCodec.upsert(listOf(warm, green), edited, replacing = warm.name)
        assertEquals(warm.name, saved.name)
        assertEquals(listOf(edited, green), library)
    }

    @Test fun renamingOntoAnotherSkinNameStillKeepsBoth() {
        val (library, saved) = SkinLibraryCodec.upsert(listOf(warm, green), warm.copy(name = green.name), warm.name)
        assertEquals("护眼绿 (2)", saved.name)
        assertEquals(2, library.size)
    }
}

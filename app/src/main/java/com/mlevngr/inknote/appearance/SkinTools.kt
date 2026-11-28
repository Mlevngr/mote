package com.mlevngr.inknote.appearance

import kotlin.math.abs
import kotlin.math.roundToInt

/** Hue 0–360, saturation and lightness 0–1. */
data class Hsl(val hue: Float, val saturation: Float, val lightness: Float)

object SkinColorMath {
    fun toHsl(color: Int): Hsl {
        val r = ((color ushr 16) and 255) / 255f
        val g = ((color ushr 8) and 255) / 255f
        val b = (color and 255) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val lightness = (max + min) / 2f
        val delta = max - min
        if (delta == 0f) return Hsl(0f, 0f, lightness)
        val saturation = delta / (1f - abs(2f * lightness - 1f))
        val hue = when (max) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return Hsl(hue, saturation.coerceIn(0f, 1f), lightness)
    }

    fun fromHsl(value: Hsl): Int {
        val h = ((value.hue % 360f) + 360f) % 360f
        val s = value.saturation.coerceIn(0f, 1f)
        val l = value.lightness.coerceIn(0f, 1f)
        val chroma = (1f - abs(2f * l - 1f)) * s
        val x = chroma * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - chroma / 2f
        val (r, g, b) = when ((h / 60f).toInt()) {
            0 -> Triple(chroma, x, 0f)
            1 -> Triple(x, chroma, 0f)
            2 -> Triple(0f, chroma, x)
            3 -> Triple(0f, x, chroma)
            4 -> Triple(x, 0f, chroma)
            else -> Triple(chroma, 0f, x)
        }
        fun channel(v: Float) = ((v + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }

    /** WCAG 2.x contrast ratio, from 1 (identical) to 21 (black on white). */
    fun contrast(first: Int, second: Int): Double {
        val a = SkinColor.luminance(first)
        val b = SkinColor.luminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }
}

/** Which palette slot fails a readability check; indices follow [SkinPalette.values]. */
data class SkinContrastIssue(val index: Int, val ratio: Double, val minimum: Double)

object SkinContrast {
    private const val BODY_TEXT = 4.5
    private const val LARGE_OR_UI = 3.0

    /**
     * Body text needs 4.5:1 on both backgrounds; secondary text, headings, the accent (icons,
     * buttons, links) and errors need 3:1, the WCAG level for large text and UI parts.
     */
    fun issues(palette: SkinPalette): List<SkinContrastIssue> = buildList {
        fun check(index: Int, minimum: Double) {
            val color = palette.values[index]
            val ratio = minOf(
                SkinColorMath.contrast(color, palette.background),
                SkinColorMath.contrast(color, palette.surface)
            )
            if (ratio < minimum) add(SkinContrastIssue(index, ratio, minimum))
        }
        check(INDEX_TEXT, BODY_TEXT)
        check(INDEX_SECONDARY, LARGE_OR_UI)
        check(INDEX_ACCENT, LARGE_OR_UI)
        check(INDEX_ERROR, LARGE_OR_UI)
        for (heading in 0 until 6) check(INDEX_FIRST_HEADING + heading, LARGE_OR_UI)
    }

    const val INDEX_TEXT = 2
    const val INDEX_SECONDARY = 3
    const val INDEX_ACCENT = 4
    const val INDEX_ERROR = 6
    const val INDEX_FIRST_HEADING = 7
}

object SkinGenerator {
    /** A margin above the 3:1 minimum so generated headings stay comfortable to read. */
    private const val GENERATED_MIN_CONTRAST = 3.6

    /**
     * Derives a dark palette from a light one (or the reverse): neutrals flip lightness while
     * keeping a hint of their hue, and colored slots keep hue but move to a lightness that
     * reads on the new background.
     */
    fun counterpart(source: SkinPalette, toDark: Boolean): SkinPalette {
        fun neutral(color: Int, lightness: Float, maxSaturation: Float): Int {
            val hsl = SkinColorMath.toHsl(color)
            return SkinColorMath.fromHsl(Hsl(hsl.hue, minOf(hsl.saturation, maxSaturation), lightness))
        }
        val background = neutral(source.background, if (toDark) 0.07f else 0.98f, 0.25f)
        val surface = neutral(source.surface, if (toDark) 0.12f else 0.94f, 0.25f)
        /** Keeps hue, then walks lightness away from the background until it reads on both. */
        fun colored(color: Int): Int {
            val hsl = SkinColorMath.toHsl(color)
            val saturation = if (toDark) (hsl.saturation * 0.85f).coerceAtMost(0.9f)
            else (hsl.saturation * 1.1f).coerceAtMost(0.85f)
            var lightness = if (toDark) 0.70f else 0.40f
            while (true) {
                val candidate = SkinColorMath.fromHsl(Hsl(hsl.hue, saturation, lightness))
                val readable = minOf(
                    SkinColorMath.contrast(candidate, background),
                    SkinColorMath.contrast(candidate, surface)
                ) >= GENERATED_MIN_CONTRAST
                if (readable || lightness <= 0.05f || lightness >= 0.95f) return candidate
                lightness += if (toDark) 0.02f else -0.02f
            }
        }
        return SkinPalette(
            background = background,
            surface = surface,
            text = neutral(source.text, if (toDark) 0.92f else 0.13f, 0.15f),
            secondaryText = neutral(source.secondaryText, if (toDark) 0.72f else 0.38f, 0.15f),
            accent = colored(source.accent),
            outline = neutral(source.outline, if (toDark) 0.27f else 0.84f, 0.2f),
            error = colored(source.error),
            headings = source.headings.map(::colored)
        )
    }
}

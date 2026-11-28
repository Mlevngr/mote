package com.mlevngr.inknote.appearance

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.mlevngr.inknote.R

/** Palette slots in [SkinPalette.values] order. */
enum class SkinSlot(val label: Int) {
    Background(R.string.skin_background),
    Surface(R.string.skin_surface),
    Text(R.string.skin_text),
    Secondary(R.string.skin_secondary),
    Accent(R.string.skin_accent),
    Outline(R.string.skin_outline),
    Error(R.string.skin_error),
    H1(R.string.skin_heading_1), H2(R.string.skin_heading_2), H3(R.string.skin_heading_3),
    H4(R.string.skin_heading_4), H5(R.string.skin_heading_5), H6(R.string.skin_heading_6)
}

private fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

private fun rounded(context: Context, color: Int, radiusDp: Int, strokeColor: Int? = null) =
    GradientDrawable().apply {
        cornerRadius = context.dp(radiusDp).toFloat()
        setColor(color)
        strokeColor?.let { setStroke(context.dp(1), it) }
    }

/** A small, non-interactive picture of a palette for the theme gallery. */
object SkinMiniPreview {
    fun create(context: Context, palette: SkinPalette): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
            background = rounded(context, palette.background, 12, palette.outline)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(context).apply {
            text = "Aa"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.heading(1))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(palette.accent) }
        }, LinearLayout.LayoutParams(context.dp(14), context.dp(14)))
        root.addView(header)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
            background = rounded(context, palette.surface, 8, palette.outline)
        }
        // Two "lines of text": body color, then a shorter secondary line.
        listOf(palette.text to 90, palette.secondaryText to 54).forEach { (color, widthDp) ->
            card.addView(
                View(context).apply { background = rounded(context, color, 3) },
                LinearLayout.LayoutParams(context.dp(widthDp), context.dp(6)).apply { bottomMargin = context.dp(5) }
            )
        }
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        val headings = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        palette.headings.forEach { color ->
            headings.addView(View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
            }, LinearLayout.LayoutParams(context.dp(10), context.dp(10)).apply { marginEnd = context.dp(4) })
        }
        root.addView(headings, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        return root
    }
}

/**
 * A mock of the library and a note, drawn with the draft palette. Every element is tappable and
 * selects the color it shows, so editing starts from what the user sees rather than a list.
 */
class SkinEditorPreview(private val context: Context, private val onSelect: (SkinSlot) -> Unit) {
    val view: LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val barTitle = text(R.string.skin_preview_library, 17f, bold = true)
    private val barIcon = View(context)
    private val divider = FrameLayout(context)
    private val dividerLine = View(context)
    private val noteCard = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val noteTitle = text(R.string.skin_preview_note_title, 15f, bold = true)
    private val noteMeta = text(R.string.skin_preview_note_meta, 12f)
    private val headings = (1..6).map { level ->
        text(0, 22f - level * 1.8f, bold = true).apply {
            text = context.getString(R.string.skin_heading_preview, level)
        }
    }
    private val body = text(R.string.skin_body_preview, 14f)
    private val link = text(R.string.skin_preview_link, 14f)
    private val error = text(R.string.skin_error_preview, 13f)
    private val button = text(R.string.skin_accent_preview, 13f, bold = true).apply {
        setPadding(context.dp(14), context.dp(6), context.dp(14), context.dp(6))
    }
    private var selected: SkinSlot? = null
    private var palette: SkinPalette? = null

    init {
        val pad = context.dp(14)
        bar.setPadding(pad, context.dp(10), pad, context.dp(10))
        bar.addView(barTitle, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(barIcon, LinearLayout.LayoutParams(context.dp(22), context.dp(22)))
        view.addView(bar)
        divider.addView(dividerLine, FrameLayout.LayoutParams(-1, context.dp(1), Gravity.CENTER_VERTICAL))
        view.addView(divider, LinearLayout.LayoutParams(-1, context.dp(12)))
        noteCard.setPadding(pad, context.dp(10), pad, context.dp(10))
        noteCard.addView(noteTitle)
        noteCard.addView(noteMeta, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(4) })
        view.addView(noteCard, LinearLayout.LayoutParams(-1, -2).apply {
            marginStart = pad; marginEnd = pad; bottomMargin = context.dp(10)
        })
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, context.dp(14))
        }
        headings.forEach { page.addView(it) }
        page.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(6) })
        page.addView(link, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(6) })
        page.addView(error, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(6) })
        page.addView(button, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(10) })
        view.addView(page)

        bind(view, SkinSlot.Background)
        bind(bar, SkinSlot.Background)
        bind(barTitle, SkinSlot.Text)
        bind(barIcon, SkinSlot.Accent)
        bind(divider, SkinSlot.Outline)
        bind(noteCard, SkinSlot.Surface)
        bind(noteTitle, SkinSlot.Text)
        bind(noteMeta, SkinSlot.Secondary)
        headings.forEachIndexed { index, heading -> bind(heading, SkinSlot.entries[SkinSlot.H1.ordinal + index]) }
        bind(body, SkinSlot.Text)
        bind(link, SkinSlot.Accent)
        bind(error, SkinSlot.Error)
        bind(button, SkinSlot.Accent)
    }

    fun render(palette: SkinPalette, selected: SkinSlot) {
        this.palette = palette
        this.selected = selected
        val highlight = SkinColor.onColor(palette.background).let { (it and 0x00FFFFFF) or 0x66000000 }
        fun mark(target: View, slot: SkinSlot, fill: Int, radius: Int = 6) {
            target.background = rounded(context, fill, radius, if (slot == selected) highlight else null)
        }
        view.background = rounded(context, palette.background, 16, palette.outline)
        mark(bar, SkinSlot.Background, palette.background, 16)
        barTitle.setTextColor(palette.text)
        barIcon.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.accent)
            if (selected == SkinSlot.Accent) setStroke(context.dp(2), highlight)
        }
        dividerLine.setBackgroundColor(palette.outline)
        divider.background = if (selected == SkinSlot.Outline) rounded(context, 0, 4, highlight) else null
        noteCard.background = rounded(
            context,
            palette.surface,
            10,
            if (selected == SkinSlot.Surface) highlight else palette.outline
        )
        noteTitle.setTextColor(palette.text)
        noteMeta.setTextColor(palette.secondaryText)
        headings.forEachIndexed { index, heading -> heading.setTextColor(palette.heading(index + 1)) }
        body.setTextColor(palette.text)
        link.setTextColor(palette.accent)
        link.paintFlags = link.paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        error.setTextColor(palette.error)
        button.setTextColor(SkinColor.onColor(palette.accent))
        button.background = rounded(context, palette.accent, 16, if (selected == SkinSlot.Accent) highlight else null)
        // Text elements show the selection as a faint outline around the words that use the color.
        listOf(
            barTitle to SkinSlot.Text, noteTitle to SkinSlot.Text, body to SkinSlot.Text,
            noteMeta to SkinSlot.Secondary, link to SkinSlot.Accent, error to SkinSlot.Error
        ).forEach { (target, slot) ->
            target.background = if (slot == selected) rounded(context, 0, 4, highlight) else null
        }
        headings.forEachIndexed { index, heading ->
            heading.background = if (SkinSlot.entries[SkinSlot.H1.ordinal + index] == selected) {
                rounded(context, 0, 4, highlight)
            } else null
        }
    }

    private fun bind(target: View, slot: SkinSlot) {
        target.isClickable = true
        target.contentDescription = context.getString(R.string.skin_edit_slot, context.getString(slot.label))
        target.setOnClickListener { onSelect(slot) }
    }

    private fun text(res: Int, size: Float, bold: Boolean = false) = TextView(context).apply {
        if (res != 0) setText(res)
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(context.dp(2), context.dp(1), context.dp(2), context.dp(1))
    }
}

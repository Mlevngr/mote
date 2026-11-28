package com.mlevngr.inknote.appearance

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.view.ContextThemeWrapper
import com.mlevngr.inknote.R

/**
 * Reads a built-in theme's real colors for both day and night, so it can be previewed next to
 * skins and used as the starting point of a custom skin.
 */
object BuiltInThemeSkins {
    fun skin(context: Context, theme: AppTheme, name: String): Skin =
        Skin(name, palette(context, theme, night = false), palette(context, theme, night = true))

    private fun palette(context: Context, theme: AppTheme, night: Boolean): SkinPalette {
        val base = context.applicationContext
        val configuration = Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
        val themed = ContextThemeWrapper(base.createConfigurationContext(configuration), theme.styleRes)
        fun color(attribute: Int) = ThemeColors.resolve(themed, attribute) or 0xFF000000.toInt()
        val text = color(R.attr.inkNoteTextPrimary)
        return SkinPalette(
            background = color(R.attr.inkNoteAppBackground),
            surface = color(R.attr.inkNoteCardBackground),
            text = text,
            secondaryText = color(R.attr.inkNoteTextSecondary),
            accent = color(androidx.appcompat.R.attr.colorPrimary),
            outline = color(R.attr.inkNoteEditorBorder),
            error = color(R.attr.inkNoteErrorText),
            // Built-in themes keep headings in the body color.
            headings = List(6) { text }
        )
    }
}

package com.mlevngr.inknote

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.mlevngr.inknote.appearance.AppTheme
import com.mlevngr.inknote.appearance.AppearancePreferences
import com.mlevngr.inknote.appearance.BuiltInThemeSkins
import com.mlevngr.inknote.appearance.Skin
import com.mlevngr.inknote.appearance.SkinJson
import com.mlevngr.inknote.appearance.SkinMiniPreview
import com.mlevngr.inknote.appearance.SkinPreferences
import com.mlevngr.inknote.appearance.SkinPresets
import com.mlevngr.inknote.appearance.SkinnableActivity
import com.mlevngr.inknote.appearance.ThemeColors
import com.mlevngr.inknote.ui.SystemBarInsets
import java.util.concurrent.Executors

/**
 * One place for every look: built-in themes, ready-made skins and the user's own skins, each
 * shown as a live preview. Tapping a card applies it at once and the screen recolors itself.
 */
class SkinSettingsActivity : SkinnableActivity() {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var appearance: AppearancePreferences
    private lateinit var skins: SkinPreferences
    private lateinit var sections: LinearLayout
    private var previewNight = false
    private var pendingExport: String? = null

    private val importSkin = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) io.execute {
            val result = runCatching {
                val skin = requireNotNull(contentResolver.openInputStream(uri)) { "无法读取皮肤包" }.use(SkinJson::read)
                skins.saveToLibrary(skin)
            }
            main.post {
                if (isDestroyed || isFinishing) return@post
                result.onSuccess { saved ->
                    rebuild()
                    toast(getString(R.string.skin_imported_to_library, saved.name))
                }.onFailure(::showError)
            }
        }
    }
    private val exportSkin = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val json = pendingExport
        pendingExport = null
        if (uri != null && json != null) io.execute {
            val result = runCatching {
                requireNotNull(contentResolver.openOutputStream(uri, "wt")) { "无法写入皮肤包" }
                    .bufferedWriter(Charsets.UTF_8).use { it.write(json) }
            }
            main.post {
                if (isDestroyed || isFinishing) return@post
                result.onSuccess { toast(getString(R.string.skin_exported)) }.onFailure(::showError)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearancePreferences(this).applyTheme(this)
        super.onCreate(savedInstanceState)
        appearance = AppearancePreferences(this)
        skins = SkinPreferences(this)
        previewNight = savedInstanceState?.getBoolean(STATE_PREVIEW_NIGHT)
            ?: (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        pendingExport = savedInstanceState?.getString(STATE_PENDING_EXPORT)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.attr.inkNoteAppBackground))
        }
        root.addView(MaterialToolbar(this).apply {
            setTitle(R.string.theme_and_skin)
            setTitleTextColor(color(R.attr.inkNoteTextPrimary))
            setBackgroundColor(color(R.attr.inkNoteToolbarBackground))
            setNavigationIcon(R.drawable.ic_arrow_back_24)
            setNavigationIconTint(color(R.attr.inkNoteIconColor))
            setNavigationContentDescription(R.string.back_to_library)
            setNavigationOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, 56.dp))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 4.dp, 16.dp, 24.dp)
        }
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        content.addView(TextView(this).apply {
            setText(R.string.theme_gallery_explanation)
            setTextColor(color(R.attr.inkNoteTextSecondary))
            textSize = 14f
        })
        if (Build.VERSION.SDK_INT < 30) content.addView(TextView(this).apply {
            setText(R.string.skin_legacy_notice)
            setTextColor(color(R.attr.inkNoteTextSecondary))
            setPadding(0, 6.dp, 0, 0)
        })
        content.addView(previewModeToggle(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp })
        sections = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(sections)
        setContentView(root)
        SystemBarInsets.install(root)
    }

    override fun onResume() {
        super.onResume()
        // The editor may have saved or applied a skin while this screen was in the background.
        if (::sections.isInitialized) rebuild()
    }

    private fun previewModeToggle(): View = MaterialButtonToggleGroup(this).apply {
        isSingleSelection = true
        isSelectionRequired = true
        val light = MaterialButton(this@SkinSettingsActivity, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId(); setText(R.string.skin_preview_light)
        }
        val dark = MaterialButton(this@SkinSettingsActivity, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId(); setText(R.string.skin_preview_dark)
        }
        addView(light, LinearLayout.LayoutParams(0, -2, 1f))
        addView(dark, LinearLayout.LayoutParams(0, -2, 1f))
        check(if (previewNight) dark.id else light.id)
        addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            previewNight = checkedId == dark.id
            rebuild()
        }
    }

    private sealed interface Entry {
        val skin: Skin
        data class BuiltIn(val theme: AppTheme, override val skin: Skin) : Entry
        data class Preset(override val skin: Skin) : Entry
        data class Mine(override val skin: Skin) : Entry
    }

    private fun rebuild() {
        sections.removeAllViews()
        val active = skins.active()
        val builtIns = AppTheme.entries.map { Entry.BuiltIn(it, BuiltInThemeSkins.skin(this, it, themeName(it))) }
        section(R.string.theme_section_builtin, builtIns, active)
        section(R.string.theme_section_presets, SkinPresets.all.map(Entry::Preset), active)
        val mine = skins.library().map(Entry::Mine)
        section(R.string.theme_section_mine, mine, active, withCreate = true)
        sections.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.skin_import)
            setOnClickListener { runCatching { importSkin.launch(arrayOf("*/*")) }.onFailure(::showError) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp })
    }

    private fun isActive(entry: Entry, active: Skin?): Boolean = when (entry) {
        is Entry.BuiltIn -> active == null && appearance.theme == entry.theme
        else -> active != null && active == entry.skin
    }

    private fun section(title: Int, entries: List<Entry>, active: Skin?, withCreate: Boolean = false) {
        sections.addView(TextView(this).apply {
            setText(title)
            textSize = 16f
            setTextColor(color(R.attr.inkNoteTextPrimary))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 20.dp; bottomMargin = 6.dp })
        val grid = GridLayout(this).apply { columnCount = 2 }
        entries.forEach { grid.addView(card(it, isActive(it, active)), cell()) }
        if (withCreate) grid.addView(createCard(), cell())
        sections.addView(grid)
    }

    private fun cell() = GridLayout.LayoutParams().apply {
        width = 0
        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
        setMargins(4.dp, 4.dp, 4.dp, 4.dp)
    }

    private fun card(entry: Entry, selected: Boolean): View {
        val accent = color(androidx.appcompat.R.attr.colorPrimary)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8.dp, 8.dp, 8.dp, 6.dp)
        }
        body.addView(SkinMiniPreview.create(this, entry.skin.palette(previewNight)))
        val footer = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        footer.addView(TextView(this).apply {
            text = entry.skin.name
            textSize = 14f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(color(R.attr.inkNoteTextPrimary))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected) footer.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_check_24)
            imageTintList = ColorStateList.valueOf(accent)
        }, LinearLayout.LayoutParams(20.dp, 20.dp))
        footer.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_more_vert_24)
            imageTintList = ColorStateList.valueOf(color(R.attr.inkNoteIconColor))
            contentDescription = getString(R.string.skin_card_actions, entry.skin.name)
            isClickable = true
            setOnClickListener { showActions(entry) }
        }, LinearLayout.LayoutParams(28.dp, 28.dp))
        body.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6.dp })
        return MaterialCardView(this).apply {
            radius = 16.dp.toFloat()
            cardElevation = 0f
            setCardBackgroundColor(color(R.attr.inkNoteCardBackground))
            strokeWidth = if (selected) 2.dp else 1.dp
            setStrokeColor(if (selected) accent else color(R.attr.inkNoteEditorBorder))
            contentDescription = getString(
                if (selected) R.string.skin_card_selected else R.string.skin_card_apply,
                entry.skin.name
            )
            addView(body)
            setOnClickListener { apply(entry) }
            setOnLongClickListener { showActions(entry); true }
        }
    }

    private fun createCard(): View = MaterialCardView(this).apply {
        radius = 16.dp.toFloat()
        cardElevation = 0f
        setCardBackgroundColor(color(R.attr.inkNoteCardBackground))
        strokeWidth = 1.dp
        setStrokeColor(color(R.attr.inkNoteEditorBorder))
        addView(TextView(this@SkinSettingsActivity).apply {
            setText(R.string.skin_create)
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(color(androidx.appcompat.R.attr.colorPrimary))
        }, android.widget.FrameLayout.LayoutParams(-1, 150.dp))
        // Start from whatever is on screen now, so "new" means "tweak what I have".
        setOnClickListener { openEditor(currentLook().copy(name = getString(R.string.skin_new_name)), null) }
    }

    private fun currentLook(): Skin = skins.active()
        ?: BuiltInThemeSkins.skin(this, appearance.theme, themeName(appearance.theme))

    private fun apply(entry: Entry) {
        if (isActive(entry, skins.active())) return
        when (entry) {
            is Entry.BuiltIn -> appearance.theme = entry.theme
            else -> skins.apply(entry.skin)
        }
        toast(getString(R.string.skin_switched, entry.skin.name))
        recreate()
    }

    private fun showActions(entry: Entry) {
        val mine = entry is Entry.Mine
        val labels = buildList {
            add(getString(if (mine) R.string.skin_action_edit else R.string.skin_action_customize))
            if (mine) add(getString(R.string.skin_action_duplicate))
            add(getString(R.string.skin_export))
            if (mine) add(getString(R.string.skin_action_delete))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(entry.skin.name)
            .setItems(labels.toTypedArray()) { _, which ->
                when (labels[which]) {
                    getString(R.string.skin_action_edit) -> openEditor(entry.skin, entry.skin.name)
                    getString(R.string.skin_action_customize), getString(R.string.skin_action_duplicate) ->
                        openEditor(entry.skin.copy(name = getString(R.string.skin_copy_name, entry.skin.name).take(64)), null)
                    getString(R.string.skin_export) -> export(entry.skin)
                    getString(R.string.skin_action_delete) -> confirmDelete(entry.skin)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openEditor(skin: Skin, replacing: String?) {
        startActivity(SkinEditorActivity.intent(this, skin, replacing, previewNight))
    }

    private fun export(skin: Skin) {
        runCatching {
            pendingExport = SkinJson.encode(skin)
            val safe = skin.name.map { if (it in "\\/:*?\"<>|" || it < ' ') '_' else it }.joinToString("").trim().take(40)
            exportSkin.launch("${safe.ifBlank { "mote-skin" }}.json")
        }.onFailure { pendingExport = null; showError(it) }
    }

    private fun confirmDelete(skin: Skin) {
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.skin_delete_title, skin.name))
            .setMessage(if (skins.active() == skin) R.string.skin_delete_active_message else R.string.skin_delete_message)
            .setPositiveButton(R.string.skin_action_delete) { _, _ ->
                val wasActive = skins.active() == skin
                skins.deleteFromLibrary(skin.name)
                if (wasActive) {
                    skins.disable()
                    recreate()
                } else rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun themeName(theme: AppTheme): String = getString(when (theme) {
        AppTheme.InkNote -> R.string.theme_inknote
        AppTheme.Catppuccin -> R.string.theme_catppuccin
        AppTheme.TokyoNight -> R.string.theme_tokyo_night
        AppTheme.Minimal -> R.string.theme_minimal
    })

    private fun color(attribute: Int) = ThemeColors.resolve(this, attribute)
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun showError(error: Throwable) =
        Toast.makeText(this, getString(R.string.skin_failed, error.message ?: getString(R.string.unknown_error)),
            Toast.LENGTH_LONG).show()
    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_PREVIEW_NIGHT, previewNight)
        outState.putString(STATE_PENDING_EXPORT, pendingExport)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val STATE_PREVIEW_NIGHT = "preview_night"
        const val STATE_PENDING_EXPORT = "pending_export"
    }
}

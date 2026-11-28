package com.mlevngr.inknote

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.mlevngr.inknote.appearance.AppearancePreferences
import com.mlevngr.inknote.appearance.Hsl
import com.mlevngr.inknote.appearance.Skin
import com.mlevngr.inknote.appearance.SkinColor
import com.mlevngr.inknote.appearance.SkinColorMath
import com.mlevngr.inknote.appearance.SkinContrast
import com.mlevngr.inknote.appearance.SkinEditorPreview
import com.mlevngr.inknote.appearance.SkinGenerator
import com.mlevngr.inknote.appearance.SkinJson
import com.mlevngr.inknote.appearance.SkinPalette
import com.mlevngr.inknote.appearance.SkinPreferences
import com.mlevngr.inknote.appearance.SkinPresets
import com.mlevngr.inknote.appearance.SkinSlot
import com.mlevngr.inknote.appearance.SkinnableActivity
import com.mlevngr.inknote.appearance.ThemeColors
import com.mlevngr.inknote.ui.SystemBarInsets

/**
 * Edits a skin by pointing at it: tap any part of the preview to pick its color, then drag the
 * sliders and watch the preview change immediately. Saving stores it in "my skins" and applies it.
 */
class SkinEditorActivity : SkinnableActivity() {
    private lateinit var nameInput: TextInputEditText
    private lateinit var preview: SkinEditorPreview
    private lateinit var slotStrip: LinearLayout
    private val chips = mutableListOf<SlotChip>()
    private lateinit var slotTitle: TextView
    private lateinit var contrastLabel: TextView
    private lateinit var hexLayout: TextInputLayout
    private lateinit var hexInput: TextInputEditText
    private lateinit var hueSlider: Slider
    private lateinit var saturationSlider: Slider
    private lateinit var lightnessSlider: Slider
    private lateinit var generateButton: MaterialButton
    private var light = IntArray(13)
    private var dark = IntArray(13)
    private var editDark = false
    private var slot = SkinSlot.Background
    private var replacing: String? = null
    private var original = ""
    /** Set while code moves the controls, so their listeners do not echo the change back. */
    private var syncing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearancePreferences(this).applyTheme(this)
        super.onCreate(savedInstanceState)
        val start = intent.getStringExtra(EXTRA_SKIN)?.let { runCatching { SkinJson.decode(it) }.getOrNull() }
            ?: Skin.Default
        replacing = intent.getStringExtra(EXTRA_REPLACING)
        original = SkinJson.encode(start)
        light = start.light.values.toIntArray()
        dark = start.dark.values.toIntArray()
        editDark = intent.getBooleanExtra(EXTRA_NIGHT, false)
        savedInstanceState?.let { state ->
            state.getIntArray(STATE_LIGHT)?.takeIf { it.size == 13 }?.let { light = it }
            state.getIntArray(STATE_DARK)?.takeIf { it.size == 13 }?.let { dark = it }
            editDark = state.getBoolean(STATE_EDIT_DARK, editDark)
            slot = SkinSlot.entries.getOrElse(state.getInt(STATE_SLOT)) { SkinSlot.Background }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.attr.inkNoteAppBackground))
        }
        root.addView(MaterialToolbar(this).apply {
            setTitle(if (replacing == null) R.string.skin_editor_new else R.string.skin_editor_edit)
            setTitleTextColor(color(R.attr.inkNoteTextPrimary))
            setBackgroundColor(color(R.attr.inkNoteToolbarBackground))
            setNavigationIcon(R.drawable.ic_arrow_back_24)
            setNavigationIconTint(color(R.attr.inkNoteIconColor))
            setNavigationContentDescription(R.string.back_to_library)
            setNavigationOnClickListener { leave() }
        }, LinearLayout.LayoutParams(-1, 56.dp))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16.dp, 4.dp, 16.dp, 24.dp)
        }
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))

        nameInput = TextInputEditText(this).apply {
            setSingleLine()
            background = null
            id = View.generateViewId()
            setText(savedInstanceState?.getString(STATE_NAME) ?: start.name)
        }
        content.addView(TextInputLayout(this).apply {
            hint = getString(R.string.skin_name)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(nameInput, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, -2))

        content.addView(modeToggle(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10.dp })
        content.addView(TextView(this).apply {
            setText(R.string.skin_editor_hint)
            setTextColor(color(R.attr.inkNoteTextSecondary))
            textSize = 13f
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp; bottomMargin = 6.dp })
        preview = SkinEditorPreview(this) { selectSlot(it) }
        content.addView(preview.view, LinearLayout.LayoutParams(-1, -2))

        slotStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        SkinSlot.entries.forEach { entry -> chips += SlotChip(entry).also { slotStrip.addView(it.view) } }
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(slotStrip)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp })

        slotTitle = TextView(this).apply {
            textSize = 16f
            setTextColor(color(R.attr.inkNoteTextPrimary))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        content.addView(slotTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp })
        contrastLabel = TextView(this).apply { textSize = 13f }
        content.addView(contrastLabel)

        hexInput = TextInputEditText(this).apply {
            setSingleLine()
            background = null
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            doAfterTextChanged { text ->
                if (syncing) return@doAfterTextChanged
                val parsed = runCatching { SkinColor.parse(text.toString().trim()) }.getOrNull()
                hexLayout.error = if (parsed == null) getString(R.string.skin_invalid_color) else null
                parsed?.let { setColor(it, moveSliders = true, moveHex = false) }
            }
        }
        hexLayout = TextInputLayout(this).apply {
            hint = getString(R.string.skin_hex)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(hexInput, LinearLayout.LayoutParams(-1, -2))
        }
        content.addView(hexLayout, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8.dp })
        hueSlider = slider(content, R.string.skin_hue, 360f)
        saturationSlider = slider(content, R.string.skin_saturation, 100f)
        lightnessSlider = slider(content, R.string.skin_lightness, 100f)
        content.addView(TextView(this).apply {
            setText(R.string.skin_preset_colors)
            setTextColor(color(R.attr.inkNoteTextSecondary))
            textSize = 13f
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10.dp })
        content.addView(presetGrid())

        generateButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setOnClickListener { generateFromOtherMode() }
        }
        content.addView(generateButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16.dp })
        content.addView(MaterialButton(this).apply {
            setText(R.string.skin_save_apply)
            setOnClickListener { save() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 4.dp })

        setContentView(root)
        SystemBarInsets.install(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })
        refreshAll()
    }

    private fun modeToggle(): View = MaterialButtonToggleGroup(this).apply {
        isSingleSelection = true
        isSelectionRequired = true
        val lightButton = MaterialButton(this@SkinEditorActivity, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId(); setText(R.string.skin_light)
        }
        val darkButton = MaterialButton(this@SkinEditorActivity, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = View.generateViewId(); setText(R.string.skin_dark)
        }
        addView(lightButton, LinearLayout.LayoutParams(0, -2, 1f))
        addView(darkButton, LinearLayout.LayoutParams(0, -2, 1f))
        check(if (editDark) darkButton.id else lightButton.id)
        addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            editDark = checkedId == darkButton.id
            refreshAll()
        }
    }

    private fun slider(parent: LinearLayout, label: Int, to: Float): Slider {
        parent.addView(TextView(this).apply {
            setText(label)
            setTextColor(color(R.attr.inkNoteTextSecondary))
            textSize = 13f
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6.dp })
        return Slider(this).apply {
            valueFrom = 0f
            valueTo = to
            contentDescription = getString(label)
            addOnChangeListener { _, _, fromUser ->
                if (!fromUser || syncing) return@addOnChangeListener
                val next = Hsl(hueSlider.value, saturationSlider.value / 100f, lightnessSlider.value / 100f)
                setColor(SkinColorMath.fromHsl(next), moveSliders = false, moveHex = true)
            }
            parent.addView(this)
        }
    }

    private fun presetGrid(): View {
        val grid = GridLayout(this).apply { columnCount = 8 }
        SkinPresets.all.flatMap { it.light.values + it.dark.values }.distinct().forEach { value ->
            grid.addView(View(this).apply {
                contentDescription = SkinColor.hex(value)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(value)
                    setStroke(1.dp, color(R.attr.inkNoteEditorBorder))
                }
                setOnClickListener { setColor(value, moveSliders = true, moveHex = true) }
            }, GridLayout.LayoutParams().apply {
                width = 0; height = 32.dp
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(3.dp, 3.dp, 3.dp, 3.dp)
            })
        }
        return grid
    }

    private val values: IntArray get() = if (editDark) dark else light
    private fun palette(source: IntArray = values) = SkinPalette(
        source[0], source[1], source[2], source[3], source[4], source[5], source[6], source.drop(7)
    )

    private fun selectSlot(next: SkinSlot) {
        slot = next
        refreshAll()
    }

    /** Writes the slot's color and updates everything that shows it, live. */
    private fun setColor(value: Int, moveSliders: Boolean, moveHex: Boolean) {
        values[slot.ordinal] = value or 0xFF000000.toInt()
        refreshControls(moveSliders = moveSliders, moveHex = moveHex)
        refreshPreview()
    }

    private fun refreshAll() {
        generateButton.setText(if (editDark) R.string.skin_generate_dark else R.string.skin_generate_light)
        refreshControls(moveSliders = true, moveHex = true)
        refreshPreview()
    }

    private fun refreshControls(moveSliders: Boolean, moveHex: Boolean) {
        val value = values[slot.ordinal]
        syncing = true
        if (moveHex) {
            hexInput.setText(SkinColor.hex(value))
            hexLayout.error = null
        }
        if (moveSliders) {
            val hsl = SkinColorMath.toHsl(value)
            hueSlider.value = hsl.hue.coerceIn(0f, 360f)
            saturationSlider.value = (hsl.saturation * 100f).coerceIn(0f, 100f)
            lightnessSlider.value = (hsl.lightness * 100f).coerceIn(0f, 100f)
        }
        syncing = false
        hexLayout.startIconDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(20.dp, 20.dp)
            setColor(value)
            setStroke(1.dp, color(R.attr.inkNoteEditorBorder))
        }
        hexLayout.setStartIconTintList(null)
        slotTitle.text = getString(
            R.string.skin_editing_slot,
            getString(if (editDark) R.string.skin_dark else R.string.skin_light),
            getString(slot.label)
        )
    }

    private fun refreshPreview() {
        val palette = palette()
        preview.render(palette, slot)
        val issues = SkinContrast.issues(palette).associateBy { it.index }
        chips.forEach { it.render(values[it.slot.ordinal], it.slot == slot, it.slot.ordinal in issues) }
        val issue = issues[slot.ordinal]
        contrastLabel.text = when {
            issue != null -> getString(R.string.skin_low_contrast, issue.ratio, issue.minimum)
            slot == SkinSlot.Background || slot == SkinSlot.Surface || slot == SkinSlot.Outline ->
                if (issues.isEmpty()) getString(R.string.skin_readability_ok)
                else getString(R.string.skin_readability_issues, issues.size)
            else -> getString(
                R.string.skin_contrast_ok,
                minOf(
                    SkinColorMath.contrast(values[slot.ordinal], palette.background),
                    SkinColorMath.contrast(values[slot.ordinal], palette.surface)
                )
            )
        }
        contrastLabel.setTextColor(
            if (issue != null || (slot.ordinal <= 1 && issues.isNotEmpty())) color(R.attr.inkNoteErrorText)
            else color(R.attr.inkNoteTextSecondary)
        )
    }

    /** One swatch per palette slot; built once and recolored in place while sliders move. */
    private inner class SlotChip(val slot: SkinSlot) {
        private val swatch = View(this@SkinEditorActivity)
        private val label = TextView(this@SkinEditorActivity).apply {
            textSize = 11f
            maxLines = 1
            setTextColor(color(R.attr.inkNoteTextSecondary))
        }
        val view = LinearLayout(this@SkinEditorActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(6.dp, 6.dp, 6.dp, 6.dp)
            contentDescription = getString(R.string.skin_edit_slot, getString(slot.label))
            setOnClickListener { selectSlot(slot) }
            addView(swatch, LinearLayout.LayoutParams(30.dp, 30.dp))
            addView(label, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 4.dp })
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 4.dp }
        }

        fun render(value: Int, selected: Boolean, warning: Boolean) {
            view.background = GradientDrawable().apply {
                cornerRadius = 12.dp.toFloat()
                setColor(if (selected) color(R.attr.inkNoteCardBackground) else 0)
                if (selected) setStroke(2.dp, color(androidx.appcompat.R.attr.colorPrimary))
            }
            swatch.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(value)
                setStroke(
                    if (warning) 2.dp else 1.dp,
                    if (warning) color(R.attr.inkNoteErrorText) else color(R.attr.inkNoteEditorBorder)
                )
            }
            label.text = getString(slot.label) + if (warning) " ⚠" else ""
        }
    }

    private fun generateFromOtherMode() {
        val generated = SkinGenerator.counterpart(palette(if (editDark) light else dark), toDark = editDark)
        val target = generated.values.toIntArray()
        if (editDark) dark = target else light = target
        refreshAll()
        toast(getString(R.string.skin_generated))
    }

    private fun draft(): Skin = Skin(nameInput.text.toString().trim(), palette(light), palette(dark))

    private fun save() {
        runCatching {
            val preferences = SkinPreferences(this)
            val saved = preferences.saveToLibrary(draft(), replacing)
            preferences.apply(saved)
            original = SkinJson.encode(saved)
            toast(getString(R.string.skin_saved_applied, saved.name))
            finish()
        }.onFailure {
            toast(getString(R.string.skin_failed, it.message ?: getString(R.string.unknown_error)))
        }
    }

    /** Edits only exist in this screen until saved; ask before dropping them. */
    private fun leave() {
        val current = runCatching { SkinJson.encode(draft()) }.getOrNull()
        if (current == original) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.skin_discard_title)
            .setMessage(R.string.skin_discard_message)
            .setPositiveButton(R.string.skin_discard) { _, _ -> finish() }
            .setNeutralButton(R.string.skin_save_apply) { _, _ -> save() }
            .setNegativeButton(R.string.skin_keep_editing, null)
            .show()
    }

    private fun color(attribute: Int) = ThemeColors.resolve(this, attribute)
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putIntArray(STATE_LIGHT, light)
        outState.putIntArray(STATE_DARK, dark)
        outState.putBoolean(STATE_EDIT_DARK, editDark)
        outState.putInt(STATE_SLOT, slot.ordinal)
        outState.putString(STATE_NAME, nameInput.text.toString())
        super.onSaveInstanceState(outState)
    }

    companion object {
        private const val EXTRA_SKIN = "skin_json"
        private const val EXTRA_REPLACING = "replacing_name"
        private const val EXTRA_NIGHT = "edit_night"
        private const val STATE_LIGHT = "light"
        private const val STATE_DARK = "dark"
        private const val STATE_EDIT_DARK = "edit_dark"
        private const val STATE_SLOT = "slot"
        private const val STATE_NAME = "name"

        fun intent(context: Context, skin: Skin, replacing: String?, night: Boolean): Intent =
            Intent(context, SkinEditorActivity::class.java)
                .putExtra(EXTRA_SKIN, SkinJson.encode(skin))
                .putExtra(EXTRA_REPLACING, replacing)
                .putExtra(EXTRA_NIGHT, night)
    }
}

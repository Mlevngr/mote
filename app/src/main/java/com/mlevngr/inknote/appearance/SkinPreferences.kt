package com.mlevngr.inknote.appearance

import android.content.Context
import android.content.res.Configuration
import androidx.core.content.edit

class SkinPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("skin", Context.MODE_PRIVATE)
    val enabled: Boolean get() = preferences.getBoolean("enabled", false)
    val revision: String get() = if (enabled) preferences.getString("json", "").orEmpty() else ""
    fun saved(): Skin = preferences.getString("json", null)
        ?.let { runCatching { SkinJson.decode(it) }.getOrNull() } ?: Skin.Default
    fun active(): Skin? = if (enabled) saved() else null
    fun apply(skin: Skin) {
        preferences.edit { putString("json", SkinJson.encode(skin)); putBoolean("enabled", true) }
    }
    fun disable() { preferences.edit { putBoolean("enabled", false) } }

    /** The user's own skins, in the order they were created. */
    fun library(): List<Skin> {
        val stored = preferences.getString(KEY_LIBRARY, null)
        if (stored == null) {
            // Before the gallery existed there was exactly one editable skin; keep it.
            val legacy = preferences.getString("json", null)
                ?.let { runCatching { SkinJson.decode(it) }.getOrNull() }
            return SkinLibraryCodec.decode(legacy?.let { listOf(SkinJson.encode(it)) }.orEmpty())
        }
        return SkinLibraryCodec.decode(SkinLibraryCodec.split(stored))
    }

    /**
     * Stores [skin] in the library, replacing the entry named [replacing] when editing one.
     * @return the skin as saved; its name gets a " (2)" style suffix if it would collide.
     */
    fun saveToLibrary(skin: Skin, replacing: String? = null): Skin {
        val (updated, saved) = SkinLibraryCodec.upsert(library(), skin, replacing)
        preferences.edit { putString(KEY_LIBRARY, SkinLibraryCodec.join(updated.map(SkinJson::encode))) }
        return saved
    }

    fun deleteFromLibrary(name: String) {
        val remaining = library().filterNot { it.name == name }
        preferences.edit { putString(KEY_LIBRARY, SkinLibraryCodec.join(remaining.map(SkinJson::encode))) }
    }

    companion object {
        private const val KEY_LIBRARY = "library"

        fun palette(context: Context): SkinPalette? = SkinPreferences(context).active()?.palette(
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        )
    }
}

/** Pure list handling for the skin library, kept separate so it can be unit tested. */
object SkinLibraryCodec {
    const val MAX_SKINS = 30

    // Encoded skins escape every control character, so a record separator never occurs inside one.
    private const val SEPARATOR = '\u001E'

    fun join(encoded: List<String>): String = encoded.joinToString(SEPARATOR.toString())
    fun split(stored: String): List<String> = if (stored.isEmpty()) emptyList() else stored.split(SEPARATOR)

    fun decode(encoded: List<String>): List<Skin> =
        encoded.mapNotNull { runCatching { SkinJson.decode(it) }.getOrNull() }.distinctBy(Skin::name)

    fun upsert(library: List<Skin>, skin: Skin, replacing: String?): Pair<List<Skin>, Skin> {
        val others = library.filterNot { it.name == replacing }
        val name = uniqueName(skin.name, others.map(Skin::name).toSet())
        val saved = skin.copy(name = name)
        val index = library.indexOfFirst { it.name == replacing }
        val updated = if (index >= 0) {
            library.toMutableList().apply { set(index, saved) }
        } else {
            require(library.size < MAX_SKINS) { "最多保存 $MAX_SKINS 套皮肤，请先删除不用的皮肤" }
            library + saved
        }
        return updated to saved
    }

    fun uniqueName(requested: String, taken: Set<String>): String {
        if (requested !in taken) return requested
        var counter = 2
        while (true) {
            val suffix = " ($counter)"
            val candidate = requested.take(64 - suffix.length) + suffix
            if (candidate !in taken) return candidate
            counter++
        }
    }
}

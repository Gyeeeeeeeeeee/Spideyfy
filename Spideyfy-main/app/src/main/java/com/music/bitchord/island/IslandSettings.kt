package com.music.bitchord.island

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Pengaturan Dynamic Island dan lirik layar kunci SpideyFy.
 *
 * Disimpan di SharedPreferences sendiri supaya tidak mengganggu AppSettings
 * bawaan, dan supaya update dari BitChord asli tidak bentrok.
 */
object IslandSettings {
    private const val PREFS = "spideyfy_island"
    private const val K_ENABLED = "island_enabled"
    private const val K_LYRICS = "island_lyrics"
    private const val K_THEME = "island_theme"
    private const val K_LOCK = "lock_lyrics"
    private const val K_LOCK_STYLE = "lock_style"

    private var prefs: SharedPreferences? = null

    /** Dynamic Island muncul saat app ditinggal. Bawaan mati; hidup lewat Pengaturan. */
    val enabled = MutableStateFlow(false)

    /** Lirik yang sedang dinyanyikan tampil di pil kecil. */
    val lyrics = MutableStateFlow(true)

    /** "glass" (Liquid Glass, bawaan), "spidey" (merah-biru) atau "dark" (hitam). */
    val theme = MutableStateFlow("glass")

    /** Lirik + kontrol musik di atas layar kunci. */
    val lockLyrics = MutableStateFlow(false)

    /** "classic" atau "webtype" (lirik kinetik). */
    val lockStyle = MutableStateFlow("classic")

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        enabled.value = p.getBoolean(K_ENABLED, false)
        lyrics.value = p.getBoolean(K_LYRICS, true)
        theme.value = normalizeTheme(p.getString(K_THEME, "glass"))
        lockLyrics.value = p.getBoolean(K_LOCK, false)
        lockStyle.value = if (p.getString(K_LOCK_STYLE, "classic") == "webtype") "webtype" else "classic"
    }

    private fun normalizeTheme(value: String?): String = when (value) {
        "dark" -> "dark"
        "spidey" -> "spidey"
        else -> "glass"
    }

    fun setEnabled(value: Boolean) {
        enabled.value = value
        prefs?.edit()?.putBoolean(K_ENABLED, value)?.apply()
    }

    fun setLyrics(value: Boolean) {
        lyrics.value = value
        prefs?.edit()?.putBoolean(K_LYRICS, value)?.apply()
    }

    fun setTheme(value: String) {
        val v = normalizeTheme(value)
        theme.value = v
        prefs?.edit()?.putString(K_THEME, v)?.apply()
    }

    fun setLockLyrics(value: Boolean) {
        lockLyrics.value = value
        prefs?.edit()?.putBoolean(K_LOCK, value)?.apply()
    }

    fun setLockStyle(value: String) {
        val v = if (value == "webtype") "webtype" else "classic"
        lockStyle.value = v
        prefs?.edit()?.putString(K_LOCK_STYLE, v)?.apply()
    }
}

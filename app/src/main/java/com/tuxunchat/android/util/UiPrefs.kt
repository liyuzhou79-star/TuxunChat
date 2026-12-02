package com.tuxunchat.android.util

import android.content.Context
import java.util.Locale

/**
 * UI-shell preferences that must be readable synchronously before
 * the first frame (design card §17.4): the in-app language and the
 * font-size choice. They live in plain SharedPreferences because
 * MainActivity.attachBaseContext has to read them before any
 * DataStore flow can emit. Everything else stays in SettingsStore.
 */
object UiPrefs {

    private const val FILE = "ui_prefs"
    private const val KEY_LANGUAGE = "app_language"
    private const val KEY_FONT_SCALE = "font_scale"
    private const val KEY_DARK_MODE = "dark_mode"

    const val LANG_ZH = "zh"
    const val LANG_EN = "en"

    const val DARK_SYSTEM = "system"
    const val DARK_LIGHT = "light"
    const val DARK_DARK = "dark"

    const val FONT_SCALE_STANDARD = 1.0f
    const val FONT_SCALE_LARGE = 1.15f
    const val FONT_SCALE_EXTRA_LARGE = 1.3f

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The chosen UI language; Simplified Chinese is the default. */
    fun language(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE, LANG_ZH) ?: LANG_ZH

    fun setLanguage(context: Context, language: String) {
        prefs(context).edit().putString(KEY_LANGUAGE, language).apply()
    }

    fun fontScale(context: Context): Float =
        prefs(context).getFloat(KEY_FONT_SCALE, FONT_SCALE_STANDARD)

    fun setFontScale(context: Context, scale: Float) {
        prefs(context).edit().putFloat(KEY_FONT_SCALE, scale).apply()
    }

    /** The chosen appearance: [DARK_SYSTEM] (default), [DARK_LIGHT] or [DARK_DARK]. */
    fun getDarkMode(context: Context): String =
        prefs(context).getString(KEY_DARK_MODE, DARK_SYSTEM) ?: DARK_SYSTEM

    fun setDarkMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_DARK_MODE, mode).apply()
    }

    /**
     * Builds a listener that reports dark-mode changes (§73 F1).
     *
     * The appearance choice used to be write-only in-process:
     * MainActivity re-read it in onResume, so a tap in settings
     * changed nothing until the app had been backgrounded and
     * foregrounded again. The activity registers the returned
     * listener and holds it in a field — SharedPreferences keeps
     * only a WEAK reference to its listeners, so an unheld
     * listener would be garbage-collected and the live link lost.
     */
    fun darkModeListener(
        onChanged: (String) -> Unit
    ): android.content.SharedPreferences.OnSharedPreferenceChangeListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { shared, key ->
            if (key == KEY_DARK_MODE) {
                onChanged(shared.getString(KEY_DARK_MODE, DARK_SYSTEM) ?: DARK_SYSTEM)
            }
        }

    /** Registers a listener built by [darkModeListener] on the UI prefs file. */
    fun registerDarkModeListener(
        context: Context,
        listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener
    ) {
        prefs(context).registerOnSharedPreferenceChangeListener(listener)
    }

    fun localeFor(language: String): Locale =
        if (language == LANG_EN) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE
}

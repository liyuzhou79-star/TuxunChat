package com.tuxunchat.android.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Small user preferences: haptics master switch + appearance. */
class SettingsStore(context: Context) {

    private val store = context.applicationContext.dataStore

    val vibrationEnabled: Flow<Boolean> =
        store.data.map { it[KEY_VIBRATION] ?: true }

    val dynamicColor: Flow<Boolean> =
        store.data.map { it[KEY_DYNAMIC_COLOR] ?: false }

    suspend fun setVibrationEnabled(value: Boolean) {
        store.edit { it[KEY_VIBRATION] = value }
    }

    suspend fun setDynamicColor(value: Boolean) {
        store.edit { it[KEY_DYNAMIC_COLOR] = value }
    }

    private companion object {
        val KEY_VIBRATION = booleanPreferencesKey("vibration_enabled")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
    }
}

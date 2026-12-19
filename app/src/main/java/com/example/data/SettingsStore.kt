package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.saraPrefsDataStore by preferencesDataStore(name = "sara_ai_settings")

class SettingsStore(private val context: Context) {
    private val keyLanguage = stringPreferencesKey("language")
    private val keyVoice = stringPreferencesKey("voice_name")
    private val keyTheme = stringPreferencesKey("theme_mode")
    private val keyKidsStars = intPreferencesKey("kids_stars")

    val settingsFlow: Flow<AppSettings> = context.saraPrefsDataStore.data.map { prefs ->
        AppSettings(
            language = AppLanguage.fromCode(prefs[keyLanguage]),
            voice = SaraVoice.fromApiName(prefs[keyVoice]),
            themeMode = prefs[keyTheme] ?: "system",
            kidsStars = prefs[keyKidsStars] ?: 0
        )
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.saraPrefsDataStore.edit { prefs ->
            prefs[keyLanguage] = language.code
        }
    }

    suspend fun setVoice(voice: SaraVoice) {
        context.saraPrefsDataStore.edit { prefs ->
            prefs[keyVoice] = voice.apiName
        }
    }

    suspend fun setThemeMode(themeMode: String) {
        val safe = if (themeMode in listOf("system", "light", "dark")) themeMode else "system"
        context.saraPrefsDataStore.edit { prefs ->
            prefs[keyTheme] = safe
        }
    }

    suspend fun addKidsStar(delta: Int = 1) {
        context.saraPrefsDataStore.edit { prefs ->
            val current = prefs[keyKidsStars] ?: 0
            prefs[keyKidsStars] = (current + delta).coerceIn(0, 100000)
        }
    }
}

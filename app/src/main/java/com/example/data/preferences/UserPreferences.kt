package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppLanguage
import com.example.domain.model.PerformanceMode
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.voiceEasyDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "voice_easy_preferences",
)

data class UserPrefs(
    val appLanguage: AppLanguage = AppLanguage.ARABIC,
    val recognitionLanguage: String = "ar",
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    val performanceMode: PerformanceMode = PerformanceMode.BALANCED,
    val saveOriginalAudio: Boolean = false,
    val autoSaveTranscriptions: Boolean = true,
)

class UserPreferencesRepository(private val dataStore: DataStore<Preferences>) {

    constructor(context: Context) : this(context.applicationContext.voiceEasyDataStore)

    private object Keys {
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val RECOGNITION_LANGUAGE = stringPreferencesKey("recognition_language")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PERFORMANCE_MODE = stringPreferencesKey("performance_mode")
        val SAVE_ORIGINAL_AUDIO = booleanPreferencesKey("save_original_audio")
        val AUTO_SAVE = booleanPreferencesKey("auto_save_transcriptions")
    }

    val preferences: Flow<UserPrefs> = dataStore.data.map { prefs ->
        UserPrefs(
            appLanguage = AppLanguage.fromCode(prefs[Keys.APP_LANGUAGE] ?: AppLanguage.ARABIC.code),
            recognitionLanguage = prefs[Keys.RECOGNITION_LANGUAGE] ?: "ar",
            themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE] ?: ThemeMode.LIGHT.key),
            performanceMode = PerformanceMode.fromKey(
                prefs[Keys.PERFORMANCE_MODE] ?: PerformanceMode.BALANCED.key,
            ),
            saveOriginalAudio = prefs[Keys.SAVE_ORIGINAL_AUDIO] ?: false,
            autoSaveTranscriptions = prefs[Keys.AUTO_SAVE] ?: true,
        )
    }

    suspend fun setAppLanguage(language: AppLanguage) {
        dataStore.edit { it[Keys.APP_LANGUAGE] = language.code }
    }

    suspend fun setRecognitionLanguage(langCode: String) {
        dataStore.edit { it[Keys.RECOGNITION_LANGUAGE] = langCode }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = mode.key }
    }

    suspend fun setPerformanceMode(mode: PerformanceMode) {
        dataStore.edit { it[Keys.PERFORMANCE_MODE] = mode.key }
    }

    suspend fun setSaveOriginalAudio(enabled: Boolean) {
        dataStore.edit { it[Keys.SAVE_ORIGINAL_AUDIO] = enabled }
    }

    suspend fun setAutoSaveTranscriptions(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_SAVE] = enabled }
    }

    suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }
}

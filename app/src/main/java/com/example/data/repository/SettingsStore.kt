package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.voice.VoiceLanguageOption
import com.example.domain.voice.VoiceSettings
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.vivaDataStore: DataStore<Preferences> by preferencesDataStore(name = "viva_settings")

data class VivaPreferences(
    val reducedMotion: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val confirmSensitiveActions: Boolean = true,
    val voice: VoiceSettings = VoiceSettings(),
)

data class ComposerDraftState(
    val draftText: String = "",
    val activeConversationId: String? = null,
    val composerOpen: Boolean = false,
)

class SettingsStore(private val context: Context) {
    private object Keys {
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val CONFIRM_SENSITIVE = booleanPreferencesKey("confirm_sensitive_actions")
        val COMPOSER_DRAFT_TEXT = stringPreferencesKey("composer_draft_text")
        val LAST_ACTIVE_CHAT_ID = stringPreferencesKey("last_active_chat_id")
        val COMPOSER_OPEN = booleanPreferencesKey("composer_open")

        val VOICE_SPEAK_RESPONSES = booleanPreferencesKey("voice_speak_responses")
        val VOICE_AUTO_SEND = booleanPreferencesKey("voice_auto_send")
        val VOICE_LANGUAGE = stringPreferencesKey("voice_language")
        val VOICE_TTS_VOICE_NAME = stringPreferencesKey("voice_tts_voice_name")
        val VOICE_SPEECH_RATE = floatPreferencesKey("voice_speech_rate")
        val VOICE_PITCH = floatPreferencesKey("voice_pitch")
        val VOICE_CONTINUOUS_MODE = booleanPreferencesKey("voice_continuous_mode")
    }

    val preferences: Flow<VivaPreferences> = context.vivaDataStore.data
        .catch { ex ->
            if (ex is IOException) emit(emptyPreferences()) else throw ex
        }
        .map { prefs ->
            VivaPreferences(
                reducedMotion = prefs[Keys.REDUCED_MOTION] ?: false,
                hapticsEnabled = prefs[Keys.HAPTICS_ENABLED] ?: true,
                confirmSensitiveActions = prefs[Keys.CONFIRM_SENSITIVE] ?: true,
                voice = VoiceSettings(
                    speakResponses = prefs[Keys.VOICE_SPEAK_RESPONSES] ?: true,
                    autoSendAfterRecognition = prefs[Keys.VOICE_AUTO_SEND] ?: true,
                    language = VoiceLanguageOption.fromId(prefs[Keys.VOICE_LANGUAGE]),
                    selectedTtsVoiceName = prefs[Keys.VOICE_TTS_VOICE_NAME]?.takeIf { it.isNotBlank() },
                    speechRate = (prefs[Keys.VOICE_SPEECH_RATE] ?: VoiceSettings.DEFAULT_SPEECH_RATE)
                        .coerceIn(VoiceSettings.MIN_SPEECH_RATE, VoiceSettings.MAX_SPEECH_RATE),
                    pitch = (prefs[Keys.VOICE_PITCH] ?: VoiceSettings.DEFAULT_PITCH)
                        .coerceIn(VoiceSettings.MIN_PITCH, VoiceSettings.MAX_PITCH),
                    continuousModeEnabled = prefs[Keys.VOICE_CONTINUOUS_MODE] ?: false,
                ),
            )
        }

    suspend fun loadDraftState(): ComposerDraftState {
        val prefs = context.vivaDataStore.data
            .catch { ex -> if (ex is IOException) emit(emptyPreferences()) else throw ex }
            .first()
        return ComposerDraftState(
            draftText = prefs[Keys.COMPOSER_DRAFT_TEXT].orEmpty(),
            activeConversationId = prefs[Keys.LAST_ACTIVE_CHAT_ID]?.takeIf { it.isNotBlank() },
            composerOpen = prefs[Keys.COMPOSER_OPEN] ?: false,
        )
    }

    suspend fun saveDraftText(text: String) {
        context.vivaDataStore.edit { prefs ->
            if (text.isEmpty()) {
                prefs.remove(Keys.COMPOSER_DRAFT_TEXT)
            } else {
                prefs[Keys.COMPOSER_DRAFT_TEXT] = text
            }
        }
    }

    suspend fun saveSessionFocus(activeConversationId: String?, composerOpen: Boolean) {
        context.vivaDataStore.edit { prefs ->
            if (activeConversationId.isNullOrBlank()) {
                prefs.remove(Keys.LAST_ACTIVE_CHAT_ID)
            } else {
                prefs[Keys.LAST_ACTIVE_CHAT_ID] = activeConversationId
            }
            prefs[Keys.COMPOSER_OPEN] = composerOpen
        }
    }

    suspend fun setReducedMotion(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.REDUCED_MOTION] = enabled }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.HAPTICS_ENABLED] = enabled }
    }

    suspend fun setConfirmSensitiveActions(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.CONFIRM_SENSITIVE] = enabled }
    }

    suspend fun setSpeakResponses(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_SPEAK_RESPONSES] = enabled }
    }

    suspend fun setAutoSendAfterRecognition(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_AUTO_SEND] = enabled }
    }

    suspend fun setVoiceLanguage(language: VoiceLanguageOption) {
        context.vivaDataStore.edit { it[Keys.VOICE_LANGUAGE] = language.id }
    }

    suspend fun setSelectedTtsVoiceName(voiceName: String?) {
        context.vivaDataStore.edit { prefs ->
            if (voiceName.isNullOrBlank()) {
                prefs.remove(Keys.VOICE_TTS_VOICE_NAME)
            } else {
                prefs[Keys.VOICE_TTS_VOICE_NAME] = voiceName
            }
        }
    }

    suspend fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(VoiceSettings.MIN_SPEECH_RATE, VoiceSettings.MAX_SPEECH_RATE)
        context.vivaDataStore.edit { it[Keys.VOICE_SPEECH_RATE] = clamped }
    }

    suspend fun setPitch(pitch: Float) {
        val clamped = pitch.coerceIn(VoiceSettings.MIN_PITCH, VoiceSettings.MAX_PITCH)
        context.vivaDataStore.edit { it[Keys.VOICE_PITCH] = clamped }
    }

    suspend fun setContinuousVoiceMode(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_CONTINUOUS_MODE] = enabled }
    }
}

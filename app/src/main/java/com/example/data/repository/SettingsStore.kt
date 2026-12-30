package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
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
}

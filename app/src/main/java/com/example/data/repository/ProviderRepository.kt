package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.security.CredentialVault
import com.example.domain.provider.ActiveProviderHandle
import com.example.domain.provider.ProviderConfig
import com.example.domain.provider.ProviderConnectionState
import com.example.domain.provider.ProviderDraft
import com.example.domain.provider.ProviderProtocol
import com.example.domain.provider.ProviderSetupMode
import com.example.domain.provider.SavedTestStatus
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.providersDataStore: DataStore<Preferences> by preferencesDataStore(name = "viva_providers")

/**
 * Source of truth for saved provider metadata (DataStore, zero secrets)
 * paired with Keystore-encrypted API credentials (CredentialVault).
 */
interface ProviderStore {
    val providers: Flow<List<ProviderConfig>>
    val activeProviderId: Flow<String?>
    val activeProvider: Flow<ProviderConfig?>
    suspend fun getActiveProviderHandle(): ActiveProviderHandle?
    suspend fun saveProvider(draft: ProviderDraft, normalizedBaseUrl: String): ProviderConfig
    suspend fun duplicateProvider(id: String): ProviderConfig?
    suspend fun deleteProvider(id: String): Boolean
    suspend fun setActiveProvider(id: String)
    suspend fun recordTestOutcome(providerId: String, state: ProviderConnectionState)
    suspend fun loadApiKeyForTesting(providerId: String): String?
}

class ProviderRepository(
    context: Context,
    private val credentialVault: CredentialVault,
) : ProviderStore {

    private val dataStore = context.applicationContext.providersDataStore

    private object Keys {
        val PROVIDERS_JSON = stringPreferencesKey("providers_json")
        val ACTIVE_PROVIDER_ID = stringPreferencesKey("active_provider_id")
    }

    override val providers: Flow<List<ProviderConfig>> = dataStore.data
        .catch { ex -> if (ex is IOException) emit(emptyPreferences()) else throw ex }
        .map { prefs ->
            decodeProviders(prefs[Keys.PROVIDERS_JSON])
                .map { config -> config.copy(hasApiKey = credentialVault.hasKey(config.id)) }
                .sortedByDescending { it.updatedAt }
        }

    override val activeProviderId: Flow<String?> = dataStore.data
        .catch { ex -> if (ex is IOException) emit(emptyPreferences()) else throw ex }
        .map { prefs -> prefs[Keys.ACTIVE_PROVIDER_ID]?.takeIf { it.isNotBlank() } }

    override val activeProvider: Flow<ProviderConfig?> = combine(
        providers,
        activeProviderId,
    ) { list, activeId ->
        if (activeId == null) null else list.firstOrNull { it.id == activeId }
    }

    override suspend fun getActiveProviderHandle(): ActiveProviderHandle? {
        val current = activeProvider.first() ?: return null
        return ActiveProviderHandle(
            config = current,
            loadApiKey = { credentialVault.getKey(current.id) },
        )
    }

    override suspend fun saveProvider(draft: ProviderDraft, normalizedBaseUrl: String): ProviderConfig {
        val id = draft.editingId ?: UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val timeout = draft.timeoutInput.trim().toIntOrNull()
            ?.coerceIn(ProviderConfig.MIN_TIMEOUT_SECONDS, ProviderConfig.MAX_TIMEOUT_SECONDS)
            ?: ProviderConfig.DEFAULT_TIMEOUT_SECONDS
        val temperature = draft.temperatureInput.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
        val maxTokens = draft.maxTokensInput.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()

        // Credential update semantics:
        // - If user modified key field: save new key (or delete if blank).
        // - If user explicitly requested clearing: delete stored key.
        // - Otherwise (editing without touching key field): keep existing encrypted key untouched.
        when {
            draft.clearStoredKey -> credentialVault.deleteKey(id)
            draft.keyModified -> {
                val newKey = draft.apiKeyInput.trim()
                if (newKey.isEmpty()) credentialVault.deleteKey(id) else credentialVault.saveKey(id, newKey)
            }
            !draft.isEditing && draft.apiKeyInput.isNotBlank() -> {
                credentialVault.saveKey(id, draft.apiKeyInput.trim())
            }
        }

        val hasStoredKey = credentialVault.hasKey(id)
        val newConfig = ProviderConfig(
            id = id,
            displayName = draft.displayName.trim(),
            protocol = draft.protocol,
            setupMode = draft.setupMode,
            presetId = if (draft.setupMode == ProviderSetupMode.DIRECT) draft.presetId else null,
            baseUrl = normalizedBaseUrl,
            modelId = draft.modelId.trim(),
            timeoutSeconds = timeout,
            temperature = temperature,
            maxOutputTokens = maxTokens,
            allowLocalHttp = draft.allowLocalHttp,
            supportsVisionInput = draft.supportsVisionInput,
            hasApiKey = hasStoredKey,
            // Saving/editing resets test status so stale success is never assumed valid
            lastTestStatus = SavedTestStatus.UNTESTED,
            lastTestMessage = null,
            lastTestedAt = null,
            lastTestedModel = null,
            updatedAt = now,
        )

        dataStore.edit { prefs ->
            val list = decodeProviders(prefs[Keys.PROVIDERS_JSON]).toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx >= 0) {
                list[idx] = newConfig
            } else {
                list.add(newConfig)
            }
            prefs[Keys.PROVIDERS_JSON] = encodeProviders(list)
            val currentActive = prefs[Keys.ACTIVE_PROVIDER_ID]
            if (currentActive.isNullOrBlank()) {
                prefs[Keys.ACTIVE_PROVIDER_ID] = id
            }
        }
        return newConfig
    }

    override suspend fun duplicateProvider(id: String): ProviderConfig? {
        var created: ProviderConfig? = null
        dataStore.edit { prefs ->
            val list = decodeProviders(prefs[Keys.PROVIDERS_JSON]).toMutableList()
            val original = list.firstOrNull { it.id == id } ?: return@edit
            val newId = UUID.randomUUID().toString()
            val copiedKey = credentialVault.copyKey(sourceProviderId = original.id, targetProviderId = newId)
            val copy = original.copy(
                id = newId,
                displayName = "${original.displayName} (Copy)".take(64),
                hasApiKey = copiedKey,
                lastTestStatus = SavedTestStatus.UNTESTED,
                lastTestMessage = null,
                lastTestedAt = null,
                lastTestedModel = null,
                updatedAt = System.currentTimeMillis(),
            )
            list.add(copy)
            prefs[Keys.PROVIDERS_JSON] = encodeProviders(list)
            created = copy
        }
        return created
    }

    override suspend fun deleteProvider(id: String): Boolean {
        var deletedWasActive = false
        credentialVault.deleteKey(id)
        dataStore.edit { prefs ->
            val list = decodeProviders(prefs[Keys.PROVIDERS_JSON]).toMutableList()
            val removed = list.removeAll { it.id == id }
            if (!removed) return@edit
            prefs[Keys.PROVIDERS_JSON] = encodeProviders(list)
            if (prefs[Keys.ACTIVE_PROVIDER_ID] == id) {
                deletedWasActive = true
                prefs.remove(Keys.ACTIVE_PROVIDER_ID)
            }
        }
        return deletedWasActive
    }

    override suspend fun setActiveProvider(id: String) {
        dataStore.edit { prefs ->
            val list = decodeProviders(prefs[Keys.PROVIDERS_JSON])
            if (list.any { it.id == id }) {
                prefs[Keys.ACTIVE_PROVIDER_ID] = id
            }
        }
    }

    override suspend fun recordTestOutcome(providerId: String, state: ProviderConnectionState) {
        dataStore.edit { prefs ->
            val list = decodeProviders(prefs[Keys.PROVIDERS_JSON]).toMutableList()
            val idx = list.indexOfFirst { it.id == providerId }
            if (idx < 0) return@edit
            val current = list[idx]
            val updated = when (state) {
                is ProviderConnectionState.Connected -> current.copy(
                    lastTestStatus = SavedTestStatus.CONNECTED,
                    lastTestMessage = state.detail,
                    lastTestedAt = state.testedAtMillis,
                    lastTestedModel = state.modelId,
                )
                is ProviderConnectionState.InvalidCredentials -> current.copy(
                    lastTestStatus = SavedTestStatus.FAILED,
                    lastTestMessage = state.message,
                    lastTestedAt = System.currentTimeMillis(),
                )
                is ProviderConnectionState.InvalidUrlOrModel -> current.copy(
                    lastTestStatus = SavedTestStatus.FAILED,
                    lastTestMessage = state.message,
                    lastTestedAt = System.currentTimeMillis(),
                )
                is ProviderConnectionState.Offline -> current.copy(
                    lastTestStatus = SavedTestStatus.FAILED,
                    lastTestMessage = state.message,
                    lastTestedAt = System.currentTimeMillis(),
                )
                is ProviderConnectionState.Timeout -> current.copy(
                    lastTestStatus = SavedTestStatus.FAILED,
                    lastTestMessage = state.message,
                    lastTestedAt = System.currentTimeMillis(),
                )
                is ProviderConnectionState.RateLimited -> current.copy(
                    lastTestStatus = SavedTestStatus.FAILED,
                    lastTestMessage = state.message,
                    lastTestedAt = System.currentTimeMillis(),
                )
                is ProviderConnectionState.ServerError -> current.copy(
                    lastTestStatus = SavedTestStatus.FAILED,
                    lastTestMessage = state.message,
                    lastTestedAt = System.currentTimeMillis(),
                )
                ProviderConnectionState.Idle,
                is ProviderConnectionState.Testing,
                -> current
            }
            list[idx] = updated
            prefs[Keys.PROVIDERS_JSON] = encodeProviders(list)
        }
    }

    override suspend fun loadApiKeyForTesting(providerId: String): String? =
        credentialVault.getKey(providerId)

    companion object {
        // Pure encoding/decoding kept internal for JVM unit verification
        internal fun encodeProviders(list: List<ProviderConfig>): String {
            val array = JSONArray()
            for (p in list) {
                val obj = JSONObject().apply {
                    put("id", p.id)
                    put("displayName", p.displayName)
                    put("protocol", p.protocol.name)
                    put("setupMode", p.setupMode.name)
                    if (p.presetId != null) put("presetId", p.presetId)
                    put("baseUrl", p.baseUrl)
                    put("modelId", p.modelId)
                    put("timeoutSeconds", p.timeoutSeconds)
                    if (p.temperature != null) put("temperature", p.temperature)
                    if (p.maxOutputTokens != null) put("maxOutputTokens", p.maxOutputTokens)
                    put("allowLocalHttp", p.allowLocalHttp)
                    if (p.supportsVisionInput != null) put("supportsVisionInput", p.supportsVisionInput)
                    put("lastTestStatus", p.lastTestStatus.name)
                    if (p.lastTestMessage != null) put("lastTestMessage", p.lastTestMessage)
                    if (p.lastTestedAt != null) put("lastTestedAt", p.lastTestedAt)
                    if (p.lastTestedModel != null) put("lastTestedModel", p.lastTestedModel)
                    put("updatedAt", p.updatedAt)
                    // Intentionally NEVER serializes apiKey
                }
                array.put(obj)
            }
            return array.toString()
        }

        internal fun decodeProviders(json: String?): List<ProviderConfig> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(json)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                        val protocol = runCatching {
                            ProviderProtocol.valueOf(obj.optString("protocol"))
                        }.getOrDefault(ProviderProtocol.OPENAI_COMPATIBLE)
                        val setupMode = runCatching {
                            ProviderSetupMode.valueOf(obj.optString("setupMode"))
                        }.getOrDefault(ProviderSetupMode.DIRECT)
                        val lastStatus = runCatching {
                            SavedTestStatus.valueOf(obj.optString("lastTestStatus"))
                        }.getOrDefault(SavedTestStatus.UNTESTED)

                        add(
                            ProviderConfig(
                                id = id,
                                displayName = obj.optString("displayName", "Custom"),
                                protocol = protocol,
                                setupMode = setupMode,
                                presetId = obj.optString("presetId").takeIf { it.isNotBlank() },
                                baseUrl = obj.optString("baseUrl"),
                                modelId = obj.optString("modelId"),
                                timeoutSeconds = obj.optInt(
                                    "timeoutSeconds",
                                    ProviderConfig.DEFAULT_TIMEOUT_SECONDS,
                                ).coerceIn(ProviderConfig.MIN_TIMEOUT_SECONDS, ProviderConfig.MAX_TIMEOUT_SECONDS),
                                temperature = if (obj.has("temperature") && !obj.isNull("temperature")) {
                                    obj.optDouble("temperature")
                                } else null,
                                maxOutputTokens = if (obj.has("maxOutputTokens") && !obj.isNull("maxOutputTokens")) {
                                    obj.optInt("maxOutputTokens")
                                } else null,
                                allowLocalHttp = obj.optBoolean("allowLocalHttp", false),
                                supportsVisionInput = if (obj.has("supportsVisionInput") && !obj.isNull("supportsVisionInput")) {
                                    obj.optBoolean("supportsVisionInput")
                                } else null,
                                lastTestStatus = lastStatus,
                                lastTestMessage = obj.optString("lastTestMessage").takeIf { it.isNotBlank() },
                                lastTestedAt = if (obj.has("lastTestedAt") && !obj.isNull("lastTestedAt")) {
                                    obj.optLong("lastTestedAt")
                                } else null,
                                lastTestedModel = obj.optString("lastTestedModel").takeIf { it.isNotBlank() },
                                updatedAt = obj.optLong("updatedAt", 0L),
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

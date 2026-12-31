package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.files.AnalysisRoute
import com.example.domain.files.AttachmentLimits
import com.example.domain.files.AttachmentState
import com.example.domain.files.DraftAttachment
import com.example.domain.files.ExtractionMethod
import com.example.domain.files.FileSettingsBundle
import com.example.domain.files.PageRangeSelection
import com.example.domain.files.SupportedFileType
import com.example.domain.files.VisionFileProviderConfig
import com.example.domain.provider.ProviderPreset
import com.example.domain.voice.ApiVoiceSettingsBundle
import com.example.domain.voice.SttProviderConfig
import com.example.domain.voice.TtsProviderConfig
import com.example.domain.voice.VoiceAudioFormat
import com.example.domain.voice.VoiceBehaviorSettings
import com.example.domain.voice.VoiceLanguageOption
import com.example.domain.voice.VoiceProviderType
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.vivaDataStore: DataStore<Preferences> by preferencesDataStore(name = "viva_settings")

data class VivaPreferences(
    val reducedMotion: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val confirmSensitiveActions: Boolean = true,
    val voice: ApiVoiceSettingsBundle = ApiVoiceSettingsBundle(),
    val files: FileSettingsBundle = FileSettingsBundle(),
)

data class ComposerDraftState(
    val draftText: String = "",
    val activeConversationId: String? = null,
    val composerOpen: Boolean = false,
    val draftAttachments: List<DraftAttachment> = emptyList(),
)

/**
 * Persists non-secret app preferences, API voice role settings, and file analysis limits/routes in DataStore.
 * Dedicated STT/TTS/Vision API keys are NEVER stored here — they live encrypted in AndroidKeystoreCredentialVault.
 */
class SettingsStore(private val context: Context) {
    private object Keys {
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val CONFIRM_SENSITIVE = booleanPreferencesKey("confirm_sensitive_actions")
        val COMPOSER_DRAFT_TEXT = stringPreferencesKey("composer_draft_text")
        val LAST_ACTIVE_CHAT_ID = stringPreferencesKey("last_active_chat_id")
        val COMPOSER_OPEN = booleanPreferencesKey("composer_open")

        // STT Role Settings (no secrets)
        val STT_PROVIDER_TYPE = stringPreferencesKey("api_stt_provider_type")
        val STT_USE_CHAT_CREDS = booleanPreferencesKey("api_stt_use_chat_creds")
        val STT_BASE_URL = stringPreferencesKey("api_stt_base_url")
        val STT_MODEL_ID = stringPreferencesKey("api_stt_model_id")
        val STT_LANGUAGE = stringPreferencesKey("api_stt_language")
        val STT_TIMEOUT_SEC = intPreferencesKey("api_stt_timeout_sec")
        val STT_ALLOW_LOCAL_HTTP = booleanPreferencesKey("api_stt_allow_local_http")

        // TTS Role Settings (no secrets)
        val TTS_PROVIDER_TYPE = stringPreferencesKey("api_tts_provider_type")
        val TTS_USE_CHAT_CREDS = booleanPreferencesKey("api_tts_use_chat_creds")
        val TTS_BASE_URL = stringPreferencesKey("api_tts_base_url")
        val TTS_MODEL_ID = stringPreferencesKey("api_tts_model_id")
        val TTS_VOICE_ID = stringPreferencesKey("api_tts_voice_id")
        val TTS_OUTPUT_FORMAT = stringPreferencesKey("api_tts_output_format")
        val TTS_SPEED = floatPreferencesKey("api_tts_speed")
        val TTS_PITCH = floatPreferencesKey("api_tts_pitch")
        val TTS_TIMEOUT_SEC = intPreferencesKey("api_tts_timeout_sec")
        val TTS_ALLOW_LOCAL_HTTP = booleanPreferencesKey("api_tts_allow_local_http")

        // Voice Behavior & First-Use Privacy Disclosures
        val VOICE_AUTO_SEND = booleanPreferencesKey("api_voice_auto_send")
        val VOICE_AUTO_PLAY = booleanPreferencesKey("api_voice_auto_play")
        val VOICE_MAX_RECORDING_SEC = intPreferencesKey("api_voice_max_recording_sec")
        val VOICE_SPOKEN_PROGRESS = booleanPreferencesKey("api_voice_spoken_progress")
        val VOICE_STOP_ON_LEAVE = booleanPreferencesKey("api_voice_stop_on_leave")
        val VOICE_STT_PRIVACY_ACCEPTED = booleanPreferencesKey("api_voice_stt_privacy_accepted")
        val VOICE_TTS_PRIVACY_ACCEPTED = booleanPreferencesKey("api_voice_tts_privacy_accepted")

        // Phase 5: File Attachments, Processing Limits & Separate Vision Provider (no secrets)
        val COMPOSER_DRAFT_ATTACHMENTS_JSON = stringPreferencesKey("composer_draft_attachments_json")
        val FILE_MAX_PER_FILE_BYTES = longPreferencesKey("file_max_per_file_bytes")
        val FILE_MAX_TOTAL_DRAFT_BYTES = longPreferencesKey("file_max_total_draft_bytes")
        val FILE_MAX_PDF_PAGES = intPreferencesKey("file_max_pdf_pages")
        val FILE_MAX_EXTRACTED_CHARS = intPreferencesKey("file_max_extracted_chars")
        val FILE_DELETE_TEMP_AFTER_RESPONSE = booleanPreferencesKey("file_delete_temp_after_response")
        val FILE_ENABLE_OCR_FALLBACK = booleanPreferencesKey("file_enable_ocr_fallback")
        val FILE_PRIVACY_ACCEPTED = booleanPreferencesKey("file_privacy_disclosure_accepted")
        val VISION_PROVIDER_PRIVACY_ACCEPTED = booleanPreferencesKey("vision_provider_privacy_accepted")
        val FILE_VISION_ENABLED = booleanPreferencesKey("file_vision_enabled")
        val FILE_VISION_DISPLAY_NAME = stringPreferencesKey("file_vision_display_name")
        val FILE_VISION_BASE_URL = stringPreferencesKey("file_vision_base_url")
        val FILE_VISION_MODEL_ID = stringPreferencesKey("file_vision_model_id")
        val FILE_VISION_ALLOW_LOCAL_HTTP = booleanPreferencesKey("file_vision_allow_local_http")
        val FILE_VISION_TIMEOUT_SEC = intPreferencesKey("file_vision_timeout_sec")
    }

    val preferences: Flow<VivaPreferences> = context.vivaDataStore.data
        .catch { ex ->
            if (ex is IOException) emit(emptyPreferences()) else throw ex
        }
        .map { prefs ->
            val sttProvider = VoiceProviderType.fromId(prefs[Keys.STT_PROVIDER_TYPE])
            val ttsProvider = VoiceProviderType.fromId(prefs[Keys.TTS_PROVIDER_TYPE])
            val supportedTtsFormats = VoiceAudioFormat.supportedForTts(ttsProvider)
            val savedFormat = prefs[Keys.TTS_OUTPUT_FORMAT]?.let { VoiceAudioFormat.fromId(it) }
            val resolvedFormat = if (savedFormat != null && savedFormat in supportedTtsFormats) {
                savedFormat
            } else {
                supportedTtsFormats.first()
            }

            val perFileMin = AttachmentLimits.MIN_PER_FILE_MB * 1024L * 1024L
            val perFileMax = AttachmentLimits.MAX_PER_FILE_MB * 1024L * 1024L
            val totalMin = AttachmentLimits.MIN_TOTAL_DRAFT_MB * 1024L * 1024L
            val totalMax = AttachmentLimits.MAX_TOTAL_DRAFT_MB * 1024L * 1024L

            VivaPreferences(
                reducedMotion = prefs[Keys.REDUCED_MOTION] ?: false,
                hapticsEnabled = prefs[Keys.HAPTICS_ENABLED] ?: true,
                confirmSensitiveActions = prefs[Keys.CONFIRM_SENSITIVE] ?: true,
                voice = ApiVoiceSettingsBundle(
                    stt = SttProviderConfig(
                        providerType = sttProvider,
                        useChatProviderCredentials = prefs[Keys.STT_USE_CHAT_CREDS] ?: true,
                        baseUrl = prefs[Keys.STT_BASE_URL]?.takeIf { it.isNotBlank() }
                            ?: sttProvider.defaultSttBaseUrl,
                        modelId = prefs[Keys.STT_MODEL_ID]?.takeIf { it.isNotBlank() }
                            ?: sttProvider.suggestedSttModel,
                        language = VoiceLanguageOption.fromId(prefs[Keys.STT_LANGUAGE]),
                        timeoutSeconds = (prefs[Keys.STT_TIMEOUT_SEC] ?: SttProviderConfig.DEFAULT_TIMEOUT_SECONDS)
                            .coerceIn(SttProviderConfig.MIN_TIMEOUT_SECONDS, SttProviderConfig.MAX_TIMEOUT_SECONDS),
                        allowLocalHttp = prefs[Keys.STT_ALLOW_LOCAL_HTTP] ?: false,
                    ),
                    tts = TtsProviderConfig(
                        providerType = ttsProvider,
                        useChatProviderCredentials = prefs[Keys.TTS_USE_CHAT_CREDS] ?: true,
                        baseUrl = prefs[Keys.TTS_BASE_URL]?.takeIf { it.isNotBlank() }
                            ?: ttsProvider.defaultTtsBaseUrl,
                        modelId = prefs[Keys.TTS_MODEL_ID]?.takeIf { it.isNotBlank() }
                            ?: ttsProvider.suggestedTtsModel,
                        voiceId = prefs[Keys.TTS_VOICE_ID] ?: ttsProvider.suggestedVoiceId,
                        outputFormat = resolvedFormat,
                        speed = (prefs[Keys.TTS_SPEED] ?: TtsProviderConfig.DEFAULT_SPEED)
                            .coerceIn(TtsProviderConfig.MIN_SPEED, TtsProviderConfig.MAX_SPEED),
                        pitch = (prefs[Keys.TTS_PITCH] ?: TtsProviderConfig.DEFAULT_PITCH)
                            .coerceIn(TtsProviderConfig.MIN_PITCH, TtsProviderConfig.MAX_PITCH),
                        timeoutSeconds = (prefs[Keys.TTS_TIMEOUT_SEC] ?: TtsProviderConfig.DEFAULT_TIMEOUT_SECONDS)
                            .coerceIn(TtsProviderConfig.MIN_TIMEOUT_SECONDS, TtsProviderConfig.MAX_TIMEOUT_SECONDS),
                        allowLocalHttp = prefs[Keys.TTS_ALLOW_LOCAL_HTTP] ?: false,
                    ),
                    behavior = VoiceBehaviorSettings(
                        autoSendTranscript = prefs[Keys.VOICE_AUTO_SEND] ?: true,
                        autoPlayAssistantAudio = prefs[Keys.VOICE_AUTO_PLAY] ?: true,
                        maxRecordingDurationSeconds = (prefs[Keys.VOICE_MAX_RECORDING_SEC]
                            ?: VoiceBehaviorSettings.DEFAULT_MAX_RECORDING_SECONDS)
                            .coerceIn(
                                VoiceBehaviorSettings.MIN_MAX_RECORDING_SECONDS,
                                VoiceBehaviorSettings.MAX_MAX_RECORDING_SECONDS,
                            ),
                        spokenProgressUpdates = prefs[Keys.VOICE_SPOKEN_PROGRESS] ?: false,
                        stopAudioOnLeaveScreen = prefs[Keys.VOICE_STOP_ON_LEAVE] ?: true,
                        sttPrivacyDisclosureAccepted = prefs[Keys.VOICE_STT_PRIVACY_ACCEPTED] ?: false,
                        ttsPrivacyDisclosureAccepted = prefs[Keys.VOICE_TTS_PRIVACY_ACCEPTED] ?: false,
                    ),
                ),
                files = FileSettingsBundle(
                    limits = AttachmentLimits(
                        maxPerFileBytes = (prefs[Keys.FILE_MAX_PER_FILE_BYTES]
                            ?: AttachmentLimits.DEFAULT_MAX_FILE_BYTES).coerceIn(perFileMin, perFileMax),
                        maxTotalDraftBytes = (prefs[Keys.FILE_MAX_TOTAL_DRAFT_BYTES]
                            ?: AttachmentLimits.DEFAULT_MAX_TOTAL_DRAFT_BYTES).coerceIn(totalMin, totalMax),
                        maxPdfPagesToProcess = (prefs[Keys.FILE_MAX_PDF_PAGES]
                            ?: AttachmentLimits.DEFAULT_MAX_PDF_PAGES)
                            .coerceIn(AttachmentLimits.MIN_PDF_PAGES, AttachmentLimits.MAX_PDF_PAGES),
                        maxExtractedCharsPerFile = (prefs[Keys.FILE_MAX_EXTRACTED_CHARS]
                            ?: AttachmentLimits.DEFAULT_MAX_EXTRACTED_CHARS)
                            .coerceIn(AttachmentLimits.MIN_EXTRACTED_CHARS, AttachmentLimits.MAX_EXTRACTED_CHARS),
                        deleteTempFilesAfterResponse = prefs[Keys.FILE_DELETE_TEMP_AFTER_RESPONSE] ?: true,
                        enableOcrFallback = prefs[Keys.FILE_ENABLE_OCR_FALLBACK] ?: true,
                        filePrivacyDisclosureAccepted = prefs[Keys.FILE_PRIVACY_ACCEPTED] ?: false,
                        visionProviderPrivacyAccepted = prefs[Keys.VISION_PROVIDER_PRIVACY_ACCEPTED] ?: false,
                    ),
                    visionProvider = VisionFileProviderConfig(
                        enabled = prefs[Keys.FILE_VISION_ENABLED] ?: false,
                        displayName = prefs[Keys.FILE_VISION_DISPLAY_NAME]?.takeIf { it.isNotBlank() }
                            ?: "Vision Provider",
                        baseUrl = prefs[Keys.FILE_VISION_BASE_URL]?.takeIf { it.isNotBlank() }
                            ?: ProviderPreset.ALL.first().baseUrl,
                        modelId = prefs[Keys.FILE_VISION_MODEL_ID]?.takeIf { it.isNotBlank() }
                            ?: "gemini-2.5-flash",
                        allowLocalHttp = prefs[Keys.FILE_VISION_ALLOW_LOCAL_HTTP] ?: false,
                        timeoutSeconds = (prefs[Keys.FILE_VISION_TIMEOUT_SEC] ?: 45).coerceIn(5, 120),
                    ),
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
            draftAttachments = decodeDraftAttachments(prefs[Keys.COMPOSER_DRAFT_ATTACHMENTS_JSON]),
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

    suspend fun saveDraftAttachments(attachments: List<DraftAttachment>) {
        val persistable = attachments.filter {
            it.state == AttachmentState.READY ||
                it.state == AttachmentState.ATTACHED_TO_DRAFT ||
                it.state == AttachmentState.FAILED
        }
        context.vivaDataStore.edit { prefs ->
            if (persistable.isEmpty()) {
                prefs.remove(Keys.COMPOSER_DRAFT_ATTACHMENTS_JSON)
            } else {
                prefs[Keys.COMPOSER_DRAFT_ATTACHMENTS_JSON] = encodeDraftAttachments(persistable)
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

    // ---- STT Role Settings ----

    suspend fun saveSttConfig(config: SttProviderConfig) {
        context.vivaDataStore.edit { prefs ->
            prefs[Keys.STT_PROVIDER_TYPE] = config.providerType.id
            prefs[Keys.STT_USE_CHAT_CREDS] = config.useChatProviderCredentials
            prefs[Keys.STT_BASE_URL] = config.baseUrl.trim()
            prefs[Keys.STT_MODEL_ID] = config.modelId.trim()
            prefs[Keys.STT_LANGUAGE] = config.language.id
            prefs[Keys.STT_TIMEOUT_SEC] = config.timeoutSeconds
                .coerceIn(SttProviderConfig.MIN_TIMEOUT_SECONDS, SttProviderConfig.MAX_TIMEOUT_SECONDS)
            prefs[Keys.STT_ALLOW_LOCAL_HTTP] = config.allowLocalHttp
        }
    }

    // ---- TTS Role Settings ----

    suspend fun saveTtsConfig(config: TtsProviderConfig) {
        context.vivaDataStore.edit { prefs ->
            prefs[Keys.TTS_PROVIDER_TYPE] = config.providerType.id
            prefs[Keys.TTS_USE_CHAT_CREDS] = config.useChatProviderCredentials
            prefs[Keys.TTS_BASE_URL] = config.baseUrl.trim()
            prefs[Keys.TTS_MODEL_ID] = config.modelId.trim()
            prefs[Keys.TTS_VOICE_ID] = config.voiceId.trim()
            prefs[Keys.TTS_OUTPUT_FORMAT] = config.outputFormat.id
            prefs[Keys.TTS_SPEED] = config.speed.coerceIn(TtsProviderConfig.MIN_SPEED, TtsProviderConfig.MAX_SPEED)
            prefs[Keys.TTS_PITCH] = config.pitch.coerceIn(TtsProviderConfig.MIN_PITCH, TtsProviderConfig.MAX_PITCH)
            prefs[Keys.TTS_TIMEOUT_SEC] = config.timeoutSeconds
                .coerceIn(TtsProviderConfig.MIN_TIMEOUT_SECONDS, TtsProviderConfig.MAX_TIMEOUT_SECONDS)
            prefs[Keys.TTS_ALLOW_LOCAL_HTTP] = config.allowLocalHttp
        }
    }

    // ---- Voice Behavior Settings ----

    suspend fun setVoiceAutoSend(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_AUTO_SEND] = enabled }
    }

    suspend fun setVoiceAutoPlay(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_AUTO_PLAY] = enabled }
    }

    suspend fun setVoiceMaxRecordingSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            VoiceBehaviorSettings.MIN_MAX_RECORDING_SECONDS,
            VoiceBehaviorSettings.MAX_MAX_RECORDING_SECONDS,
        )
        context.vivaDataStore.edit { it[Keys.VOICE_MAX_RECORDING_SEC] = clamped }
    }

    suspend fun setVoiceSpokenProgressUpdates(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_SPOKEN_PROGRESS] = enabled }
    }

    suspend fun setVoiceStopAudioOnLeaveScreen(enabled: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_STOP_ON_LEAVE] = enabled }
    }

    suspend fun setSttPrivacyDisclosureAccepted(accepted: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_STT_PRIVACY_ACCEPTED] = accepted }
    }

    suspend fun setTtsPrivacyDisclosureAccepted(accepted: Boolean) {
        context.vivaDataStore.edit { it[Keys.VOICE_TTS_PRIVACY_ACCEPTED] = accepted }
    }

    // ---- Phase 5: File Limits, Vision Provider & Privacy Disclosures ----

    suspend fun saveAttachmentLimits(limits: AttachmentLimits) {
        val perFileMin = AttachmentLimits.MIN_PER_FILE_MB * 1024L * 1024L
        val perFileMax = AttachmentLimits.MAX_PER_FILE_MB * 1024L * 1024L
        val totalMin = AttachmentLimits.MIN_TOTAL_DRAFT_MB * 1024L * 1024L
        val totalMax = AttachmentLimits.MAX_TOTAL_DRAFT_MB * 1024L * 1024L
        context.vivaDataStore.edit { prefs ->
            prefs[Keys.FILE_MAX_PER_FILE_BYTES] = limits.maxPerFileBytes.coerceIn(perFileMin, perFileMax)
            prefs[Keys.FILE_MAX_TOTAL_DRAFT_BYTES] = limits.maxTotalDraftBytes.coerceIn(totalMin, totalMax)
            prefs[Keys.FILE_MAX_PDF_PAGES] = limits.maxPdfPagesToProcess
                .coerceIn(AttachmentLimits.MIN_PDF_PAGES, AttachmentLimits.MAX_PDF_PAGES)
            prefs[Keys.FILE_MAX_EXTRACTED_CHARS] = limits.maxExtractedCharsPerFile
                .coerceIn(AttachmentLimits.MIN_EXTRACTED_CHARS, AttachmentLimits.MAX_EXTRACTED_CHARS)
            prefs[Keys.FILE_DELETE_TEMP_AFTER_RESPONSE] = limits.deleteTempFilesAfterResponse
            prefs[Keys.FILE_ENABLE_OCR_FALLBACK] = limits.enableOcrFallback
        }
    }

    suspend fun saveVisionFileProvider(config: VisionFileProviderConfig) {
        context.vivaDataStore.edit { prefs ->
            prefs[Keys.FILE_VISION_ENABLED] = config.enabled
            prefs[Keys.FILE_VISION_DISPLAY_NAME] = config.displayName.trim().ifEmpty { "Vision Provider" }
            prefs[Keys.FILE_VISION_BASE_URL] = config.baseUrl.trim()
            prefs[Keys.FILE_VISION_MODEL_ID] = config.modelId.trim()
            prefs[Keys.FILE_VISION_ALLOW_LOCAL_HTTP] = config.allowLocalHttp
            prefs[Keys.FILE_VISION_TIMEOUT_SEC] = config.timeoutSeconds.coerceIn(5, 120)
        }
    }

    suspend fun setFilePrivacyDisclosureAccepted(accepted: Boolean) {
        context.vivaDataStore.edit { it[Keys.FILE_PRIVACY_ACCEPTED] = accepted }
    }

    suspend fun setVisionProviderPrivacyAccepted(accepted: Boolean) {
        context.vivaDataStore.edit { it[Keys.VISION_PROVIDER_PRIVACY_ACCEPTED] = accepted }
    }

    companion object {
        internal fun encodeDraftAttachments(list: List<DraftAttachment>): String {
            val array = JSONArray()
            for (att in list) {
                val obj = JSONObject().apply {
                    put("id", att.id)
                    put("sourceUriString", att.sourceUriString)
                    put("displayName", att.displayName)
                    put("extension", att.extension)
                    put("mimeType", att.mimeType)
                    put("detectedTypeId", att.detectedType.id)
                    put("sizeBytes", att.sizeBytes)
                    put("state", att.state.name)
                    put("extractionMethod", att.extractionMethod.name)
                    put("analysisRoute", att.analysisRoute.name)
                    put("ocrUsed", att.ocrUsed)
                    put("ocrWarnings", JSONArray(att.ocrWarnings))
                    put("pagesProcessed", att.pagesProcessed)
                    put("totalPages", att.totalPages)
                    att.selectedPageRange?.let {
                        put("startPage", it.startPage)
                        put("endPage", it.endPage)
                    }
                    put("bytesProcessed", att.bytesProcessed)
                    put("extractedChars", att.extractedChars)
                    put("estimatedTokens", att.estimatedTokens)
                    put("isTruncated", att.isTruncated)
                    if (att.truncationNote != null) put("truncationNote", att.truncationNote)
                    put("scannedPdfDetected", att.scannedPdfDetected)
                    if (att.imageWidth != null) put("imageWidth", att.imageWidth)
                    if (att.imageHeight != null) put("imageHeight", att.imageHeight)
                    put("exifStripped", att.exifStripped)
                    if (att.workingCopyPath != null) put("workingCopyPath", att.workingCopyPath)
                    if (att.previewPath != null) put("previewPath", att.previewPath)
                    if (att.extractedText != null) put("extractedText", att.extractedText.take(12_000))
                    put("warnings", JSONArray(att.warnings))
                    if (att.errorMessage != null) put("errorMessage", att.errorMessage)
                    put("createdAt", att.createdAt)
                }
                array.put(obj)
            }
            return array.toString()
        }

        internal fun decodeDraftAttachments(json: String?): List<DraftAttachment> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                        val type = SupportedFileType.fromId(obj.optString("detectedTypeId")) ?: continue
                        val state = runCatching { AttachmentState.valueOf(obj.optString("state")) }
                            .getOrDefault(AttachmentState.ATTACHED_TO_DRAFT)
                        val method = runCatching { ExtractionMethod.valueOf(obj.optString("extractionMethod")) }
                            .getOrDefault(ExtractionMethod.NONE)
                        val route = runCatching { AnalysisRoute.valueOf(obj.optString("analysisRoute")) }
                            .getOrDefault(AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT)
                        val range = if (obj.has("startPage") && obj.has("endPage")) {
                            PageRangeSelection(obj.optInt("startPage", 1), obj.optInt("endPage", 1))
                        } else null

                        add(
                            DraftAttachment(
                                id = id,
                                sourceUriString = obj.optString("sourceUriString"),
                                displayName = obj.optString("displayName"),
                                extension = obj.optString("extension"),
                                mimeType = obj.optString("mimeType"),
                                detectedType = type,
                                sizeBytes = obj.optLong("sizeBytes", 0L),
                                state = state,
                                extractionMethod = method,
                                analysisRoute = route,
                                ocrUsed = obj.optBoolean("ocrUsed", false),
                                ocrWarnings = decodeStringArray(obj.optJSONArray("ocrWarnings")),
                                pagesProcessed = obj.optInt("pagesProcessed", 0),
                                totalPages = obj.optInt("totalPages", 0),
                                selectedPageRange = range,
                                bytesProcessed = obj.optLong("bytesProcessed", 0L),
                                extractedChars = obj.optInt("extractedChars", 0),
                                estimatedTokens = obj.optInt("estimatedTokens", 0),
                                isTruncated = obj.optBoolean("isTruncated", false),
                                truncationNote = obj.optString("truncationNote").takeIf { it.isNotBlank() },
                                scannedPdfDetected = obj.optBoolean("scannedPdfDetected", false),
                                imageWidth = if (obj.has("imageWidth") && !obj.isNull("imageWidth")) obj.optInt("imageWidth") else null,
                                imageHeight = if (obj.has("imageHeight") && !obj.isNull("imageHeight")) obj.optInt("imageHeight") else null,
                                exifStripped = obj.optBoolean("exifStripped", false),
                                workingCopyPath = obj.optString("workingCopyPath").takeIf { it.isNotBlank() },
                                previewPath = obj.optString("previewPath").takeIf { it.isNotBlank() },
                                extractedText = obj.optString("extractedText").takeIf { it.isNotBlank() },
                                warnings = decodeStringArray(obj.optJSONArray("warnings")),
                                errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() },
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            ),
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        private fun decodeStringArray(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i)
                    if (s.isNotBlank()) add(s)
                }
            }
        }
    }
}

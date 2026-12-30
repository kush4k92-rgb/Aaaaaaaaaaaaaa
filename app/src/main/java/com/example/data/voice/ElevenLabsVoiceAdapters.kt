package com.example.data.voice

import com.example.domain.voice.ResolvedVoiceCredentials
import com.example.domain.voice.SttAdapterOutcome
import com.example.domain.voice.SttAudioInput
import com.example.domain.voice.SttProviderConfig
import com.example.domain.voice.SttResult
import com.example.domain.voice.TtsAdapterOutcome
import com.example.domain.voice.TtsProviderConfig
import com.example.domain.voice.TtsVoiceInfo
import com.example.domain.voice.TtsVoicesOutcome
import com.example.domain.voice.VoiceAudioFormat
import com.example.domain.voice.VoicePipelineError
import com.example.domain.voice.VoiceProviderType
import com.example.domain.voice.VoiceStage
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

private val ELEVEN_JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

internal fun normalizeElevenLabsRootUrl(rawBase: String): String {
    var base = rawBase.trim().trimEnd('/')
    base = base.replace(Regex("/v1$", RegexOption.IGNORE_CASE), "")
    return base.trimEnd('/')
}

/**
 * ElevenLabs Speech-to-Text adapter (`POST {base}/v1/speech-to-text`).
 * Uses provider-correct `xi-api-key` header (NEVER OpenAI Bearer auth).
 */
class ElevenLabsSttAdapter(
    private val baseClient: OkHttpClient,
) : SpeechToTextAdapter {
    override val providerType: VoiceProviderType = VoiceProviderType.ELEVENLABS

    override fun validateConfiguration(
        config: SttProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): VoicePipelineError? {
        val (_, urlErr) = VoiceApiErrorMapper.normalizeVoiceBaseUrl(
            rawUrl = credentials.baseUrl,
            allowLocalHttp = credentials.allowLocalHttp,
            stage = VoiceStage.STT,
        )
        if (urlErr != null) return urlErr
        if (credentials.apiKey.isNullOrBlank()) {
            return VoiceApiErrorMapper.missingApiKeyError(VoiceStage.STT, config.useChatProviderCredentials)
        }
        if (config.modelId.isBlank()) {
            return VoicePipelineError(
                stage = VoiceStage.STT,
                code = "MISSING_MODEL",
                title = "ElevenLabs STT model ID missing",
                message = "Enter an ElevenLabs STT model ID (for example scribe_v1).",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
        }
        return null
    }

    override suspend fun transcribe(
        audio: SttAudioInput,
        config: SttProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): SttAdapterOutcome = withContext(Dispatchers.IO) {
        validateConfiguration(config, credentials)?.let { return@withContext SttAdapterOutcome.Failure(it) }
        val root = normalizeElevenLabsRootUrl(credentials.baseUrl)
        val url = "$root/v1/speech-to-text"

        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model_id", config.modelId.trim())
            .addFormDataPart(
                "file",
                audio.fileName,
                audio.bytes.toRequestBody(audio.mimeType.toMediaType()),
            )
            .apply {
                config.language.isoCode?.let { code ->
                    addFormDataPart("language_code", code)
                }
            }
            .build()

        val client = baseClient.newBuilder()
            .callTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url(url)
            .addHeader("xi-api-key", credentials.apiKey!!.trim())
            .post(multipart)
            .build()

        try {
            val response = client.newCall(request).awaitCancellable()
            response.use { res ->
                val rawBody = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val hint = VoiceApiErrorMapper.extractSafeProviderHint(rawBody)
                    return@withContext SttAdapterOutcome.Failure(
                        VoiceApiErrorMapper.mapHttpStatus(VoiceStage.STT, res.code, hint),
                    )
                }
                return@withContext parseElevenLabsSttResponse(rawBody, config.modelId.trim(), audio.durationMs)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return@withContext SttAdapterOutcome.Failure(
                VoiceApiErrorMapper.mapException(VoiceStage.STT, t, config.timeoutSeconds),
            )
        }
    }

    companion object {
        internal fun parseElevenLabsSttResponse(
            rawJson: String,
            modelId: String,
            fallbackDurationMs: Long,
        ): SttAdapterOutcome {
            if (rawJson.isBlank()) {
                return SttAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.STT,
                        code = "EMPTY_RESPONSE",
                        title = "Empty ElevenLabs STT response",
                        message = "ElevenLabs returned an empty transcription body.",
                    ),
                )
            }
            return runCatching {
                val obj = JSONObject(rawJson)
                val transcript = obj.optString("text", "").trim()
                if (transcript.isEmpty()) {
                    return@runCatching SttAdapterOutcome.Failure(
                        VoicePipelineError(
                            stage = VoiceStage.STT,
                            code = "NO_SPEECH",
                            title = "No speech detected",
                            message = "ElevenLabs returned an empty transcript.",
                            isRetryable = true,
                        ),
                    )
                }
                val langCode = obj.optString("language_code").takeIf { it.isNotBlank() }
                val langProb = if (obj.has("language_probability") && !obj.isNull("language_probability")) {
                    obj.optDouble("language_probability").takeIf { !it.isNaN() }
                } else {
                    null
                }
                SttAdapterOutcome.Success(
                    SttResult(
                        transcript = transcript,
                        detectedLanguage = langCode,
                        durationMs = fallbackDurationMs,
                        confidence = langProb,
                        providerType = VoiceProviderType.ELEVENLABS,
                        modelId = modelId,
                    ),
                )
            }.getOrElse {
                SttAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.STT,
                        code = "PARSE_ERROR",
                        title = "Invalid ElevenLabs STT response",
                        message = "Could not parse JSON from ElevenLabs speech-to-text.",
                    ),
                )
            }
        }
    }
}

/**
 * ElevenLabs Text-to-Speech adapter (`GET /v1/voices`, `POST /v1/text-to-speech/{voiceId}`).
 * Authenticates exclusively with `xi-api-key`.
 */
class ElevenLabsTtsAdapter(
    private val baseClient: OkHttpClient,
) : TextToSpeechAdapter {
    override val providerType: VoiceProviderType = VoiceProviderType.ELEVENLABS

    override fun validateConfiguration(
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): VoicePipelineError? {
        val (_, urlErr) = VoiceApiErrorMapper.normalizeVoiceBaseUrl(
            rawUrl = credentials.baseUrl,
            allowLocalHttp = credentials.allowLocalHttp,
            stage = VoiceStage.TTS,
        )
        if (urlErr != null) return urlErr
        if (credentials.apiKey.isNullOrBlank()) {
            return VoiceApiErrorMapper.missingApiKeyError(VoiceStage.TTS, config.useChatProviderCredentials)
        }
        if (config.voiceId.isBlank()) {
            return VoicePipelineError(
                stage = VoiceStage.TTS,
                code = "MISSING_VOICE",
                title = "ElevenLabs Voice ID missing",
                message = "Tap \"Load Voices\" or paste an ElevenLabs Voice ID in Settings → Voice & Audio.",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
        }
        return null
    }

    override suspend fun listVoices(
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsVoicesOutcome = withContext(Dispatchers.IO) {
        val (_, urlErr) = VoiceApiErrorMapper.normalizeVoiceBaseUrl(
            rawUrl = credentials.baseUrl,
            allowLocalHttp = credentials.allowLocalHttp,
            stage = VoiceStage.TTS,
        )
        if (urlErr != null) return@withContext TtsVoicesOutcome.Failure(urlErr)
        if (credentials.apiKey.isNullOrBlank()) {
            return@withContext TtsVoicesOutcome.Failure(
                VoiceApiErrorMapper.missingApiKeyError(VoiceStage.TTS, config.useChatProviderCredentials),
            )
        }

        val root = normalizeElevenLabsRootUrl(credentials.baseUrl)
        val request = Request.Builder()
            .url("$root/v1/voices")
            .addHeader("xi-api-key", credentials.apiKey.trim())
            .get()
            .build()

        val client = baseClient.newBuilder()
            .callTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        try {
            val response = client.newCall(request).awaitCancellable()
            response.use { res ->
                val rawBody = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val hint = VoiceApiErrorMapper.extractSafeProviderHint(rawBody)
                    return@withContext TtsVoicesOutcome.Failure(
                        VoiceApiErrorMapper.mapHttpStatus(VoiceStage.TTS, res.code, hint),
                    )
                }
                return@withContext parseElevenLabsVoices(rawBody)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return@withContext TtsVoicesOutcome.Failure(
                VoiceApiErrorMapper.mapException(VoiceStage.TTS, t, config.timeoutSeconds),
            )
        }
    }

    override suspend fun synthesize(
        text: String,
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsAdapterOutcome = withContext(Dispatchers.IO) {
        validateConfiguration(config, credentials)?.let { return@withContext TtsAdapterOutcome.Failure(it) }
        val root = normalizeElevenLabsRootUrl(credentials.baseUrl)
        val encodedVoiceId = URLEncoder.encode(config.voiceId.trim(), "UTF-8")
        val outputFormatParam = mapOutputFormat(config.outputFormat)
        val url = "$root/v1/text-to-speech/$encodedVoiceId?output_format=$outputFormatParam"

        val payload = buildElevenLabsTtsRequestJson(
            text = text.trim(),
            modelId = config.modelId.trim().ifBlank { VoiceProviderType.ELEVENLABS.suggestedTtsModel },
            speed = config.speed,
        )

        val client = baseClient.newBuilder()
            .callTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url(url)
            .addHeader("xi-api-key", credentials.apiKey!!.trim())
            .addHeader("Accept", if (config.outputFormat == VoiceAudioFormat.PCM) "application/octet-stream" else "audio/mpeg")
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody(ELEVEN_JSON_MEDIA))
            .build()

        try {
            val response = client.newCall(request).awaitCancellable()
            response.use { res ->
                val contentType = res.header("Content-Type")
                val bytes = res.body?.bytes() ?: ByteArray(0)
                if (!res.isSuccessful) {
                    val hint = VoiceApiErrorMapper.extractSafeProviderHint(bytes.toString(Charsets.UTF_8))
                    return@withContext TtsAdapterOutcome.Failure(
                        VoiceApiErrorMapper.mapHttpStatus(VoiceStage.TTS, res.code, hint),
                    )
                }
                return@withContext OpenAiTtsAdapter.parseBinarySpeechResponse(
                    bytes = bytes,
                    contentType = if (config.outputFormat == VoiceAudioFormat.PCM) "audio/pcm;rate=24000" else contentType,
                    requestedFormat = config.outputFormat,
                    providerType = VoiceProviderType.ELEVENLABS,
                    modelId = config.modelId.trim().ifBlank { VoiceProviderType.ELEVENLABS.suggestedTtsModel },
                    voiceId = config.voiceId.trim(),
                    defaultPcmSampleRateHz = 24_000,
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return@withContext TtsAdapterOutcome.Failure(
                VoiceApiErrorMapper.mapException(VoiceStage.TTS, t, config.timeoutSeconds),
            )
        }
    }

    companion object {
        internal fun mapOutputFormat(format: VoiceAudioFormat): String = when (format) {
            VoiceAudioFormat.PCM -> "pcm_24000"
            VoiceAudioFormat.OPUS -> "opus_48000_64"
            else -> "mp3_44100_128"
        }

        internal fun buildElevenLabsTtsRequestJson(
            text: String,
            modelId: String,
            speed: Float,
        ): String {
            return JSONObject().apply {
                put("text", text)
                put("model_id", modelId)
                if (speed != TtsProviderConfig.DEFAULT_SPEED) {
                    put(
                        "voice_settings",
                        JSONObject().put("speed", speed.coerceIn(0.7f, 1.2f).toDouble()),
                    )
                }
            }.toString()
        }

        internal fun parseElevenLabsVoices(rawJson: String): TtsVoicesOutcome {
            return runCatching {
                val root = JSONObject(rawJson)
                val arr = root.optJSONArray("voices") ?: return@runCatching TtsVoicesOutcome.Supported(emptyList())
                val list = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val id = obj.optString("voice_id").takeIf { it.isNotBlank() } ?: continue
                        val name = obj.optString("name").ifBlank { id }
                        val category = obj.optString("category").takeIf { it.isNotBlank() }
                        val lang = obj.optJSONObject("labels")?.optString("language")?.takeIf { it.isNotBlank() }
                        add(TtsVoiceInfo(voiceId = id, name = name, category = category, previewLanguage = lang))
                    }
                }
                TtsVoicesOutcome.Supported(list)
            }.getOrElse {
                TtsVoicesOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.TTS,
                        code = "PARSE_VOICES_FAILED",
                        title = "Could not load ElevenLabs voices",
                        message = "Failed to parse JSON response from /v1/voices.",
                    ),
                )
            }
        }
    }
}

package com.example.data.voice

import com.example.domain.voice.ResolvedVoiceCredentials
import com.example.domain.voice.SttAdapterOutcome
import com.example.domain.voice.SttAudioInput
import com.example.domain.voice.SttProviderConfig
import com.example.domain.voice.SttResult
import com.example.domain.voice.TtsAdapterOutcome
import com.example.domain.voice.TtsAudioResult
import com.example.domain.voice.TtsProviderConfig
import com.example.domain.voice.TtsVoicesOutcome
import com.example.domain.voice.VoiceAudioFormat
import com.example.domain.voice.VoiceAudioUtils
import com.example.domain.voice.VoicePipelineError
import com.example.domain.voice.VoiceProviderType
import com.example.domain.voice.VoiceStage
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

private val OPENAI_JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

internal fun normalizeOpenAiAudioBaseUrl(rawBase: String, suffixToStrip: String): String {
    var path = rawBase.trim().trimEnd('/')
    path = path.replace(Regex(Regex.escape(suffixToStrip) + "$", RegexOption.IGNORE_CASE), "")
    path = path.replace(Regex("/chat/completions$", RegexOption.IGNORE_CASE), "")
    return path.trimEnd('/')
}

/**
 * OpenAI-compatible Speech-to-Text adapter (`POST {base}/audio/transcriptions`).
 */
class OpenAiSttAdapter(
    private val baseClient: OkHttpClient,
) : SpeechToTextAdapter {
    override val providerType: VoiceProviderType = VoiceProviderType.OPENAI_COMPATIBLE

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
                title = "STT model ID missing",
                message = "Enter a transcription model ID (for example gpt-4o-mini-transcribe or whisper-1).",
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
        if (audio.bytes.isEmpty()) {
            return@withContext SttAdapterOutcome.Failure(
                VoicePipelineError(
                    stage = VoiceStage.STT,
                    code = "EMPTY_AUDIO",
                    title = "Empty recording",
                    message = "Recorded audio file is empty.",
                    isRetryable = false,
                ),
            )
        }

        val base = normalizeOpenAiAudioBaseUrl(credentials.baseUrl, "/audio/transcriptions")
        val url = "$base/audio/transcriptions"

        val multipartBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                audio.fileName,
                audio.bytes.toRequestBody(audio.mimeType.toMediaType()),
            )
            .addFormDataPart("model", config.modelId.trim())
            .addFormDataPart("response_format", "json")

        config.language.isoCode?.let { langCode ->
            multipartBuilder.addFormDataPart("language", langCode)
        }

        val client = baseClient.newBuilder()
            .callTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${credentials.apiKey!!.trim()}")
            .post(multipartBuilder.build())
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
                return@withContext parseOpenAiTranscriptionResponse(rawBody, config.modelId.trim(), audio.durationMs)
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
        internal fun parseOpenAiTranscriptionResponse(
            rawJson: String,
            modelId: String,
            fallbackDurationMs: Long,
        ): SttAdapterOutcome {
            if (rawJson.isBlank()) {
                return SttAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.STT,
                        code = "EMPTY_RESPONSE",
                        title = "Empty transcription response",
                        message = "Provider returned an empty transcription body.",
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
                            message = "The transcription API returned empty text. Try recording again.",
                            isRetryable = true,
                        ),
                    )
                }
                val detectedLang = obj.optString("language").takeIf { it.isNotBlank() }
                val durationSec = if (obj.has("duration") && !obj.isNull("duration")) obj.optDouble("duration") else null
                val durationMs = durationSec?.takeIf { !it.isNaN() && it > 0.0 }?.times(1000.0)?.toLong() ?: fallbackDurationMs

                SttAdapterOutcome.Success(
                    SttResult(
                        transcript = transcript,
                        detectedLanguage = detectedLang,
                        durationMs = durationMs,
                        confidence = null,
                        providerType = VoiceProviderType.OPENAI_COMPATIBLE,
                        modelId = modelId,
                    ),
                )
            }.getOrElse {
                SttAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.STT,
                        code = "PARSE_ERROR",
                        title = "Invalid transcription response",
                        message = "Could not parse JSON from /audio/transcriptions.",
                    ),
                )
            }
        }
    }
}

/**
 * OpenAI-compatible Text-to-Speech adapter (`POST {base}/audio/speech`).
 */
class OpenAiTtsAdapter(
    private val baseClient: OkHttpClient,
) : TextToSpeechAdapter {
    override val providerType: VoiceProviderType = VoiceProviderType.OPENAI_COMPATIBLE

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
        if (config.modelId.isBlank()) {
            return VoicePipelineError(
                stage = VoiceStage.TTS,
                code = "MISSING_MODEL",
                title = "TTS model ID missing",
                message = "Enter a speech model ID (for example gpt-4o-mini-tts or tts-1).",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
        }
        if (config.voiceId.isBlank()) {
            return VoicePipelineError(
                stage = VoiceStage.TTS,
                code = "MISSING_VOICE",
                title = "Voice ID missing",
                message = "Enter a voice name (for example alloy, ash, coral, nova, or sage).",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
        }
        return null
    }

    override suspend fun listVoices(
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsVoicesOutcome = TtsVoicesOutcome.Unsupported(
        "OpenAI-compatible speech APIs do not provide a standard /voices listing endpoint. Enter a documented voice name (e.g. alloy, ash, coral, nova, onyx, sage).",
    )

    override suspend fun synthesize(
        text: String,
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsAdapterOutcome = withContext(Dispatchers.IO) {
        validateConfiguration(config, credentials)?.let { return@withContext TtsAdapterOutcome.Failure(it) }
        val base = normalizeOpenAiAudioBaseUrl(credentials.baseUrl, "/audio/speech")
        val url = "$base/audio/speech"

        val formatWire = when (config.outputFormat) {
            VoiceAudioFormat.WAV -> "wav"
            VoiceAudioFormat.OPUS -> "opus"
            VoiceAudioFormat.PCM -> "pcm"
            else -> "mp3"
        }

        val bodyJson = JSONObject().apply {
            put("model", config.modelId.trim())
            put("input", text.trim())
            put("voice", config.voiceId.trim())
            put("response_format", formatWire)
            if (config.speed != TtsProviderConfig.DEFAULT_SPEED) {
                put("speed", config.speed.coerceIn(0.25f, 4.0f).toDouble())
            }
        }.toString()

        val client = baseClient.newBuilder()
            .callTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${credentials.apiKey!!.trim()}")
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toRequestBody(OPENAI_JSON_MEDIA))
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
                return@withContext parseBinarySpeechResponse(
                    bytes = bytes,
                    contentType = contentType,
                    requestedFormat = config.outputFormat,
                    providerType = VoiceProviderType.OPENAI_COMPATIBLE,
                    modelId = config.modelId.trim(),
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
        internal fun parseBinarySpeechResponse(
            bytes: ByteArray,
            contentType: String?,
            requestedFormat: VoiceAudioFormat,
            providerType: VoiceProviderType,
            modelId: String,
            voiceId: String,
            defaultPcmSampleRateHz: Int,
        ): TtsAdapterOutcome {
            if (bytes.isEmpty()) {
                return TtsAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.DECODE,
                        code = "EMPTY_AUDIO",
                        title = "Empty audio returned",
                        message = "The TTS API returned 0 bytes of audio.",
                    ),
                )
            }
            if (bytes.size > VoiceAudioUtils.MAX_TTS_AUDIO_BYTES) {
                return TtsAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.DECODE,
                        code = "AUDIO_TOO_LARGE",
                        title = "Returned audio too large",
                        message = "Audio response exceeded the safe playback size limit.",
                    ),
                )
            }
            if (VoiceAudioUtils.isLikelyTextOrJsonBody(bytes, contentType)) {
                val hint = VoiceApiErrorMapper.extractSafeProviderHint(bytes.toString(Charsets.UTF_8))
                return TtsAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.TTS,
                        code = "NON_AUDIO_RESPONSE",
                        title = "Unexpected non-audio TTS response",
                        message = "Provider returned text/JSON instead of binary audio${if (hint != null) " ($hint)" else ""}. Phone TTS is NOT used as a fallback.",
                        canEditVoiceSettings = true,
                        isUnsupportedCapability = true,
                    ),
                )
            }

            val resolvedFormat = VoiceAudioUtils.resolveAudioFormat(contentType, requestedFormat, bytes)
            val resolvedMime = contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotBlank() }
                ?: resolvedFormat.mimeType
            val sampleRate = if (resolvedFormat == VoiceAudioFormat.PCM) {
                VoiceAudioUtils.parsePcmSampleRateFromMime(contentType, defaultPcmSampleRateHz)
            } else {
                null
            }
            return TtsAdapterOutcome.Success(
                TtsAudioResult(
                    bytes = bytes,
                    mimeType = resolvedMime,
                    format = resolvedFormat,
                    encoding = if (resolvedFormat == VoiceAudioFormat.PCM) "pcm_s16le" else resolvedFormat.id,
                    sampleRateHz = sampleRate,
                    channels = 1,
                    bitsPerSample = 16,
                    providerType = providerType,
                    modelId = modelId,
                    voiceId = voiceId,
                ),
            )
        }
    }
}

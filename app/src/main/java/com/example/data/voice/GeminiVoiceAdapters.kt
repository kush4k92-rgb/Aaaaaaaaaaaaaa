package com.example.data.voice

import android.util.Base64
import com.example.domain.voice.Base64DecodeResult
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
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

internal fun normalizeGeminiNativeBaseUrl(rawBase: String): String {
    val trimmed = rawBase.trim().trimEnd('/')
    // If user shared Chat Provider URL pointing to Gemini's OpenAI-compat path, translate to native v1beta
    val withoutOpenAi = trimmed.replace(Regex("/openai/?$", RegexOption.IGNORE_CASE), "")
    return withoutOpenAi.trimEnd('/')
}

private fun cleanGeminiModelPath(rawModel: String): String =
    rawModel.trim().removePrefix("models/").trim()

/**
 * Gemini API Speech-to-Text adapter using native `generateContent` with inline audio bytes
 * and `x-goog-api-key` header (never leaks API key in URL query strings).
 */
class GeminiSttAdapter(
    private val baseClient: OkHttpClient,
) : SpeechToTextAdapter {
    override val providerType: VoiceProviderType = VoiceProviderType.GEMINI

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
                message = "Enter a Gemini audio-capable model ID (for example gemini-2.5-flash) in Voice & Audio.",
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
                    message = "Recorded audio file contained no data. Tap Mic and speak clearly.",
                    isRetryable = false,
                ),
            )
        }
        if (audio.bytes.size > VoiceAudioUtils.MAX_STT_UPLOAD_BYTES) {
            return@withContext SttAdapterOutcome.Failure(
                VoicePipelineError(
                    stage = VoiceStage.STT,
                    code = "AUDIO_TOO_LARGE",
                    title = "Recording too large",
                    message = "Audio exceeds the 20 MB upload guard. Shorten the recording duration.",
                    isRetryable = false,
                    canEditVoiceSettings = true,
                ),
            )
        }

        val nativeBase = normalizeGeminiNativeBaseUrl(credentials.baseUrl)
        val model = cleanGeminiModelPath(config.modelId)
        val url = "$nativeBase/models/$model:generateContent"
        val payload = buildGeminiSttRequestJson(
            audioBytes = audio.bytes,
            mimeType = audio.mimeType,
            languageHint = config.language.sttPromptHint,
        )

        val client = baseClient.newBuilder()
            .callTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", credentials.apiKey!!.trim())
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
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
                return@withContext parseGeminiSttResponse(rawBody, model, audio.durationMs)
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
        internal fun buildGeminiSttRequestJson(
            audioBytes: ByteArray,
            mimeType: String,
            languageHint: String,
        ): String {
            val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
            val prompt = buildString {
                append("Transcribe the spoken audio verbatim. Return ONLY the transcript text with no commentary, markdown, or quotation marks. ")
                append("If there is no intelligible speech, return an empty string. ")
                append(languageHint)
            }
            val textPart = JSONObject().put("text", prompt)
            val inlinePart = JSONObject().put(
                "inlineData",
                JSONObject()
                    .put("mimeType", mimeType)
                    .put("data", base64Audio),
            )
            val content = JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(textPart).put(inlinePart))
            val generationConfig = JSONObject()
                .put("temperature", 0.0)
            return JSONObject()
                .put("contents", JSONArray().put(content))
                .put("generationConfig", generationConfig)
                .toString()
        }

        internal fun parseGeminiSttResponse(
            rawJson: String,
            modelId: String,
            durationMs: Long,
        ): SttAdapterOutcome {
            if (rawJson.isBlank()) {
                return SttAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.STT,
                        code = "EMPTY_RESPONSE",
                        title = "Empty STT response",
                        message = "Gemini returned an empty response body.",
                    ),
                )
            }
            return runCatching {
                val root = JSONObject(rawJson)
                val candidates = root.optJSONArray("candidates")
                if (candidates == null || candidates.length() == 0) {
                    val blockReason = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    val msg = if (blockReason.isNotBlank()) {
                        "Gemini could not transcribe this audio ($blockReason)."
                    } else {
                        "Gemini returned no transcription candidates for this audio."
                    }
                    return@runCatching SttAdapterOutcome.Failure(
                        VoicePipelineError(
                            stage = VoiceStage.STT,
                            code = "NO_CANDIDATE",
                            title = "No transcript returned",
                            message = msg,
                        ),
                    )
                }
                val parts = candidates.getJSONObject(0)
                    .optJSONObject("content")
                    ?.optJSONArray("parts")
                val transcript = buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val txt = parts.getJSONObject(i).optString("text", "")
                            if (txt.isNotEmpty()) append(txt)
                        }
                    }
                }.trim()

                if (transcript.isEmpty()) {
                    return@runCatching SttAdapterOutcome.Failure(
                        VoicePipelineError(
                            stage = VoiceStage.STT,
                            code = "NO_SPEECH",
                            title = "No speech detected",
                            message = "The STT API returned an empty transcript. Speak closer to the mic or retry.",
                            isRetryable = true,
                        ),
                    )
                }
                SttAdapterOutcome.Success(
                    SttResult(
                        transcript = transcript,
                        detectedLanguage = null,
                        durationMs = durationMs,
                        confidence = null,
                        providerType = VoiceProviderType.GEMINI,
                        modelId = modelId,
                    ),
                )
            }.getOrElse {
                SttAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.STT,
                        code = "PARSE_ERROR",
                        title = "Invalid STT response format",
                        message = "Could not parse the JSON response returned by Gemini.",
                    ),
                )
            }
        }
    }
}

/**
 * Gemini API Text-to-Speech adapter using native `generateContent` with
 * `responseModalities: ["AUDIO"]` and strict Base64 PCM decoding.
 * Never plays text via Android TextToSpeech if the model fails or returns text.
 */
class GeminiTtsAdapter(
    private val baseClient: OkHttpClient,
) : TextToSpeechAdapter {
    override val providerType: VoiceProviderType = VoiceProviderType.GEMINI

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
                message = "Enter a Gemini TTS-capable model ID (for example gemini-2.5-flash-preview-tts) in Voice & Audio.",
                isRetryable = false,
                canEditVoiceSettings = true,
            )
        }
        if (config.voiceId.isBlank()) {
            return VoicePipelineError(
                stage = VoiceStage.TTS,
                code = "MISSING_VOICE",
                title = "Voice name missing",
                message = "Enter a Gemini prebuilt voice name (for example Kore, Puck, Zephyr, or Charon).",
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
        "Gemini TTS does not expose a dynamic /voices listing API. Enter a documented prebuilt voice name (e.g. Kore, Puck, Zephyr, Aoede, Charon).",
    )

    override suspend fun synthesize(
        text: String,
        config: TtsProviderConfig,
        credentials: ResolvedVoiceCredentials,
    ): TtsAdapterOutcome = withContext(Dispatchers.IO) {
        validateConfiguration(config, credentials)?.let { return@withContext TtsAdapterOutcome.Failure(it) }
        val cleanedText = text.trim()
        if (cleanedText.isEmpty()) {
            return@withContext TtsAdapterOutcome.Failure(
                VoicePipelineError(
                    stage = VoiceStage.TTS,
                    code = "EMPTY_TEXT",
                    title = "Nothing to synthesize",
                    message = "Text sent to TTS API was empty.",
                    isRetryable = false,
                ),
            )
        }

        val nativeBase = normalizeGeminiNativeBaseUrl(credentials.baseUrl)
        val model = cleanGeminiModelPath(config.modelId)
        val url = "$nativeBase/models/$model:generateContent"
        val payload = buildGeminiTtsRequestJson(cleanedText, config.voiceId.trim())

        val client = baseClient.newBuilder()
            .callTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", credentials.apiKey!!.trim())
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()

        try {
            val response = client.newCall(request).awaitCancellable()
            response.use { res ->
                val rawBody = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val hint = VoiceApiErrorMapper.extractSafeProviderHint(rawBody)
                    val isModelAudioUnsupported = res.code == 400 || res.code == 404
                    return@withContext TtsAdapterOutcome.Failure(
                        VoiceApiErrorMapper.mapHttpStatus(
                            stage = VoiceStage.TTS,
                            statusCode = res.code,
                            safeHint = hint,
                            isUnsupportedRouteHint = isModelAudioUnsupported,
                        ),
                    )
                }
                return@withContext parseGeminiTtsResponse(
                    rawJson = rawBody,
                    modelId = model,
                    voiceId = config.voiceId.trim(),
                    requestedFormat = config.outputFormat,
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
        internal fun buildGeminiTtsRequestJson(text: String, voiceName: String): String {
            val content = JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", text)))

            val speechConfig = JSONObject().put(
                "voiceConfig",
                JSONObject().put(
                    "prebuiltVoiceConfig",
                    JSONObject().put("voiceName", voiceName),
                ),
            )
            val generationConfig = JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", speechConfig)

            return JSONObject()
                .put("contents", JSONArray().put(content))
                .put("generationConfig", generationConfig)
                .toString()
        }

        internal fun parseGeminiTtsResponse(
            rawJson: String,
            modelId: String,
            voiceId: String,
            requestedFormat: VoiceAudioFormat,
        ): TtsAdapterOutcome {
            if (rawJson.isBlank()) {
                return TtsAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.TTS,
                        code = "EMPTY_RESPONSE",
                        title = "Empty TTS response",
                        message = "Gemini TTS returned an empty body.",
                    ),
                )
            }
            return runCatching {
                val root = JSONObject(rawJson)
                val candidates = root.optJSONArray("candidates")
                if (candidates == null || candidates.length() == 0) {
                    return@runCatching TtsAdapterOutcome.Failure(
                        VoicePipelineError(
                            stage = VoiceStage.TTS,
                            code = "NO_AUDIO_CANDIDATE",
                            title = "No audio returned by TTS model",
                            message = "The selected Gemini model '$modelId' returned no audio candidate. Verify it supports AUDIO output.",
                            canEditVoiceSettings = true,
                            isUnsupportedCapability = true,
                        ),
                    )
                }

                val parts = candidates.getJSONObject(0)
                    .optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?: JSONArray()

                var inlineMime: String? = null
                var inlineData: String? = null
                var sawTextInsteadOfAudio = false

                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    val blob = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                    if (blob != null) {
                        inlineMime = blob.optString("mimeType").ifBlank { blob.optString("mime_type") }
                        inlineData = blob.optString("data")
                        if (!inlineData.isNullOrBlank()) break
                    } else if (part.optString("text").isNotBlank()) {
                        sawTextInsteadOfAudio = true
                    }
                }

                if (inlineData.isNullOrBlank()) {
                    val detail = if (sawTextInsteadOfAudio) {
                        "Model '$modelId' returned text instead of audio. Select a TTS-capable model in Voice & Audio. Phone TTS is NOT used as a fallback."
                    } else {
                        "Gemini response did not include inline audio data."
                    }
                    return@runCatching TtsAdapterOutcome.Failure(
                        VoicePipelineError(
                            stage = VoiceStage.TTS,
                            code = if (sawTextInsteadOfAudio) "TEXT_INSTEAD_OF_AUDIO" else "MISSING_AUDIO_DATA",
                            title = "Unexpected TTS response",
                            message = detail,
                            isRetryable = false,
                            canEditVoiceSettings = true,
                            isUnsupportedCapability = sawTextInsteadOfAudio,
                        ),
                    )
                }

                val decoded = when (val result = VoiceAudioUtils.decodeBase64AudioStrict(inlineData)) {
                    is Base64DecodeResult.Success -> result.bytes
                    is Base64DecodeResult.Failure -> {
                        return@runCatching TtsAdapterOutcome.Failure(
                            VoicePipelineError(
                                stage = VoiceStage.DECODE,
                                code = "BASE64_DECODE_FAILED",
                                title = "Audio decoding failed",
                                message = result.reason,
                                isRetryable = true,
                            ),
                        )
                    }
                }

                val mime = inlineMime?.takeIf { it.isNotBlank() } ?: "audio/L16;codec=pcm;rate=24000"
                val format = VoiceAudioUtils.resolveAudioFormat(mime, VoiceAudioFormat.PCM, decoded)
                val sampleRate = VoiceAudioUtils.parsePcmSampleRateFromMime(
                    mime,
                    VoiceAudioUtils.DEFAULT_GEMINI_TTS_SAMPLE_RATE_HZ,
                )
                val channels = VoiceAudioUtils.parseChannelsFromMime(mime, 1)

                val finalBytes: ByteArray
                val finalFormat: VoiceAudioFormat
                val finalMime: String
                if (format == VoiceAudioFormat.PCM && requestedFormat == VoiceAudioFormat.WAV && !VoiceAudioUtils.isValidWavHeader(decoded)) {
                    finalBytes = VoiceAudioUtils.wrapPcmInWav(decoded, sampleRate, channels, 16)
                    finalFormat = VoiceAudioFormat.WAV
                    finalMime = "audio/wav"
                } else {
                    finalBytes = decoded
                    finalFormat = format
                    finalMime = mime
                }

                TtsAdapterOutcome.Success(
                    TtsAudioResult(
                        bytes = finalBytes,
                        mimeType = finalMime,
                        format = finalFormat,
                        encoding = if (finalFormat == VoiceAudioFormat.PCM) "pcm_s16le" else finalFormat.id,
                        sampleRateHz = sampleRate,
                        channels = channels,
                        bitsPerSample = 16,
                        providerType = VoiceProviderType.GEMINI,
                        modelId = modelId,
                        voiceId = voiceId,
                    ),
                )
            }.getOrElse {
                TtsAdapterOutcome.Failure(
                    VoicePipelineError(
                        stage = VoiceStage.DECODE,
                        code = "PARSE_ERROR",
                        title = "Invalid TTS JSON response",
                        message = "Could not parse the audio response from Gemini.",
                    ),
                )
            }
        }
    }
}

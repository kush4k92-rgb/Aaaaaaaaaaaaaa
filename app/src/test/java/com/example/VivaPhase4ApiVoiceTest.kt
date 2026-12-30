package com.example

import android.util.Base64
import com.example.data.voice.AudioFocusController
import com.example.data.voice.AudioFocusEvent
import com.example.data.voice.ElevenLabsSttAdapter
import com.example.data.voice.ElevenLabsTtsAdapter
import com.example.data.voice.GeminiSttAdapter
import com.example.data.voice.GeminiTtsAdapter
import com.example.data.voice.OpenAiSttAdapter
import com.example.data.voice.OpenAiTtsAdapter
import com.example.data.voice.OpenRouterSttAdapter
import com.example.data.voice.OpenRouterTtsAdapter
import com.example.data.voice.PlaybackOutcome
import com.example.data.voice.PlaybackState
import com.example.data.voice.RecordedAudioResult
import com.example.data.voice.RecordingStartOutcome
import com.example.data.voice.SpeechToTextAdapter
import com.example.data.voice.TextToSpeechAdapter
import com.example.data.voice.VoiceAdapterRegistry
import com.example.data.voice.VoiceApiAudioPlayer
import com.example.data.voice.VoiceApiErrorMapper
import com.example.data.voice.VoiceAudioRecorder
import com.example.data.voice.normalizeGeminiNativeBaseUrl
import com.example.domain.voice.ApiVoiceSettingsBundle
import com.example.domain.voice.AudioPlaybackEngine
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
import com.example.domain.voice.VoiceAiTurnOutcome
import com.example.domain.voice.VoiceAudioFormat
import com.example.domain.voice.VoiceAudioUtils
import com.example.domain.voice.VoiceBehaviorSettings
import com.example.domain.voice.VoicePipelineController
import com.example.domain.voice.VoicePipelineError
import com.example.domain.voice.VoicePipelineState
import com.example.domain.voice.VoiceProviderType
import com.example.domain.voice.VoiceStage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VivaPhase4ApiVoiceTest {

    // 1. Gemini STT request/response parsing & x-goog-api-key header verification
    @Test
    fun `gemini stt builds native payload uses x-goog-api-key and parses transcript`() = runTest {
        val sampleWav = VoiceAudioUtils.wrapPcmInWav(ByteArray(320) { 1 })
        val reqJson = GeminiSttAdapter.buildGeminiSttRequestJson(
            audioBytes = sampleWav,
            mimeType = "audio/wav",
            languageHint = "English",
        )
        val parsedReq = JSONObject(reqJson)
        val parts = parsedReq.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("audio/wav", parts.getJSONObject(1).getJSONObject("inlineData").getString("mimeType"))

        var capturedRequest: Request? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            capturedRequest = chain.request()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(
                    """{"candidates":[{"content":{"parts":[{"text":"Hello from Gemini STT"}]}}]}"""
                        .toResponseBody("application/json".toMediaType()),
                )
                .build()
        }.build()

        val adapter = GeminiSttAdapter(client)
        val outcome = adapter.transcribe(
            audio = SttAudioInput(sampleWav, "audio/wav", "test.wav", 1200L),
            config = SttProviderConfig(providerType = VoiceProviderType.GEMINI, modelId = "gemini-2.5-flash"),
            credentials = ResolvedVoiceCredentials(
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                apiKey = "test-gemini-key",
                allowLocalHttp = false,
                sourceLabel = "test",
            ),
        )

        assertTrue(outcome is SttAdapterOutcome.Success)
        assertEquals("Hello from Gemini STT", (outcome as SttAdapterOutcome.Success).result.transcript)
        assertEquals("test-gemini-key", capturedRequest?.header("x-goog-api-key"))
        assertNull(capturedRequest?.header("Authorization"))
        assertTrue(capturedRequest?.url?.toString()?.contains("/v1beta/models/gemini-2.5-flash:generateContent") == true)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta",
            normalizeGeminiNativeBaseUrl("https://generativelanguage.googleapis.com/v1beta/openai/"),
        )
    }

    // 2. Gemini TTS Base64 inline audio parsing & text-instead-of-audio rejection
    @Test
    fun `gemini tts decodes inline base64 pcm and rejects text instead of audio`() {
        val pcmBytes = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7)
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val validJson = """
            {"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"$b64"}}]}}]}
        """.trimIndent()

        val okResult = GeminiTtsAdapter.parseGeminiTtsResponse(
            rawJson = validJson,
            modelId = "gemini-2.5-flash-preview-tts",
            voiceId = "Kore",
            requestedFormat = VoiceAudioFormat.PCM,
        )
        assertTrue(okResult is TtsAdapterOutcome.Success)
        val audio = (okResult as TtsAdapterOutcome.Success).audio
        assertEquals(24_000, audio.sampleRateHz)
        assertEquals(VoiceAudioFormat.PCM, audio.format)
        assertEquals(pcmBytes.toList(), audio.bytes.toList())

        // Wrapping to WAV when user selected WAV
        val wavResult = GeminiTtsAdapter.parseGeminiTtsResponse(
            rawJson = validJson,
            modelId = "gemini-2.5-flash-preview-tts",
            voiceId = "Kore",
            requestedFormat = VoiceAudioFormat.WAV,
        )
        assertTrue(wavResult is TtsAdapterOutcome.Success)
        assertTrue(VoiceAudioUtils.isValidWavHeader((wavResult as TtsAdapterOutcome.Success).audio.bytes))

        // Reject text-instead-of-audio response
        val textOnlyJson = """{"candidates":[{"content":{"parts":[{"text":"Sorry I am text only"}]}}]}"""
        val textOnlyResult = GeminiTtsAdapter.parseGeminiTtsResponse(
            rawJson = textOnlyJson,
            modelId = "gemini-2.5-flash",
            voiceId = "Kore",
            requestedFormat = VoiceAudioFormat.PCM,
        )
        assertTrue(textOnlyResult is TtsAdapterOutcome.Failure)
        val err = (textOnlyResult as TtsAdapterOutcome.Failure).error
        assertEquals("TEXT_INSTEAD_OF_AUDIO", err.code)
        assertTrue(err.isUnsupportedCapability)
    }

    // 3. OpenAI transcription JSON parsing
    @Test
    fun `openai stt parses transcription json with language and duration`() {
        val outcome = OpenAiSttAdapter.parseOpenAiTranscriptionResponse(
            rawJson = """{"text":"Check weather tomorrow","language":"en","duration":3.4}""",
            modelId = "gpt-4o-mini-transcribe",
            fallbackDurationMs = 1000L,
        )
        assertTrue(outcome is SttAdapterOutcome.Success)
        val res = (outcome as SttAdapterOutcome.Success).result
        assertEquals("Check weather tomorrow", res.transcript)
        assertEquals("en", res.detectedLanguage)
        assertEquals(3400L, res.durationMs)
    }

    // 4. OpenAI speech binary response handling & rejecting non-audio JSON/text body
    @Test
    fun `openai tts accepts binary audio and rejects json or empty bodies`() {
        val fakeMp3 = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x10)
        val ok = OpenAiTtsAdapter.parseBinarySpeechResponse(
            bytes = fakeMp3,
            contentType = "audio/mpeg",
            requestedFormat = VoiceAudioFormat.MP3,
            providerType = VoiceProviderType.OPENAI_COMPATIBLE,
            modelId = "gpt-4o-mini-tts",
            voiceId = "alloy",
            defaultPcmSampleRateHz = 24_000,
        )
        assertTrue(ok is TtsAdapterOutcome.Success)
        assertEquals(VoiceAudioFormat.MP3, (ok as TtsAdapterOutcome.Success).audio.format)

        val jsonErr = OpenAiTtsAdapter.parseBinarySpeechResponse(
            bytes = """{"error":{"message":"audio unsupported"}}""".toByteArray(),
            contentType = "application/json",
            requestedFormat = VoiceAudioFormat.MP3,
            providerType = VoiceProviderType.OPENAI_COMPATIBLE,
            modelId = "gpt-4o-mini-tts",
            voiceId = "alloy",
            defaultPcmSampleRateHz = 24_000,
        )
        assertTrue(jsonErr is TtsAdapterOutcome.Failure)
        assertEquals("NON_AUDIO_RESPONSE", (jsonErr as TtsAdapterOutcome.Failure).error.code)

        val emptyErr = OpenAiTtsAdapter.parseBinarySpeechResponse(
            bytes = ByteArray(0),
            contentType = "audio/mpeg",
            requestedFormat = VoiceAudioFormat.MP3,
            providerType = VoiceProviderType.OPENAI_COMPATIBLE,
            modelId = "gpt-4o-mini-tts",
            voiceId = "alloy",
            defaultPcmSampleRateHz = 24_000,
        )
        assertTrue(emptyErr is TtsAdapterOutcome.Failure)
        assertEquals("EMPTY_AUDIO", (emptyErr as TtsAdapterOutcome.Failure).error.code)
    }

    // 5. ElevenLabs auth (xi-api-key), /v1/voices parsing, voice ID URL & response handling
    @Test
    fun `elevenlabs uses xi-api-key parses voices and builds voiceId tts url`() = runTest {
        val voicesOutcome = ElevenLabsTtsAdapter.parseElevenLabsVoices(
            """
            {"voices":[
              {"voice_id":"EXAVITQu4vr4xnSDxMaL","name":"Sarah","category":"premade","labels":{"language":"en"}},
              {"voice_id":"21m00Tcm4TlvDq8ikWAM","name":"Rachel","category":"premade"}
            ]}
            """.trimIndent(),
        )
        assertTrue(voicesOutcome is TtsVoicesOutcome.Supported)
        val list = (voicesOutcome as TtsVoicesOutcome.Supported).voices
        assertEquals(2, list.size)
        assertEquals("EXAVITQu4vr4xnSDxMaL", list[0].voiceId)
        assertEquals("Sarah", list[0].name)

        val capturedRequests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            capturedRequests.add(req)
            val resp = if (req.url.encodedPath.contains("/speech-to-text")) {
                Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"text":"Namaste viva","language_code":"hi","language_probability":0.98}"""
                        .toResponseBody("application/json".toMediaType()))
                    .build()
            } else {
                Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(byteArrayOf(1, 2, 3, 4).toResponseBody("audio/mpeg".toMediaType()))
                    .build()
            }
            resp
        }.build()

        val stt = ElevenLabsSttAdapter(client)
        val sttOut = stt.transcribe(
            audio = SttAudioInput(VoiceAudioUtils.wrapPcmInWav(ByteArray(160)), "audio/wav", "a.wav", 500L),
            config = SttProviderConfig(providerType = VoiceProviderType.ELEVENLABS, modelId = "scribe_v1"),
            credentials = ResolvedVoiceCredentials("https://api.elevenlabs.io", "el-secret-key", false, "test"),
        )
        assertTrue(sttOut is SttAdapterOutcome.Success)
        assertEquals("el-secret-key", capturedRequests[0].header("xi-api-key"))
        assertNull(capturedRequests[0].header("Authorization"))

        val tts = ElevenLabsTtsAdapter(client)
        val ttsOut = tts.synthesize(
            text = "Hello",
            config = TtsProviderConfig(
                providerType = VoiceProviderType.ELEVENLABS,
                modelId = "eleven_multilingual_v2",
                voiceId = "EXAVITQu4vr4xnSDxMaL",
                outputFormat = VoiceAudioFormat.MP3,
            ),
            credentials = ResolvedVoiceCredentials("https://api.elevenlabs.io", "el-secret-key", false, "test"),
        )
        assertTrue(ttsOut is TtsAdapterOutcome.Success)
        assertEquals("el-secret-key", capturedRequests[1].header("xi-api-key"))
        assertTrue(capturedRequests[1].url.toString().contains("/v1/text-to-speech/EXAVITQu4vr4xnSDxMaL"))
        assertTrue(capturedRequests[1].url.toString().contains("output_format=mp3_44100_128"))
    }

    // 6. Unsupported OpenRouter audio capability error
    @Test
    fun `openrouter adapters report unsupported audio capability clearly`() = runTest {
        val dummyClient = OkHttpClient()
        val creds = ResolvedVoiceCredentials("https://openrouter.ai/api/v1", "or-key", false, "test")

        val sttRes = OpenRouterSttAdapter(dummyClient).transcribe(
            SttAudioInput(ByteArray(100), "audio/wav", "a.wav", 500L),
            SttProviderConfig(providerType = VoiceProviderType.OPENROUTER, baseUrl = "https://openrouter.ai/api/v1"),
            creds,
        )
        assertTrue(sttRes is SttAdapterOutcome.Failure)
        assertTrue((sttRes as SttAdapterOutcome.Failure).error.isUnsupportedCapability)

        val ttsRes = OpenRouterTtsAdapter(dummyClient).synthesize(
            "Hello",
            TtsProviderConfig(providerType = VoiceProviderType.OPENROUTER, baseUrl = "https://openrouter.ai/api/v1"),
            creds,
        )
        assertTrue(ttsRes is TtsAdapterOutcome.Failure)
        assertTrue((ttsRes as TtsAdapterOutcome.Failure).error.isUnsupportedCapability)

        val voices = OpenRouterTtsAdapter(dummyClient).listVoices(
            TtsProviderConfig(providerType = VoiceProviderType.OPENROUTER),
            creds,
        )
        assertTrue(voices is TtsVoicesOutcome.Unsupported)
    }

    // 7. WAV/PCM handling & playback engine selection
    @Test
    fun `wav wrapper writes valid riff header and selects correct playback engine`() {
        val pcm = ByteArray(100) { (it % 127).toByte() }
        val wav = VoiceAudioUtils.wrapPcmInWav(pcm, sampleRateHz = 16_000, channels = 1, bitsPerSample = 16)
        assertTrue(VoiceAudioUtils.isValidWavHeader(wav))
        assertEquals(144, wav.size)
        val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16_000, header.getInt(24))
        assertEquals(100, header.getInt(40))

        assertEquals(24_000, VoiceAudioUtils.parsePcmSampleRateFromMime("audio/L16;codec=pcm;rate=24000"))
        assertEquals(16_000, VoiceAudioUtils.parsePcmSampleRateFromMime("audio/pcm;rate=16000"))

        val rawPcmAudio = TtsAudioResult(
            bytes = pcm,
            mimeType = "audio/L16;codec=pcm;rate=24000",
            format = VoiceAudioFormat.PCM,
            encoding = "pcm_s16le",
            sampleRateHz = 24_000,
            providerType = VoiceProviderType.GEMINI,
            modelId = "m",
            voiceId = "Kore",
        )
        assertEquals(AudioPlaybackEngine.AUDIO_TRACK_PCM, VoiceAudioUtils.choosePlaybackEngine(rawPcmAudio))

        val wavAudio = rawPcmAudio.copy(bytes = wav, mimeType = "audio/wav", format = VoiceAudioFormat.WAV)
        assertEquals(AudioPlaybackEngine.MEDIA_PLAYER_ENCODED, VoiceAudioUtils.choosePlaybackEngine(wavAudio))
    }

    // 8. Invalid/empty Base64 and empty audio rejection
    @Test
    fun `strict base64 decode rejects empty and invalid payloads`() {
        assertTrue(VoiceAudioUtils.decodeBase64AudioStrict("") is Base64DecodeResult.Failure)
        assertTrue(VoiceAudioUtils.decodeBase64AudioStrict("   ") is Base64DecodeResult.Failure)
        assertTrue(VoiceAudioUtils.decodeBase64AudioStrict("!!!not-base64!!!") is Base64DecodeResult.Failure)
        val good = Base64.encodeToString(byteArrayOf(10, 20, 30), Base64.NO_WRAP)
        val ok = VoiceAudioUtils.decodeBase64AudioStrict(good)
        assertTrue(ok is Base64DecodeResult.Success)
        assertEquals(listOf<Byte>(10, 20, 30), (ok as Base64DecodeResult.Success).bytes.toList())
    }

    // 9. Ordered multi-segment playback (strictly once and in order)
    @Test
    fun `pipeline synthesizes and plays multi segment reply strictly once in order`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)

        val recorder = FakeVoiceRecorder()
        val player = FakeVoicePlayer()
        val focus = FakeAudioFocus()
        val playedTexts = mutableListOf<String>()

        val stt = FakeSttAdapter(SttAdapterOutcome.Success(SttResult("Hi viva", providerType = VoiceProviderType.GEMINI, modelId = "m")))
        val tts = FakeTtsAdapter { text ->
            playedTexts.add(text)
            TtsAdapterOutcome.Success(
                TtsAudioResult(
                    bytes = text.toByteArray(),
                    mimeType = "audio/wav",
                    format = VoiceAudioFormat.WAV,
                    encoding = "wav",
                    providerType = VoiceProviderType.GEMINI,
                    modelId = "tts-model",
                    voiceId = "Kore",
                ),
            )
        }
        val registry = VoiceAdapterRegistry(listOf(stt), listOf(tts))
        val settings = MutableStateFlow(
            ApiVoiceSettingsBundle(
                behavior = VoiceBehaviorSettings(
                    autoSendTranscript = true,
                    autoPlayAssistantAudio = true,
                    sttPrivacyDisclosureAccepted = true,
                    ttsPrivacyDisclosureAccepted = true,
                ),
            ),
        )

        val longReply = buildString {
            append("First sentence explaining the architecture clearly. ".repeat(6))
            append("Second paragraph covering security and privacy checks. ".repeat(6))
        }

        val controller = VoicePipelineController(
            scope = scope,
            recorder = recorder,
            player = player,
            audioFocusController = focus,
            adapterRegistry = registry,
            settingsFlow = settings,
            resolveSttCredentials = { ResolvedVoiceCredentials("https://api.example.com", "k", false, "test") },
            resolveTtsCredentials = { ResolvedVoiceCredentials("https://api.example.com", "k", false, "test") },
            hasMicPermission = { true },
            onSubmitTranscriptToAi = { VoiceAiTurnOutcome.Completed("c1", longReply) },
            onCancelAiTurn = {},
            onAcceptSttPrivacy = {},
            onAcceptTtsPrivacy = {},
            onRecordAudit = { _, _, _ -> },
        )

        controller.onPrimaryMicActionTapped()
        assertEquals(VoicePipelineState.RECORDING, controller.uiState.value.state)

        controller.finishRecordingAndProcess()
        scope.advanceUntilIdle()

        assertTrue("Expected multi-segment synthesis", playedTexts.size >= 2)
        assertEquals("Every synthesized segment must be played exactly once in order", playedTexts.size, player.playedPayloads.size)
        for (i in playedTexts.indices) {
            assertEquals(playedTexts[i], player.playedPayloads[i].bytes.toString(Charsets.UTF_8))
        }
        assertEquals(VoicePipelineState.IDLE, controller.uiState.value.state)
    }

    // 10. Cancellation across pipeline stages
    @Test
    fun `stopAll cancels recording and resets state safely`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val recorder = FakeVoiceRecorder()
        val player = FakeVoicePlayer()
        val focus = FakeAudioFocus()
        var aiCancelCalled = false
        val aiDeferred = CompletableDeferred<VoiceAiTurnOutcome>()

        val controller = VoicePipelineController(
            scope = scope,
            recorder = recorder,
            player = player,
            audioFocusController = focus,
            adapterRegistry = VoiceAdapterRegistry(
                listOf(FakeSttAdapter(SttAdapterOutcome.Success(SttResult("hello", providerType = VoiceProviderType.GEMINI, modelId = "m")))),
                listOf(FakeTtsAdapter { TtsAdapterOutcome.Failure(VoicePipelineError(VoiceStage.TTS, "X", "X", "X")) }),
            ),
            settingsFlow = MutableStateFlow(
                ApiVoiceSettingsBundle(
                    behavior = VoiceBehaviorSettings(
                        autoSendTranscript = true,
                        autoPlayAssistantAudio = true,
                        sttPrivacyDisclosureAccepted = true,
                        ttsPrivacyDisclosureAccepted = true,
                    ),
                ),
            ),
            resolveSttCredentials = { ResolvedVoiceCredentials("https://api.example.com", "k", false, "test") },
            resolveTtsCredentials = { ResolvedVoiceCredentials("https://api.example.com", "k", false, "test") },
            hasMicPermission = { true },
            onSubmitTranscriptToAi = { aiDeferred.await() },
            onCancelAiTurn = {
                aiCancelCalled = true
                aiDeferred.complete(VoiceAiTurnOutcome.Cancelled)
            },
            onAcceptSttPrivacy = {},
            onAcceptTtsPrivacy = {},
            onRecordAudit = { _, _, _ -> },
        )

        // Cancel during recording
        controller.onPrimaryMicActionTapped()
        assertTrue(recorder.isRecording.value)
        controller.stopAll()
        assertFalse(recorder.isRecording.value)
        assertTrue(recorder.cancelled)
        assertEquals(VoicePipelineState.STOPPED, controller.uiState.value.state)

        // Cancel during AI waiting
        controller.onPrimaryMicActionTapped()
        controller.finishRecordingAndProcess()
        scope.testScheduler.runCurrent()
        controller.stopAll()
        scope.advanceUntilIdle()
        assertTrue(aiCancelCalled)
        assertTrue(player.stopped)
        assertEquals(VoicePipelineState.STOPPED, controller.uiState.value.state)
    }

    // 11. API error mapping for 400/401/403/404/408/413/422/429/5xx without leaking secrets
    @Test
    fun `error mapper covers all http codes and redacts secret tokens`() {
        val codes = listOf(400, 401, 403, 404, 408, 413, 422, 429, 500, 503)
        for (code in codes) {
            val err = VoiceApiErrorMapper.mapHttpStatus(
                stage = VoiceStage.STT,
                statusCode = code,
                safeHint = "Failed with sk-1234567890abcdefghijklmnop",
            )
            assertEquals(code, err.httpCode)
            assertEquals("HTTP_$code", err.code)
            assertFalse("API key leaked in error message for HTTP $code", err.message.contains("sk-1234567890"))
        }
    }

    // 12. Verify no SpeechRecognizer or TextToSpeech import/fallback exists in primary voice pipeline
    @Test
    fun `primary voice source files contain zero android SpeechRecognizer or TextToSpeech usage`() {
        val roots = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
        ).filter { it.exists() }
        assertTrue("Expected source root to exist", roots.isNotEmpty())

        val forbidden = listOf(
            "android.speech.SpeechRecognizer",
            "android.speech.tts.TextToSpeech",
            "RecognitionService",
            "TTS_SERVICE",
        )
        val offenders = mutableListOf<String>()
        roots.forEach { root ->
            root.walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .forEach { file ->
                    val content = file.readText()
                    for (token in forbidden) {
                        if (content.contains(token)) {
                            offenders.add("${file.name}:$token")
                        }
                    }
                }
        }
        assertTrue("Found forbidden native voice references: $offenders", offenders.isEmpty())
    }

    // ---- Test Fakes ----

    private class FakeVoiceRecorder : VoiceAudioRecorder {
        override val isRecording = MutableStateFlow(false)
        override val elapsedSeconds = MutableStateFlow(0)
        override val rmsAmplitude = MutableStateFlow(0f)
        var cancelled = false

        override fun startRecording(maxDurationSeconds: Int, onMaxDurationReached: () -> Unit): RecordingStartOutcome {
            isRecording.value = true
            return RecordingStartOutcome.Started
        }

        override suspend fun stopRecording(): RecordedAudioResult {
            isRecording.value = false
            val wav = VoiceAudioUtils.wrapPcmInWav(ByteArray(160) { 2 })
            return RecordedAudioResult(null, SttAudioInput(wav, "audio/wav", "sample.wav", 1000L))
        }

        override fun cancelAndDelete() {
            cancelled = true
            isRecording.value = false
        }

        override fun cleanupStaleTempFiles() = Unit
    }

    private class FakeVoicePlayer : VoiceApiAudioPlayer {
        override val state = MutableStateFlow(PlaybackState.IDLE)
        val playedPayloads = mutableListOf<TtsAudioResult>()
        var stopped = false

        override suspend fun playAndAwait(audio: TtsAudioResult): PlaybackOutcome {
            playedPayloads.add(audio)
            state.value = PlaybackState.COMPLETED
            return PlaybackOutcome.Completed
        }

        override fun pause() { state.value = PlaybackState.PAUSED }
        override fun resume() { state.value = PlaybackState.PLAYING }
        override fun stopAndRelease() {
            stopped = true
            state.value = PlaybackState.STOPPED
        }
        override fun cleanupStaleTempFiles() = Unit
    }

    private class FakeAudioFocus : AudioFocusController {
        override val events: SharedFlow<AudioFocusEvent> = MutableSharedFlow()
        override val hasFocus: StateFlow<Boolean> = MutableStateFlow(true)
        override val activeRouteLabel: StateFlow<String?> = MutableStateFlow("Phone speaker")
        override fun isPhoneCallOrRingtoneActive() = false
        override fun isDeviceSilentOrDndForSpeech() = false
        override fun requestTransientFocus() = true
        override fun abandonFocus() = Unit
        override fun registerDeviceRoutingMonitor() = Unit
        override fun unregisterDeviceRoutingMonitor() = Unit
    }

    private class FakeSttAdapter(
        private val result: SttAdapterOutcome,
    ) : SpeechToTextAdapter {
        override val providerType: VoiceProviderType = VoiceProviderType.GEMINI
        override fun validateConfiguration(config: SttProviderConfig, credentials: ResolvedVoiceCredentials): VoicePipelineError? = null
        override suspend fun transcribe(audio: SttAudioInput, config: SttProviderConfig, credentials: ResolvedVoiceCredentials) = result
    }

    private class FakeTtsAdapter(
        private val onSynth: (String) -> TtsAdapterOutcome,
    ) : TextToSpeechAdapter {
        override val providerType: VoiceProviderType = VoiceProviderType.GEMINI
        override fun validateConfiguration(config: TtsProviderConfig, credentials: ResolvedVoiceCredentials): VoicePipelineError? = null
        override suspend fun listVoices(config: TtsProviderConfig, credentials: ResolvedVoiceCredentials) = TtsVoicesOutcome.Unsupported("test")
        override suspend fun synthesize(text: String, config: TtsProviderConfig, credentials: ResolvedVoiceCredentials) = onSynth(text)
    }
}

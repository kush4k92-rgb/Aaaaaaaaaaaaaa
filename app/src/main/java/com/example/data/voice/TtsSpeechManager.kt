package com.example.data.voice

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.domain.voice.TtsStatusSnapshot
import com.example.domain.voice.TtsSupportStatus
import com.example.domain.voice.TtsTextSanitizer
import com.example.domain.voice.TtsVoiceDescriptor
import com.example.domain.voice.VoiceLanguageOption
import com.example.domain.voice.VoiceSettings
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface TtsPlaybackEvent {
    data class Started(val playbackId: Long, val totalChunks: Int) : TtsPlaybackEvent
    data class Completed(val playbackId: Long) : TtsPlaybackEvent
    data class Stopped(val playbackId: Long) : TtsPlaybackEvent
    data class Error(val playbackId: Long, val message: String) : TtsPlaybackEvent
}

interface TtsSpeechManager {
    val status: StateFlow<TtsStatusSnapshot>
    val events: SharedFlow<TtsPlaybackEvent>

    fun ensureInitialized(settings: VoiceSettings)
    fun refreshLanguageSupport(settings: VoiceSettings)
    fun speakChunks(chunks: List<String>, settings: VoiceSettings): Long?
    fun previewSettings(settings: VoiceSettings): Long?
    fun stopSpeaking()
    fun shutdown()
    fun buildInstallVoiceDataIntent(): Intent
}

/**
 * Android [TextToSpeech] manager backed by [UtteranceProgressListener].
 * - Checks engine availability, selected voice, and missing voice data.
 * - Speaks sanitized utterances sequentially in strict chunk order.
 * - Stops and clears all queued chunks immediately on Stop/Cancel/Barge-in.
 */
class AndroidTtsSpeechManager(
    context: Context,
) : TtsSpeechManager {

    private val appContext = context.applicationContext
    private var engine: TextToSpeech? = null
    private var initialized = false
    private var pendingSettings: VoiceSettings = VoiceSettings()

    private val playbackSeq = AtomicLong(0L)
    private var activePlaybackId: Long = 0L
    private var activeChunksCount: Int = 0
    private val completedChunksCount = AtomicInteger(0)

    private val _status = MutableStateFlow(TtsStatusSnapshot())
    override val status: StateFlow<TtsStatusSnapshot> = _status.asStateFlow()

    private val _events = MutableSharedFlow<TtsPlaybackEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<TtsPlaybackEvent> = _events.asSharedFlow()

    override fun ensureInitialized(settings: VoiceSettings) {
        pendingSettings = settings
        if (engine != null) {
            if (initialized) {
                refreshLanguageSupport(settings)
            }
            return
        }

        _status.value = _status.value.copy(supportStatus = TtsSupportStatus.CHECKING)
        engine = TextToSpeech(appContext) { result ->
            if (result == TextToSpeech.SUCCESS) {
                initialized = true
                attachProgressListener()
                refreshLanguageSupport(pendingSettings)
            } else {
                initialized = false
                _status.value = TtsStatusSnapshot(
                    supportStatus = TtsSupportStatus.UNAVAILABLE,
                    isSpeaking = false,
                    fallbackNotice = "Android Text-to-Speech engine is unavailable on this device.",
                )
            }
        }
    }

    override fun refreshLanguageSupport(settings: VoiceSettings) {
        pendingSettings = settings
        val tts = engine ?: return
        if (!initialized) return

        val targetLocale = settings.language.toLocale()
        val langResult = runCatching { tts.isLanguageAvailable(targetLocale) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)

        val allVoices = runCatching { tts.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        val descriptors = allVoices
            .sortedWith(compareBy<Voice> { it.locale.toLanguageTag() }.thenBy { it.name })
            .map { voice ->
                val tag = voice.locale.toLanguageTag()
                val label = "${voice.locale.displayName} · ${voice.name.substringAfterLast('#').take(28)}"
                TtsVoiceDescriptor(
                    name = voice.name,
                    localeTag = tag,
                    displayLabel = label,
                    requiresNetwork = voice.isNetworkConnectionRequired,
                )
            }

        var fallbackNotice: String? = null
        var missingLocaleTag: String? = null
        val supportStatus: TtsSupportStatus
        var resolvedVoiceName: String? = null

        when {
            langResult == TextToSpeech.LANG_MISSING_DATA -> {
                supportStatus = TtsSupportStatus.MISSING_VOICE_DATA
                missingLocaleTag = targetLocale.toLanguageTag()
                fallbackNotice = "Voice data for ${settings.language.displayName} is missing on this device."
            }
            langResult == TextToSpeech.LANG_NOT_SUPPORTED -> {
                val compatible = findBestCompatibleVoice(allVoices, targetLocale)
                if (compatible != null) {
                    supportStatus = TtsSupportStatus.READY
                    tts.voice = compatible
                    resolvedVoiceName = compatible.name
                    fallbackNotice = "${settings.language.displayName} isn't directly supported; using ${compatible.locale.displayName} fallback."
                } else {
                    supportStatus = TtsSupportStatus.LANGUAGE_UNSUPPORTED
                    fallbackNotice = "TTS does not support ${settings.language.displayName} on this device."
                }
            }
            else -> {
                supportStatus = TtsSupportStatus.READY
                val chosenName = settings.selectedTtsVoiceName
                val chosenVoice = chosenName?.let { name -> allVoices.firstOrNull { it.name == name } }
                if (chosenVoice != null) {
                    tts.voice = chosenVoice
                    resolvedVoiceName = chosenVoice.name
                } else {
                    if (chosenName != null) {
                        fallbackNotice = "Selected voice '$chosenName' was unavailable; using default ${targetLocale.displayName} voice."
                    }
                    tts.language = targetLocale
                    resolvedVoiceName = runCatching { tts.voice?.name }.getOrNull()
                }
            }
        }

        _status.value = _status.value.copy(
            supportStatus = supportStatus,
            availableVoices = descriptors,
            activeVoiceName = resolvedVoiceName,
            fallbackNotice = fallbackNotice,
            missingDataLocaleTag = missingLocaleTag,
        )
    }

    override fun speakChunks(chunks: List<String>, settings: VoiceSettings): Long? {
        if (chunks.isEmpty()) return null
        ensureInitialized(settings)
        val tts = engine
        if (tts == null || !initialized) {
            val id = playbackSeq.incrementAndGet()
            _events.tryEmit(TtsPlaybackEvent.Error(id, "Text-to-Speech is not ready yet."))
            return null
        }

        refreshLanguageSupport(settings)
        if (_status.value.supportStatus == TtsSupportStatus.UNAVAILABLE ||
            _status.value.supportStatus == TtsSupportStatus.LANGUAGE_UNSUPPORTED
        ) {
            val id = playbackSeq.incrementAndGet()
            _events.tryEmit(
                TtsPlaybackEvent.Error(
                    id,
                    _status.value.fallbackNotice ?: "No compatible TTS voice available.",
                ),
            )
            return null
        }

        tts.setSpeechRate(settings.speechRate.coerceIn(VoiceSettings.MIN_SPEECH_RATE, VoiceSettings.MAX_SPEECH_RATE))
        tts.setPitch(settings.pitch.coerceIn(VoiceSettings.MIN_PITCH, VoiceSettings.MAX_PITCH))

        val playbackId = playbackSeq.incrementAndGet()
        activePlaybackId = playbackId
        activeChunksCount = chunks.size
        completedChunksCount.set(0)

        _status.value = _status.value.copy(
            isSpeaking = true,
            activeUtteranceIndex = 1,
            totalUtterances = chunks.size,
        )
        _events.tryEmit(TtsPlaybackEvent.Started(playbackId, chunks.size))

        chunks.forEachIndexed { idx, chunk ->
            val queueMode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val utteranceId = formatUtteranceId(playbackId, idx, chunks.size)
            val code = tts.speak(chunk, queueMode, null, utteranceId)
            if (code == TextToSpeech.ERROR) {
                if (activePlaybackId == playbackId) {
                    activePlaybackId = 0L
                    _status.value = _status.value.copy(isSpeaking = false, activeUtteranceIndex = 0, totalUtterances = 0)
                    _events.tryEmit(TtsPlaybackEvent.Error(playbackId, "Failed to queue speech utterance."))
                }
                return null
            }
        }
        return playbackId
    }

    override fun previewSettings(settings: VoiceSettings): Long? {
        val sample = when (settings.language) {
            VoiceLanguageOption.HI_IN -> "नमस्ते, मैं विवा हूँ। आपकी आवाज़ सेटिंग तैयार है।"
            VoiceLanguageOption.HINGLISH -> "Hi, I am viva. Voice preview ready for English and Hinglish."
            VoiceLanguageOption.EN_IN,
            VoiceLanguageOption.EN_US,
            -> "Hi, I am viva. Your spoken response settings are ready."
        }
        val chunks = TtsTextSanitizer.prepareForSpeech(sample).chunks
        return speakChunks(chunks, settings)
    }

    override fun stopSpeaking() {
        val stoppedId = activePlaybackId
        activePlaybackId = 0L
        activeChunksCount = 0
        completedChunksCount.set(0)
        runCatching { engine?.stop() }
        _status.value = _status.value.copy(
            isSpeaking = false,
            activeUtteranceIndex = 0,
            totalUtterances = 0,
        )
        if (stoppedId != 0L) {
            _events.tryEmit(TtsPlaybackEvent.Stopped(stoppedId))
        }
    }

    override fun shutdown() {
        stopSpeaking()
        runCatching { engine?.shutdown() }
        engine = null
        initialized = false
    }

    override fun buildInstallVoiceDataIntent(): Intent =
        Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)

    private fun attachProgressListener() {
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val parsed = parseUtteranceId(utteranceId) ?: return
                if (parsed.playbackId != activePlaybackId) return
                _status.value = _status.value.copy(
                    isSpeaking = true,
                    activeUtteranceIndex = parsed.index + 1,
                    totalUtterances = parsed.total,
                )
            }

            override fun onDone(utteranceId: String?) {
                val parsed = parseUtteranceId(utteranceId) ?: return
                if (parsed.playbackId != activePlaybackId) return
                val doneNow = completedChunksCount.incrementAndGet()
                if (doneNow >= parsed.total || parsed.index == parsed.total - 1) {
                    activePlaybackId = 0L
                    _status.value = _status.value.copy(
                        isSpeaking = false,
                        activeUtteranceIndex = 0,
                        totalUtterances = 0,
                    )
                    _events.tryEmit(TtsPlaybackEvent.Completed(parsed.playbackId))
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                onError(utteranceId, -1)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                val parsed = parseUtteranceId(utteranceId) ?: return
                if (parsed.playbackId != activePlaybackId) return
                activePlaybackId = 0L
                _status.value = _status.value.copy(
                    isSpeaking = false,
                    activeUtteranceIndex = 0,
                    totalUtterances = 0,
                )
                _events.tryEmit(TtsPlaybackEvent.Error(parsed.playbackId, "TTS playback error ($errorCode)."))
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                val parsed = parseUtteranceId(utteranceId) ?: return
                if (parsed.playbackId != activePlaybackId) return
                activePlaybackId = 0L
                _status.value = _status.value.copy(
                    isSpeaking = false,
                    activeUtteranceIndex = 0,
                    totalUtterances = 0,
                )
                _events.tryEmit(TtsPlaybackEvent.Stopped(parsed.playbackId))
            }
        })
    }

    private fun findBestCompatibleVoice(voices: List<Voice>, target: Locale): Voice? {
        return voices.firstOrNull { it.locale.language == target.language }
            ?: voices.firstOrNull { it.locale.language == "en" }
    }

    private data class ParsedUtterance(val playbackId: Long, val index: Int, val total: Int)

    private fun formatUtteranceId(playbackId: Long, index: Int, total: Int): String =
        "viva_tts_${playbackId}_${index}_$total"

    private fun parseUtteranceId(raw: String?): ParsedUtterance? {
        if (raw == null || !raw.startsWith("viva_tts_")) return null
        val parts = raw.split('_')
        if (parts.size != 5) return null
        val pid = parts[2].toLongOrNull() ?: return null
        val idx = parts[3].toIntOrNull() ?: return null
        val total = parts[4].toIntOrNull() ?: return null
        return ParsedUtterance(pid, idx, total)
    }
}

package com.example.domain.voice

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

enum class AudioPlaybackEngine {
    AUDIO_TRACK_PCM,
    MEDIA_PLAYER_ENCODED,
}

sealed interface Base64DecodeResult {
    data class Success(val bytes: ByteArray) : Base64DecodeResult {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Success && bytes.contentEquals(other.bytes))
        override fun hashCode(): Int = bytes.contentHashCode()
    }
    data class Failure(val reason: String) : Base64DecodeResult
}

/**
 * Pure audio format utilities for API voice payloads:
 * - Strict Base64 decoding with empty/size guards.
 * - Valid RIFF/WAVE wrapping for raw PCM streams (mono/stereo, 16-bit LE).
 * - MIME parsing for sample rate & encoding.
 * - Honest playback engine selection (AudioTrack for raw PCM, MediaPlayer for encoded containers).
 */
object VoiceAudioUtils {
    const val DEFAULT_STT_SAMPLE_RATE_HZ = 16_000
    const val DEFAULT_GEMINI_TTS_SAMPLE_RATE_HZ = 24_000
    const val MAX_STT_UPLOAD_BYTES = 20L * 1024L * 1024L // 20 MB guard
    const val MAX_TTS_AUDIO_BYTES = 25 * 1024 * 1024    // 25 MB guard

    fun decodeBase64AudioStrict(
        rawBase64: String?,
        maxDecodedBytes: Int = MAX_TTS_AUDIO_BYTES,
    ): Base64DecodeResult {
        val cleaned = rawBase64
            ?.substringAfter("base64,", rawBase64)
            ?.replace("\\s+".toRegex(), "")
            ?.trim()
            .orEmpty()

        if (cleaned.isEmpty()) {
            return Base64DecodeResult.Failure("Audio payload was empty.")
        }
        // Quick pre-check before allocating full decoded byte array
        val estimatedBytes = (cleaned.length.toLong() * 3L) / 4L
        if (estimatedBytes > maxDecodedBytes.toLong() + 4L) {
            return Base64DecodeResult.Failure("Returned audio exceeds the safe size limit (${maxDecodedBytes / (1024 * 1024)} MB).")
        }

        val decoded = try {
            Base64.decode(cleaned, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return Base64DecodeResult.Failure("Returned Base64 audio data is corrupted or invalid.")
        } catch (_: Throwable) {
            return Base64DecodeResult.Failure("Failed to decode Base64 audio data.")
        }

        if (decoded.isEmpty()) {
            return Base64DecodeResult.Failure("Decoded audio payload contained 0 bytes.")
        }
        if (decoded.size > maxDecodedBytes) {
            return Base64DecodeResult.Failure("Returned audio exceeds the safe size limit.")
        }
        return Base64DecodeResult.Success(decoded)
    }

    /**
     * Parses sample rate from MIME strings such as:
     * "audio/L16;codec=pcm;rate=24000" or "audio/pcm;rate=16000".
     */
    fun parsePcmSampleRateFromMime(mimeType: String?, defaultRateHz: Int = DEFAULT_GEMINI_TTS_SAMPLE_RATE_HZ): Int {
        if (mimeType.isNullOrBlank()) return defaultRateHz
        val match = Regex("""rate\s*=\s*(\d+)""", RegexOption.IGNORE_CASE).find(mimeType)
        val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return defaultRateHz
        return parsed.coerceIn(8_000, 96_000)
    }

    fun parseChannelsFromMime(mimeType: String?, defaultChannels: Int = 1): Int {
        if (mimeType.isNullOrBlank()) return defaultChannels
        val match = Regex("""channels\s*=\s*(\d+)""", RegexOption.IGNORE_CASE).find(mimeType)
        val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return defaultChannels
        return parsed.coerceIn(1, 2)
    }

    fun isValidWavHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 44) return false
        val riff = bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
        val wave = bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
        return riff && wave
    }

    fun isLikelyTextOrJsonBody(bytes: ByteArray, contentType: String?): Boolean {
        val ct = contentType?.lowercase(Locale.ROOT).orEmpty()
        if (ct.contains("application/json") || ct.startsWith("text/") || ct.contains("application/problem+json")) {
            return true
        }
        val sample = bytes.take(64).toByteArray().toString(Charsets.UTF_8).trimStart()
        return sample.startsWith("{") || sample.startsWith("[") ||
            sample.startsWith("<!DOCTYPE", ignoreCase = true) ||
            sample.startsWith("<html", ignoreCase = true)
    }

    /**
     * Wraps raw linear PCM bytes (little-endian signed integer) inside a valid RIFF/WAVE header.
     */
    fun wrapPcmInWav(
        pcmBytes: ByteArray,
        sampleRateHz: Int = DEFAULT_STT_SAMPLE_RATE_HZ,
        channels: Int = 1,
        bitsPerSample: Int = 16,
    ): ByteArray {
        val byteRate = sampleRateHz * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val dataSize = pcmBytes.size
        val riffChunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffChunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM fmt subchunk size
            putShort(1) // AudioFormat = 1 (PCM)
            putShort(channels.toShort())
            putInt(sampleRateHz)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        return ByteArrayOutputStream(44 + dataSize).apply {
            write(header)
            write(pcmBytes)
        }.toByteArray()
    }

    fun resolveAudioFormat(mimeType: String?, fallbackFormat: VoiceAudioFormat, bytes: ByteArray): VoiceAudioFormat {
        if (isValidWavHeader(bytes)) return VoiceAudioFormat.WAV
        val ct = mimeType?.lowercase(Locale.ROOT).orEmpty()
        return when {
            ct.contains("audio/l16") || ct.contains("audio/pcm") || ct.contains("codec=pcm") -> VoiceAudioFormat.PCM
            ct.contains("audio/wav") || ct.contains("audio/x-wav") || ct.contains("audio/wave") -> VoiceAudioFormat.WAV
            ct.contains("audio/mpeg") || ct.contains("audio/mp3") -> VoiceAudioFormat.MP3
            ct.contains("audio/opus") -> VoiceAudioFormat.OPUS
            ct.contains("audio/ogg") -> VoiceAudioFormat.OGG
            ct.contains("audio/mp4") || ct.contains("audio/m4a") || ct.contains("audio/aac") -> VoiceAudioFormat.M4A
            ct.contains("audio/webm") -> VoiceAudioFormat.WEBM
            else -> fallbackFormat
        }
    }

    fun choosePlaybackEngine(audio: TtsAudioResult): AudioPlaybackEngine {
        val isRawPcm = audio.format == VoiceAudioFormat.PCM && !isValidWavHeader(audio.bytes)
        return if (isRawPcm) {
            AudioPlaybackEngine.AUDIO_TRACK_PCM
        } else {
            AudioPlaybackEngine.MEDIA_PLAYER_ENCODED
        }
    }

    fun formatDuration(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val mm = safe / 60
        val ss = safe % 60
        return String.format(Locale.US, "%02d:%02d", mm, ss)
    }
}

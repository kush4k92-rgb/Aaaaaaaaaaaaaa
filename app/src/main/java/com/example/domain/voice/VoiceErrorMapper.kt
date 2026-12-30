package com.example.domain.voice

import android.speech.SpeechRecognizer

/**
 * Pure mapper from Android [SpeechRecognizer] error codes to structured,
 * user-actionable failures covering all distinct Phase 4 error conditions.
 */
object VoiceErrorMapper {

    // Android API 31/33 error constants defined explicitly so minSdk 24 builds safely
    private const val CODE_TOO_MANY_REQUESTS = 10
    private const val CODE_SERVER_DISCONNECTED = 11
    private const val CODE_LANGUAGE_NOT_SUPPORTED = 12
    private const val CODE_LANGUAGE_UNAVAILABLE = 13
    private const val CODE_CANNOT_CHECK_SUPPORT = 14

    fun mapAndroidError(errorCode: Int): VoiceRecognitionFailure = when (errorCode) {
        SpeechRecognizer.ERROR_AUDIO -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.AUDIO_RECORDING,
            rawAndroidErrorCode = errorCode,
            title = "Audio recording error",
            message = "Could not capture microphone audio. Check that no other app holds the mic and try again.",
            shouldBackoffInContinuous = true,
        )
        SpeechRecognizer.ERROR_CLIENT -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.CLIENT_CANCELLED,
            rawAndroidErrorCode = errorCode,
            title = "Speech session cancelled",
            message = "Voice recognition was cancelled before finishing.",
            shouldBackoffInContinuous = false,
        )
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.INSUFFICIENT_PERMISSION,
            rawAndroidErrorCode = errorCode,
            title = "Microphone permission required",
            message = "Allow Microphone access to use voice input, or switch to typed chat.",
            shouldBackoffInContinuous = false,
            isPermissionIssue = true,
        )
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.NO_SPEECH_TIMEOUT,
            rawAndroidErrorCode = errorCode,
            title = "No speech detected",
            message = "I didn't hear anything before listening timed out. Tap Mic to try again.",
            shouldBackoffInContinuous = false,
            isTransientNoSpeech = true,
        )
        SpeechRecognizer.ERROR_NO_MATCH -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.NO_MATCH,
            rawAndroidErrorCode = errorCode,
            title = "Couldn't understand speech",
            message = "No matching words were recognized. Speak clearly closer to the mic or type instead.",
            shouldBackoffInContinuous = false,
            isTransientNoSpeech = true,
        )
        SpeechRecognizer.ERROR_NETWORK -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.NETWORK_UNAVAILABLE,
            rawAndroidErrorCode = errorCode,
            title = "Speech network unavailable",
            message = "The device speech service needs an internet connection or an offline language pack.",
            shouldBackoffInContinuous = true,
        )
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.NETWORK_TIMEOUT,
            rawAndroidErrorCode = errorCode,
            title = "Speech network timeout",
            message = "Speech recognition timed out waiting for the recognition service.",
            shouldBackoffInContinuous = true,
        )
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.RECOGNIZER_BUSY,
            rawAndroidErrorCode = errorCode,
            title = "Speech recognizer busy",
            message = "The speech service is still closing a previous session. Wait a moment and retry.",
            shouldBackoffInContinuous = true,
        )
        SpeechRecognizer.ERROR_SERVER, CODE_SERVER_DISCONNECTED -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.SERVER_ERROR,
            rawAndroidErrorCode = errorCode,
            title = "Speech service error",
            message = "The Android speech recognition service returned a server error.",
            shouldBackoffInContinuous = true,
        )
        CODE_LANGUAGE_NOT_SUPPORTED, CODE_LANGUAGE_UNAVAILABLE, CODE_CANNOT_CHECK_SUPPORT -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.LANGUAGE_UNAVAILABLE,
            rawAndroidErrorCode = errorCode,
            title = "Language unavailable",
            message = "Selected voice language isn't installed or supported by the current speech service.",
            shouldBackoffInContinuous = true,
            isLanguageIssue = true,
        )
        CODE_TOO_MANY_REQUESTS -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.TOO_MANY_REQUESTS,
            rawAndroidErrorCode = errorCode,
            title = "Too many voice requests",
            message = "The speech recognition service rate-limited requests. Please pause briefly or type instead.",
            shouldBackoffInContinuous = true,
        )
        else -> VoiceRecognitionFailure(
            code = VoiceRecognitionErrorCode.UNKNOWN,
            rawAndroidErrorCode = errorCode,
            title = "Speech recognition error",
            message = "Speech recognition stopped unexpectedly (code $errorCode).",
            shouldBackoffInContinuous = true,
        )
    }
}

package com.example.core

import android.content.Context
import com.example.data.files.AndroidFileProcessor
import com.example.data.files.MlKitOcrEngine
import com.example.data.files.PdfBoxTextExtractor
import com.example.data.local.VivaDatabase
import com.example.data.provider.AndroidNetworkAvailabilityChecker
import com.example.data.provider.NetworkAvailabilityChecker
import com.example.data.provider.OpenAiCompatibleAdapter
import com.example.data.provider.ProviderAdapterRegistry
import com.example.data.repository.AuditLogRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.ProviderRepository
import com.example.data.repository.ProviderStore
import com.example.data.repository.SettingsStore
import com.example.data.security.AndroidKeystoreCredentialVault
import com.example.data.security.CredentialVault
import com.example.data.voice.AndroidApiAudioPlayer
import com.example.data.voice.AndroidAudioFocusController
import com.example.data.voice.AndroidAudioRecorderManager
import com.example.data.voice.AudioFocusController
import com.example.data.voice.ElevenLabsSttAdapter
import com.example.data.voice.ElevenLabsTtsAdapter
import com.example.data.voice.GeminiSttAdapter
import com.example.data.voice.GeminiTtsAdapter
import com.example.data.voice.OpenAiSttAdapter
import com.example.data.voice.OpenAiTtsAdapter
import com.example.data.voice.OpenRouterSttAdapter
import com.example.data.voice.OpenRouterTtsAdapter
import com.example.data.voice.VoiceAdapterRegistry
import com.example.data.voice.VoiceApiAudioPlayer
import com.example.data.voice.VoiceAudioRecorder
import com.example.domain.files.FileProcessor
import okhttp3.OkHttpClient

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val database: VivaDatabase by lazy { VivaDatabase.create(appContext) }

    val conversationRepository: ConversationRepository by lazy {
        ConversationRepository(
            database = database,
            conversationDao = database.conversationDao(),
            messageDao = database.messageDao(),
            messageVersionDao = database.messageVersionDao(),
            summaryDao = database.conversationSummaryDao(),
            attachmentDao = database.attachmentDao(),
        )
    }

    val auditLogRepository: AuditLogRepository by lazy {
        AuditLogRepository(database.auditLogDao())
    }

    val settingsStore: SettingsStore by lazy {
        SettingsStore(appContext)
    }

    val credentialVault: CredentialVault by lazy {
        AndroidKeystoreCredentialVault(appContext)
    }

    val networkAvailabilityChecker: NetworkAvailabilityChecker by lazy {
        AndroidNetworkAvailabilityChecker(appContext)
    }

    // No logging interceptor attached to avoid ever logging Authorization headers, API keys, or audio payloads
    val baseHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    val providerAdapterRegistry: ProviderAdapterRegistry by lazy {
        ProviderAdapterRegistry(
            adapters = listOf(
                OpenAiCompatibleAdapter(
                    baseClient = baseHttpClient,
                    networkChecker = networkAvailabilityChecker,
                ),
            ),
        )
    }

    val providerRepository: ProviderStore by lazy {
        ProviderRepository(
            context = appContext,
            credentialVault = credentialVault,
        )
    }

    // Revised Phase 4: API-based STT & TTS adapters (zero SpeechRecognizer / zero Android TextToSpeech)
    val voiceAdapterRegistry: VoiceAdapterRegistry by lazy {
        VoiceAdapterRegistry(
            sttAdapters = listOf(
                GeminiSttAdapter(baseHttpClient),
                OpenAiSttAdapter(baseHttpClient),
                ElevenLabsSttAdapter(baseHttpClient),
                OpenRouterSttAdapter(baseHttpClient),
            ),
            ttsAdapters = listOf(
                GeminiTtsAdapter(baseHttpClient),
                OpenAiTtsAdapter(baseHttpClient),
                ElevenLabsTtsAdapter(baseHttpClient),
                OpenRouterTtsAdapter(baseHttpClient),
            ),
        )
    }

    val audioRecorderManager: VoiceAudioRecorder by lazy {
        AndroidAudioRecorderManager(appContext)
    }

    val apiAudioPlayer: VoiceApiAudioPlayer by lazy {
        AndroidApiAudioPlayer(appContext)
    }

    val audioFocusController: AudioFocusController by lazy {
        AndroidAudioFocusController(appContext)
    }

    // Phase 5: File processing, PDF extraction, EXIF-safe image downsampling & ML Kit OCR
    val ocrEngine by lazy { MlKitOcrEngine(appContext) }
    val pdfTextExtractor by lazy { PdfBoxTextExtractor(appContext) }
    val fileProcessor: FileProcessor by lazy {
        AndroidFileProcessor(
            context = appContext,
            ocrEngine = ocrEngine,
            pdfTextExtractor = pdfTextExtractor,
        )
    }
}

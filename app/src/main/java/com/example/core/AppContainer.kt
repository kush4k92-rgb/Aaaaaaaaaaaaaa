package com.example.core

import android.content.Context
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
import okhttp3.OkHttpClient

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: VivaDatabase by lazy { VivaDatabase.create(appContext) }

    val conversationRepository: ConversationRepository by lazy {
        ConversationRepository(
            database = database,
            conversationDao = database.conversationDao(),
            messageDao = database.messageDao(),
            messageVersionDao = database.messageVersionDao(),
            summaryDao = database.conversationSummaryDao(),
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

    // No logging interceptor attached to avoid ever logging Authorization headers or secrets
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
}

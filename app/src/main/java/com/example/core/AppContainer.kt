package com.example.core

import android.content.Context
import com.example.data.local.VivaDatabase
import com.example.data.repository.AuditLogRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.SettingsStore

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: VivaDatabase by lazy { VivaDatabase.create(appContext) }

    val conversationRepository: ConversationRepository by lazy {
        ConversationRepository(
            conversationDao = database.conversationDao(),
            messageDao = database.messageDao(),
        )
    }

    val auditLogRepository: AuditLogRepository by lazy {
        AuditLogRepository(database.auditLogDao())
    }

    val settingsStore: SettingsStore by lazy {
        SettingsStore(appContext)
    }
}

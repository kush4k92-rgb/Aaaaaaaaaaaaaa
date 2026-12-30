package com.example.data.repository

import com.example.core.logging.LogRedactor
import com.example.data.local.dao.AuditLogDao
import com.example.data.local.dao.ConversationDao
import com.example.data.local.dao.MessageDao
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.MessageEntity
import com.example.domain.model.AttachedFileMeta
import com.example.domain.model.AuditLevel
import com.example.domain.model.MessageRole
import com.example.domain.model.deriveChatTitle
import java.util.UUID
import kotlinx.coroutines.flow.Flow

class ConversationRepository(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
) {
    fun observeConversations(query: String): Flow<List<ConversationEntity>> {
        val trimmed = query.trim()
        return if (trimmed.isEmpty()) {
            conversationDao.observeAll()
        } else {
            conversationDao.search(trimmed)
        }
    }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        messageDao.observeForConversation(conversationId)

    suspend fun createConversation(initialTitle: String = "New Chat"): ConversationEntity {
        val now = System.currentTimeMillis()
        val entity = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = initialTitle.ifBlank { "New Chat" },
            createdAt = now,
            updatedAt = now,
        )
        conversationDao.upsert(entity)
        return entity
    }

    suspend fun saveUserMessage(
        conversationId: String?,
        content: String,
        attachment: AttachedFileMeta?,
    ): String {
        val now = System.currentTimeMillis()
        val targetId = if (conversationId.isNullOrBlank()) {
            val titleSource = content.ifBlank { attachment?.displayName ?: "New Chat" }
            val created = ConversationEntity(
                id = UUID.randomUUID().toString(),
                title = deriveChatTitle(titleSource),
                createdAt = now,
                updatedAt = now,
            )
            conversationDao.upsert(created)
            created.id
        } else {
            val existing = conversationDao.getById(conversationId)
            if (existing != null && existing.title == "New Chat") {
                val titleSource = content.ifBlank { attachment?.displayName ?: "New Chat" }
                conversationDao.rename(existing.id, deriveChatTitle(titleSource), now)
            } else {
                conversationDao.touch(conversationId, now)
            }
            conversationId
        }

        val message = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = targetId,
            role = MessageRole.USER.name,
            content = content.trim(),
            attachmentName = attachment?.displayName,
            attachmentMime = attachment?.mimeType,
            attachmentSize = attachment?.sizeBytes,
            createdAt = now,
            status = "SAVED_LOCAL_NO_PROVIDER",
        )
        messageDao.insert(message)
        return targetId
    }

    suspend fun renameConversation(id: String, newTitle: String) {
        val sanitized = newTitle.trim()
        if (sanitized.isEmpty()) return
        conversationDao.rename(id, sanitized.take(80), System.currentTimeMillis())
    }

    suspend fun deleteConversation(id: String) {
        conversationDao.deleteById(id)
    }
}

class AuditLogRepository(
    private val auditLogDao: AuditLogDao,
) {
    val recentLogs: Flow<List<AuditLogEntity>> = auditLogDao.observeRecent()

    suspend fun record(
        level: AuditLevel,
        module: String,
        code: String,
        message: String,
    ) {
        val entry = AuditLogEntity(
            timestamp = System.currentTimeMillis(),
            level = level.name,
            module = module,
            code = code,
            message = LogRedactor.redact(message),
        )
        auditLogDao.insert(entry)
        auditLogDao.trimOldEntries()
    }

    suspend fun clearAll() {
        auditLogDao.clearAll()
    }

    fun formatExport(entries: List<AuditLogEntity>): String {
        if (entries.isEmpty()) return "viva v0.2.0 redacted audit log\n(no entries recorded)"
        val header = "viva v0.2.0 redacted audit log\nentries=${entries.size}\n---"
        val lines = entries.sortedBy { it.timestamp }.map { log ->
            val safeMsg = LogRedactor.redact(log.message)
            "${log.timestamp} | ${log.level} | ${log.module} | ${log.code} | $safeMsg"
        }
        return (listOf(header) + lines).joinToString("\n")
    }
}

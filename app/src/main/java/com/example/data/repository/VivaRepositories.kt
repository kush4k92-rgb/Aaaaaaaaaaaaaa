package com.example.data.repository

import androidx.room.withTransaction
import com.example.core.logging.LogRedactor
import com.example.data.local.VivaDatabase
import com.example.data.local.dao.AttachmentDao
import com.example.data.local.dao.AuditLogDao
import com.example.data.local.dao.ConversationDao
import com.example.data.local.dao.ConversationSummaryDao
import com.example.data.local.dao.MessageDao
import com.example.data.local.dao.MessageVersionDao
import com.example.data.local.entity.AttachmentEntity
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.ConversationSummaryEntity
import com.example.data.local.entity.MessageEntity
import com.example.data.local.entity.MessageVersionEntity
import com.example.domain.chat.ContextWindowBuilder
import com.example.domain.files.AnalysisRoute
import com.example.domain.files.AttachmentState
import com.example.domain.files.DraftAttachment
import com.example.domain.model.AuditLevel
import com.example.domain.model.MessageRole
import com.example.domain.model.MessageState
import com.example.domain.model.deriveChatTitle
import com.example.domain.model.formatFileSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray

data class SendTurnIds(
    val conversationId: String,
    val userMessageId: String,
    val assistantMessageId: String,
    val userOrderIndex: Int,
)

data class RegenerationTarget(
    val conversationId: String,
    val assistantMessageId: String,
    val targetUserOrderIndex: Int,
    val newVersionNumber: Int,
)

class ConversationRepository(
    private val database: VivaDatabase,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val messageVersionDao: MessageVersionDao,
    private val summaryDao: ConversationSummaryDao,
    private val attachmentDao: AttachmentDao = database.attachmentDao(),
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

    fun observeAttachments(conversationId: String): Flow<List<AttachmentEntity>> =
        attachmentDao.observeForConversation(conversationId)

    fun observeSummary(conversationId: String): Flow<ConversationSummaryEntity?> =
        summaryDao.observeForConversation(conversationId)

    suspend fun getConversation(conversationId: String): ConversationEntity? =
        conversationDao.getById(conversationId)

    suspend fun getMessagesSnapshot(conversationId: String): List<MessageEntity> =
        messageDao.getForConversation(conversationId)

    suspend fun getAttachmentsSnapshot(conversationId: String): List<AttachmentEntity> =
        attachmentDao.getForConversation(conversationId)

    suspend fun getAttachmentsForMessage(messageId: String): List<AttachmentEntity> =
        attachmentDao.getForMessage(messageId)

    suspend fun getSummarySnapshot(conversationId: String): ConversationSummaryEntity? =
        summaryDao.getForConversation(conversationId)

    suspend fun recoverInterruptedTurns() {
        messageDao.markDanglingInFlightAsCancelled()
        attachmentDao.markDanglingInFlightAsCancelled()
    }

    suspend fun updateAttachmentOutcomeForMessage(
        messageId: String,
        state: AttachmentState,
        analysisRoute: AnalysisRoute? = null,
        providerUsed: String? = null,
        modelUsed: String? = null,
        errorMessage: String? = null,
    ) {
        attachmentDao.updateOutcomeForMessage(
            messageId = messageId,
            state = state.name,
            analysisRoute = analysisRoute?.name,
            providerUsed = providerUsed,
            modelUsed = modelUsed,
            errorMessage = errorMessage,
        )
    }

    /**
     * Atomically creates or updates the conversation and inserts both the user prompt,
     * its persisted attachment metadata, and the pending assistant response placeholder.
     */
    suspend fun createTurnForSend(
        conversationId: String?,
        userText: String,
        providerId: String?,
        providerName: String?,
        modelId: String?,
        attachments: List<DraftAttachment> = emptyList(),
    ): SendTurnIds = database.withTransaction {
        val now = System.currentTimeMillis()
        val cleaned = userText.trim()
        val titleSeed = cleaned.ifBlank {
            attachments.firstOrNull()?.displayName ?: "Attached files"
        }
        val preview = cleaned.ifBlank {
            attachments.joinToString(", ") { it.displayName }
        }.replace(Regex("\\s+"), " ").take(90)

        val targetId = if (conversationId.isNullOrBlank()) {
            val newId = UUID.randomUUID().toString()
            val convo = ConversationEntity(
                id = newId,
                title = deriveChatTitle(titleSeed),
                createdAt = now,
                updatedAt = now,
                providerId = providerId,
                providerName = providerName,
                modelId = modelId,
                latestMessagePreview = preview,
            )
            conversationDao.upsert(convo)
            newId
        } else {
            val existing = conversationDao.getById(conversationId)
            if (existing == null) {
                val convo = ConversationEntity(
                    id = conversationId,
                    title = deriveChatTitle(titleSeed),
                    createdAt = now,
                    updatedAt = now,
                    providerId = providerId,
                    providerName = providerName,
                    modelId = modelId,
                    latestMessagePreview = preview,
                )
                conversationDao.upsert(convo)
            } else {
                if (existing.title == "New Chat") {
                    conversationDao.rename(existing.id, deriveChatTitle(titleSeed), now)
                }
                conversationDao.updateActivity(
                    id = existing.id,
                    preview = preview,
                    providerId = providerId,
                    providerName = providerName,
                    modelId = modelId,
                    updatedAt = now,
                )
            }
            conversationId
        }

        val maxOrder = messageDao.getMaxOrderIndex(targetId)
        val userOrder = maxOrder + 1
        val assistantOrder = userOrder + 1
        val userMsgId = UUID.randomUUID().toString()
        val assistantMsgId = UUID.randomUUID().toString()

        val summaryAttachment = attachments.firstOrNull()
        val attachmentLabel = when {
            attachments.isEmpty() -> null
            attachments.size == 1 -> summaryAttachment?.displayName
            else -> "${summaryAttachment?.displayName} (+${attachments.size - 1} more)"
        }
        val attachmentTokens = attachments.sumOf { it.estimatedTokens }

        messageDao.insert(
            MessageEntity(
                id = userMsgId,
                conversationId = targetId,
                role = MessageRole.USER.name,
                content = cleaned,
                attachmentName = attachmentLabel,
                attachmentMime = summaryAttachment?.mimeType,
                attachmentSize = attachments.sumOf { it.sizeBytes }.takeIf { attachments.isNotEmpty() },
                createdAt = now,
                status = MessageState.COMPLETED.name,
                orderIndex = userOrder,
                tokenEstimate = ContextWindowBuilder.estimateTokens(cleaned) + attachmentTokens,
            ),
        )

        if (attachments.isNotEmpty()) {
            val entities = attachments.map { att ->
                val allWarnings = (att.warnings + att.ocrWarnings).distinct()
                AttachmentEntity(
                    id = att.id,
                    messageId = userMsgId,
                    conversationId = targetId,
                    uriString = att.sourceUriString,
                    displayName = att.displayName,
                    mimeType = att.mimeType,
                    extension = att.extension,
                    fileTypeId = att.detectedType.id,
                    sizeBytes = att.sizeBytes,
                    state = AttachmentState.ANALYZING.name,
                    extractionMethod = att.extractionMethod.name,
                    analysisRoute = att.analysisRoute.name,
                    ocrUsed = att.ocrUsed,
                    pagesProcessed = att.pagesProcessed,
                    totalPages = att.totalPages,
                    selectedRange = att.selectedPageRange?.toString(),
                    bytesProcessed = att.bytesProcessed,
                    extractedChars = att.extractedChars,
                    estimatedTokens = att.estimatedTokens,
                    isTruncated = att.isTruncated,
                    truncationNote = att.truncationNote,
                    scannedPdfDetected = att.scannedPdfDetected,
                    warningsJson = if (allWarnings.isEmpty()) null else JSONArray(allWarnings).toString(),
                    retainedContent = att.extractedText?.take(MAX_RETAINED_CONTENT_CHARS),
                    thumbnailPath = att.previewPath,
                    providerUsed = providerName,
                    modelUsed = modelId,
                    errorMessage = att.errorMessage,
                    createdAt = att.createdAt,
                )
            }
            attachmentDao.insertAll(entities)
        }

        messageDao.insert(
            MessageEntity(
                id = assistantMsgId,
                conversationId = targetId,
                role = MessageRole.ASSISTANT.name,
                content = "",
                createdAt = now + 1,
                status = MessageState.SENDING.name,
                orderIndex = assistantOrder,
                activeVersion = 1,
                totalVersions = 1,
            ),
        )

        SendTurnIds(
            conversationId = targetId,
            userMessageId = userMsgId,
            assistantMessageId = assistantMsgId,
            userOrderIndex = userOrder,
        )
    }

    /**
     * Prepares regeneration of an assistant response without duplicating any user message
     * and without deleting or corrupting subsequent turns in the conversation.
     */
    suspend fun prepareAssistantRegeneration(
        assistantMessageId: String,
        modelId: String?,
    ): RegenerationTarget? = database.withTransaction {
        val current = messageDao.getById(assistantMessageId) ?: return@withTransaction null
        if (current.role != MessageRole.ASSISTANT.name) return@withTransaction null

        val allMsgs = messageDao.getForConversation(current.conversationId)
        val targetUser = allMsgs
            .filter { it.role == MessageRole.USER.name && it.orderIndex < current.orderIndex }
            .maxByOrNull { it.orderIndex }
            ?: return@withTransaction null

        val existingVersions = messageVersionDao.getForMessage(current.id)
        if (existingVersions.isEmpty() && (current.content.isNotBlank() || current.errorMessage != null)) {
            messageVersionDao.upsert(
                MessageVersionEntity(
                    id = UUID.randomUUID().toString(),
                    messageId = current.id,
                    conversationId = current.conversationId,
                    versionNumber = 1,
                    content = current.content,
                    status = current.status,
                    errorMessage = current.errorMessage,
                    modelId = modelId,
                    createdAt = current.createdAt,
                ),
            )
        }

        val currentTotal = maxOf(current.totalVersions, existingVersions.maxOfOrNull { it.versionNumber } ?: 1)
        val nextVersion = currentTotal + 1

        messageDao.updateStateAndContent(
            id = current.id,
            content = "",
            status = MessageState.SENDING.name,
            errorMessage = null,
            errorCode = null,
            tokenEstimate = null,
            activeVersion = nextVersion,
            totalVersions = nextVersion,
        )

        RegenerationTarget(
            conversationId = current.conversationId,
            assistantMessageId = current.id,
            targetUserOrderIndex = targetUser.orderIndex,
            newVersionNumber = nextVersion,
        )
    }

    suspend fun updateStreamingProgress(
        assistantMessageId: String,
        partialContent: String,
        activeVersion: Int,
        totalVersions: Int,
    ) {
        messageDao.updateStateAndContent(
            id = assistantMessageId,
            content = partialContent,
            status = MessageState.STREAMING.name,
            errorMessage = null,
            errorCode = null,
            tokenEstimate = ContextWindowBuilder.estimateTokens(partialContent),
            activeVersion = activeVersion,
            totalVersions = totalVersions,
        )
    }

    suspend fun finishAssistantTurn(
        conversationId: String,
        assistantMessageId: String,
        content: String,
        state: MessageState,
        errorMessage: String?,
        errorCode: Int?,
        modelId: String?,
        versionNumber: Int,
        totalVersions: Int,
    ) = database.withTransaction {
        val now = System.currentTimeMillis()
        messageDao.updateStateAndContent(
            id = assistantMessageId,
            content = content,
            status = state.name,
            errorMessage = errorMessage,
            errorCode = errorCode,
            tokenEstimate = ContextWindowBuilder.estimateTokens(content),
            activeVersion = versionNumber,
            totalVersions = totalVersions,
        )

        val existingVersion = messageVersionDao.getVersion(assistantMessageId, versionNumber)
        messageVersionDao.upsert(
            MessageVersionEntity(
                id = existingVersion?.id ?: UUID.randomUUID().toString(),
                messageId = assistantMessageId,
                conversationId = conversationId,
                versionNumber = versionNumber,
                content = content,
                status = state.name,
                errorMessage = errorMessage,
                modelId = modelId,
                createdAt = existingVersion?.createdAt ?: now,
            ),
        )

        val preview = when {
            content.isNotBlank() -> content.replace(Regex("\\s+"), " ").trim().take(90)
            errorMessage != null -> errorMessage.take(90)
            else -> null
        }
        if (preview != null) {
            conversationDao.updateActivity(
                id = conversationId,
                preview = preview,
                providerId = null,
                providerName = null,
                modelId = modelId,
                updatedAt = now,
            )
        } else {
            conversationDao.touch(conversationId, now)
        }
    }

    suspend fun selectAssistantVersion(assistantMessageId: String, targetVersion: Int) = database.withTransaction {
        val current = messageDao.getById(assistantMessageId) ?: return@withTransaction
        val version = messageVersionDao.getVersion(assistantMessageId, targetVersion) ?: return@withTransaction
        messageDao.updateStateAndContent(
            id = current.id,
            content = version.content,
            status = version.status,
            errorMessage = version.errorMessage,
            errorCode = null,
            tokenEstimate = ContextWindowBuilder.estimateTokens(version.content),
            activeVersion = version.versionNumber,
            totalVersions = current.totalVersions,
        )
    }

    suspend fun saveSummary(summary: ConversationSummaryEntity) = database.withTransaction {
        summaryDao.upsert(summary)
        conversationDao.updateSummaryCache(
            id = summary.conversationId,
            summary = summary.summaryText,
            untilOrder = summary.coveredUntilOrder,
        )
    }

    suspend fun renameConversation(id: String, newTitle: String) {
        val sanitized = newTitle.trim()
        if (sanitized.isEmpty()) return
        conversationDao.rename(id, sanitized.take(80), System.currentTimeMillis())
    }

    suspend fun deleteConversation(id: String) {
        conversationDao.deleteById(id)
    }

    fun formatConversationExport(
        conversation: ConversationEntity,
        messages: List<MessageEntity>,
        summary: ConversationSummaryEntity?,
        attachmentsByMessageId: Map<String, List<AttachmentEntity>> = emptyMap(),
    ): String {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val sb = StringBuilder()
        sb.append("# ").append(conversation.title).append("\n\n")
        sb.append("- Exported: ").append(dateFmt.format(Date())).append("\n")
        if (!conversation.providerName.isNullOrBlank() || !conversation.modelId.isNullOrBlank()) {
            sb.append("- Provider/Model: ")
                .append(listOfNotNull(conversation.providerName, conversation.modelId).joinToString(" / "))
                .append("\n")
        }
        sb.append("- Messages: ").append(messages.size).append("\n\n")

        if (summary != null && summary.summaryText.isNotBlank()) {
            sb.append("> **Context Summary (covers earlier turns):**\n")
            summary.summaryText.lines().forEach { line ->
                sb.append("> ").append(LogRedactor.redact(line)).append("\n")
            }
            sb.append("\n")
        }

        sb.append("---\n\n")
        for (msg in messages) {
            val roleHeading = when (msg.role) {
                MessageRole.USER.name -> "User"
                MessageRole.ASSISTANT.name -> "Assistant"
                else -> "Note"
            }
            val timeStr = dateFmt.format(Date(msg.createdAt))
            val state = MessageState.fromStored(msg.status)
            val stateTag = if (state != MessageState.COMPLETED) " [${state.name}]" else ""
            sb.append("## ").append(roleHeading).append(" (").append(timeStr).append(")").append(stateTag).append("\n\n")
            val attached = attachmentsByMessageId[msg.id].orEmpty()
            if (attached.isNotEmpty()) {
                sb.append("_Attachments:_\n")
                for (att in attached) {
                    val ocrTag = if (att.ocrUsed) ", OCR" else ""
                    val pageTag = if (att.totalPages > 0) ", ${att.pagesProcessed}/${att.totalPages} pages" else ""
                    sb.append("- ").append(att.displayName)
                        .append(" (").append(formatFileSize(att.sizeBytes))
                        .append(", ").append(att.mimeType)
                        .append(", state=").append(att.state)
                        .append(pageTag).append(ocrTag).append(")\n")
                    att.truncationNote?.let { note ->
                        sb.append("  - _Coverage note: ").append(LogRedactor.redact(note)).append("_\n")
                    }
                }
                sb.append("\n")
            }
            if (msg.content.isNotBlank()) {
                sb.append(LogRedactor.redact(msg.content)).append("\n\n")
            }
            if (!msg.errorMessage.isNullOrBlank()) {
                sb.append("_Error: ").append(LogRedactor.redact(msg.errorMessage)).append("_\n\n")
            }
        }
        return sb.toString().trimEnd() + "\n"
    }

    companion object {
        private const val MAX_RETAINED_CONTENT_CHARS = 24_000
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
        if (entries.isEmpty()) return "viva v0.5.0 redacted audit log\n(no entries recorded)"
        val header = "viva v0.5.0 redacted audit log\nentries=${entries.size}\n---"
        val lines = entries.sortedBy { it.timestamp }.map { log ->
            val safeMsg = LogRedactor.redact(log.message)
            "${log.timestamp} | ${log.level} | ${log.module} | ${log.code} | $safeMsg"
        }
        return (listOf(header) + lines).joinToString("\n")
    }
}

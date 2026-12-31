package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.AttachmentEntity
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.ConversationSummaryEntity
import com.example.data.local.entity.MessageEntity
import com.example.data.local.entity.MessageVersionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE is_archived = 0 ORDER BY is_pinned DESC, updated_at DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query(
        """
        SELECT DISTINCT c.* FROM conversations c
        LEFT JOIN messages m ON m.conversation_id = c.id
        LEFT JOIN message_attachments a ON a.conversation_id = c.id
        WHERE c.is_archived = 0
          AND (c.title LIKE '%' || :query || '%'
           OR m.content LIKE '%' || :query || '%'
           OR a.display_name LIKE '%' || :query || '%')
        ORDER BY c.is_pinned DESC, c.updated_at DESC
        """
    )
    fun search(query: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Query("UPDATE conversations SET title = :title, updated_at = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, title: String, updatedAt: Long)

    @Query("UPDATE conversations SET updated_at = :updatedAt WHERE id = :id")
    suspend fun touch(id: String, updatedAt: Long)

    @Query(
        """
        UPDATE conversations
        SET latest_message_preview = :preview,
            provider_id = COALESCE(:providerId, provider_id),
            provider_name = COALESCE(:providerName, provider_name),
            model_id = COALESCE(:modelId, model_id),
            updated_at = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateActivity(
        id: String,
        preview: String?,
        providerId: String?,
        providerName: String?,
        modelId: String?,
        updatedAt: Long,
    )

    @Query("UPDATE conversations SET summary = :summary, summarized_until_order = :untilOrder WHERE id = :id")
    suspend fun updateSummaryCache(id: String, summary: String?, untilOrder: Int)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface MessageDao {
    @Query(
        """
        SELECT * FROM messages
        WHERE conversation_id = :conversationId
        ORDER BY order_index ASC, created_at ASC, id ASC
        """
    )
    fun observeForConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query(
        """
        SELECT * FROM messages
        WHERE conversation_id = :conversationId
        ORDER BY order_index ASC, created_at ASC, id ASC
        """
    )
    suspend fun getForConversation(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MessageEntity?

    @Query("SELECT COALESCE(MAX(order_index), 0) FROM messages WHERE conversation_id = :conversationId")
    suspend fun getMaxOrderIndex(conversationId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: MessageEntity)

    @Query(
        """
        UPDATE messages
        SET content = :content,
            status = :status,
            error_message = :errorMessage,
            error_code = :errorCode,
            token_estimate = :tokenEstimate,
            active_version = :activeVersion,
            total_versions = :totalVersions
        WHERE id = :id
        """
    )
    suspend fun updateStateAndContent(
        id: String,
        content: String,
        status: String,
        errorMessage: String?,
        errorCode: Int?,
        tokenEstimate: Int?,
        activeVersion: Int,
        totalVersions: Int,
    )

    @Query(
        """
        UPDATE messages
        SET status = 'CANCELLED',
            error_message = COALESCE(error_message, 'Interrupted before completion')
        WHERE status IN ('SENDING', 'STREAMING')
        """
    )
    suspend fun markDanglingInFlightAsCancelled()

    @Query("DELETE FROM messages WHERE conversation_id = :conversationId")
    suspend fun deleteForConversation(conversationId: String)
}

@Dao
interface MessageVersionDao {
    @Query("SELECT * FROM message_versions WHERE message_id = :messageId ORDER BY version_number ASC")
    fun observeForMessage(messageId: String): Flow<List<MessageVersionEntity>>

    @Query("SELECT * FROM message_versions WHERE message_id = :messageId ORDER BY version_number ASC")
    suspend fun getForMessage(messageId: String): List<MessageVersionEntity>

    @Query("SELECT * FROM message_versions WHERE message_id = :messageId AND version_number = :version LIMIT 1")
    suspend fun getVersion(messageId: String, version: Int): MessageVersionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(version: MessageVersionEntity)
}

@Dao
interface ConversationSummaryDao {
    @Query("SELECT * FROM conversation_summaries WHERE conversation_id = :conversationId LIMIT 1")
    fun observeForConversation(conversationId: String): Flow<ConversationSummaryEntity?>

    @Query("SELECT * FROM conversation_summaries WHERE conversation_id = :conversationId LIMIT 1")
    suspend fun getForConversation(conversationId: String): ConversationSummaryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(summary: ConversationSummaryEntity)

    @Query("DELETE FROM conversation_summaries WHERE conversation_id = :conversationId")
    suspend fun deleteForConversation(conversationId: String)
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM message_attachments WHERE conversation_id = :conversationId ORDER BY created_at ASC")
    fun observeForConversation(conversationId: String): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM message_attachments WHERE conversation_id = :conversationId ORDER BY created_at ASC")
    suspend fun getForConversation(conversationId: String): List<AttachmentEntity>

    @Query("SELECT * FROM message_attachments WHERE message_id = :messageId ORDER BY created_at ASC")
    suspend fun getForMessage(messageId: String): List<AttachmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(attachments: List<AttachmentEntity>)

    @Query(
        """
        UPDATE message_attachments
        SET state = :state,
            analysis_route = COALESCE(:analysisRoute, analysis_route),
            provider_used = COALESCE(:providerUsed, provider_used),
            model_used = COALESCE(:modelUsed, model_used),
            error_message = :errorMessage
        WHERE message_id = :messageId
        """
    )
    suspend fun updateOutcomeForMessage(
        messageId: String,
        state: String,
        analysisRoute: String?,
        providerUsed: String?,
        modelUsed: String?,
        errorMessage: String?,
    )

    @Query(
        """
        UPDATE message_attachments
        SET state = 'CANCELLED',
            error_message = COALESCE(error_message, 'Interrupted before completion')
        WHERE state IN ('UPLOADING', 'ANALYZING')
        """
    )
    suspend fun markDanglingInFlightAsCancelled()
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC, id DESC LIMIT 250")
    fun observeRecent(): Flow<List<AuditLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: AuditLogEntity)

    @Query("DELETE FROM audit_logs")
    suspend fun clearAll()

    @Query(
        """
        DELETE FROM audit_logs WHERE id NOT IN (
            SELECT id FROM audit_logs ORDER BY timestamp DESC, id DESC LIMIT 500
        )
        """
    )
    suspend fun trimOldEntries()
}

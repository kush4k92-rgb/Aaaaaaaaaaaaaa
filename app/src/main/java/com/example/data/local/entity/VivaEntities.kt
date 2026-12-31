package com.example.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val summary: String? = null,
    @ColumnInfo(name = "is_pinned") val isPinned: Boolean = false,
    @ColumnInfo(name = "provider_id") val providerId: String? = null,
    @ColumnInfo(name = "provider_name") val providerName: String? = null,
    @ColumnInfo(name = "model_id") val modelId: String? = null,
    @ColumnInfo(name = "latest_message_preview") val latestMessagePreview: String? = null,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false,
    @ColumnInfo(name = "summarized_until_order") val summarizedUntilOrder: Int = 0,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("conversation_id"),
        Index(value = ["conversation_id", "order_index"]),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    val role: String,
    val content: String,
    @ColumnInfo(name = "attachment_name") val attachmentName: String? = null,
    @ColumnInfo(name = "attachment_mime") val attachmentMime: String? = null,
    @ColumnInfo(name = "attachment_size") val attachmentSize: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val status: String = "COMPLETED",
    @ColumnInfo(name = "order_index") val orderIndex: Int = 0,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "error_code") val errorCode: Int? = null,
    @ColumnInfo(name = "token_estimate") val tokenEstimate: Int? = null,
    @ColumnInfo(name = "active_version") val activeVersion: Int = 1,
    @ColumnInfo(name = "total_versions") val totalVersions: Int = 1,
)

@Entity(
    tableName = "message_versions",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("message_id"),
        Index("conversation_id"),
    ],
)
data class MessageVersionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "message_id") val messageId: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "version_number") val versionNumber: Int,
    val content: String,
    val status: String,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "model_id") val modelId: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(
    tableName = "conversation_summaries",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ConversationSummaryEntity(
    @PrimaryKey @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "summary_text") val summaryText: String,
    @ColumnInfo(name = "covered_until_order") val coveredUntilOrder: Int,
    @ColumnInfo(name = "source_message_count") val sourceMessageCount: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "is_local_extractive") val isLocalExtractive: Boolean = true,
)

@Entity(
    tableName = "message_attachments",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("message_id"),
        Index("conversation_id"),
    ],
)
data class AttachmentEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "message_id") val messageId: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    @ColumnInfo(name = "uri_string") val uriString: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    val extension: String,
    @ColumnInfo(name = "file_type_id") val fileTypeId: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    val state: String,
    @ColumnInfo(name = "extraction_method") val extractionMethod: String,
    @ColumnInfo(name = "analysis_route") val analysisRoute: String,
    @ColumnInfo(name = "ocr_used") val ocrUsed: Boolean = false,
    @ColumnInfo(name = "pages_processed") val pagesProcessed: Int = 0,
    @ColumnInfo(name = "total_pages") val totalPages: Int = 0,
    @ColumnInfo(name = "selected_range") val selectedRange: String? = null,
    @ColumnInfo(name = "bytes_processed") val bytesProcessed: Long = 0L,
    @ColumnInfo(name = "extracted_chars") val extractedChars: Int = 0,
    @ColumnInfo(name = "estimated_tokens") val estimatedTokens: Int = 0,
    @ColumnInfo(name = "is_truncated") val isTruncated: Boolean = false,
    @ColumnInfo(name = "truncation_note") val truncationNote: String? = null,
    @ColumnInfo(name = "scanned_pdf_detected") val scannedPdfDetected: Boolean = false,
    @ColumnInfo(name = "warnings_json") val warningsJson: String? = null,
    @ColumnInfo(name = "retained_content") val retainedContent: String? = null,
    @ColumnInfo(name = "thumbnail_path") val thumbnailPath: String? = null,
    @ColumnInfo(name = "provider_used") val providerUsed: String? = null,
    @ColumnInfo(name = "model_used") val modelUsed: String? = null,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestamp: Long,
    val level: String,
    val module: String,
    val code: String,
    val message: String,
)

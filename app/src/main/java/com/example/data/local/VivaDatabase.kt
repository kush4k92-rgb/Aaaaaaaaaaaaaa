package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.dao.AuditLogDao
import com.example.data.local.dao.ConversationDao
import com.example.data.local.dao.ConversationSummaryDao
import com.example.data.local.dao.MessageDao
import com.example.data.local.dao.MessageVersionDao
import com.example.data.local.entity.AuditLogEntity
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.ConversationSummaryEntity
import com.example.data.local.entity.MessageEntity
import com.example.data.local.entity.MessageVersionEntity

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        MessageVersionEntity::class,
        ConversationSummaryEntity::class,
        AuditLogEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class VivaDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun messageVersionDao(): MessageVersionDao
    abstract fun conversationSummaryDao(): ConversationSummaryDao
    abstract fun auditLogDao(): AuditLogDao

    companion object {
        private const val DB_NAME = "viva_local.db"

        /**
         * Non-destructive migration from Phase 1/2 schema (v1) to Phase 3 schema (v2).
         * Preserves existing conversations, messages, and audit logs while adding
         * deterministic ordering, message state columns, response versions, and summaries.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN provider_id TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN provider_name TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN model_id TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN latest_message_preview TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN is_archived INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversations ADD COLUMN summarized_until_order INTEGER NOT NULL DEFAULT 0")

                db.execSQL("ALTER TABLE messages ADD COLUMN order_index INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN error_message TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN error_code INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN token_estimate INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN active_version INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE messages ADD COLUMN total_versions INTEGER NOT NULL DEFAULT 1")

                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_messages_conversation_id_order_index ON messages(conversation_id, order_index)",
                )

                // Backfill deterministic order_index for v1 messages based on created_at
                db.execSQL(
                    """
                    UPDATE messages
                    SET order_index = (
                        SELECT COUNT(*)
                        FROM messages m2
                        WHERE m2.conversation_id = messages.conversation_id
                          AND (m2.created_at < messages.created_at OR (m2.created_at = messages.created_at AND m2.id <= messages.id))
                    )
                    """.trimIndent(),
                )

                // Normalize legacy Phase 1 status flags to COMPLETED
                db.execSQL(
                    "UPDATE messages SET status = 'COMPLETED' WHERE status IN ('SAVED_LOCAL', 'SAVED_LOCAL_NO_PROVIDER')",
                )

                // Backfill latest_message_preview for existing conversations
                db.execSQL(
                    """
                    UPDATE conversations
                    SET latest_message_preview = (
                        SELECT SUBSTR(TRIM(m.content), 1, 90)
                        FROM messages m
                        WHERE m.conversation_id = conversations.id
                        ORDER BY m.order_index DESC, m.created_at DESC
                        LIMIT 1
                    )
                    """.trimIndent(),
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS message_versions (
                        id TEXT NOT NULL PRIMARY KEY,
                        message_id TEXT NOT NULL,
                        conversation_id TEXT NOT NULL,
                        version_number INTEGER NOT NULL,
                        content TEXT NOT NULL,
                        status TEXT NOT NULL,
                        error_message TEXT,
                        model_id TEXT,
                        created_at INTEGER NOT NULL,
                        FOREIGN KEY(message_id) REFERENCES messages(id) ON DELETE CASCADE,
                        FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_message_versions_message_id ON message_versions(message_id)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_message_versions_conversation_id ON message_versions(conversation_id)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS conversation_summaries (
                        conversation_id TEXT NOT NULL PRIMARY KEY,
                        summary_text TEXT NOT NULL,
                        covered_until_order INTEGER NOT NULL,
                        source_message_count INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL,
                        is_local_extractive INTEGER NOT NULL DEFAULT 1,
                        FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
            }
        }

        fun create(context: Context): VivaDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                VivaDatabase::class.java,
                DB_NAME,
            )
                .addMigrations(MIGRATION_1_2)
                .build()
        }
    }
}

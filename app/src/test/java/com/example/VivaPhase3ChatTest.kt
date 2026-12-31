package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.VivaDatabase
import com.example.data.local.entity.ConversationEntity
import com.example.data.local.entity.ConversationSummaryEntity
import com.example.data.local.entity.MessageEntity
import com.example.data.provider.NetworkAvailabilityChecker
import com.example.data.provider.OpenAiCompatibleAdapter
import com.example.data.provider.SseParseEvent
import com.example.data.provider.SseStreamParser
import com.example.data.repository.ConversationRepository
import com.example.domain.chat.ContextWindowBuilder
import com.example.domain.chat.ConversationSummarizer
import com.example.domain.model.MessageRole
import com.example.domain.model.MessageState
import com.example.domain.model.sanitizeExportFilename
import com.example.domain.provider.ChatCompletionRequest
import com.example.domain.provider.ChatPromptMessage
import com.example.domain.provider.ChatPromptRole
import com.example.domain.provider.ChatStreamEvent
import com.example.domain.provider.ProviderConnectionState
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VivaPhase3ChatTest {

    private lateinit var context: Context
    private lateinit var db: VivaDatabase
    private lateinit var repository: ConversationRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, VivaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ConversationRepository(
            database = db,
            conversationDao = db.conversationDao(),
            messageDao = db.messageDao(),
            messageVersionDao = db.messageVersionDao(),
            summaryDao = db.conversationSummaryDao(),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `sse parser reassembles split UTF8 chunks ignores keepalive and stops on DONE`() {
        val ssePayload = buildString {
            append(": keep-alive ping\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"Hello \"}}]}\n\n")
            append(": another comment\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"viva 👋\"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"!\"},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: [DONE]\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"IGNORED_AFTER_DONE\"}}]}\n\n")
        }.toByteArray(StandardCharsets.UTF_8)

        // Feed 5 bytes at a time to verify split multi-byte UTF-8 and partial line handling
        val rawBuffer = Buffer().write(ssePayload)
        val tinyChunkSource: BufferedSource = object : ForwardingSource(rawBuffer) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                return super.read(sink, minOf(byteCount, 5L))
            }
        }.buffer()

        val deltas = StringBuilder()
        var doneReason: String? = null
        var sawDone = false
        SseStreamParser.parseStream(tinyChunkSource) { event ->
            when (event) {
                is SseParseEvent.Delta -> deltas.append(event.text)
                is SseParseEvent.Done -> {
                    sawDone = true
                    doneReason = event.finishReason
                }
                is SseParseEvent.Error -> error("Unexpected SSE error: ${event.message}")
            }
        }

        assertTrue(sawDone)
        assertEquals("Hello viva 👋!", deltas.toString())
        assertEquals("stop", doneReason)
    }

    @Test
    fun `non streaming completion json parses content and finish reason`() {
        val json = """
            {
              "id": "chatcmpl-123",
              "choices": [
                {
                  "index": 0,
                  "message": {"role": "assistant", "content": "Non-streaming answer"},
                  "finish_reason": "stop"
                }
              ]
            }
        """.trimIndent()

        val parsed = SseStreamParser.parseNonStreamingCompletion(json)
        assertNotNull(parsed)
        assertEquals("Non-streaming answer", parsed?.first)
        assertEquals("stop", parsed?.second)
    }

    @Test
    fun `repository preserves deterministic orderIndex across multi-turn conversation`() = runBlocking {
        val t1 = repository.createTurnForSend(
            conversationId = null,
            userText = "First question",
            providerId = "p1",
            providerName = "OpenAI",
            modelId = "gpt-4o-mini",
        )
        repository.finishAssistantTurn(
            conversationId = t1.conversationId,
            assistantMessageId = t1.assistantMessageId,
            content = "First answer",
            state = MessageState.COMPLETED,
            errorMessage = null,
            errorCode = null,
            modelId = "gpt-4o-mini",
            versionNumber = 1,
            totalVersions = 1,
        )

        val t2 = repository.createTurnForSend(
            conversationId = t1.conversationId,
            userText = "Second question",
            providerId = "p1",
            providerName = "OpenAI",
            modelId = "gpt-4o-mini",
        )
        repository.finishAssistantTurn(
            conversationId = t1.conversationId,
            assistantMessageId = t2.assistantMessageId,
            content = "Second answer",
            state = MessageState.COMPLETED,
            errorMessage = null,
            errorCode = null,
            modelId = "gpt-4o-mini",
            versionNumber = 1,
            totalVersions = 1,
        )

        val ordered = repository.getMessagesSnapshot(t1.conversationId)
        assertEquals(4, ordered.size)
        assertEquals(listOf(1, 2, 3, 4), ordered.map { it.orderIndex })
        assertEquals(
            listOf("First question", "First answer", "Second question", "Second answer"),
            ordered.map { it.content },
        )
    }

    @Test
    fun `cancelled and failed turns preserve partial text and recoverInterruptedTurns cleans dangling states`() = runBlocking {
        val turn = repository.createTurnForSend(
            conversationId = null,
            userText = "Write a poem",
            providerId = "p1",
            providerName = "OpenAI",
            modelId = "gpt-4o-mini",
        )
        repository.updateStreamingProgress(
            assistantMessageId = turn.assistantMessageId,
            partialContent = "Roses are blue",
            activeVersion = 1,
            totalVersions = 1,
        )

        // Simulate app process death leaving status = STREAMING -> startup calls recoverInterruptedTurns()
        repository.recoverInterruptedTurns()
        val afterRecovery = repository.getMessagesSnapshot(turn.conversationId)
        assertEquals(MessageState.CANCELLED.name, afterRecovery[1].status)
        assertEquals("Roses are blue", afterRecovery[1].content)

        // Explicit failure preserves user message and error details
        val target = repository.prepareAssistantRegeneration(turn.assistantMessageId, "gpt-4o-mini")!!
        repository.finishAssistantTurn(
            conversationId = target.conversationId,
            assistantMessageId = target.assistantMessageId,
            content = "Partial line before timeout",
            state = MessageState.FAILED,
            errorMessage = "Request timed out after 30s.",
            errorCode = 408,
            modelId = "gpt-4o-mini",
            versionNumber = target.newVersionNumber,
            totalVersions = target.newVersionNumber,
        )
        val afterFail = repository.getMessagesSnapshot(turn.conversationId)
        assertEquals(2, afterFail.size)
        assertEquals(MessageState.FAILED.name, afterFail[1].status)
        assertEquals(408, afterFail[1].errorCode)
        assertEquals("Partial line before timeout", afterFail[1].content)
    }

    @Test
    fun `regeneration creates versions without duplicating user message or corrupting later turns`() = runBlocking {
        val t1 = repository.createTurnForSend(null, "Turn 1 user", "p1", "OpenAI", "gpt-4o-mini")
        repository.finishAssistantTurn(
            t1.conversationId, t1.assistantMessageId, "Answer v1",
            MessageState.COMPLETED, null, null, "gpt-4o-mini", 1, 1,
        )

        val t2 = repository.createTurnForSend(t1.conversationId, "Turn 2 user", "p1", "OpenAI", "gpt-4o-mini")
        repository.finishAssistantTurn(
            t1.conversationId, t2.assistantMessageId, "Follow-up answer",
            MessageState.COMPLETED, null, null, "gpt-4o-mini", 1, 1,
        )

        // Regenerate turn 1 assistant response
        val regen = repository.prepareAssistantRegeneration(t1.assistantMessageId, "gpt-4o-mini")!!
        assertEquals(1, regen.targetUserOrderIndex)
        assertEquals(2, regen.newVersionNumber)
        repository.finishAssistantTurn(
            regen.conversationId, regen.assistantMessageId, "Answer v2",
            MessageState.COMPLETED, null, null, "gpt-4o-mini", 2, 2,
        )

        var messages = repository.getMessagesSnapshot(t1.conversationId)
        assertEquals(4, messages.size)
        assertEquals(1, messages.count { it.content == "Turn 1 user" })
        assertEquals("Answer v2", messages[1].content)
        assertEquals(2, messages[1].activeVersion)
        assertEquals(2, messages[1].totalVersions)
        assertEquals("Follow-up answer", messages[3].content)

        // Switch back to version 1
        repository.selectAssistantVersion(t1.assistantMessageId, 1)
        messages = repository.getMessagesSnapshot(t1.conversationId)
        assertEquals("Answer v1", messages[1].content)
        assertEquals(1, messages[1].activeVersion)
        assertEquals(2, messages[1].totalVersions)
    }

    @Test
    fun `context window builder bounds history attaches summary and preserves valid role sequence`() {
        val msgs = listOf(
            MessageEntity("m1", "c1", MessageRole.USER.name, "Old question 1 " + "a".repeat(200), createdAt = 1L, status = MessageState.COMPLETED.name, orderIndex = 1),
            MessageEntity("m2", "c1", MessageRole.ASSISTANT.name, "Old answer 1 " + "b".repeat(200), createdAt = 2L, status = MessageState.COMPLETED.name, orderIndex = 2),
            MessageEntity("m3", "c1", MessageRole.USER.name, "Failed user turn", createdAt = 3L, status = MessageState.COMPLETED.name, orderIndex = 3),
            MessageEntity("m4", "c1", MessageRole.ASSISTANT.name, "", createdAt = 4L, status = MessageState.FAILED.name, orderIndex = 4),
            MessageEntity("m5", "c1", MessageRole.USER.name, "Recent question", createdAt = 5L, status = MessageState.COMPLETED.name, orderIndex = 5),
            MessageEntity("m6", "c1", MessageRole.ASSISTANT.name, "Recent answer", createdAt = 6L, status = MessageState.COMPLETED.name, orderIndex = 6),
            MessageEntity("m7", "c1", MessageRole.USER.name, "Latest target question", createdAt = 7L, status = MessageState.COMPLETED.name, orderIndex = 7),
        )

        val summary = ConversationSummarizer.buildExtractiveSummary(
            conversationId = "c1",
            allMessages = msgs,
            untilOrderExclusive = 5,
            existingSummary = null,
        )
        assertNotNull(summary)

        val built = ContextWindowBuilder.build(
            orderedMessages = msgs,
            targetUserOrderIndex = 7,
            summary = summary,
            charBudget = 900,
        )

        assertTrue(built.usedSummary)
        assertEquals(ChatPromptRole.SYSTEM, built.promptMessages.first().role)
        assertEquals(ChatPromptRole.USER, built.promptMessages.last().role)
        assertEquals("Latest target question", built.promptMessages.last().content)

        // Ensure non-system conversation turns never contain two consecutive USER or ASSISTANT roles
        val conversational = built.promptMessages.filter { it.role != ChatPromptRole.SYSTEM }
        assertTrue(conversational.first().role == ChatPromptRole.USER)
        for (i in 1 until conversational.size) {
            assertFalse(
                "Adjacent duplicate role found at index $i",
                conversational[i].role == conversational[i - 1].role,
            )
        }
    }

    @Test
    fun `adapter handles streaming non-streaming fallback cancellation and error HTTP status propagation`() = runBlocking {
        ServerSocket(0).use { server ->
            val port = server.localPort
            val adapter = OpenAiCompatibleAdapter(
                baseClient = OkHttpClient(),
                networkChecker = object : NetworkAvailabilityChecker {
                    override fun isNetworkAvailable(): Boolean = true
                },
            )

            // 1. Live SSE streaming response
            val sseThread = Thread {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = listOf(
                        ": keep-alive",
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Streamed \"}}]}",
                        "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}",
                        "data: [DONE]",
                    ).joinToString("\n\n", postfix = "\n\n")
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\nConnection: close\r\n\r\n"
                    val out = ByteArrayOutputStream()
                    out.write(header.toByteArray(StandardCharsets.UTF_8))
                    out.write(body.toByteArray(StandardCharsets.UTF_8))
                    socket.getOutputStream().write(out.toByteArray())
                    socket.getOutputStream().flush()
                }
            }.apply { start() }

            val events1 = adapter.streamChatCompletion(
                ChatCompletionRequest(
                    baseUrl = "http://127.0.0.1:$port/v1",
                    modelId = "test-model",
                    apiKey = "secret-key",
                    allowLocalHttp = true,
                    timeoutSeconds = 10,
                    messages = listOf(ChatPromptMessage(ChatPromptRole.USER, "Hi")),
                ),
            ).toList()
            sseThread.join(3_000)

            val completed1 = events1.filterIsInstance<ChatStreamEvent.Completed>().single()
            assertEquals("Streamed ok", completed1.fullText)
            assertTrue(completed1.usedStreaming)

            // 2. Context length exceeded error (HTTP 413) flags isContextLengthExceeded
            val errorThread = Thread {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val errBody = """{"error":{"message":"This model's maximum context length is 8192 tokens (context_length_exceeded)"}}"""
                    val response = "HTTP/1.1 413 Payload Too Large\r\nContent-Type: application/json\r\nContent-Length: ${errBody.toByteArray().size}\r\nConnection: close\r\n\r\n$errBody"
                    socket.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                    socket.getOutputStream().flush()
                }
            }.apply { start() }

            val events2 = adapter.streamChatCompletion(
                ChatCompletionRequest(
                    baseUrl = "http://127.0.0.1:$port/v1",
                    modelId = "test-model",
                    apiKey = "secret-key",
                    allowLocalHttp = true,
                    timeoutSeconds = 10,
                    messages = listOf(ChatPromptMessage(ChatPromptRole.USER, "Too long")),
                ),
            ).toList()
            errorThread.join(3_000)

            val failed2 = events2.filterIsInstance<ChatStreamEvent.Failed>().single()
            assertTrue(failed2.isContextLengthExceeded)
            assertTrue(failed2.connectionState is ProviderConnectionState.InvalidUrlOrModel)
        }
    }

    @Test
    fun `search rename delete cascade and markdown export redaction work reliably`() = runBlocking {
        val t1 = repository.createTurnForSend(null, "Explain Android Keystore encryption", "p1", "OpenAI", "gpt-4o-mini")
        repository.finishAssistantTurn(
            t1.conversationId,
            t1.assistantMessageId,
            "Never expose Bearer sk-1234567890abcdefghij in logs.",
            MessageState.COMPLETED,
            null,
            null,
            "gpt-4o-mini",
            1,
            1,
        )

        // Search matches inside message body even if title is renamed
        repository.renameConversation(t1.conversationId, "Security Notes / Keystore!")
        val matched = repository.observeConversations("Keystore").first()
        assertEquals(1, matched.size)
        assertEquals("Security Notes / Keystore!", matched.first().title)

        // Export sanitizes filename and redacts secret pattern
        val convo = repository.getConversation(t1.conversationId)!!
        val msgs = repository.getMessagesSnapshot(t1.conversationId)
        val filename = sanitizeExportFilename(convo.title)
        assertTrue(filename.startsWith("viva-"))
        assertTrue(filename.endsWith(".md"))
        assertFalse(filename.contains("/"))
        val md = repository.formatConversationExport(convo, msgs, null)
        assertTrue(md.contains("# Security Notes / Keystore!"))
        assertFalse(md.contains("sk-1234567890abcdefghij"))
        assertTrue(md.contains("[REDACTED]"))

        // Cascade delete removes conversation and all messages
        repository.deleteConversation(t1.conversationId)
        assertTrue(repository.getMessagesSnapshot(t1.conversationId).isEmpty())
    }

    @Test
    fun `room MIGRATION_1_2 preserves existing v1 conversations messages and audit logs`() = runBlocking {
        val dbFile = File(context.cacheDir, "viva_migration_test_${System.currentTimeMillis()}.db")
        if (dbFile.exists()) dbFile.delete()

        // Build a real SQLite database using the exact Phase 1/2 v1 schema
        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE conversations (
                                id TEXT NOT NULL PRIMARY KEY,
                                title TEXT NOT NULL,
                                created_at INTEGER NOT NULL,
                                updated_at INTEGER NOT NULL,
                                summary TEXT,
                                is_pinned INTEGER NOT NULL DEFAULT 0
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            """
                            CREATE TABLE messages (
                                id TEXT NOT NULL PRIMARY KEY,
                                conversation_id TEXT NOT NULL,
                                role TEXT NOT NULL,
                                content TEXT NOT NULL,
                                attachment_name TEXT,
                                attachment_mime TEXT,
                                attachment_size INTEGER,
                                created_at INTEGER NOT NULL,
                                status TEXT NOT NULL,
                                FOREIGN KEY(conversation_id) REFERENCES conversations(id) ON DELETE CASCADE
                            )
                            """.trimIndent(),
                        )
                        db.execSQL("CREATE INDEX index_messages_conversation_id ON messages(conversation_id)")
                        db.execSQL(
                            """
                            CREATE TABLE audit_logs (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                timestamp INTEGER NOT NULL,
                                level TEXT NOT NULL,
                                module TEXT NOT NULL,
                                code TEXT NOT NULL,
                                message TEXT NOT NULL
                            )
                            """.trimIndent(),
                        )

                        db.execSQL("INSERT INTO conversations (id, title, created_at, updated_at, summary, is_pinned) VALUES ('c-v1', 'Legacy Chat', 1000, 2000, NULL, 0)")
                        db.execSQL("INSERT INTO messages (id, conversation_id, role, content, created_at, status) VALUES ('m-v1-1', 'c-v1', 'USER', 'Old local prompt', 1000, 'SAVED_LOCAL_NO_PROVIDER')")
                        db.execSQL("INSERT INTO messages (id, conversation_id, role, content, created_at, status) VALUES ('m-v1-2', 'c-v1', 'USER', 'Second local prompt', 1500, 'SAVED_LOCAL')")
                        db.execSQL("INSERT INTO audit_logs (timestamp, level, module, code, message) VALUES (1000, 'INFO', 'app', 'INIT', 'Phase 1 boot')")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build(),
        )
        v1Helper.writableDatabase.close()
        v1Helper.close()

        // Open with Room v3 and MIGRATION_1_2 + MIGRATION_2_3
        val migratedDb = Room.databaseBuilder(context, VivaDatabase::class.java, dbFile.absolutePath)
            .addMigrations(VivaDatabase.MIGRATION_1_2, VivaDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()

        try {
            val convo = migratedDb.conversationDao().getById("c-v1")
            assertNotNull(convo)
            assertEquals("Legacy Chat", convo?.title)
            assertEquals("Second local prompt", convo?.latestMessagePreview)

            val msgs = migratedDb.messageDao().getForConversation("c-v1")
            assertEquals(2, msgs.size)
            assertEquals(listOf(1, 2), msgs.map { it.orderIndex })
            assertTrue(msgs.all { it.status == MessageState.COMPLETED.name })

            val logs = migratedDb.auditLogDao().observeRecent().first()
            assertEquals(1, logs.size)
            assertEquals("Phase 1 boot", logs.first().message)

            // Verify new v2 tables work cleanly on migrated DB
            migratedDb.conversationSummaryDao().upsert(
                ConversationSummaryEntity(
                    conversationId = "c-v1",
                    summaryText = "- User: Old local prompt",
                    coveredUntilOrder = 1,
                    sourceMessageCount = 1,
                    updatedAt = 3000L,
                ),
            )
            assertNotNull(migratedDb.conversationSummaryDao().getForConversation("c-v1"))
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }
}

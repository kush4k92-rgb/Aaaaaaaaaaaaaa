package com.example

import com.example.core.logging.LogRedactor
import com.example.domain.model.TaskState
import com.example.domain.model.deriveChatTitle
import com.example.domain.model.formatFileSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VivaPhase1UnitTest {

    @Test
    fun `LogRedactor masks bearer tokens and API keys`() {
        val raw = "Authorization: Bearer sk-abc1234567890123456789 and api_key=my_secret_value"
        val redacted = LogRedactor.redact(raw)

        assertFalse("Secret key must not leak", redacted.contains("sk-abc1234567890123456789"))
        assertFalse("API key value must not leak", redacted.contains("my_secret_value"))
        assertTrue("Expected redaction marker", redacted.contains("[REDACTED]"))
    }

    @Test
    fun `LogRedactor masks Google-style API keys and OTP fields`() {
        val raw = "key=AIzaSyDummyKeyValue123456789012345 otp: 482910 password=\"hunter2\""
        val redacted = LogRedactor.redact(raw)

        assertFalse(redacted.contains("AIzaSyDummyKeyValue123456789012345"))
        assertFalse(redacted.contains("482910"))
        assertFalse(redacted.contains("hunter2"))
    }

    @Test
    fun `deriveChatTitle collapses whitespace and truncates cleanly`() {
        assertEquals("New Chat", deriveChatTitle("   \n  "))
        assertEquals("Hello viva", deriveChatTitle("  Hello\n  viva "))
        val longTitle = deriveChatTitle("a".repeat(50), maxLength = 20)
        assertEquals(20, longTitle.length)
        assertTrue(longTitle.endsWith("…"))
    }

    @Test
    fun `formatFileSize formats bytes KB and MB`() {
        assertEquals("Unknown size", formatFileSize(-1L))
        assertEquals("512 B", formatFileSize(512L))
        assertEquals("2.0 KB", formatFileSize(2048L))
        assertEquals("1.5 MB", formatFileSize(1_572_864L))
    }

    @Test
    fun `TaskState contains all required lifecycle states`() {
        val required = setOf(
            "IDLE", "CLARIFYING", "PLANNING", "WAITING_FOR_USER",
            "WAITING_FOR_PERMISSION", "RUNNING", "RETRYING", "PAUSED",
            "VERIFYING", "COMPLETED", "FAILED", "CANCELLED", "ROLLED_BACK",
        )
        val actual = TaskState.entries.map { it.name }.toSet()
        assertEquals(required, actual)
    }
}

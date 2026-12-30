package com.example

import com.example.data.provider.OpenAiCompatibleAdapter
import com.example.data.provider.ProviderErrorMapper
import com.example.data.provider.ProviderUrlNormalizer
import com.example.data.provider.ProviderValidator
import com.example.data.provider.UrlNormalizationResult
import com.example.data.repository.ProviderRepository
import com.example.domain.provider.ProviderConfig
import com.example.domain.provider.ProviderConnectionState
import com.example.domain.provider.ProviderDraft
import com.example.domain.provider.ProviderSetupMode
import com.example.domain.provider.SavedTestStatus
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VivaPhase2ProviderTest {

    @Test
    fun `normalize handles host-only base URL`() {
        val result = ProviderUrlNormalizer.normalize("https://api.openai.com", allowLocalHttp = false)
        assertTrue(result is UrlNormalizationResult.Success)
        val endpoints = (result as UrlNormalizationResult.Success).endpoints
        assertEquals("https://api.openai.com/v1", endpoints.normalizedBaseUrl)
        assertEquals("https://api.openai.com/v1/models", endpoints.modelsUrl)
        assertEquals("https://api.openai.com/v1/chat/completions", endpoints.chatCompletionsUrl)
        assertFalse(endpoints.isLocalHttp)
    }

    @Test
    fun `normalize handles trailing slashes and versioned OpenRouter base URL`() {
        val result = ProviderUrlNormalizer.normalize("https://openrouter.ai/api/v1///", allowLocalHttp = false)
        val endpoints = (result as UrlNormalizationResult.Success).endpoints
        assertEquals("https://openrouter.ai/api/v1", endpoints.normalizedBaseUrl)
        assertEquals("https://openrouter.ai/api/v1/models", endpoints.modelsUrl)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", endpoints.chatCompletionsUrl)
    }

    @Test
    fun `normalize preserves full chat completions endpoint without duplicating`() {
        val result = ProviderUrlNormalizer.normalize(
            "https://example.com/proxy/v1/v1/chat/completions/",
            allowLocalHttp = false,
        )
        val endpoints = (result as UrlNormalizationResult.Success).endpoints
        assertEquals("https://example.com/proxy/v1", endpoints.normalizedBaseUrl)
        assertEquals("https://example.com/proxy/v1/models", endpoints.modelsUrl)
        assertEquals("https://example.com/proxy/v1/chat/completions", endpoints.chatCompletionsUrl)
    }

    @Test
    fun `normalize blocks remote http and enforces opt-in for local http`() {
        val remoteHttp = ProviderUrlNormalizer.normalize("http://api.openai.com/v1", allowLocalHttp = true)
        assertTrue(remoteHttp is UrlNormalizationResult.Failure)

        val localUnapproved = ProviderUrlNormalizer.normalize("http://localhost:11434/v1", allowLocalHttp = false)
        assertTrue(localUnapproved is UrlNormalizationResult.Failure)

        val localApproved = ProviderUrlNormalizer.normalize("http://127.0.0.1:11434/v1", allowLocalHttp = true)
        assertTrue(localApproved is UrlNormalizationResult.Success)
        assertTrue((localApproved as UrlNormalizationResult.Success).endpoints.isLocalHttp)
    }

    @Test
    fun `normalize rejects embedded credentials and empty URLs`() {
        assertTrue(ProviderUrlNormalizer.normalize("", false) is UrlNormalizationResult.Failure)
        assertTrue(
            ProviderUrlNormalizer.normalize("https://user:pass@api.openai.com/v1", false)
                is UrlNormalizationResult.Failure,
        )
        assertTrue(ProviderUrlNormalizer.normalize("ftp://example.com/v1", false) is UrlNormalizationResult.Failure)
    }

    @Test
    fun `validation enforces required fields and respects retained key during edit`() {
        val invalidDirect = ProviderDraft(
            editingId = null,
            setupMode = ProviderSetupMode.DIRECT,
            displayName = "",
            baseUrl = "https://api.openai.com/v1",
            modelId = "",
            apiKeyInput = "",
            timeoutInput = "2",
            temperatureInput = "3.5",
            maxTokensInput = "0",
        )
        val res = ProviderValidator.validateDraft(invalidDirect, requireApiKey = true)
        assertFalse(res.isValid)
        assertNotNull(res.nameError)
        assertNotNull(res.apiKeyError)
        assertNotNull(res.modelError)
        assertNotNull(res.timeoutError)
        assertNotNull(res.temperatureError)
        assertNotNull(res.maxTokensError)

        val validEditKeepingKey = ProviderDraft(
            editingId = "uuid-1",
            setupMode = ProviderSetupMode.DIRECT,
            displayName = "OpenAI Work",
            baseUrl = "https://api.openai.com/v1",
            modelId = "gpt-4o-mini",
            apiKeyInput = "",
            hasExistingKey = true,
            keyModified = false,
            timeoutInput = "30",
            temperatureInput = "0.7",
            maxTokensInput = "1024",
        )
        val editRes = ProviderValidator.validateDraft(validEditKeepingKey, requireApiKey = true)
        assertTrue(editRes.isValid)
        assertNull(editRes.apiKeyError)
    }

    @Test
    fun `error mapper distinguishes all HTTP codes and transport failures without leaking secrets`() {
        val r400 = ProviderErrorMapper.mapHttpStatus(400)
        val r401 = ProviderErrorMapper.mapHttpStatus(401, "invalid bearer sk-secret1234567890123456")
        val r403 = ProviderErrorMapper.mapHttpStatus(403)
        val r404 = ProviderErrorMapper.mapHttpStatus(404)
        val r408 = ProviderErrorMapper.mapHttpStatus(408)
        val r413 = ProviderErrorMapper.mapHttpStatus(413)
        val r422 = ProviderErrorMapper.mapHttpStatus(422)
        val r429 = ProviderErrorMapper.mapHttpStatus(429)
        val r502 = ProviderErrorMapper.mapHttpStatus(502)

        assertTrue(r400 is ProviderConnectionState.InvalidUrlOrModel)
        assertTrue(r401 is ProviderConnectionState.InvalidCredentials)
        assertFalse((r401 as ProviderConnectionState.InvalidCredentials).message.contains("sk-secret1234567890123456"))
        assertTrue(r403 is ProviderConnectionState.InvalidCredentials)
        assertTrue(r404 is ProviderConnectionState.InvalidUrlOrModel)
        assertTrue(r408 is ProviderConnectionState.Timeout)
        assertTrue(r413 is ProviderConnectionState.InvalidUrlOrModel)
        assertTrue(r422 is ProviderConnectionState.InvalidUrlOrModel)
        assertTrue(r429 is ProviderConnectionState.RateLimited)
        assertTrue(r502 is ProviderConnectionState.ServerError)

        assertTrue(ProviderErrorMapper.mapException(SocketTimeoutException(), 30) is ProviderConnectionState.Timeout)
        assertTrue(ProviderErrorMapper.mapException(UnknownHostException(), 30) is ProviderConnectionState.Offline)
        assertTrue(ProviderErrorMapper.mapException(ConnectException(), 30) is ProviderConnectionState.Offline)
        assertTrue(ProviderErrorMapper.mapException(SSLHandshakeException("cert"), 30) is ProviderConnectionState.InvalidUrlOrModel)
    }

    @Test
    fun `provider serialization round-trips metadata without API key fields`() {
        val sample = listOf(
            ProviderConfig(
                id = "id-alpha",
                displayName = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                modelId = "gpt-4o-mini",
                timeoutSeconds = 45,
                temperature = 0.5,
                maxOutputTokens = 2048,
                hasApiKey = true,
                lastTestStatus = SavedTestStatus.CONNECTED,
                lastTestMessage = "Verified",
                lastTestedAt = 123456789L,
                lastTestedModel = "gpt-4o-mini",
                updatedAt = 999L,
            ),
            ProviderConfig(
                id = "id-beta",
                displayName = "OpenRouter",
                setupMode = ProviderSetupMode.CUSTOM,
                baseUrl = "https://openrouter.ai/api/v1",
                modelId = "openai/gpt-4o-mini",
                hasApiKey = true,
                updatedAt = 1000L,
            ),
        )

        val encoded = ProviderRepository.encodeProviders(sample)
        assertFalse("Serialized JSON must never include apiKey", encoded.contains("apiKey", ignoreCase = true))
        val decoded = ProviderRepository.decodeProviders(encoded)
        assertEquals(2, decoded.size)
        assertEquals("id-alpha", decoded[0].id)
        assertEquals(45, decoded[0].timeoutSeconds)
        assertEquals(0.5, decoded[0].temperature!!, 0.001)
        assertEquals(2048, decoded[0].maxOutputTokens)
        assertEquals(SavedTestStatus.CONNECTED, decoded[0].lastTestStatus)
        assertEquals("id-beta", decoded[1].id)
        assertEquals(ProviderSetupMode.CUSTOM, decoded[1].setupMode)
    }

    @Test
    fun `adapter parses model list and redacts error message safely`() {
        val modelsJson = """{"data":[{"id":"gpt-4o"},{"id":"gpt-4o-mini"},{"id":"gpt-4o"}]}"""
        val ids = OpenAiCompatibleAdapter.parseModelIds(modelsJson)
        assertEquals(listOf("gpt-4o", "gpt-4o-mini"), ids)

        val errJson = """{"error":{"message":"Incorrect API key provided: sk-1234567890abcdefghij"}}"""
        val safeMsg = OpenAiCompatibleAdapter.extractSafeErrorMessage(errJson)
        assertNotNull(safeMsg)
        assertFalse(safeMsg!!.contains("sk-1234567890abcdefghij"))
        assertTrue(safeMsg.contains("[REDACTED]"))
    }
}

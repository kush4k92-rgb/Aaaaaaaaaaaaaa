package com.example.data.provider

import com.example.core.logging.LogRedactor
import com.example.domain.provider.ModelDiscoveryResult
import com.example.domain.provider.ProviderConfig
import com.example.domain.provider.ProviderConnectionState
import com.example.domain.provider.ProviderDraft
import com.example.domain.provider.ProviderProtocol
import com.example.domain.provider.ProviderSetupMode
import com.example.domain.provider.ProviderValidationResult
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * Concrete adapter for OpenAI-compatible APIs (OpenAI, OpenRouter, Gemini OpenAI endpoint,
 * Groq, DeepSeek, Together AI, Ollama/LM Studio local dev servers, and custom proxies).
 *
 * Security invariants:
 * - Zero HTTP header or body logging interceptor.
 * - Authorization headers and raw error bodies are never surfaced verbatim.
 * - HTTPS required by default unless explicitly approved for a local dev host.
 */
class OpenAiCompatibleAdapter(
    private val baseClient: OkHttpClient,
    private val networkChecker: NetworkAvailabilityChecker,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) : ProviderAdapter {

    override val protocol: ProviderProtocol = ProviderProtocol.OPENAI_COMPATIBLE

    override fun validateConfiguration(draft: ProviderDraft): ProviderValidationResult {
        val requireKey = draft.setupMode == ProviderSetupMode.DIRECT
        return ProviderValidator.validateDraft(draft, requireApiKey = requireKey)
    }

    override suspend fun testConnection(
        providerName: String,
        baseUrl: String,
        modelId: String,
        apiKey: String?,
        allowLocalHttp: Boolean,
        timeoutSeconds: Int,
    ): ProviderConnectionState = withContext(Dispatchers.IO) {
        val urlResult = ProviderUrlNormalizer.normalize(baseUrl, allowLocalHttp)
        val endpoints = when (urlResult) {
            is UrlNormalizationResult.Failure -> return@withContext ProviderConnectionState.InvalidUrlOrModel(urlResult.reason)
            is UrlNormalizationResult.Success -> urlResult.endpoints
        }

        val cleanedModel = modelId.trim()
        if (cleanedModel.isEmpty()) {
            return@withContext ProviderConnectionState.InvalidUrlOrModel("Model ID is required.")
        }

        if (!networkChecker.isNetworkAvailable()) {
            return@withContext ProviderConnectionState.Offline(
                "No active internet connection detected. Check Wi-Fi or mobile data and try again.",
            )
        }

        val effectiveTimeout = timeoutSeconds.coerceIn(
            ProviderConfig.MIN_TIMEOUT_SECONDS,
            ProviderConfig.MAX_TIMEOUT_SECONDS,
        )
        val client = baseClient.newBuilder()
            .connectTimeout(effectiveTimeout.toLong(), TimeUnit.SECONDS)
            .readTimeout(effectiveTimeout.toLong(), TimeUnit.SECONDS)
            .writeTimeout(effectiveTimeout.toLong(), TimeUnit.SECONDS)
            .callTimeout(effectiveTimeout.toLong(), TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()

        // Step 1: Lightweight GET /models discovery check (zero token usage)
        val modelsRequest = buildRequest(endpoints.modelsUrl, apiKey)
            .get()
            .build()

        val modelsOutcome = try {
            executeCancellable(client, modelsRequest)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            return@withContext ProviderErrorMapper.mapException(t, effectiveTimeout)
        }

        when {
            modelsOutcome.isSuccessful -> {
                val parsedModels = parseModelIds(modelsOutcome.bodyText)
                val note = when {
                    parsedModels == null ->
                        "Endpoint responded HTTP ${modelsOutcome.code}, but did not return a standard OpenAI model list."
                    parsedModels.isEmpty() ->
                        "Connected via /models (empty list returned). Model availability is not guaranteed."
                    parsedModels.any { it.equals(cleanedModel, ignoreCase = true) } ->
                        "Verified via /models discovery. '$cleanedModel' is listed (${parsedModels.size} models found)."
                    else ->
                        "Connected via /models (${parsedModels.size} models found), but '$cleanedModel' was not explicitly listed."
                }
                ProviderConnectionState.Connected(
                    providerName = providerName.trim().ifEmpty { "Provider" },
                    modelId = cleanedModel,
                    testedAtMillis = clockMillis(),
                    detail = note,
                )
            }
            // Only fall back to minimal chat probe if model discovery itself is unsupported (404 / 405)
            modelsOutcome.code == 404 || modelsOutcome.code == 405 -> {
                val probeBody = JSONObject().apply {
                    put("model", cleanedModel)
                    put("max_tokens", 1)
                    put(
                        "messages",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put("content", "ping")
                            },
                        ),
                    )
                }.toString()

                val probeRequest = buildRequest(endpoints.chatCompletionsUrl, apiKey)
                    .post(probeBody.toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                val probeOutcome = try {
                    executeCancellable(client, probeRequest)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    return@withContext ProviderErrorMapper.mapException(t, effectiveTimeout)
                }

                if (probeOutcome.isSuccessful) {
                    ProviderConnectionState.Connected(
                        providerName = providerName.trim().ifEmpty { "Provider" },
                        modelId = cleanedModel,
                        testedAtMillis = clockMillis(),
                        detail = "Model discovery (/models) is unsupported by this endpoint; verified via minimal chat probe (HTTP ${probeOutcome.code}).",
                    )
                } else {
                    val hint = extractSafeErrorMessage(probeOutcome.bodyText)
                    ProviderErrorMapper.mapHttpStatus(probeOutcome.code, hint)
                }
            }
            else -> {
                val hint = extractSafeErrorMessage(modelsOutcome.bodyText)
                ProviderErrorMapper.mapHttpStatus(modelsOutcome.code, hint)
            }
        }
    }

    override suspend fun listModels(
        baseUrl: String,
        apiKey: String?,
        allowLocalHttp: Boolean,
        timeoutSeconds: Int,
    ): ModelDiscoveryResult = withContext(Dispatchers.IO) {
        val urlResult = ProviderUrlNormalizer.normalize(baseUrl, allowLocalHttp)
        val endpoints = when (urlResult) {
            is UrlNormalizationResult.Failure -> return@withContext ModelDiscoveryResult(
                supported = false,
                message = urlResult.reason,
                errorState = ProviderConnectionState.InvalidUrlOrModel(urlResult.reason),
            )
            is UrlNormalizationResult.Success -> urlResult.endpoints
        }

        if (!networkChecker.isNetworkAvailable()) {
            val offline = ProviderConnectionState.Offline(
                "No active internet connection detected.",
            )
            return@withContext ModelDiscoveryResult(
                supported = false,
                message = offline.message,
                errorState = offline,
            )
        }

        val effectiveTimeout = timeoutSeconds.coerceIn(
            ProviderConfig.MIN_TIMEOUT_SECONDS,
            ProviderConfig.MAX_TIMEOUT_SECONDS,
        )
        val client = baseClient.newBuilder()
            .connectTimeout(effectiveTimeout.toLong(), TimeUnit.SECONDS)
            .readTimeout(effectiveTimeout.toLong(), TimeUnit.SECONDS)
            .callTimeout(effectiveTimeout.toLong(), TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()

        val request = buildRequest(endpoints.modelsUrl, apiKey)
            .get()
            .build()

        val outcome = try {
            executeCancellable(client, request)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val mapped = ProviderErrorMapper.mapException(t, effectiveTimeout)
            return@withContext ModelDiscoveryResult(
                supported = false,
                message = stateSummary(mapped),
                errorState = mapped,
            )
        }

        when {
            outcome.isSuccessful -> {
                val ids = parseModelIds(outcome.bodyText)
                if (ids == null) {
                    ModelDiscoveryResult(
                        supported = false,
                        message = "Model discovery format was not recognized. Enter Model ID manually.",
                    )
                } else {
                    ModelDiscoveryResult(
                        supported = true,
                        models = ids,
                        message = if (ids.isEmpty()) "No models returned by provider." else "Loaded ${ids.size} models.",
                    )
                }
            }
            outcome.code == 404 || outcome.code == 405 -> {
                ModelDiscoveryResult(
                    supported = false,
                    message = "This endpoint does not support /models discovery. Enter Model ID manually.",
                )
            }
            else -> {
                val mapped = ProviderErrorMapper.mapHttpStatus(outcome.code, extractSafeErrorMessage(outcome.bodyText))
                ModelDiscoveryResult(
                    supported = false,
                    message = stateSummary(mapped),
                    errorState = mapped,
                )
            }
        }
    }

    private fun buildRequest(url: String, apiKey: String?): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
        val trimmedKey = apiKey?.trim().orEmpty()
        if (trimmedKey.isNotEmpty()) {
            builder.header("Authorization", "Bearer $trimmedKey")
        }
        return builder
    }

    private suspend fun executeCancellable(client: OkHttpClient, request: Request): HttpOutcome {
        return suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWith(Result.failure(e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        // Cap response read size to avoid unbounded memory use
                        val body = runCatching { res.peekBody(MAX_ERROR_OR_MODEL_BYTES).string() }.getOrDefault("")
                        if (cont.isActive) {
                            cont.resume(
                                HttpOutcome(
                                    code = res.code,
                                    isSuccessful = res.isSuccessful,
                                    bodyText = body,
                                ),
                            )
                        }
                    }
                }
            })
        }
    }

    private data class HttpOutcome(
        val code: Int,
        val isSuccessful: Boolean,
        val bodyText: String,
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_ERROR_OR_MODEL_BYTES = 512L * 1024L

        internal fun parseModelIds(json: String): List<String>? {
            if (json.isBlank()) return null
            return runCatching {
                val root = JSONObject(json)
                val data = root.optJSONArray("data") ?: return null
                buildList {
                    for (i in 0 until data.length()) {
                        val id = data.optJSONObject(i)?.optString("id")?.trim().orEmpty()
                        if (id.isNotEmpty()) add(id)
                    }
                }.distinct().sorted()
            }.getOrNull()
        }

        internal fun extractSafeErrorMessage(body: String): String? {
            if (body.isBlank()) return null
            val parsed = runCatching {
                val root = JSONObject(body)
                val errorNode = root.opt("error")
                when (errorNode) {
                    is JSONObject -> errorNode.optString("message").takeIf { it.isNotBlank() }
                    is String -> errorNode.takeIf { it.isNotBlank() }
                    else -> root.optString("message").takeIf { it.isNotBlank() }
                }
            }.getOrNull() ?: return null
            // Redact anything sensitive and avoid exposing long server stack traces
            return LogRedactor.redact(parsed).replace(Regex("\\s+"), " ").trim().take(100)
                .takeIf { it.isNotEmpty() }
        }

        private fun stateSummary(state: ProviderConnectionState): String = when (state) {
            is ProviderConnectionState.InvalidCredentials -> state.message
            is ProviderConnectionState.InvalidUrlOrModel -> state.message
            is ProviderConnectionState.Offline -> state.message
            is ProviderConnectionState.Timeout -> state.message
            is ProviderConnectionState.RateLimited -> state.message
            is ProviderConnectionState.ServerError -> state.message
            is ProviderConnectionState.Connected -> state.detail
            is ProviderConnectionState.Testing -> state.stage
            ProviderConnectionState.Idle -> ""
        }
    }
}

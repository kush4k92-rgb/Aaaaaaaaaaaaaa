package com.example.domain.files

import com.example.domain.provider.ProviderConfig

enum class VisionSupportSource {
    EXPLICIT_ENABLED,
    EXPLICIT_DISABLED,
    HEURISTIC_VISION,
    HEURISTIC_TEXT_ONLY,
}

data class ModelCapabilityAssessment(
    val supportsVision: Boolean,
    val source: VisionSupportSource,
    val explanation: String,
)

/**
 * Assesses whether a configured provider/model accepts multimodal image payloads.
 * Honors explicit user overrides on [ProviderConfig.supportsVisionInput] first, then
 * uses conservative model-ID heuristics so text-only models never silently receive raw images.
 */
object ModelCapabilityDetector {

    private val KNOWN_VISION_TOKENS = listOf(
        "gpt-4o",
        "gpt-4.1",
        "gpt-4-turbo",
        "gpt-4-vision",
        "gpt-5",
        "chatgpt-4o",
        "o1",
        "o3",
        "o4",
        "gemini-1.5",
        "gemini-2",
        "gemini-2.5",
        "gemini-3",
        "claude-3",
        "claude-sonnet-4",
        "claude-opus-4",
        "claude-haiku-4",
        "claude-4",
        "qwen-vl",
        "qwen2-vl",
        "qwen2.5-vl",
        "llama-3.2-11b-vision",
        "llama-3.2-90b-vision",
        "llama-4",
        "pixtral",
        "llava",
        "internvl",
        "minicpm-v",
        "grok-2-vision",
        "grok-vision",
        "vision",
        "-vl",
    )

    private val KNOWN_TEXT_ONLY_TOKENS = listOf(
        "deepseek-chat",
        "deepseek-reasoner",
        "deepseek-r1",
        "deepseek-v3",
        "llama-3.3",
        "llama-3.1",
        "llama-3-",
        "mixtral",
        "mistral-small",
        "mistral-large",
        "codellama",
        "gemma-2",
        "phi-3",
        "phi-4",
        "gpt-3.5",
        "qwen2.5-72b-instruct",
        "qwen-2.5",
        "text-embedding",
        "whisper",
        "tts-",
    )

    fun assess(config: ProviderConfig): ModelCapabilityAssessment {
        when (config.supportsVisionInput) {
            true -> return ModelCapabilityAssessment(
                supportsVision = true,
                source = VisionSupportSource.EXPLICIT_ENABLED,
                explanation = "Vision input explicitly enabled for ${config.modelId}.",
            )
            false -> return ModelCapabilityAssessment(
                supportsVision = false,
                source = VisionSupportSource.EXPLICIT_DISABLED,
                explanation = "Set to text-only for ${config.modelId}.",
            )
            null -> Unit
        }

        val lower = config.modelId.trim().lowercase()
        if (lower.isEmpty()) {
            return ModelCapabilityAssessment(
                supportsVision = false,
                source = VisionSupportSource.HEURISTIC_TEXT_ONLY,
                explanation = "No model ID specified.",
            )
        }

        if (KNOWN_VISION_TOKENS.any { token -> matchesModelToken(lower, token) }) {
            return ModelCapabilityAssessment(
                supportsVision = true,
                source = VisionSupportSource.HEURISTIC_VISION,
                explanation = "Auto-detected '${config.modelId}' as vision-capable.",
            )
        }

        if (KNOWN_TEXT_ONLY_TOKENS.any { token -> matchesModelToken(lower, token) }) {
            return ModelCapabilityAssessment(
                supportsVision = false,
                source = VisionSupportSource.HEURISTIC_TEXT_ONLY,
                explanation = "'${config.modelId}' is a text-only model.",
            )
        }

        return ModelCapabilityAssessment(
            supportsVision = false,
            source = VisionSupportSource.HEURISTIC_TEXT_ONLY,
            explanation = "Unknown model '${config.modelId}' defaults to text-only; enable Vision input in AI Providers if supported.",
        )
    }

    private fun matchesModelToken(lowerModelId: String, token: String): Boolean {
        if (token.startsWith("-")) return lowerModelId.contains(token)
        // Avoid matching "o1" inside unrelated words like "model1"
        if (token.length <= 2) {
            return lowerModelId == token ||
                lowerModelId.startsWith("$token-") ||
                lowerModelId.contains("/$token") ||
                lowerModelId.contains("-$token-")
        }
        return lowerModelId.contains(token)
    }
}

/**
 * Computes the exact execution route for each attachment before sending,
 * guaranteeing honest capability checks and preventing silent failures.
 */
object FileAnalysisRouter {

    fun planRoute(
        attachment: DraftAttachment,
        activeChatProvider: ProviderConfig?,
        separateVisionProvider: VisionFileProviderConfig,
        hasDedicatedVisionKey: Boolean,
    ): AttachmentRoutePlan {
        val chatVision = activeChatProvider?.let { ModelCapabilityDetector.assess(it) }
        val separateVisionReady = separateVisionProvider.enabled &&
            separateVisionProvider.baseUrl.isNotBlank() &&
            separateVisionProvider.modelId.isNotBlank() &&
            (hasDedicatedVisionKey || activeChatProvider?.hasApiKey == true || separateVisionProvider.allowLocalHttp)

        return when (attachment.detectedType) {
            SupportedFileType.JPEG,
            SupportedFileType.PNG,
            SupportedFileType.WEBP,
            -> {
                when {
                    activeChatProvider != null && chatVision?.supportsVision == true -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.NATIVE_MULTIMODAL_VISION,
                            targetProviderLabel = activeChatProvider.displayName,
                            targetModelId = activeChatProvider.modelId,
                            usesSeparateVisionProvider = false,
                            reason = "Image sent natively to multimodal model ${activeChatProvider.modelId} (EXIF stripped).",
                            canProceed = true,
                        )
                    }
                    separateVisionReady -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.SEPARATE_VISION_PROVIDER,
                            targetProviderLabel = separateVisionProvider.displayName,
                            targetModelId = separateVisionProvider.modelId,
                            usesSeparateVisionProvider = true,
                            reason = "Active chat model is text-only; image will be inspected by ${separateVisionProvider.modelId} first.",
                            canProceed = true,
                        )
                    }
                    attachment.ocrUsed && !attachment.extractedText.isNullOrBlank() -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT,
                            targetProviderLabel = activeChatProvider?.displayName ?: "Chat AI",
                            targetModelId = activeChatProvider?.modelId ?: "",
                            usesSeparateVisionProvider = false,
                            reason = "Active model is text-only; sending on-device OCR text (${attachment.extractedChars} chars).",
                            canProceed = true,
                        )
                    }
                    else -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.UNSUPPORTED,
                            targetProviderLabel = activeChatProvider?.displayName ?: "None",
                            targetModelId = activeChatProvider?.modelId ?: "",
                            usesSeparateVisionProvider = false,
                            reason = "Selected model '${activeChatProvider?.modelId ?: "None"}' does not support image input, no OCR text was found, and no separate Vision provider is enabled.",
                            canProceed = false,
                        )
                    }
                }
            }

            SupportedFileType.PDF -> {
                when {
                    !attachment.scannedPdfDetected && !attachment.extractedText.isNullOrBlank() -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT,
                            targetProviderLabel = activeChatProvider?.displayName ?: "Chat AI",
                            targetModelId = activeChatProvider?.modelId ?: "",
                            usesSeparateVisionProvider = false,
                            reason = "Sending extracted PDF text (${attachment.pagesProcessed}/${attachment.totalPages} pages).",
                            canProceed = true,
                        )
                    }
                    attachment.scannedPdfDetected && attachment.ocrUsed && !attachment.extractedText.isNullOrBlank() -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT,
                            targetProviderLabel = activeChatProvider?.displayName ?: "Chat AI",
                            targetModelId = activeChatProvider?.modelId ?: "",
                            usesSeparateVisionProvider = false,
                            reason = "Scanned PDF processed via on-device OCR (${attachment.pagesProcessed}/${attachment.totalPages} pages).",
                            canProceed = true,
                        )
                    }
                    attachment.scannedPdfDetected && activeChatProvider != null && chatVision?.supportsVision == true -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.NATIVE_MULTIMODAL_VISION,
                            targetProviderLabel = activeChatProvider.displayName,
                            targetModelId = activeChatProvider.modelId,
                            usesSeparateVisionProvider = false,
                            reason = "Scanned PDF pages will be rendered as images for multimodal ${activeChatProvider.modelId}.",
                            canProceed = true,
                        )
                    }
                    attachment.scannedPdfDetected && separateVisionReady -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.SEPARATE_VISION_PROVIDER,
                            targetProviderLabel = separateVisionProvider.displayName,
                            targetModelId = separateVisionProvider.modelId,
                            usesSeparateVisionProvider = true,
                            reason = "Scanned PDF pages will be inspected by separate Vision provider ${separateVisionProvider.modelId}.",
                            canProceed = true,
                        )
                    }
                    attachment.scannedPdfDetected -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.UNSUPPORTED,
                            targetProviderLabel = activeChatProvider?.displayName ?: "None",
                            targetModelId = activeChatProvider?.modelId ?: "",
                            usesSeparateVisionProvider = false,
                            reason = "Scanned PDF detected — requires on-device OCR text or a vision-capable model.",
                            canProceed = false,
                        )
                    }
                    else -> {
                        AttachmentRoutePlan(
                            attachmentId = attachment.id,
                            route = AnalysisRoute.UNSUPPORTED,
                            targetProviderLabel = activeChatProvider?.displayName ?: "None",
                            targetModelId = activeChatProvider?.modelId ?: "",
                            usesSeparateVisionProvider = false,
                            reason = "No readable embedded text found in PDF.",
                            canProceed = false,
                        )
                    }
                }
            }

            SupportedFileType.TXT,
            SupportedFileType.MARKDOWN,
            SupportedFileType.CSV,
            SupportedFileType.JSON,
            -> {
                val hasText = !attachment.extractedText.isNullOrBlank()
                AttachmentRoutePlan(
                    attachmentId = attachment.id,
                    route = if (hasText) AnalysisRoute.LOCAL_EXTRACTION_TO_TEXT else AnalysisRoute.UNSUPPORTED,
                    targetProviderLabel = activeChatProvider?.displayName ?: "Chat AI",
                    targetModelId = activeChatProvider?.modelId ?: "",
                    usesSeparateVisionProvider = false,
                    reason = if (hasText) {
                        "Local ${attachment.detectedType.displayName} extraction (${attachment.extractedChars} chars)."
                    } else {
                        "No readable text extracted from ${attachment.displayName}."
                    },
                    canProceed = hasText,
                )
            }
        }
    }
}

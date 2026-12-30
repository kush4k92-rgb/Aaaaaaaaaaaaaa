package com.example.domain.chat

import com.example.data.local.entity.ConversationSummaryEntity
import com.example.data.local.entity.MessageEntity
import com.example.domain.model.MessageRole
import com.example.domain.model.MessageState
import com.example.domain.provider.ChatPromptMessage
import com.example.domain.provider.ChatPromptRole

data class BuiltContextPayload(
    val promptMessages: List<ChatPromptMessage>,
    val includedOrderIndices: List<Int>,
    val usedSummary: Boolean,
    val estimatedTokens: Int,
)

/**
 * Constructs a bounded, role-valid prompt sequence from conversation history,
 * optional rolling summary, and the target user turn.
 */
object ContextWindowBuilder {

    const val DEFAULT_SYSTEM_INSTRUCTION =
        "You are viva, a careful, concise, and honest AI assistant. " +
            "Ask clarifying questions when requests are ambiguous, never fabricate results or claim unverified actions, " +
            "and format answers clearly."

    const val DEFAULT_CHAR_BUDGET = 12_000
    const val COMPACT_CHAR_BUDGET = 4_000
    private const val MAX_SINGLE_SUMMARY_CHARS = 1_600

    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        return (text.length + 3) / 4
    }

    fun build(
        orderedMessages: List<MessageEntity>,
        targetUserOrderIndex: Int,
        summary: ConversationSummaryEntity?,
        charBudget: Int = DEFAULT_CHAR_BUDGET,
        systemInstruction: String = DEFAULT_SYSTEM_INSTRUCTION,
    ): BuiltContextPayload {
        val eligible = orderedMessages
            .filter { it.orderIndex <= targetUserOrderIndex }
            .filter { entity ->
                val role = runCatching { MessageRole.valueOf(entity.role) }.getOrNull()
                val state = MessageState.fromStored(entity.status)
                when (role) {
                    MessageRole.USER -> entity.content.isNotBlank()
                    MessageRole.ASSISTANT -> state == MessageState.COMPLETED && entity.content.isNotBlank()
                    else -> false
                }
            }

        val targetUserMsg = eligible.lastOrNull {
            it.role == MessageRole.USER.name && it.orderIndex == targetUserOrderIndex
        }

        val baseSystem = ChatPromptMessage(ChatPromptRole.SYSTEM, systemInstruction)
        if (targetUserMsg == null) {
            return BuiltContextPayload(
                promptMessages = listOf(baseSystem),
                includedOrderIndices = emptyList(),
                usedSummary = false,
                estimatedTokens = estimateTokens(systemInstruction),
            )
        }

        val priorHistory = eligible.filter { it.orderIndex < targetUserMsg.orderIndex }

        var remainingBudget = (charBudget - systemInstruction.length - targetUserMsg.content.length)
            .coerceAtLeast(0)

        // Reserve space for summary if available and relevant (covers older messages)
        val trimmedSummaryText = summary?.summaryText
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_SINGLE_SUMMARY_CHARS)

        val selectedReversed = mutableListOf<MessageEntity>()
        for (msg in priorHistory.reversed()) {
            val cost = msg.content.length + 24
            if (selectedReversed.isNotEmpty() && cost > remainingBudget) {
                break
            }
            if (cost <= remainingBudget) {
                selectedReversed.add(msg)
                remainingBudget -= cost
            } else {
                // Prior message alone exceeds remaining budget; stop so we never cut mid-message awkwardly
                break
            }
        }

        val recentSlice = selectedReversed.reversed().toMutableList()

        // Ensure role sequence validity: never begin recent history with an orphan ASSISTANT message
        // unless there's no preceding USER turn in the slice.
        while (recentSlice.isNotEmpty() && recentSlice.first().role == MessageRole.ASSISTANT.name) {
            recentSlice.removeAt(0)
        }

        // Collapse consecutive same-role messages if any failed turn left two USER messages adjacent
        val normalizedHistory = mutableListOf<MessageEntity>()
        for (msg in recentSlice) {
            val last = normalizedHistory.lastOrNull()
            if (last != null && last.role == msg.role && msg.role == MessageRole.USER.name) {
                // Keep the newer user message in place of an unanswered earlier user turn
                normalizedHistory[normalizedHistory.lastIndex] = msg
            } else if (last != null && last.role == msg.role) {
                // Skip duplicate consecutive assistant turn
                continue
            } else {
                normalizedHistory.add(msg)
            }
        }
        // Also ensure normalizedHistory does not end with USER immediately before targetUserMsg
        if (normalizedHistory.lastOrNull()?.role == MessageRole.USER.name) {
            normalizedHistory.removeAt(normalizedHistory.lastIndex)
        }

        val oldestIncludedOrder = normalizedHistory.firstOrNull()?.orderIndex ?: targetUserMsg.orderIndex
        val shouldAttachSummary = trimmedSummaryText != null &&
            (summary.coveredUntilOrder < oldestIncludedOrder || priorHistory.size > normalizedHistory.size) &&
            (remainingBudget >= trimmedSummaryText.length || priorHistory.size > normalizedHistory.size)

        val prompt = mutableListOf<ChatPromptMessage>()
        prompt.add(baseSystem)
        if (shouldAttachSummary && trimmedSummaryText != null) {
            prompt.add(
                ChatPromptMessage(
                    role = ChatPromptRole.SYSTEM,
                    content = "Earlier conversation summary (context management; original messages remain saved):\n$trimmedSummaryText",
                ),
            )
        }
        for (m in normalizedHistory) {
            val role = if (m.role == MessageRole.USER.name) ChatPromptRole.USER else ChatPromptRole.ASSISTANT
            prompt.add(ChatPromptMessage(role, m.content))
        }
        prompt.add(ChatPromptMessage(ChatPromptRole.USER, targetUserMsg.content))

        val totalChars = prompt.sumOf { it.content.length }
        return BuiltContextPayload(
            promptMessages = prompt,
            includedOrderIndices = normalizedHistory.map { it.orderIndex } + targetUserMsg.orderIndex,
            usedSummary = shouldAttachSummary,
            estimatedTokens = estimateTokens("x".repeat(totalChars)),
        )
    }
}

/**
 * Deterministic local extractive summarizer that updates conversation summaries
 * incrementally at controlled thresholds without blocking normal sends on extra API calls.
 */
object ConversationSummarizer {
    private const val SUMMARY_THRESHOLD_OVERFLOW_COUNT = 4
    private const val MAX_SUMMARY_CHARS = 1_400

    fun shouldRefreshSummary(
        allMessages: List<MessageEntity>,
        includedOrderIndices: List<Int>,
        existingSummary: ConversationSummaryEntity?,
    ): Boolean {
        val oldestIncluded = includedOrderIndices.minOrNull() ?: return false
        val olderCompleted = allMessages.filter {
            it.orderIndex < oldestIncluded &&
                it.content.isNotBlank() &&
                MessageState.fromStored(it.status) == MessageState.COMPLETED
        }
        if (olderCompleted.isEmpty()) return false
        val latestOlderOrder = olderCompleted.maxOf { it.orderIndex }
        val prevCovered = existingSummary?.coveredUntilOrder ?: 0
        return (olderCompleted.size >= SUMMARY_THRESHOLD_OVERFLOW_COUNT && latestOlderOrder > prevCovered) ||
            (existingSummary == null && olderCompleted.size >= 2)
    }

    fun buildExtractiveSummary(
        conversationId: String,
        allMessages: List<MessageEntity>,
        untilOrderExclusive: Int,
        existingSummary: ConversationSummaryEntity?,
    ): ConversationSummaryEntity? {
        val candidates = allMessages
            .filter {
                it.orderIndex < untilOrderExclusive &&
                    it.content.isNotBlank() &&
                    MessageState.fromStored(it.status) == MessageState.COMPLETED
            }
            .sortedBy { it.orderIndex }

        if (candidates.isEmpty()) return existingSummary

        val lines = mutableListOf<String>()
        val existingText = existingSummary?.summaryText?.trim()
        val startAfterOrder = existingSummary?.coveredUntilOrder ?: 0
        val newOnes = candidates.filter { it.orderIndex > startAfterOrder }

        if (!existingText.isNullOrBlank() && newOnes.isNotEmpty()) {
            lines.add(existingText.take(650))
            for (msg in newOnes) {
                lines.add(formatDigestLine(msg))
            }
        } else {
            // Rebuild concisely across older messages, emphasizing first + most recent older turns
            val selected = if (candidates.size <= 10) {
                candidates
            } else {
                candidates.take(2) + candidates.takeLast(8)
            }
            for (msg in selected) {
                lines.add(formatDigestLine(msg))
            }
        }

        val joined = lines.joinToString("\n").trim().take(MAX_SUMMARY_CHARS)
        val coveredOrder = candidates.maxOf { it.orderIndex }
        return ConversationSummaryEntity(
            conversationId = conversationId,
            summaryText = joined,
            coveredUntilOrder = coveredOrder,
            sourceMessageCount = candidates.size,
            updatedAt = System.currentTimeMillis(),
            isLocalExtractive = true,
        )
    }

    private fun formatDigestLine(msg: MessageEntity): String {
        val prefix = if (msg.role == MessageRole.USER.name) "User" else "Assistant"
        val snippet = msg.content.replace(Regex("\\s+"), " ").trim().take(150)
        return "- $prefix: $snippet"
    }
}

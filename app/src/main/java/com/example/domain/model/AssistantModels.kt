package com.example.domain.model

enum class OrbVisualState {
    IDLE,
    REQUESTING_PERMISSION,
    LISTENING,
    PROCESSING,
    SPEAKING,
    DENIED,
    UNAVAILABLE,
    ERROR,
}

enum class TaskState {
    IDLE,
    CLARIFYING,
    PLANNING,
    WAITING_FOR_USER,
    WAITING_FOR_PERMISSION,
    RUNNING,
    RETRYING,
    PAUSED,
    VERIFYING,
    COMPLETED,
    FAILED,
    CANCELLED,
    ROLLED_BACK,
}

enum class AuditLevel {
    INFO,
    WORKING,
    SUCCESS,
    ERROR,
}

enum class MessageRole {
    USER,
    ASSISTANT,
    SYSTEM_NOTICE,
}

enum class MessageState {
    DRAFT,
    SENDING,
    STREAMING,
    COMPLETED,
    FAILED,
    CANCELLED;

    companion object {
        fun fromStored(raw: String?): MessageState = when (raw) {
            "DRAFT" -> DRAFT
            "SENDING" -> SENDING
            "STREAMING" -> STREAMING
            "COMPLETED", "SAVED_LOCAL", "SAVED_LOCAL_NO_PROVIDER" -> COMPLETED
            "FAILED" -> FAILED
            "CANCELLED" -> CANCELLED
            else -> COMPLETED
        }
    }
}

enum class VivaPermissionState {
    GRANTED,
    DENIED,
    NOT_REQUESTED,
    UNAVAILABLE,
    PERMANENTLY_DENIED,
    RESTRICTED,
}

data class AttachedFileMeta(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
) {
    val formattedSize: String
        get() = formatFileSize(sizeBytes)
}

fun formatFileSize(bytes: Long): String {
    if (bytes < 0L) return "Unknown size"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format("%.1f MB", mb)
}

fun deriveChatTitle(firstMessage: String, maxLength: Int = 42): String {
    val cleaned = firstMessage.trim().replace(Regex("\\s+"), " ")
    if (cleaned.isEmpty()) return "New Chat"
    return if (cleaned.length <= maxLength) cleaned else cleaned.take(maxLength - 1).trimEnd() + "…"
}

fun sanitizeExportFilename(title: String): String {
    val base = title.trim()
        .lowercase()
        .replace(Regex("[^a-z0-9._-]+"), "-")
        .trim('-', '.')
        .take(48)
        .ifEmpty { "chat" }
    return "viva-$base.md"
}

object VivaRoutes {
    const val HOME = "home"
    const val VOICE = "voice"
    const val SETTINGS = "settings"
    const val SETTINGS_PROVIDER = "settings/provider"
    const val SETTINGS_VOICE = "settings/voice"
    const val SETTINGS_FILES = "settings/files"
    const val SETTINGS_PERMISSIONS = "settings/permissions"
    const val SETTINGS_CONTROLLER = "settings/controller"
    const val SETTINGS_SKILLS = "settings/skills"
    const val SETTINGS_ABOUT = "settings/about"
}

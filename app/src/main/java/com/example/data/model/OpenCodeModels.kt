package com.example.data.model

sealed interface ConnectionStatus {
    data object Disconnected : ConnectionStatus
    data object Connecting : ConnectionStatus
    data class Connected(
        val baseUrl: String,
        val version: String,
        val worktree: String,
        val directory: String,
        val home: String
    ) : ConnectionStatus
    data class Error(val message: String) : ConnectionStatus
}

data class SavedTunnel(
    val url: String,
    val label: String,
    val lastConnectedAt: Long
)

data class OpenCodeSession(
    val id: String,
    val title: String,
    val directory: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

sealed interface MessagePart {
    data class TextPart(val text: String) : MessagePart
    data class ReasoningPart(val text: String) : MessagePart
    data class ToolPart(
        val id: String,
        val toolName: String,
        val status: String,
        val inputSummary: String,
        val outputSummary: String,
        val filePath: String? = null
    ) : MessagePart
}

data class ChatMessage(
    val id: String,
    val role: String,
    val parts: List<MessagePart>,
    val timestamp: Long = 0L,
    val isStreaming: Boolean = false
)

data class RemoteFileNode(
    val name: String,
    val path: String,
    val type: String, // "directory", "file", "symlink"
    val size: Long? = null,
    val modified: Long? = null,
    val statusLabel: String? = null
) {
    val isDirectory: Boolean
        get() = type.equals("directory", ignoreCase = true)
}

data class RemoteFileContent(
    val path: String,
    val name: String,
    val content: String,
    val encoding: String,
    val isBinary: Boolean,
    val rawBytes: ByteArray
)

data class DownloadRecord(
    val fileName: String,
    val remotePath: String,
    val savedLocation: String,
    val savedUriString: String,
    val bytes: Long,
    val timestamp: Long
)

enum class PromptMode(val label: String, val agentName: String) {
    BUILD("Build", "build"),
    PLAN("Plan", "plan"),
    SHELL("Terminal", "shell")
}

enum class FileTabMode {
    BROWSE,
    GENERATED
}

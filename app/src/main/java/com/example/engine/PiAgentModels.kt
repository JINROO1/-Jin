package com.example.engine

import androidx.compose.runtime.Immutable

enum class PiProvider(
    val key: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresKey: Boolean,
    val wireFormat: String
) {
    ANTHROPIC(
        key = "anthropic",
        label = "Anthropic (Claude)",
        defaultBaseUrl = "https://api.anthropic.com/v1/messages",
        defaultModel = "claude-sonnet-4-5",
        requiresKey = true,
        wireFormat = "anthropic"
    ),
    OPENAI(
        key = "openai",
        label = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4.1",
        requiresKey = true,
        wireFormat = "openai"
    ),
    OPENROUTER(
        key = "openrouter",
        label = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "anthropic/claude-sonnet-4.5",
        requiresKey = true,
        wireFormat = "openai"
    ),
    GEMINI(
        key = "gemini",
        label = "Gemini API",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        defaultModel = "gemini-2.5-flash",
        requiresKey = true,
        wireFormat = "openai"
    ),
    OLLAMA(
        key = "ollama",
        label = "Ollama / Local",
        defaultBaseUrl = "http://127.0.0.1:11434/v1/chat/completions",
        defaultModel = "qwen2.5-coder:7b",
        requiresKey = false,
        wireFormat = "openai"
    ),
    BANSOS(
        key = "bansos",
        label = "Bansos Router (Gratis)",
        defaultBaseUrl = "http://127.0.0.1:17070/v1/chat/completions",
        defaultModel = "auto",
        requiresKey = false,
        wireFormat = "openai"
    ),
    CUSTOM(
        key = "custom",
        label = "Custom OpenAI-compat",
        defaultBaseUrl = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini",
        requiresKey = false,
        wireFormat = "openai"
    );

    companion object {
        fun fromKey(key: String?): PiProvider =
            entries.firstOrNull { it.key == key } ?: ANTHROPIC
    }
}

@Immutable
data class PiProviderConfig(
    val provider: PiProvider = PiProvider.ANTHROPIC,
    val model: String = PiProvider.ANTHROPIC.defaultModel,
    val baseUrl: String = PiProvider.ANTHROPIC.defaultBaseUrl,
    val executeShellInRootfs: Boolean = true,
    val customSystemPrompt: String = "",
    val thinkingLevel: String = "off" // "off" | "low" | "medium" | "high"
)

@Immutable
data class PiAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val isImage: Boolean,
    val base64Data: String = "",
    val textContent: String = "",
    val byteSize: Int = 0
)

@Immutable
data class PiMcpServerConfig(
    val id: String,
    val name: String,
    val url: String, // URL para http, o comando para stdio local
    val transport: String = "http", // "http" | "stdio"
    val enabled: Boolean = true,
    val hasToken: Boolean = false
)

@Immutable
data class McpToolDef(
    val serverId: String,
    val serverName: String,
    val rawName: String,
    val exposedName: String,
    val description: String,
    val inputSchemaJson: String
)

@Immutable
data class PiSkillItem(
    val id: String,
    val name: String,
    val description: String,
    val promptContent: String,
    val enabled: Boolean = true
)

data class AgentToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String
)

data class AgentToolExchange(
    val name: String,
    val argsSummary: String,
    val resultSummary: String,
    val callId: String = ""
)

data class AgentConversationMessage(
    val role: String, // "user" | "assistant"
    val content: String,
    val toolExchanges: List<AgentToolExchange> = emptyList(),
    val thinkingText: String = ""
) {
    /** Reconstruye el contenido con el rastro estructurado de tool_calls como fallback entre proveedores distintos. */
    fun toModelText(): String {
        if (toolExchanges.isEmpty()) return content
        val trace = toolExchanges.joinToString("\n") { ex ->
            "- [${ex.name}(${ex.argsSummary.take(120)})] => ${ex.resultSummary.take(260)}"
        }
        return "$content\n\n<tool_history>\n$trace\n</tool_history>".trim()
    }
}

sealed interface AgentLoopEvent {
    data class Status(val label: String) : AgentLoopEvent
    data class ToolStarted(val callId: String, val name: String, val detail: String, val kind: ToolKind) : AgentLoopEvent
    data class ToolFinished(
        val callId: String,
        val name: String,
        val ok: Boolean,
        val summaryBadge: String,
        val output: String,
        val diffText: String = "",
        val durationMs: Long
    ) : AgentLoopEvent
    data class AssistantStreamStart(val streamId: String) : AgentLoopEvent
    data class AssistantStreamUpdate(val streamId: String, val markdown: String) : AgentLoopEvent
    data class AssistantStreamEnd(val streamId: String, val markdown: String) : AgentLoopEvent
    data class ThinkingDelta(val text: String) : AgentLoopEvent
    data class TodoUpdated(val items: List<TodoItem>) : AgentLoopEvent
    data class ExtensionUiOpsEvent(val extensionId: String, val extensionName: String, val ops: ExtUiOps) : AgentLoopEvent
    data class Usage(val inputTokens: Int, val outputTokens: Int) : AgentLoopEvent
    data class Error(val message: String) : AgentLoopEvent
}

@Immutable
data class SavedSessionInfo(
    val id: String,
    val title: String,
    val updatedAtMs: Long,
    val messageCount: Int
)

package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.AgentToolDefinition
import io.github.mangi.eta.agent.model.format.CitationSource
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.data.model.CustomBody
import io.github.mangi.eta.data.provider.ProviderConnectionProfile
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal interface AgentProviderClient {
    val id: String
    val capabilities: ProviderCapabilities

    fun complete(
        request: ProviderRequest,
        runController: AgentRunController,
        onEvent: (ProviderEvent) -> Unit = {}
    ): ProviderResponse
}

internal data class ProviderCapabilities(
    val endpoint: EndpointKind,
    val toolResultImages: Boolean = false,
)

internal enum class EndpointKind {
    CHAT_COMPLETIONS,
    RESPONSES,
    ANTHROPIC_MESSAGES,
    GEMINI_INTERACTIONS,
    GEMINI_GENERATE_CONTENT,
    VERTEX_GENERATE_CONTENT,
}

internal enum class ProviderRequestPurpose {
    CHAT, COMPACTION, REPLY_REWRITE, TRANSCRIPT_REFINE, TITLE_GENERATION;

    val allowsTools: Boolean get() = this == CHAT
}

internal data class ProviderRequest(
    val config: AgentModelClient.ModelConfig,
    val messages: List<AgentMessage>,
    val tools: List<AgentToolDefinition> = emptyList(),
    val sessionId: String = java.util.UUID.randomUUID().toString(),
    val purpose: ProviderRequestPurpose = ProviderRequestPurpose.CHAT,
    val toolResultImages: Map<String, List<AgentModelClient.ModelImage>> = emptyMap(),
    /** Trusted per-request ceiling. Apply only after dropping untrusted body overrides. */
    val outputLimit: Int? = null,
) {
    val effectiveConfig: AgentModelClient.ModelConfig get() {
        val connected = ProviderConnectionProfile.forAuthMode(config.authMode)?.let { profile ->
            config.copy(
                baseUrl = profile.baseUrl,
                providerType = profile.providerType,
                providerSourceType = profile.sourceType,
                openAiEndpointMode = profile.endpointMode,
                apiKey = "",
            )
        } ?: config
        val safe = if (!purpose.allowsTools && purpose != ProviderRequestPurpose.COMPACTION) {
            connected.copy(hostedWebSearchEnabled = false, extraBodyJson = "", customBody = emptyList())
        } else connected
        val requested = outputLimit?.takeIf { it > 0 } ?: return safe
        val limit = minOf(requested, safe.knownMaxOutputTokens ?: requested)
        // Codex rejects max_output_tokens. Its caller must enforce the local streaming limit.
        if (ProviderConnectionProfile.forAuthMode(safe.authMode) == ProviderConnectionProfile.OPENAI_CODEX) {
            return safe.copy(maxOutputTokens = limit)
        }
        val number = JsonPrimitive(limit)
        val cap = when (ProviderClientFactory.getClient(safe).capabilities.endpoint) {
            EndpointKind.CHAT_COMPLETIONS -> {
                val official = safe.baseUrl.toHttpUrlOrNull()?.host == "api.openai.com"
                CustomBody(if (official) "max_completion_tokens" else "max_tokens", number)
            }
            EndpointKind.RESPONSES -> CustomBody("max_output_tokens", number)
            EndpointKind.GEMINI_INTERACTIONS -> CustomBody("generation_config", JsonObject(mapOf("max_output_tokens" to number)))
            EndpointKind.GEMINI_GENERATE_CONTENT, EndpointKind.VERTEX_GENERATE_CONTENT ->
                CustomBody("generationConfig", JsonObject(mapOf("maxOutputTokens" to number)))
            EndpointKind.ANTHROPIC_MESSAGES -> CustomBody("max_tokens", number)
        }
        return safe.copy(maxOutputTokens = limit, customBody = safe.customBody + cap)
    }

    val effectiveTools: List<AgentToolDefinition> get() =
        if (purpose.allowsTools || purpose == ProviderRequestPurpose.COMPACTION) tools else emptyList()
}

internal data class ProviderResponse(
    val assistantMessage: AgentMessage.Assistant,
) {
    val stopReason: AssistantStopReason
        get() = assistantMessage.stopReason
}

internal enum class AssistantStopReason {
    END_TURN,
    TOOL_USE,
    OUTPUT_LIMIT,
    CONTENT_FILTER,
    UNKNOWN;

    companion object {
        fun fromWireValue(value: String?): AssistantStopReason =
            when (value?.trim()?.lowercase()) {
                "stop", "end_turn" -> END_TURN
                "tool_calls", "tool_use" -> TOOL_USE
                "length", "max_tokens" -> OUTPUT_LIMIT
                "content_filter", "refusal" -> CONTENT_FILTER
                else -> UNKNOWN
            }
    }
}

internal enum class AssistantBlockKind {
    TEXT,
    THINKING,
    TOOL_CALL,
}

internal sealed interface ProviderEvent {
    data object RequestStarted : ProviderEvent

    data class ResponseHeaders(
        val httpCode: Int
    ) : ProviderEvent

    data class BlockStart(
        val kind: AssistantBlockKind,
        val index: Int,
        val blockId: String? = null,
        val name: String? = null,
    ) : ProviderEvent

    data class BlockDelta(
        val kind: AssistantBlockKind,
        val index: Int,
        val delta: String,
    ) : ProviderEvent

    data class BlockEnd(
        val kind: AssistantBlockKind,
        val index: Int,
        val blockId: String? = null,
        val name: String? = null,
        val content: String = "",
        val replaceContent: Boolean = false,
        val sources: List<CitationSource> = emptyList(),
    ) : ProviderEvent

    data class Usage(
        val usage: AgentTokenUsage,
        val contextInputTokens: Int? = usage.inputTokens,
    ) : ProviderEvent

    data class HostedToolStarted(
        val id: String,
        val name: String,
    ) : ProviderEvent

    data class HostedToolFinished(
        val id: String,
        val name: String,
        val success: Boolean,
    ) : ProviderEvent

    data class Completed(
        val reason: String?
    ) : ProviderEvent
}

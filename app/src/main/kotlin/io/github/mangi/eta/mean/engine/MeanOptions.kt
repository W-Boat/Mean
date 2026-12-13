package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.model.AnthropicProviderSetting
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.GeminiProviderSetting
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.mean.MeanVault
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

internal data class MeanRequest(
    val id: String,
    val question: String,
    val context: List<String> = emptyList(),
    val instruction: String = "",
    val automatic: Boolean = false,
    val deep: Boolean = false,
    val toolsConfirmed: Boolean = false,
    val documentId: String = "",
    val scheduled: Boolean = false,
    // Only a literal query authorized when scheduling. Never populated by the model.
    val scheduledSearch: String? = null,
    val scheduledApproval: String? = null,
    val taskId: String = "",
    val fromDesktop: Boolean = false,
    val images: List<AgentModelClient.ModelImage> = emptyList(),
    val imageConsent: () -> Boolean = { false },
    val referenceSources: List<String> = emptyList(),
    val referenceConsent: (() -> Boolean)? = null,
) {
    val mayUseTools get() = toolsConfirmed && !automatic && !scheduled && !fromDesktop && images.isEmpty() && referenceSources.isEmpty()
    fun requireReferenceConsent() {
        val hasEvidence = referenceSources.isNotEmpty()
        if (hasEvidence && (automatic || scheduled || fromDesktop || referenceConsent == null) || referenceConsent?.invoke() == false) {
            throw MeanFailure("资料授权已变更，请检查本次引用范围后重试")
        }
    }
    val fixedSearch get() = scheduledSearch?.trim()?.takeIf { scheduled && it.isNotEmpty() }
    override fun toString() = "MeanRequest(automatic=$automatic, scheduled=$scheduled, imageCount=${images.size})"
}

internal data class MeanReply(
    val quick: String = "",
    val detail: String = "",
    val status: String = "",
    val model: String = "",
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val cost: Double? = null,
    val events: List<String> = emptyList(),
    val done: Boolean = false,
    val error: String? = null,
    val cachedTokens: Long = 0L,
    val contextTokens: Int? = null,
    val contextWindow: Int? = null,
    val estimated: Boolean = false,
    val sources: List<String> = emptyList(),
    val referenceSources: List<String>? = null,
)

internal class MeanFailure(val hint: String) : IllegalStateException(hint)

internal data class MeanSetupStatus(
    val ready: Boolean, val model: String, val toolGroups: List<String>, val outputLabel: String, val offline: Boolean,
)

@Serializable
internal enum class LengthMode(val title: String, val cap: Int?) {
    AUTO("自动", null), SHORT("简短", 512), MEDIUM("适中", 2048), LONG("详细", 6144), CUSTOM("自定", null),
}

@Serializable
internal data class OutputLength(val mode: LengthMode = LengthMode.AUTO, val custom: Int? = null) {
    init { require(mode != LengthMode.CUSTOM || (custom != null && custom in 32..131072)) }
    val limit: Int? get() = if (mode == LengthMode.CUSTOM) custom else mode.cap
    val label: String get() = if (mode == LengthMode.CUSTOM) "$custom tokens" else mode.title
    fun guidance() = when (mode) {
        LengthMode.AUTO -> ""
        LengthMode.SHORT -> "仅写核心结论及必要依据，保持简短。"
        LengthMode.MEDIUM -> "适当展开，先回答核心问题，再说明理由。"
        LengthMode.LONG -> "给出详细、完整的回答，分清结论、依据与可行步骤。"
        LengthMode.CUSTOM -> "在 $custom 个输出 Token 内写完，优先给出最重要的内容。"
    }
}

@Serializable
internal data class OutputLengths(val quick: OutputLength = OutputLength(), val detail: OutputLength = OutputLength()) {
    val label get() = if (quick == detail) quick.label else "快答 ${quick.label} · 深研 ${detail.label}"
    fun setting(detailed: Boolean) = if (detailed) detail else quick
}

@Serializable
internal enum class Wire(val label: String) {
    CHAT("Chat Completions"), RESPONSES("Responses"), ANTHROPIC("Claude Messages"), GEMINI("Gemini")
}

@Serializable
internal data class PrivateModel(
    val id: String = "mean-${UUID.randomUUID()}",
    val url: String,
    val name: String,
    val secret: String,
    val wire: Wire,
    val window: Int? = null,
) {
    override fun toString() = "PrivateModel($id)"

    fun provider(): ProviderSetting {
        val endpoint = url.toHttpUrlOrNull() ?: throw MeanFailure("请填写有效的 HTTPS 服务地址")
        if (!endpoint.isHttps || endpoint.encodedUsername.isNotEmpty() || endpoint.encodedPassword.isNotEmpty() ||
            endpoint.query != null || endpoint.fragment != null
        ) throw MeanFailure("仅支持不含凭据或查询参数的 HTTPS 地址")
        if (secret.isBlank() || name.isBlank() || name.length > 256 ||
            (secret + name).any { it.isISOControl() }) throw MeanFailure("请填写有效的模型名和密钥")
        if (window != null && window !in 1024..10_000_000) throw MeanFailure("模型窗口应在 1024 到 10000000 之间")
        val models = listOf(Model(id, name, name, contextWindow = window))
        val base = endpoint.toString().trimEnd('/')
        return when (wire) {
            Wire.ANTHROPIC -> AnthropicProviderSetting(id, endpoint.host, base, apiKey = secret, models = models)
            Wire.GEMINI -> GeminiProviderSetting(id, endpoint.host, base, apiKey = secret, models = models,
                endpointMode = GeminiEndpointMode.GENERATE_CONTENT)
            else -> OpenAiCompatibleProviderSetting(id, endpoint.host, base, apiKey = secret, models = models,
                endpointMode = if (wire == Wire.RESPONSES) OpenAiEndpointMode.RESPONSES else OpenAiEndpointMode.CHAT_COMPLETIONS)
        }
    }
}

@Serializable
internal enum class Lane(val label: String) {
    PRIMARY("日常"), AUTO("陪写"), WRITING("创作"), RESEARCH("深研"), AGENT("工具"), TIMED("定时")
}

@Serializable
internal enum class PermissionGroup(val label: String, val names: Set<String>) {
    WEB("搜索与网页", setOf("web_search", "fetch_url")),
    BROWSER("浏览器", setOf("browser_use")),
    PHONE("设备与日程", setOf("get_current_context", "search_apps", "launch_app", "open_uri", "device_status",
        "set_timer", "set_alarm", "set_volume", "list_calendars", "create_calendar_event", "read_calendar_event", "search_calendar_events")),
    FILES("文件", setOf("read_file", "stat_file", "list_directory", "write_file", "edit_file", "glob_files", "grep_files")),
    TERMINAL("前台终端", setOf("terminal")),
    SKILLS("已安装技能", setOf("skills_list", "skills_read", "skills_read_resource")),
    MCP("已启用 MCP", emptySet()),
}

@Serializable
internal data class EngineOptions(
    val privateModels: List<PrivateModel> = emptyList(),
    val routes: Map<Lane, String> = emptyMap(),
    val prices: Map<String, Price> = emptyMap(),
    val limits: Limits = Limits(),
    val permissions: Set<PermissionGroup> = setOf(PermissionGroup.WEB),
    val effort: String = "default",
    val searchDepth: Int = 2,
    val contextBudget: Int = 6000,
    val forceResearch: Boolean = false,
    val lengths: OutputLengths = OutputLengths(),
    val taskBudget: TaskBudget = TaskBudget.STANDARD,
) {
    fun lane(request: MeanRequest, detailed: Boolean): Lane = when {
        // Never let a keyword or research preference redirect an attachment to a second provider.
        request.images.isNotEmpty() -> Lane.PRIMARY
        request.scheduled -> Lane.TIMED
        request.automatic -> Lane.AUTO
        request.mayUseTools && detailed -> Lane.AGENT
        detailed -> Lane.RESEARCH
        writing.containsMatchIn(request.question) -> Lane.WRITING
        else -> Lane.PRIMARY
    }

    fun toolNames(): Set<String> = permissions.flatMap { it.names }.toSet().let {
        if (searchDepth == 0) it - PermissionGroup.WEB.names else it
    }

    fun removeModel(id: String): EngineOptions = copy(
        privateModels = privateModels.filterNot { it.id == id },
        routes = routes.filterValues { it != id }, prices = prices - id,
    )

    companion object {
        private val writing = Regex("续写|扩写|润色|改写|仿写|章节|小说|写作|写诗|写一|重写|翻译|rewrite|continue writing", RegexOption.IGNORE_CASE)
    }
}

internal data class ModelCatalog(val providers: List<ProviderSetting>, val defaultId: String?) {
    fun find(id: String?): Pair<ProviderSetting, Model>? {
        for (provider in providers) {
            val model = provider.models.firstOrNull { it.id == id && it.isEnabled } ?: continue
            if (provider.isEnabled) return provider to model
        }
        return null
    }

    fun idFor(options: EngineOptions, lane: Lane): String? =
        options.routes[lane] ?: options.routes[Lane.PRIMARY] ?: defaultId

    fun config(id: String?) = find(id)?.let { (provider, model) ->
        RuntimeConfigRepository.buildRuntimeConfig(provider, model)
    } ?: throw MeanFailure("请在模型页选择可用的连接，或添加自己的 API 密钥")
}

internal suspend fun availableModels(options: EngineOptions): ModelCatalog {
    val custom = options.privateModels.map { it.provider() }
    val configured = ProviderRepository.allProviders().filter {
        it.isEnabled && (it.apiKey.isNotBlank() || ProviderAuthModes.isOAuth(it.authMode))
    }
    val id = ProviderRepository.settings().selectedModelId
    return ModelCatalog(configured + custom, id)
}

internal val engineJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

internal object MeanSettings {
    private const val KEY = "engine-options"

    @Synchronized
    fun read(vault: MeanVault): EngineOptions = vault.read(KEY)?.let {
        engineJson.decodeFromString<EngineOptions>(it)
    } ?: EngineOptions()

    @Synchronized
    fun change(vault: MeanVault, edit: (EngineOptions) -> EngineOptions): EngineOptions {
        val next = edit(read(vault))
        vault.write(KEY, engineJson.encodeToString(next))
        return next
    }
}

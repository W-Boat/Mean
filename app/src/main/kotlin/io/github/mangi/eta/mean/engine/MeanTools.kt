package io.github.mangi.eta.mean.engine

import android.content.Context
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.agent.mcp.McpRunSnapshot
import io.github.mangi.eta.agent.mcp.McpRunTool
import io.github.mangi.eta.agent.mcp.McpToolExecutor
import io.github.mangi.eta.agent.model.AgentToolDefinition
import io.github.mangi.eta.agent.model.catalog.AgentToolCatalog
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.skill.SkillCompatibilityChecker
import io.github.mangi.eta.agent.skill.SkillRuntime
import io.github.mangi.eta.agent.tool.AgentLocalTools
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.web.AgentWebTools
import io.github.mangi.eta.agent.web.WebHttpTransport
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.data.repository.McpServerRepository
import io.github.mangi.eta.mean.MeanVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

internal class PendingTool(val title: String, val arguments: String, val destination: String) {
    val decision = CompletableFuture<Boolean>()
}

private object PrivateToolLogger : AgentLogger {
    override fun debug(message: () -> String) = Unit
    override fun info(message: String) = Unit
    override fun warn(message: String) = Unit
    override fun error(message: String, throwable: Throwable?) = Unit
}

/** One modal per process. The response belongs only to the exact, immutable pending call. */
internal object ToolApprovals {
    private val queue = MutableStateFlow<List<PendingTool>>(emptyList())
    val pending = queue.asStateFlow()

    @Synchronized
    private fun enqueue(pending: PendingTool) { queue.value = queue.value + pending }

    @Synchronized
    private fun remove(pending: PendingTool) { queue.value = queue.value - pending }

    fun request(controller: AgentRunController, pending: PendingTool): Boolean {
        controller.throwIfCancelled()
        enqueue(pending)
        val binding = controller.register { pending.decision.complete(false) }
        return try {
            pending.decision.get(90, TimeUnit.SECONDS) && !controller.isCancelled
        } catch (_: TimeoutException) {
            false
        } finally {
            pending.decision.complete(false)
            binding.close()
            remove(pending)
        }
    }
}

internal data class SearchEvidence(val material: String, val urls: List<String>)

/** Use the web adapter's fields only. Neither generated prose nor unrelated tool output is a citation. */
internal fun evidenceLinks(name: String, content: String): List<String> {
    if (name !in PermissionGroup.WEB.names || content.length > 12000) return emptyList()
    val body = runCatching { JSONObject(content) }.getOrNull() ?: return emptyList()
    if (!body.optBoolean("ok") || body.optString("tool") != name) return emptyList()
    val raw = if (name == "fetch_url") listOf(body.optString("final_url")) else {
        val results = body.optJSONArray("results") ?: return emptyList()
        (0 until results.length()).mapNotNull { results.optJSONObject(it)?.optString("url") }
    }
    return raw.mapNotNull { value ->
        if (!(value.startsWith("https://", true) || value.startsWith("http://", true))) return@mapNotNull null
        val link = linkAddress(value) ?: return@mapNotNull null
        if (link.queryParameterNames.any { it.lowercase() in sensitiveQueryKeys }) null
        else link.toString()
    }.distinct().take(16)
}

private val sensitiveQueryKeys = setOf("token", "access_token", "key", "api_key", "signature", "apikey", "sig", "x-amz-signature")

internal fun scheduledEvidence(
    query: String, controller: AgentRunController, depth: Int,
): SearchEvidence {
    if (depth <= 0 || !Prefs.isToolEnabled("web_search")) throw MeanFailure("定时搜索已关闭")
    if (query.length > 512) throw MeanFailure("定时搜索关键词过长，请精简后重试")
    val web = AgentWebTools(WebHttpTransport(AgentHttpClient.client))
    val binding = controller.register(web::close)
    return try {
        controller.throwIfCancelled()
        val data = web.execute("web_search", JSONObject().put("query", query).put("max_results", depth.coerceIn(1, 5) * 2))
        controller.throwIfCancelled()
        val payload = JSONObject(data)
        if (!payload.optBoolean("ok") || payload.optInt("count") == 0) throw MeanFailure("定时搜索未获得可用的公开资料")
        val results = payload.getJSONArray("results")
        val urls = (0 until results.length()).map { results.getJSONObject(it).optString("url") }
            .filter { it.startsWith("https://") || it.startsWith("http://") }
        SearchEvidence("公开搜索摘要，仅作参考，注明原始链接。\n$results", urls)
    } finally {
        binding.close()
        web.close()
    }
}

/** Only the existing enabled, unexpired MCP snapshot. Reading settings must not initiate discovery. */
private suspend fun enabledMcp(): McpRunSnapshot {
    val tools = mutableListOf<McpRunTool>()
    for (server in McpServerRepository.enabledServers()) {
        if (server.lastProtocolVersion == null || (server.toolsExpireAt ?: Long.MAX_VALUE) <= System.currentTimeMillis()) continue
        for (tool in server.activeTools) {
            if (tools.size >= 16) break
            tools += McpRunTool("mcp_${tools.size}_${tool.name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(35)}",
                server, tool, McpServerRepository.bearerToken(server.id))
        }
    }
    return McpRunSnapshot(tools)
}

internal class MeanTools private constructor(
    private val app: Context,
    private val vault: MeanVault,
    private val controller: AgentRunController,
    private val options: EngineOptions,
    private val snapshot: McpRunSnapshot,
    private val destination: String,
    private val progress: (String) -> Unit,
    private val sources: (List<String>) -> Unit,
) : AgentModelClient.ToolExecutor, AutoCloseable {
    private val session = "mean-${UUID.randomUUID()}"
    private val closed = AtomicBoolean()
    private val mcp = McpToolExecutor(snapshot)
    private val eligible = options.toolNames()
    private val capabilities = AgentToolCapabilities.capture(app).copy(rootAvailable = false)
    private val browserEnabled = PermissionGroup.BROWSER in options.permissions
    private val terminalEnabled = PermissionGroup.TERMINAL in options.permissions || PermissionGroup.FILES in options.permissions
    private val deviceEnabled = PermissionGroup.PHONE in options.permissions
    private val searchEnabled = "web_search" in eligible
    private val skills = PermissionGroup.SKILLS in options.permissions
    private val calls = mutableSetOf<String>()
    private var searchCount = 0
    private var stopped = false

    val definitions: List<AgentToolDefinition> = run {
        val all = AgentToolCatalog.build(
            terminalTools = terminalEnabled, browserTools = browserEnabled || searchEnabled,
            deviceDirectTools = deviceEnabled, deviceSensitiveReadTools = deviceEnabled,
            deviceSensitiveActionTools = deviceEnabled, capabilities = capabilities,
            disabledTools = Prefs.disabledTools(),
        )
        val extras = JSONArray().also(snapshot::appendModelTools)
        AgentToolDefinition.fromJsonArray(all).filter { it.name in eligible } + AgentToolDefinition.fromJsonArray(extras)
    }

    private val local = lazy {
        val skillService = if (skills) SkillRuntime.createIndexService(app) else null
        AgentLocalTools(
            context = app, logger = PrivateToolLogger, browserRunId = session,
            browserSessionProvider = { BrowserSessionRegistry.get(session) },
            browserToolsEnabled = { browserEnabled || searchEnabled }, terminalToolsEnabled = { terminalEnabled },
            deviceDirectToolsEnabled = { deviceEnabled }, deviceSensitiveReadToolsEnabled = { deviceEnabled },
            deviceSensitiveActionToolsEnabled = { deviceEnabled }, rootAvailable = { false },
            virtualDisplayEnabled = { false }, memoryToolsEnabled = { false }, memoryWritable = false,
            isToolEnabled = { it in eligible && Prefs.isToolEnabled(it) && !closed.get() && !controller.isCancelled },
            skillIndexService = skillService,
            skillLoader = if (skills) SkillRuntime.createLoader(app) else null,
            skillResourceReader = if (skills) SkillRuntime.createResourceReader(app) else null,
            runAvailableSkillIds = skillService?.listInstalledSkills()?.filter { SkillCompatibilityChecker.evaluate(it).available }
                ?.map { it.id }?.toSet().orEmpty(),
        )
    }

    private val binding = controller.register(::stopResources)

    private fun deny(reason: String) = AgentModelClient.ToolResult(
        JSONObject().put("ok", false).put("code", "MEAN_DENIED").put("message", reason).toString(), sensitive = true,
    )

    @Synchronized
    override fun execute(toolCall: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        controller.throwIfCancelled()
        val name = toolCall.name
        if (closed.get() || stopped || definitions.none { it.name == name } || calls.size >= options.taskBudget.calls ||
            !calls.add(toolCall.id) || toolCall.argumentsJson.length > 8_192
        ) return deny("未授权、重复或超过本轮限制")
        if (name in PermissionGroup.WEB.names && ++searchCount > options.searchDepth) return deny("达到检索次数上限")
        val args = runCatching { JSONObject(toolCall.argumentsJson) }.getOrNull() ?: return deny("无效参数")
        if (name == "terminal" && (args.optString("action", "exec") != "exec" || args.has("session_id") ||
                args.optString("identity", "user") != "user")) {
            return deny("只支持以普通用户执行单次前台命令")
        }
        val remote = snapshot.resolve(name)
        val title = remote?.let {
            val host = it.server.url.toHttpUrlOrNull()?.host ?: return deny("MCP 地址无效")
            "${it.server.name} · ${it.definition.name}\n$host"
        } ?: name
        progress("等待确认 · $name")
        if (!ToolApprovals.request(controller, PendingTool(title, args.toString(2), destination))) {
            stopped = true
            progress("已拒绝 · $name")
            return deny("未获用户确认，请结束本轮工具调用")
        }
        controller.throwIfCancelled()
        val current = MeanSettings.read(vault)
        if (remote != null) {
            if (PermissionGroup.MCP !in current.permissions || runBlocking { McpServerRepository.serverById(remote.server.id) } != remote.server ||
                (remote.server.toolsExpireAt ?: Long.MAX_VALUE) <= System.currentTimeMillis()
            ) return deny("MCP 许可或目录已过期")
        } else if (name !in current.toolNames() || !Prefs.isToolEnabled(name) ||
            (name in PermissionGroup.WEB.names && searchCount > current.searchDepth) ||
            AgentToolCapabilities.capture(app).copy(rootAvailable = false).unavailableCode(name) != null
        ) return deny("工具权限已变化")
        val executor: AgentModelClient.ToolExecutor = if (remote == null) local.value else mcp
        controller.throwIfCancelled()
        progress("正在调用 · $name")
        val result = executor.execute(toolCall.copy(argumentsJson = args.toString()))
        controller.throwIfCancelled()
        progress("已返回 · $name")
        // Per-call authorization covers a bounded text result only. Never attach ambient screenshots.
        val content = if (result.content.length <= 12000) result.content else JSONObject()
            .put("truncated", true).put("excerpt", result.content.take(12000)).toString()
        if (remote == null && name in PermissionGroup.WEB.names) sources(evidenceLinks(name, content))
        return result.copy(content = content, images = emptyList(), sensitive = true)
    }

    private fun stopResources() {
        closed.set(true)
        mcp.close()
        if (local.isInitialized()) local.value.close()
        if (browserEnabled) BrowserSessionRegistry.requestRemove(session)
    }

    override fun close() { binding.close(); stopResources() }

    companion object {
        suspend fun open(
            request: MeanRequest, app: Context, vault: MeanVault, controller: AgentRunController,
            options: EngineOptions, destination: String, progress: (String) -> Unit,
            sources: (List<String>) -> Unit = {},
        ): MeanTools {
            check(request.mayUseTools)
            controller.throwIfCancelled()
            val mcp = if (PermissionGroup.MCP in options.permissions) enabledMcp() else McpRunSnapshot.EMPTY
            return MeanTools(app, vault, controller, options, mcp, destination, progress, sources)
        }
    }
}

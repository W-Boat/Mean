package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.data.provider.ProviderConnectionProfile
import io.github.mangi.eta.mean.MeanVault

/** One reservation per outbound attempt, including retries and every tool continuation. */
internal class MeteredProvider(
    private val delegate: AgentProviderClient,
    private val vault: MeanVault,
    private val selected: String,
    private val intent: MeanRequest,
    private val options: EngineOptions,
    private val lane: Lane,
    private val output: ReplyWriter,
    private val detailed: Boolean,
    private val includedSources: List<String> = emptyList(),
) : AgentProviderClient by delegate {
    private var attempts = 0

    override fun complete(
        request: ProviderRequest,
        runController: AgentRunController,
        onEvent: (ProviderEvent) -> Unit,
    ): ProviderResponse {
        runController.throwIfCancelled()
        // AgentLoop counts rounds, while this boundary also sees retries and the final wrap-up.
        val maxAttempts = if (intent.mayUseTools) options.taskBudget.rounds + 4 else 1
        if (++attempts > maxAttempts) throw MeanFailure("已达到本次请求次数上限")
        intent.checkImagePayload(request, lane)
        val prompt = ContextBudget.estimate(request, intent.images)
        val maxOutput = (request.config.knownMaxOutputTokens ?: 3072).toLong()
        val localLimit = ProviderConnectionProfile.forAuthMode(request.config.authMode) == ProviderConnectionProfile.OPENAI_CODEX
        if (prompt + maxOutput > (request.config.knownContextWindow ?: 16384).toLong()) {
            throw MeanFailure("本轮上下文已满，请减少附件、工具或参考文字")
        }
        val latest = MeanSettings.read(vault)
        if ((intent.images.isNotEmpty() || intent.referenceSources.isNotEmpty()) &&
            (latest.routes != options.routes || latest.forceResearch != options.forceResearch)) {
            throw MeanFailure("模型已更改，请重新确认资料发送范围")
        }
        if (intent.scheduled && options != latest) throw MeanFailure("配置已变更，请重新核对定时授权")
        if (latest.privateModels.firstOrNull { it.id == selected } != options.privateModels.firstOrNull { it.id == selected }) {
            throw MeanFailure("模型配置已更改，请重新发起")
        }
        val rate = latest.prices[selected]
        val reservation = Charge(requestId = intent.id, documentId = intent.documentId,
            model = selected, lane = lane, prompt = prompt, reply = maxOutput,
            taskId = intent.taskId, attempt = attempts, research = detailed || intent.deep ||
                (latest.forceResearch && !intent.automatic && !intent.scheduled),
            price = rate?.reserve(prompt, maxOutput))
        MeanLedger.reserve(vault, reservation, latest)
        val started = System.nanoTime()
        var usage: AgentTokenUsage? = null
        var context: Int? = null
        val chunks = sortedMapOf<Int, StringBuilder>()
        var emitted = 0L
        var accumulated = 0L
        var streamedWeight = 0L
        var returned = false
        var dispatched = false
        fun render(force: Boolean = false) {
            val now = System.nanoTime()
            if (force || emitted == 0L || now - emitted >= 32_000_000L) {
                emitted = now
                output.text(detailed, chunks.values.joinToString(""))
            }
        }
        try {
            runController.throwIfCancelled()
            output.event("${if (detailed) "深入回答" else "准备回复"} · 第 $attempts 次请求 · 预计 $prompt 输入")
            if (localLimit) output.event("此订阅不接受远端长度上限，正文按本机估算截停")
            intent.requireImageConsent()
            intent.requireReferenceConsent()
            runController.throwIfCancelled()
            if (includedSources.isNotEmpty()) output.references(includedSources)
            dispatched = true
            val response = delegate.complete(request.copy(outputLimit = maxOutput.toInt()), runController) { event ->
                runController.throwIfCancelled()
                when (event) {
                    is ProviderEvent.Usage -> {
                        usage = event.usage
                        context = event.contextInputTokens ?: context
                    }
                    is ProviderEvent.BlockStart -> when (event.kind) {
                        AssistantBlockKind.THINKING -> output.event("正在思考")
                        AssistantBlockKind.TEXT -> output.event("正在书写")
                        AssistantBlockKind.TOOL_CALL -> if (!intent.mayUseTools) throw MeanFailure("已阻止只读回复中的工具请求")
                    }
                    is ProviderEvent.BlockDelta -> if (event.kind == AssistantBlockKind.TEXT) {
                        accumulated += event.delta.length
                        if (accumulated > maxOutput * 8) throw MeanFailure("回答已达长度上限")
                        if (localLimit) streamedWeight += ContextBudget.tokenWeight(event.delta)
                        if (localLimit && streamedWeight > maxOutput * 4) {
                            render(force = true)
                            throw MeanFailure("达到本机估算的输出长度，已停止接收")
                        }
                        chunks.getOrPut(event.index) { StringBuilder() }.append(event.delta)
                        render()
                    }
                    is ProviderEvent.BlockEnd -> if (event.kind == AssistantBlockKind.TEXT) {
                        if (event.content.length > maxOutput * 8) throw MeanFailure("回答已达长度上限")
                        if (event.replaceContent || event.content.isNotEmpty() && event.index !in chunks) {
                            if (localLimit) {
                                streamedWeight -= ContextBudget.tokenWeight(chunks[event.index]?.toString().orEmpty())
                                streamedWeight += ContextBudget.tokenWeight(event.content)
                                if (streamedWeight > maxOutput * 4) throw MeanFailure("达到本机估算的输出长度，已停止接收")
                            }
                            chunks[event.index] = StringBuilder(event.content)
                        }
                        render(force = true)
                    }
                    is ProviderEvent.HostedToolStarted -> throw MeanFailure("已阻止未经确认的托管工具")
                    else -> Unit
                }
                onEvent(event)
            }
            if (!intent.mayUseTools && response.assistantMessage.toolCalls.isNotEmpty()) throw MeanFailure("只读请求无法执行工具")
            if (localLimit && ContextBudget.estimate(response.assistantMessage.textContent) > maxOutput) {
                throw MeanFailure("达到本机估算的输出长度，已停止接收")
            }
            if (response.stopReason == AssistantStopReason.CONTENT_FILTER) throw MeanFailure("服务商未返回可用内容")
            returned = true
            return response
        } finally {
            if (dispatched) {
                val row = reservation.settle(usage, rate, (System.nanoTime() - started) / 1_000_000L,
                    capabilities.endpoint, interrupted = !returned)
                MeanLedger.commit(vault, row)
                output.account(row, context)
            } else MeanLedger.releaseUnsent(vault, reservation)
        }
    }
}

package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.AgentUserContentPart
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.files.AttachmentIndex
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlin.math.max

/** Prices are in CNY per million tokens. Amounts are estimates, never provider invoices. */
@Serializable
internal data class Price(val input: Double, val output: Double, val cache: Double? = null, val write: Double? = null) {
    init { require(listOfNotNull(input, output, cache, write).all { it.isFinite() && it in 0.0..1.0e9 }) }

    fun cost(prompt: Long, reply: Long, cached: Long, written: Long = 0L): Double {
        val hit = cached.coerceIn(0, prompt)
        val created = written.coerceIn(0, prompt - hit)
        return ((prompt - hit - created) * input + hit * (cache ?: input) + created * (write ?: input) +
            reply * output) / 1_000_000
    }

    fun reserve(prompt: Long, reply: Long): Double =
        (prompt * maxOf(input, cache ?: input, write ?: input) + reply * output) / 1_000_000
}

@Serializable
internal data class Limits(
    val daily: Double? = null,
    val monthly: Double? = null,
    val autoDaily: Double? = null,
    val request: Double? = null,
    val dayTokens: Long? = null,
    val researchDaily: Double? = null,
    val scheduledDaily: Double? = null,
)

@Serializable
internal data class Charge(
    val id: String = UUID.randomUUID().toString(),
    val date: String = LocalDate.now().toString(),
    val created: Long = System.currentTimeMillis(),
    val requestId: String,
    val documentId: String,
    val model: String,
    val lane: Lane,
    val prompt: Long,
    val reply: Long,
    val cached: Long = 0L,
    val price: Double? = null,
    val provisional: Boolean = true,
    val estimated: Boolean = true,
    val elapsedMs: Long = 0,
    val written: Long = 0,
    val taskId: String = "",
    val attempt: Int = 1,
    val research: Boolean = lane == Lane.RESEARCH || lane == Lane.AGENT,
    val expectedInput: Long = prompt,
    val reservedOutput: Long = reply,
    val interrupted: Boolean = false,
) {
    val background get() = lane == Lane.AUTO || lane == Lane.TIMED

    fun settle(usage: AgentTokenUsage?, tariff: Price?, elapsed: Long, endpoint: EndpointKind? = null,
        interrupted: Boolean = false): Charge {
        // Messages reports only uncached input. Other Eta adapters include cache in the input total.
        val actualInput = usage?.inputTokens?.takeIf { it >= 0 }?.toLong()?.let { raw ->
            if (endpoint == EndpointKind.ANTHROPIC_MESSAGES) raw + (usage.cachedTokens ?: 0).coerceAtLeast(0) +
                (usage.cacheWriteTokens ?: 0).coerceAtLeast(0) else raw
        }
        val actualOutput = usage?.outputTokens?.takeIf { it >= 0 }?.toLong()
        // 未收到 usage 时保留预留额。断线和取消不能默认为零消耗。
        val input = actualInput ?: prompt
        val output = actualOutput ?: reply
        val cachedInput = (usage?.cachedTokens?.toLong() ?: 0L).coerceIn(0L, input)
        val writes = (usage?.cacheWriteTokens?.toLong() ?: 0L).coerceIn(0, input - cachedInput)
        return copy(prompt = input, reply = output, cached = cachedInput,
            price = tariff?.cost(input, output, cachedInput, writes), elapsedMs = elapsed,
            written = writes, interrupted = interrupted,
            provisional = false, estimated = actualInput == null || actualOutput == null || interrupted)
    }

    fun repriceIfUnknown(prices: Map<String, Price>): Charge {
        if (price != null || provisional) return this
        val tariff = prices[model] ?: return this
        return copy(price = tariff.cost(prompt, reply, cached, written))
    }
}

internal fun Limits.check(charges: List<Charge>, candidate: Charge) {
    val today = charges.filter { it.date == candidate.date }
    if (dayTokens != null && today.sumOf { it.prompt + it.reply } + candidate.prompt + candidate.reply > dayTokens) {
        throw MeanFailure("当天 Token 预算不足，已暂停请求")
    }
    fun enforce(limit: Double?, rows: List<Charge>, period: String) {
        if (limit == null) return
        if (rows.any { it.price == null } || candidate.price == null) {
            throw MeanFailure("$period 存在未定价模型，无法确认预算，请设置单价后再试")
        }
        if (rows.sumOf { it.price ?: 0.0 } + candidate.price > limit) throw MeanFailure("$period 费用预算不足，已暂停请求")
    }
    enforce(daily, today, "今天")
    enforce(monthly, charges.filter { it.date.take(7) == candidate.date.take(7) }, "本月")
    if (candidate.background) enforce(autoDaily, today.filter { it.background }, "今日自动请求")
    if (candidate.research) enforce(researchDaily, today.filter { it.research }, "今日研究与工具")
    if (candidate.lane == Lane.TIMED) enforce(scheduledDaily, today.filter { it.lane == Lane.TIMED }, "今日定时任务")
    enforce(request, charges.filter { it.requestId == candidate.requestId }, "本次请求")
}

/** Serialize reservation and settlement across panel, scheduler and concurrent editor requests. */
internal object MeanLedger {
    private fun key(month: String) = "engine-usage-$month"

    @Synchronized
    fun read(vault: MeanVault, month: String = YearMonth.now().toString()): List<Charge> =
        vault.read(key(month))?.let { engineJson.decodeFromString<List<Charge>>(it) }.orEmpty()

    @Synchronized
    fun reserve(vault: MeanVault, row: Charge, settings: EngineOptions) {
        val month = row.date.take(7)
        val history = read(vault, month).map { it.repriceIfUnknown(settings.prices) }
        settings.limits.check(history, row)
        vault.write(key(month), engineJson.encodeToString(history + row))
    }

    @Synchronized
    fun commit(vault: MeanVault, row: Charge) {
        val month = row.date.take(7)
        val history = read(vault, month).map { if (it.id == row.id) row else it }
        vault.write(key(month), engineJson.encodeToString(history))
    }

    @Synchronized
    fun releaseUnsent(vault: MeanVault, row: Charge) {
        val month = row.date.take(7)
        val history = read(vault, month).filterNot { it.id == row.id && it.provisional }
        vault.write(key(month), engineJson.encodeToString(history))
    }
}

internal object ContextBudget {
    /** Approximate tokenizer for preflight only. Never present as measured usage. */
    fun tokenWeight(value: String): Long {
        var weight = 0L
        for (c in value) weight += when {
            c.code > 127 -> 5
            c.isLetterOrDigit() || c == ' ' -> 2
            else -> 4
        }
        return weight
    }

    fun estimate(value: String): Int = ((tokenWeight(value) + 3) / 4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    // Use dimensions, never the length of the encoded JPEG. Provider usage replaces this estimate.
    private fun imageTokens(image: AgentModelClient.ModelImage?): Int {
        val width = (image?.width ?: 1600).coerceIn(1, 1600)
        val height = (image?.height ?: 1600).coerceIn(1, 1600)
        val patches = ((width + 31) / 32) * ((height + 31) / 32)
        return maxOf(512, 256 + patches)
    }

    fun imageTokens(images: List<AgentModelClient.ModelImage>): Int = images.sumOf { imageTokens(it) }

    fun estimate(request: ProviderRequest, images: List<AgentModelClient.ModelImage> = emptyList()): Long {
        val tools = request.tools.sumOf { estimate(it.toOpenAiToolJson().toString()).toLong() }
        var imageIndex = 0
        return 48L + tools + request.messages.sumOf { message ->
            12L + when (message) {
                is AgentMessage.System -> estimate(message.content)
                is AgentMessage.User -> estimate(message.plainText()) + message.parts.sumOf { part ->
                    if (part is AgentUserContentPart.Image) imageTokens(images.getOrNull(imageIndex++)) else 0
                }
                is AgentMessage.ToolResult -> estimate(message.content)
                is AgentMessage.Assistant -> estimate(message.textContent) + estimate(message.reasoningContent) +
                    message.toolCalls.sumOf { estimate(it.argumentsJson) + estimate(it.name) }
            }
        }
    }

    private fun slice(value: String, budget: Int): String {
        if (budget <= 0) return ""
        var end = minOf(value.length, budget * 2)
        var lo = 0
        while (lo < end) {
            val mid = (lo + end + 1) / 2
            if (estimate(value.substring(0, mid)) <= budget) lo = mid else end = mid - 1
        }
        if (lo > 0 && value[lo - 1].isHighSurrogate()) lo--
        return value.take(lo)
    }

    data class Selection(val items: List<String>, val reduced: Boolean)

    /** Count only JSON evidence rows whose body reached the provider, including a clipped last row.
     *  A citation mentioned inside quoted prose or a prior answer cannot add an attachment. */
    fun includedSources(evidence: String, selection: Selection, labels: List<String>): List<String> {
        if (labels.isEmpty()) return emptyList()
        val excerpt = selection.items.firstOrNull { evidence.trim().startsWith(it) } ?: return emptyList()
        val markers = excerpt.lineSequence().filter { it.startsWith("{\"引用\":\"") }
            .mapNotNull { row ->
                if (row.substringAfter("\"原文\":\"", "").isBlank()) return@mapNotNull null
                AttachmentIndex.marker.find(row)?.value
            }.toSet()
        return labels.filter { it.substringBefore(']') + "]" in markers }.distinct()
    }

    /** Preserve caller's priority but share space between evidence, nearby text and memory. */
    fun select(sources: List<String>, budget: Int): Selection {
        val items = sources.asSequence().map(String::trim).filter { it.isNotEmpty() }.distinct().take(24).toList()
        var remaining = budget
        var reduced = items.size < sources.size
        val parts = mutableListOf<String>()
        items.forEachIndexed { index, source ->
            val available = remaining - 16
            if (available <= 0) { reduced = true; return@forEachIndexed }
            val share = minOf(available, max(128, available / minOf(4, items.size - index)))
            val selected = slice(source, share)
            if (selected.length != source.length) reduced = true
            if (selected.isNotBlank()) {
                parts += selected
                remaining -= estimate(selected) + 16
            }
        }
        return Selection(parts, reduced)
    }
}

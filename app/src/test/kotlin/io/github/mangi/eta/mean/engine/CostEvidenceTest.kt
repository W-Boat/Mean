package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.mean.files.Attachment
import io.github.mangi.eta.mean.files.AttachmentIndex
import io.github.mangi.eta.mean.files.AttachmentState
import io.github.mangi.eta.mean.files.Passage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic, offline accounting comparison. JUnit's system-out carries each MEAN_COST_V1 row.
 * No inference, network, clock, files, provider pricing or measurements are used here. */
class CostEvidenceTest {
    private val model = AgentModelClient.ModelConfig(
        model = "fixture-v1", baseUrl = "https://example.invalid/v1", apiKey = "",
        systemPrompt = "仅用附带原文作答。逐项注明出处。", contextWindow = 65536,
        autoCompactionEnabled = false, subagentTools = false,
    )
    private val tariff = Price(input = 2.0, output = 8.0, cache = 0.5, write = 2.5)
    private val question = "北堤闸门何时关闭？南岸渡船改停在哪座码头？"
    private val facts = linkedMapOf(17 to "北堤闸门在酉时关闭", 89 to "南岸渡船改停在白鹭码头")
    private val file = Attachment("abc123", "river-v1", "河岸日记", state = AttachmentState.READY,
        selected = true, count = 96, createdAt = 0L)
    private val pages = (1..file.count).map { page ->
        Passage("第 $page 页", "第 $page 日。" + "午后的街道铺满落叶。屋檐下摆着两把竹椅。".repeat(5) +
            (facts[page] ?: "杂货铺的猫趴在窗台上") + "。")
    }
    private val ranked = AttachmentIndex.rank(file, pages, question)
    private val full = AttachmentIndex.compose(listOf(ranked.sortedBy { it.index }), 64_000)
    private val retrieved = AttachmentIndex.compose(listOf(ranked), 4_000)
    private fun citation(page: Int) = "[来源 ${file.referenceId}:$page]"
    private val short = facts.entries.joinToString("\n") { (page, fact) -> "$fact。${citation(page)}" }
    private val long = facts.entries.joinToString("\n\n") { (page, fact) ->
        "$fact。${citation(page)}\n第 $page 页的记录如下。\n${pages[page - 1].text}"
    }

    private data class Sample(
        val route: String, val length: LengthMode, val input: Int, val answer: String,
        val sourceHits: Set<Int>, val answerHits: Set<Int>, val clipped: Boolean,
        val contextBeforeClip: Int, val contextAfterClip: Int,
    )

    private fun answerEvidence(text: String) = facts.filter { (page, fact) ->
        text.lineSequence().any { fact in it && citation(page) in it }
    }.keys

    private fun sample(direct: Boolean, length: LengthMode, budget: Int = 48_000, answer: String? = null): Sample {
        val scope = if (direct) full else retrieved
        val selection = ContextBudget.select(listOf(scope.content), budget)
        val body = selection.items.single()
        val included = ContextBudget.includedSources(scope.content, selection, scope.sources)
        // An intact marker followed by a cut-off fact is insufficient. Also check the original page.
        val rows = body.lineSequence().filter { it.startsWith('{') && it.endsWith('}') }
            .map { Json.decodeFromString<Map<String, String>>(it) }.associateBy { it.getValue("引用") }
        val sourceHits = facts.filter { (page, fact) ->
            val row = rows[citation(page)] ?: return@filter false
            included.any { it.startsWith(citation(page)) } && row["位置"] == pages[page - 1].location &&
                fact in row["原文"].orEmpty()
        }.keys
        val response = answer ?: if (length == LengthMode.SHORT) short else long
        val prompt = model.systemPrompt + "\n" + OutputLength(length).guidance()
        val request = ProviderRequest(model, listOf(AgentMessage.system(prompt), AgentMessage.userText("$question\n$body")),
            purpose = ProviderRequestPurpose.REPLY_REWRITE)
        val input = ContextBudget.estimate(request).toInt()
        val cap = requireNotNull(length.cap)
        assertTrue(ContextBudget.estimate(response) <= cap)
        assertTrue(input + cap <= requireNotNull(model.contextWindow))
        return Sample(if (direct) "full" else "retrieval", length, input, response, sourceHits, answerEvidence(response),
            selection.reduced, ContextBudget.estimate(scope.content.trim()), ContextBudget.estimate(body))
    }

    private fun settle(sample: Sample, price: Price? = tariff, hit: Int = 0, write: Int = 0,
        interrupted: Boolean = false, noUsage: Boolean = false, attempt: Int = 1): Charge {
        val request = "${sample.route}-${sample.length}"
        val input = sample.input.toLong()
        val limit = requireNotNull(sample.length.cap).toLong()
        val hold = Charge(id = "$request-$attempt", requestId = request, documentId = file.paperId,
            date = "2026-01-01", created = 0L, model = model.model, lane = Lane.PRIMARY,
            prompt = input, reply = limit, attempt = attempt, price = price?.reserve(input, limit))
        val output = if (interrupted) sample.answer.take(8) else sample.answer
        val usage = if (noUsage) null else AgentTokenUsage(inputTokens = sample.input,
            outputTokens = ContextBudget.estimate(output), cachedTokens = hit, cacheWriteTokens = write)
        // The required elapsed field is unused in these accounting assertions and never reported as a timing.
        return hold.settle(usage, price, elapsed = 0L, interrupted = interrupted)
    }

    private fun report(label: String, sample: Sample, charges: List<Charge>, baseline: Charge? = null): Double? {
        val cost = if (charges.any { it.price == null }) null else charges.sumOf { requireNotNull(it.price) }
        val interrupted = charges.last().interrupted
        val answered = if (interrupted) answerEvidence(sample.answer.take(8)) else sample.answerHits
        val complete = sample.sourceHits == facts.keys && answered == facts.keys && !interrupted
        val saving = if (complete && cost != null) baseline?.price?.minus(cost) else null
        val record = buildJsonObject {
            put("case", label)
            put("fixture", file.paperId)
            put("model", model.model)
            put("mode", sample.length.name)
            put("context", sample.route)
            put("basis", "synthetic_context_budget_estimate")
            put("estimatedInput", charges.sumOf { it.prompt })
            put("estimatedOutput", charges.sumOf { it.reply })
            put("cachedInput", charges.sumOf { it.cached })
            put("cacheWrites", charges.sumOf { it.written })
            put("budgetClipped", sample.clipped)
            put("contextBeforeClip", sample.contextBeforeClip)
            put("contextAfterClip", sample.contextAfterClip)
            put("fullEstimatedInput", baseline?.prompt)
            put("fullEstimatedCny", baseline?.price)
            put("plannedAdditionalCalls", charges.size - 1)
            put("cancelledAttempts", charges.count { it.interrupted })
            put("cancelledOutputIncludingHolds", charges.filter { it.interrupted }.sumOf { it.reply })
            put("expectedPages", facts.keys.joinToString())
            put("includedPages", sample.sourceHits.joinToString())
            put("answerPages", answered.joinToString())
            put("evidenceComplete", complete)
            put("fixtureCnyPerMillion", if (cost == null) JsonNull else buildJsonObject {
                put("input", tariff.input)
                put("output", tariff.output)
                put("cacheRead", tariff.cache)
                put("cacheWrite", tariff.write)
            })
            put("estimatedCny", cost)
            put("eligibleDeltaCnyVsFull", saving)
            put("providerBilledCny", JsonNull)
            put("firstTokenMs", JsonNull)
            put("actualNetworkCalls", 0)
        }
        println("MEAN_COST_V1 $record")
        return saving
    }

    @Test fun fixedManuscriptComparesBothAnswerLengthsWithAndWithoutCache() {
        assertEquals(file.count, full.sources.size)
        assertTrue(retrieved.sources.size < file.count)
        assertTrue(ContextBudget.estimate(short) < ContextBudget.estimate(long))
        for (mode in listOf(LengthMode.SHORT, LengthMode.LONG)) {
            val original = sample(true, mode)
            val selected = sample(false, mode)
            assertEquals(original.answer, selected.answer)
            for (row in listOf(original, selected)) {
                assertFalse(row.clipped)
                assertEquals(facts.keys, row.sourceHits)
                assertEquals(facts.keys, row.answerHits)
            }
            assertTrue(selected.input < original.input)
            for (hit in listOf(0, 96)) {
                val write = if (hit == 0) 0 else 32
                val baseline = settle(original, hit = hit, write = write)
                val reduced = settle(selected, hit = hit, write = write)
                for (row in listOf(baseline, reduced)) {
                    val expected = ((row.prompt - hit - write) * 2.0 + hit * 0.5 + write * 2.5 + row.reply * 8.0) / 1_000_000
                    assertEquals(expected, requireNotNull(row.price), 1e-12)
                }
                val label = if (hit == 0) "uncached" else "cache-read-write"
                report(label, original, listOf(baseline))
                assertTrue(requireNotNull(report(label, selected, listOf(reduced), baseline)) > 0.0)
            }
        }
    }

    @Test fun cheaperButIncompleteContextOrAnswerCannotClaimSavings() {
        val baseline = settle(sample(true, LengthMode.SHORT))
        val enough = sample(false, LengthMode.SHORT, budget = 1_024)
        assertTrue(enough.clipped && enough.contextBeforeClip > enough.contextAfterClip)
        assertEquals(facts.keys, enough.sourceHits)
        assertTrue(requireNotNull(report("clipped-complete", enough, listOf(settle(enough)), baseline)) > 0.0)
        val clipped = sample(false, LengthMode.SHORT, budget = 256)
        assertTrue(clipped.clipped && clipped.sourceHits.size < facts.size)
        val omission = sample(false, LengthMode.SHORT, answer = short.substringBefore('\n'))
        assertEquals(setOf(17), omission.answerHits)
        val misattributed = sample(false, LengthMode.SHORT, answer = short.replace(citation(89), citation(17)))
        assertEquals(setOf(17), misattributed.answerHits)
        for ((label, row) in listOf("clipped" to clipped, "omission" to omission, "wrong-page" to misattributed)) {
            val cost = settle(row)
            assertTrue(requireNotNull(cost.price) < requireNotNull(baseline.price))
            assertNull(report(label, row, listOf(cost), baseline))
        }
    }

    @Test fun interruptedUsageIsRetainedAndRetriesIncludeTheFirstAttempt() {
        val selected = sample(false, LengthMode.LONG)
        val baseline = settle(sample(true, LengthMode.LONG))
        val partial = settle(selected, interrupted = true)
        val missing = settle(selected, interrupted = true, noUsage = true)
        val retry = settle(selected, attempt = 2)
        assertTrue(partial.estimated && partial.interrupted && partial.reply in 1L until retry.reply)
        assertTrue(missing.estimated && missing.interrupted && missing.reply == missing.reservedOutput)
        assertTrue(requireNotNull(missing.price) > requireNotNull(partial.price))
        assertNull(report("cancelled-with-usage", selected, listOf(partial), baseline))
        assertNull(report("cancelled-retain-reservation", selected, listOf(missing), baseline))
        assertEquals(requireNotNull(baseline.price) - requireNotNull(partial.price) - requireNotNull(retry.price),
            requireNotNull(report("cancelled-then-retry", selected, listOf(partial, retry), baseline)), 1e-12)
        assertThrows(MeanFailure::class.java) { Limits(request = retry.price).check(listOf(partial), retry) }
        val unknown = settle(selected, price = null, interrupted = true)
        assertNull(unknown.price)
        assertNull(report("unknown-tariff", selected, listOf(unknown, retry), baseline))
        assertThrows(MeanFailure::class.java) { Limits(request = 1.0).check(listOf(unknown), retry) }
    }
}

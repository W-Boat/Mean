package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.data.model.CustomBody
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.ReasoningEffort
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeanEngineTest {
    private val ask = MeanRequest("a", "怎么修改这一段？")
    private val config = AgentModelClient.ModelConfig(baseUrl = "https://api.openai.com/v1", apiKey = "",
        model = "test", systemPrompt = "", maxOutputTokens = 1024, hostedWebSearchEnabled = true,
        customBody = listOf(CustomBody("tools", JsonPrimitive("forbidden"))), extraBodyJson = "{\"tools\":[]}")
    private val row = Charge(date = "2025-01-01", requestId = "r", documentId = "d", model = "m",
        lane = Lane.PRIMARY, prompt = 100, reply = 200, price = 1.0)

    private fun blocked(block: () -> Unit) {
        assertTrue(runCatching(block).exceptionOrNull() is MeanFailure)
    }

    @Test fun onlyExplicitForegroundRequestsCanEverOfferTools() {
        for (confirmed in listOf(true, false)) for (auto in listOf(true, false)) for (timed in listOf(true, false)) {
            val request = ask.copy(automatic = auto, scheduled = timed, toolsConfirmed = confirmed,
                deep = true, scheduledSearch = "  原样检索  ")
            assertEquals(confirmed && !auto && !timed, request.mayUseTools)
            assertEquals(if (timed) "原样检索" else null, request.fixedSearch)
        }
        assertTrue(EngineOptions(searchDepth = 0).toolNames().isEmpty())
        assertTrue(EngineOptions(permissions = emptySet()).toolNames().isEmpty())
        assertFalse("terminal_job" in EngineOptions(permissions = PermissionGroup.entries.toSet()).toolNames())
        assertFalse("terminal_daemon" in EngineOptions(permissions = PermissionGroup.entries.toSet()).toolNames())
    }

    @Test fun cancelledApprovalNeverTransfersToAnotherCall() {
        val controller = AgentRunController().apply { cancel() }
        assertTrue(runCatching { ToolApprovals.request(controller, PendingTool("a", "{}", "m")) }.isFailure)
        assertTrue(ToolApprovals.pending.value.isEmpty())
        val one = PendingTool("a", "{}", "m")
        val two = PendingTool("a", "{}", "m")
        assertTrue(one.decision.complete(false))
        assertFalse(one.decision.complete(true))
        assertFalse(two.decision.isDone)
    }

    @Test fun readOnlyWireClearsBodyOverridesAndKeepsOnlyTrustedCeiling() {
        val request = ProviderRequest(config, emptyList(), purpose = ProviderRequestPurpose.REPLY_REWRITE)
        assertTrue(request.effectiveConfig.customBody.isEmpty())
        assertTrue(request.effectiveConfig.extraBodyJson.isEmpty())
        assertFalse(request.effectiveConfig.hostedWebSearchEnabled)
        val limited = request.copy(outputLimit = 4096).effectiveConfig
        assertEquals(listOf(CustomBody("max_completion_tokens", JsonPrimitive(1024))), limited.customBody)
        val responses = request.copy(config = config.copy(openAiEndpointMode = OpenAiEndpointMode.RESPONSES), outputLimit = 96)
        assertEquals(listOf(CustomBody("max_output_tokens", JsonPrimitive(96))), responses.effectiveConfig.customBody)
        assertEquals(config, ProviderRequest(config, emptyList()).effectiveConfig)
    }

    @Test fun outputAndReasoningRespectProviderConstraints() {
        val forced = config.copy(reasoningCapabilities = ModelReasoningCapabilities(mandatory = true), contextWindow = 1024)
        val brief = restrictConfig(forced, EngineOptions(), brief = true, detailed = false)
        assertEquals(ReasoningEffort.DEFAULT, brief.reasoningEffort)
        assertEquals(512, brief.knownMaxOutputTokens)
        assertFalse(brief.usesHostedWebSearch)
        assertFalse(brief.autoCompactionEnabled)
        assertFalse(brief.terminalTools)
        assertTrue(brief.customBody.isEmpty())
    }

    @Test fun lengthsAreIndependentPersistedAndRestrictedByRealWindow() {
        val lengths = OutputLengths(OutputLength(LengthMode.SHORT), OutputLength(LengthMode.CUSTOM, 9000))
        val options = EngineOptions(lengths = lengths)
        val model = config.copy(contextWindow = 32768, maxOutputTokens = 12000)
        assertEquals(512, restrictConfig(model, options, brief = false, detailed = false).maxOutputTokens)
        assertEquals(512, restrictConfig(model, options, brief = true, detailed = false).maxOutputTokens)
        assertEquals(9000, restrictConfig(model, options, brief = false, detailed = true).maxOutputTokens)
        assertEquals(1024, restrictConfig(config, options, brief = false, detailed = true).maxOutputTokens)
        assertEquals(2048, OutputLength(LengthMode.MEDIUM).limit)
        assertEquals(6144, OutputLength(LengthMode.LONG).limit)
        assertEquals(options, engineJson.decodeFromString<EngineOptions>(engineJson.encodeToString(options)))
        val defaults = engineJson.decodeFromString<EngineOptions>("{}")
        assertEquals(OutputLengths(), defaults.lengths)
        assertEquals(3072, restrictConfig(model, defaults, false, false).maxOutputTokens)
        assertTrue(runCatching { OutputLength(LengthMode.CUSTOM, 0) }.isFailure)
        assertTrue(runCatching { OutputLength(LengthMode.CUSTOM, 131073) }.isFailure)
    }

    @Test fun ceilingIsTranslatedAtEachProtocolBoundary() {
        fun wire(model: AgentModelClient.ModelConfig) = ProviderRequest(model, emptyList(),
            purpose = ProviderRequestPurpose.REPLY_REWRITE, outputLimit = 256).effectiveConfig
        val messages = wire(config.copy(providerType = ProviderTypes.ANTHROPIC))
        assertEquals(listOf(CustomBody("max_tokens", JsonPrimitive(256))), messages.customBody)
        val gemini = config.copy(providerType = ProviderTypes.GEMINI)
        assertEquals("generation_config", wire(gemini.copy(geminiEndpointMode = GeminiEndpointMode.AI_STUDIO)).customBody.single().key)
        for (mode in listOf(GeminiEndpointMode.GENERATE_CONTENT, GeminiEndpointMode.VERTEX_AI)) {
            val cap = wire(gemini.copy(geminiEndpointMode = mode)).customBody.single()
            assertEquals("generationConfig", cap.key)
            assertEquals("{\"maxOutputTokens\":256}", cap.value.toString())
        }
        val subscription = wire(config.copy(authMode = ProviderAuthModes.OPENAI_CHATGPT))
        assertTrue(subscription.customBody.isEmpty())
        assertEquals(256, subscription.maxOutputTokens)
    }

    @Test fun roleRoutingNeverSilentlyReplacesADisabledModel() {
        val options = EngineOptions(routes = mapOf(Lane.PRIMARY to "p", Lane.TIMED to "t"))
        val catalog = ModelCatalog(emptyList(), "fallback")
        assertEquals(Lane.WRITING, options.lane(ask.copy(question = "请润色"), false))
        assertEquals(Lane.AGENT, options.lane(ask.copy(toolsConfirmed = true), true))
        assertEquals(Lane.TIMED, options.lane(ask.copy(automatic = true, scheduled = true), true))
        assertEquals(Lane.AUTO, options.lane(ask.copy(automatic = true), true))
        assertEquals("p", catalog.idFor(options, Lane.RESEARCH))
        assertEquals("t", catalog.idFor(options, Lane.TIMED))
        blocked { catalog.config(catalog.idFor(options, Lane.TIMED)) }
    }

    @Test fun invalidEndpointDoesNotDiscloseSecrets() {
        val connection = PrivateModel(url = "http://example.org/v1", name = "demo", secret = "key-value", wire = Wire.CHAT)
        blocked { connection.provider() }
        blocked { connection.copy(url = "https://example.org?key=value").provider() }
        blocked { connection.copy(url = "https://user:password@example.org/").provider() }
        assertFalse(connection.toString().contains(connection.secret))
        val options = EngineOptions(privateModels = listOf(connection), routes = mapOf(Lane.AUTO to connection.id))
        assertEquals(options, engineJson.decodeFromString<EngineOptions>(engineJson.encodeToString(options)))
        assertFalse(engineJson.encodeToString(options.removeModel(connection.id)).contains(connection.secret))
    }

    @Test fun clipsDeduplicatesAndPreservesUnicode() {
        val long = "✎🙂".repeat(5000)
        val result = ContextBudget.select(listOf(long, long, "关联人物", ""), 400)
        assertTrue(result.reduced)
        assertEquals(2, result.items.size)
        assertTrue(result.items.sumOf { ContextBudget.estimate(it) } <= 400)
        assertFalse(result.items.first().last().isHighSurrogate())
        assertEquals("关联人物", result.items.last())
        assertTrue(ContextBudget.select(listOf(long), 0).items.isEmpty())
    }

    @Test fun reservationsCountAgainstRequestAndConcurrentRuns() {
        Limits(daily = 2.0).check(listOf(row), row)
        blocked { Limits(daily = 1.9).check(listOf(row), row.copy(requestId = "other")) }
        blocked { Limits(request = 1.9).check(listOf(row), row.copy(lane = Lane.RESEARCH)) }
        blocked { Limits(dayTokens = 599).check(listOf(row), row) }
        Limits(request = 1.0).check(listOf(row), row.copy(requestId = "other"))
        Limits(daily = 1.0).check(listOf(row), row.copy(date = "2025-01-02"))
        blocked { Limits(monthly = 1.0).check(listOf(row), row.copy(date = "2025-01-02")) }
        Limits(monthly = 1.0).check(listOf(row), row.copy(date = "2025-02-02"))
        Limits(autoDaily = 0.0).check(emptyList(), row)
        blocked { Limits(autoDaily = 0.0).check(emptyList(), row.copy(lane = Lane.AUTO)) }
        blocked { Limits(autoDaily = 0.0).check(emptyList(), row.copy(lane = Lane.TIMED)) }
        blocked { Limits(researchDaily = 0.0).check(emptyList(), row.copy(research = true)) }
        blocked { Limits(scheduledDaily = 0.0).check(emptyList(), row.copy(lane = Lane.TIMED)) }
    }

    @Test fun noUsageAndUnknownPriceAreNeverFree() {
        val missing = row.settle(null, null, 8)
        assertNull(missing.price)
        assertEquals(200L, missing.reply)
        assertTrue(missing.estimated)
        assertFalse(missing.provisional)
        blocked { Limits(request = 100.0).check(emptyList(), missing) }
        blocked { Limits(monthly = 100.0).check(listOf(missing), row) }
        val known = missing.repriceIfUnknown(mapOf("m" to Price(1.0, 2.0)))
        assertEquals(0.0005, requireNotNull(known.price), 1e-10)
        assertEquals(known, known.repriceIfUnknown(mapOf("m" to Price(44.0, 66.0))))
    }

    @Test fun cachedInputAndThinkingAreSubsetsOfMeasuredUsage() {
        val usage = AgentTokenUsage(inputTokens = 100, outputTokens = 20, cachedTokens = 40, reasoningTokens = 10)
        val actual = row.settle(usage, Price(input = 2.0, output = 4.0, cache = 0.5), 8)
        assertEquals(0.00022, requireNotNull(actual.price), 1e-10)
        assertFalse(actual.estimated)
        assertEquals(40L, actual.cached)
        assertEquals(120L, actual.prompt + actual.reply)
        val reply = ReplyWriter {}
        reply.text(false, "快答")
        reply.account(actual, 100)
        reply.text(true, "补充")
        reply.account(row.settle(null, null, 12), null)
        reply.finish("停止")
        assertEquals("快答", reply.snapshot.quick)
        assertEquals("补充", reply.snapshot.detail)
        assertNull(reply.snapshot.cost)
        assertTrue(reply.snapshot.done && reply.snapshot.estimated)
        assertEquals(200L, reply.snapshot.inputTokens)
    }

    @Test fun messagesReportsUncachedInputSeparately() {
        val usage = AgentTokenUsage(inputTokens = 5, cachedTokens = 50, cacheWriteTokens = 10, outputTokens = 20)
        val price = Price(1.0, 2.0, 0.1, 1.25)
        val actual = row.settle(usage, price, 8, EndpointKind.ANTHROPIC_MESSAGES)
        assertEquals(65L, actual.prompt)
        assertEquals(0.0000625, requireNotNull(actual.price), 1e-10)
        assertTrue(price.reserve(65, 20) >= requireNotNull(actual.price))
    }
}

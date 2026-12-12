package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.agent.model.AgentMessage
import io.github.mangi.eta.agent.model.AgentUserContentPart
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeanVisionTest {
    private val config = AgentModelClient.ModelConfig(baseUrl = "https://example.org/v1", apiKey = "",
        model = "vision", systemPrompt = "", supportsImageInput = true)
    private val photo = AgentModelClient.ModelImage("data:image/jpeg;base64,/9j/", "image/jpeg", 3, 800, 600)
    private val request = MeanRequest("photo", "翻译图片", images = listOf(photo), imageConsent = { true })

    private fun payload(intent: MeanRequest = request) = ProviderRequest(config,
        listOf(AgentMessage.user(intent.question, intent.images, isRunStart = true)),
        purpose = ProviderRequestPurpose.REPLY_REWRITE)

    private fun rejected(action: () -> Unit): String {
        val error = runCatching(action).exceptionOrNull()
        assertTrue(error is MeanFailure)
        return (error as MeanFailure).hint
    }

    @Test fun selectedImagesUseThePrimaryModelEvenWhenWritingOrResearching() {
        val options = EngineOptions(forceResearch = true, routes = mapOf(
            Lane.PRIMARY to "chosen", Lane.RESEARCH to "other", Lane.WRITING to "writer"))
        val catalog = ModelCatalog(emptyList(), "fallback")
        for (deep in listOf(false, true)) {
            val lane = options.lane(request.copy(deep = deep), detailed = deep)
            assertEquals(Lane.PRIMARY, lane)
            assertEquals("chosen", catalog.idFor(options, lane))
            request.checkImagePayload(payload(), lane)
        }
        val textOnly = request.copy(images = emptyList())
        assertEquals(Lane.WRITING, options.lane(textOnly, false))
        assertEquals(Lane.RESEARCH, options.lane(textOnly, true))
    }

    @Test fun anImageNeverEnablesToolsOrBackgroundTransfer() {
        for (blocked in listOf(request.copy(automatic = true), request.copy(scheduled = true),
            request.copy(fromDesktop = true), request.copy(toolsConfirmed = true))) {
            assertFalse(blocked.mayUseTools)
            rejected { blocked.checkImagePayload(payload(), Lane.PRIMARY) }
        }
        rejected { request.checkImagePayload(payload(), Lane.AGENT) }
        rejected { request.checkImagePayload(payload().copy(purpose = ProviderRequestPurpose.CHAT), Lane.PRIMARY) }
        rejected { request.checkImagePayload(payload().copy(toolResultImages = mapOf("tool" to listOf(photo))), Lane.PRIMARY) }
        rejected { MeanRequest("missing", "看图", images = listOf(photo)).requireImageConsent() }
    }

    @Test fun consentIsRecheckedAndBoundToTheExactPictures() {
        var allowed = true
        val selected = request.copy(imageConsent = { allowed })
        selected.checkImagePayload(payload(), Lane.PRIMARY)
        allowed = false
        rejected { selected.checkImagePayload(payload(), Lane.PRIMARY) }
        val other = photo.copy(reference = "data:image/jpeg;base64,/9j+")
        rejected { request.checkImagePayload(payload(request.copy(images = listOf(other))), Lane.PRIMARY) }
        rejected { request.copy(images = emptyList()).checkImagePayload(payload(), Lane.PRIMARY) }
        rejected { request.copy(images = List(5) { photo }).validateVision(config) }
        rejected { request.copy(images = listOf(photo.copy(width = 1601))).validateVision(config) }
        rejected { request.copy(images = listOf(photo.copy(reference = "https://example.org/a.jpg"))).validateVision(config) }
    }

    @Test fun textOnlyModelsOfferOcrWithoutSendingAnyImages() {
        val text = config.copy(supportsImageInput = false)
        val hint = rejected { request.validateVision(text) }
        assertTrue(hint.contains("仅 OCR"))
        assertFalse(hint.contains(photo.reference))
        assertFalse(request.toString().contains(photo.reference))
        val ocr = request.copy(images = emptyList(), imageConsent = { error("OCR never needs visual consent") })
        ocr.checkImagePayload(payload(ocr).copy(config = text), Lane.WRITING)
    }

    @Test fun multipartImagesAreCountedOnceWithoutBillingTheEncodedText() {
        val four = request.copy(images = List(4) { photo.copy(width = 1600, height = 1600) })
        val wire = payload(four)
        four.checkImagePayload(wire, Lane.PRIMARY)
        val input = wire.messages.single() as AgentMessage.User
        assertEquals(request.question, input.plainText())
        assertEquals(four.images.map { it.reference }, input.parts.filterIsInstance<AgentUserContentPart.Image>().map { it.reference })
        val text = ContextBudget.estimate(payload(request.copy(images = emptyList())))
        val visual = ContextBudget.estimate(wire, four.images)
        assertEquals(visual, ContextBudget.estimate(wire))
        assertEquals(ContextBudget.imageTokens(four.images).toLong(), visual - text)
        assertTrue(visual > text + 4L * ContextBudget.imageTokens(request.images))
        val price = Price(1.0, 2.0)
        val cost = price.reserve(visual, 512)
        val charge = Charge(requestId = four.id, documentId = "paper", model = "chosen", lane = Lane.PRIMARY,
            prompt = visual, reply = 512, price = cost)
        rejected { Limits(request = price.reserve(text, 512)).check(emptyList(), charge) }
        rejected { Limits(dayTokens = text + 512).check(emptyList(), charge) }
    }
}

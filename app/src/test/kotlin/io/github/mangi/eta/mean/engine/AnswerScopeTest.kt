package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.files.Attachment
import io.github.mangi.eta.mean.files.AttachmentIndex
import io.github.mangi.eta.mean.files.AttachmentState
import io.github.mangi.eta.mean.files.Passage
import io.github.mangi.eta.mean.mind.MindAction
import io.github.mangi.eta.mean.mind.MindDecision
import io.github.mangi.eta.mean.mind.MindIntent
import io.github.mangi.eta.mean.shell.Call
import io.github.mangi.eta.mean.shell.answerParagraphs
import io.github.mangi.eta.mean.shell.changedSpan
import io.github.mangi.eta.mean.shell.localApproval
import io.github.mangi.eta.mean.shell.presentAnswer
import io.github.mangi.eta.mean.shell.questionTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerScopeTest {
    @Test fun actualSearchResultsExcludeLinksFromOtherToolsAndCredentials() {
        val search = """{"ok":true,"tool":"web_search","results":[{"url":"https://example.org/a"},
            {"url":"file:///tmp/hidden"},{"url":"https://example.org/b?token=secret"},
            {"url":"https://example.org/a"},{"url":"https://user:pass@example.org/path"}]}"""
        assertEquals(listOf("https://example.org/a"), evidenceLinks("web_search", search))
        assertTrue(evidenceLinks("fetch_url", search).isEmpty())
        assertTrue(evidenceLinks("read_file", search).isEmpty())
        assertTrue(evidenceLinks("web_search", search.replace("true", "false")).isEmpty())
        assertEquals(listOf("https://example.org/article"), evidenceLinks("fetch_url",
            """{"ok":true,"tool":"fetch_url","final_url":"https://example.org/article"}"""))
    }

    @Test fun replacementComparisonKeepsCompleteEmojiAndCombiningMarks() {
        assertEquals(1..2, changedSpan("字🌙句", "字🌿句"))
        assertEquals(0..1, changedSpan("e\u0301", "e\u0300"))
        assertEquals(1..1, changedSpan("甲乙甲", "甲甲"))
        assertTrue(changedSpan("一样", "一样").isEmpty())
        assertTrue(changedSpan("", "新句").isEmpty())
    }

    @Test fun reducedContextOnlyAttributesEvidenceWithVisibleBody() {
        val file = Attachment("ac3b6547-0c4", "p", "材料", selected = true, state = AttachmentState.READY)
        val evidence = AttachmentIndex.compose(listOf(AttachmentIndex.rank(file, listOf(
            Passage("第一页", "引文 [来源 ac3b6547-0c4:2]"), Passage("第二页", "没有提交的片段")
        ), "")), 5000)
        assertEquals(2, evidence.sources.size)
        val body = "只读资料\n${evidence.content}"
        val clipped = ContextBudget.Selection(listOf(body.substringBeforeLast("\"原文\":")), true)
        assertEquals(evidence.sources.take(1), ContextBudget.includedSources(body, clipped, evidence.sources))
        val firstHeader = ContextBudget.Selection(listOf(body.substringBefore("\"原文\":")), true)
        assertTrue(ContextBudget.includedSources(body, firstHeader, evidence.sources).isEmpty())
        assertEquals(evidence.sources, ContextBudget.includedSources(body, ContextBudget.select(listOf(body), 8000), evidence.sources))
    }

    @Test fun referenceAuthorizationsAreCheckedAgainAndCannotOfferTools() {
        var approved = true
        val request = MeanRequest("request", "question", toolsConfirmed = true,
            referenceSources = listOf("[来源 ac3b6547-0c4:1]"), referenceConsent = { approved })
        assertFalse(request.mayUseTools)
        request.requireReferenceConsent()
        assertThrows(MeanFailure::class.java) { request.copy(automatic = true).requireReferenceConsent() }
        assertThrows(MeanFailure::class.java) { request.copy(fromDesktop = true).requireReferenceConsent() }
        assertThrows(MeanFailure::class.java) { request.copy(scheduled = true).requireReferenceConsent() }
        assertThrows(MeanFailure::class.java) { request.copy(referenceConsent = null).requireReferenceConsent() }
        approved = false
        assertThrows(MeanFailure::class.java) { request.requireReferenceConsent() }
    }

    @Test fun cancelledStreamCannotBeReopenedByLateEvents() {
        val seen = mutableListOf<MeanReply>()
        val stream = ReplyWriter { seen += it }
        stream.references(listOf("甲"))
        stream.text(false, "保留已有回答")
        stream.references(listOf("甲", "乙"))
        stream.finish("已停止")
        val count = seen.size
        stream.text(false, "过期的文本")
        stream.event("迟到的回调")
        stream.references(listOf("未发送"))
        stream.finish(null)
        assertEquals(count, seen.size)
        assertEquals("已停止", stream.snapshot.error)
        assertEquals("保留已有回答", stream.snapshot.quick)
        assertEquals(listOf("甲", "乙"), stream.snapshot.referenceSources)
    }

    @Test fun explicitQuoteOverridesThreadAndStoppedRepliesDoNotBecomeParents() {
        val reply = Reply(text = "灯还亮着。", id = "old")
        val quote = Reply(id = "passage", waiting = true)
        assertEquals("old", questionTarget(null, reply, true))
        assertEquals("passage", questionTarget(quote, reply, true))
        assertEquals("", questionTarget(null, reply, false))
        for (other in listOf(reply.copy(chat = true), reply.copy(stale = true), reply.copy(error = "已停止"),
            reply.copy(model = "本机"), reply.copy(waiting = true), reply.copy(suggestion = true))) {
            assertEquals("", questionTarget(null, other, true))
        }
        assertEquals(listOf("甲", "  乙。"), answerParagraphs("甲\r\n\n  乙。\n"))
    }

    @Test fun localMutationHasSpecificConfirmationAndIsNeverInferredFromQuote() {
        val command = MindDecision(MindAction.ANSWER, MindIntent.REMEMBER, true, "", "", subject = "记住一段话",
            approvedInstruction = true)
        val call = Call(Paper(book = "河流"), command, "记住一段话", submitted = true)
        assertFalse(call.copy(decision = command.copy(approvedInstruction = false)).directCommand)
        assertFalse(call.copy(submitted = false).directCommand)
        assertTrue(call.directCommand)
        assertTrue(requireNotNull(call.localApproval()).second.contains("河流"))
        assertFalse(call.copy(start = 0, end = 5).directCommand)
        assertFalse(call.copy(parentId = "other").directCommand)
        assertFalse(call.copy(chat = true).directCommand)
        assertTrue(requireNotNull(call.copy(decision = command.copy(intent = MindIntent.FORGET,
            subject = "这段不要记")).localApproval()).first.contains("暂停"))
        assertTrue(requireNotNull(call.copy(decision = command.copy(intent = MindIntent.CHAPTER)).localApproval()).first.contains("新建"))
        assertNull(call.copy(decision = command.copy(intent = MindIntent.DISCUSS)).localApproval())
    }

    @Test fun modelCardWithHiddenDirectionControlNeverGetsActions() {
        val response = "```mean\n{\"v\":1,\"kind\":\"choices\",\"title\":\"备选\",\"rows\":[[\"甲\\u202E乙\"]]}\n```"
        assertNull(presentAnswer(response).card)
    }

    @Test fun configuredPanelShowsActualModelWithoutLeakingCredential() {
        val model = PrivateModel(name = "编辑", url = "https://example.invalid/v1", secret = "dummy-credential", wire = Wire.CHAT)
        val options = EngineOptions(privateModels = listOf(model), routes = mapOf(Lane.PRIMARY to model.id))
        val data = ModelPanelData(options, ModelCatalog(listOf(model.provider()), null), emptyList())
        assertEquals(model.name, data.catalog.find(data.catalog.idFor(options, Lane.PRIMARY))?.second?.modelId)
        assertFalse(data.toString().contains(model.secret))
        assertNull(data.catalog.find("missing"))
    }
}

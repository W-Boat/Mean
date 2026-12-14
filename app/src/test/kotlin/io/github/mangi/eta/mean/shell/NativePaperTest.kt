package io.github.mangi.eta.mean.shell

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.editor.EditorEdit
import io.github.mangi.eta.mean.mind.MindAction
import io.github.mangi.eta.mean.mind.MindIntent
import io.github.mangi.eta.mean.mind.MindDecision
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class NativePaperTest {
    @Test fun controlsAndSecondPenUseTheSamePaperPalette() {
        val white = inks(1, false)
        assertEquals(Color.White, white.paper)
        assertEquals(Color(0xff252527), white.ink)
        assertEquals(Color(0xff234eab), white.blue)
        assertEquals(Color(0xff234691), white.partner)
        for (theme in 0..7) for (night in listOf(true, false)) {
            val palette = inks(theme, night)
            assertEquals(palette.blue, palette.accent)
            assertEquals(palette.paper, palette.inverse)
            assertNotEquals(palette.partner, palette.accent)
        }
        assertEquals(38, leafPaths.size)
        leafPaths.forEach { (key, path) ->
            assertTrue(key, androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toNodes().isNotEmpty())
        }
    }

    @Test fun temporaryAuthorizationsAndChoiceIndicesNeverBecomeDefaults() {
        val options = PaperOptions()
        val scoped = ReferenceScope(options.copy(fullPaper = true)).applyTo(options)
        assertTrue(scoped.fullPaper)
        assertFalse(readPaperOptions(deskJson.encodeToString(scoped)).fullPaper)
        assertEquals(-1, Json.decodeFromString<Reply>(Json.encodeToString(Reply(inkChoice = 2))).inkChoice)
        assertTrue(options.haptic && options.breathing && options.motion)
        assertEquals(1, options.speed)
        assertEquals(3, options.pauseSeconds)
    }

    @Test fun oldDataHasNativeDefaultsAndNoAutomaticNetworkConsent() {
        val prefs = readPaperOptions("{}")
        assertEquals(1, prefs.theme)
        assertTrue(prefs.serif)
        assertTrue(prefs.markdownPairs && prefs.paperHeader)
        assertFalse(prefs.webPanel)
        assertFalse(prefs.automaticSend)
        assertTrue(Json.decodeFromString<PaperOptions>("""{"webPanel":true}""").webPanel)
        assertFalse(readPaperOptions(null).paperHeader)
        assertFalse(readPaperOptions(deskJson.encodeToString(PaperOptions())).paperHeader)
        val hidden = readPaperOptions("""{"webPanel":true, "paperHeader":false,"retainInstructions":true}""")
        assertTrue(hidden.webPanel)
        assertFalse(hidden.paperHeader)
        assertTrue(readPaperOptions("""{"paperHeader":true}""").paperHeader)
        assertTrue(runCatching { readPaperOptions("not JSON") }.isFailure)
        assertEquals("", Paper(text = "\n# 屋檐下的雨\n他没有回头。", title = "屋檐下的雨").headerTitle())
        assertEquals("一封信", Paper(text = "明天见。", title = "一封信").headerTitle())
        val old = Json.decodeFromString<Reply>("""{"text":"从前的回答"}""")
        assertFalse(old.folded)
        assertTrue(old.replyingTo.isEmpty())
    }

    @Test fun theHandleFollowsTheFingerIncludingTheKeyboardStrip() {
        for (strip in listOf(0.dp, 48.dp)) {
            val stops = PaperStops(510.dp, strip)
            assertEquals(48.dp + strip, stops.height(0f))
            assertEquals(121.dp, stops.height(.16f))
            assertEquals(183.6f, stops.height(.34f).value, .001f)
            assertEquals(285.6f, stops.height(.56f).value, .001f)
            assertEquals(486.dp, stops.height(.94f))
            for (position in listOf(0f, .06f, .16f, .27f, .34f, .47f, .56f, .83f, .94f)) {
                assertEquals(position, stops.level(stops.height(position)), .0001f)
            }
            assertEquals(0f, stops.nearest((-20).dp), 0f)
            assertEquals(.94f, stops.nearest(600.dp), 0f)
        }
        for (small in listOf(0, 40, 96, 144, 196, 256)) {
            val stops = PaperStops(small.dp)
            val heights = (0..94).map { stops.height(it / 100f).value }
            assertTrue(heights.all { it.isFinite() && it in 0f..small.toFloat() })
            assertTrue(heights.zipWithNext().all { (a, b) -> a <= b })
        }
    }

    @Test fun theReadingCardIsIndependentAndCollapsesOnlyAfterLastRemoval() {
        val route = CardRoute()
        assertEquals(PaperCard.ANSWER, route.current)
        assertEquals(listOf(0, 1, 2), route.cards.map { it.code })
        val reading = route.select(PaperCard.READING).files(false)
        assertEquals(listOf(0, 1, 2, 3), reading.cards.map { it.code })
        assertEquals(PaperCard.READING, reading.current)
        assertEquals(4, reading.select(PaperCard.CONTEXT).cards.size)
        val removed = reading.files(true).files(false)
        assertEquals(PaperCard.CONTEXT, removed.current)
        assertEquals(3, removed.cards.size)
        for (card in route.cards) assertEquals(route.select(card), route.select(card).files(true).files(false))
        for (page in 0..3) assertEquals(cardDistance(page, 1, .5f), cardDistance(page, 2, -.5f), .0001f)
    }

    @Test fun draggingPastAStopAndReversingUsesNetTravel() {
        val stops = PaperStops(764.dp, 48.dp)
        assertEquals(.16f, stops.release(0f, 42.dp, 0f), 0f)
        assertEquals(.34f, stops.release(.16f, 65.dp, 0f), 0f)
        assertEquals(.94f, stops.release(.56f, 16.dp, -920f), 0f)
        assertEquals(.56f, stops.release(.94f, (-60).dp, 160f), 0f)
        assertEquals(.34f, stops.release(.56f, (-90).dp, 20f), 0f)
        assertEquals(0f, stops.release(.56f, (-330).dp, 20f), 0f)
        assertEquals(.56f, stops.release(.56f, 2.dp, -900f), 0f)
    }

    @Test fun anInstructionIsOnlyAnEditorProjectionIncludingDuringComposition() {
        val doc = Paper(text = "甲乙", selection = 1, title = "短文")
        val waiting = PromptLine(1, "@", doc)
        val typed = EditorEdit("甲接一句乙", 4, 1, 0, 3, composing = true, pasted = false)
        val line = requireNotNull(waiting.editWithin(typed))
        assertEquals(typed.text, line.project(doc).text)
        assertEquals(typed.selection, line.project(doc).selection)
        assertEquals("甲乙", doc.text)
        assertFalse(deskJson.encodeToString(doc).contains("接一句"))
        assertEquals("甲乙", line.project(doc.copy(id = "another")).text)
        assertNull(line.editWithin(typed.copy(start = 0)))
        assertNull(line.editWithin(typed.copy(text = "丙接一句乙", count = 0)))
    }

    @Test fun aPredictedIntentNeverGrantsPermissionToSchedule() {
        val paper = Paper(text = "明天早上八点提醒我去拿快递。")
        val decision = MindDecision(MindAction.ANSWER, MindIntent.SCHEDULE, true, "", "", paperId = paper.id, approvedInstruction = true)
        val call = Call(paper, decision, paper.text, submitted = true)
        assertTrue(call.directCommand)
        for (request in listOf(call.copy(submitted = false), call.copy(chat = true), call.copy(start = 0),
            call.copy(instruction = "讨论"), call.copy(parentId = "reply"), call.copy(decision = decision.copy(explicit = false)),
            call.copy(decision = decision.copy(approvedInstruction = false)))) {
            assertFalse(request.directCommand)
        }
    }

    @Test fun aQuestionCanOverrideSourcesButNeverPrivacyOrConsent() {
        val defaults = PaperOptions(quiet = true, contextLocal = false, contextBook = false)
        val scope = ReferenceScope(PaperOptions(contextHistory = false, automaticSend = true))
        assertEquals(defaults.copy(contextLocal = true, contextBook = true, contextHistory = false), scope.applyTo(defaults))
    }

    @Test fun restoringAnInterruptedAnswerNeverReplaysItOrDropsTheAcceptedText() {
        val interrupted = Reply(anchor = 2, text = "只到这里", streaming = true, sequence = 3)
        val accepted = Reply(anchor = 0, text = "月光", accepted = true)
        val paper = Paper(text = "月光", selection = 2, revision = 12, replies = listOf(accepted, interrupted))
        val result = paper.stoppedOnLoad()
        assertEquals(paper.copy(replies = result.replies), result)
        assertEquals(accepted, result.replies.first())
        assertFalse(result.replies.last().streaming)
        assertTrue(result.replies.last().error.isNotEmpty())
        assertEquals(interrupted.text, result.replies.last().text)
        assertSame(result, result.stoppedOnLoad())
    }

    @Test fun aPendingQuestionKeepsFullSourceIdentityIncludingVisionPermission() {
        val item = SelectedSource("abcdef123456-A", 2, "digest", false)
        val set = setOf(item)
        val call = Call(Paper(), MindDecision(MindAction.ANSWER, MindIntent.DISCUSS, true, "", ""),
            "这一段写了什么？", references = set).copy(fromComposer = true, once = false)
        assertEquals(set, call.references)
        assertNotEquals(emptySet<SelectedSource>(), call.references)
        for (changed in listOf(item.copy(id = "abcdef123456-B"), item.copy(vision = true),
            item.copy(version = 3), item.copy(fingerprint = "changed"))) assertNotEquals(setOf(changed), call.references)
    }

    @Test fun typingFoldsTheAnswerWithoutAcceptingItOrLosingLateText() {
        val answer = Reply(text = "慢", streaming = true)
        val chat = Reply(chat = true)
        val doc = Paper(text = "没写完", replies = listOf(answer, chat))
        val latest = doc.retireInline().receive(doc.id, answer.id, 1) { it.copy(text = "慢慢来", streaming = false) }
        assertEquals(doc.text, latest.text)
        assertEquals(answer.copy(folded = true, text = "慢慢来", streaming = false, sequence = 1), latest.replies.first())
        assertEquals(chat, latest.replies.last())
        assertSame(latest, latest.retireInline())
    }

    @Test fun replacingRequiresAnUnambiguousFinishedCandidateAndTheExactOriginal() {
        val doc = Paper(text = "又下雨了。")
        val item = Reply(question = "下雨", start = 1, end = 3, text = "改成细节。\r\n[替换原句]\r\n落了几滴雨")
        assertTrue(item.matchesOriginal(doc))
        assertEquals("落了几滴雨", item.editCandidate())
        assertFalse(item.matchesOriginal(doc.copy(text = "又下雪了。")))
        assertFalse(item.copy(start = -1).matchesOriginal(doc))
        assertFalse(item.copy(stale = true).matchesOriginal(doc))
        assertNull(item.copy(streaming = true).editCandidate())
        assertNull(item.copy(error = "中断").editCandidate())
        for (text in listOf("只讨论。", "解释 [替换原句]\n没有单独一行", "[替换原句]\n ",
            item.text + "\n[替换原句]\n另一个", "```\n${item.text}\n```")) {
            assertNull(item.copy(text = text).editCandidate())
        }
    }

    @Test fun undoRestoresOriginsAndKeepsTheLatestStream() {
        val a = Reply(anchor = 5, streaming = true)
        val before = Paper(text = "夏天到了。", selection = 2, replies = listOf(a),
            origins = listOf(Origin(1, 4, "source"))).indexed()
        val inserted = before.retireInline().insert(2, 2, "再见", "story")
        val now = inserted.receive(before.id, a.id, 7) { it.copy(text = "已经下雨了。", streaming = false) }
        val after = now.restoreInsertion(before, 2, 2)
        assertEquals(before.text, after.text)
        assertEquals(before.selection, after.selection)
        assertEquals(before.blocks, after.blocks)
        assertEquals(before.origins, after.origins)
        assertEquals(a.copy(text = "已经下雨了。", sequence = 7, streaming = false), after.replies.single())
        val edited = now.insert(0, 0, "后来")
        assertSame(edited, edited.restoreInsertion(before, 2, 2))
    }
}

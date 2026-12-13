package io.github.mangi.eta.mean.shell

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class NativePaperTest {
    @Test fun controlsStayMonochromeWhenThePaperAndSecondPenChange() {
        for (theme in 0..7) for (night in listOf(true, false)) {
            val palette = inks(theme, night)
            assertEquals(if (palette.dark) Color.White else Color.Black, palette.accent)
            assertNotEquals(palette.partner, palette.accent)
        }
    }

    @Test fun oldDataHasNativeDefaultsAndNoAutomaticNetworkConsent() {
        val prefs = Json.decodeFromString<PaperOptions>("{}")
        assertEquals(1, prefs.theme)
        assertTrue(prefs.serif)
        assertTrue(prefs.markdownPairs && prefs.paperHeader)
        assertFalse(prefs.webPanel)
        assertFalse(prefs.automaticSend)
        assertTrue(Json.decodeFromString<PaperOptions>("""{"webPanel":true}""").webPanel)
        val old = Json.decodeFromString<Reply>("""{"text":"从前的回答"}""")
        assertFalse(old.folded)
        assertTrue(old.replyingTo.isEmpty())
    }

    @Test fun theHandleFollowsTheFingerIncludingTheKeyboardStrip() {
        for (strip in listOf(0.dp, 48.dp)) {
            val stops = PaperStops(510.dp, strip)
            assertEquals(48.dp + strip, stops.height(0f))
            assertEquals(96.dp + strip, stops.height(.16f))
            assertTrue(stops.height(.34f) >= 214.dp)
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

    @Test fun theDeckHasThreeSeatsAndItsReferenceDetailNeverBecomesAFourthCard() {
        assertEquals(listOf(0, 1, 2, 2), (0..3).map(::cardIndex))
        assertEquals(3, landingPane(2, 3))
        assertEquals(1, landingPane(1, 3))
        assertEquals(2, landingPane(2, 1))
        for (page in 0..2) assertEquals(cardDistance(page, 1, .5f), cardDistance(page, 2, -.5f), .0001f)
        val stops = PaperStops(764.dp, 48.dp)
        assertEquals(.56f, stops.release(0f, 42.dp, 0f), 0f)
        assertEquals(.94f, stops.release(.56f, 16.dp, -920f), 0f)
        assertEquals(.56f, stops.release(.94f, (-60).dp, 160f), 0f)
        assertEquals(0f, stops.release(.56f, (-90).dp, 20f), 0f)
        assertEquals(.56f, stops.release(.56f, 2.dp, -900f), 0f)
    }

    @Test fun aQuestionCanOverrideSourcesButNeverPrivacyOrConsent() {
        val defaults = PaperOptions(quiet = true, contextLocal = false, contextBook = false)
        val scope = ReferenceScope(PaperOptions(contextHistory = false, automaticSend = true))
        assertEquals(defaults.copy(contextLocal = true, contextBook = true, contextHistory = false), scope.applyTo(defaults))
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

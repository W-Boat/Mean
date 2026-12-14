package io.github.mangi.eta.mean.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View.MeasureSpec
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class InkRevealTest {
    @Test fun inkOnlyOffersAnEntireShortCandidateAndStreamingStopsAtClauses() {
        val response = Reply(text = "把窗留给月亮。")
        assertEquals(response.text, response.paperPhrase())
        assertEquals("", response.copy(streaming = true, text = "留给").paperPhrase())
        assertEquals("留给月亮，", response.copy(streaming = true, text = "留给月亮，留给").paperPhrase())
        assertEquals("", response.copy(waiting = true).paperPhrase())
        for (hidden in listOf(response.copy(chat = true), response.copy(stale = true), response.copy(accepted = true),
            response.copy(folded = true), response.copy(error = "已中断"), response.copy(text = "窗".repeat(300)),
            response.copy(text = "候选\n第二个段落"), response.copy(text = "第一句。第二句。"), response.copy(text = "```mean\n{\"v\":1"))) {
            assertNull(hidden.paperPhrase())
        }
    }

    @Test fun summariesAreSeparatedFromSwipablePhrasesAndAvoidCardProtocol() {
        val reply = Reply(text = "窗外是雨。\n屋里有人。")
        assertNull(reply.paperPhrase())
        assertEquals("窗外是雨。…", reply.inkSummary())
        assertNull(reply.copy(stale = true).inkSummary())
        assertNull(reply.copy(start = 0, end = 2).inkSummary())
        assertNull(reply.copy(text = "```mean\n{\"v\":1").inkSummary())
        assertEquals("", reply.copy(streaming = true).inkSummary())
    }

    @Test fun multipleChoicesExposeOnlyTheSelectedAnswer() {
        val reply = Reply(question = "给我两个备选", text = "1. 窗外是雨。\n2. 屋里有人。", inkChoice = 1)
        assertEquals("屋里有人。", reply.paperPhrase())
        assertNull(reply.copy(inkChoice = 2).paperPhrase())
        assertNull(reply.copy(stale = true).paperPhrase())
    }

    @Test fun pairedClustersRespectGraphemesAndQuotes() {
        val units = listOf("“", "风", "。", "”", "👩🏽‍💻", "a\u0301", "！", "雨")
        val boundaries = units.runningFold(0) { n, s -> n + s.length }.toIntArray()
        val text = units.joinToString("")
        val parts = inkGroups(text, boundaries).toList().zipWithNext { a, b -> text.substring(a, b) }
        assertEquals(listOf("“风。”", "👩🏽‍💻a\u0301！", "雨"), parts)
    }

    @Test fun arrivalStartsAfter45AndPausesAtPunctuationAndLineChanges() {
        val ink = InkReveal()
        ink.update("好。窗外有雨", intArrayOf(0, 2, 4, 6), 6, true, 1000L) { if (it >= 4) 1 else 0 }
        assertEquals(1045L, ink.onset(0))
        assertEquals(1177L, ink.onset(1))
        assertEquals(1320L, ink.onset(2))
        assertEquals(1563L, ink.penEnd)
        assertEquals(0f, ink.opacity(0, 1045L), 0f)
        assertTrue(ink.opacity(0, 1150L) in .73f..1f)
        ink.advance(1324L)
        assertEquals(0, ink.offset)
        ink.advance(1325L)
        assertEquals(2, ink.offset)
        ink.advance(1600L)
        assertFalse(ink.pending)
    }

    @Test fun speedScalesTransitionsButNotRestingAndWaitingPeriods() {
        assertEquals(listOf(.74f, 1f, 1.32f), (0..2).map(::inkPace))
        for (waiting in listOf(false, true)) {
            val period = if (waiting) 1100L else 1650L
            assertEquals(0f, partnerPulse(0, waiting), 0f)
            assertEquals(1f, partnerPulse(period / 2, waiting), 0f)
            assertEquals(0f, partnerPulse(period, waiting), 0f)
        }
        val ink = InkReveal()
        ink.update("风雨", intArrayOf(0, 1, 2), 2, true, pace = inkPace(2))
        assertEquals(83L, ink.onset(1) - ink.onset(0))
    }

    @Test fun swipesHaveDistinctThresholdsAndVerticalMovementStillScrolls() {
        assertNull(inkSwipe(48f, 0f))
        assertNull(inkSwipe(-48f, 0f))
        assertNull(inkSwipe(60f, 85f))
        assertEquals(ReplyGesture.ACCEPT, inkSwipe(49f, 3f))
        assertEquals(ReplyGesture.RETRY, inkSwipe(-132f, 1f))
        assertEquals(ReplyGesture.SKIP, inkSwipe(-133f, 1f))
    }
    private fun InkReveal.stream(text: String, end: Int = text.length, enabled: Boolean = true) {
        update(text, IntArray(text.length + 1) { it }, end, enabled)
    }

    @Test fun refreshRateDoesNotChangeVisibleTextAtSharedDeadlines() {
        fun samples(hz: Int): List<Int> {
            val ink = InkReveal()
            val text = "灯火".repeat(30)
            ink.update(text, IntArray(31) { it * 2 }, text.length, true, 1000L)
            assertEquals(24L, ink.onset(1) - ink.onset(0))
            return buildList {
                for (frame in 0..hz * 3) {
                    ink.advance(1000L + frame * 1000L / hz)
                    if (frame % (hz / 10) == 0) add(ink.offset)
                }
            }
        }
        val at60 = samples(60)
        assertEquals(0, at60.first())
        assertEquals(60, at60.last())
        assertEquals(at60, samples(90))
        assertEquals(at60, samples(120))
    }

    @Test fun punctuationPauseSurvivesChunksAndIdleTimeDoesNotAccumulateCredit() {
        val ink = InkReveal()
        ink.update("好。", intArrayOf(0, 2), 2, true, 1000L)
        ink.update("好。后来", intArrayOf(0, 2, 4), 4, true, 1050L)
        assertEquals(1045L, ink.onset(0))
        assertEquals(1177L, ink.onset(1))
        ink.advance(1330L)
        assertEquals(2, ink.offset)
        ink.update("好。后来又来了三个人。", intArrayOf(0, 2, 4, 6, 8, 11), 11, true, 9000L)
        assertEquals(9000L, ink.onset(2))
        assertEquals(4, ink.offset)
    }

    @Test fun replacementAndReducedMotionSkipReplayAndRespectEllipsis() {
        val ink = InkReveal()
        ink.stream("不能显示隐藏的文字", end = 4)
        ink.advance(150L)
        assertTrue(ink.pending)
        ink.stream("已修正")
        assertFalse(ink.pending)
        assertEquals(3, ink.offset)
        ink.stream("已修正的内容", end = 4, enabled = false)
        assertEquals(4, ink.offset)
        assertEquals(0L, ink.penEnd)
        assertEquals(4, ink.rewind(0f))
        assertEquals(0, ink.rewind(1f))
    }

    @Test fun appendMayExtendLastClusterWithoutExposingMoreTextOnRewind() {
        val ink = InkReveal()
        ink.stream("a")
        ink.advance(1000L)
        ink.update("a\u0301bc", intArrayOf(0, 2, 3, 4), 4, true)
        assertEquals(2, ink.offset)
        assertEquals(2, ink.rewind(0f))
        ink.finish()
        assertEquals(4, ink.offset)
        for (i in 0..100) assertTrue(ink.rewind(i / 100f) in setOf(0, 2, 3, 4))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PartnerLayerTest {
    @Test fun keyboardAndAccessibilityUseCurrentVisibleChoiceAndNeverInsertThePreview() {
        val input = PaperInput(RuntimeEnvironment.getApplication())
        val reply = Reply(anchor = 2, question = "给我两个备选", text = "1. 窗外是雨。\n2. 屋里有人。")
        val paper = Paper(text = "夜晚", selection = 2, replies = listOf(reply))
        val style = PaperStyle(reduceMotion = true)
        val frame = Bitmap.createBitmap(1080, 1800, Bitmap.Config.ARGB_8888)
        // A mounted AndroidView supplies these before TextView relayouts on a manuscript switch.
        input.layoutParams = android.view.ViewGroup.LayoutParams(frame.width, frame.height)
        val actions = mutableListOf<Pair<Int, ReplyGesture>>()
        input.replyListener = { r, gesture -> actions += r.inkChoice to gesture }
        try {
            input.bind(paper, style)
            input.measure(MeasureSpec.makeMeasureSpec(frame.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(frame.height, MeasureSpec.EXACTLY))
            input.layout(0, 0, frame.width, frame.height)
            val ink = input.replies
            input.draw(Canvas(frame))
            assertEquals("窗外是雨。", ink.visibleLabel())
            assertTrue(ink.cycleChoice())
            assertEquals("屋里有人。", ink.visibleLabel())
            assertTrue(ink.shortcut(KeyEvent.KEYCODE_DPAD_RIGHT))
            assertTrue(ink.shortcut(KeyEvent.KEYCODE_DPAD_LEFT))
            assertTrue(ink.shortcut(KeyEvent.KEYCODE_DPAD_DOWN))
            assertTrue(ink.shortcut(KeyEvent.KEYCODE_ENTER))
            assertEquals(listOf(1 to ReplyGesture.ACCEPT, 1 to ReplyGesture.RETRY, 1 to ReplyGesture.SKIP, 1 to ReplyGesture.FOLLOW), actions)

            input.bind(paper.copy(replies = listOf(reply.copy(id = "long", text = "长".repeat(160)))), style)
            input.draw(Canvas(frame))
            assertFalse(ink.hasChoices)
            assertEquals("长".repeat(80) + "…", ink.visibleLabel())
            assertNull(ink.candidateBounds())
            assertTrue(ink.shortcut(KeyEvent.KEYCODE_DPAD_RIGHT))
            assertEquals(-1 to ReplyGesture.OPEN, actions.last())
            assertEquals(paper.text, input.text.toString())
            assertEquals(2, input.selectionEnd)

            input.bind(Paper(text = "新稿"), style)
            input.measure(MeasureSpec.makeMeasureSpec(frame.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(frame.height, MeasureSpec.EXACTLY))
            input.layout(0, 0, frame.width, frame.height)
            input.draw(Canvas(frame))
            assertNull(ink.accessible())
            assertFalse(ink.shortcut(KeyEvent.KEYCODE_DPAD_RIGHT))
        } finally {
            input.release()
            frame.recycle()
        }
    }
}

package io.github.mangi.eta.mean.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InkRevealTest {
    @Test fun companionSlowsAtPunctuationButCatchesUpWithBursts() {
        val ink = InkReveal(conversational = true)
        ink.stream("好。然后呢？")
        ink.advance(1000L)
        assertEquals(1, ink.offset)
        ink.advance(1057L)
        assertEquals(2, ink.offset)
        assertEquals(1213L, ink.nextAt)
        ink.stream("好。然后呢？" + "江".repeat(200))
        ink.advance(1213L)
        assertTrue(ink.offset > 3)
    }
    private fun InkReveal.stream(text: String, end: Int = text.length, enabled: Boolean = true) {
        update(text, IntArray(text.length + 1) { it }, end, enabled)
    }

    @Test fun refreshRateDoesNotChangeVisibleTextAtSharedDeadlines() {
        fun samples(hz: Int): List<Int> {
            val ink = InkReveal()
            ink.stream("一行，二行。\n".repeat(30))
            return buildList {
                for (frame in 0..hz * 3) {
                    ink.advance(1000L + frame * 1000L / hz)
                    if (frame % (hz / 10) == 0) add(ink.offset)
                }
            }
        }
        val at60 = samples(60)
        assertTrue(at60.first() > 1)
        assertEquals(210, at60.last())
        assertEquals(at60, samples(90))
        assertEquals(at60, samples(120))
    }

    @Test fun punctuationPauseSurvivesChunksAndIdleTimeDoesNotAccumulateCredit() {
        val ink = InkReveal()
        ink.stream("好。")
        ink.advance(1000L)
        ink.advance(1021L)
        assertFalse(ink.pending)
        ink.stream("好。后来")
        ink.advance(1070L)
        assertEquals(2, ink.offset)
        assertEquals(1099L, ink.nextAt)
        ink.advance(1099L)
        assertEquals(3, ink.offset)
        ink.advance(1200L)
        ink.stream("好。后来又来了三个人。")
        ink.advance(9000L)
        assertEquals(5, ink.offset)
    }

    @Test fun replacementAndReducedMotionSkipReplayAndRespectEllipsis() {
        val ink = InkReveal()
        ink.stream("不能显示隐藏的文字", end = 4)
        ink.advance(1500L)
        assertTrue(ink.pending)
        ink.stream("已修正")
        assertFalse(ink.pending)
        assertEquals(3, ink.offset)
        ink.stream("已修正的内容", end = 4, enabled = false)
        assertEquals(4, ink.offset)
        assertEquals(Long.MAX_VALUE, ink.nextAt)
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

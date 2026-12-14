package io.github.mangi.eta.mean.editor

import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeanCaretTest {
    @Test fun firstMoveUsesSixMillisecondsAndDuplicateEventsDoNotRestartIt() {
        val pen = MeanCaret()
        pen.seek(0f, 0f, true, 0L)
        pen.seek(100f, 50f, true, 100L)
        fun expected(t: Int) = (100 * (1 - (1 + .057 * t) * exp(-.057 * t))).toFloat()
        assertEquals(expected(6), pen.x, .00001f)
        assertEquals(expected(6) / 2, pen.y, .00001f)
        pen.seek(100f, 50f, true, 107L)
        pen.advance(116L)
        assertEquals(expected(22), pen.x, .00001f)
        pen.advance(216L)
        assertEquals(expected(56), pen.x, .00001f)
        pen.advance(216L)
        assertEquals(expected(56), pen.x, .00001f)
    }

    @Test fun crossingLinesKeepsVelocityThenSettlesExactly() {
        val pen = MeanCaret()
        pen.seek(0f, 0f, true, 0L)
        pen.seek(300f, 0f, true, 100L)
        pen.advance(110L)
        val midway = pen.x
        pen.seek(0f, 32f, true, 110L)
        pen.advance(114L)
        assertTrue(pen.x > midway)
        assertTrue(pen.y > 0f)
        var now = 114L
        while (pen.moving && now < 1000L) {
            now += 16L
            pen.advance(now)
        }
        assertFalse(pen.moving)
        assertEquals(0f, pen.x, 0f)
        assertEquals(32f, pen.y, 0f)
        assertEquals(180L, pen.nextDelay(now, 0L, true))
        assertEquals(.94f, pen.opacity(now + 179L, 0L, 1600, true), .00001f)
        assertEquals(.27f, pen.opacity(now + 980L, 0L, 1600, true), .00001f)
    }

    @Test fun typingAndReducedMotionDoNotScheduleIdleRedraws() {
        val pen = MeanCaret()
        pen.seek(0f, 0f, false, 0L)
        pen.seek(320f, 64f, true, 100L)
        pen.seek(32f, 96f, false, 120L)
        pen.advance(150L)
        assertFalse(pen.moving)
        assertEquals(32f, pen.x, 0f)
        assertEquals(96f, pen.y, 0f)
        assertEquals(460L, pen.nextDelay(150L, 610L, true))
        assertEquals(Long.MAX_VALUE, pen.nextDelay(150L, 610L, false))
        assertEquals(1f, pen.opacity(609L, 610L, 1600, true), 0f)
        assertEquals(.94f, pen.opacity(610L, 610L, 1600, true), .00001f)
        assertEquals(.27f, pen.opacity(1410L, 610L, 1600, true), .00001f)
        assertEquals(1f, pen.opacity(1410L, 610L, 1600, false), 0f)
        pen.reset()
        pen.seek(Float.NaN, 0f, true, 2000L)
        assertFalse(pen.initialized)
        pen.seek(224f, 100f, true, 2016L)
        assertEquals(224f, pen.x, 0f)
        assertFalse(pen.moving)
    }

    @Test fun cssVeilHasSymmetricEasingAndAFullPeriodOfSixteenHundredMilliseconds() {
        assertEquals(1f, veilAt(0L, 1600), 0f)
        assertEquals(.87084f, veilAt(200L, 1600), .0001f)
        assertEquals(.5f, veilAt(400L, 1600), .00001f)
        assertEquals(0f, veilAt(800L, 1600), 0f)
        for (time in 0L..800L step 25L) {
            assertEquals(veilAt(time, 1600), veilAt(1600L - time, 1600), .00001f)
            assertEquals(veilAt(time, 1600), veilAt(1600L + time, 1600), 0f)
        }
        assertEquals(136.16f, wakeDuration(0), .001f)
        assertEquals(184f, wakeDuration(1), 0f)
        assertEquals(242.88f, wakeDuration(2), .001f)
    }

    @Test fun viewportUsesSafeAreaAndOnlyRevealsOutsideNineDp() {
        assertEquals(26f, paperTopDp(519f, 0f), 0f)
        assertEquals(20f, paperTopDp(519f, 24f), 0f)
        assertEquals(104f, paperTopDp(520f, 24f), .0001f)
        assertEquals(166f, paperTopDp(800f, 0f), .0001f)
        assertEquals(218f, paperTopDp(1600f, 24f), .0001f)
        assertEquals(9.4f, caretTop(30f, 20f), .0001f)
        assertEquals(0f, caretTop(12f, 20f), 0f)
        assertEquals(40f, caretScroll(70f, 20f, 300, 40, false, 9f), 0f)
        assertEquals(31f, caretScroll(40f, 20f, 300, 40, false, 9f), 0f)
        assertEquals(49f, caretScroll(320f, 20f, 300, 40, false, 9f), 0f)
        assertEquals(185f, caretScroll(320f, 20f, 300, 40, true, 9f), .0001f)
    }
}

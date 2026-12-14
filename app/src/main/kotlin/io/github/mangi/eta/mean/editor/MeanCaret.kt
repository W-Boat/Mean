package io.github.mangi.eta.mean.editor

import kotlin.math.exp
import kotlin.math.hypot

/** Coordinates and velocity are in dp and dp/ms. The IME selection never goes through the spring. */
internal class MeanCaret {
    private class Axis {
        var position = 0.0
        var target = 0.0
        var speed = 0.0

        fun snap() {
            position = target
            speed = 0.0
        }

        fun step(dt: Double, decay: Double) {
            val delta = position - target
            val b = speed + OMEGA * delta
            position = target + (delta + b * dt) * decay
            speed = (speed - OMEGA * b * dt) * decay
        }
    }

    private val horizontal = Axis()
    private val vertical = Axis()
    val x get() = horizontal.position.toFloat()
    val y get() = vertical.position.toFloat()
    var initialized = false
        private set
    var moving = false
        private set
    private var lastFrame = 0L
    private var stillUntil = 0L

    fun reset() {
        initialized = false
        moving = false
        lastFrame = 0L
        stillUntil = 0L
        horizontal.snap()
        vertical.snap()
    }

    fun seek(x: Float, y: Float, glide: Boolean, now: Long) {
        if (!x.isFinite() || !y.isFinite()) return
        val changed = horizontal.target != x.toDouble() || vertical.target != y.toDouble()
        horizontal.target = x.toDouble()
        vertical.target = y.toDouble()
        if (!initialized || !glide || now < lastFrame) {
            reset()
            initialized = true
            stillUntil = now
        } else if (changed && !moving) {
            moving = true
            lastFrame = now - 6L
            advance(now)
        }
    }

    fun advance(now: Long) {
        if (!moving || now <= lastFrame) return
        val dt = (now - lastFrame).coerceIn(1L, 34L).toDouble()
        lastFrame = now
        val decay = exp(-OMEGA * dt)
        horizontal.step(dt, decay)
        vertical.step(dt, decay)
        if (hypot(horizontal.target - horizontal.position, vertical.target - vertical.position) < .22 &&
            hypot(horizontal.speed, vertical.speed) < .016) {
            horizontal.snap()
            vertical.snap()
            moving = false
            stillUntil = now + 180L
        }
    }

    fun opacity(now: Long, typingUntil: Long, period: Int, breathe: Boolean): Float = when {
        now < typingUntil || !breathe -> 1f
        moving || now < stillUntil -> .94f
        else -> .27f + .67f * veilAt(now - maxOf(stillUntil, typingUntil), period)
    }

    fun nextDelay(now: Long, typingUntil: Long, breathe: Boolean): Long = when {
        moving -> 0L
        !breathe -> Long.MAX_VALUE
        else -> (maxOf(typingUntil, stillUntil) - now).coerceAtLeast(0L)
    }

    private companion object { const val OMEGA = .057 }
}

/** Invert CSS ease-in-out's x(t) before evaluating y(t). */
internal fun veilAt(elapsed: Long, period: Int): Float {
    val cycle = period.coerceIn(800, 4000)
    val fraction = elapsed.coerceAtLeast(0L) % cycle * 2f / cycle
    val x = if (fraction < 1f) 1f - fraction else fraction - 1f
    if (x == 0f || x == 1f) return x
    var t = x
    repeat(4) {
        val error = t * (1.26f + t * (-.78f + .52f * t)) - x
        t -= error / (1.26f + t * (-1.56f + 1.56f * t))
    }
    return smoothStep(t)
}

internal fun caretTop(baseline: Float, em: Float) = (baseline - em * 1.03f).coerceAtLeast(0f)

/** Reserve 9 dp on either side, independently of the native Layout's line leading. */
internal fun caretScroll(top: Float, caretHeight: Float, viewport: Int, current: Int,
                         typewriter: Boolean, allowance: Float): Float {
    val above = top - allowance
    val below = top + caretHeight + allowance
    return when {
        typewriter -> above - viewport * .42f
        above < current -> above
        below > current + viewport -> below - viewport
        else -> current.toFloat()
    }
}

internal fun paperTopDp(windowHeight: Float, consumed: Float): Float {
    val offset = if (windowHeight < 520f) 20f else (windowHeight * .20f).coerceIn(60f, 218f)
    return offset + (6f - consumed).coerceAtLeast(0f)
}

internal fun wakeDuration(speed: Int): Float = 184f * when (speed) {
    0 -> .74f
    2 -> 1.32f
    else -> 1f
}

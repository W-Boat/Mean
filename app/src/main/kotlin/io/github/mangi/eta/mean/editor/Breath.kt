package io.github.mangi.eta.mean.editor

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp

internal fun smoothStep(fraction: Float): Float {
    val t = fraction.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Time based, independent of refresh rate. Both ends meet with zero velocity. */
internal fun breathAt(elapsedMs: Long, period: Int, enabled: Boolean): Float {
    if (!enabled || elapsedMs <= 0) return 1f
    val cycle = period.coerceIn(800, 4000)
    val phase = (elapsedMs % cycle).toDouble() / cycle
    return (.5 + .5 * cos(phase * 2 * PI)).toFloat()
}

/** Trail short horizontal steps only. Never sweep across a line break or a selection jump. */
internal class CursorLight {
    var x = 0f
        private set
    private var y = 0f
    private var tick = 0L
    fun reset() { tick = 0L }
    fun follow(target: Float, baseline: Float, em: Float, now: Long): Boolean {
        val dt = now - tick
        val step = target - x
        x = if (tick == 0L || dt !in 0L..120L || abs(step) > em * 2.4f || abs(y - baseline) > em * .2f) target
            else target - step * exp(-dt / 38f)
        tick = now
        y = baseline
        if (abs(target - x) > em * .022f) return true
        x = target
        return false
    }
}

/** Keep the core centered on the exact layout position. Only the light around it follows. */
internal fun Canvas.drawBreathingCaret(paint: Paint, x: Float, top: Float, bottom: Float,
    ink: Int, radius: Float, pulse: Float, halo: Boolean, companion: Boolean = false,
    opacity: Float = 1f, haloX: Float = x) {
    val inset = (bottom - top) * .045f * (1f - pulse)
    val first = top + inset
    val last = bottom - inset
    if (halo) {
        val reach = radius * (1.6f + (if (companion) 7.1f else 4.6f) * pulse)
        for (i in 5 downTo 1) {
            val glow = radius + reach * i * .2f
            paint.color = ink.opacity((.008f + pulse * .008f * (6 - i)) * opacity)
            drawRoundRect(haloX - glow, first - glow * .48f, haloX + glow, last + glow * .48f, glow, glow, paint)
        }
    }
    val lightPaper = !companion && (ink ushr 8 and 255) < 126
    val floor = if (lightPaper) .54f else if (companion) .36f else .46f
    val alpha = (floor + (1f - floor) * pulse) * opacity
    paint.color = ink.opacity(alpha)
    if (lightPaper) {
        val outer = radius * 1.45f
        drawRoundRect(x - outer, first, x + outer, last, outer, outer, paint)
        val core = radius * .48f
        paint.color = android.graphics.Color.WHITE.opacity(opacity)
        drawRoundRect(x - core, first + radius, x + core, last - radius, core, core, paint)
        return
    }
    if (!companion) paint.color = android.graphics.Color.WHITE.opacity(alpha)
    drawRoundRect(x - radius, first, x + radius, last, radius, radius, paint)
}

package io.github.mangi.eta.mean.editor

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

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

/** Retarget from the current painted position, never the native selection. */
internal class CursorLight {
    var x = 0f
        private set
    private var y = 0f
    private var destination = 0f
    private var from = 0f
    private var start = -1L
    fun reset() { start = -1L }
    fun follow(target: Float, baseline: Float, em: Float, now: Long): Boolean {
        if (start < 0 || now < start || abs(target - x) > em * 2.4f || abs(y - baseline) > em * .2f) {
            from = target
            destination = target
            start = now
        } else if (target != destination) {
            from = x
            destination = target
            start = now
        }
        y = baseline
        val remaining = (1f - (now - start + 8L) / 96f).coerceIn(0f, 1f)
        x = target - (target - from) * remaining * remaining * remaining
        if (abs(target - x) > .25f) return true
        x = target
        from = target
        return false
    }
}

/** The writer uses ink alone. Only the partner carries a colored halo. */
internal fun Canvas.drawBreathingCaret(paint: Paint, x: Float, top: Float, bottom: Float,
    ink: Int, radius: Float, pulse: Float, halo: Boolean, companion: Boolean = false,
    opacity: Float = 1f, haloX: Float = x) {
    if (!companion) {
        paint.color = ink.opacity((.13f + .87f * pulse) * opacity)
        drawRect(x - radius, top, x + radius, bottom, paint)
        return
    }
    val inset = (bottom - top) * .045f * (1f - pulse)
    val first = top + inset
    val last = bottom - inset
    if (halo) {
        val reach = radius * (1.6f + 7.1f * pulse)
        for (i in 5 downTo 1) {
            val glow = radius + reach * i * .2f
            paint.color = ink.opacity((.008f + pulse * .008f * (6 - i)) * opacity)
            drawRoundRect(haloX - glow, first - glow * .48f, haloX + glow, last + glow * .48f, glow, glow, paint)
        }
    }
    paint.color = ink.opacity((.36f + .64f * pulse) * opacity)
    drawRoundRect(x - radius, first, x + radius, last, radius, radius, paint)
}

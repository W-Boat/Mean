package io.github.mangi.eta.mean.editor

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.PI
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

/** Keep the core centered on the exact layout position. Only the light around it expands. */
internal fun Canvas.drawBreathingCaret(paint: Paint, x: Float, top: Float, bottom: Float,
    ink: Int, radius: Float, pulse: Float, halo: Boolean, companion: Boolean = false, opacity: Float = 1f) {
    if (halo) {
        val glow = radius * (1.6f + 1.9f * pulse)
        paint.color = ink.opacity((.018f + pulse * .045f) * opacity)
        drawRoundRect(x - glow, top - radius, x + glow, bottom + radius, glow, glow, paint)
        val edge = radius * (1.1f + .7f * pulse)
        paint.color = ink.opacity((.05f + pulse * .07f) * opacity)
        drawRoundRect(x - edge, top, x + edge, bottom, edge, edge, paint)
    }
    val lightPaper = ink == 0xff252527.toInt() || ink == 0xff171719.toInt()
    val floor = if (lightPaper) .65f else if (companion) .36f else .46f
    val alpha = (floor + (1f - floor) * pulse) * opacity
    paint.color = ink.opacity(alpha)
    if (lightPaper) {
        val outer = radius * 1.45f
        drawRoundRect(x - outer, top, x + outer, bottom, outer, outer, paint)
        val core = radius * .48f
        paint.color = android.graphics.Color.WHITE.opacity(opacity)
        drawRoundRect(x - core, top + radius, x + core, bottom - radius, core, core, paint)
        return
    }
    if (ink == 0xffe8e8ea.toInt()) paint.color = android.graphics.Color.WHITE.opacity(alpha)
    drawRoundRect(x - radius, top, x + radius, bottom, radius, radius, paint)
}

package io.github.mangi.eta.mean.editor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.icu.text.BreakIterator
import android.os.SystemClock
import android.text.Layout
import android.text.NoCopySpan
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.LineHeightSpan
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.OverScroller
import io.github.mangi.eta.mean.Reply
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Reserve vertical space after a paragraph without inserting any placeholder characters. */
private class AfterLine(val size: Int) : LineHeightSpan, NoCopySpan {
    override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, v: Int, fm: Paint.FontMetricsInt) {
        val limit = (text as? Spanned)?.getSpanEnd(this) ?: return
        if (limit <= start || limit > end) return
        fm.descent += size
        fm.bottom += size
    }
}

internal class AnswerLayer(private val view: PaperInput) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val prefix = Path()
    private val chars by lazy(LazyThreadSafetyMode.NONE) { BreakIterator.getCharacterInstance() }
    private val dp get() = view.densityPx
    private val style get() = view.style
    private val spaces = mutableMapOf<Int, AfterLine>()
    private val groups = linkedMapOf<Int, MutableList<Slot>>()
    private val slots = linkedMapOf<String, Slot>()
    private val visibleRows = ArrayList<Slot>()
    private var positionedIn: Layout? = null
    private val gone = mutableListOf<Exit>()
    private val planned = mutableMapOf<String, Departure>()
    private val fling = OverScroller(view.context)
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop
    private var active: Slot? = null
    private var scrolling = false
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var velocity = 0f
    private var lastTime = 0L
    private var shiftX = 0f
    private var shiftY = 0f
    private var previousTap: Slot? = null
    private var docs: List<Reply> = emptyList()
    private var dirty = true
    private val open = Runnable {
        val row = previousTap
        previousTap = null
        if (row != null && slots[row.reply.id] === row) view.replyListener(row.reply, ReplyGesture.OPEN)
    }
    private val lift = Runnable {
        if (active != null && !scrolling && abs(shiftX) < slop) {
            dragging = true
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            view.refreshInk()
        }
    }

    private class Slot(var reply: Reply) {
        val rect = RectF()
        var body: StaticLayout? = null
        var height = 0
        var started = SystemClock.uptimeMillis()
        var layoutWidth = 0
        var label = ""
        var painted = false
        val reveal = InkReveal()
        var stops = intArrayOf(0)
        var arrived = false
    }
    private class Exit(val slot: Slot, val effect: Departure, val at: Long = SystemClock.uptimeMillis())

    fun nearest(offset: Int): Reply? = slots.values.minByOrNull { abs(it.reply.anchor - offset) }?.reply
    fun wakeTarget(anchor: Int, out: PointF) {
        val row = slots.values.lastOrNull { it.painted && it.reply.anchor == anchor && (it.reply.streaming || it.reply.waiting) } ?: return
        val body = row.body ?: return
        out.set(13f * dp + body.getPrimaryHorizontal(0), row.rect.top + 9f * dp + body.getLineBaseline(0))
    }
    fun prepare(id: String, effect: Departure) {
        // The shell also supplies a default when performing the actual delete. Preserve a fling's choice.
        if (id in slots) planned.putIfAbsent(id, style.departure ?: effect)
    }
    fun sourceChanged() { dirty = true }
    fun invalidatePositions() { positionedIn = null }
    fun resize() { bind(docs, true) }

    fun bind(incoming: List<Reply>, force: Boolean) {
        if (!force && !dirty && docs == incoming) return
        dirty = false
        docs = incoming
        val next = incoming.filterNot { it.chat || it.accepted }
        val retained = next.mapTo(mutableSetOf()) { it.id }
        val text = view.editableText
        val layout = view.layout
        val top = layout?.getLineForVertical((view.scrollY - view.paddingTop).coerceAtLeast(0)) ?: 0
        val anchor = layout?.getLineStart(top) ?: 0
        val was = layout?.getLineTop(top) ?: 0
        groups.clear()
        gone.removeAll { it.slot.reply.id in retained }
        for (id in slots.keys.toList()) {
            if (id in retained) continue
            val row = slots.remove(id) ?: continue
            if (row === active) resetTouch()
            val effect = planned.remove(id) ?: style.departure ?: if (row.reply.waiting || row.reply.suggestion) Departure.INK else Departure.DISSOLVE
            if (row.painted && row.reveal.offset > 0 && view.canAnimate && view.motion && style.showReplies) {
                if (gone.size >= 3) gone.removeAt(0)
                gone += Exit(row, effect)
            }
        }
        if (!style.showReplies || !view.motion) gone.clear()
        for (reply in next) {
            val row = slots.getOrPut(reply.id) { Slot(reply) }
            if (force || row.reply != reply || row.layoutWidth != view.availableWidth) {
                val previous = row.reply
                if (!previous.streaming && reply.streaming) row.started = SystemClock.uptimeMillis()
                row.reply = reply
                measure(row, previous, force)
            }
            val limit = text.lineLimit(reply.anchor)
            val pos = if (limit == text.length && (limit == 0 || text[limit - 1] == '\n')) -1
                else if (limit < text.length) limit + 1 else limit
            groups.getOrPut(pos) { mutableListOf() }.add(row)
        }
        val heights = groups.mapValues { (_, list) -> list.sumOf { it.height } }
        for ((index, space) in spaces.toMap()) {
            if (heights[index] != space.size || text.getSpanEnd(space) != index || text.getSpanStart(space) != index - 1) {
                text.removeSpan(space)
                spaces.remove(index)
            }
        }
        for ((index, size) in heights) {
            if (index < 1 || index in spaces) continue
            val span = AfterLine(size)
            spaces[index] = span
            text.setSpan(span, index - 1, index, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.adjustPadding(heights[-1] ?: 0)
        if (anchor > 0 && !force && layout != null && anchor <= text.length) {
            val delta = layout.getLineTop(layout.getLineForOffset(anchor)) - was
            if (delta != 0) view.scrollBy(0, delta)
        }
        view.refreshInk()
    }

    private fun measure(row: Slot, previous: Reply, force: Boolean) {
        val reply = row.reply
        val message = reply.preview.ifBlank { reply.text }.ifBlank { reply.error }
        val intro = if (reply.stale) "依据较早版本 · " else ""
        val next = if (reply.waiting) "" else {
            val sample = message.take(544).trim().trimEnd { it.isHighSurrogate() }
            if (sample.length > 512) {
                chars.setText(sample)
                intro + sample.take(chars.preceding(513).coerceAtLeast(0)) + "…"
            } else intro + sample
        }
        // Token accounting, tool events and updates past the preview do not invalidate its layout.
        if (!force && row.body != null && row.layoutWidth == view.availableWidth && row.label == next &&
            previous.streaming == reply.streaming && previous.waiting == reply.waiting &&
            previous.suggestion == reply.suggestion && previous.stale == reply.stale) return
        if (next != row.label) {
            row.label = next
            row.stops = chars.boundaries(next)
        }
        val size = view.textSize * if (reply.suggestion) 1f else .94f
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = view.typeface
            color = this@AnswerLayer.style.ink.opacity(when { reply.suggestion -> .47f; reply.stale -> .56f; else -> .82f })
        }
        row.layoutWidth = view.availableWidth
        val width = (row.layoutWidth - 16 * dp).roundToInt().coerceAtLeast(1)
        val count = if (reply.suggestion) 2 else 5
        val body = StaticLayout.Builder.obtain(row.label, 0, row.label.length, paint, width)
            .setIncludePad(false).setMaxLines(count).setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(size * .32f, 1f).setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build()
        row.body = body
        val last = body.lineCount - 1
        val finalOffset = if (body.getEllipsisCount(last) > 0) body.getLineStart(last) + body.getEllipsisStart(last)
            else body.getLineEnd(last).coerceAtMost(row.label.length)
        val animate = view.motion && view.canAnimate && reply.error.isEmpty() &&
            (reply.streaming || previous.streaming || row.reveal.pending)
        row.reveal.update(next, row.stops, finalOffset, animate)
        val reserve = if (reply.streaming && !reply.suggestion && !reply.waiting) size * 2.8f else size * 1.2f
        row.height = (max(body.height.toFloat(), reserve) + dp * 22f).roundToInt().coerceAtLeast((48 * dp).roundToInt())
    }

    fun advanceScroll() {
        if (fling.computeScrollOffset()) view.scrollTo(0, fling.currY.coerceIn(0, scrollLimit()))
    }

    /** A caret-only frame should never walk the entire history of replies. */
    private fun positionRows(lines: Layout, screenTop: Float) {
        positionedIn = lines
        visibleRows.clear()
        val width = view.availableWidth.toFloat()
        for ((end, rows) in groups) {
            val offset = if (end < 0) view.length() else (end - 1).coerceIn(0, view.length())
            val line = lines.getLineForOffset(offset)
            var y = lines.getLineBaseline(line) + view.textSize * .38f
            for (row in rows) {
                row.rect.set(0f, y, width, y + row.height)
                y += row.height
                row.painted = row.rect.bottom >= screenTop && row.rect.top <= screenTop + view.height
                if (row.painted) visibleRows.add(row) else {
                    row.reveal.finish()
                    row.arrived = true
                }
            }
        }
    }

    fun draw(canvas: Canvas, lines: Layout, now: Long) {
        if (!fling.isFinished) view.nextInkFrame()
        val screenTop = (view.scrollY - view.totalPaddingTop).toFloat()
        if (positionedIn !== lines) positionRows(lines, screenTop)
        if (visibleRows.isEmpty() && gone.isEmpty() && !dragging) return
        val animate = view.canAnimate && view.motion
        for (i in visibleRows.indices) {
            val row = visibleRows[i]
            if (!animate) {
                row.reveal.finish()
                row.arrived = true
            }
            val save = canvas.save()
            if (row === active && !scrolling) {
                canvas.translate(shiftX, if (dragging) shiftY else 0f)
                if (dragging) {
                    if (animate) canvas.scale(1.025f, 1.025f, row.rect.centerX(), row.rect.centerY())
                    pen.color = style.background.opacity(.95f)
                    canvas.drawRoundRect(row.rect, dp * 10, dp * 10, pen)
                }
            }
            paintRow(canvas, row, now, animate)
            canvas.restoreToCount(save)
        }
        if (dragging) drawTray(canvas, screenTop)
        if (!animate) gone.clear()
        if (gone.isEmpty()) return
        val iter = gone.iterator()
        while (iter.hasNext()) {
            val item = iter.next()
            if (item.slot.rect.bottom >= screenTop && item.slot.rect.top <= screenTop + view.height &&
                exiting(canvas, item, now)) view.nextInkFrame() else iter.remove()
        }
    }

    private fun paintRow(c: Canvas, row: Slot, now: Long, animate: Boolean) {
        val body = row.body ?: return
        val reply = row.reply
        val age = (now - row.started).coerceAtLeast(0L)
        val active = animate && style.breathing
        val y = row.rect.top + 9f * dp
        if (!reply.waiting && !reply.suggestion) {
            pen.color = style.accent.opacity(if (reply.favorite) .9f else .35f)
            val h = min(body.height * .9f, 29 * dp)
            c.drawRoundRect(0f, y + dp * 2, dp * 2f, y + h, dp, dp, pen)
        }
        val save = c.save()
        c.translate(11f * dp, y)
        val reveal = row.reveal
        reveal.advance(now)
        if (reveal.pending) view.nextInkFrame(reveal.nextAt)
        val offset = reveal.offset
        if (reveal.pending) drawPrefix(c, body, offset) else body.draw(c)
        val paused = reply.error.isNotBlank() && !reply.streaming
        if (!reply.streaming && !reply.waiting && !reveal.pending && !paused) {
            c.restoreToCount(save)
            return
        }
        val line = body.getLineForOffset(offset)
        val xAt = body.getPrimaryHorizontal(offset)
        val looking = reply.streaming && row.label.isEmpty() && !reply.waiting
        val period = (style.breathMillis * when { reply.waiting -> 1.12f; looking -> .78f; else -> .9f }).roundToInt()
        val breath = breathAt(age, period, active && !paused)
        if (looking) {
            if (age < 280L) view.nextInkFrame(row.started + 280L)
            else {
                val fade = if (animate) smoothStep((age - 280L) / 160f) else 1f
                if (fade < 1f) view.nextInkFrame()
                pen.color = style.accent.opacity((.08f + .09f * breath) * fade)
                for (i in 0..1) {
                    val top = body.paint.textSize * (.36f + i * 1.39f)
                    c.drawRoundRect(6 * dp, top, body.width * if (i == 0) .82f else .51f, top + body.paint.textSize * .55f, dp * 3, dp * 3, pen)
                }
            }
        }
        val direction = body.getParagraphDirection(line)
        val x = min(xAt + 2f * dp * direction, body.width - dp * 1.5f).coerceAtLeast(dp)
        val base = body.getLineBaseline(line)
        val size = body.paint.textSize
        val arrival = if (row.arrived || offset > 0) 1f else smoothStep(age / 180f)
        row.arrived = arrival == 1f
        val bottom = base + size * .15f
        val length = when {
            paused -> .43f
            reply.waiting -> .70f
            looking -> .78f + .16f * breath
            else -> 1.02f
        }
        val top = bottom - size * length * arrival
        if ((!row.arrived || active && !paused) && !c.quickReject(x - 4 * dp, bottom - size * 1.1f, x + 4 * dp, bottom)) {
            view.nextInkFrame()
        }
        if (paused) {
            pen.color = style.accent.opacity(.76f)
            c.drawRoundRect(x - dp, top, x + dp, bottom, dp, dp, pen)
            c.drawRoundRect(x + dp * 2, top, x + dp * 4, bottom, dp, dp, pen)
        } else if (arrival > 0f) {
            c.drawBreathingCaret(pen, x, top, bottom, style.accent, if (reply.waiting) dp * .8f else dp,
                breath, active, companion = true, opacity = arrival)
        }
        c.restoreToCount(save)
    }

    private fun drawPrefix(c: Canvas, body: StaticLayout, end: Int) {
        if (end == 0) return
        val save = c.save()
        body.getSelectionPath(0, end, prefix)
        c.clipPath(prefix)
        body.draw(c)
        c.restoreToCount(save)
    }

    private fun drawTray(c: Canvas, screenTop: Float) {
        val labels = listOf("融入正文", "收藏", "删除")
        val h = 56 * dp
        val top = screenTop + view.height - h - dp * 8
        val step = view.availableWidth / 3f
        pen.color = style.background
        c.drawRoundRect(0f, top, step * 3, top + h, dp * 18, dp * 18, pen)
        pen.textSize = view.textSize * .8f
        labels.forEachIndexed { i, text ->
            val chosen = (downX + shiftX - view.paddingLeft) in (i * step)..((i + 1) * step) && downY + shiftY > view.height - 80 * dp
            pen.color = if (chosen) style.accent else style.ink.opacity(.77f)
            c.drawText(text, step * (i + .5f) - pen.measureText(text) / 2, top + h * .6f, pen)
        }
    }

    private fun exiting(c: Canvas, exit: Exit, now: Long): Boolean {
        val row = exit.slot
        val body = row.body ?: return false
        val bounds = row.rect
        val duration = when (exit.effect) {
            Departure.REWIND -> 590f
            Departure.SHATTER, Departure.DUST -> 510f
            Departure.INK -> 360f
            Departure.DISSOLVE -> 300f
        }
        val t = ((now - exit.at) / duration).coerceAtLeast(0f)
        if (t >= 1f) return false
        val save = c.save()
        c.translate(dp * 11, bounds.top + dp * 9)
        val original = body.paint.alpha
        body.paint.alpha = (original * (1f - smoothStep(t))).roundToInt()
        val clipped = row.reveal.pending && exit.effect != Departure.REWIND
        if (clipped) body.getSelectionPath(0, row.reveal.offset, prefix)
        fun drawSnapshot() {
            // Apply the mask in local coordinates after the fragment's transform.
            if (!clipped || c.clipPath(prefix)) body.draw(c)
        }
        when (exit.effect) {
            Departure.DISSOLVE -> { c.translate(0f, -dp * t * 4); drawSnapshot() }
            Departure.INK -> { c.scale((1f - t) * (1f - t), 1f - t * .8f, 0f, body.height * .5f); drawSnapshot() }
            Departure.REWIND -> {
                val end = row.reveal.rewind(smoothStep(t))
                val line = body.getLineForOffset(end)
                val x = body.getPrimaryHorizontal(end)
                val top = body.getLineTop(line).toFloat()
                val bottom = body.getLineBottom(line).toFloat()
                drawPrefix(c, body, end)
                pen.color = style.accent.opacity(1f - t)
                c.drawRect(x, top, x + dp * 2, bottom, pen)
            }
            Departure.SHATTER, Departure.DUST -> {
                val dust = exit.effect == Departure.DUST
                val cols = if (dust) 9 else 5
                val rows = if (dust) 4 else 3
                val w = body.width.toFloat() / cols
                val h = body.height.toFloat() / rows
                for (i in 0 until cols * rows) {
                    val x = (i % cols) * w
                    val y = (i / cols) * h
                    val seed = ((i * 47 + 9) % 31) / 31f
                    val clip = c.save()
                    c.translate((seed - .5f) * t * dp * 70, if (dust) -seed * t * dp * 45 else dp * (130 * t * t - seed * 48 * t))
                    c.rotate((seed - .5f) * t * 85, x + w / 2, y + h / 2)
                    if (dust) c.scale(1f - t, 1f - t, x + w / 2, y + h / 2)
                    if (c.clipRect(x, y, x + w, y + h)) drawSnapshot()
                    c.restoreToCount(clip)
                }
            }
        }
        body.paint.alpha = original
        c.restoreToCount(save)
        return true
    }

    fun handle(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            fling.abortAnimation()
            val hit = slots.values.firstOrNull { it.painted && it.rect.contains(e.x - view.totalPaddingLeft, e.y + view.scrollY - view.totalPaddingTop) }
                ?: return false
            active = hit
            downX = e.x; downY = e.y; lastY = e.y; lastTime = e.eventTime
            velocity = 0f
            view.postDelayed(lift, ViewConfiguration.getLongPressTimeout().toLong())
            return true
        }
        val row = active ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                shiftX = e.x - downX
                shiftY = e.y - downY
                if (!dragging && max(abs(shiftX), abs(shiftY)) > slop) {
                    view.removeCallbacks(lift)
                    if (abs(shiftY) > abs(shiftX)) scrolling = true
                }
                if (scrolling) {
                    view.scrollTo(0, (view.scrollY + lastY - e.y).roundToInt().coerceIn(0, scrollLimit()))
                    velocity = .6f * velocity + .4f * (lastY - e.y) * 1000 / max(1L, e.eventTime - lastTime)
                    lastTime = e.eventTime
                    lastY = e.y
                }
                view.refreshInk()
            }
            MotionEvent.ACTION_UP -> {
                val reply = row.reply
                val distance = view.availableWidth
                val chosen = when {
                    scrolling -> null
                    dragging && max(abs(shiftX), abs(shiftY)) > slop && e.y > view.height - dp * 80 -> when (((e.x - view.paddingLeft) * 3 / distance).toInt().coerceIn(0, 2)) {
                        0 -> ReplyGesture.ACCEPT
                        1 -> ReplyGesture.COLLECT
                        else -> ReplyGesture.DELETE
                    }
                    dragging -> ReplyGesture.MENU
                    shiftX < -distance * .52f -> ReplyGesture.DELETE
                    shiftX < -dp * 56 -> ReplyGesture.RETRY
                    shiftX > dp * 56 -> ReplyGesture.ACCEPT
                    previousTap === row -> ReplyGesture.LIKE
                    else -> null
                }
                if (scrolling) {
                    fling.fling(0, view.scrollY, 0, velocity.roundToInt(), 0, 0, 0, scrollLimit())
                } else if (chosen != null) {
                    view.removeCallbacks(open)
                    previousTap = null
                    if (chosen == ReplyGesture.DELETE || chosen == ReplyGesture.RETRY) {
                        val effect = when {
                            chosen == ReplyGesture.RETRY -> Departure.REWIND
                            dragging -> Departure.DUST
                            e.eventTime - e.downTime < 350 -> Departure.SHATTER
                            else -> Departure.DISSOLVE
                        }
                        prepare(reply.id, style.departure ?: effect)
                        view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                    }
                    view.replyListener(reply, chosen)
                } else if (abs(shiftX) < slop) {
                    view.performClick()
                    view.removeCallbacks(open)
                    previousTap = row
                    view.postDelayed(open, ViewConfiguration.getDoubleTapTimeout().toLong())
                }
                resetTouch()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> resetTouch()
        }
        return true
    }

    private fun scrollLimit(): Int = ((view.layout?.height ?: 0) + view.paddingTop + view.paddingBottom - view.height).coerceAtLeast(0)
    private fun resetTouch() {
        view.removeCallbacks(lift)
        active = null
        dragging = false
        scrolling = false
        shiftX = 0f; shiftY = 0f
        view.refreshInk()
    }

    fun pause() {
        if (active != null) resetTouch()
        previousTap = null
        view.removeCallbacks(open)
        fling.abortAnimation()
        gone.clear()
        slots.values.forEach { it.reveal.finish(); it.arrived = true }
    }

    fun dispose() {
        pause()
        positionedIn = null
        visibleRows.clear()
        slots.clear(); groups.clear(); planned.clear()
    }
}

package io.github.mangi.eta.mean.editor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.icu.text.BreakIterator
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.OverScroller
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.shell.answerPreview
import io.github.mangi.eta.mean.shell.editCandidate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private fun Reply.replacement(): String? = if (waiting || stale || accepted || folded) null else editCandidate()
internal fun Reply.canReplace() = replacement() != null

/** The drawing layer and accessibility actions expose the same plaintext, even for old stored cards. */
internal fun Reply.inkPreview(candidate: String? = replacement()): String {
    if (waiting) return ""
    if (candidate != null) return candidate
    val brief = answerPreview(preview.ifBlank { text }, streaming)
    return (if (start >= 0) brief.substringBefore("[替换原句]").trimEnd() else brief).ifBlank { error }
}

/** Only complete prose may be swiped into the paper. Never accept the hidden tail of an ellipsis. */
internal fun Reply.paperPhrase(): String? {
    if (chat || accepted || folded || stale || error.isNotBlank()) return null
    if (waiting) return ""
    if (start >= 0 && streaming) return ""
    if (start < 0 && text.length > 144) return null
    val raw = if (start >= 0) replacement() ?: return null else text.trim()
    if (raw.length > 144 || '\n' in raw || '\r' in raw || "```" in raw || "[替换原句]" in raw ||
        raw.startsWith("{") || raw.startsWith("[") || raw.startsWith("# ")) return null
    val stop = raw.indexOfFirst { it in "。！？!?" }
    if (stop >= 0 && raw.substring(stop + 1).any { !it.isWhitespace() && it !in "！？!?…’”」』）》】\"'" }) return null
    if (raw.isEmpty()) return if (streaming) "" else null
    if (!streaming) return raw
    // Keep a partial word, combining sequence or markup delimiter out of the laid-out phrase.
    // A completed clause and the final packet are the only layout boundaries during generation.
    val end = raw.indexOfLast { it in "，。！？；、：,!?;:" }
    return raw.substring(0, end + 1)
}

internal class AnswerLayer(private val view: PaperInput) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val prefix = Path()
    private val chars by lazy(LazyThreadSafetyMode.NONE) { BreakIterator.getCharacterInstance() }
    private val dp get() = view.densityPx
    private val style get() = view.style
    private val slots = linkedMapOf<String, Slot>()
    private val visibleRows = ArrayList<Slot>()
    private var positionedIn: Layout? = null
    private val gone = mutableListOf<Exit>()
    private val planned = mutableMapOf<String, Departure>()
    private val fling = OverScroller(view.context)
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop
    private var active: Slot? = null
    private var pressReply: Reply? = null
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
        if (row != null && !view.busy && visibleRows.singleOrNull() === row) view.replyListener(row.reply, ReplyGesture.OPEN)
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
        val reveal = InkReveal(conversational = true)
        var stops = intArrayOf(0)
        var arrived = false
        var left = 0f
        var inset = 0f
        var contact = 0f
        var settledAt = 0L
        var directWake = false
    }
    private class Exit(val slot: Slot, val effect: Departure, val typing: Boolean, val at: Long = SystemClock.uptimeMillis())

    fun nearest(offset: Int): Reply? = slots.values.minByOrNull { abs(it.reply.anchor - offset) }?.reply
    fun accessible(): Reply? = visibleRows.singleOrNull()?.reply
    internal fun candidateBounds(): RectF? {
        val row = visibleRows.singleOrNull()?.takeIf { it.painted && !it.reply.waiting && !it.reply.streaming && !it.reveal.pending } ?: return null
        return RectF(row.rect).apply { offset((view.totalPaddingLeft - view.scrollX).toFloat(), (view.totalPaddingTop - view.scrollY).toFloat()) }
    }
    fun wakeTarget(anchor: Int, out: PointF) {
        val row = slots.values.lastOrNull { it.painted && it.reply.anchor == anchor && (it.reply.streaming || it.reply.waiting) } ?: return
        val body = row.body ?: return
        out.set(row.left + 2f * dp + body.getPrimaryHorizontal(0), row.rect.top + row.inset + body.getLineBaseline(0))
    }
    fun prepare(id: String, effect: Departure) {
        // The shell also supplies a default when performing the actual delete. Preserve a fling's choice.
        if (id in slots) planned.putIfAbsent(id, if (style.departure == Departure.DISSOLVE) Departure.DISSOLVE else effect)
    }
    fun sourceChanged() {
        dirty = true
        if (active != null) resetTouch()
        view.removeCallbacks(open)
        previousTap = null
        visibleRows.clear()
    }
    fun invalidatePositions() { positionedIn = null }
    fun resize() { bind(docs, true) }

    fun bind(incoming: List<Reply>, force: Boolean) {
        if (!force && !dirty && docs == incoming) return
        val typing = dirty && !force
        val newest = incoming.lastOrNull { !it.chat && !it.accepted && !it.folded }
        if (newest != null && !force && !typing) {
            val previous = slots[newest.id]?.reply
            if (previous != null && previous.baseRevision == newest.baseRevision && previous.sequence > newest.sequence &&
                newest.streaming && !newest.stale) return
        }
        dirty = false
        docs = incoming
        val phrase = newest?.paperPhrase()
        val next = newest?.takeIf { phrase != null && it.anchor in 0..view.length() }
        if (next != null) gone.clear()
        val priorListener = slots.values.lastOrNull { it.reply.waiting }
        for (id in slots.keys.toList()) {
            if (id == next?.id) continue
            val row = slots.remove(id) ?: continue
            if (row === active) resetTouch()
            val plan = planned.remove(id)
            val effect = when {
                style.motionSample -> style.departure ?: Departure.DISSOLVE
                typing -> Departure.INK
                else -> plan ?: Departure.DISSOLVE
            }
            if (next == null && (style.motionSample || typing || plan != null) && row.painted &&
                (row.reveal.offset > 0 || row.reply.waiting) && view.canAnimate && view.motion && style.showReplies) {
                gone.clear()
                gone += Exit(row, effect, typing)
            }
        }
        if (!style.showReplies || !view.motion) gone.clear()
        if (next != null && phrase != null) {
            val reply = next
            val row = slots.getOrPut(reply.id) {
                Slot(reply).apply {
                    directWake = view.landingAt(reply.anchor)
                    if (reply.waiting && priorListener != null && !directWake) {
                        started = priorListener.started
                        arrived = priorListener.arrived
                        directWake = priorListener.directWake
                    }
                }
            }
            if (force || row.body == null || row.reply != reply || row.layoutWidth != view.availableWidth) {
                val previous = row.reply
                if (!previous.streaming && reply.streaming) row.started = SystemClock.uptimeMillis()
                row.reply = reply
                measure(row, previous, force, phrase)
            }
        }
        visibleRows.clear()
        view.refreshInk()
    }

    private fun measure(row: Slot, previous: Reply, force: Boolean, next: String) {
        val reply = row.reply
        // Token accounting, tool events and updates past the preview do not invalidate its layout.
        if (!force && row.body != null && row.layoutWidth == view.availableWidth && row.label == next &&
            previous.streaming == reply.streaming && previous.waiting == reply.waiting &&
            previous.suggestion == reply.suggestion && previous.stale == reply.stale && previous.favorite == reply.favorite &&
            previous.error == reply.error && previous.start == reply.start && previous.end == reply.end) return
        if (next != row.label) {
            row.label = next
            row.stops = chars.boundaries(next)
        }
        val size = view.textSize
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = view.typeface
            color = this@AnswerLayer.style.partner
        }
        row.layoutWidth = view.availableWidth
        row.left = 0f
        row.inset = 8 * dp
        val width = (row.layoutWidth - row.left - 4 * dp).roundToInt().coerceAtLeast(1)
        val body = StaticLayout.Builder.obtain(row.label, 0, row.label.length, paint, width)
            .setIncludePad(false).setMaxLines(3)
            .setLineSpacing((size * style.lineHeight - paint.fontSpacing).coerceAtLeast(0f), 1f)
            .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build()
        row.body = body
        val animate = view.motion && view.canAnimate &&
            (reply.streaming || previous.streaming || row.reveal.pending)
        row.reveal.update(next, row.stops, next.length, animate, SystemClock.uptimeMillis())
        row.height = max(body.height + 2 * row.inset, 48 * dp).roundToInt()
        if (previous.streaming && !reply.streaming) row.settledAt = SystemClock.uptimeMillis()
    }

    fun advanceScroll() {
        if (fling.computeScrollOffset()) view.scrollTo(0, fling.currY.coerceIn(0, scrollLimit()))
    }

    /** A caret-only frame should never walk the entire history of replies. */
    private fun positionRows(lines: Layout, screenTop: Float) {
        positionedIn = lines
        visibleRows.clear()
        val row = slots.values.singleOrNull() ?: return
        row.painted = false
        val body = row.body ?: return
        if (dirty || view.busy || body.lineCount > 2 || row.stops.size > 45 || view.availableWidth < 48 * dp) return
        val line = lines.getLineForOffset(row.reply.anchor.coerceIn(0, view.length()))
        // Never insert line-height spans or extra padding. The card remains the fallback for
        // a mid-document answer, large type, an obscured anchor or insufficient vertical room.
        if (line != lines.lineCount - 1 || lines.getLineBaseline(line) < screenTop) return
        val selected = view.selectionStart != view.selectionEnd
        if (selected && (row.reply.start != min(view.selectionStart, view.selectionEnd) ||
                row.reply.end != max(view.selectionStart, view.selectionEnd))) return
        val top = lines.getLineBottom(line) + if (selected) 30 * dp else 0f
        if (top + row.height > screenTop + view.height) return
        val width = (0 until body.lineCount).maxOf { body.getLineRight(it) }.plus(dp * 16)
            .coerceAtLeast(dp * 48).coerceAtMost(view.availableWidth.toFloat())
        row.rect.set(0f, top, width, top + row.height)
        row.painted = true
        visibleRows.add(row)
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
        val y = row.rect.top + row.inset
        val save = c.save()
        c.translate(row.left, y)
        val reveal = row.reveal
        val wasPending = reveal.pending
        reveal.advance(now)
        if (wasPending && !reveal.pending) row.settledAt = now
        if (reveal.pending) view.nextInkFrame(reveal.nextAt)
        val offset = reveal.offset
        if (reveal.pending) drawPrefix(c, body, offset) else body.draw(c)
        val paused = reply.streaming && !reveal.pending && offset > 0 && offset == row.label.length
        if (!reply.streaming && !reply.waiting && !reveal.pending && !paused) {
            if (animate && row.settledAt > 0L && now - row.settledAt < 540L) {
                val fade = 1f - smoothStep((now - row.settledAt) / 540f)
                val base = body.getLineBaseline(body.getLineForOffset(offset)) + body.paint.textSize * .15f
                val x = body.getPrimaryHorizontal(offset).coerceAtMost(body.width.toFloat()) + 2 * dp
                c.drawBreathingCaret(pen, x, base - body.paint.textSize * (.54f + .55f * fade), base,
                    style.partner, dp, fade, active, companion = true, opacity = fade)
                view.nextInkFrame()
            }
            c.restoreToCount(save)
            return
        }
        val line = body.getLineForOffset(offset)
        val xAt = body.getPrimaryHorizontal(offset)
        val looking = reply.streaming && row.label.isEmpty() && !reply.waiting
        val period = (style.breathMillis * when { reply.waiting -> 1.78f; looking -> .65f; else -> 1.39f }).roundToInt()
        val breath = breathAt(age, period, active && !paused && (looking || reply.waiting || !reveal.pending))
        val direction = body.getParagraphDirection(line)
        val x = min(xAt + 2f * dp * direction, body.width - dp * 1.5f).coerceAtLeast(dp)
        val base = body.getLineBaseline(line)
        val size = body.paint.textSize
        val arrival = when {
            row.arrived || offset > 0 -> 1f
            row.directWake -> smoothStep((age - 108L) / 72f)
            reply.waiting -> smoothStep(age / 680f)
            else -> smoothStep(age / 180f)
        }
        row.arrived = arrival == 1f
        val bottom = base + size * .15f - (if (looking && active) 3 * dp * breath else 0f)
        val length = when {
            paused -> .43f
            reply.waiting -> 1.15f
            looking -> .48f + .62f * breath
            else -> 1.16f
        }
        val top = bottom - size * length * arrival
        if ((!row.arrived || active && !paused && !reveal.pending) && !c.quickReject(x - 4 * dp, bottom - size * 1.16f, x + 4 * dp, bottom)) {
            view.nextInkFrame()
        }
        if (paused) {
            pen.color = style.partner.opacity(.76f)
            c.drawRoundRect(x - dp, top, x + dp, bottom, dp, dp, pen)
            c.drawRoundRect(x + dp * 2, top, x + dp * 4, bottom, dp, dp, pen)
        } else if (arrival > 0f) {
            c.drawBreathingCaret(pen, x, top, bottom, style.partner, if (reply.waiting) dp * .8f else dp,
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
        val labels = listOf(when {
            active?.reply?.canReplace() == true -> "替换"
            active?.reply?.streaming == true -> "展开"
            else -> "采纳"
        }, "收藏", "删除")
        val h = 56 * dp
        val top = screenTop + view.height - h - dp * 8
        val step = view.availableWidth / 3f
        pen.color = style.background
        c.drawRoundRect(0f, top, step * 3, top + h, dp * 18, dp * 18, pen)
        pen.textSize = min(view.textSize * .8f, step * .4f)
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
        val duration = if (exit.typing) 185f else when (exit.effect) {
            Departure.REWIND -> 590f
            Departure.SHATTER, Departure.DUST -> 510f
            Departure.INK -> if (row.reply.waiting) 190f else 360f
            Departure.DISSOLVE -> if (row.reply.waiting) 190f else 300f
        }
        val t = ((now - exit.at) / duration).coerceAtLeast(0f)
        if (t >= 1f) return false
        val save = c.save()
        // Reflow and multi-line commits can cover the entire former candidate.
        view.layout?.let { c.clipOutRect(-view.paddingLeft.toFloat(), 0f, view.width.toFloat(), it.height.toFloat()) }
        c.translate(row.left, bounds.top + row.inset)
        if (row.reply.waiting) {
            val fade = 1f - smoothStep(t)
            val base = body.getLineBaseline(0) + body.paint.textSize * .15f
            c.drawBreathingCaret(pen, (2 - 12 * t) * dp, base - body.paint.textSize * 1.15f * fade, base,
                style.partner, .8f * dp, fade, style.breathing, companion = true, opacity = fade)
            c.restoreToCount(save)
            return true
        }
        val original = body.paint.alpha
        body.paint.alpha = (original * (1f - smoothStep(t))).roundToInt()
        val clipped = row.reveal.pending && exit.effect != Departure.REWIND
        if (clipped) body.getSelectionPath(0, row.reveal.offset, prefix)
        fun drawSnapshot() {
            // Apply the mask in local coordinates after the fragment's transform.
            if (!clipped || c.clipPath(prefix)) body.draw(c)
        }
        when (exit.effect) {
            Departure.DISSOLVE -> {
                val x = row.contact.coerceIn(0f, bounds.width())
                val radius = max(x, bounds.width() - x) * smoothStep(t)
                c.clipOutRect(x - radius, 0f, x + radius, body.height.toFloat())
                drawSnapshot()
            }
            Departure.INK -> {
                val offset = row.reveal.rewind(smoothStep(t))
                drawPrefix(c, body, offset)
                val x = body.getPrimaryHorizontal(offset) + (2 - 12 * smoothStep(t)) * dp
                val base = body.getLineBaseline(body.getLineForOffset(offset)) + body.paint.textSize * .15f
                c.drawBreathingCaret(pen, x, base - body.paint.textSize, base, style.partner, dp, 1f - t,
                    style.breathing, companion = true, opacity = 1f - t)
            }
            Departure.REWIND -> {
                val end = row.reveal.rewind(smoothStep(t))
                val line = body.getLineForOffset(end)
                val x = body.getPrimaryHorizontal(end)
                val top = body.getLineTop(line).toFloat()
                val bottom = body.getLineBottom(line).toFloat()
                drawPrefix(c, body, end)
                pen.color = style.partner.opacity(1f - t)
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
            if (view.busy || e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS || e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) return false
            val hit = visibleRows.firstOrNull { it.painted && it.rect.contains(e.x + view.scrollX - view.totalPaddingLeft, e.y + view.scrollY - view.totalPaddingTop) }
                ?: return false
            active = hit
            pressReply = hit.reply
            hit.contact = e.x + view.scrollX - view.totalPaddingLeft
            downX = e.x; downY = e.y; lastY = e.y; lastTime = e.eventTime
            velocity = 0f
            if (previousTap !== hit) {
                view.removeCallbacks(open)
                previousTap = null
            }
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
                shiftX = e.x - downX
                shiftY = e.y - downY
                val reply = row.reply
                val distance = view.availableWidth
                val adopt = when {
                    pressReply?.text != reply.text || pressReply?.streaming == true -> ReplyGesture.OPEN
                    reply.waiting || reply.streaming || row.reveal.pending -> ReplyGesture.OPEN
                    reply.canReplace() -> ReplyGesture.REPLACE
                    else -> ReplyGesture.ACCEPT
                }
                val chosen = when {
                    scrolling || view.busy -> null
                    dragging && max(abs(shiftX), abs(shiftY)) > slop && e.y > view.height - dp * 80 -> when (((e.x - view.paddingLeft) * 3 / distance).toInt().coerceIn(0, 2)) {
                        0 -> adopt
                        1 -> ReplyGesture.COLLECT
                        else -> ReplyGesture.DELETE
                    }
                    dragging -> ReplyGesture.MENU
                    abs(shiftY) > abs(shiftX) && abs(shiftY) > slop -> null
                    shiftX < -distance * .52f -> ReplyGesture.DELETE
                    shiftX < -dp * 56 -> ReplyGesture.RETRY
                    shiftX > dp * 56 -> adopt
                    abs(shiftX) >= slop || abs(shiftY) >= slop -> null
                    row.reveal.pending || reply.streaming -> ReplyGesture.OPEN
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
                        prepare(reply.id, effect)
                        view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                    }
                    view.replyListener(reply, chosen)
                } else if (!view.busy && abs(shiftX) < slop && abs(shiftY) < slop) {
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
        pressReply = null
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
        slots.clear(); planned.clear()
    }
}

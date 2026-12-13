package io.github.mangi.eta.mean.editor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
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
    private val actionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SANS_SERIF }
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
        val reveal = InkReveal(conversational = true)
        var stops = intArrayOf(0)
        var arrived = false
        var left = 0f
        var inset = 0f
        var actions = false
        var replaceEnd = 0f
        var expandEnd = 0f
        var actionSize = 0f
        var settledAt = 0L
        var directWake = false
    }
    private class Exit(val slot: Slot, val effect: Departure, val typing: Boolean, val at: Long = SystemClock.uptimeMillis())

    fun nearest(offset: Int): Reply? = slots.values.minByOrNull { abs(it.reply.anchor - offset) }?.reply
    fun wakeTarget(anchor: Int, out: PointF) {
        val row = slots.values.lastOrNull { it.painted && it.reply.anchor == anchor && (it.reply.streaming || it.reply.waiting) } ?: return
        val body = row.body ?: return
        out.set(row.left + 2f * dp + body.getPrimaryHorizontal(0), row.rect.top + row.inset + body.getLineBaseline(0))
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
        val typing = dirty && !force
        dirty = false
        docs = incoming
        val next = incoming.filterNot { it.chat || it.accepted || it.folded }
        val retained = next.mapTo(mutableSetOf()) { it.id }
        val text = view.editableText
        val layout = view.layout
        val top = layout?.getLineForVertical((view.scrollY - view.paddingTop).coerceAtLeast(0)) ?: 0
        val anchor = layout?.getLineStart(top) ?: 0
        val was = layout?.getLineTop(top) ?: 0
        groups.clear()
        gone.removeAll { it.slot.reply.id in retained }
        val priorListener = slots.values.lastOrNull { it.reply.waiting }
        val continuedListening = next.any { it.waiting }
        for (id in slots.keys.toList()) {
            if (id in retained) continue
            val row = slots.remove(id) ?: continue
            if (row === active) resetTouch()
            val effect = planned.remove(id) ?: style.departure ?: if (row.reply.waiting || row.reply.suggestion) Departure.INK else Departure.DISSOLVE
            val replacedByPen = row.reply.waiting && (continuedListening || next.any { it.anchor == row.reply.anchor && it.streaming })
            if (!replacedByPen && row.painted && (row.reveal.offset > 0 || row.reply.waiting) && view.canAnimate && view.motion && style.showReplies) {
                if (gone.size >= 3) gone.removeAt(0)
                gone += Exit(row, effect, typing)
            }
        }
        if (!style.showReplies || !view.motion) gone.clear()
        for (reply in next) {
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
        val candidate = reply.replacement()
        val message = reply.inkPreview(candidate)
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
            previous.suggestion == reply.suggestion && previous.stale == reply.stale && previous.favorite == reply.favorite &&
            previous.error == reply.error && previous.start == reply.start && previous.end == reply.end) return
        if (next != row.label) {
            row.label = next
            row.stops = chars.boundaries(next)
        }
        val editable = candidate != null
        val size = view.textSize * if (reply.suggestion || editable) 1f else .94f
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = view.typeface
            val palette = this@AnswerLayer.style
            color = when {
                reply.stale -> palette.ink.opacity(.65f)
                reply.error.isNotBlank() -> palette.ink.opacity(.78f)
                reply.suggestion -> palette.partner.opacity(.79f)
                else -> palette.partner
            }
        }
        row.layoutWidth = view.availableWidth
        row.left = if (editable || reply.favorite) 14 * dp else 0f
        row.inset = if (editable) 20 * dp else 10 * dp
        val width = (row.layoutWidth - row.left - 4 * dp).roundToInt().coerceAtLeast(1)
        val count = if (reply.suggestion) 2 else 3
        val body = StaticLayout.Builder.obtain(row.label, 0, row.label.length, paint, width)
            .setIncludePad(false).setMaxLines(count).setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing((size * 1.78f - paint.fontSpacing).coerceAtLeast(0f), 1f)
            .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build()
        row.body = body
        val last = body.lineCount - 1
        val finalOffset = if (body.getEllipsisCount(last) > 0) body.getLineStart(last) + body.getEllipsisStart(last)
            else body.getLineEnd(last).coerceAtMost(row.label.length)
        val animate = view.motion && view.canAnimate && reply.error.isEmpty() &&
            (reply.streaming || previous.streaming || row.reveal.pending)
        row.reveal.update(next, row.stops, finalOffset, animate)
        row.actionSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f, view.resources.displayMetrics)
        actionPaint.textSize = row.actionSize
        row.replaceEnd = row.left + max(48f * dp, actionPaint.measureText("替换原句") + 20 * dp)
        row.expandEnd = row.replaceEnd + max(48f * dp, actionPaint.measureText("展开") + 20 * dp)
        row.actions = editable && body.getEllipsisCount(last) == 0 && row.expandEnd + 48 * dp <= row.layoutWidth &&
            row.actionSize < 30 * dp && message == next
        val reserve = if (reply.streaming && !reply.suggestion && !reply.waiting) size * 2.8f else size * 1.2f
        val gutter = if (row.actions) 52f * dp else 10f * dp
        row.height = (max(body.height.toFloat(), reserve) + row.inset + gutter).roundToInt().coerceAtLeast((48 * dp).roundToInt())
        if (previous.streaming && !reply.streaming) row.settledAt = SystemClock.uptimeMillis()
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
        val y = row.rect.top + row.inset
        if (row.left > 0f) {
            pen.color = style.partner
            val h = min(body.height.toFloat(), body.paint.textSize * 1.18f)
            c.drawRoundRect(0f, y, dp * 2.4f, y + h, dp * 1.2f, dp * 1.2f, pen)
        }
        val save = c.save()
        c.translate(row.left, y)
        val reveal = row.reveal
        val wasPending = reveal.pending
        reveal.advance(now)
        if (wasPending && !reveal.pending) row.settledAt = now
        if (reveal.pending) view.nextInkFrame(reveal.nextAt)
        val offset = reveal.offset
        if (reveal.pending) drawPrefix(c, body, offset) else body.draw(c)
        val paused = reply.error.isNotBlank() && !reply.streaming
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
            if (row.actions) drawActions(c, row)
            return
        }
        val line = body.getLineForOffset(offset)
        val xAt = body.getPrimaryHorizontal(offset)
        val looking = reply.streaming && row.label.isEmpty() && !reply.waiting
        val period = (style.breathMillis * when { reply.waiting -> 1.78f; looking -> .65f; else -> 1.39f }).roundToInt()
        val breath = breathAt(age, period, active && !paused && (looking || reply.waiting || !reveal.pending))
        if (looking) {
            if (age < 1100L) view.nextInkFrame(row.started + 1100L)
            else {
                val fade = if (animate) smoothStep((age - 1100L) / 380f) else 1f
                if (fade < 1f) view.nextInkFrame()
                pen.color = style.partner.opacity((.035f + .033f * breath) * fade)
                for (i in 0..1) {
                    val top = body.paint.textSize * (.36f + i * 1.39f)
                    c.drawRoundRect(10 * dp, top, body.width * if (i == 0) .62f else .38f, top + body.paint.textSize * .43f, dp * 4, dp * 4, pen)
                }
            }
        }
        val direction = body.getParagraphDirection(line)
        val x = min(xAt + 2f * dp * direction, body.width - dp * 1.5f).coerceAtLeast(dp)
        val base = body.getLineBaseline(line)
        val size = body.paint.textSize
        val arrival = when {
            row.arrived || offset > 0 -> 1f
            row.directWake -> smoothStep((age - 116L) / 83f)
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

    private fun drawActions(c: Canvas, row: Slot) {
        val middle = row.rect.bottom - 26 * dp
        actionPaint.textSize = row.actionSize
        actionPaint.color = style.accent
        val baseline = middle - (actionPaint.ascent() + actionPaint.descent()) / 2f
        c.drawText("替换原句", row.left, baseline, actionPaint)
        actionPaint.color = style.ink.opacity(.68f)
        c.drawText("展开", row.replaceEnd, baseline, actionPaint)
        val x = row.expandEnd + 24 * dp
        actionPaint.strokeWidth = 1.3f * dp
        c.drawLine(x - 4 * dp, middle - 4 * dp, x + 4 * dp, middle + 4 * dp, actionPaint)
        c.drawLine(x + 4 * dp, middle - 4 * dp, x - 4 * dp, middle + 4 * dp, actionPaint)
    }

    private fun actionAt(row: Slot, x: Float, y: Float): ReplyGesture? {
        if (!row.actions || row.reveal.pending || y < row.rect.bottom - 50 * dp || y >= row.rect.bottom) return null
        return when {
            x < 0 -> null
            x < row.replaceEnd - 6 * dp -> ReplyGesture.REPLACE
            x < row.expandEnd -> ReplyGesture.OPEN
            x < row.expandEnd + 48 * dp -> ReplyGesture.DELETE
            else -> null
        }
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
        val duration = if (exit.typing) 185f else when (exit.effect) {
            Departure.REWIND -> 590f
            Departure.SHATTER, Departure.DUST -> 510f
            Departure.INK -> if (row.reply.waiting) 190f else 360f
            Departure.DISSOLVE -> if (row.reply.waiting) 190f else 300f
        }
        val t = ((now - exit.at) / duration).coerceAtLeast(0f)
        if (t >= 1f) return false
        val save = c.save()
        if (exit.typing && view.selectionEnd in 0..view.length()) {
            // A newly typed line takes precedence over a fading answer in the same place.
            val lines = view.layout
            if (lines != null) {
                val line = lines.getLineForOffset(view.selectionEnd)
                val top = lines.getLineTop(line).toFloat()
                val bottom = lines.getLineBottom(line).toFloat()
                if (top >= bounds.top - 2 * dp && bottom > bounds.top) {
                    c.clipOutRect(0f, top, bounds.right, bottom)
                }
            }
        }
        c.translate(row.left, bounds.top + row.inset)
        if (row.reply.waiting) {
            val fade = 1f - smoothStep(t)
            val base = body.getLineBaseline(0) + body.paint.textSize * .15f
            c.drawBreathingCaret(pen, 2 * dp, base - body.paint.textSize * 1.15f * fade, base,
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
            Departure.DISSOLVE -> { c.translate(0f, -dp * t * 4); drawSnapshot() }
            Departure.INK -> {
                val offset = row.reveal.rewind(smoothStep(t))
                drawPrefix(c, body, offset)
                val x = body.getPrimaryHorizontal(offset) + 2 * dp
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
                val tap = if (!dragging && !scrolling && abs(shiftX) < slop && abs(shiftY) < slop) {
                    val x = e.x - view.totalPaddingLeft
                    val dy = view.scrollY - view.totalPaddingTop
                    actionAt(row, x, e.y + dy)?.takeIf { it == actionAt(row, downX - view.totalPaddingLeft, downY + dy) }
                } else null
                val chosen = when {
                    scrolling -> null
                    tap != null -> tap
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
                            tap != null -> Departure.DISSOLVE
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

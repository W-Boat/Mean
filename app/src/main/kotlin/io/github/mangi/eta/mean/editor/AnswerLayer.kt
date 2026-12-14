package io.github.mangi.eta.mean.editor

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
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
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.OverScroller
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.shell.answerChoices
import io.github.mangi.eta.mean.shell.answerPreview
import io.github.mangi.eta.mean.shell.editCandidate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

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
    if (!streaming && inkChoice >= 0) return answerChoices().getOrNull(inkChoice)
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

/** Only a reading aid. The caller must never offer adoption for a summary. */
internal fun Reply.inkSummary(): String? {
    if (chat || waiting || accepted || folded || stale || error.isNotBlank() || start >= 0 || inkChoice >= 0) return null
    if (streaming) return ""
    val prose = text.take(1024).trimStart()
    if (prose.startsWith('{') || prose.startsWith('[') || prose.startsWith('#') ||
        "```" in prose || "[替换原句]" in prose) return null
    return prose.substringBefore('\n').substringBefore('\r').trimEnd().takeUnless { it.isEmpty() }?.let {
        if (it.length < text.trim().length) "$it…" else it
    }
}

internal class AnswerLayer(private val view: PaperInput) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val prefix = Path()
    private val chars by lazy(LazyThreadSafetyMode.NONE) { BreakIterator.getCharacterInstance() }
    private val dp get() = view.densityPx
    private val style get() = view.style
    private val slots = ArrayList<Slot>()
    private val visibleRows = ArrayList<Slot>()
    private var positionedIn: Layout? = null
    private val gone = mutableListOf<Exit>()
    private val planned = mutableMapOf<String, Departure>()
    private val fling = OverScroller(view.context)
    private val slop get() = 6f * dp
    private val pace get() = inkPace(style.speed)
    private val soften by lazy(LazyThreadSafetyMode.NONE) { Array(5) { n ->
        if (n == 0) null else BlurMaskFilter(dp * 2.1f * n / 4, BlurMaskFilter.Blur.NORMAL)
    } }
    private val feather by lazy(LazyThreadSafetyMode.NONE) { BlurMaskFilter(7f * dp, BlurMaskFilter.Blur.NORMAL) }
    private var owner: String? = null
    private var choice = 0
    private var hoverAmount = 0f
    private var hoverFrom = 0f
    private var hoverAt = 0L
    private var held = false
    private var moved = false
    private var pointer = -1
    private var consumeUntilUp = false
    private var active: Slot? = null
    private var pressReply: Reply? = null
    private var scrolling = false
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var velocity = 0f
    private var lastTime = 0L
    private var shiftX = 0f
    private var shiftY = 0f
    private var docs: List<Reply> = emptyList()
    private val lift = Runnable {
        val row = active ?: return@Runnable
        if (held || moved || view.busy || row !in visibleRows || row.reply != pressReply || row.reply.streaming) return@Runnable
        held = true
        if (style.haptic) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        deliver(row, if (row.reply.waiting) ReplyGesture.QUIET_END else ReplyGesture.FOLLOW)
    }

    private class Slot(var reply: Reply, val pick: Int) {
        val rect = RectF()
        var body: StaticLayout? = null
        var height = 0f
        var started = SystemClock.uptimeMillis()
        var layoutWidth = 0
        var label = ""
        var painted = false
        val reveal = InkReveal()
        var stops = intArrayOf(0)
        var groups = intArrayOf(0)
        var baseline = floatArrayOf()
        var edge = floatArrayOf()
        var masks = emptyArray<Path>()
        var arrived = false
        var inset = 0f
        var directWake = false
        var slide = 0f
        var releaseAt = 0L
        var releaseFrom = 0f
        var selectedAt = 0L
        var firstGroup = 0
        var totalGroups = 0
        var penHandoff = Long.MAX_VALUE
        var adoption = false
        var summary = false
        val shown get() = if (pick < 0) reply else reply.copy(inkChoice = pick)
    }
    private class Exit(val slot: Slot, val effect: Departure, val typing: Boolean, val blend: Boolean, val at: Long)

    fun nearest(offset: Int): Reply? = slots.getOrNull(choice)?.shown ?: slots.minByOrNull { abs(it.reply.anchor - offset) }?.shown
    val hasChoices get() = visibleRows.size > 1
    fun cycleChoice(): Boolean {
        if (!hasChoices || view.busy) return false
        choose(visibleRows[(choice + 1) % visibleRows.size])
        return true
    }
    private fun choose(row: Slot) {
        if (row.pick < 0 || row.pick == choice) return
        choice = row.pick
        row.selectedAt = SystemClock.uptimeMillis()
        view.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        view.refreshInk()
    }
    fun accessible(): Reply? = visibleRows.getOrNull(choice)?.shown
    fun visibleLabel(): String = visibleRows.getOrNull(choice)?.label.orEmpty()
    internal fun candidateBounds(): RectF? {
        val row = visibleRows.getOrNull(choice)?.takeIf { it.painted && !it.summary && !it.reply.waiting && !it.reply.streaming && !it.reveal.pending } ?: return null
        return RectF(row.rect).apply { offset((view.totalPaddingLeft - view.scrollX).toFloat(), (view.totalPaddingTop - view.scrollY).toFloat()) }
    }
    fun wakeTarget(anchor: Int, out: PointF) {
        val row = slots.lastOrNull { it.painted && it.reply.anchor == anchor && (it.reply.streaming || it.reply.waiting) } ?: return
        val body = row.body ?: return
        out.set(dp + body.getPrimaryHorizontal(0), row.rect.top + row.inset + body.getLineBaseline(0))
    }
    fun prepare(id: String, effect: Departure) {
        if (slots.any { it.reply.id == id }) planned.putIfAbsent(id, effect)
    }
    fun sourceChanged() {
        if (active != null) resetTouch()
        // Disarm before notifying the shell, even if another IME batch delays the next bind.
        if (visibleRows.isNotEmpty() && view.canAnimate && view.motion && !view.promptActive) {
            gone.clear()
            val now = SystemClock.uptimeMillis()
            for (row in visibleRows) gone += Exit(row, Departure.DISSOLVE, typing = true, blend = false, at = now)
        }
        docs = emptyList()
        slots.clear()
        planned.clear()
        visibleRows.clear()
        hoverFrom = 0f
        hoverAmount = 0f
    }
    fun invalidatePositions() { positionedIn = null }
    fun resize() { bind(docs, true) }

    fun bind(incoming: List<Reply>, force: Boolean) {
        if (owner != view.idOfPaper) {
            dispose()
            owner = view.idOfPaper
        }
        if (!force && docs == incoming) return
        val newest = incoming.lastOrNull { !it.chat && !it.accepted && !it.folded }?.takeIf {
            !it.stale && it.error.isEmpty() && it.anchor in 0..view.length()
        }
        val previous = slots.firstOrNull()?.reply
        if (!force && previous != null && newest != null && newest.id == previous.id &&
            previous.baseRevision == newest.baseRevision && previous.sequence > newest.sequence && newest.streaming) return
        docs = incoming
        val options = newest?.takeUnless { it.streaming || it.waiting }?.answerChoices().orEmpty()
        val phrase = if (options.isEmpty()) newest?.paperPhrase() else null
        // A card is always available for longer choices. Never expose a swipe on truncated text.
        val labels = when {
            options.isEmpty() -> listOfNotNull(phrase ?: newest?.inkSummary())
            else -> options
        }
        val now = SystemClock.uptimeMillis()
        val changed = newest == null || previous == null || newest.id != previous.id || labels.size != slots.size ||
            previous.baseRevision != newest.baseRevision || options.isNotEmpty() && previous.text != newest.text ||
            slots.isNotEmpty() && slots[0].label.isEmpty() != labels[0].isEmpty()
        val animate = style.showReplies && view.motion && view.canAnimate
        if (!animate || force && slots.isEmpty() || view.promptActive) gone.clear()
        if (changed && previous != null) {
            val plan = planned.remove(previous.id)
            if (animate && !view.promptActive) {
                gone.clear()
                val effect = if (style.motionSample) style.departure ?: Departure.DISSOLVE else plan ?: Departure.DISSOLVE
                for (row in slots) if (row.painted) {
                    row.adoption = row.adoption || incoming.any { it.id == previous.id && it.accepted }
                    gone += Exit(row, effect, false, newest != null && plan == null && !style.motionSample, now)
                }
            }
            if (active != null) resetTouch()
            slots.clear()
            hoverAmount = 0f
            hoverFrom = 0f
        }
        if (newest != null && labels.isNotEmpty()) {
            if (changed || previous?.inkChoice != newest.inkChoice) choice = newest.inkChoice.coerceIn(labels.indices)
            for ((i, label) in labels.withIndex()) {
                val row = slots.getOrNull(i) ?: Slot(newest, if (options.isEmpty()) -1 else i).also {
                    it.directWake = view.landingAt(newest.anchor)
                    it.selectedAt = now
                    slots += it
                }
                if (row.reply != newest && row === active) resetTouch()
                row.reply = newest
                row.summary = options.isEmpty() && phrase == null
                if (label != row.label) {
                    val stops = chars.boundaries(label)
                    row.label = if (stops.lastIndex > 82) label.substring(0, stops[80]) + "…" else label
                    row.stops = if (row.label === label) stops else chars.boundaries(row.label)
                    row.groups = inkGroups(row.label, row.stops)
                }
                if (row.label != label || row.stops.lastIndex > 44) row.summary = true
            }
            var start = now + (45 * pace).roundToLong()
            val count = slots.sumOf { it.groups.lastIndex }
            var first = 0
            for (row in slots) {
                row.firstGroup = first
                row.totalGroups = count
                first += row.groups.lastIndex
                if (force || row.body?.text != row.label || row.layoutWidth != view.availableWidth ||
                    previous?.suggestion != newest.suggestion) measure(row, now, start, count, animate)
                start = row.reveal.tail + (80 * pace).roundToLong()
                row.penHandoff = if (first == count) Long.MAX_VALUE else start - (53 * pace).roundToLong()
            }
        }
        visibleRows.clear()
        view.refreshInk()
    }

    private fun measure(row: Slot, now: Long, start: Long, count: Int, animate: Boolean) {
        val size = view.textSize
        val paint = TextPaint(view.paint).apply {
            letterSpacing = .036f
            val ink = this@AnswerLayer.style
            color = if (row.reply.suggestion) Color.valueOf(ink.partner).let { p ->
                val paper = Color.valueOf(ink.background)
                Color.rgb(.7f * p.red() + .3f * paper.red(), .7f * p.green() + .3f * paper.green(), .7f * p.blue() + .3f * paper.blue())
            } else ink.partner
        }
        row.layoutWidth = view.availableWidth
        val width = (row.layoutWidth - 2 * dp).roundToInt().coerceAtLeast(1)
        val body = StaticLayout.Builder.obtain(row.label, 0, row.label.length, paint, width)
            .setIncludePad(false).setMaxLines(7)
            .setLineSpacing((size * style.lineHeight - paint.fontSpacing).coerceAtLeast(0f), 1f)
            .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build()
        row.body = body
        row.height = maxOf(body.height.toFloat(), size * style.lineHeight * body.lineCount, 48f * dp)
        row.inset = (row.height - body.height) * .5f
        if (body.lineCount > 6) return
        val n = row.groups.lastIndex
        row.baseline = FloatArray(n)
        row.edge = FloatArray(n)
        row.masks = Array(n) { i ->
            val end = row.groups[i + 1]
            val line = body.getLineForOffset(end - 1)
            row.baseline[i] = body.getLineBaseline(line).toFloat()
            row.edge[i] = (if (body.getLineForOffset(end) != line) {
                if (body.getParagraphDirection(line) > 0) body.getLineRight(line) else body.getLineLeft(line)
            } else body.getPrimaryHorizontal(end)) + dp * body.getParagraphDirection(line)
            Path().also { body.getSelectionPath(row.groups[i], end, it) }
        }
        row.reveal.update(row.label, row.groups, row.label.length, animate, now, start, pace, count, body::getLineForOffset)
    }

    fun advanceScroll() {
        if (fling.computeScrollOffset()) view.scrollTo(0, fling.currY.coerceIn(0, scrollLimit()))
    }

    /** A caret-only frame should never walk the entire history of replies. */
    private fun positionRows(lines: Layout, screenTop: Float) {
        positionedIn = lines
        visibleRows.clear()
        val row = slots.firstOrNull() ?: return
        for (slot in slots) slot.painted = false
        if (view.busy || view.availableWidth < 48 * dp || slots.any { (it.body?.lineCount ?: 7) > 6 }) return
        val line = lines.getLineForOffset(row.reply.anchor.coerceIn(0, view.length()))
        // Never insert line-height spans or extra padding. The card remains the fallback for
        // a mid-document answer, large type, an obscured anchor or insufficient vertical room.
        if (line != lines.lineCount - 1 || lines.getLineBaseline(line) < screenTop) return
        val selected = view.selectionStart != view.selectionEnd
        if (selected && (row.reply.start != minOf(view.selectionStart, view.selectionEnd) ||
                row.reply.end != maxOf(view.selectionStart, view.selectionEnd))) return
        var top = lines.getLineBottom(line) + if (selected) 30 * dp else 0f
        for (slot in slots) {
            if (top + slot.height > screenTop + view.height) return
            val body = slot.body ?: return
            val width = when {
                slot.label.isEmpty() -> 48 * dp
                slots.size == 1 -> view.availableWidth.toFloat()
                else -> (0 until body.lineCount).maxOf { body.getLineRight(it) }.coerceAtLeast(48 * dp)
            }
            slot.rect.set(0f, top, width, top + slot.height)
            top += slot.height + view.textSize * .32f
        }
        for (slot in slots) { slot.painted = true; visibleRows.add(slot) }
    }

    fun draw(canvas: Canvas, lines: Layout, now: Long) {
        if (!fling.isFinished) view.nextInkFrame()
        val screenTop = (view.scrollY - view.totalPaddingTop).toFloat()
        if (positionedIn !== lines) positionRows(lines, screenTop)
        if (visibleRows.isEmpty() && gone.isEmpty()) return
        val animate = view.canAnimate && view.motion
        val proximity = if (animate) hoverAt(now) else 0f
        if (animate && proximity != hoverAmount) view.nextInkFrame()
        for (i in visibleRows.indices) {
            val row = visibleRows[i]
            if (!animate) {
                row.reveal.finish()
                row.arrived = true
            }
            val save = canvas.save()
            if (row.releaseAt > 0L) {
                val t = if (animate) inkEase((now - row.releaseAt) / (238f * pace)) else 1f
                row.slide = row.releaseFrom * (1f - t)
                if (t < 1f) view.nextInkFrame() else row.releaseAt = 0L
            }
            canvas.translate(row.slide * .66f - 9f * dp * proximity, 0f)
            val alpha = (1f - .22f * proximity) * (1f - abs(row.slide) / (235f * dp)).coerceAtLeast(.25f)
            if (hasChoices && (choice == i || row.slide > 48f * dp)) {
                val t = if (animate) inkEase((now - row.selectedAt) / (300 * pace), .22f, .87f, .17f) else 1f
                pen.color = style.accent.opacity(.095f * t * alpha)
                canvas.drawRoundRect(-4f * dp, row.rect.top + .12f * row.height,
                    (row.rect.width() + 8f * dp) * t - 4f * dp, row.rect.bottom - .09f * row.height, 6f * dp, 6f * dp, pen)
                if (t < 1f) view.nextInkFrame()
            }
            paintRow(canvas, row, now, animate, alpha)
            canvas.restoreToCount(save)
        }
        if (!animate) gone.clear()
        if (gone.isEmpty()) return
        val iter = gone.iterator()
        while (iter.hasNext()) {
            val item = iter.next()
            if (item.slot.rect.bottom >= screenTop && item.slot.rect.top <= screenTop + view.height &&
                exiting(canvas, item, now)) view.nextInkFrame() else iter.remove()
        }
    }

    private fun paintRow(c: Canvas, row: Slot, now: Long, animate: Boolean, alpha: Float) {
        val body = row.body ?: return
        c.translate(0f, row.rect.top + row.inset)
        if (row.label.isEmpty()) {
            val age = (now - row.started).coerceAtLeast(0)
            val waiting = row.reply.streaming
            val pulse = if (animate && style.breathing) partnerPulse(age, waiting) else 0f
            val enter = when {
                row.arrived || waiting -> 1f
                row.directWake -> inkEase((age / pace - 108f) / 76f)
                else -> inkEase(age / (410f * pace))
            }
            row.arrived = enter >= 1f
            val bottom = body.getLineBaseline(0) + body.paint.textSize * .15f
            val length = body.paint.textSize * 1.08f * (if (waiting) 1f - .46f * pulse else 1f)
            val x = if (row.directWake) 0f else -12f * dp * (1f - enter)
            pen.color = style.accent.opacity(alpha * enter * (1f - (if (waiting) .64f else .68f) * pulse))
            c.drawRoundRect(x, bottom - length, x + 2f * dp, bottom, dp, dp, pen)
            if (row.reply.waiting && row.reply.preview == "好。" && age < 1700L) {
                pen.color = style.partner.opacity(alpha * enter)
                pen.typeface = body.paint.typeface
                pen.textSize = body.paint.textSize
                c.drawText("好。", x + 8f * dp, body.getLineBaseline(0).toFloat(), pen)
                view.nextInkFrame(row.started + 1700L)
            }
            if (animate && (!row.arrived || style.breathing)) view.nextInkFrame()
            return
        }
        val reveal = row.reveal
        reveal.advance(now)
        val entry = if (row.firstGroup == 0) 45f * pace else 25f * pace
        val original = body.paint.alpha
        body.paint.alpha = (original * alpha).roundToInt()
        if (!reveal.pending) body.draw(c) else {
            drawPrefix(c, body, reveal.offset)
            for (i in reveal.settled until reveal.size) {
                if (reveal.onset(i) >= now) break
                val opacity = reveal.opacity(i, now)
                group(c, row, body, i, alpha * opacity, 1f - opacity)
            }
            view.nextInkFrame(maxOf(now, reveal.onset(reveal.settled) - entry.roundToLong()))
        }
        body.paint.alpha = original
        val penEnd = minOf(row.penHandoff, reveal.penEnd)
        if (!animate || now >= penEnd || now < reveal.onset(0) - entry.roundToLong()) return
        var i = reveal.settled
        while (i < reveal.size && reveal.onset(i) <= now) i++
        val k = (i - 1).coerceAtLeast(0)
        var base = row.baseline[k]
        var x = row.edge[k]
        val light = when {
            i == 0 -> (1f - (reveal.onset(0) - now) / entry).coerceIn(0f, 1f).also { x *= it }
            i == reveal.size -> (penEnd - now).toFloat() / (penEnd - reveal.onset(k))
            else -> {
                val span = (reveal.onset(i) - reveal.onset(k)).toFloat().coerceAtLeast(1f)
                val remaining = (reveal.onset(i) - now) / pace
                when {
                    row.baseline[i] == base -> {
                        x += (row.edge[i] - x) * ((now - reveal.onset(k)) / span)
                        1f
                    }
                    remaining > 53f -> (remaining - 53f) / (span / pace - 53f).coerceAtLeast(1f)
                    remaining > 25f -> 0f
                    else -> {
                        base = row.baseline[i]
                        x = dp + (row.edge[i] - dp) * (1f - remaining / 25f)
                        1f - remaining / 25f
                    }
                }
            }
        }
        val bottom = base + body.paint.textSize * .15f
        pen.color = style.accent.opacity(alpha * .86f * light)
        c.drawRoundRect(x, bottom - body.paint.textSize, x + 2 * dp, bottom, dp, dp, pen)
        view.nextInkFrame()
    }

    private fun group(c: Canvas, row: Slot, body: StaticLayout, i: Int, opacity: Float, blur: Float) {
        if (opacity <= 0f) return
        val save = c.save()
        if (c.clipPath(row.masks[i])) {
            body.paint.alpha = (255f * opacity.coerceIn(0f, 1f)).roundToInt()
            body.paint.maskFilter = soften[(blur.coerceIn(0f, 1f) * 4f).roundToInt()]
            body.draw(c)
            body.paint.maskFilter = null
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

    private fun exiting(c: Canvas, exit: Exit, now: Long): Boolean {
        val row = exit.slot
        val body = row.body ?: return false
        val bounds = row.rect
        val duration = when {
            row.adoption -> 165f
            exit.typing -> 295f
            exit.blend -> 144f
            exit.effect == Departure.REWIND -> 310f
            else -> 325f
        }
        val elapsed = (now - exit.at).coerceAtLeast(0L) / pace
        val t = elapsed / duration
        val light = exit.typing && row.firstGroup == 0 && elapsed < duration + 55f
        if (t >= 1f && !light) return false
        val save = c.save()
        // Reflow and multi-line commits can cover the entire former candidate.
        view.layout?.let { c.clipOutRect(-view.paddingLeft.toFloat(), 0f, view.width.toFloat(), it.height.toFloat()) }
        if (light) {
            val phase = inkEase(elapsed / (duration + 55f))
            val x = maxOf(4f * dp - view.totalPaddingLeft, -12f * dp) + (9f - 14f * phase) * dp
            val y = bounds.top + .36f * bounds.height()
            val w = 7f * dp * (1f - .64f * phase)
            val h = 1.3f * body.paint.textSize * (1f - .64f * phase)
            pen.color = style.accent.opacity(.45f * (if (phase <= .51f) phase / .51f else (1f - phase) / .49f))
            pen.maskFilter = feather
            c.drawOval(x, y, x + w, y + h, pen)
            pen.maskFilter = null
            if (t >= 1f) {
                c.restoreToCount(save)
                return true
            }
        }
        val drift = inkExitEase(t)
        val dx = when {
            row.adoption -> 0f
            exit.typing -> -(view.totalPaddingLeft - 5f * dp).coerceIn(12f * dp, 30f * dp)
            exit.effect == Departure.INK -> -10f * dp
            else -> -3f * dp
        }
        val dy = when { row.adoption -> -3f; exit.typing -> 5f; exit.effect == Departure.INK -> 0f; else -> 4f }
        c.translate(row.slide * .66f * (1f - drift) + dx * drift, bounds.top + row.inset + dy * dp * drift)
        val mid = if (exit.typing) .68f else .95f
        val fadeOut = if (drift < .37f) 1f - (1f - mid) * drift / .37f else mid * (1f - drift) / .63f
        if (row.label.isEmpty()) {
            val base = body.getLineBaseline(0) + body.paint.textSize * .15f
            val shrink = ((drift - .65f) / .35f).coerceAtLeast(0f)
            pen.color = style.accent.opacity(fadeOut * (if (drift < .65f) .92f - .57f * drift / .65f else .35f * (1f - shrink)))
            val x = -8f * shrink * dp
            c.drawRoundRect(x, base - body.paint.textSize * 1.08f * (1f - .82f * shrink), x + 2f * dp, base, dp, dp, pen)
            c.restoreToCount(save)
            return true
        }
        val original = body.paint.alpha
        val opacity = (1f - abs(row.slide) / (235f * dp)).coerceAtLeast(.25f) * fadeOut
        body.paint.alpha = (original * opacity).roundToInt()
        when (if (exit.typing || row.adoption) Departure.DISSOLVE else exit.effect) {
            Departure.DISSOLVE, Departure.REWIND -> {
                val reveal = row.reveal
                for (i in 0 until reveal.size) {
                    if (reveal.onset(i) > exit.at && i >= reveal.settled) break
                    val pos = (row.firstGroup + i).toFloat() / (row.totalGroups - 1).coerceAtLeast(1)
                    val delay = (if (exit.effect == Departure.REWIND) 1f - pos else pos) * .42f
                    val fade = inkExitEase((t - delay) / .57f)
                    group(c, row, body, i, opacity * reveal.opacity(i, exit.at) * (1f - fade), if (row.adoption) .214f * fade else fade)
                }
            }
            Departure.INK -> {
                val offset = row.reveal.rewind(smoothStep(t))
                drawPrefix(c, body, offset)
                val x = body.getPrimaryHorizontal(offset) + (2 - 12 * smoothStep(t)) * dp
                val base = body.getLineBaseline(body.getLineForOffset(offset)) + body.paint.textSize * .15f
                pen.color = style.accent.opacity(1f - drift)
                c.drawRoundRect(x, base - body.paint.textSize, x + dp * 2, base, dp, dp, pen)
            }
            Departure.SHATTER, Departure.DUST -> {
                val dust = exit.effect == Departure.DUST
                val cols = if (dust) 9 else 5
                val rows = if (dust) 4 else 3
                val w = body.width.toFloat() / cols
                val h = body.height.toFloat() / rows
                if (row.reveal.pending) body.getSelectionPath(0, row.reveal.offset, prefix)
                for (i in 0 until cols * rows) {
                    val x = (i % cols) * w
                    val y = (i / cols) * h
                    val seed = ((i * 47 + 9) % 31) / 31f
                    val clip = c.save()
                    c.translate((seed - .5f) * t * dp * 70, if (dust) -seed * t * dp * 45 else dp * (130 * t * t - seed * 48 * t))
                    c.rotate((seed - .5f) * t * 85, x + w / 2, y + h / 2)
                    if (dust) c.scale(1f - t, 1f - t, x + w / 2, y + h / 2)
                    if (c.clipRect(x, y, x + w, y + h) && (!row.reveal.pending || c.clipPath(prefix))) body.draw(c)
                    c.restoreToCount(clip)
                }
            }
        }
        body.paint.alpha = original
        c.restoreToCount(save)
        return true
    }

    private fun hoverAt(now: Long): Float {
        if (now - hoverAt >= 220L) return hoverAmount
        val t = inkEase((now - hoverAt) / 220f, .25f, .1f, .25f)
        return hoverFrom + (hoverAmount - hoverFrom) * t
    }

    fun hover(event: MotionEvent) {
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE || !view.motion) return
        val row = visibleRows.firstOrNull() ?: return
        val dist = row.rect.top + view.totalPaddingTop - view.scrollY - event.y
        val target = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT || row.reply.streaming || dist < 0f) 0f
            else (1f - dist / (42f * dp)).coerceIn(0f, 1f)
        if (target == hoverAmount) return
        val now = SystemClock.uptimeMillis()
        hoverFrom = hoverAt(now)
        hoverAt = now
        hoverAmount = target
        view.refreshInk()
    }

    fun shortcut(keyCode: Int): Boolean {
        val row = visibleRows.getOrNull(choice) ?: return false
        if (view.busy || row.reply.waiting || row.reply.streaming) return false
        val gesture = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> ReplyGesture.RETRY
            KeyEvent.KEYCODE_DPAD_RIGHT -> ReplyGesture.ACCEPT
            KeyEvent.KEYCODE_DPAD_DOWN -> ReplyGesture.SKIP
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> ReplyGesture.FOLLOW
            else -> return false
        }
        deliver(row, gesture)
        return true
    }

    private fun deliver(row: Slot, action: ReplyGesture) {
        if (view.busy || row !in visibleRows || row.reply !in docs || !row.painted) return
        val gesture = when {
            action == ReplyGesture.ACCEPT && (row.reveal.pending || row.reply.streaming || row.summary) -> ReplyGesture.OPEN
            action == ReplyGesture.ACCEPT && row.reply.canReplace() -> ReplyGesture.REPLACE
            else -> action
        }
        when (gesture) {
            ReplyGesture.ACCEPT, ReplyGesture.REPLACE -> row.adoption = true
            ReplyGesture.RETRY -> prepare(row.reply.id, Departure.REWIND)
            ReplyGesture.SKIP -> prepare(row.reply.id, style.departure ?: Departure.DISSOLVE)
            ReplyGesture.QUIET_END -> prepare(row.reply.id, Departure.INK)
            else -> Unit
        }
        choose(row)
        view.replyListener(row.shown, gesture)
    }

    fun handle(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            consumeUntilUp = false
            fling.abortAnimation()
            if (active != null) resetTouch()
            if (view.busy || e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS || e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER ||
                e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE && !e.isButtonPressed(MotionEvent.BUTTON_PRIMARY)) return false
            val hit = visibleRows.firstOrNull { it.painted && it.rect.contains(e.x + view.scrollX - view.totalPaddingLeft, e.y + view.scrollY - view.totalPaddingTop) }
                ?: return false
            active = hit
            pointer = e.getPointerId(0)
            consumeUntilUp = true
            hit.slide = 0f
            hit.releaseAt = 0L
            hit.adoption = false
            pressReply = hit.reply
            downX = e.x; downY = e.y; lastY = e.y; lastTime = e.eventTime
            velocity = 0f
            if (!hit.reply.streaming) view.postDelayed(lift, 515L)
            return true
        }
        val consume = consumeUntilUp
        if (e.actionMasked == MotionEvent.ACTION_CANCEL || e.actionMasked == MotionEvent.ACTION_UP) consumeUntilUp = false
        val row = active ?: return consume
        if (e.pointerCount != 1 || e.getPointerId(0) != pointer || view.busy || row.reply != pressReply) {
            resetTouch()
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (held) return true
                shiftX = e.x - downX
                shiftY = e.y - downY
                if (maxOf(abs(shiftX), abs(shiftY)) >= slop) {
                    moved = true
                    view.removeCallbacks(lift)
                    if (abs(shiftY) > abs(shiftX) * 1.4f) scrolling = true
                }
                if (scrolling) {
                    row.slide = 0f
                    view.scrollTo(0, (view.scrollY + lastY - e.y).roundToInt().coerceIn(0, scrollLimit()))
                    velocity = .6f * velocity + .4f * (lastY - e.y) * 1000 / maxOf(1L, e.eventTime - lastTime)
                    lastTime = e.eventTime
                    lastY = e.y
                } else if (moved && !row.reply.waiting && !row.reply.streaming) row.slide = shiftX
                view.refreshInk()
            }
            MotionEvent.ACTION_UP -> {
                shiftX = e.x - downX
                shiftY = e.y - downY
                val reply = row.reply
                val swipe = inkSwipe(shiftX / dp, shiftY / dp)
                if (scrolling) {
                    fling.fling(0, view.scrollY, 0, velocity.roundToInt(), 0, 0, 0, scrollLimit())
                } else if (moved && !held && swipe != null && !reply.waiting && !reply.streaming) {
                    if (style.haptic) view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                    deliver(row, swipe)
                } else if (!held && !moved && abs(shiftX) < slop && abs(shiftY) < slop) {
                    when {
                        reply.streaming && row.label.isEmpty() -> deliver(row, ReplyGesture.STOP)
                        hasChoices && row.pick != choice -> choose(row)
                        else -> deliver(row, ReplyGesture.OPEN)
                    }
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
        active?.let { row ->
            if (row.slide != 0f) {
                row.releaseFrom = row.slide
                row.releaseAt = SystemClock.uptimeMillis()
            }
        }
        active = null
        pressReply = null
        held = false
        moved = false
        pointer = -1
        scrolling = false
        shiftX = 0f; shiftY = 0f
        view.refreshInk()
    }

    fun pause() {
        if (active != null) resetTouch()
        consumeUntilUp = false
        hoverFrom = 0f
        hoverAmount = 0f
        fling.abortAnimation()
        gone.clear()
        slots.forEach { it.reveal.finish(); it.arrived = true; it.slide = 0f; it.releaseAt = 0L }
    }

    fun dispose() {
        pause()
        positionedIn = null
        visibleRows.clear()
        docs = emptyList()
        choice = 0
        slots.clear(); planned.clear()
    }
}

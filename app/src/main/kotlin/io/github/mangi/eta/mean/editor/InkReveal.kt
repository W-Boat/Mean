package io.github.mangi.eta.mean.editor

import android.icu.text.BreakIterator
import kotlin.math.roundToLong

/** UTF-16 offsets at extended grapheme boundaries, including zero and the end. */
internal fun BreakIterator.boundaries(text: String): IntArray {
    setText(text)
    val result = IntArray(text.length + 1)
    var count = 0
    var stop = first()
    while (stop != BreakIterator.DONE) {
        result[count++] = stop
        stop = next()
    }
    return if (count == result.size) result else result.copyOf(count)
}

internal fun inkPace(speed: Int) = when (speed) { 0 -> .74f; 2 -> 1.32f; else -> 1f }

/** Group pairs of extended graphemes. Closing punctuation stays with the preceding ink. */
internal fun inkGroups(text: String, graphemes: IntArray): IntArray {
    val result = IntArray(graphemes.size)
    var size = 1
    var i = 0
    while (i < graphemes.lastIndex) {
        val start = graphemes[i++]
        var stopped = text[start] in "。？！；、，…"
        while (i < graphemes.lastIndex) {
            val next = text[graphemes[i]]
            if (next !in "，、。！？…；：”’」』）》,.!?:;" &&
                !(graphemes[i] == start + 1 && text[start] in "“‘「『（《") && (i % 2 == 0 || stopped)) break
            if (next in "。？！；、，…") stopped = true
            i++
        }
        result[size++] = graphemes[i]
    }
    return result.copyOf(size)
}

/** CSS cubic-bezier, with elapsed time on the x axis. Used only during transitions. */
internal fun inkEase(time: Float, x1: Float = .19f, y1: Float = .74f, x2: Float = .16f): Float {
    if (time <= 0f || time >= 1f) return time.coerceIn(0f, 1f)
    fun cubic(t: Float, a: Float, b: Float): Float {
        val u = 1f - t
        return 3f * u * t * (u * a + t * b) + t * t * t
    }
    var lo = 0f
    var hi = 1f
    repeat(12) {
        val t = (lo + hi) / 2
        if (cubic(t, x1, x2) < time) lo = t else hi = t
    }
    return cubic((lo + hi) / 2, y1, 1f)
}

internal fun inkExitEase(time: Float) = inkEase(time, .39f, .08f, .41f)

internal fun partnerPulse(age: Long, waiting: Boolean): Float {
    val period = if (waiting) 1100L else 1650L
    val phase = age.coerceAtLeast(0L) % period * 2f / period
    val rising = if (phase <= 1f) phase else 2f - phase
    return inkEase(rising, .42f, 0f, .58f)
}

internal fun inkSwipe(dx: Float, dy: Float): ReplyGesture? = when {
    kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.4f -> null
    dx > 48f -> ReplyGesture.ACCEPT
    dx < -132f -> ReplyGesture.SKIP
    dx < -48f -> ReplyGesture.RETRY
    else -> null
}

/** Group times belong to a layout and stay independent of display refresh rate. */
internal class InkReveal {
    private var text = ""
    private var stops = intArrayOf(0)
    private var index = 0
    private var end = 0
    private var onsets = longArrayOf()
    private var arrive = 280L
    var tail = 0L
        private set
    var penEnd = 0L
        private set
    val size get() = end
    val settled get() = index
    fun onset(i: Int) = onsets[i]
    fun opacity(i: Int, now: Long): Float {
        if (i < index) return 1f
        val t = inkEase((now - onsets[i]).toFloat() / arrive)
        return if (t < .54f) .73f * t / .54f else .73f + .27f * (t - .54f) / .46f
    }

    /** Absolute times survive redraws and append-only updates. No replay on restyle or corrections. */
    fun update(label: String, groups: IntArray, visibleEnd: Int, animate: Boolean, now: Long = 0L,
               start: Long = now + 45L, pace: Float = 1f, total: Int = groups.lastIndex, lineAt: (Int) -> Int = { 0 }) {
        val appended = label.startsWith(text)
        val previous = stops
        val old = onsets
        val oldSettled = index
        val oldTail = tail
        text = label
        stops = groups
        index = 0
        val last = groups.binarySearch(visibleEnd)
        end = if (last >= 0) last else (-last - 2).coerceAtLeast(0)
        onsets = LongArray(end)
        arrive = (280 * pace).roundToLong().coerceAtLeast(1)
        val spacing = (720f / total.coerceAtLeast(1)).coerceIn(24f, 63f)
        var at = start.toDouble()
        var line = 0
        for (i in 0 until end) {
            val nextLine = lineAt(groups[i + 1] - 1)
            if (i > 0 && line != nextLine) at += 80 * pace
            line = nextLine
            if (i < old.size && appended && previous[i] == groups[i]) {
                // The next packet can complete a pair or a combining sequence already on paper.
                at = old[i].toDouble()
                if (i < oldSettled) index = i + 1
            } else if (old.isNotEmpty() && i == old.size) {
                at = maxOf(now.toDouble(), at, oldTail.toDouble())
            }
            onsets[i] = at.roundToLong()
            var pause = 0f
            for (p in groups[i] until groups[i + 1]) if (label[p] in "。？！；") pause = 69f
            at += (spacing + pause) * pace
        }
        tail = at.roundToLong()
        penEnd = (at + 180 * pace).roundToLong()
        if (!animate || !appended || end == 0) finish() else advance(now)
    }
    val pending get() = index < end
    val offset get() = stops[index]

    fun finish() {
        index = end
        penEnd = 0L
    }

    fun rewind(progress: Float): Int = stops[(index * (1f - progress.coerceIn(0f, 1f)) + .5f).toInt()]

    fun advance(now: Long) {
        while (index < end && now >= onsets[index] + arrive) index++
    }
}

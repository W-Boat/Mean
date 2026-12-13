package io.github.mangi.eta.mean.editor

import android.icu.text.BreakIterator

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

/** A deadline belongs to the text, not the display. Carry sub-frame time across each step. */
internal class InkReveal(private val conversational: Boolean = false) {
    private var text = ""
    private var stops = intArrayOf(0)
    private var index = 0
    private var end = 0
    private var due = 0L
    private var previousPacket = 0L
    private var cadence = 0f
    val pending get() = index < end
    val offset get() = stops[index]
    val nextAt get() = if (pending) due else Long.MAX_VALUE

    fun update(label: String, boundaries: IntArray, visibleEnd: Int, animate: Boolean, receivedAt: Long = 0L) {
        val previous = offset
        val append = animate && label.startsWith(text)
        val additional = boundaries.size - stops.size
        if (!append || receivedAt - previousPacket > 1000L) cadence = 0f
        if (append && additional > 0 && receivedAt > previousPacket && previousPacket > 0L) {
            val elapsed = receivedAt - previousPacket
            if (elapsed <= 1000L) {
                val sample = (elapsed.toFloat() / additional).coerceIn(12f, 58f)
                cadence = if (cadence > 0f) .65f * cadence + .35f * sample else sample
            }
        }
        if (additional > 0 || !append) previousPacket = receivedAt
        text = label
        stops = boundaries
        val last = stops.binarySearch(visibleEnd)
        end = if (last >= 0) last else (-last - 2).coerceAtLeast(0)
        if (append) {
            // A combining mark in the next chunk can extend the already visible last cluster.
            val found = stops.binarySearch(previous)
            index = (if (found >= 0) found else -found - 1).coerceAtMost(end)
        } else finish()
    }

    fun finish() {
        index = end
        due = 0L
    }

    fun rewind(progress: Float): Int = stops[(index * (1f - progress.coerceIn(0f, 1f)) + .5f).toInt()]

    fun advance(now: Long) {
        if (!pending || now < due) return
        // A stalled network must not accumulate credit to flash the entire next burst.
        if (due == 0L || now - due > 96L) due = now
        while (pending && now >= due) {
            val left = end - index
            val until = index + maxOf(1, left / if (conversational) 22 else 10)
            var pause = 0L
            while (index < until) {
                val first = text[stops[index++]]
                pause = when (first) {
                    '\n', '\r' -> 104L
                    '。', '！', '？', '…', '.', '!', '?' -> 78L
                    '，', '、', '：', '；', ',', ':', ';' -> 44L
                    else -> 0L
                }
                if (pause > 0L && left <= 40) break
            }
            due += when {
                left > 40 -> 16L
                conversational && left <= 22 && pause > 0L -> pause * 2
                conversational && left <= 22 -> 57L
                pause > 0 -> pause
                cadence > 0f -> (cadence * .8f).toLong().coerceIn(14L, 36L)
                else -> 21L
            }
        }
    }
}

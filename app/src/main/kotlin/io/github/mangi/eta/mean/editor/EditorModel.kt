package io.github.mangi.eta.mean.editor

import java.util.ArrayDeque

/** All offsets refer to the original UTF-16 source, even when a mark has no visible width. */
internal data class EditorEdit(
    val text: String,
    val selection: Int,
    val start: Int,
    val before: Int,
    val count: Int,
    val composing: Boolean,
    val pasted: Boolean,
    val selectionStart: Int = selection,
    val history: Boolean = false,
    /** Raw IME commit, before pair completion. Null for provisional text, paste and history. */
    val committedInput: String? = null,
    val redo: Boolean = false,
)

/** Owned only by the current desk, never saved to a Bundle or attached to a ViewModel as a View. */
internal data class EditorPosition(
    val source: String,
    val caret: Caret,
    val firstVisible: Int,
    val lineOffset: Int,
    val history: EditHistory = EditHistory(),
    val promptBase: String? = null,
    val promptHistory: EditHistory? = null,
)

internal enum class ReplyGesture { OPEN, MENU, ACCEPT, RETRY, DELETE, LIKE, COLLECT, REPLACE, FOLLOW, SKIP, STOP, QUIET_END }
internal enum class Departure { DISSOLVE, REWIND, DUST, SHATTER, INK }

internal data class PaperStyle(
    val background: Int = 0xffffffff.toInt(),
    val ink: Int = 0xff252527.toInt(),
    val accent: Int = 0xff2557ba.toInt(),
    val fontSize: Float = 18f,
    val lineHeight: Float = 1.75f,
    val margin: Float = 24f,
    val shortcuts: Boolean = true,
    val typewriter: Boolean = false,
    val focusParagraph: Boolean = false,
    val reduceMotion: Boolean = false,
    val serif: Boolean = true,
    val showReplies: Boolean = true,
    val indent: Int = 0,
    val paragraphGap: Float = 0f,
    val fontFamily: String = "",
    val departure: Departure? = null,
    val markdown: Boolean = true,
    val autoPairs: Boolean = true,
    val breathMillis: Int = 1600,
    val breathing: Boolean = true,
    val dialogueEnter: Boolean = true,
    val privateTyping: Boolean = false,
    val hideShortcuts: Boolean = false,
    val partner: Int = 0xff234eab.toInt(),
    val markdownPairs: Boolean = true,
    val motionSample: Boolean = false,
    val speed: Int = 1,
    val haptic: Boolean = true,
    val windowHeightDp: Float = 0f,
    val windowWidthDp: Float = 0f,
    val headInsetDp: Float = 0f,
    val hideLanding: Boolean = false,
)

internal data class Caret(val start: Int, val end: Int = start) {
    val left get() = minOf(start, end)
    val right get() = maxOf(start, end)
    fun bounded(length: Int) = Caret(start.coerceIn(0, length), end.coerceIn(0, length))
}

/** One reversible splice. Neither the native selection handles nor reply streams enter history. */
internal data class Splice(
    val start: Int,
    val removed: String,
    val inserted: String,
    val from: Caret,
    val to: Caret,
) {
    fun inverse() = Splice(start, inserted, removed, to, from)
    fun applyTo(source: String): String = source.replaceRange(start, start + removed.length, inserted)

    companion object {
        /** A single TextWatcher change gives exact bounds, even amid thousands of equal glyphs.
         * For an IME issuing multiple changes in one batch use the full diff below. */
        fun nativeChange(old: String, new: String, from: Caret, to: Caret, start: Int, removed: Int, inserted: Int): Splice {
            if (start !in 0..minOf(old.length, new.length) || removed !in 0..old.length - start ||
                inserted !in 0..new.length - start || old.length - removed != new.length - inserted ||
                old.getOrNull(start)?.isLowSurrogate() == true || new.getOrNull(start)?.isLowSurrogate() == true ||
                old.getOrNull(start + removed)?.isLowSurrogate() == true || new.getOrNull(start + inserted)?.isLowSurrogate() == true) {
                return between(old, new, from, to, start)
            }
            val before = old.substring(start, start + removed)
            val after = new.substring(start, start + inserted)
            if (before.isEmpty() || after.isEmpty()) return Splice(start, before, after, from, to)
            val change = between(before, after, from, to)
            return change.copy(start = start + change.start)
        }

        // Prefer the actual IME offset over longest-prefix diff when equal characters repeat.
        fun between(old: String, new: String, from: Caret, to: Caret, hint: Int = Int.MAX_VALUE): Splice {
            val n = minOf(old.length, new.length)
            var a = 0
            if (hint in 0..n && old.regionMatches(0, new, 0, hint)) a = hint
            else while (a < n && old[a] == new[a]) a++
            var suffix = 0
            while (suffix < n - a && old[old.lastIndex - suffix] == new[new.lastIndex - suffix]) suffix++
            while (a < n - suffix && old[a] == new[a]) a++
            if (a > 0 && a < old.length && old[a].isLowSurrogate() && old[a - 1].isHighSurrogate()) a--
            if (suffix > 0 && old[old.length - suffix].isLowSurrogate()) suffix--
            return Splice(a, old.substring(a, old.length - suffix), new.substring(a, new.length - suffix), from, to)
        }
    }
}

internal class EditHistory(private val maxChars: Int = 1_500_000, private val maxOperations: Int = 250) {
    private val past = ArrayDeque<Splice>()
    private val future = ArrayDeque<Splice>()
    private var chars = 0
    private fun size(op: Splice) = op.removed.length + op.inserted.length
    fun clear() { past.clear(); future.clear(); chars = 0 }
    fun record(op: Splice) {
        if (op.inserted == op.removed) return
        future.clear()
        past.addLast(op)
        chars += size(op)
        while (past.size > 1 && (past.size > maxOperations || chars > maxChars)) chars -= size(past.removeFirst())
    }

    fun take(redo: Boolean, source: String): Splice? {
        val op = (if (redo) future else past).pollLast() ?: return null
        val delta = if (redo) op else op.inverse()
        if (!source.regionMatches(delta.start, delta.removed, 0, delta.removed.length)) {
            clear()
            return null
        }
        if (redo) { past.addLast(op); chars += size(op) }
        else { future.addLast(op); chars -= size(op) }
        return delta
    }
}

internal fun CharSequence.lineBegin(at: Int): Int = lastIndexOf('\n', at.coerceIn(0, length) - 1) + 1
internal fun CharSequence.lineLimit(at: Int): Int = indexOf('\n', at.coerceIn(0, length)).let { if (it < 0) length else it }

internal object WritingRules {
    private val pairs = mapOf(
        '(' to ')', '[' to ']', '{' to '}', '（' to '）', '【' to '】', '“' to '”', '‘' to '’',
        '《' to '》', '〈' to '〉', '「' to '」', '『' to '』', '"' to '"', '\'' to '\'',
        '〔' to '〕', '〖' to '〗', '［' to '］', '｛' to '｝', '〘' to '〙', '〚' to '〛',
    )
    private const val markdownMarks = "*_`$"
    private const val selectionOnly = "~=^"
    private val PaperStyle.pairMarkdown get() = autoPairs && markdown && markdownPairs

    private fun escaped(text: CharSequence, index: Int): Boolean {
        var offset = index
        while (offset > 0 && text[offset - 1] == '\\') offset--
        return (index - offset) % 2 != 0
    }

    /** Do not infer markdown syntax inside a code span, including a half-written one. */
    private fun inCode(text: CharSequence, offset: Int): Boolean {
        val start = text.lineBegin(offset)
        if (insideFence(text, start)) return true
        var at = start
        var delimiter = 0
        while (at < offset) {
            if (text[at] != '`' || escaped(text, at)) { at++; continue }
            val first = at
            while (at < offset && text[at] == '`') at++
            val width = at - first
            if (delimiter == 0) delimiter = width else if (delimiter == width) delimiter = 0
        }
        return delimiter != 0
    }

    private fun endsOpenRun(text: String, start: Int, mark: Char): Boolean {
        val begin = text.lineBegin(start)
        var runs = 0
        var at = begin
        while (at < start) {
            if (text[at] != mark || escaped(text, at)) { at++; continue }
            runs++
            while (at < start && text[at] == mark) at++
        }
        return runs % 2 == 1
    }

    /** A wrapping edit preserves selection direction so a second '*' can make the same range bold. */
    fun wrapSelection(source: String, caret: Caret, char: Char, style: PaperStyle): Splice? {
        if (!style.autoPairs || caret.left == caret.right || caret.left < 0 || caret.right > source.length) return null
        val close = pairs[char] ?: if (style.pairMarkdown && (char in markdownMarks || char in selectionOnly)) char else return null
        if (escaped(source, caret.left) || style.markdown && inCode(source, caret.left)) return null
        val body = source.substring(caret.left, caret.right)
        return Splice(caret.left, body, "$char$body$close", caret, Caret(caret.start + 1, caret.end + 1))
    }
    private val bullet = Regex("^(\\s*)([-+*] |[0-9]{1,8}[.)] |> )(\\[[xX ]\\] )?(.*)$")
    val heading = Regex("^(#{1,6})[ \\t]+")

    /** Called for a single committed character only. Never infer control keys from paste or preedit. */
    fun completion(text: String, at: Int, char: Char, style: PaperStyle): Splice? {
        if (at !in 1..text.length || text[at - 1] != char) return null
        val caret = Caret(at)
        fun extra(value: String, advance: Int = 0) = Splice(at, "", value, caret, Caret(at + advance))
        if (char == '\n' && style.dialogueEnter && text.getOrNull(at) in listOf('”', '’', '」', '』', '"')) {
            val start = text.lineBegin(at - 1)
            var boundary = at
            var left = at - 1
            // Accept just the matching dialogue closers, from inner to outer. Never swallow prose.
            while (boundary < text.length && text[boundary] in "”’」』\"") {
                val close = text[boundary]
                val open = pairs.entries.first { it.value == close }.key
                val index = text.lastIndexOf(open, left - 1)
                if (index < start || index >= left - 1 || escaped(text, index)) break
                if (open != close && text.lastIndexOf(close, left - 1) > index) break
                left = index
                boundary++
            }
            if (boundary > at && !inCode(text, at - 1)) {
                val indent = text.substring(start, at - 1).takeWhile { it == ' ' || it == '\t' }
                val quotes = text.substring(at, boundary)
                return Splice(at - 1, "\n$quotes", "$quotes\n$indent", caret, Caret(boundary + indent.length))
            }
        }
        if (style.markdown && char == '\n') {
            val start = text.lineBegin(at - 1)
            val previous = text.substring(start, at - 1)
            val tail = text.substring(at, text.lineLimit(at))
            if (previous.trimStart().startsWith("```") && tail.startsWith("```")) return extra("\n")
            val match = if (insideFence(text, start)) null else bullet.matchEntire(previous)
            if (match != null) {
                val (indent, marker, task, body) = match.destructured
                if (body.isBlank() && tail.isBlank()) return Splice(start, previous + "\n", "", caret, Caret(start))
                val prefix = if (marker.first().isDigit()) {
                    (marker.dropLast(2).toInt() + 1).toString() + marker.takeLast(2)
                } else marker
                val continuation = indent + prefix + if (task.isEmpty()) "" else "[ ] "
                return extra(continuation, continuation.length)
            }
            val indent = previous.takeWhile { it == ' ' || it == '\t' }
            if (indent.isNotEmpty() && indent != previous) return extra(indent, indent.length)
        }
        if (!style.autoPairs) return null
        val extended = style.pairMarkdown && char in markdownMarks
        if (!extended && char !in pairs && char !in pairs.values) return null
        if (escaped(text, at - 1)) return null
        val next = text.getOrNull(at)
        val previous = text.getOrNull(at - 2)
        if (extended && char == '`' && at >= 3 && text.regionMatches(at - 3, "```", 0, 3) &&
            text.lineBegin(at) == at - 3 && text.lineLimit(at) == at && !insideFence(text, at - 3)) {
            return extra("```")
        }
        if (style.markdown && char != '`' && inCode(text, at - 1)) return null
        if (char == '`' && insideFence(text, text.lineBegin(at - 1))) return null
        if (next == char && (extended || char in pairs.values)) {
            // *|* becomes **|**. Do not expand the second closer when exiting **word**.
            if (char in "*_" && previous == char && !escaped(text, at - 2) &&
                text.getOrNull(at - 3) != char && text.getOrNull(at + 1) != char &&
                !endsOpenRun(text, at - 2, char)) {
                return extra(char.toString())
            }
            return Splice(at, "$char", "", caret, caret)
        }
        val close = if (extended) char else pairs[char] ?: return null
        if (next?.isLetterOrDigit() == true || next == close) return null
        if (char in "\"'_" && previous?.isLetterOrDigit() == true && previous.code < 128) return null
        if (char in "*_$" && endsOpenRun(text, at - 1, char)) return null
        if (char == '`' && inCode(text, at - 1)) return null
        return extra(close.toString())
    }

    fun pairedAt(source: CharSequence, at: Int, style: PaperStyle = PaperStyle()): Boolean {
        if (!style.autoPairs || at !in 1 until source.length || escaped(source, at - 1)) return false
        val open = source[at - 1]
        if (pairs[open] != source[at] && !(style.pairMarkdown && open in markdownMarks && open == source[at])) return false
        return !style.markdown || !inCode(source, at - 1)
    }

    /** Only pairs created by this editor get an active range. No spans enter the source or the clipboard. */
    data class PairRange(val left: Int, val right: Int, val open: Char, val close: Char, val width: Int = 1) {
        fun edited(op: Splice): PairRange? {
            if (op.start < left || op.start + op.removed.length > right) return null
            return copy(right = right + op.inserted.length - op.removed.length)
        }
    }

    fun newPair(source: String, oldLength: Int, from: Caret, to: Caret): PairRange? {
        val width = to.left - from.left
        if (width !in 1..3 || source.length - oldLength != width * 2 || to.right - from.right != width) return null
        val open = source.getOrNull(to.left - 1) ?: return null
        val close = source.getOrNull(to.right) ?: return null
        if (pairs[open] != close && !(open == close && (open in markdownMarks || open in selectionOnly))) return null
        if (width > 1 && (open !in "*_`~=^$" || (1..width).any {
                source.getOrNull(to.left - it) != open || source.getOrNull(to.right + it - 1) != close
            })) return null
        return PairRange(to.left, to.right, open, close, width)
    }

    fun insideFence(text: CharSequence, at: Int): Boolean {
        var inside = false
        var offset = 0
        while (offset < at) {
            val mark = text.indexOf("```", offset)
            if (mark < 0 || mark >= at) break
            if (mark == 0 || text[mark - 1] == '\n') inside = !inside
            offset = mark + 3
        }
        return inside
    }

    fun moveLine(source: String, caret: Caret, up: Boolean): Splice? {
        val start = source.lineBegin(caret.left)
        val end = source.lineLimit(caret.right)
        if (up && start == 0 || !up && end == source.length) return null
        val before = if (up) source.lineBegin(start - 1) else start
        val after = if (up) end else source.lineLimit(end + 1)
        val adjacent = if (up) source.substring(before, start - 1) else source.substring(end + 1, after)
        val body = source.substring(start, end)
        val updated = if (up) "$body\n$adjacent" else "$adjacent\n$body"
        val distance = if (up) before - start else after - end
        return Splice(before, source.substring(before, after), updated, caret, Caret(caret.start + distance, caret.end + distance))
    }
}

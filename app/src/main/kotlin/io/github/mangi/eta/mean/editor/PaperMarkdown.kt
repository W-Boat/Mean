package io.github.mangi.eta.mean.editor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.Layout
import android.text.NoCopySpan
import android.text.Spanned
import android.text.style.AlignmentSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import kotlin.math.max
import kotlin.math.roundToInt

/** A projection of syntax into paint spans. Source, selection offsets and clipboard stay lossless. */
internal class PaperMarkdown(private val view: PaperInput) {
    private data class Mark(val start: Int, val end: Int, val key: Any)
    private val displayed = mutableMapOf<Mark, Any>()
    private val requested = mutableMapOf<Mark, Any>()
    private val assets = InlineAssets(view)
    private var folded: Fold? = null
    private val style get() = view.style
    private var version = 0L
    private var lastWindow: Window? = null
    private data class Window(val version: Long, val start: Int, val end: Int, val caret: Caret, val width: Int)
    private class Fold : NoCopySpan
    fun connect(attachments: io.github.mangi.eta.mean.files.AttachmentStore?) { assets.connect(attachments) }

    fun sourceChanged() { version++ }
    fun dispose() { assets.release(); displayed.clear(); requested.clear() }

    fun decorate(text: Editable, layout: Layout, caret: Caret) {
        val startLine = layout.getLineForVertical((view.scrollY - view.height - view.paddingTop).coerceAtLeast(0))
        val endLine = layout.getLineForVertical(view.scrollY + 2 * view.height)
        val low = text.lineBegin(layout.getLineStart(startLine))
        val high = text.lineLimit(layout.getLineEnd(endLine))
        val window = Window(version + assets.version, low, high, caret, view.availableWidth)
        if (window == lastWindow) return
        lastWindow = window
        requested.clear()
        assets.beginWindow()
        val anchor = layout.getLineForVertical((view.scrollY - view.paddingTop).coerceAtLeast(0))
        val anchorStart = layout.getLineStart(anchor)
        val original = layout.getLineTop(anchor)
        val fold = folded
        var from = if (fold != null) text.getSpanStart(fold) else -1
        var until = if (fold != null) text.getSpanEnd(fold) else -1
        if (fold != null && (from < 0 || until <= from || caret.left in from until until)) {
            text.removeSpan(fold)
            folded = null
            from = -1; until = -1
        }
        if (from >= 0 && until > from) {
            mark(from, until, "fold-height") { ParagraphHeight(0, collapse = true) }
            mark(from, until, "fold-color") { ForegroundColorSpan(0) }
        }
        var offset = low
        var code = style.markdown && WritingRules.insideFence(text, low)
        while (offset < high && offset < text.length) {
            val end = text.lineLimit(offset)
            val active = caret.right >= offset && caret.left <= end
            if (offset !in from until until && end > offset) {
                if (style.focusParagraph && !active) foreground(offset, end, style.ink.opacity(.4f))
                if (style.paragraphGap > 0f) {
                    val px = view.dp(style.paragraphGap.coerceIn(0f, 64f)).roundToInt()
                    mark(end - 1, end, "space$px") { ParagraphHeight(px) }
                }
                val fenced = end - offset >= 3 && text[offset] == '`' && text[offset + 1] == '`' && text[offset + 2] == '`'
                if (style.markdown && (fenced || code)) {
                    val line = text.subSequence(offset, minOf(end, offset + 8192)).toString()
                    mark(offset, end, "mono") { TypefaceSpan("monospace") }
                    mark(offset, end, "code${style.accent}") { BackgroundColorSpan(style.accent.opacity(.065f)) }
                    if (fenced) {
                        if (!active) label(offset, end, line.drop(3).ifBlank { "·" })
                        code = !code
                    } else for (word in keyword.findAll(line)) foreground(offset + word.range.first, offset + word.range.last + 1, style.accent)
                } else {
                    if (style.indent > 0 && text[offset] !in "#-+|> ") {
                        val amount = (view.textSize * style.indent.coerceAtMost(6)).roundToInt()
                        mark(offset, end, "indent$amount") { LeadingMarginSpan.Standard(amount, 0) }
                    }
                    if (style.markdown) {
                        // Avoid running inline regular expressions over an entire book pasted without newlines.
                        val left = maxOf(offset, layout.getLineStart(startLine) - 512)
                        val right = minOf(end, layout.getLineEnd(endLine) + 512)
                        if (right > left) styleLine(text.subSequence(left, right).toString(), left, active, caret, left == offset)
                    }
                }
            }
            offset = end + 1
        }
        assets.endWindow()
        // Touch only decorations that changed. Removing/replacing all spans on every key loses IME stability.
        for ((key, span) in displayed) {
            if (requested[key] !== span || text.getSpanStart(span) != key.start || text.getSpanEnd(span) != key.end) text.removeSpan(span)
        }
        for ((key, span) in requested) {
            if (text.getSpanStart(span) < 0 && key.end <= text.length) text.setSpan(span, key.start, key.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        displayed.clear()
        displayed.putAll(requested)
        if (anchorStart > 0 && anchorStart <= text.length) {
            val shift = layout.getLineTop(layout.getLineForOffset(anchorStart)) - original
            if (shift != 0) view.scrollBy(0, shift)
        }
    }

    private inline fun mark(a: Int, b: Int, key: Any, create: () -> Any) {
        if (a >= b) return
        val id = Mark(a, b, key)
        requested[id] = displayed[id] ?: create()
    }
    private fun foreground(a: Int, b: Int, color: Int) = mark(a, b, color) { ForegroundColorSpan(color) }
    private fun label(a: Int, b: Int, value: String, width: Int = -1) = mark(a, b, "label$width/$value/${style.accent}") {
        RenderedMark(value, style.accent, width)
    }
    private fun hide(a: Int, b: Int) = label(a, b, "")
    private fun styleLine(line: String, start: Int, active: Boolean, caret: Caret, full: Boolean) {
        val end = start + line.length
        if (full) {
            val header = WritingRules.heading.find(line)
            val task = todo.find(line)
            when {
                header != null -> {
                    val n = header.groupValues[1].length
                    mark(start, end, "heading$n") { RelativeSizeSpan(1.33f - (n - 1) * .06f) }
                    mark(start, end, "heading-weight") { StyleSpan(Typeface.BOLD) }
                    if (n == 1 && start == 0) {
                        mark(start, end, "chapter") { AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER) }
                        val gap = view.dp((22f - style.paragraphGap).coerceAtLeast(0f)).roundToInt()
                        if (gap > 0) mark(end - 1, end, "chapter-space$gap") { ParagraphHeight(gap) }
                    }
                    if (!active) hide(start, start + header.value.length)
                }
                line.startsWith("> ") -> {
                    foreground(start, end, style.accent)
                    if (!active) label(start, start + 2, "▏ ")
                }
                task != null -> {
                    val done = task.groupValues[1] != " "
                    if (!active) label(start, start + task.value.length, if (done) "☑  " else "☐  ")
                    if (done) mark(start + task.value.length, end, "done") { StrikethroughSpan() }
                }
                !active && (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")) -> label(start, start + 2, "•   ")
                !active && line.trim() in setOf("---", "***", "___") -> {
                    label(start, end, "", view.availableWidth - 1)
                    return
                }
                !active && line.startsWith('|') && line.endsWith('|') && line.count { it == '|' } >= 3 -> {
                    table(line, start)
                    return
                }
            }
        }
        for (m in inline.findAll(line)) {
            val a = start + m.range.first
            val b = start + m.range.last + 1
            val raw = m.value
            val editing = caret.right >= a && caret.left <= b
            if (m.range.first > 0 && line[m.range.first - 1] == '\\') continue
            when {
                raw.startsWith("![") -> if (!editing) {
                    val alt = raw.substringAfter("![").substringBefore("](")
                    val uri = raw.substringAfter("](").dropLast(1)
                    val image = assets.image(uri)
                    if (image != null) mark(a, b, image to view.availableWidth) { InlineImage(image, view.availableWidth) }
                    else label(a, b, "▧  ${alt.ifBlank { "图片" }}")
                }
                raw.startsWith("[^") -> {
                    mark(a, b, "note") { SuperscriptSpan() }
                    mark(a, b, "note-size") { RelativeSizeSpan(.74f) }
                    if (!editing) { hide(a, a + 2); hide(b - 1, b) }
                }
                raw.startsWith('[') -> {
                    val close = raw.indexOf("](")
                    if (close > 1) {
                        foreground(a + 1, a + close, style.accent)
                        mark(a + 1, a + close, "url") { UnderlineSpan() }
                        if (!editing) { hide(a, a + 1); hide(a + close, b) }
                    }
                }
                raw.startsWith('$') -> if (!editing) {
                    val formula = raw.trim('$')
                    val math = assets.math(formula)
                    if (math != null) mark(a, b, "math/$formula/${style.ink}/${view.textSize}/${view.availableWidth}") {
                        FormulaSpan(math, view.textSize, style.ink, view.availableWidth)
                    } else foreground(a, b, style.accent)
                }
                else -> {
                    val k = if (raw.startsWith("**") || raw.startsWith("__") || raw.startsWith("~~")) 2 else 1
                    val left = a + k
                    val right = b - k
                    if (left >= right) continue
                    when (raw.first()) {
                        '`' -> {
                            mark(left, right, "mono") { TypefaceSpan("monospace") }
                            mark(left, right, "inline${style.accent}") { BackgroundColorSpan(style.accent.opacity(.095f)) }
                        }
                        '~' -> mark(left, right, "strike") { StrikethroughSpan() }
                        else -> mark(left, right, "font$k") { StyleSpan(if (k == 2) Typeface.BOLD else Typeface.ITALIC) }
                    }
                    if (!editing) { hide(a, left); hide(right, b) }
                }
            }
        }
    }

    private fun table(line: String, start: Int) {
        val pipes = line.indices.filter { line[it] == '|' && (it == 0 || line[it - 1] != '\\') }
        if (pipes.size < 3) return
        val width = ((view.availableWidth - 1) / (pipes.size - 1)).coerceAtLeast(1)
        val divider = line.all { it in "| -:" }
        for (i in 1 until pipes.size) {
            val a = pipes[i - 1]
            val b = pipes[i]
            val content = if (divider) "" else line.substring(a + 1, b).trim()
            label(start + a, start + b + if (i == pipes.lastIndex) 1 else 0, content, width)
        }
    }

    fun tap(x: Float, y: Float): Boolean {
        val text = view.editableText
        val at = view.getOffsetForPosition(x, y)
        if (at < 0 || at > text.length) return false
        val start = text.lineBegin(at)
        if (x - view.paddingLeft < view.textSize * 1.7f && text.length - start >= 6 &&
            todo.containsMatchIn(text.subSequence(start, start + 6))) {
            val value = if (text[start + 3] == ' ') "x" else " "
            view.replace(start + 3, start + 4, value, Caret(view.selectionStart, view.selectionEnd))
            return true
        }
        return false
    }

    fun fold(offset: Int) {
        val text = view.editableText
        folded?.let {
            text.removeSpan(it)
            folded = null
            sourceChanged()
            view.queueStyle()
            return
        }
        var title = text.lineBegin(offset)
        var level = 0
        while (title >= 0) {
            val heading = WritingRules.heading.find(text.subSequence(title, minOf(title + 8, text.length)))
            if (heading != null) { level = heading.groupValues[1].length; break }
            if (title == 0) return
            title = text.lineBegin(title - 1)
        }
        val start = text.lineLimit(title) + 1
        var end = start
        while (end < text.length) {
            val match = WritingRules.heading.find(text.subSequence(end, minOf(end + 8, text.length)))
            if (match != null && match.groupValues[1].length <= level) break
            end = (text.lineLimit(end) + 1).coerceAtMost(text.length)
        }
        if (end <= start) return
        view.place(Caret(start - 1))
        folded = Fold().also { text.setSpan(it, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        sourceChanged()
        view.queueStyle()
    }

    private companion object {
        val todo = Regex("^[-+*] \\[([xX ])\\] ")
        val keyword = Regex("\\b(?:fun|return|if|else|true|false|class|object|data|for|while|null|def|import|val|var|const|let|async|await|function)\\b")
        val inline = Regex(
            "!?\\[[^\\]\\n]{0,256}\\]\\([^\\n)]{1,2048}\\)|\\[\\^[^\\]\\n]{1,64}\\]|`[^`\\n]+`|" +
                "\\*\\*[^*\\n]+\\*\\*|__[^_\\n]+__|~~[^~\\n]+~~|\\*[^*\\n]+\\*|(?<!\\w)_[^_\\n]+_(?!\\w)|" +
                "\\$\\$[^$\\n]+\\$\\$|\\$[^$\\n]+\\$",
        )
    }
}

private class ParagraphHeight(private val pixels: Int, private val collapse: Boolean = false) : LineHeightSpan, NoCopySpan {
    override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, v: Int, fm: Paint.FontMetricsInt) {
        if (collapse) {
            fm.ascent = 0; fm.descent = 0; fm.top = 0; fm.bottom = 0
            return
        }
        val limit = (text as? Spanned)?.getSpanEnd(this) ?: return
        if (limit in (start + 1)..end) { fm.descent += pixels; fm.bottom += pixels }
    }
}

private class RenderedMark(private val value: String, private val ink: Int, private val width: Int) : ReplacementSpan(), NoCopySpan {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
        if (width < 0) paint.measureText(value).roundToInt() else width

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        if (width < 0 && value.isEmpty()) return
        val original = paint.color
        paint.color = ink
        if (width < 0) canvas.drawText(value, x, y.toFloat(), paint)
        else {
            val pad = paint.textSize * .25f
            val mid = y - paint.textSize * .3f
            if (value.isEmpty()) canvas.drawRect(x, mid, x + width, mid + max(1f, pad * .15f), paint)
            else {
                val bound = (width - pad * 2).coerceAtLeast(0f)
                val count = paint.breakText(value, true, bound, null)
                canvas.drawText(value, 0, count, x + pad, y.toFloat(), paint)
                paint.color = ink.opacity(.4f)
                canvas.drawRect(x, y - paint.textSize, x + 1, y + pad, paint)
            }
        }
        paint.color = original
    }
}

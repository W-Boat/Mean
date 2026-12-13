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
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import io.github.mangi.eta.mean.markdown.InlineKind
import io.github.mangi.eta.mean.markdown.headingScale
import io.github.mangi.eta.mean.markdown.inlineMarks
import kotlin.math.max
import kotlin.math.roundToInt

/** A projection of syntax into paint spans. Source, selection offsets and clipboard stay lossless. */
internal class PaperMarkdown(private val view: PaperInput) {
    private data class Mark(val start: Int, val end: Int, val key: Any)
    private val displayed = mutableMapOf<Mark, Any>()
    private val requested = mutableMapOf<Mark, Any>()
    private val assets = InlineAssets(view)
    private class Tint(val color: Int) : NoCopySpan
    private val tints = ArrayList<Tint>()
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintPath = android.graphics.Path()
    private val tintBounds = android.graphics.RectF()
    private var folded: Fold? = null
    private val style get() = view.style
    private var version = 0L
    private var lastWindow: Window? = null
    private data class Window(val version: Long, val start: Int, val end: Int, val firstActive: Int, val lastActive: Int, val width: Int)
    private var fenceOffset = 0
    private var fenceAtOffset = ""
    private class Fold : NoCopySpan
    fun connect(attachments: io.github.mangi.eta.mean.files.AttachmentStore?) { assets.connect(attachments) }

    fun sourceChanged(earliestEdit: Int = 0) {
        version++
        if (earliestEdit < fenceOffset) {
            fenceOffset = 0
            fenceAtOffset = ""
        }
    }

    // Cache the opening fence at the start of the overscan window. Ordinary keystrokes,
    // selection moves and scrolling down never rescan the entire prefix of a long manuscript.
    private fun fenceAt(text: CharSequence, low: Int): String {
        if (low < fenceOffset) {
            fenceOffset = 0
            fenceAtOffset = ""
        }
        while (fenceOffset < low) {
            val end = text.lineLimit(fenceOffset)
            fenceAtOffset = nextFence(text, fenceOffset, end, fenceAtOffset)
            fenceOffset = end + 1
        }
        return fenceAtOffset
    }
    fun dispose() { assets.release(); displayed.clear(); requested.clear(); tints.clear() }

    // BackgroundColorSpan extends through paragraph spacing. Keep code and highlight
    // behind the glyphs and let Layout resolve the selection geometry for bidi text.
    fun drawTints(canvas: Canvas, lines: Layout) {
        if (tints.isEmpty()) return
        val text = view.editableText
        val first = lines.getLineForVertical(view.scrollY - view.totalPaddingTop)
        val last = lines.getLineForVertical(view.scrollY + view.height - view.totalPaddingTop)
        val origin = canvas.save()
        canvas.translate(view.totalPaddingLeft.toFloat(), view.totalPaddingTop.toFloat())
        val em = view.textSize
        for (tint in tints) {
            val start = text.getSpanStart(tint)
            val end = text.getSpanEnd(tint)
            if (start < 0 || end <= start || end > lines.text.length) continue
            tintPaint.color = tint.color
            for (row in maxOf(first, lines.getLineForOffset(start))..minOf(last, lines.getLineForOffset(end - 1))) {
                val a = maxOf(start, lines.getLineStart(row))
                val b = minOf(end, lines.getLineEnd(row))
                if (a >= b) continue
                val baseline = lines.getLineBaseline(row)
                val top = maxOf(lines.getLineTop(row).toFloat(), baseline - .94f * em)
                val bottom = minOf(lines.getLineBottom(row).toFloat(), baseline + .27f * em)
                lines.getSelectionPath(a, b, tintPath)
                if (tintPath.isRect(tintBounds)) {
                    canvas.drawRoundRect(tintBounds.left - em * .06f, top,
                        tintBounds.right + em * .06f, bottom, .14f * em, .14f * em, tintPaint)
                } else {
                    val clip = canvas.save()
                    canvas.clipRect(0f, top, lines.width.toFloat(), bottom)
                    canvas.drawPath(tintPath, tintPaint)
                    canvas.restoreToCount(clip)
                }
            }
        }
        canvas.restoreToCount(origin)
    }

    fun decorate(text: Editable, layout: Layout, caret: Caret) {
        val startLine = layout.getLineForVertical((view.scrollY - view.height - view.paddingTop).coerceAtLeast(0))
        val endLine = layout.getLineForVertical(view.scrollY + 2 * view.height)
        val low = text.lineBegin(layout.getLineStart(startLine))
        val high = text.lineLimit(layout.getLineEnd(endLine))
        val firstActive = text.lineBegin(caret.left)
        val lastActive = if (caret.left == caret.right) firstActive else text.lineBegin(caret.right)
        val window = Window(version + assets.version, low, high, firstActive, lastActive, view.availableWidth)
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
        var code = if (style.markdown) fenceAt(text, low) else ""
        while (offset < high && offset < text.length) {
            val end = text.lineLimit(offset)
            val active = caret.right >= offset && caret.left <= end
            val next = if (style.markdown) nextFence(text, offset, end, code) else ""
            if (offset !in from until until && end > offset) {
                if (style.focusParagraph && !active) foreground(offset, end, style.ink.opacity(.70f))
                if (style.paragraphGap > 0f) {
                    val px = view.dp(style.paragraphGap.coerceIn(0f, 64f)).roundToInt()
                    mark(end - 1, end, "space$px") { ParagraphHeight(px) }
                }
                val fenced = next != code
                if (style.markdown && (fenced || code.isNotEmpty())) {
                    val line = text.subSequence(offset, minOf(end, offset + 8192)).toString()
                    mark(offset, end, "mono") { TypefaceSpan("monospace") }
                    mark(offset, end, "code${style.ink}") { BackgroundColorSpan(style.ink.opacity(.055f)) }
                    mark(offset, end, "code-size") { RelativeSizeSpan(.88f) }
                    val inset = (view.textSize * .75f).roundToInt()
                    mark(offset, end, "code-inset$inset") { LeadingMarginSpan.Standard(inset) }
                    if (fenced) {
                        if (!active) label(offset, end, line.trimStart().drop(maxOf(code.length, next.length)).take(48).ifBlank { "·" })
                    } else for (word in keyword.findAll(line)) foreground(offset + word.range.first, offset + word.range.last + 1, style.accent)
                } else {
                    if (style.indent > 0 && text[offset] !in "#-+|> " && (!style.markdown || text[offset] !in "*!_" && !text[offset].isDigit())) {
                        val amount = minOf(view.textSize * style.indent.coerceAtMost(6), view.availableWidth * .36f).roundToInt()
                        mark(offset, end, "indent$amount") { LeadingMarginSpan.Standard(amount, 0) }
                    }
                    if (style.markdown) {
                        // Avoid running inline regular expressions over an entire book pasted without newlines.
                        val left = maxOf(offset, layout.getLineStart(startLine) - 512)
                        val right = minOf(end, layout.getLineEnd(endLine) + 512)
                        if (right > left) styleLine(text.subSequence(left, right).toString(), left, active, left == offset, right == end)
                    }
                }
            }
            code = next
            offset = end + 1
        }
        assets.endWindow()
        // Touch only decorations that changed. Removing/replacing all spans on every key loses IME stability.
        for ((key, span) in displayed) {
            if (requested[key] !== span || text.getSpanStart(span) != key.start || text.getSpanEnd(span) != key.end) text.removeSpan(span)
        }
        tints.clear()
        for ((key, span) in requested) {
            if (span is Tint) tints.add(span)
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
    private fun styleLine(line: String, start: Int, active: Boolean, full: Boolean, complete: Boolean) {
        val end = start + line.length
        var bodyStart = 0
        if (full) {
            val header = WritingRules.heading.find(line)
            val task = todo.find(line)
            val list = bullet.find(line)
            when {
                header != null -> {
                    val n = header.groupValues[1].length
                    mark(start, end, "heading$n") { RelativeSizeSpan(headingScale(n)) }
                    if (n < 6) mark(start, end, "heading-weight") { StyleSpan(Typeface.BOLD) }
                    if (n == 1 && start == 0) {
                        mark(start, end, "chapter") { AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER) }
                    }
                    val gap = (view.textSize * (if (n == 1 && start == 0) 1.2f else .55f) - view.dp(style.paragraphGap)).roundToInt()
                    if (gap > 0 && complete) mark(end - 1, end, "heading-space$gap") { ParagraphHeight(gap) }
                    if (!active) hide(start, start + header.value.length)
                }
                line.startsWith('>') -> {
                    val rail = view.dp(3f).roundToInt().coerceAtLeast(1)
                    val gap = (view.textSize * .8f).roundToInt()
                    val color = style.ink.opacity(.58f)
                    mark(start, end, "quote/$rail/$gap/$color") { QuoteSpan(color, rail, gap) }
                    if (!style.focusParagraph || active) foreground(start, end, style.ink.opacity(.8f))
                    if (!active) hide(start, start + if (line.startsWith("> ")) 2 else 1)
                }
                list != null -> {
                    bodyStart = task?.value?.length ?: list.value.length
                    val symbol = list.groupValues[2]
                    val inset = (view.textSize * (if (task != null) 1.7f else 1.35f) + view.paint.measureText(list.groupValues[1])).roundToInt()
                    mark(start, end, "hanging$inset") { LeadingMarginSpan.Standard(0, inset) }
                    if (task != null) {
                        val done = task.groupValues[1] != " "
                        if (!active) label(start, start + task.value.length, if (done) "☑  " else "☐  ")
                        if (done) mark(start + task.value.length, end, "done") { StrikethroughSpan() }
                    } else if (!active && symbol.length == 1) {
                        val indent = list.groupValues[1].length
                        label(start + indent, start + list.value.length, if (indent > 0) "◦   " else "•   ")
                    }
                }
                !active && complete && line.trim() in rules -> {
                    mark(start, end, "rule-center") { AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER) }
                    mark(start, end, "rule${style.ink}") { RenderedMark("*   *   *", style.ink.opacity(.64f), -1) }
                    return
                }
                !active && complete && line.startsWith('|') && line.endsWith('|') && line.count { it == '|' } in 3..25 -> {
                    table(line, start)
                    return
                }
            }
        }
        val body = line.substring(bodyStart)
        val base = start + bodyStart
        inlineMarks(body) { m ->
            val a = base + m.start
            val b = base + m.end
            val left = base + m.left
            val right = base + m.right
            when (m.kind) {
                InlineKind.IMAGE -> {
                    if (!active) {
                        val image = assets.image(m.target)
                        if (full && complete && a == start && b == end) {
                            mark(a, b, "figure") { AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER) }
                        }
                        if (image != null) mark(a, b, image to view.availableWidth) { InlineImage(image, view.availableWidth) }
                        else label(a, b, "▧  ${body.substring(m.left, m.right).ifBlank { "图片" }}")
                    }
                    return@inlineMarks
                }
                InlineKind.NOTE, InlineKind.SUP, InlineKind.SUB -> {
                    if (m.kind == InlineKind.SUB) mark(left, right, "sub") { SubscriptSpan() }
                    else mark(left, right, "sup") { SuperscriptSpan() }
                    mark(left, right, "note-size") { RelativeSizeSpan(.75f) }
                }
                InlineKind.LINK -> {
                    if (left == right) return@inlineMarks
                    mark(left, right, "url") { UnderlineSpan() }
                    mark(left, right, "link-weight") { StyleSpan(Typeface.BOLD) }
                }
                InlineKind.MATH -> {
                    if (!active) {
                        val formula = body.substring(m.left, m.right)
                        val math = assets.math(formula)
                        if (math != null) mark(a, b, "math/$formula/${style.ink}/${view.textSize}/${view.availableWidth}") {
                            FormulaSpan(math, view.textSize, style.ink, view.availableWidth)
                        } else foreground(a, b, style.accent)
                    }
                    return@inlineMarks
                }
                InlineKind.CODE, InlineKind.KEY -> {
                    mark(left, right, "mono") { TypefaceSpan("monospace") }
                    mark(left, right, "inline-size") { RelativeSizeSpan(.85f) }
                    mark(left, right, "inline${style.ink}") { Tint(style.ink.opacity(.09f)) }
                    if (m.kind == InlineKind.KEY) mark(left, right, "kbd") { StyleSpan(Typeface.BOLD) }
                }
                InlineKind.HIGHLIGHT -> mark(left, right, "mark${style.ink}") { Tint(style.ink.opacity(.14f)) }
                InlineKind.UNDERLINE -> mark(left, right, "underline") { UnderlineSpan() }
                InlineKind.STRIKE -> mark(left, right, "strike") { StrikethroughSpan() }
                InlineKind.STRONG -> mark(left, right, "bold") { StyleSpan(Typeface.BOLD) }
                InlineKind.EMPHASIS -> mark(left, right, "italic") { StyleSpan(Typeface.ITALIC) }
                InlineKind.TEXT -> return@inlineMarks
            }
            if (!active) { hide(a, left); hide(right, b) }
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
            val content = line.substring(a + 1, b).trim().replace("\\|", "|")
            val ink = style.ink
            mark(start + a, start + b + if (i == pipes.lastIndex) 1 else 0, "cell/$divider/$width/$ink/$content") {
                RenderedMark(content, ink, width, divider)
            }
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
        fun nextFence(text: CharSequence, start: Int, end: Int, open: String): String {
            var first = start
            while (first < end && first - start < 3 && text[first] == ' ') first++
            if (end - first < 3 || (text[first] != '`' && text[first] != '~')) return open
            val char = text[first]
            var after = first + 1
            while (after < end && text[after] == char) after++
            if (after - first < 3) return open
            if (open.isEmpty()) return char.toString().repeat(after - first)
            if (char != open[0] || after - first < open.length) return open
            while (after < end && text[after].isWhitespace()) after++
            return if (after == end) "" else open
        }

        val todo = Regex("^[-+*] \\[([xX ])\\] ")
        val bullet = Regex("^([ \\t]*)([-+*]|[0-9]{1,9}[.)]) +")
        val rules = setOf("---", "***", "___")
        val keyword = Regex("\\b(?:fun|return|if|else|true|false|class|object|data|for|while|null|def|import|val|var|const|let|async|await|function)\\b")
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

private class RenderedMark(
    private val value: String, private val ink: Int, private val width: Int, private val divider: Boolean = false,
) : ReplacementSpan(), NoCopySpan {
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
            if (divider) {
                paint.color = ink.opacity(.25f)
                canvas.drawRect(x, mid, x + width, mid + max(1f, pad * .15f), paint)
            }
            else {
                val bound = (width - pad * 2).coerceAtLeast(0f)
                val clipped = paint.measureText(value) > bound
                val count = if (clipped) paint.breakText(value, true, max(0f, bound - paint.measureText("…")), null) else value.length
                canvas.drawText(value, 0, count, x + pad, y.toFloat(), paint)
                if (clipped && paint.measureText("…") <= bound) canvas.drawText("…", x + pad + paint.measureText(value, 0, count), y.toFloat(), paint)
                paint.color = ink.opacity(.15f)
                canvas.drawRect(x, y + pad, x + width, y + pad + max(1f, pad * .1f), paint)
            }
        }
        paint.color = original
    }
}

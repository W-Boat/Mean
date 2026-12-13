package io.github.mangi.eta.mean.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import io.github.mangi.eta.mean.markdown.InlineKind
import io.github.mangi.eta.mean.markdown.headingScale
import java.io.OutputStream

private const val WIDTH = 1080
private const val MAX_HEIGHT = 4096
private const val SIDE = 86
private const val TOP = 126
private const val FOOT = 114
private const val BOTTOM = MAX_HEIGHT - FOOT
private val ink = 0xff252527.toInt()
private val subdued = 0xff656567.toInt()
private val accent = 0xff171719.toInt()
private val lineColor = 0xffd6d6d8.toInt()

private fun textBrush(size: Float, color: Int, face: Typeface = Typeface.DEFAULT) =
    TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = size
        typeface = face
        this.color = color
    }

private fun PrintBlock.layout(width: Int): StaticLayout {
    val brush = when (type) {
        BlockType.TITLE -> textBrush(77f, ink, Typeface.DEFAULT_BOLD)
        BlockType.HEADING, BlockType.SUBHEADING -> textBrush(39f * headingScale(level), ink,
            if (level == 6) Typeface.DEFAULT else Typeface.DEFAULT_BOLD)
        BlockType.TABLE -> textBrush(34f, ink, if (level == 1) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
        BlockType.RULE -> textBrush(49f, 0xffa6a6a8.toInt(), Typeface.SERIF)
        BlockType.QUOTE -> textBrush(37f, subdued)
        BlockType.ANSWER -> textBrush(33f, accent, Typeface.DEFAULT_BOLD)
        BlockType.CODE -> textBrush(32f, ink, Typeface.MONOSPACE)
        else -> textBrush(39f, ink, Typeface.SERIF)
    }
    if (type == BlockType.BODY || type == BlockType.HEADING) brush.letterSpacing = .025f
    val styled = SpannableStringBuilder()
    runs { run ->
        val start = styled.length
        styled.append(run.text)
        fun applySpan(span: Any) {
            if (start < styled.length) styled.setSpan(span, start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        when (run.type) {
            InlineKind.STRONG -> applySpan(StyleSpan(Typeface.BOLD))
            InlineKind.EMPHASIS -> applySpan(StyleSpan(Typeface.ITALIC))
            InlineKind.STRIKE -> applySpan(StrikethroughSpan())
            InlineKind.KEY, InlineKind.CODE -> {
                applySpan(TypefaceSpan("monospace"))
                applySpan(RelativeSizeSpan(.85f))
                applySpan(BackgroundColorSpan(0xfff2f2f3.toInt()))
                if (run.type == InlineKind.KEY) applySpan(StyleSpan(Typeface.BOLD))
            }
            InlineKind.LINK -> {
                applySpan(ForegroundColorSpan(accent))
                applySpan(StyleSpan(Typeface.BOLD))
                applySpan(UnderlineSpan())
            }
            InlineKind.UNDERLINE -> applySpan(UnderlineSpan())
            InlineKind.HIGHLIGHT -> applySpan(BackgroundColorSpan(0xffe5e5e5.toInt()))
            InlineKind.NOTE, InlineKind.SUP, InlineKind.SUB -> {
                applySpan(RelativeSizeSpan(.75f))
                applySpan(if (run.type == InlineKind.SUB) SubscriptSpan() else SuperscriptSpan())
            }
            else -> Unit
        }
    }
    if (type == BlockType.LIST && styled.isNotEmpty()) {
        styled.setSpan(LeadingMarginSpan.Standard(0, 58), 0, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    return StaticLayout.Builder.obtain(styled, 0, styled.length, brush, width)
        .setAlignment(if (type == BlockType.RULE) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).setIncludePad(true)
        .setLineSpacing(if (type == BlockType.CODE) 7f else 16f, 1f)
        .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build()
}

private data class ImageSlice(
    val layout: StaticLayout, val type: BlockType, val y: Int,
    val offset: Int = 0, val height: Int = 0, val indent: Int = 0,
) {
    fun draw(canvas: Canvas, brush: Paint) {
        val top = y.toFloat()
        val bottom = top + height
        when (type) {
            BlockType.QUOTE -> {
                brush.color = 0xffbdbdbf.toInt()
                canvas.drawRoundRect(SIDE.toFloat(), top, SIDE + 8f, bottom, 3f, 3f, brush)
            }
            BlockType.CODE -> {
                brush.color = 0xfff4f4f5.toInt()
                canvas.drawRect(SIDE.toFloat(), top - 4f, WIDTH - SIDE.toFloat(), bottom + 4f, brush)
            }
            BlockType.TABLE -> if (indent == 0) {
                brush.color = lineColor
                canvas.drawRect(SIDE.toFloat(), bottom + 5f, WIDTH - SIDE.toFloat(), bottom + 7f, brush)
            }
            else -> Unit
        }
        val save = canvas.save()
        canvas.clipRect((SIDE + indent).toFloat(), top, (SIDE + indent + layout.width).toFloat(), bottom)
        canvas.translate((SIDE + indent).toFloat(), top - offset)
        layout.draw(canvas)
        canvas.restoreToCount(save)
    }
}

/** Allocate only the current page. A very long paragraph can cross pages at measured line tops. */
internal fun Publication.renderImages(target: (Int, (OutputStream) -> Unit) -> Unit): Int {
    val pieces = mutableListOf<ImageSlice>()
    val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    val caption = textBrush(25f, subdued)
    val label = TextUtils.ellipsize(name, caption, WIDTH - SIDE * 2f - 152, TextUtils.TruncateAt.END).toString()
    var page = 0
    var cursor = TOP
    fun flushPage() {
        if (pieces.isEmpty()) return
        checkExportActive()
        val height = (cursor + FOOT).coerceIn(390, MAX_HEIGHT)
        val bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.RGB_565)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(0xffffffff.toInt())
            brush.color = accent
            canvas.drawRoundRect(SIDE.toFloat(), 74f, SIDE + 70f, 81f, 3.5f, 3.5f, brush)
            for (piece in pieces) piece.draw(canvas, brush)
            brush.color = lineColor
            canvas.drawRect(SIDE.toFloat(), height - 90f, WIDTH - SIDE.toFloat(), height - 88f, brush)
            canvas.drawText(label, SIDE.toFloat(), height - 42f, caption)
            val number = (++page).toString().padStart(2, '0')
            canvas.drawText(number, WIDTH - SIDE - caption.measureText(number), height - 42f, caption)
            target(page) { stream -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) }
        } finally { bitmap.recycle() }
        pieces.clear()
        cursor = TOP
    }
    for (paper in papers) {
        blocks(paper) { block ->
            checkExportActive()
            val kind = block.type
            val lead = when (kind) {
                BlockType.TITLE, BlockType.HEADING, BlockType.ANSWER, BlockType.SUBHEADING -> 42
                BlockType.LIST -> 13
                BlockType.CODE -> if (pieces.lastOrNull()?.type == BlockType.CODE) 8 else 26
                BlockType.TABLE -> if (pieces.lastOrNull()?.type == BlockType.TABLE) 15 else 40
                BlockType.RULE -> 56
                else -> 26
            }
            if (cursor + lead + 110 > BOTTOM) flushPage()
            if (kind == BlockType.TABLE) {
                val column = (WIDTH - SIDE * 2) / block.cells.size
                val layouts = block.cells.map { block.copy(text = it, cells = emptyList()).layout(column - 12) }
                val height = layouts.maxOf { it.height }
                if (height < BOTTOM - TOP && cursor + lead + height > BOTTOM) flushPage()
                if (pieces.isNotEmpty()) cursor += lead
                // Very tall cells may cross pages. Each cell continues at its own next line.
                val starts = IntArray(layouts.size)
                while (true) {
                    checkExportActive()
                    var more = false
                    var drawn = 0
                    val rowStart = pieces.size
                    for ((index, cell) in layouts.withIndex()) {
                        val first = starts[index]
                        if (first == cell.lineCount) continue
                        val top = cell.getLineTop(first)
                        var last = first
                        while (last < cell.lineCount && cursor + cell.getLineBottom(last) - top <= BOTTOM) last++
                        if (last < cell.lineCount) more = true
                        if (last == first) continue
                        val used = cell.getLineBottom(last - 1) - top
                        pieces.add(ImageSlice(cell, kind, cursor, top, used, index * column))
                        drawn = maxOf(drawn, used)
                        starts[index] = last
                    }
                    // A single baseline for the row separator even when some cells wrap.
                    if (pieces.size > rowStart) {
                        val first = pieces[rowStart]
                        if (first.height < drawn) pieces[rowStart] = first.copy(height = drawn)
                    }
                    cursor += drawn
                    if (!more) break
                    check(pieces.isNotEmpty())
                    flushPage()
                }
                return@blocks
            }
            val indent = when (kind) { BlockType.QUOTE -> 40; BlockType.CODE -> 26; BlockType.LIST -> block.level * 36; else -> 0 }
            val layout = block.layout(WIDTH - SIDE * 2 - 2 * indent)
            var start = 0
            val reserve = if (kind in listOf(BlockType.TITLE, BlockType.HEADING, BlockType.SUBHEADING, BlockType.ANSWER)) 94 else 0
            if (pieces.isNotEmpty() && layout.height + reserve < BOTTOM - TOP &&
                cursor + lead + layout.height + reserve > BOTTOM) flushPage()
            if (pieces.isNotEmpty()) cursor += lead
            while (start < layout.lineCount) {
                val offset = layout.getLineTop(start)
                var end = start
                while (end < layout.lineCount && cursor + layout.getLineBottom(end) - offset <= BOTTOM) end++
                if (end == start) {
                    check(pieces.isNotEmpty())
                    flushPage()
                    continue
                }
                if (layout.lineCount - end == 1 && end - start >= 3) end--
                val height = layout.getLineBottom(end - 1) - offset
                pieces.add(ImageSlice(layout, kind, cursor, offset, height, indent))
                cursor += height
                start = end
                if (start < layout.lineCount) flushPage()
            }
        }
        flushPage()
    }
    require(page > 0)
    return page
}

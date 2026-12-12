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
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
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
        BlockType.TITLE -> textBrush(61f, ink, Typeface.DEFAULT_BOLD)
        BlockType.HEADING -> textBrush(49f, ink, Typeface.DEFAULT_BOLD)
        BlockType.SUBHEADING -> textBrush(42f, ink, Typeface.DEFAULT_BOLD)
        BlockType.QUOTE -> textBrush(37f, subdued)
        BlockType.ANSWER -> textBrush(33f, accent, Typeface.DEFAULT_BOLD)
        BlockType.CODE -> textBrush(32f, ink, Typeface.MONOSPACE)
        else -> textBrush(39f, ink)
    }
    val styled = SpannableStringBuilder()
    runs { run ->
        val start = styled.length
        styled.append(run.text)
        val span = when (run.type) {
            RunType.STRONG -> StyleSpan(Typeface.BOLD)
            RunType.EMPHASIS -> StyleSpan(Typeface.ITALIC)
            RunType.STRIKE -> StrikethroughSpan()
            RunType.MONO -> TypefaceSpan("monospace")
            RunType.LINK -> ForegroundColorSpan(accent)
            RunType.NORMAL -> null
        }
        if (span != null) styled.setSpan(span, start, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    return StaticLayout.Builder.obtain(styled, 0, styled.length, brush, width)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(true)
        .setLineSpacing(if (type == BlockType.CODE) 7f else 16f, 1f)
        .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build()
}

private data class ImageSlice(
    val layout: StaticLayout?, val type: BlockType, val y: Int,
    val offset: Int = 0, val height: Int = 0, val indent: Int = 0,
) {
    fun draw(canvas: Canvas, brush: Paint) {
        val top = y.toFloat()
        val bottom = top + height
        when (type) {
            BlockType.QUOTE -> {
                brush.color = accent
                canvas.drawRoundRect(SIDE.toFloat(), top + 4f, SIDE + 5f, bottom - 4f, 3f, 3f, brush)
            }
            BlockType.CODE -> {
                brush.color = 0xfff4f4f5.toInt()
                canvas.drawRect(SIDE.toFloat(), top - 4f, WIDTH - SIDE.toFloat(), bottom + 4f, brush)
            }
            BlockType.RULE -> {
                brush.color = lineColor
                canvas.drawRect(WIDTH / 2f - 65f, top, WIDTH / 2f + 65f, top + 3f, brush)
            }
            else -> Unit
        }
        if (layout == null) return
        val save = canvas.save()
        canvas.clipRect(0f, top, WIDTH.toFloat(), bottom)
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
                else -> 26
            }
            if (cursor + lead + 110 > BOTTOM) flushPage()
            if (kind == BlockType.RULE) {
                if (pieces.isNotEmpty()) {
                    pieces.add(ImageSlice(null, kind, cursor + lead))
                    cursor += lead + 10
                }
                return@blocks
            }
            val indent = when (kind) { BlockType.QUOTE -> 34; BlockType.CODE -> 22; else -> 0 }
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

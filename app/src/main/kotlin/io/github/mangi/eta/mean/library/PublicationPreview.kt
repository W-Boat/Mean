package io.github.mangi.eta.mean.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.shell.PageFont
import io.github.mangi.eta.mean.markdown.InlineKind
import io.github.mangi.eta.mean.markdown.headingScale
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun Publication.markdownSample(plain: Boolean = false): String {
    val paper = papers.first()
    val body = paper.text.clipped(1200)
    if (body.length < paper.text.length) return "$body…"
    if (!answers) return body
    return buildString {
        append(body)
        for (reply in paper.replies) {
            if (length >= 1200) break
            if (reply.publishable) append(if (plain) "\n\n回答\n" else "\n\n### 回答\n\n").append(reply.text.clipped(1200 - length.coerceAtMost(1200)))
        }
    }
}

/** Keep the settings screen bounded even when the first chapter has no paragraph breaks. */
internal fun Publication.previewBlocks(): List<PrintBlock> {
    val source = papers.first()
    val paper = source.copy(
        text = source.text.clipped(4096),
        replies = if (answers) source.replies.asSequence()
            .filter { it.publishable }
            .take(2).map { it.copy(text = it.text.clipped(512)) }.toList() else emptyList(),
    )
    return buildList {
        blocks(paper) { if (size < 8) add(it) }
    }
}

internal fun PrintBlock.annotated(ink: Color): AnnotatedString = buildAnnotatedString {
    runs { run ->
        val style = when (run.type) {
            InlineKind.STRONG -> SpanStyle(fontWeight = FontWeight.SemiBold)
            InlineKind.EMPHASIS -> SpanStyle(fontStyle = FontStyle.Italic)
            InlineKind.CODE, InlineKind.KEY -> SpanStyle(
                fontFamily = FontFamily.Monospace, fontSize = .85.em, background = ink.copy(alpha = .07f),
                fontWeight = if (run.type == InlineKind.KEY) FontWeight.Bold else FontWeight.Normal,
            )
            InlineKind.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
            InlineKind.UNDERLINE -> SpanStyle(textDecoration = TextDecoration.Underline)
            InlineKind.LINK -> SpanStyle(fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)
            InlineKind.HIGHLIGHT -> SpanStyle(background = ink.copy(alpha = .13f))
            InlineKind.NOTE, InlineKind.SUP -> SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = .75.em)
            InlineKind.SUB -> SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = .75.em)
            else -> SpanStyle()
        }
        withStyle(style) { append(run.text) }
    }
}

@Composable
internal fun PublicationPreview(edition: Publication, modifier: Modifier = Modifier) {
    val ink = MiuixTheme.colorScheme.onSurface
    val blocks = remember(edition) { edition.previewBlocks() }
    Column(modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
        blocks.forEachIndexed { index, block ->
            val previous = blocks.getOrNull(index - 1)?.type
            val kind = block.type
            val heading = kind == BlockType.HEADING || kind == BlockType.SUBHEADING
            val gap = when {
                index == 0 -> 0
                previous == kind && (kind == BlockType.CODE || kind == BlockType.TABLE) -> 0
                previous == kind && (kind == BlockType.LIST || kind == BlockType.QUOTE) -> 4
                heading && previous == BlockType.BODY -> 24
                else -> 12
            }
            val line = Modifier.fillMaxWidth().padding(top = gap.dp)
            if (kind == BlockType.TABLE) {
                Row(line.drawBehind {
                    drawLine(ink.copy(alpha = .19f), Offset(0f, size.height), Offset(size.width, size.height))
                }) {
                    block.cells.forEach { cell ->
                        BasicText(
                            remember(cell, ink) { PrintBlock(BlockType.BODY, cell).annotated(ink) },
                            Modifier.weight(1f).padding(vertical = 6.dp, horizontal = 2.dp),
                            style = TextStyle(color = ink, fontSize = 13.sp, fontWeight = if (block.level == 1) FontWeight.SemiBold else FontWeight.Normal),
                            maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                val fontSizeSp = when {
                    kind == BlockType.TITLE -> 28f
                    heading -> 15f * headingScale(block.level)
                    kind == BlockType.CODE -> 13f
                    kind == BlockType.RULE -> 21f
                    else -> 15f
                }
                val strong = kind == BlockType.TITLE || kind == BlockType.ANSWER || heading && block.level < 6
                val textStyle = TextStyle(
                    color = when (kind) {
                        BlockType.QUOTE -> ink.copy(alpha = .78f)
                        BlockType.RULE -> ink.copy(alpha = .42f)
                        else -> ink
                    },
                    fontSize = fontSizeSp.sp,
                    fontFamily = if (kind == BlockType.CODE) FontFamily.Monospace else PageFont,
                    fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
                    lineHeight = (fontSizeSp * if (strong) 1.33f else 1.65f).sp,
                    letterSpacing = if (heading) .045.em else if (kind == BlockType.CODE) 0.em else .02.em,
                    textIndent = if (kind == BlockType.LIST) TextIndent(0.em, 1.5.em) else TextIndent.None,
                    textAlign = when (kind) {
                        BlockType.RULE -> TextAlign.Center
                        BlockType.BODY -> TextAlign.Justify
                        else -> TextAlign.Start
                    },
                )
                val decoration = when (kind) {
                    BlockType.CODE -> line.background(ink.copy(alpha = .055f), RoundedCornerShape(4.dp)).padding(horizontal = 12.dp, vertical = 3.dp)
                    BlockType.QUOTE -> line.drawBehind {
                        val x = 1.5.dp.toPx()
                        drawLine(ink.copy(alpha = .25f), Offset(x, 0f), Offset(x, size.height), strokeWidth = x * 2)
                    }.padding(start = 14.dp)
                    BlockType.LIST -> line.padding(start = (block.level * 12).dp)
                    else -> line
                }
                Box(decoration) {
                    BasicText(remember(block, ink) { block.annotated(ink) }, Modifier.fillMaxWidth(), style = textStyle,
                        maxLines = 5, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

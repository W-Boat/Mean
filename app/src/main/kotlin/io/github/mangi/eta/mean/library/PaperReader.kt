package io.github.mangi.eta.mean.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafButton
import io.github.mangi.eta.mean.shell.PageFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

@Composable
internal fun BookThumbnail() {
    Image(painterResource(R.drawable.mean_window), null, contentScale = ContentScale.Crop,
        modifier = Modifier.size(60.dp, 70.dp).clip(RoundedCornerShape(8.dp)).drawWithCache {
            val moon = Offset(size.width * .73f, size.height * .28f)
            val radius = 8.dp.toPx()
            val glow = Brush.radialGradient(listOf(Color(0x66FFE490), Color.Transparent), moon, radius * 2.5f)
            onDrawWithContent {
                drawContent()
                drawCircle(glow, radius * 2.5f, moon)
                drawCircle(Color(0xFFFFEFA9), radius, moon)
            }
        })
}

@Composable
internal fun BookCover(book: String, branch: String, chapter: Int, nextChapter: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(20.dp))
        .clickable(role = Role.Button, onClickLabel = "新建下一章", onClick = nextChapter)) {
        Image(painterResource(R.drawable.mean_window), null, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize().drawWithCache {
                val shade = Brush.horizontalGradient(listOf(Color(0xCB071237), Color(0x18071636)))
                val moon = Offset(size.width * .82f, size.height * .24f)
                val radius = minOf(23.dp.toPx(), size.width * .07f)
                val glow = Brush.radialGradient(listOf(Color(0x76FFDC89), Color.Transparent), moon, 3.5f * radius)
                onDrawWithContent {
                    drawContent()
                    drawRect(shade)
                    drawCircle(glow, 3.5f * radius, moon)
                    drawCircle(Color(0xFFFFEFA9), radius, moon)
                }
            })
        Column(Modifier.fillMaxWidth(.78f).heightIn(min = 210.dp).padding(20.dp), verticalArrangement = Arrangement.Center) {
            BasicText(book, style = TextStyle(color = Color.White, fontFamily = PageFont, fontSize = 23.sp,
                fontWeight = FontWeight.Bold, lineHeight = 34.sp))
            BasicText(if (chapter > 0) "$branch　写至第 $chapter 章" else branch, Modifier.padding(top = 7.dp, bottom = 16.dp),
                style = TextStyle(color = Color.White, fontSize = 14.sp))
            BasicText("新建下一章", Modifier.background(Color.White, RoundedCornerShape(25.dp)).padding(horizontal = 15.dp, vertical = 7.dp),
                style = TextStyle(color = Color(0xFF102356), fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
        }
    }
}

/** Read the whole body using the same local Markdown parser as export. Never load a remote image or a reply. */
@Composable
internal fun PaperReader(paper: Paper, modifier: Modifier = Modifier, onBack: () -> Unit, onWrite: () -> Unit) {
    BackHandler(onBack = onBack)
    val blocks by produceState<List<PrintBlock>?>(null, paper) {
        value = null
        value = runInterruptible(Dispatchers.Default) {
            buildList { Publication(listOf(paper), "").blocks(paper) { add(it) } }
        }
    }
    CollectionPage("阅读", onBack, modifier) {
        if (blocks == null) item { CollectionStatus("正在排版…") }
        else if (paper.text.isBlank()) item { CollectionStatus("这篇文稿还没有正文。") }
        else itemsIndexed(blocks.orEmpty(), key = { index, _ -> index }, contentType = { _, b -> b.type }) { _, block ->
            val colors = Ink.current
            val code = block.type == BlockType.CODE
            val size = when (block.type) {
                BlockType.TITLE -> 27
                BlockType.HEADING -> 23
                BlockType.SUBHEADING -> 20
                BlockType.CODE, BlockType.TABLE -> 15
                else -> 18
            }
            val ink = if (block.type == BlockType.QUOTE) colors.blue else colors.ink
            val body = remember(block, ink) {
                if (block.type == BlockType.TABLE) PrintBlock(BlockType.BODY, block.cells.joinToString("　│　")).annotated(ink)
                else block.annotated(ink)
            }
            val line = Modifier.fillMaxWidth().then(when {
                code -> Modifier.background(colors.mist).padding(horizontal = 12.dp)
                size > 18 -> Modifier.semantics { heading() }.padding(top = 13.dp, bottom = 7.dp)
                block.type == BlockType.LIST -> Modifier.padding(start = (block.level * 12).dp)
                else -> Modifier.padding(vertical = 5.dp)
            })
            SelectionContainer {
                BasicText(body, line, style = TextStyle(color = ink, fontSize = size.sp,
                    fontFamily = if (code) FontFamily.Monospace else PageFont,
                    fontWeight = if (code) FontWeight.Normal else FontWeight.Bold,
                    textAlign = if (block.type == BlockType.RULE) TextAlign.Center else TextAlign.Start,
                    letterSpacing = .02.em, lineHeight = (size * if (size > 18) 1.5f else 1.82f).sp))
            }
        }
        item(key = "return") { LeafButton("回到正文", Modifier.fillMaxWidth().padding(top = 16.dp), click = onWrite) }
    }
}

@Composable
internal fun PaperExcerpt(body: String) {
    BasicText(body, Modifier.fillMaxWidth().padding(vertical = 12.dp)
        .background(Ink.current.mist, RoundedCornerShape(18.dp)).padding(18.dp),
        style = TextStyle(color = Ink.current.ink, fontFamily = PageFont, fontWeight = FontWeight.Bold,
            fontSize = 17.sp, letterSpacing = .02.em, lineHeight = 31.sp))
}

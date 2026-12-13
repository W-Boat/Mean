package io.github.mangi.eta.mean.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.library.label
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.BookCourseSchedule
import top.yukonga.miuix.kmp.icon.symbol.Maintenance
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

@Composable
internal fun ManuscriptBar(desk: Desk, modifier: Modifier, history: () -> Unit) {
    val colors = Ink.current
    val doc = desk.paper
    val heading = doc.title.ifBlank { doc.book.ifBlank { "文稿" } }
    val status = when {
        desk.failure -> "重试保存"
        doc.text.isEmpty() -> "未落笔"
        desk.savedRevision == doc.revision -> "已保存"
        else -> "保存中"
    }
    val shape = RoundedCornerShape(15.dp)
    Row(modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp)
        .height(49.dp).clip(shape).background(colors.ink.copy(alpha = .022f).compositeOver(colors.paper))
        .border(1.dp, colors.line, shape).testTag("mean_manuscript_bar"), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClickLabel = "打开文稿", onClick = history)
            .padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.BookCourseSchedule), contentDescription = null,
                modifier = Modifier.size(21.dp), tint = colors.ink)
            Label(heading, size = 16, strong = true, lines = 1)
        }
        if (desk.failure) Action("重试保存") { desk.flush() }
        else Column(Modifier.widthIn(max = 92.dp).padding(end = 4.dp).semantics { contentDescription = status },
            horizontalAlignment = Alignment.End) {
            Label("${doc.text.length} 字", size = 13, color = colors.muted, lines = 1)
        }
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(13.dp)).clickable(role = Role.Button) {
            desk.openPage(Page.APPEARANCE)
        }, contentAlignment = Alignment.Center) {
            Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Maintenance), contentDescription = "写作设置",
                modifier = Modifier.size(21.dp), tint = colors.ink)
        }
    }
}

/** Keep the centre line free. The four destinations are part of the paper drawer. */
@Composable
internal fun PaperTools(desk: Desk, history: () -> Unit) {
    val ink = Ink.current.ink
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        listOf("新纸", "文稿", "任务", "设置").forEachIndexed { i, label ->
            Column(Modifier.weight(1f).heightIn(min = 71.dp).clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) {
                    when (i) {
                        0 -> desk.quickEntry(QuickEntry.WRITE)
                        1 -> history()
                        2 -> desk.quickEntry(QuickEntry.TASKS)
                        else -> desk.openPage(Page.APPEARANCE)
                    }
                }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically)) {
                Canvas(Modifier.size(23.dp)) {
                    val u = size.width / 24f
                    val pen = Stroke(1.55f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    fun line(x: Int, y: Int, a: Int, b: Int) = drawLine(ink, Offset(x*u, y*u), Offset(a*u, b*u), pen.width, StrokeCap.Round)
                    when (i) {
                        0 -> {
                            val pencil = Path().apply {
                                moveTo(4*u,16*u); lineTo(16*u,4*u); quadraticTo(18*u,2*u,20*u,4*u)
                                quadraticTo(22*u,6*u,20*u,8*u); lineTo(8*u,20*u); lineTo(3*u,21*u); close()
                            }
                            drawPath(pencil, ink, style = pen); line(14,6,18,10)
                        }
                        1 -> {
                            val pages = Path().apply {
                                moveTo(3*u,5*u); quadraticTo(7*u,3*u,12*u,6*u); quadraticTo(17*u,3*u,21*u,5*u)
                                lineTo(21*u,20*u); quadraticTo(17*u,18*u,12*u,21*u); quadraticTo(7*u,18*u,3*u,20*u); close()
                            }
                            drawPath(pages, ink, style = pen); line(12,6,12,21)
                        }
                        2 -> { drawCircle(ink, 9*u, style = pen); line(12,7,12,12); line(12,12,16,14) }
                        else -> {
                            line(3,7,8,7); line(12,7,21,7); line(3,17,12,17); line(16,17,21,17)
                            drawCircle(ink, 2.4f*u, Offset(10*u,7*u), style = pen)
                            drawCircle(ink, 2.4f*u, Offset(14*u,17*u), style = pen)
                        }
                    }
                }
                Label(label, size = 14)
            }
        }
    }
}

@Composable
internal fun PaperDrawer(desk: Desk, modifier: Modifier, question: MutableState<String>, history: () -> Unit) {
    val paper = desk.paper
    val colors = Ink.current
    val previous = desk.previous
    val empty = paper.text.isBlank() && paper.replies.isEmpty() && !desk.withAttachments
    val title = if (empty) "开始写作" else paper.label()
    var more by androidx.compose.runtime.saveable.rememberSaveable(paper.id) { mutableStateOf(false) }
    fun collapse() { more = false; desk.height = .56f }
    BackHandler(more && desk.pane == 1) { collapse() }
    Column(modifier.testTag("mean_native_drawer").verticalScroll(rememberScrollState())
        .padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(title, style = TextStyle(fontFamily = FontFamily.Serif, fontSize = 21.sp, lineHeight = 30.sp,
                    fontWeight = FontWeight.SemiBold, color = colors.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Label(when {
                    desk.failure -> "保存未完成"
                    desk.options.quiet -> "独写中"
                    desk.listening -> "只陪着"
                    empty -> "落笔后自动保存"
                    desk.savedRevision == paper.revision -> "已保存到本机"
                    else -> "正在保存…"
                }, Modifier.padding(top = 2.dp), size = 13, color = colors.muted)
            }
            if (previous != null && empty) Action("继续上篇") { desk.leave { desk.load(previous) } }
            else if (desk.active?.waiting == false) Action("看回答") { desk.show(1, .56f) }
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(20.dp)).semantics { contentDescription = "更多纸面选项" }
                .clickable(role = Role.Button) {
                    if (more) collapse() else { more = true; desk.height = .94f; desk.editor.hideKeyboard() }
                }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(22.dp)) {
                    for (i in -1..1) drawCircle(colors.muted, 1.5.dp.toPx(), center + Offset(i*6.dp.toPx(), 0f))
                }
            }
        }
        Box(Modifier.padding(horizontal = 6.dp).padding(top = 10.dp).height(1.dp).fillMaxWidth().background(colors.line))
        PaperTools(desk, history)
        if (more) {
            PaperLink("模型与陪伴") { desk.show(0, .94f) }
            PaperLink("本次参考范围") { desk.show(2, .94f) }
            PaperLink("添加资料与共读") { desk.show(3, .94f) }
            PaperLink("伙伴与记忆") { desk.openPage(Page.PERSONALITY) }
            PaperLink(if (desk.options.quiet) "恢复陪伴" else "独写") {
                desk.configure(desk.options.copy(quiet = !desk.options.quiet)); desk.closeSheet()
            }
            if (!desk.options.quiet) PaperLink(if (desk.listening) "恢复自然回应" else "只陪着") {
                if (desk.listening) { desk.resumeListeningMode(); desk.closeSheet() } else desk.listenOnly()
            }
        }
        Spacer(Modifier.height(6.dp))
        AnswerPanel(desk, Modifier.fillMaxWidth().heightIn(max = 178.dp), question, compactHome = true)
        if (!more) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Action("选择模型") { desk.show(0, .94f) }
            Action("参考与共读") { desk.show(2, .94f) }
        }
    }
}

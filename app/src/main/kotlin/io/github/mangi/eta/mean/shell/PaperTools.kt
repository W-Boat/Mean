package io.github.mangi.eta.mean.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
    val heading = doc.headerTitle().ifBlank { "文稿" }
    val status = when {
        desk.failure -> "重试保存"
        doc.text.isEmpty() -> "未落笔"
        desk.savedRevision == doc.revision -> "已保存"
        else -> "保存中"
    }
    Row(modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp)
        .height(PaperRhythm.target).testTag("mean_manuscript_bar"), verticalAlignment = Alignment.CenterVertically) {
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
internal fun PaperDrawer(desk: Desk, modifier: Modifier, history: () -> Unit) {
    val paper = desk.paper
    val colors = Ink.current
    val previous = desk.previous
    val empty = paper.text.isBlank() && paper.replies.isEmpty() && !desk.withAttachments
    val title = if (empty) "新纸" else paper.label()
    var cleaning by remember(paper.id) { mutableStateOf(false) }
    fun collapse() { desk.toolsHome = false; desk.height = desk.beforeMenu }
    BackHandler(desk.pane == 1 && desk.page == Page.WRITE) { collapse() }
    if (cleaning) CleanupPreview(desk) { cleaning = false }
    Column(modifier.testTag("mean_native_drawer").verticalScroll(rememberScrollState())
        .padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(title, style = TextStyle(fontFamily = FontFamily.Serif, fontSize = 21.sp, lineHeight = 30.sp,
                    fontWeight = FontWeight.SemiBold, color = colors.ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Label("${paper.text.length} 字 · " + when {
                    desk.failure -> "保存未完成"
                    desk.options.quiet -> "独处中"
                    desk.listening -> "只陪着"
                    empty -> "落笔后自动保存"
                    desk.savedRevision == paper.revision -> "已保存到本机"
                    else -> "正在保存…"
                }, Modifier.padding(top = 2.dp), size = 13, color = colors.muted)
            }
            if (previous != null && empty) Action("继续上篇") { desk.leave { desk.load(previous) } }
            Action("回到回答") { collapse() }
        }
        Box(Modifier.padding(horizontal = 6.dp).padding(top = 10.dp).height(1.dp).fillMaxWidth().background(colors.line))
        PaperTools(desk, history)
        if (desk.failure) PaperLink("重试保存") { desk.flush(force = true) }
        Column {
            PaperLink("模型与陪伴") { desk.show(0, .94f) }
            PaperLink("本次参考范围") { desk.show(2, .94f) }
            PaperLink("添加资料与共读") { desk.show(3, .94f) }
            PaperLink("伙伴与记忆") { desk.openPage(Page.PERSONALITY) }
            PaperLink(if (desk.options.quiet) "恢复陪伴" else "独处") {
                desk.configure(desk.options.copy(quiet = !desk.options.quiet)); desk.closeSheet()
            }
            if (!desk.options.quiet) PaperLink(if (desk.listening) "恢复自然回应" else "只陪着") {
                if (desk.listening) { desk.resumeListeningMode(); desk.closeSheet() } else desk.listenOnly()
            }
        }
        PaperLink(if (desk.options.hide) "显示行间回答" else "隐藏行间回答") {
            desk.configure(desk.options.copy(hide = !desk.options.hide))
            desk.closeSheet()
        }
        if (paper.replies.isNotEmpty() || paper.origins.isNotEmpty() || desk.transient != null) {
            PaperLink("清理本稿 AI", "先预览要移除和保留的内容") { cleaning = true }
        }
    }
}

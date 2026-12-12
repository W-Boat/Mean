package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.mangi.eta.R
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.editor.*
import io.github.mangi.eta.mean.engine.MeanModelPanel
import io.github.mangi.eta.mean.engine.MeanToolApprovals
import io.github.mangi.eta.mean.files.AttachmentPanel
import io.github.mangi.eta.mean.library.LibraryScreen
import io.github.mangi.eta.mean.mind.MindSettings
import io.github.mangi.eta.mean.time.TaskCenter
import io.github.mangi.eta.ui.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MeanRoot(desk: Desk, bars: (Boolean) -> Unit) {
    val colors = inks(desk.options.theme, isSystemInDarkTheme())
    val base = MiuixTheme.colorScheme
    val scheme = remember(base, colors) { base.copy(background = colors.paper, surface = colors.sheet,
        onBackground = colors.ink, onSurface = colors.ink, primary = colors.accent) }
    LaunchedEffect(colors.dark) { bars(colors.dark) }
    MiuixTheme(colors = scheme) {
        CompositionLocalProvider(Ink provides colors) {
            Box(Modifier.fillMaxSize().background(colors.paper).safeDrawingPadding().imePadding()) {
                if (!desk.ready) {
                    if (desk.failure) Action("暂时无法打开加密文稿 · 重试", Modifier.align(Alignment.Center)) { desk.restore(null) }
                    return@Box
                }
                val overlay = desk.page in setOf(Page.PERMISSION, Page.FEEDBACK, Page.REPLACE)
                BackHandler(desk.page != Page.WRITE || desk.height > 0f || desk.draft != null) {
                    when {
                        desk.page != Page.WRITE -> { desk.pending = null; desk.page = Page.WRITE }
                        desk.height > 0f -> desk.height = 0f
                        else -> { desk.draft = null; desk.discardTransient() }
                    }
                }
                if (desk.page == Page.WRITE || overlay) PaperHome(desk)
                else if (desk.page == Page.LIBRARY) {
                    LibraryScreen(desk.library, desk.paper, desk::switch, { desk.page = Page.WRITE }, Modifier.fillMaxSize(),
                        onPurge = { desk.mind.forgetPaper(it); desk.files.removePaper(it) }, onImported = desk.files::refresh)
                } else Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Action("返回") { desk.page = Page.WRITE }
                        Spacer(Modifier.width(8.dp))
                        Label(when (desk.page) {
                            Page.TASKS -> stringResource(R.string.mean_tasks)
                            Page.PERSONALITY -> stringResource(R.string.mean_mind)
                            Page.APPEARANCE -> stringResource(R.string.mean_settings)
                            Page.SETUP -> "开始与权限"
                            else -> "思想的回声"
                        }, strong = true)
                    }
                    when (desk.page) {
                        Page.TASKS -> TaskCenter(desk.paper, { id -> desk.leave { desk.load(id) } }, desk.taskId, Modifier.weight(1f))
                        Page.PERSONALITY -> MindSettings(desk.mind, desk.paper, Modifier.weight(1f))
                        Page.APPEARANCE -> Options(desk)
                        Page.SETUP -> Setup(desk)
                        Page.ECHOES -> Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp)) {
                            if (desk.echoes.isEmpty()) Label("没有找到相关的旧稿。")
                            for (candidate in desk.echoes) {
                                val day = java.time.Instant.ofEpochMilli(candidate.updatedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                                Action("$day   ${candidate.title.ifBlank { candidate.text.take(32) }}", chosen = true) {
                                    desk.leave { desk.switch(candidate) }
                                }
                                Label(candidate.text.take(300), lines = 5)
                            }
                        }
                        else -> Unit
                    }
                }
                if (overlay) ReplyDialog(desk)
                desk.incoming?.let { share ->
                    Dialog({ desk.incoming = null }) {
                        Column(Modifier.background(colors.sheet, RoundedCornerShape(22.dp)).padding(20.dp)) {
                            Label("分享内容放在哪里？", strong = true)
                            Action("附到这张纸", chosen = true) { desk.attach(share) }
                            Action("另开一张纸") { desk.leave { desk.switch(Paper()); desk.attach(share) } }
                            Action("取消") { desk.incoming = null }
                        }
                    }
                }
                MeanToolApprovals(desk.engine)
                desk.message?.let { toast ->
                    LaunchedEffect(toast) { delay(5200); if (desk.message == toast && !desk.failure) desk.message = null }
                    Action(toast.title, Modifier.align(Alignment.BottomCenter).padding(bottom = 54.dp)
                        .background(colors.sheet, RoundedCornerShape(16.dp)), chosen = true) {
                        desk.message = null
                        toast.action()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaperHome(desk: Desk) {
    val colors = Ink.current
    val prefs = desk.options
    val personality by desk.mind.state.collectAsState()
    val motion = prefs.motion && ValueAnimator.areAnimatorsEnabled()
    val tone = if (prefs.fixedColor || !personality.expressive) 0 else when (personality.mood) {
        "好奇", "活跃" -> -180
        "沉思", "温柔" -> 160
        else -> 0
    }
    val design = PaperStyle(background = colors.paper.toArgb(), ink = colors.ink.toArgb(),
        accent = if (tone == 0) colors.accent.toArgb() else if (tone < 0) (if (colors.dark) 0xffacc6e9 else 0xff43638e).toInt()
            else (if (colors.dark) 0xffd7b4b6 else 0xff81545b).toInt(),
        fontSize = prefs.font, lineHeight = prefs.spacing, margin = prefs.margins, shortcuts = prefs.shortcuts,
        typewriter = prefs.typewriter, focusParagraph = prefs.focus, reduceMotion = !motion, serif = prefs.serif,
        showReplies = !prefs.hide, indent = prefs.indent, paragraphGap = prefs.gap, fontFamily = prefs.family,
        departure = Departure.entries.find { it.name == prefs.departure }, markdown = prefs.markdown,
        autoPairs = prefs.autoPairs, breathMillis = 1900 + tone, breathing = prefs.breathing,
        dialogueEnter = prefs.dialogueEnter)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var delta by remember { mutableFloatStateOf(0f) }
    var startHeight by remember { mutableFloatStateOf(0f) }
    val reach = with(density) { 76.dp.toPx() }
    val desired by animateFloatAsState(desk.height, if (!motion || dragging) snap() else spring(dampingRatio = .94f, stiffness = 480f), label = "paperEdge")
    val gripHint = stringResource(R.string.mean_sheet)
    val historyHint = stringResource(R.string.mean_library)
    fun history() { desk.editor.hideKeyboard(); desk.leave { desk.page = Page.LIBRARY } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val usable = maxHeight
        val heightPx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
        val handleSize = 48.dp
        val pulled = -delta - (startHeight * heightPx)
        val close = dragging && pulled > reach && !prefs.quiet
        LaunchedEffect(close) { if (close) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        val doc = desk.paper
        val display = desk.transient?.let { doc.copy(replies = doc.replies + it) } ?: doc
        val open = desired > .005f
        val minimum = when {
            desired <= 0f -> handleSize
            desired < .16f -> handleSize + 48.dp * (desired / .16f)
            else -> 96.dp
        }
        val edge = (usable * desired).coerceIn(minOf(usable, minimum), usable)
        Box(Modifier.fillMaxSize().padding(bottom = if (open) minOf(edge, usable * .58f) else handleSize)) {
            PaperEditor(paper = display, onEdit = desk::edit, onReply = desk::gesture, onAsk = desk::selectionAction,
                modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 800.dp).fillMaxSize(), style = design, autoFocus = prefs.autoFocus && desk.height == 0f,
                onSelection = desk::selection, controller = desk.editor, attachments = desk.files)
            if (!prefs.discovered && desk.previous == null && doc.text.isEmpty() && doc.replies.isEmpty() && !open && desk.draft == null) {
                Discovery(desk, Modifier.align(Alignment.BottomCenter), motion)
            } else if (!prefs.discovered && (doc.text.isNotEmpty() || open)) {
                LaunchedEffect(Unit) { desk.configure(desk.options.copy(discovered = true)) }
            }
            if (desk.previous != null && doc.text.isBlank() && !open) {
                LaunchedEffect(desk.previous) { delay(4500); desk.previous = null }
                Action("继续上篇  ↗", Modifier.align(Alignment.BottomStart).padding(start = 15.dp)) {
                    desk.previous?.let { desk.load(it) }
                }
            }
            if (desk.draft != null) {
                Action("写下指令后回车  ·  取消", Modifier.align(Alignment.BottomCenter).background(colors.paper)) {
                    desk.draft = null; desk.discardTransient()
                }
            }
            if (!open) Box(Modifier.align(Alignment.CenterStart).width(14.dp).fillMaxHeight(.68f)
                .pointerInput(desk) {
                    var distance = 0f
                    detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
                        if (distance > 57.dp.toPx()) history()
                    }) { change, x -> distance += x; if (distance > 0) change.consume() }
                })
            // Let Android own insets, velocity and cancellation. The edge consumes no scroll itself.
            if (!open && prefs.dragKeyboard) {
                val edgeScroll = rememberScrollableState { 0f }
                Box(Modifier.align(Alignment.CenterEnd).width(prefs.margins.coerceIn(16f, 32f).dp).fillMaxHeight(.9f)
                    .testTag("mean_ime_drag").imeNestedScroll()
                    .scrollable(edgeScroll, Orientation.Vertical))
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(edge)
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(if (open) colors.sheet else colors.paper)) {
            val vertical = rememberDraggableState { px ->
                delta -= px
                desk.height = (startHeight + delta / heightPx).coerceIn(0f, .98f)
            }
            Box(Modifier.fillMaxWidth().height(handleSize).testTag("mean_handle")
                .semantics {
                    contentDescription = gripHint
                    onClick { if (open) desk.height = 0f else desk.show(); true }
                    customActions = listOf(CustomAccessibilityAction(historyHint) { history(); true },
                        CustomAccessibilityAction("展开键盘") { desk.editor.focus(); true },
                        CustomAccessibilityAction("收起键盘") { desk.editor.hideKeyboard(); true },
                        CustomAccessibilityAction(if (prefs.quiet) "恢复陪伴" else "独写") {
                            desk.configure(prefs.copy(quiet = !prefs.quiet)); true
                        })
                }
                .draggable(vertical, Orientation.Vertical, onDragStarted = {
                    startHeight = desk.height; delta = 0f; dragging = true
                }, onDragStopped = { velocity ->
                    val excess = -delta - startHeight * heightPx
                    if (excess > reach && !prefs.quiet) {
                        desk.configure(prefs.copy(quiet = true))
                        desk.notice("已进入独写 · 恢复陪伴") { desk.configure(desk.options.copy(quiet = false)) }
                    } else {
                        val end = desk.height - velocity * .09f / heightPx
                        desk.height = listOf(0f, .16f, .34f, .56f, .94f).minBy { kotlin.math.abs(it - end) }
                        if (startHeight == 0f && delta > reach && desk.height < .34f) desk.show(1, .56f)
                        if (desk.height >= .9f) desk.editor.hideKeyboard()
                    }
                    dragging = false
                })
                .pointerInput(open) {
                    detectTapGestures(onLongPress = { history() }) {
                        if (open) desk.height = 0f else desk.show()
                    }
                },
                contentAlignment = Alignment.Center) {
                if (close) Label("松开独写", size = 13, color = colors.accent)
                else Box(Modifier.width(if (prefs.quiet) 24.dp else 42.dp).height(3.dp)
                    .background(if (prefs.quiet) colors.line else colors.muted.copy(alpha = .36f), RoundedCornerShape(3.dp)))
            }
            if (open && edge > handleSize) Panel(desk, Modifier.weight(1f).align(Alignment.CenterHorizontally)
                .widthIn(max = 720.dp), ::history)
        }
    }
}

@Composable
private fun Panel(desk: Desk, modifier: Modifier, history: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val attachments by desk.files.items.collectAsState()
    val offline by desk.engine.offline.collectAsState()
    val fourth = desk.pane == 3 || attachments.any { it.paperId == desk.paper.id } || desk.paper.replies.any { it.chat }
    val count = if (fourth) 4 else 3
    val pager = rememberPagerState(initialPage = desk.pane.coerceIn(0, count - 1)) { count }
    LaunchedEffect(desk.sheetCommand) { pager.scrollToPage(desk.pane.coerceIn(0, count - 1)) }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { desk.pane = it } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxHeight < 255.dp
        if (desk.height < .25f || maxHeight < 102.dp) {
            val value = desk.active
            Action(value?.let { if (it.streaming) "正在书写…" else it.preview.take(30).ifBlank { "查看回答" } } ?: "展开", Modifier.fillMaxWidth()) {
                desk.show(fraction = .88f)
                desk.editor.hideKeyboard()
            }
            return@BoxWithConstraints
        }
        Column(Modifier.fillMaxSize()) {
            val accent = Ink.current.accent
            val divider = Ink.current.line
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).drawBehind {
                val position = pager.currentPage + pager.currentPageOffsetFraction
                val center = size.width * (position + .5f) / 4
                drawLine(divider, Offset(0f, size.height), Offset(size.width, size.height), 1f)
                drawRoundRect(accent, Offset(center - 9.dp.toPx(), size.height - 2.dp.toPx()),
                    Size(18.dp.toPx(), 2.dp.toPx()), CornerRadius(2.dp.toPx()))
            }) {
                listOf("模型", "回答", "上下文", if (fourth) "附件" else "＋").forEachIndexed { index, title ->
                    Action(title, Modifier.weight(1f).semantics { if (index == 3) contentDescription = "附件与讨论" },
                        chosen = pager.currentPage == index) {
                        if (index == 3 && !fourth) desk.show(3, .86f)
                        else if (compact && index == pager.currentPage) { desk.editor.hideKeyboard(); desk.show(index, .9f) }
                        else scope.launch { pager.animateScrollToPage(index) }
                    }
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Top) { index ->
                val fill = Modifier.fillMaxSize().padding(horizontal = 22.dp)
                when (index) {
                    0 -> Column(fill.verticalScroll(rememberScrollState())) {
                        MeanModelPanel(desk.engine, Modifier.fillMaxWidth())
                        Action("开始与权限") { desk.page = Page.SETUP }
                        if (!offline) Action("更多服务商与工具") {
                            context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SETTINGS))
                        }
                    }
                    1 -> AnswerPanel(desk, fill)
                    2 -> ContextPanel(desk, fill)
                    3 -> AttachmentPanel(desk.files, desk.paper.id, desk.paper.replies, { desk.ask(it, chat = true) },
                        { desk.insert(it) }, fill, !desk.options.quiet && !offline)
                }
            }
            if (!compact) PaperTools(desk, history)
        }
    }
}

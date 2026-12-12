package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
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
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.app.LocalResolvedDarkMode
import io.github.mangi.eta.ui.app.rememberAppearanceThemeColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.LocalContentColor

@Composable
internal fun MeanRoot(desk: Desk, bars: (Boolean) -> Unit) {
    val colors = inks(desk.options.theme, isSystemInDarkTheme())
    val base = rememberAppearanceThemeColors(LocalAppearanceSettings.current, colors.dark)
    val scheme = remember(base, colors) { base.copy(background = colors.paper, surface = colors.sheet,
        onBackground = colors.ink, onSurface = colors.ink, primary = colors.accent) }
    LaunchedEffect(colors.dark) { bars(colors.dark) }
    MiuixTheme(colors = scheme) {
        CompositionLocalProvider(Ink provides colors, LocalContentColor provides colors.ink, LocalResolvedDarkMode provides colors.dark) {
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
                } else Column(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Action("返回") { desk.page = Page.WRITE }
                        Spacer(Modifier.width(8.dp))
                        Label(when (desk.page) {
                            Page.TASKS -> stringResource(R.string.mean_tasks)
                            Page.PERSONALITY -> stringResource(R.string.mean_mind)
                            Page.APPEARANCE -> stringResource(R.string.mean_settings)
                            Page.SETUP -> "开始与权限"
                            Page.DESKTOP -> "电脑连接"
                            else -> "思想的回声"
                        }, Modifier.weight(1f).semantics { heading() }, size = 18, strong = true)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    when (desk.page) {
                        Page.TASKS -> TaskCenter(desk.paper, { id -> desk.leave { desk.load(id) } }, desk.taskId, Modifier.weight(1f))
                        Page.PERSONALITY -> MindSettings(desk.mind, desk.paper, Modifier.weight(1f))
                        Page.APPEARANCE -> Options(desk)
                        Page.SETUP -> Setup(desk)
                        Page.DESKTOP -> DesktopPanel(desk)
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
                        Column(Modifier.background(colors.sheet, RoundedCornerShape(22.dp)).verticalScroll(rememberScrollState()).padding(20.dp)) {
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
                    Action(toast.title, Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp)
                        .padding(bottom = if (desk.page == Page.WRITE && desk.height == 0f) 54.dp else 8.dp)
                        .background(colors.sheet, RoundedCornerShape(16.dp)), chosen = true) {
                        desk.message = null
                        toast.action()
                    }
                }
            }
        }
    }
}

// Interpolate between real stops so a changing IME inset never starts a second animation.
// The first two stops fit a handle and a one-line preview. Larger stops reserve a reading area.
private class PaperStops(usable: Dp) {
    private val levels = listOf(0f, .16f, .34f, .56f, .94f)
    private val edges = listOf(
        minOf(48.dp, usable),
        minOf(96.dp, usable),
        maxOf(usable * .34f, minOf(200.dp, usable * .68f)),
        maxOf(usable * .56f, minOf(284.dp, usable * .82f)),
        usable * .94f,
    ).runningReduce { previous, next -> maxOf(previous, next) }

    fun height(level: Float): Dp {
        val i = levels.indexOfFirst { it >= level }
        if (i < 0) return edges.last()
        if (i == 0) return edges.first()
        val fraction = (level - levels[i - 1]) / (levels[i] - levels[i - 1])
        return edges[i - 1] + (edges[i] - edges[i - 1]) * fraction
    }

    fun level(height: Dp): Float {
        val i = edges.indexOfFirst { it >= height }
        if (i < 0) return levels.last()
        if (i == 0) return 0f
        val fraction = (height - edges[i - 1]) / (edges[i] - edges[i - 1])
        return levels[i - 1] + (levels[i] - levels[i - 1]) * fraction
    }

    fun nearest(height: Dp) = levels[edges.indices.minBy { kotlin.math.abs((edges[it] - height).value) }]
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaperHome(desk: Desk) {
    val photo = rememberLauncherForActivityResult(PickVisualMedia(), desk::importImage)
    var insertingLink by remember(desk.paper.id) { mutableStateOf(false) }
    if (insertingLink) InsertLink(desk) { insertingLink = false }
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
        dialogueEnter = prefs.dialogueEnter,
        privateTyping = prefs.quiet || desk.paper.privateEdits || !desk.paper.learning || !personality.learn)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var delta by remember { mutableFloatStateOf(0f) }
    var startHeight by remember { mutableFloatStateOf(0f) }
    val reach = with(density) { 76.dp.toPx() }
    val settled by animateFloatAsState(desk.height, if (!motion || dragging) snap() else spring(dampingRatio = 1f, stiffness = 540f),
        visibilityThreshold = .001f, label = "paperEdge")
    val desired = if (dragging) desk.height else settled
    val gripHint = stringResource(R.string.mean_sheet)
    val historyHint = stringResource(R.string.mean_library)
    fun history() {
        desk.editor.hideKeyboard()
        if (prefs.webPanel && !desk.classicPanel) {
            desk.show(1, .94f)
            desk.mobileRoute = "library"
        } else desk.leave { desk.page = Page.LIBRARY }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val usable = maxHeight
        val stops = remember(usable) { PaperStops(usable) }
        val handleSize = 48.dp
        val pulled = -delta - startHeight
        val close = dragging && pulled > reach && !prefs.quiet
        LaunchedEffect(close) { if (close) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        val doc = desk.paper
        val display = desk.transient?.let { doc.copy(replies = doc.replies + it) } ?: doc
        val open = desired > .005f
        val useWeb = prefs.webPanel && !desk.classicPanel && desk.pane == 1
        val edge = stops.height(desired)
        val panelState = key(doc.id) { rememberSaveableStateHolder() }
        val question = remember(doc.id) { mutableStateOf("") }
        val editorBottom = minOf(edge, maxOf(handleSize, usable - 64.dp))
        Box(Modifier.fillMaxSize().padding(bottom = editorBottom)) {
            PaperEditor(paper = display, onEdit = desk::edit, onReply = desk::gesture, onAsk = desk::selectionAction,
                modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 800.dp).fillMaxSize(), style = design, autoFocus = prefs.autoFocus && desk.height == 0f,
                onSelection = desk::selection, controller = desk.editor, attachments = desk.files,
                onPickImage = { if (desk.chooseImage()) photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                onInsertLink = { if (desk.draft == null) insertingLink = true else desk.notice("请先结束指令输入") },
                onChat = { desk.quickEntry(QuickEntry.CHAT) }, onWrite = { desk.quickEntry(QuickEntry.WRITE) },
                onTasks = { desk.quickEntry(QuickEntry.TASKS) })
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
            .background(if (open) colors.sheet else colors.paper).drawBehind {
                if (open) drawLine(colors.line, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
            }) {
            val vertical = rememberDraggableState { px ->
                delta -= px
                desk.height = stops.level(handleSize + with(density) { (startHeight + delta).toDp() })
            }
            fun toggle() { if (desk.height > 0f) desk.height = 0f else desk.show() }
            Box(Modifier.fillMaxWidth().height(handleSize)
                .draggable(vertical, Orientation.Vertical, onDragStarted = {
                    startHeight = with(density) { (edge - handleSize).toPx().coerceAtLeast(0f) }
                    delta = 0f
                    desk.height = desired
                    dragging = true
                }, onDragStopped = { velocity ->
                    if (-delta - startHeight > reach && !desk.options.quiet) {
                        desk.configure(desk.options.copy(quiet = true))
                        desk.notice("已进入独写 · 恢复陪伴") { desk.configure(desk.options.copy(quiet = false)) }
                    } else {
                        val end = handleSize + with(density) { (startHeight + delta - velocity * .09f).toDp() }
                        desk.height = stops.nearest(end)
                        if (startHeight == 0f && delta > reach && desk.height < .34f) desk.show(1, .56f)
                        if (desk.height >= .9f) desk.editor.hideKeyboard()
                    }
                    dragging = false
                }), contentAlignment = Alignment.Center) {
                val tools = open && desired > .18f && !useWeb
                Box(Modifier.fillMaxHeight().then(if (tools) Modifier.width(56.dp) else Modifier.fillMaxWidth())
                    .testTag("mean_handle").semantics {
                        contentDescription = gripHint
                        stateDescription = if (open) "已展开" else "已收起"
                        onClick { toggle(); true }
                        customActions = listOf(CustomAccessibilityAction(historyHint) { history(); true },
                            CustomAccessibilityAction("展开到全屏") { desk.show(desk.pane, .94f); desk.editor.hideKeyboard(); true },
                            CustomAccessibilityAction("展开键盘") { desk.editor.focus(); true },
                            CustomAccessibilityAction("收起键盘") { desk.editor.hideKeyboard(); true },
                            CustomAccessibilityAction(if (prefs.quiet) "恢复陪伴" else "独写") {
                                desk.configure(prefs.copy(quiet = !prefs.quiet)); true
                            })
                    }.pointerInput(desk) {
                        detectTapGestures(onLongPress = { history() }) { toggle() }
                    }, contentAlignment = Alignment.Center) {
                    if (close) Label("松开独写", size = 13, color = colors.accent)
                    else Box(Modifier.width(if (prefs.quiet) 24.dp else 38.dp).height(3.dp)
                        .background(colors.ink.copy(alpha = if (prefs.quiet) .38f else .52f), RoundedCornerShape(3.dp)))
                }
                if (tools) PaperTools(desk, ::history)
            }
            if (open && edge > handleSize) {
                val area = Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = 720.dp)
                if (useWeb && desired > .18f) {
                    key(doc.id) {
                        MobilePanel(desk, area.fillMaxWidth(), colors.dark, motion,
                            pickImage = { if (desk.chooseImage()) photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                            insertLink = { if (desk.draft == null) insertingLink = true else desk.notice("请先结束指令输入") },
                            onClassic = { question.value = desk.mobileDraft })
                    }
                } else Panel(desk, area, panelState, question, motion, desired <= .18f)
            }
        }
    }
}

@Composable
private fun Panel(desk: Desk, modifier: Modifier, panelState: SaveableStateHolder, question: MutableState<String>,
                  motion: Boolean, preview: Boolean) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val attachments by desk.files.items.collectAsState()
    val offline by desk.engine.offline.collectAsState()
    val fourth = desk.pane == 3 || attachments.any { it.paperId == desk.paper.id } || desk.paper.replies.any { it.chat }
    val count = if (fourth) 4 else 3
    val pager = rememberPagerState(initialPage = desk.pane.coerceIn(0, count - 1)) { count }
    LaunchedEffect(pager, desk.sheetCommand) {
        pager.scrollToPage(desk.pane.coerceIn(0, count - 1))
        snapshotFlow { pager.settledPage }.collect { desk.pane = it }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val margin = if (maxWidth < 360.dp) 14.dp else 20.dp
        val tabSize = when {
            maxWidth < 340.dp && LocalDensity.current.fontScale > 1.7f -> 12
            maxWidth < 360.dp -> 13
            else -> 14
        }
        val compact = maxHeight < 240.dp
        if (preview) {
            if (desk.height > .18f || desk.height == 0f) return@BoxWithConstraints
            val value = desk.active
            val summary = when (desk.pane) {
                0 -> "展开模型设置"
                2 -> "展开上下文"
                3 -> "展开附件与讨论"
                else -> value?.let { if (it.streaming) "正在书写…" else it.preview.take(60).ifBlank { "查看回答" } } ?: "展开面板"
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                desk.show(desk.pane, .94f); desk.editor.hideKeyboard()
            }.padding(horizontal = margin), contentAlignment = Alignment.Center) {
                Label(summary, color = Ink.current.accent, size = 14, lines = 1)
            }
            return@BoxWithConstraints
        }
        // In landscape the IME can leave less room than the tabs and a single field. Let the
        // tabs scroll out of view there instead of disposing a focused field midway through input.
        val minimumBody = 130.dp
        val bodyHeight = maxOf(maxHeight, minimumBody)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = maxHeight < minimumBody)
            .height(bodyHeight)) {
            val accent = Ink.current.accent
            val divider = Ink.current.line
            Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 8.dp).drawBehind {
                val position = pager.currentPage + pager.currentPageOffsetFraction
                val center = size.width * (position + .5f) / 4
                drawLine(divider, Offset(0f, size.height), Offset(size.width, size.height), 1f)
                drawRoundRect(accent, Offset(center - 9.dp.toPx(), size.height - 2.dp.toPx()),
                    Size(18.dp.toPx(), 2.dp.toPx()), CornerRadius(2.dp.toPx()))
            }) {
                listOf("模型", "回答", "上下文", if (fourth) "附件" else "＋").forEachIndexed { index, title ->
                    val current = pager.currentPage == index
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                        .semantics { if (index == 3) contentDescription = "附件与讨论" }
                        .selectable(current, role = Role.Tab) {
                            if (index == 3 && !fourth) desk.show(3, .86f)
                            else if (compact && current) { desk.editor.hideKeyboard(); desk.show(index, .94f) }
                            else scope.launch { if (motion) pager.animateScrollToPage(index) else pager.scrollToPage(index) }
                        }, contentAlignment = Alignment.Center) {
                        Label(title, size = tabSize,
                            color = if (current) accent else Ink.current.muted, strong = current, lines = 1)
                    }
                }
            }
            val body = Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)
            panelState.SaveableStateProvider("pages") {
                HorizontalPager(state = pager, modifier = body, verticalAlignment = Alignment.Top) { index ->
                    val fill = Modifier.fillMaxSize().padding(horizontal = margin)
                    when (index) {
                        0 -> Column(fill.verticalScroll(rememberScrollState())) {
                            MeanModelPanel(desk.engine, Modifier.fillMaxWidth())
                            Action("开始与权限") { desk.page = Page.SETUP }
                            if (!offline) Action("更多服务商与工具") {
                                context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SETTINGS))
                            }
                            NativeTasks(desk)
                        }
                        1 -> AnswerPanel(desk, fill, question)
                        2 -> ContextPanel(desk, fill)
                        3 -> BoxWithConstraints(fill) {
                            // Keep the attachment list bounded while allowing its header and composer to scroll together.
                            val minimum = 300.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                            val room = maxOf(maxHeight, minimum)
                            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                AttachmentPanel(desk.files, desk.paper.id, desk.paper.replies, { desk.ask(it, chat = true) },
                                    { desk.insert(it) }, Modifier.height(room), !desk.options.quiet && !offline)
                            }
                        }
                    }
                }
            }
        }
    }
}

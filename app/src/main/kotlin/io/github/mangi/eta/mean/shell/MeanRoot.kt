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
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import kotlin.math.sin
import kotlin.math.PI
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
        onBackground = colors.ink, onSurface = colors.ink, primary = colors.accent,
        onPrimary = if (colors.dark) Color.Black else Color.White, primaryContainer = colors.tint) }
    val selection = remember(colors.dark) { TextSelectionColors(colors.accent, colors.accent.copy(alpha = .18f)) }
    LaunchedEffect(colors.dark) { bars(colors.dark) }
    MiuixTheme(colors = scheme) {
        CompositionLocalProvider(Ink provides colors, LocalTextSelectionColors provides selection,
            LocalContentColor provides colors.ink, LocalResolvedDarkMode provides colors.dark) {
            // safeDrawing is the union of system bars, cutouts and IME. Consume it only here.
            Box(Modifier.fillMaxSize().background(colors.paper).safeDrawingPadding()) {
                if (!desk.ready) {
                    if (desk.failure) Action("暂时无法打开加密文稿 · 重试", Modifier.align(Alignment.Center)) { desk.restore(null) }
                    return@Box
                }
                val overlay = desk.page in setOf(Page.PERMISSION, Page.FEEDBACK, Page.REPLACE)
                BackHandler(desk.page != Page.WRITE || desk.height > 0f || desk.draft != null) {
                    when {
                        desk.page != Page.WRITE -> { desk.pending = null; desk.page = Page.WRITE }
                        desk.height > 0f -> desk.closeSheet()
                        else -> { desk.draft = null; desk.discardTransient() }
                    }
                }
                if (desk.page == Page.WRITE || overlay) PaperHome(desk)
                else if (desk.page == Page.LIBRARY) {
                    LibraryScreen(desk.library, desk.paper, desk::switch, { desk.page = Page.WRITE }, Modifier.fillMaxSize(),
                        onPurge = { desk.mind.forgetPaper(it); desk.files.removePaper(it) }, onImported = desk.files::refresh)
                } else if (desk.page == Page.TASKS) {
                    TaskCenter(desk.paper, { id -> desk.leave { desk.load(id) } }, desk.taskId,
                        Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize(), onBack = { desk.taskId = null; desk.page = Page.WRITE })
                } else if (desk.page == Page.APPEARANCE) {
                    Box(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize()) { Options(desk) }
                } else Column(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Action("返回") { desk.page = Page.WRITE }
                        Spacer(Modifier.width(8.dp))
                        Label(when (desk.page) {
                            Page.PERSONALITY -> stringResource(R.string.mean_mind)
                            Page.SETUP -> "开始与权限"
                            Page.DESKTOP -> "电脑连接"
                            else -> "思想的回声"
                        }, Modifier.weight(1f).semantics { heading() }, size = 18, strong = true)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
                    when (desk.page) {
                        Page.PERSONALITY -> MindSettings(desk.mind, desk.paper, Modifier.weight(1f))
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
                        .padding(bottom = if (desk.page == Page.WRITE && desk.height == 0f) 104.dp else 8.dp)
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
internal class PaperStops(usable: Dp, toolbar: Dp = 0.dp) {
    private val levels = listOf(0f, .16f, .34f, .56f, .94f)
    private val edges = listOf(
        minOf(48.dp + toolbar, usable),
        minOf(96.dp + toolbar, usable),
        maxOf(usable * .335f, minOf(220.dp, usable * .72f)),
        maxOf(usable * .54f, minOf(276.dp, usable * .85f)),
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

    fun lower(current: Float): Float = levels.lastOrNull { it < current - .015f } ?: 0f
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
        accent = colors.accent.toArgb(), partner = when {
            !prefs.fixedColor && desk.listening -> (if (colors.dark) 0xffe0ad96 else 0xff8d5548).toInt()
            tone == 0 -> colors.partner.toArgb()
            tone < 0 -> (if (colors.dark) 0xffacc6e9 else 0xff43638e).toInt()
            else -> (if (colors.dark) 0xffe0ad96 else 0xff8d5548).toInt()
        },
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
    val reach = with(density) { 26.dp.toPx() }
    val settled by animateFloatAsState(desk.height, if (!motion || dragging) snap() else spring(dampingRatio = .88f, stiffness = 282f),
        visibilityThreshold = .001f, label = "paperEdge")
    fun desired() = if (dragging) desk.height else settled.coerceIn(0f, .94f)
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
        val handleSize = 48.dp
        val pulled = -delta - startHeight
        val close = dragging && pulled > reach && !prefs.quiet
        LaunchedEffect(close) { if (close) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        val doc = desk.paper
        val temporary = desk.transient
        val open by remember { derivedStateOf { desired() > .003f || desk.height > 0f } }
        val preview by remember { derivedStateOf { desired() <= .18f } }
        val expanded = open && !preview && !desk.toolsHome && desk.pane == 1
        val inPanel = if (expanded && desk.quote == null) desk.active?.takeUnless { it.waiting } else null
        val source = (desk.quote ?: inPanel)?.takeIf { open && !it.accepted && it.matchesOriginal(doc) }
        val display = remember(doc, temporary, inPanel?.id) {
            val inline = doc.replies.filterNot { it.folded || it.id == inPanel?.id }
            doc.copy(replies = if (temporary == null || temporary.id == inPanel?.id) inline else inline + temporary)
        }
        val keyboard = WindowInsets.isImeVisible
        val toolbar = if (prefs.shortcuts && keyboard && usable >= 144.dp) 48.dp else 0.dp
        val stops = remember(usable, toolbar) { PaperStops(usable, toolbar) }
        // Only consume motion that a reader at the top of a page could not scroll.
        // Keep the child mounted until the fling starts, even on a long downward pull.
        val scrollEdge = remember(stops, desk, density) {
            object : NestedScrollConnection {
                var down = 0f
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || dragging || desk.height <= .18f) return Offset.Zero
                    if (consumed.y < 0f || available.y < 0f) down = 0f
                    if (available.y <= 0f || kotlin.math.abs(available.x) > available.y) return Offset.Zero
                    down += available.y
                    return Offset(0f, available.y)
                }
                override suspend fun onPreFling(available: Velocity): Velocity {
                    val travel = down
                    down = 0f
                    if (travel < with(density) { 12.dp.toPx() } || available.y < 0f || dragging || desk.height <= .18f) return Velocity.Zero
                    val distance = with(density) { (travel + available.y * .09f).toDp() }
                    if (distance < 42.dp) return Velocity.Zero
                    val next = minOf(stops.lower(desk.height), stops.nearest(stops.height(desk.height) - distance))
                    if (next == 0f || next <= .18f && desk.toolsHome) desk.closeSheet() else desk.height = next
                    return Velocity(0f, available.y)
                }
            }
        }
        val useWeb = prefs.webPanel && !desk.classicPanel && desk.pane == 1
        val panelState = key(doc.id) { rememberSaveableStateHolder() }
        val question = remember(doc.id) { mutableStateOf("") }
        fun inset() = toolbar * (1f - desired() / .16f).coerceIn(0f, 1f)
        fun edge() = stops.height(desired()) - inset()
        val shortcutsVisible by remember { derivedStateOf { desired() < .16f } }
        Box(Modifier.fillMaxSize().layout { measurable, constraints ->
            val bottom = (edge() + inset()).roundToPx().coerceAtMost((constraints.maxHeight - 54.dp.roundToPx()).coerceAtLeast(0))
            val room = constraints.maxHeight - bottom
            val child = measurable.measure(constraints.copy(minHeight = room, maxHeight = room))
            layout(constraints.maxWidth, constraints.maxHeight) { child.place(0, 0) }
        }) {
            PaperEditor(paper = display, onEdit = desk::edit, onReply = desk::gesture, onAsk = desk::selectionAction,
                modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 800.dp).fillMaxSize(), style = design.copy(hideShortcuts = true), autoFocus = prefs.autoFocus && desk.height == 0f,
                onSelection = desk::selection, controller = desk.editor, attachments = desk.files,
                quotedRange = source?.let { it.start until it.end },
                onPickImage = { if (desk.chooseImage()) photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                onInsertLink = { if (desk.draft == null) insertingLink = true else desk.notice("请先结束指令输入") },
                onChat = { desk.quickEntry(QuickEntry.CHAT) }, onWrite = { desk.quickEntry(QuickEntry.WRITE) },
                onTasks = { desk.quickEntry(QuickEntry.TASKS) })
            if (!prefs.discovered && doc.text.isEmpty() && doc.replies.isEmpty() && !open && desk.draft == null) {
                Discovery(desk, Modifier.align(Alignment.BottomCenter), motion)
            } else if (!prefs.discovered && (doc.text.isNotEmpty() || open)) {
                LaunchedEffect(Unit) { desk.configure(desk.options.copy(discovered = true)) }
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
        if (toolbar > 0.dp && shortcutsVisible) Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 800.dp)
            .fillMaxWidth().height(toolbar).graphicsLayer {
                translationY = (toolbar - inset()).toPx()
                alpha = (1f - desired() / .16f).coerceIn(0f, 1f)
            }) { EditorShortcuts(desk.editor, design, display) }
        val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
        val shell = Modifier.align(Alignment.BottomCenter).fillMaxWidth().offset { IntOffset(0, -inset().roundToPx()) }
            .layout { measurable, constraints ->
                val pixels = edge().roundToPx().coerceIn(0, constraints.maxHeight)
                val child = measurable.measure(constraints.copy(minHeight = pixels, maxHeight = pixels))
                layout(child.width, child.height) { child.place(0, 0) }
            }
        if (open) Box(shell.graphicsLayer {
            val progress = (desired() / .28f).coerceIn(0f, 1f)
            val inverse = 1f - progress
            scaleX = if (motion) 1f - .77f * inverse * inverse * inverse else 1f
            transformOrigin = TransformOrigin(.5f, 0f)
            alpha = (progress * 2f).coerceAtMost(1f)
        }.shadow(10.dp, shape, clip = false, ambientColor = Color(0x25152327), spotColor = Color(0x30152327))
            .clip(shape).background(colors.sheet))
        Column(shell.clip(shape)) {
            val vertical = rememberDraggableState { px ->
                delta -= px
                desk.height = stops.level(handleSize + toolbar + with(density) { (startHeight + delta).toDp() })
            }
            fun toggle() {
                when {
                    desk.height > 0f && desk.height <= .18f -> desk.show(desk.pane, .56f)
                    desk.height > 0f -> desk.closeSheet()
                    desk.draft != null -> { desk.draft = null; desk.discardTransient() }
                    else -> { desk.editor.hideKeyboard(); desk.openTools() }
                }
            }
            Box(Modifier.fillMaxWidth().height(handleSize)
                .draggable(vertical, Orientation.Vertical, onDragStarted = {
                    startHeight = with(density) { (stops.height(desired()) - handleSize - toolbar).toPx().coerceAtLeast(0f) }
                    delta = 0f
                    if (!open) {
                        desk.toolsHome = desk.active == null && desk.quote == null
                        desk.pane = 1
                    }
                    desk.height = desired()
                    dragging = true
                }, onDragStopped = { velocity ->
                    if (-delta - startHeight > reach && !desk.options.quiet) {
                        desk.configure(desk.options.copy(quiet = true))
                        desk.notice("已进入独写 · 恢复陪伴") { desk.configure(desk.options.copy(quiet = false)) }
                    } else {
                        val end = handleSize + toolbar + with(density) { (startHeight + delta - velocity * .09f).toDp() }
                        desk.height = stops.nearest(end)
                        if (startHeight == 0f && delta > reach && desk.height < .34f && desk.active == null) desk.height = .43f
                        if (desk.height == 0f) desk.closeSheet()
                        if (desk.height >= .9f || desk.toolsHome && desk.height > 0f) desk.editor.hideKeyboard()
                    }
                    dragging = false
                }), contentAlignment = Alignment.Center) {
                val latestHistory by rememberUpdatedState(::history)
                val latestToggle by rememberUpdatedState(::toggle)
                Box(Modifier.fillMaxSize()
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
                        detectTapGestures(onLongPress = { latestHistory() }) { latestToggle() }
                    }, contentAlignment = Alignment.Center) {
                    if (close) Label("松开独写", size = 13, color = colors.accent)
                    else {
                        val awake = temporary?.waiting == true || desk.active?.streaming == true
                        Box(Modifier.fillMaxSize().drawBehind {
                            val p = (desired() / .31f).coerceIn(0f, 1f)
                            val crest = if (motion) sin(p * PI).toFloat() else 0f
                            val tension = if (dragging && motion) (pulled / reach).coerceIn(0f, 1f) else 0f
                            val width = (if (prefs.quiet) 24.dp else 40.dp).toPx() * (1f + crest * .62f - p * .14f - tension * .38f)
                            val y = center.y + (-7f * crest - 9f * p + tension * 6f).dp.toPx()
                            val alpha = if (prefs.quiet) .4f else if (awake) .92f else .68f - .25f*p
                            val radius = 1.75.dp.toPx()
                            drawRoundRect(if (awake) colors.accent else colors.ink,
                                Offset(center.x - width / 2, y - radius), Size(width, radius * 2), CornerRadius(radius), alpha = alpha)
                        })
                        val side = when { desk.draft != null -> "取消指令"; prefs.quiet -> "独写"; else -> "" }
                        if (!open && side.isNotEmpty()) Label(side, Modifier.align(Alignment.CenterEnd).padding(end = 24.dp), 12, colors.muted)
                    }
                }
            }
            if (open) {
                val area = Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = 720.dp).nestedScroll(scrollEdge).graphicsLayer {
                    val p = if (preview) (desired() / .16f).coerceIn(0f, 1f) else ((desired() - .18f) / .15f).coerceIn(0f, 1f)
                    alpha = p
                    translationY = if (motion) (12f * (1f - p)).dp.toPx() else 0f
                }
                if (useWeb && !preview) {
                    key(doc.id) {
                        MobilePanel(desk, area.fillMaxWidth(), colors.dark, motion,
                            pickImage = { if (desk.chooseImage()) photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                            insertLink = { if (desk.draft == null) insertingLink = true else desk.notice("请先结束指令输入") },
                            onClassic = { question.value = desk.mobileDraft })
                    }
                } else CompositionLocalProvider(Ink provides colors.copy(partner = Color(design.partner))) {
                    Panel(desk, area, panelState, question, motion, preview, ::history) {
                        if (desk.draft == null) insertingLink = true else desk.notice("请先结束指令输入")
                    }
                }
            }
        }
    }
}

@Composable
private fun Panel(desk: Desk, modifier: Modifier, panelState: SaveableStateHolder, question: MutableState<String>,
                  motion: Boolean, preview: Boolean, history: () -> Unit, insertLink: () -> Unit) {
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
        val margin = if (maxWidth < 360.dp) 14.dp else 18.dp
        val pageMargin = if (maxWidth >= 360.dp) 24.dp else margin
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
                desk.show(desk.pane, .56f); desk.editor.hideKeyboard()
            }.padding(horizontal = margin), contentAlignment = Alignment.Center) {
                Label(summary, color = Ink.current.accent, size = 14, lines = 1)
            }
            return@BoxWithConstraints
        }
        // In landscape the IME can leave less room than the tabs and a single field. Let the
        // tabs scroll out of view there instead of disposing a focused field midway through input.
        val minimumBody = if (desk.quote == null) 130.dp else 170.dp
        val bodyHeight = maxOf(maxHeight, minimumBody)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = maxHeight < minimumBody)
            .height(bodyHeight)) {
            val accent = Ink.current.accent
            val home = desk.toolsHome && desk.quote == null
            if (pager.currentPage != 1 || (!home && desk.quote == null && desk.height >= .75f)) {
                Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 8.dp).drawBehind {
                    val position = pager.currentPage + pager.currentPageOffsetFraction
                    val center = size.width * (position + .5f) / count
                    drawRoundRect(accent, Offset(center - 9.dp.toPx(), size.height - 2.dp.toPx()),
                        Size(18.dp.toPx(), 2.dp.toPx()), CornerRadius(2.dp.toPx()))
                }) {
                    listOf("模型", "回答", "上下文", "共读").take(count).forEachIndexed { index, title ->
                        val current = pager.currentPage == index
                        Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                            .semantics { if (index == 3) contentDescription = "附件与讨论" }
                            .selectable(current, role = Role.Tab) {
                                if (compact && current) { desk.editor.hideKeyboard(); desk.show(index, .94f) }
                                else scope.launch { if (motion) pager.animateScrollToPage(index) else pager.scrollToPage(index) }
                            }, contentAlignment = Alignment.Center) {
                            Label(title, size = tabSize,
                                color = if (current) accent else Ink.current.muted, strong = current, lines = 1)
                        }
                    }
                }
            }
            val body = Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)
            panelState.SaveableStateProvider("pages") {
                HorizontalPager(state = pager, modifier = body, verticalAlignment = Alignment.Top) { index ->
                    val fill = Modifier.fillMaxSize().padding(horizontal = if (index == 1) margin else pageMargin)
                    when (index) {
                        0 -> Column(fill.verticalScroll(rememberScrollState())) {
                            MeanModelPanel(desk.engine, Modifier.fillMaxWidth())
                            PaperLink(if (desk.options.quiet) "恢复陪伴" else "独写") {
                                desk.configure(desk.options.copy(quiet = !desk.options.quiet)); desk.closeSheet()
                            }
                            if (!desk.options.quiet) {
                                PaperLink(if (desk.listening) "恢复自然回应" else "只陪着") {
                                    if (desk.listening) { desk.resumeListeningMode(); desk.closeSheet() } else desk.listenOnly()
                                }
                                Flag("允许停笔时自动发送", desk.options.automaticSend) { desk.configure(desk.options.copy(automaticSend = it)) }
                                Label("开启后，合适的停顿会把问题与允许的上下文发给模型。", size = 13, color = Ink.current.muted)
                            }
                            PaperLink("人格与记忆") { desk.page = Page.PERSONALITY }
                            Action("开始与权限") { desk.page = Page.SETUP }
                            if (!offline) Action("更多服务商与工具") {
                                context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_SETTINGS))
                            }
                            NativeTasks(desk)
                        }
                        1 -> if (home) PaperDrawer(desk, fill, question, history) else AnswerPanel(desk, fill, question)
                        2 -> ContextPanel(desk, fill)
                        3 -> BoxWithConstraints(fill) {
                            // Keep the attachment list bounded while allowing its header and composer to scroll together.
                            val minimum = 300.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                            val room = maxOf(maxHeight, minimum)
                            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                AttachmentPanel(desk.files, desk.paper.id, desk.paper.replies, { desk.ask(it, chat = true) },
                                    { desk.insert(it) }, Modifier.height(room), !desk.options.quiet && !offline, onLink = insertLink)
                            }
                        }
                    }
                }
            }
        }
    }
}

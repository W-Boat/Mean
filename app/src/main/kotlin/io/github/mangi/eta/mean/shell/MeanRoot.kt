package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import androidx.compose.foundation.LocalIndication
import androidx.activity.compose.PredictiveBackHandler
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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.mangi.eta.R
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.editor.*
import io.github.mangi.eta.mean.engine.MeanToolApprovals
import io.github.mangi.eta.mean.library.LibraryScreen
import io.github.mangi.eta.mean.mind.MindSettings
import io.github.mangi.eta.mean.mind.Presence
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.time.TaskCenter
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.app.LocalResolvedDarkMode
import io.github.mangi.eta.ui.app.rememberAppearanceThemeColors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.LocalContentColor

@Composable
internal fun MeanRoot(desk: Desk, bars: (Boolean) -> Unit) {
    val paper = inks(desk.options.theme, isSystemInDarkTheme())
    val personality by desk.mind.state.collectAsState()
    val colors = when {
        desk.options.fixedColor || desk.options.quiet -> paper
        desk.listening || personality.expressive && personality.mood in setOf("沉思", "温柔") ->
            paper.copy(partner = if (paper.dark) Color(0xffd8c6ad) else Color(0xff665846))
        personality.expressive && personality.mood in setOf("好奇", "轻快") ->
            paper.copy(partner = if (paper.dark) Color(0xffacc6e9) else Color(0xff43638e))
        else -> paper
    }
    val app = LocalContext.current
    val assisted = app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    val constrained = app.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true ||
        app.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
    val motion = desk.options.motion && !assisted && !constrained && ValueAnimator.areAnimatorsEnabled()
    val base = rememberAppearanceThemeColors(LocalAppearanceSettings.current, colors.dark)
    val scheme = remember(base, colors) { base.copy(background = colors.paper, surface = colors.sheet,
        onBackground = colors.ink, onSurface = colors.ink, primary = colors.accent,
        onPrimary = if (colors.dark) Color.Black else Color.White, primaryContainer = colors.tint) }
    val selection = remember(colors.dark) { TextSelectionColors(colors.accent, colors.accent.copy(alpha = .18f)) }
    LaunchedEffect(colors.dark) { bars(colors.dark) }
    MiuixTheme(colors = scheme) {
        CompositionLocalProvider(Ink provides colors, LocalTextSelectionColors provides selection,
            LocalIndication provides PaperPress(colors.accent, motion),
            LocalContentColor provides colors.ink, LocalResolvedDarkMode provides colors.dark) {
            // safeDrawing is the union of system bars, cutouts and IME. Consume it only here.
            Box(Modifier.fillMaxSize().background(colors.paper).safeDrawingPadding()) {
                if (!desk.ready) {
                    if (desk.failure) Action("暂时无法打开加密文稿 · 重试", Modifier.align(Alignment.Center)) { desk.retryRestore() }
                    return@Box
                }
                val overlay = desk.page in setOf(Page.PERMISSION, Page.FEEDBACK, Page.REPLACE)
                LaunchedEffect(desk.paper.id) {
                    val id = desk.paper.id
                    desk.files.items.collect { list -> if (desk.paper.id == id) desk.reconcileCards(list.any { it.paperId == id }) }
                }
                var retreat by remember(desk.paper.id, desk.page) { mutableFloatStateOf(0f) }
                PredictiveBackHandler(desk.page != Page.WRITE || desk.height > 0f || desk.draft != null) {
                    val original = desk.page
                    val token = desk.sheetCommand
                    val id = desk.paper.id
                    try { it.collect { event -> if (motion) retreat = event.progress } } finally { retreat = 0f }
                    if (desk.page != original || token != desk.sheetCommand || desk.paper.id != id) return@PredictiveBackHandler
                    when {
                        overlay -> { desk.pending = null; desk.page = Page.WRITE }
                        desk.page != Page.WRITE -> desk.backToSource()
                        desk.height > 0f -> desk.closeSheet()
                        else -> desk.cancelPrompt()
                    }
                }
                val pages = key(desk.paper.id) { rememberSaveableStateHolder() }
                pages.SaveableStateProvider(if (overlay) Page.WRITE.name else desk.page.name) {
                val arrival = remember { androidx.compose.animation.core.Animatable(if (motion && desk.page != Page.WRITE && !overlay) 0f else 1f) }
                LaunchedEffect(arrival, motion) {
                    if (motion) arrival.animateTo(1f, androidx.compose.animation.core.tween(PaperRhythm.returnDuration)) else arrival.snapTo(1f)
                }
                Box(Modifier.fillMaxSize().graphicsLayer {
                    if (desk.page != Page.WRITE && !overlay) {
                        val p = 1f - arrival.value + retreat
                        if (desk.page == Page.LIBRARY) translationX = -28.dp.toPx() * p
                        else translationY = 28.dp.toPx() * p
                        alpha = 1f - .25f * p
                    }
                }) {
                if (desk.page == Page.WRITE || overlay) PaperHome(desk, motion) { retreat }
                else if (desk.page == Page.LIBRARY) {
                    LibraryScreen(desk.library, desk.paper, desk::switch, desk::backToSource, Modifier.fillMaxSize(),
                        onPurge = desk::forgetPaper, onImported = desk.files::refresh)
                } else if (desk.page == Page.TASKS) {
                    TaskCenter(desk.paper, { id -> desk.leave { desk.load(id) } }, desk.taskId,
                        Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize(), onBack = desk::backToSource,
                        initialDraft = desk.taskDraft, onDraftConsumed = { desk.taskDraft = "" })
                } else if (desk.page == Page.APPEARANCE) {
                    Box(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize()) { Options(desk) }
                } else Box(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize()) {
                    SettingsFrame(when (desk.page) {
                            Page.PERSONALITY -> stringResource(R.string.mean_mind)
                            Page.SETUP -> "开始与权限"
                            Page.DESKTOP -> "电脑连接"
                            else -> "思想的回声"
                        }, desk::backToSource) {
                    when (desk.page) {
                        Page.PERSONALITY -> MindSettings(desk.mind, desk.paper, Modifier.fillMaxSize(),
                            quiet = desk.options.quiet, onQuiet = { desk.configure(desk.options.copy(quiet = it)) })
                        Page.SETUP -> Setup(desk)
                        Page.DESKTOP -> DesktopPanel(desk)
                        Page.ECHOES -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            if (desk.echoes.isEmpty()) Label("没有找到相关的旧稿。试试另一段文字。", color = colors.muted)
                            for (candidate in desk.echoes) {
                                val day = java.time.Instant.ofEpochMilli(candidate.updatedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { desk.leave { desk.load(candidate.id) } }
                                    .padding(horizontal = PaperRhythm.side, vertical = 18.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Label(day.toString(), size = 13, color = colors.muted)
                                    if (candidate.title.isNotBlank()) Label(candidate.title, strong = true, size = 18, lines = 2)
                                    Label(candidate.text.take(300), lines = 5)
                                }
                            }
                        }
                        else -> Unit
                    }
                    }
                }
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
                    val top = desk.page == Page.WRITE && (desk.height > 0f || desk.editor.toolsVisible)
                    PaperNotice(desk, toast, motion, if (top) Modifier.align(Alignment.TopCenter).padding(top = 6.dp)
                        else Modifier.align(Alignment.BottomCenter).padding(bottom = when {
                            desk.page != Page.WRITE -> 14.dp
                            desk.options.shortcuts -> 102.dp
                            else -> 54.dp
                        }))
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
        maxOf(minOf(usable * .335f, 264.dp), minOf(220.dp, usable * .72f)),
        maxOf(minOf(usable * .54f, 352.dp), minOf(276.dp, usable * .85f)),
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

    fun lower(current: Float) = levels.lastOrNull { it < current - .005f } ?: 0f

    /** Resolve from net travel, so a reversed drag can return to the exact starting stop. */
    fun release(origin: Float, travel: Dp, velocity: Float): Float {
        val displacement = travel.value
        if (kotlin.math.abs(displacement) < 6f) return origin
        val up = displacement > 0f
        val flick = kotlin.math.abs(velocity) > 580f && (velocity < 0f) == up
        val target = nearest(height(origin) + travel)
        if (target != origin) return target
        if (!flick && kotlin.math.abs(displacement) < 42f) return origin
        return if (up) levels.firstOrNull { it > origin + .005f } ?: .94f else lower(origin)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaperHome(desk: Desk, motion: Boolean, retreat: () -> Float) {
    val photo = rememberLauncherForActivityResult(PickVisualMedia(), desk::importImage)
    var insertingLink by remember(desk.paper.id) { mutableStateOf(false) }
    if (insertingLink) InsertLink(desk) { insertingLink = false }
    val colors = Ink.current
    val prefs = desk.options
    val personality by desk.mind.state.collectAsState()
    val tone = if (prefs.fixedColor || !personality.expressive) 0 else when (personality.mood) {
        "好奇", "轻快" -> -180
        "沉思", "温柔" -> 160
        else -> 0
    }
    val design = PaperStyle(background = colors.paper.toArgb(), ink = colors.ink.toArgb(),
        accent = colors.accent.toArgb(), partner = colors.partner.toArgb(),
        fontSize = prefs.font, lineHeight = prefs.spacing, margin = prefs.margins, shortcuts = prefs.shortcuts,
        typewriter = prefs.typewriter, focusParagraph = prefs.focus, reduceMotion = !motion, serif = prefs.serif,
        showReplies = desk.draft != null || !prefs.hide, indent = prefs.indent, paragraphGap = prefs.gap, fontFamily = prefs.family,
        departure = Departure.entries.find { it.name == prefs.departure }, markdown = prefs.markdown,
        autoPairs = prefs.autoPairs, breathMillis = 1900 + tone, breathing = prefs.breathing,
        dialogueEnter = prefs.dialogueEnter, markdownPairs = prefs.markdownPairs,
        privateTyping = prefs.quiet || desk.paper.privateEdits || !desk.paper.learning || !personality.learn)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var delta by remember { mutableFloatStateOf(0f) }
    var startHeight by remember { mutableFloatStateOf(0f) }
    var startLevel by remember { mutableFloatStateOf(0f) }
    var startEdge by remember { mutableFloatStateOf(0f) }
    val reach = with(density) { 61.dp.toPx() }
    val settled by animateFloatAsState(desk.height, if (!motion || dragging) snap() else spring(dampingRatio = PaperRhythm.edgeDamping, stiffness = PaperRhythm.edgeStiffness),
        visibilityThreshold = .001f, label = "paperEdge")
    fun desired() = if (dragging) desk.height else settled.coerceIn(0f, .94f) * (1f - retreat())
    val gripHint = stringResource(R.string.mean_sheet)
    val historyHint = stringResource(R.string.mean_library)
    fun history() {
        desk.editor.hideKeyboard()
        if (prefs.webPanel && !desk.classicPanel) {
            desk.show(1, .94f)
            desk.mobileRoute = "library"
        } else desk.leave { desk.openPage(Page.LIBRARY) }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val usable = maxHeight
        val viewport = maxWidth
        val handleSize = 48.dp
        val pulled = -delta - startHeight
        val close = dragging && pulled > reach && !prefs.quiet && desk.draft == null
        var crossed by remember { mutableStateOf(false) }
        LaunchedEffect(close) {
            if (close && !crossed) {
                crossed = true
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
        val doc = desk.paper
        val temporary = desk.transient
        val open by remember { derivedStateOf { desired() > .003f || desk.height > 0f } }
        val preview by remember { derivedStateOf { desired() <= .18f } }
        val expanded = open && !preview && !desk.toolsHome && desk.pane == 1
        val inPanel = if (expanded && desk.quote == null) desk.active?.takeUnless { it.waiting } else null
        val source = (desk.quote ?: inPanel)?.takeIf { open && !it.accepted && it.matchesOriginal(doc) }
        val quietDot = desk.foreground && personality.presence == Presence.ACTIVE && !prefs.quiet && personality.enabled(doc) &&
            doc.text.isNotEmpty() && !open && !desk.composing && desk.page == Page.WRITE
        val resting = remember(doc.id, doc.selection) { Reply(id = "presence-${doc.id}", anchor = doc.selection, waiting = true) }
        val display = remember(doc, temporary, open, desk.draft, quietDot, prefs.quiet) {
            val latest = doc.replies.lastOrNull { !it.chat && !it.folded && !it.accepted }
            val visible = if (open || prefs.quiet && desk.draft == null) null else temporary ?: latest?.takeIf {
                !it.stale && it.error.isBlank() && it.text.length <= 260
            } ?: resting.takeIf { quietDot }
            (desk.draft?.project(doc) ?: doc).copy(replies = listOfNotNull(visible))
        }
        val toolbar = editorToolbarHeight(desk.editor, display.id, usable, enabled = prefs.shortcuts)
        BackHandler(desk.editor.toolsVisible && !open && desk.page == Page.WRITE) { desk.editor.dismissTools() }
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
                    val next = stops.release(desk.height, -distance, available.y / density.density)
                    if (next == 0f) desk.closeSheet() else desk.height = next
                    return Velocity(0f, available.y)
                }
            }
        }
        val panelState = key(doc.id) { rememberSaveableStateHolder() }
        val question = desk.questionDraft
        fun inset() = toolbar * (1f - desired() / .16f).coerceIn(0f, 1f)
        fun edge() = stops.height(desired()) - inset()
        val shortcutsVisible by remember { derivedStateOf { desired() < .16f } }
        Box(Modifier.fillMaxSize().layout { measurable, constraints ->
            val bottom = (edge() + inset()).roundToPx().coerceAtMost((constraints.maxHeight - 54.dp.roundToPx()).coerceAtLeast(0))
            val room = constraints.maxHeight - bottom
            val child = measurable.measure(constraints.copy(minHeight = room, maxHeight = room))
            layout(constraints.maxWidth, constraints.maxHeight) { child.place(0, 0) }
        }) {
            val showHeader = prefs.paperHeader && (doc.text.isNotBlank() || doc.title.isNotBlank()) &&
                !prefs.focus && !prefs.quiet && usable - toolbar > 265.dp && desk.height < .78f
            PaperEditor(paper = display, onEdit = desk::edit, onReply = desk::gesture, onAsk = desk::selectionAction,
                modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 800.dp).fillMaxSize().padding(top = if (showHeader) 61.dp else 0.dp), style = design.copy(hideShortcuts = true), autoFocus = prefs.autoFocus && desk.height == 0f,
                onSelection = desk::selection, controller = desk.editor, attachments = desk.files,
                quotedRange = source?.let { it.start until it.end },
                onPickImage = { if (desk.chooseImage()) photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                onInsertLink = { if (desk.draft == null) insertingLink = true else desk.notice("请先结束指令输入") },
                onChat = { desk.quickEntry(QuickEntry.CHAT) }, onWrite = { desk.quickEntry(QuickEntry.WRITE) },
                onTasks = { desk.quickEntry(QuickEntry.TASKS) }, promptBase = desk.draft?.base?.text)
            if (showHeader) ManuscriptBar(desk, Modifier.align(Alignment.TopCenter).widthIn(max = 800.dp), ::history)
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
                val side = with(density) { paperInsetPx(viewport.roundToPx(), prefs.font * this.density * fontScale,
                    prefs.margins, this.density).toDp() }
                Box(Modifier.align(Alignment.CenterEnd).width(minOf(side, 28.dp)).fillMaxHeight(.9f)
                    .testTag("mean_ime_drag").imeNestedScroll()
                    .scrollable(edgeScroll, Orientation.Vertical))
            }
        }
        if (toolbar > 0.dp && shortcutsVisible) Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 800.dp)
            .fillMaxWidth().height(toolbar).graphicsLayer {
                translationY = (toolbar - inset()).toPx()
                alpha = (1f - desired() / .16f).coerceIn(0f, 1f)
            }) { EditorShortcuts(desk.editor, design, display, dragKeyboard = prefs.dragKeyboard,
                onSettings = { target -> desk.writingSettingsRequested = target; desk.openPage(Page.APPEARANCE) }) }
        val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
        val shell = Modifier.align(Alignment.BottomCenter).fillMaxWidth().offset { IntOffset(0, -inset().roundToPx()) }
            .layout { measurable, constraints ->
                val pixels = edge().roundToPx().coerceIn(0, constraints.maxHeight)
                val child = measurable.measure(constraints.copy(minHeight = pixels, maxHeight = pixels))
                layout(child.width, child.height) { child.place(0, 0) }
            }
        Column(shell.clip(shape)) {
            val currentStops by rememberUpdatedState(stops)
            val currentStrip by rememberUpdatedState(toolbar)
            val currentLevel by rememberUpdatedState(::desired)
            fun toggle() {
                when {
                    desk.height > 0f && desk.height <= .18f -> desk.show(desk.pane, .56f)
                    desk.height > 0f -> desk.closeSheet()
                    desk.draft != null -> desk.cancelPrompt()
                    else -> { desk.editor.dismissTools(); desk.openTools() }
                }
            }
            Box(Modifier.fillMaxWidth().height(handleSize)
                .pointerInput(desk, doc.id) {
                    val tracker = VelocityTracker()
                    var command = desk.sheetCommand
                    var origin = desk.route
                    fun abort() {
                        if (dragging && command == desk.sheetCommand && desk.paper.id == doc.id) {
                            desk.height = startLevel
                            desk.pane = origin.current.code
                        }
                        dragging = false
                        delta = 0f
                    }
                    try {
                        detectVerticalDragGestures(onDragStart = {
                            tracker.resetTracking()
                            command = desk.sheetCommand
                            origin = desk.route
                            startLevel = desk.height
                            val level = currentLevel()
                            startEdge = currentStops.height(level).toPx()
                            startHeight = (startEdge - (handleSize + currentStrip).toPx()).coerceAtLeast(0f)
                            delta = 0f
                            crossed = false
                            if (!open) {
                                desk.toolsHome = false
                                desk.pane = PaperCard.ANSWER.code
                            }
                            desk.height = level
                            dragging = true
                        }, onDragCancel = ::abort, onDragEnd = {
                            if (command != desk.sheetCommand || desk.paper.id != doc.id) abort()
                            else {
                                if (-delta - startHeight > reach && !desk.options.quiet && desk.draft == null) {
                                    desk.configure(desk.options.copy(quiet = true))
                                } else {
                                    val speed = tracker.calculateVelocity().y / this.density
                                    desk.height = currentStops.release(startLevel, delta.toDp(), speed)
                                    if (desk.height == 0f) desk.closeSheet()
                                }
                                dragging = false
                            }
                        }) { change, px ->
                            if (command == desk.sheetCommand && desk.paper.id == doc.id) {
                                delta -= px
                                tracker.addPosition(change.uptimeMillis, Offset(0f, -delta))
                                if (delta > 0f && desk.editor.toolsVisible) desk.editor.dismissTools()
                                desk.height = currentStops.level((startEdge + delta).toDp())
                            }
                        }
                    } finally { if (dragging) abort() }
                }, contentAlignment = Alignment.Center) {
                val latestHistory by rememberUpdatedState(::history)
                val latestToggle by rememberUpdatedState(::toggle)
                Box(Modifier.fillMaxSize()
                    .testTag("mean_handle").semantics {
                        contentDescription = gripHint
                        stateDescription = if (open) "已展开" else "已收起"
                        onClick { toggle(); true }
                        customActions = listOf(CustomAccessibilityAction(historyHint) { history(); true },
                            CustomAccessibilityAction("展开到全屏") { desk.show(if (open) desk.pane else 1, .94f); true },
                            CustomAccessibilityAction("纸面选项") { desk.openPaperMenu(); true },
                            CustomAccessibilityAction("展开键盘") { desk.editor.focus(); true },
                            CustomAccessibilityAction("收起键盘") { desk.editor.hideKeyboard(); true },
                            CustomAccessibilityAction(if (prefs.quiet) "恢复陪伴" else "独处") {
                                desk.configure(prefs.copy(quiet = !prefs.quiet)); true
                            })
                    }.pointerInput(desk) {
                        detectTapGestures(onLongPress = { latestHistory() }) { latestToggle() }
                    }, contentAlignment = Alignment.Center) {
                    if (close) Label("松开独处", size = 13, color = colors.accent)
                    else {
                        val awake = temporary?.waiting == true || desk.active?.streaming == true
                        Box(Modifier.fillMaxSize().drawBehind {
                            val p = (desired() / .31f).coerceIn(0f, 1f)
                            val tension = if (dragging && motion) (pulled / reach).coerceIn(0f, 1f) else 0f
                            val width = (if (prefs.quiet) 26.dp else 38.dp).toPx() * (1f + .85f * p - tension * .28f)
                            val y = center.y + (tension * 6f).dp.toPx()
                            val alpha = if (prefs.quiet) .44f else if (awake) .94f else .54f + .13f*p
                            val radius = (1.55f - .65f * p + .45f * tension).dp.toPx()
                            drawRoundRect(if (awake) colors.partner else colors.ink,
                                Offset(center.x - width / 2, y - radius), Size(width, radius * 2), CornerRadius(radius), alpha = alpha)
                        })
                        if (!open && desk.draft != null) Label("取消指令", Modifier.align(Alignment.CenterEnd).padding(end = 24.dp), 13, colors.muted)
                    }
                }
                if (open && !preview && !close) {
                    val title = doc.headerTitle().ifEmpty { if (prefs.quiet) "独处" else "" }
                    Label(listOf(title, "${doc.text.length} 字").filter { it.isNotEmpty() }.joinToString(" · "),
                        Modifier.align(Alignment.CenterStart).fillMaxWidth(.39f).padding(start = 20.dp), 13, colors.muted, lines = 1)
                    Action(if (desk.toolsHome) "回答" else "更多", Modifier.align(Alignment.CenterEnd)
                        .padding(end = 12.dp).testTag("mean_menu")) {
                        if (desk.toolsHome) desk.show(1, desk.beforeMenu) else desk.openPaperMenu()
                    }
                }
            }
            if (open) {
                val area = Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = 720.dp).nestedScroll(scrollEdge).graphicsLayer {
                    val p = if (preview) (desired() / .16f).coerceIn(0f, 1f) else ((desired() - .18f) / .15f).coerceIn(0f, 1f)
                    alpha = p
                    translationY = if (motion) (12f * (1f - p)).dp.toPx() else 0f
                }
                CompositionLocalProvider(Ink provides colors.copy(partner = Color(design.partner))) {
                    Panel(desk, area, panelState, question, motion, preview, ::history,
                        pickImage = { if (desk.chooseImage()) photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }) {
                        if (desk.draft == null) insertingLink = true else desk.notice("请先结束指令输入")
                    }
                }
            }
        }
    }
}

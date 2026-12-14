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
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.Brush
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
import io.github.mangi.eta.mean.mind.Presence
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.app.LocalResolvedDarkMode
import io.github.mangi.eta.ui.app.rememberAppearanceThemeColors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.LocalContentColor

@Composable
internal fun MeanRoot(desk: Desk, bars: (Boolean) -> Unit) {
    val paper = inks(desk.options.theme, isSystemInDarkTheme())
    val personality by desk.mind.state.collectAsState()
    val colors = if (!desk.options.fixedColor && !desk.options.quiet && personality.expressive)
        paper.withMood(personality.mood) else paper
    val app = LocalContext.current
    val assisted = app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    val constrained = app.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true ||
        app.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true
    val motion = desk.options.motion && !assisted && !constrained && ValueAnimator.areAnimatorsEnabled()
    val base = rememberAppearanceThemeColors(LocalAppearanceSettings.current, colors.dark)
    val scheme = remember(base, colors) { base.copy(background = colors.paper, surface = colors.sheet,
        onBackground = colors.ink, onSurface = colors.ink, primary = colors.accent,
        onPrimary = colors.inverse, primaryContainer = colors.tint) }
    val selection = remember(colors.accent) { TextSelectionColors(colors.accent, colors.accent.copy(alpha = .18f)) }
    LaunchedEffect(colors.dark) { bars(colors.dark) }
    MiuixTheme(colors = scheme) {
        CompositionLocalProvider(Ink provides colors, LocalTextSelectionColors provides selection,
            LocalIndication provides PaperPress(colors.accent, motion, desk.options.haptic),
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
                LaunchedEffect(desk.page, pages) {
                    if (desk.page == Page.WRITE) Page.entries.filterNot { it == Page.WRITE }.forEach { pages.removeState(it.name) }
                }
                pages.SaveableStateProvider(if (overlay) Page.WRITE.name else desk.page.name) {
                val arrival = remember { androidx.compose.animation.core.Animatable(if (motion && desk.page != Page.WRITE && !overlay) 0f else 1f) }
                LaunchedEffect(arrival, motion) {
                    if (motion) arrival.animateTo(1f, tween(desk.options.paced(356), easing = EdgeEase)) else arrival.snapTo(1f)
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
                else CompositionLocalProvider(LocalClosePages provides desk::closePages) { LeafPages(desk, motion) }
                }
                }
                if (desk.showCleanup) CleanupPreview(desk) { desk.showCleanup = false }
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
                            desk.page != Page.WRITE -> 62.dp
                            desk.options.shortcuts -> 102.dp
                            else -> 54.dp
                        }))
                }
            }
        }
    }
}

private val EdgeEase = CubicBezierEasing(.22f, .87f, .17f, 1f)
private fun Inks.withMood(mood: String) = when (mood) {
    "好奇", "轻快" -> copy(partner = if (dark) Color(0xffacc6e9) else Color(0xff43638e))
    "沉思", "温柔" -> copy(partner = if (dark) Color(0xffd8c6ad) else Color(0xff665846))
    else -> this
}
private fun PaperOptions.paced(ms: Int) = when (speed) { 0 -> ms * 74 / 100; 2 -> ms * 132 / 100; else -> ms }

// Interpolate between real stops so a changing IME inset never starts a second animation.
// The first two stops fit a handle and a one-line preview. Larger stops reserve a reading area.
internal class PaperStops(usable: Dp, toolbar: Dp = 0.dp) {
    private val levels = listOf(0f, .16f, .34f, .56f, .94f)
    private val low = minOf(73.dp, (usable - 60.dp).coerceAtLeast(0.dp) * .23f)
    private val edges = listOf(
        minOf(48.dp + toolbar, usable),
        48.dp + low,
        maxOf(low + 82.dp, usable * .36f),
        maxOf(low + 114.dp, usable * .56f),
        maxOf(148.dp, usable - 24.dp),
    ).map { minOf(it, usable) }.runningReduce { previous, next -> maxOf(previous, next) }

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
        if (!flick && kotlin.math.abs(displacement) <= 28f) return origin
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
    val shortcuts = prefs.shortcuts && !prefs.quiet
    val design = PaperStyle(background = colors.paper.toArgb(), ink = colors.ink.toArgb(),
        accent = colors.accent.toArgb(), partner = colors.partner.toArgb(),
        fontSize = prefs.font, lineHeight = prefs.spacing, margin = prefs.margins, shortcuts = shortcuts,
        typewriter = prefs.typewriter, focusParagraph = prefs.focus, reduceMotion = !motion, serif = prefs.serif,
        showReplies = desk.draft != null || !prefs.hide, indent = prefs.indent, paragraphGap = prefs.gap, fontFamily = prefs.family,
        departure = Departure.entries.find { it.name == prefs.departure }, markdown = prefs.markdown,
        autoPairs = prefs.autoPairs, breathMillis = 1600, breathing = prefs.breathing, speed = prefs.speed, haptic = prefs.haptic,
        dialogueEnter = prefs.dialogueEnter, markdownPairs = prefs.markdownPairs,
        privateTyping = prefs.quiet || desk.paper.privateEdits || !desk.paper.learning || !personality.learn)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var dragging by remember { mutableStateOf(false) }
    var delta by remember { mutableFloatStateOf(0f) }
    var startLevel by remember { mutableFloatStateOf(0f) }
    var startEdge by remember { mutableFloatStateOf(0f) }
    var reach by remember { mutableFloatStateOf(with(density) { 61.dp.toPx() }) }
    val settled by animateFloatAsState(desk.height, if (!motion || dragging) snap() else tween(prefs.paced(356), easing = EdgeEase),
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
    val topInset = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    LaunchedEffect(desk.toolboxPending) {
        if (desk.toolboxPending) {
            withFrameNanos { }
            if (desk.page == Page.WRITE && !desk.editor.openToolbox(desk.paper.id)) desk.notice("请先完成当前输入，再打开书写工具")
            desk.toolboxPending = false
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown || !e.isAltPressed || desk.page != Page.WRITE || desk.composing) false
        else when (e.key) {
            Key.M -> { if (desk.height > 0f) desk.closeSheet() else desk.openTools(); true }
            Key.H -> { history(); true }
            Key.DirectionLeft, Key.DirectionRight -> {
                val to = desk.pane + if (e.key == Key.DirectionLeft) -1 else 1
                if (desk.height > 0f && to in desk.route.cards.indices) { desk.show(to, maxOf(desk.height, .34f)); true } else false
            }
            else -> false
        }
    }) {
        val usable = maxHeight
        val viewport = maxWidth
        val handleSize = 48.dp
        val pulled = -delta
        val close = dragging && pulled > reach && !prefs.quiet && desk.draft == null
        var crossed by remember { mutableStateOf(false) }
        LaunchedEffect(close) {
            if (close && !crossed) {
                crossed = true
                if (prefs.haptic) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
        val doc = desk.paper
        val temporary = desk.transient
        // Keep the originating header mounted until UP/CANCEL, even below the summary stop.
        val open by remember { derivedStateOf { desired() > .003f || desk.height > 0f || dragging && startLevel > .18f } }
        val preview by remember { derivedStateOf { desired() <= .18f && !(dragging && startLevel > .18f) } }
        val expanded = open && !preview && !desk.toolsHome && desk.pane == 1
        val inPanel = if (expanded && desk.quote == null) desk.active?.takeUnless { it.waiting } else null
        val source = (desk.quote ?: inPanel)?.takeIf { open && !it.accepted && it.matchesOriginal(doc) }
        val quietDot = desk.foreground && personality.presence == Presence.ACTIVE && !prefs.quiet && personality.enabled(doc) &&
            doc.text.isNotEmpty() && !open && !desk.composing && desk.page == Page.WRITE
        val resting = remember(doc.id, doc.selection) { Reply(id = "presence-${doc.id}", anchor = doc.selection, waiting = true) }
        val display = remember(doc, temporary, open, desk.draft, quietDot, prefs.quiet) {
            val latest = doc.replies.lastOrNull { !it.chat && !it.folded && !it.accepted }
            val visible = if (open || prefs.quiet && desk.draft == null) null else temporary ?: latest?.takeIf {
                !it.stale && it.error.isBlank()
            } ?: resting.takeIf { quietDot }
            (desk.draft?.project(doc) ?: doc).copy(replies = listOfNotNull(visible))
        }
        val toolbar = editorToolbarHeight(desk.editor, display.id, usable, enabled = shortcuts)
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
                modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 720.dp).fillMaxSize().padding(top = if (showHeader) 61.dp else 0.dp),
                style = design.copy(hideShortcuts = true, windowHeightDp = (usable + topInset + bottomInset).value,
                    windowWidthDp = viewport.value, headInsetDp = topInset.value, hideLanding = open || desk.draft != null),
                autoFocus = prefs.autoFocus && desk.height == 0f && !desk.toolboxPending,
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
        if (toolbar > 0.dp && shortcutsVisible) Box(Modifier.align(Alignment.BottomCenter).widthIn(max = 740.dp)
            .fillMaxWidth().height(toolbar).graphicsLayer {
                translationY = (toolbar - inset()).toPx()
                alpha = (1f - desired() / .16f).coerceIn(0f, 1f)
            }) { EditorShortcuts(desk.editor, design, display, dragKeyboard = prefs.dragKeyboard,
                onSettings = { target -> when (target) {
                    "ATTACHMENTS" -> desk.show(3, .56f)
                    "LIBRARY" -> history()
                    "GESTURES" -> desk.openGestures()
                    else -> { desk.writingSettingsRequested = target; desk.openPage(Page.APPEARANCE) }
                } }) }
        val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
        val shell = Modifier.align(Alignment.BottomCenter).fillMaxWidth().offset { IntOffset(0, -inset().roundToPx()) }
            .layout { measurable, constraints ->
                val pixels = edge().roundToPx().coerceIn(0, constraints.maxHeight)
                val child = measurable.measure(constraints.copy(minHeight = pixels, maxHeight = pixels))
                layout(child.width, child.height) { child.place(0, 0) }
            }
        Column(shell.clip(shape).drawBehind {
            val visibility = (desired() / .16f).coerceIn(0f, 1f)
            if (visibility > 0f) drawRect(Brush.verticalGradient(0f to Color.Transparent,
                .42f to colors.paper.mixInk(colors.ink, .034f)), alpha = visibility)
        }) {
            val currentStops by rememberUpdatedState(stops)
            val currentStrip by rememberUpdatedState(toolbar)
            val currentLevel by rememberUpdatedState(::desired)
            fun toggle() {
                when {
                    desk.height > 0f -> desk.closeSheet()
                    desk.draft != null -> desk.cancelPrompt()
                    else -> { desk.editor.dismissTools(); desk.openTools() }
                }
            }
            val headerDrag = Modifier.pointerInput(desk, doc.id) {
                    val tracker = VelocityTracker()
                    var command = desk.sheetCommand
                    var origin = desk.route
                    var ownsDrag = false
                    fun abort() {
                        if (!ownsDrag) return
                        if (dragging && command == desk.sheetCommand && desk.paper.id == doc.id) {
                            desk.height = startLevel
                            desk.pane = origin.current.code
                        }
                        dragging = false
                        ownsDrag = false
                        delta = 0f
                    }
                    try {
                        detectVerticalDragGestures(onDragStart = { position ->
                            tracker.resetTracking()
                            command = desk.sheetCommand
                            origin = desk.route
                            startLevel = desk.height
                            val level = currentLevel()
                            startEdge = currentStops.height(level).toPx()
                            reach = if (startLevel > 0f) minOf(244.dp.toPx(), (startEdge - handleSize.toPx()) * .56f + 61.dp.toPx())
                                else (size.height - position.y + currentStrip.toPx() - 4.dp.toPx()).coerceIn(18.dp.toPx(), 61.dp.toPx())
                            delta = 0f
                            crossed = false
                            if (!open) {
                                desk.toolsHome = false
                                desk.pane = PaperCard.ANSWER.code
                            }
                            desk.height = level
                            ownsDrag = true
                            dragging = true
                        }, onDragCancel = ::abort, onDragEnd = {
                            if (command != desk.sheetCommand || desk.paper.id != doc.id) abort()
                            else {
                                if (-delta > reach && !desk.options.quiet && desk.draft == null) {
                                    desk.configure(desk.options.copy(quiet = true))
                                } else {
                                    val speed = tracker.calculateVelocity().y / this.density
                                    desk.height = currentStops.release(startLevel, delta.toDp(), speed)
                                    if (desk.height == 0f) desk.closeSheet()
                                }
                                dragging = false
                                ownsDrag = false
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
                }
            val lift = remember { androidx.compose.animation.core.Animatable(0f) }
            var welcomed by remember { mutableStateOf(prefs.discovered || desk.visitedEdge) }
            LaunchedEffect(motion, open) {
                if (open) welcomed = true
                if (motion && !open && !welcomed) {
                    welcomed = true
                    kotlinx.coroutines.delay(200)
                    lift.animateTo(-5f, tween(850, easing = EdgeEase))
                    lift.animateTo(0f, tween(850, easing = EdgeEase))
                } else lift.snapTo(0f)
            }
            Box(Modifier.align(Alignment.CenterHorizontally).widthIn(max = if (open) 360.dp else 288.dp)
                .fillMaxWidth(if (open) .7f else .68f).height(if (open) 44.dp else handleSize)
                .then(headerDrag), contentAlignment = Alignment.Center) {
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
                        Box(Modifier.fillMaxSize().drawBehind {
                            val p = (desired() / .31f).coerceIn(0f, 1f)
                            val tension = if (dragging && motion) (pulled - startEdge + handleSize.toPx()).coerceAtLeast(0f) else 0f
                            val rest = if (prefs.quiet) 28f else 48f
                            val width = (rest + (44f - rest) * p).dp.toPx() * (1f - minOf(.5f, tension / 140.dp.toPx()))
                            val y = center.y + lift.value.dp.toPx() + minOf(9.dp.toPx(), tension * .18f)
                            val alpha = if (dragging) .81f else if (prefs.quiet) .46f else .65f - .23f * p
                            val radius = 1.5.dp.toPx()
                            drawRoundRect(if (close) colors.blue else colors.ink,
                                Offset(center.x - width / 2, y - radius), Size(width, radius * 2), CornerRadius(radius), alpha = alpha)
                        })
                        if (!open && desk.draft != null) Label("取消指令", Modifier.align(Alignment.CenterEnd).padding(end = 24.dp), 13, colors.muted)
                }
            }
            if (open) {
                val area = Modifier.weight(1f).align(Alignment.CenterHorizontally).nestedScroll(scrollEdge).graphicsLayer {
                    val p = if (preview) (desired() / .16f).coerceIn(0f, 1f) else ((desired() - .18f) / .15f).coerceIn(0f, 1f)
                    alpha = p
                    translationY = if (motion) (12f * (1f - p)).dp.toPx() else 0f
                }
                CompositionLocalProvider(Ink provides colors.copy(partner = Color(design.partner))) {
                    Panel(desk, area, panelState, question, motion, preview, ::history, headerDrag = headerDrag,
                        pickImage = { if (desk.chooseImage()) photo.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }) {
                        if (desk.draft == null) insertingLink = true else desk.notice("请先结束指令输入")
                    }
                }
            }
        }
    }
}

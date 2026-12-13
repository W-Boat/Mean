package io.github.mangi.eta.mean.shell

import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.mangi.eta.mean.engine.MeanModelPanel
import io.github.mangi.eta.mean.files.AttachmentPanel
import kotlin.math.abs

internal fun cardDistance(page: Int, current: Int, fraction: Float) = (page - current - fraction).coerceIn(-1f, 1f)

@Composable
internal fun Panel(desk: Desk, modifier: Modifier, panelState: SaveableStateHolder, question: MutableState<String>,
                   motion: Boolean, preview: Boolean, history: () -> Unit, pickImage: () -> Unit, insertLink: () -> Unit) {
    if (preview) {
        if (desk.height > .18f || desk.height == 0f) return
        val value = desk.active
        val summary = when (desk.pane) {
            0 -> "选择模型"
            2 -> "查看参考范围"
            3 -> "查看资料与共读"
            else -> value?.let { if (it.streaming) "正在书写…" else it.preview.take(60).ifBlank { "查看回答" } } ?: "展开纸边"
        }
        Box(modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
            desk.show(desk.pane, .56f)
        }.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
            Label(summary, color = Ink.current.accent, size = 14, lines = 1)
        }
        return
    }
    val cards = desk.route.cards
    val selected = desk.route.current
    val pager = rememberPagerState(initialPage = cards.indexOf(selected)) { cards.size }
    val focus = LocalFocusManager.current
    val colors = Ink.current
    var field by remember { mutableStateOf(false) }
    fun releasePanelFocus() { if (field) focus.clearFocus() }
    // Keep a route change separate from a gesture. Do not let the old settled page undo a command.
    val command = desk.sheetCommand
    var appliedCommand by remember(pager) { mutableStateOf<Int?>(null) }
    LaunchedEffect(pager, command) {
        val requested = cards.indexOf(desk.route.current)
        if (requested < 0) return@LaunchedEffect
        try {
            if (requested != pager.currentPage || pager.isScrollInProgress) {
                releasePanelFocus()
                // A newly appended page is not in the previous measure's scroll bounds yet.
                if (cards[requested] == PaperCard.READING) withFrameNanos { }
                if (command != desk.sheetCommand) return@LaunchedEffect
                if (motion && !pager.isScrollInProgress) pager.animateScrollToPage(requested,
                    animationSpec = spring(dampingRatio = .94f, stiffness = 430f))
                else pager.scrollToPage(requested)
                if (command == desk.sheetCommand && pager.currentPage != requested) pager.scrollToPage(requested)
            }
        } finally {
            if (command == desk.sheetCommand) appliedCommand = command
        }
    }
    LaunchedEffect(pager) {
        var seen: Int? = null
        snapshotFlow { Triple(pager.isScrollInProgress, pager.settledPage, appliedCommand) }.collect { (moving, page, applied) ->
            if (moving) seen = applied
            else if (applied == desk.sheetCommand && seen == applied && desk.height > 0f) {
                val entry = desk.route.cards.getOrNull(page) ?: return@collect
                if (entry != desk.route.current) {
                    releasePanelFocus()
                    desk.toolsHome = false
                    desk.pane = entry.code
                }
                seen = null
            }
        }
    }
    fun select(card: PaperCard) {
        if (card !in desk.route.cards) return
        releasePanelFocus()
        desk.show(card.code, desk.height)
    }
    var backProgress by remember { mutableFloatStateOf(0f) }
    PredictiveBackHandler(desk.page == Page.WRITE && desk.height > 0f && selected != PaperCard.ANSWER) { events ->
        val source = desk.route.current
        val token = desk.sheetCommand
        try {
            events.collect { backProgress = if (motion) it.progress else 0f }
            if (source == desk.route.current && token == desk.sheetCommand)
                select(if (source == PaperCard.READING) PaperCard.CONTEXT else PaperCard.ANSWER)
        } finally { backProgress = 0f }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 350.dp || LocalDensity.current.fontScale > 1.22f
        val margin = when { compact -> 29.dp; maxWidth >= 500.dp -> 62.dp; else -> 40.dp }
        val inner = if (compact) 10.dp else 14.dp
        val gap = if (maxHeight < 225.dp) 4.dp else 10.dp
        val minimum = if (desk.quote == null) 144.dp else 190.dp
        val height = maxOf(maxHeight, minimum)
        val corners = RoundedCornerShape(if (compact) 15.dp else PaperRhythm.cardRadius)
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
        val home = desk.toolsHome
        val deck = Modifier.fillMaxWidth().onFocusChanged { field = it.hasFocus }.focusGroup()
            .verticalScroll(rememberScrollState(), enabled = maxHeight < minimum)
            .height(height).testTag("mean_deck").semantics {
                stateDescription = selected.label
                customActions = cards.filterNot { it == selected }.map { card ->
                    CustomAccessibilityAction(card.label) { select(card); true }
                }
            }
        panelState.SaveableStateProvider("pages") {
            // The pager can observe a new count before its previous key lambda is replaced.
            // Only the trailing reading slot varies. Both snapshots share the same slot identities.
            HorizontalPager(state = pager, modifier = deck, beyondViewportPageCount = 1, key = { PaperCard.withReading[it].name },
                contentPadding = PaddingValues(start = margin, end = margin, top = 3.dp, bottom = gap),
                pageSpacing = 8.dp, verticalAlignment = Alignment.CenterVertically) { index ->
                val card = PaperCard.withReading[index]
                if (card !in cards) return@HorizontalPager
                val front = pager.currentPage == index
                val active = pager.settledPage == index && !pager.isScrollInProgress && selected == card &&
                    desk.page == Page.WRITE && desk.height > 0f
                // Resolve the transform at draw time so a horizontal drag never remeasures the editor.
                val face = Modifier.fillMaxSize().zIndex(if (front) 1f else 0f).graphicsLayer {
                    val relative = cardDistance(index, pager.currentPage, pager.currentPageOffsetFraction) * if (rtl) -1f else 1f
                    val t = abs(relative)
                    val retreat = if (t == 0f) backProgress else 0f
                    val tilt = if (motion) minOf(8.5f, 52.dp.toPx() * 57.3f / size.height.coerceAtLeast(1f)) else 0f
                    rotationZ = relative * tilt
                    rotationY = if (motion) -relative * 9f else 0f
                    cameraDistance = 24f * density
                    scaleX = 1f - .095f * t - .035f * retreat
                    scaleY = 1f - .12f * t - .035f * retreat
                    translationX = -relative * (size.width * .048f + (if (compact) 15.dp else 11.dp).toPx()) +
                        retreat * 22.dp.toPx() * if (card == PaperCard.MODEL) -1f else 1f
                    translationY = 6.dp.toPx() * t
                    shadowElevation = (3f - 2f * t).dp.toPx()
                    shape = corners
                    clip = true
                }.background(colors.sheet).border(1.dp, colors.line, corners).testTag("mean_card_${card.code}")
                Box(face) {
                    val fill = Modifier.fillMaxSize().padding(horizontal = inner, vertical = 10.dp)
                    Box(if (front) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearAndSetSemantics { }) {
                        when (card) {
                            PaperCard.MODEL -> Column(fill.verticalScroll(rememberScrollState())) {
                                MeanModelPanel(desk.engine, Modifier.fillMaxWidth(), active = active, onManage = desk::openModelSettings)
                            }
                            PaperCard.ANSWER -> {
                                val state = rememberSaveableStateHolder()
                                val web = desk.options.webPanel && !desk.classicPanel && desk.quote == null && question.value.length <= 8000
                                val mode = if (home) "menu" else if (web) "web" else "answer"
                                state.SaveableStateProvider(mode) {
                                    when {
                                        home -> PaperDrawer(desk, fill, history)
                                        web && selected == card -> MobilePanel(desk, Modifier.fillMaxSize(), colors.dark, motion,
                                            pickImage = pickImage, insertLink = insertLink, onClassic = { desk.classicPanel = true })
                                        else -> AnswerPanel(desk, fill, question)
                                    }
                                }
                            }
                            PaperCard.CONTEXT -> ContextPanel(desk, fill)
                            PaperCard.READING -> ReadingCard(desk, fill, active, insertLink)
                        }
                    }
                    // Keep the real surface visible. The exposed edge selects it, never a child action.
                    if (!front) Box(Modifier.matchParentSize().drawWithContent {
                        drawContent()
                        val d = abs(cardDistance(index, pager.currentPage, pager.currentPageOffsetFraction))
                        drawRect(colors.ink, alpha = d * .045f)
                    }
                        .clickable(role = Role.Button, onClickLabel = card.label) { select(card) }
                        .semantics { contentDescription = card.label })
                }
            }
        }
    }
}

@Composable
private fun ReadingCard(desk: Desk, modifier: Modifier, active: Boolean, insertLink: () -> Unit) {
    val offline by desk.engine.offline.collectAsState()
    BoxWithConstraints(modifier) {
        val room = maxOf(maxHeight - 48.dp, 300.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Action("返回参考") { desk.show(2, .94f) }
            }
            AttachmentPanel(desk.files, desk.paper.id, desk.paper.replies, { desk.ask(it, chat = true) },
                { desk.insert(it) }, Modifier.height(room), !desk.options.quiet && !offline, onLink = insertLink,
                active = active, privateEdits = desk.paper.privateEdits, draft = desk.readingDraft,
                onStop = { desk.cancel(it) }, onAskChecked = { desk.ask(it, chat = true) != null },
                onInsertReply = { text, id -> desk.insert(text, id) })
        }
    }
}

@Composable
internal fun ModelSettings(desk: Desk) {
    val open = rememberEtaLauncher(desk)
    val offline by desk.engine.offline.collectAsState()
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = PaperRhythm.side, vertical = 8.dp)) {
        MeanModelPanel(desk.engine, Modifier.fillMaxWidth())
        if (!offline) {
            PaperLink("服务商与模型") { open(EtaSection.PROVIDER) }
            PaperLink("工具管理") { open(EtaSection.TOOLS) }
            NativeTasks(desk)
        }
        Spacer(Modifier.height(16.dp))
    }
}

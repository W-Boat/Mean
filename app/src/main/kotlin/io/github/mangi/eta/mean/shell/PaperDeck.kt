package io.github.mangi.eta.mean.shell

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.editor.inkPace
import io.github.mangi.eta.mean.engine.MeanModelPanel
import io.github.mangi.eta.mean.files.AttachmentPanel
import io.github.mangi.eta.mean.files.prefixSafely
import io.github.mangi.eta.mean.library.label
import io.github.mangi.eta.ui.IncomingShareRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun cardDistance(page: Int, current: Int, fraction: Float) = (page - current - fraction).coerceIn(-1f, 1f)

private val edgeCurve = CubicBezierEasing(.22f, .87f, .17f, 1f)
private val PaperCard.title get() = if (this == PaperCard.READING) "附件与讨论" else label

@Composable
private fun DeckSummary(desk: Desk, modifier: Modifier, motion: Boolean) {
    val colors = Ink.current
    val reply = desk.active
    val paper = desk.paper
    val summary = remember(reply, paper, desk.pending, desk.quote) {
        when {
            desk.pending != null -> desk.pending?.question.orEmpty().ifBlank { "…" }
            desk.quote != null -> desk.quote?.question.orEmpty().ifBlank { "提问" }
            reply != null && (reply.streaming || reply.waiting) -> reply.prompt().ifBlank { "…" }
            reply != null -> reply.preview.ifBlank { reply.text }.ifBlank { reply.error }.ifBlank { reply.prompt() }
            paper.text.isNotBlank() || paper.title.isNotBlank() -> paper.label()
            else -> "给月亮留扇窗"
        }.prefixSafely(32).replace('\n', ' ').ifBlank { "回答" }
    }
    val blink = if (motion && desk.foreground && desk.options.breathing) {
        rememberInfiniteTransition(label = "summary").animateFloat(1f, .32f,
            infiniteRepeatable(tween(825), RepeatMode.Reverse), label = "summaryCaret")
    } else null
    val shape = RoundedCornerShape(20.dp)
    Box(modifier.fillMaxWidth().padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 650.dp).fillMaxSize().padding(vertical = 5.dp)
            .dropShadow(shape, Shadow(radius = 26.dp, color = Color(0x0e102650), offset = DpOffset(0.dp, 2.dp)))
            .clip(shape).background(colors.paper).border(1.dp, colors.stroke, shape)
            .testTag("mean_summary").clickable(role = Role.Button, onClickLabel = "展开卡片") { desk.show(desk.pane, .56f) }
            .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.width(2.dp).height((desk.options.font * 1.08f).dp)
                .graphicsLayer { alpha = blink?.value ?: 1f }.background(colors.blue, CircleShape))
            Label(summary, Modifier.weight(1f), lines = 1)
            LeafIcon("up")
        }
    }
}

@Composable
internal fun Panel(desk: Desk, modifier: Modifier, panelState: SaveableStateHolder, question: MutableState<String>,
                   motion: Boolean, preview: Boolean, history: () -> Unit, headerDrag: Modifier = Modifier,
                   pickImage: () -> Unit, insertLink: () -> Unit) {
    if (preview) {
        if (desk.height > .18f || desk.height == 0f) return
        DeckSummary(desk, modifier, motion)
        return
    }
    val cards = desk.route.cards
    val selected = desk.route.current
    val pager = rememberPagerState(initialPage = cards.indexOf(selected)) { cards.size }
    val focus = LocalFocusManager.current
    val colors = Ink.current
    val pace = inkPace(desk.options.speed)
    val turn = if (motion) tween<Float>((428 * pace).roundToInt(), easing = edgeCurve) else snap<Float>()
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
                if (motion && !pager.isScrollInProgress) pager.animateScrollToPage(requested, animationSpec = turn)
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
        val narrow = maxWidth < 375.dp
        val wide = maxWidth >= 730.dp
        val density = LocalDensity.current
        val visible = LocalWindowInfo.current.containerSize.height - WindowInsets.ime.getBottom(density)
        val small = visible in 1 until with(density) { 520.dp.roundToPx() } || maxHeight < 212.dp
        val margin = when {
            narrow -> 28.dp
            wide -> maxOf(101.dp, (maxWidth - 675.dp) / 2)
            else -> 36.dp
        }
        val gap = when { narrow -> 9.dp; wide -> 14.dp; else -> 11.dp }
        val inner = when { narrow -> 13.dp; wide -> 24.dp; else -> 16.dp }
        val dock = if (small) 26.dp else 42.dp
        val minimum = if (desk.quote == null) 144.dp else 190.dp
        val available = (maxHeight - dock).coerceAtLeast(0.dp)
        val corners = RoundedCornerShape(if (wide) 26.dp else 23.dp)
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val step = (maxWidth - margin * 2 + gap).coerceAtLeast(1.dp)
        val threshold = (minOf(87.dp, maxWidth * .165f) / step).coerceIn(.01f, 1f)
        val fling = PagerDefaults.flingBehavior(state = pager, snapAnimationSpec = turn, snapPositionalThreshold = threshold)
        val deck = Modifier.fillMaxWidth().height(available).onFocusChanged { field = it.hasFocus }.focusGroup()
            .verticalScroll(rememberScrollState(), enabled = available < minimum)
            .height(maxOf(available, minimum)).testTag("mean_deck").semantics {
                stateDescription = selected.title
                customActions = cards.filterNot { it == selected }.map { card ->
                    CustomAccessibilityAction(card.title) { select(card); true }
                }
            }
        panelState.SaveableStateProvider("pages") {
            // The pager can observe a new count before its previous key lambda is replaced.
            // Only the trailing reading slot varies. Both snapshots share the same slot identities.
            HorizontalPager(state = pager, modifier = deck, beyondViewportPageCount = 1, key = { PaperCard.withReading[it].name },
                contentPadding = PaddingValues(horizontal = margin), flingBehavior = fling,
                pageSpacing = gap, verticalAlignment = Alignment.CenterVertically) { index ->
                val card = PaperCard.withReading[index]
                if (card !in cards) return@HorizontalPager
                val front = pager.currentPage == index
                val active = pager.settledPage == index && !pager.isScrollInProgress && selected == card &&
                    desk.page == Page.WRITE && desk.height > 0f
                // Resolve the transform at draw time so a horizontal drag never remeasures the editor.
                val face = Modifier.fillMaxSize().zIndex(if (front) 1f else 0f).graphicsLayer {
                    val depth = abs(cardDistance(index, pager.currentPage, pager.currentPageOffsetFraction))
                    val retreat = if (front) backProgress else 0f
                    transformOrigin = TransformOrigin(.5f, 0f)
                    scaleX = 1f - .032f * depth - .035f * retreat
                    scaleY = scaleX
                    alpha = 1f - .33f * depth
                    translationX = retreat * 22.dp.toPx() * if ((card == PaperCard.MODEL) xor rtl) -1f else 1f
                    translationY = 10.dp.toPx() * depth
                }.dropShadow(corners, Shadow(radius = 38.dp, spread = (-16).dp, color = Color(0x22102650), offset = DpOffset(0.dp, 16.dp)))
                    .dropShadow(corners, Shadow(radius = 8.dp, color = Color(0x08162b5c), offset = DpOffset(0.dp, 3.dp)))
                    .clip(corners).background(if (front) colors.paper else colors.paper.mixInk(colors.ink, .02f))
                    .border(1.dp, colors.stroke, corners).testTag("mean_card_${card.code}")
                Box(face) {
                    var addCommand by rememberSaveable(desk.paper.id) { mutableIntStateOf(0) }
                    val body = if (front) Modifier.fillMaxSize() else Modifier.fillMaxSize()
                        .graphicsLayer { alpha = .83f }.clearAndSetSemantics { }
                    Column(body) {
                        CardHeader(desk, card, if (front) headerDrag else Modifier, small, narrow, wide, history) { addCommand++ }
                        val viewport = Modifier.weight(1f).fillMaxWidth()
                        val fill = viewport.padding(start = inner, end = inner, top = if (wide && !small) 6.dp else 4.dp,
                            bottom = when { small -> 8.dp; narrow -> 10.dp; wide -> 20.dp; else -> 16.dp })
                        CompositionLocalProvider(LocalLeafFlow provides true) {
                            when (card) {
                                PaperCard.MODEL -> Column(fill.verticalScroll(rememberScrollState())) {
                                    MeanModelPanel(desk.engine, Modifier.fillMaxWidth(), active = active,
                                        onManage = desk::openModelSettings, desk = desk)
                                }
                                PaperCard.ANSWER -> {
                                    val state = rememberSaveableStateHolder()
                                    val web = selected == card && desk.options.webPanel && !desk.classicPanel &&
                                        desk.quote == null && question.value.length <= 8000
                                    state.SaveableStateProvider(if (web) "web" else "answer") {
                                        if (web) MobilePanel(desk, viewport, colors.dark, motion, pickImage = pickImage,
                                            insertLink = insertLink, onClassic = { desk.classicPanel = true })
                                        else AnswerPanel(desk, fill, question)
                                    }
                                }
                                PaperCard.CONTEXT -> ContextPanel(desk, fill)
                                PaperCard.READING -> ReadingCard(desk, fill, active, insertLink, addCommand) { addCommand = 0 }
                            }
                        }
                    }
                    // Keep the real surface visible. The exposed edge selects it, never a child action.
                    if (!front) Box(Modifier.matchParentSize()
                        .clickable(role = Role.Button, onClickLabel = card.title) { select(card) }
                        .semantics { contentDescription = card.title })
                }
            }
        }
        DeckDots(cards, selected, motion, Modifier.align(Alignment.BottomCenter).height(dock), ::select)
    }
}

@Composable
private fun CardHeader(desk: Desk, card: PaperCard, drag: Modifier, small: Boolean, narrow: Boolean,
                       wide: Boolean, history: () -> Unit, addFile: () -> Unit) {
    val title = if (card == PaperCard.ANSWER && (desk.quote != null || desk.questionParent != null || desk.draft != null)) {
        "提问"
    } else card.title
    val size = when { narrow -> 15.7f; wide -> 17.6f; else -> 16.5f }
    val height = when { small -> 48.dp; wide -> 68.dp; else -> 54.dp }
    Row(Modifier.fillMaxWidth().heightIn(min = height).then(drag).padding(
        start = if (wide) 24.dp else 17.dp, end = if (wide) 13.dp else 7.dp,
        top = when { small -> 0.dp; wide -> 7.dp; else -> 4.dp }),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        BasicText(title, Modifier.weight(1f).semantics { heading() },
            style = TextStyle(color = Ink.current.ink, fontSize = size.sp, fontWeight = FontWeight(610),
                letterSpacing = (size * .016f).sp, lineHeight = (size * 1.35f).sp),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        when (card) {
            PaperCard.MODEL -> HeaderButton("添加模型", "add") {
                desk.addModelRequested = true
                desk.openModelSettings()
            }
            PaperCard.ANSWER -> {
                HeaderButton("文稿", "book", click = history)
                HeaderButton("附件与讨论", "pin") { desk.show(3, desk.height) }
                HeaderButton("我的伙伴", "moon") { desk.openCompanion() }
                HeaderButton("工具与设置", "etc", Modifier.testTag("mean_menu")) { desk.openUtilities() }
            }
            PaperCard.CONTEXT -> HeaderButton("本轮摘要", "line") { desk.openSummary() }
            PaperCard.READING -> HeaderButton("添加附件", "add", click = addFile)
        }
    }
}

@Composable
private fun HeaderButton(label: String, icon: String, modifier: Modifier = Modifier, click: () -> Unit) {
    Box(modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        LeafIcon(icon, color = Ink.current.muted, size = 19.dp)
    }
}

@Composable
private fun DeckDots(cards: List<PaperCard>, selected: PaperCard, motion: Boolean, modifier: Modifier,
                     select: (PaperCard) -> Unit) {
    val ink = Ink.current.ink
    Row(modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        for (card in cards) key(card.name) {
            val current = selected == card
            val length by animateFloatAsState(if (current) 17f else 5f,
                if (motion) tween(280, easing = edgeCurve) else snap(), label = "cardDotWidth")
            val opacity by animateFloatAsState(if (current) .69f else .23f,
                if (motion) tween(220) else snap(), label = "cardDotOpacity")
            Box(Modifier.width(29.dp).fillMaxHeight().testTag("mean_dot_${card.code}")
                .selectable(current, role = Role.Tab) { if (!current) select(card) }
                .semantics { contentDescription = "切到${card.title}卡" }.drawBehind {
                    val width = length.dp.toPx()
                    val radius = 2.5.dp.toPx()
                    drawRoundRect(ink, Offset(center.x - width / 2f, center.y - radius), Size(width, radius * 2),
                        cornerRadius = CornerRadius(radius), alpha = opacity)
                })
        }
    }
}

@Composable
private fun ReadingCard(desk: Desk, modifier: Modifier, active: Boolean, insertLink: () -> Unit,
                        addCommand: Int, consumed: () -> Unit) {
    val offline by desk.engine.offline.collectAsState()
    BoxWithConstraints(modifier) {
        val room = maxOf(maxHeight, 300.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = maxHeight < room)) {
            AttachmentPanel(desk.files, desk.paper.id, desk.paper.replies, { desk.ask(it, chat = true) },
                { desk.insert(it) }, Modifier.height(room), !desk.options.quiet && !offline, onLink = insertLink,
                active = active, privateEdits = desk.paper.privateEdits, draft = desk.readingDraft,
                onAttach = { source, uris, newPaper ->
                    val command = desk.sheetCommand
                    fun stillHere() = desk.ready && desk.foreground && desk.page == Page.WRITE && desk.paper.id == source &&
                        desk.route.current == PaperCard.READING && desk.height > 0f && desk.sheetCommand == command && desk.incoming == null
                    if (!stillHere()) false else {
                        val share = IncomingShareRequest(uris = uris.map { it.toString() })
                        // Only signal completion from the journal. A delayed save or retry cannot perform navigation.
                        val saved = !newPaper || withTimeoutOrNull(10_000L) {
                            val done = CompletableDeferred<Paper>()
                            desk.leave { done.complete(desk.paper) }
                            done.await() == desk.paper
                        } == true
                        if (!saved || !stillHere()) false else {
                            if (newPaper) desk.switch(Paper())
                            desk.attach(share)
                            true
                        }
                    }
                },
                onStop = { desk.cancel(it) }, onAskChecked = { desk.ask(it, chat = true) != null },
                onInsertReply = { text, id -> desk.insert(text, id) }, addCommand = addCommand, consumed = consumed)
        }
    }
}

@Composable
internal fun ModelSettings(desk: Desk) {
    val open = rememberEtaLauncher(desk)
    val offline by desk.engine.offline.collectAsState()
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = PaperRhythm.side, vertical = 8.dp)) {
        MeanModelPanel(desk.engine, Modifier.fillMaxWidth(), desk = desk)
        if (!offline) {
            PaperLink("服务商与模型") { open(EtaSection.PROVIDER) }
            PaperLink("工具管理") { open(EtaSection.TOOLS) }
        }
        NativeTasks(desk)
        Spacer(Modifier.height(16.dp))
    }
}

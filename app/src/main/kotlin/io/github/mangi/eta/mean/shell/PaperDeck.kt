package io.github.mangi.eta.mean.shell

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.mangi.eta.mean.engine.MeanModelPanel
import io.github.mangi.eta.mean.files.AttachmentPanel
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The attachment detail has its own back step, but always occupies the reference card. */
internal fun cardIndex(pane: Int) = pane.coerceIn(0, 2)
internal fun landingPane(index: Int, requested: Int) = if (index == 2 && requested == 3) 3 else index
internal fun cardDistance(page: Int, current: Int, fraction: Float) = (page - current - fraction).coerceIn(-1f, 1f)

@Composable
internal fun Panel(desk: Desk, modifier: Modifier, panelState: SaveableStateHolder, question: MutableState<String>,
                   motion: Boolean, preview: Boolean, history: () -> Unit, insertLink: () -> Unit) {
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
            desk.show(desk.pane, .56f); desk.editor.hideKeyboard()
        }.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
            Label(summary, color = Ink.current.accent, size = 14, lines = 1)
        }
        return
    }
    val pager = rememberPagerState(initialPage = cardIndex(desk.pane)) { 3 }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val colors = Ink.current
    val pageNames = remember { listOf("模型", "提问与回答", "参考与共读") }
    // Keep a route change separate from a gesture. Do not let the old settled page undo a command.
    val command = desk.sheetCommand
    LaunchedEffect(pager, command) {
        val requested = cardIndex(desk.pane)
        if (requested != pager.currentPage || pager.isScrollInProgress) {
            if (motion && !pager.isScrollInProgress) pager.animateScrollToPage(requested,
                animationSpec = spring(dampingRatio = .94f, stiffness = 430f))
            else pager.scrollToPage(requested)
        }
    }
    LaunchedEffect(pager) {
        var seen: Int? = null
        snapshotFlow { pager.isScrollInProgress to pager.settledPage }.collect { (moving, page) ->
            if (moving) seen = desk.sheetCommand
            else if (seen == desk.sheetCommand && desk.height > 0f) {
                if (cardIndex(desk.pane) != page) focus.clearFocus()
                desk.pane = landingPane(page, desk.pane)
                seen = null
            }
        }
    }
    fun select(index: Int) {
        if (index == pager.currentPage || index !in 0..2) return
        focus.clearFocus()
        scope.launch {
            if (motion) pager.animateScrollToPage(index, animationSpec = spring(dampingRatio = .94f, stiffness = 430f))
            else { pager.scrollToPage(index); desk.pane = index }
        }
    }
    BackHandler(desk.page == Page.WRITE && desk.height > 0f && desk.pane != 1) {
        if (desk.pane == 3) desk.show(2, .94f) else select(1)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 350.dp || LocalDensity.current.fontScale > 1.22f
        val margin = when { compact -> 23.dp; maxWidth >= 500.dp -> 54.dp; else -> 37.dp }
        val inner = if (compact) 10.dp else 14.dp
        val gap = if (maxHeight < 225.dp) 4.dp else 10.dp
        val minimum = if (desk.quote == null) 144.dp else 190.dp
        val height = maxOf(maxHeight, minimum)
        val corners = RoundedCornerShape(if (compact) 19.dp else 23.dp)
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
        val home = desk.toolsHome && desk.quote == null
        val deck = Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), enabled = maxHeight < minimum)
            .height(height).testTag("mean_deck").semantics {
                stateDescription = pageNames[cardIndex(desk.pane)]
                customActions = pageNames.mapIndexedNotNull { i, name ->
                    if (i == cardIndex(desk.pane)) null else CustomAccessibilityAction(name) { select(i); true }
                }
            }
        panelState.SaveableStateProvider("pages") {
            HorizontalPager(state = pager, modifier = deck, beyondViewportPageCount = 1,
                contentPadding = PaddingValues(start = margin, end = margin, top = 3.dp, bottom = gap),
                pageSpacing = 8.dp, verticalAlignment = Alignment.CenterVertically) { index ->
                val front = pager.currentPage == index
                val active = pager.settledPage == index && !pager.isScrollInProgress && cardIndex(desk.pane) == index &&
                    desk.page == Page.WRITE && desk.height > 0f
                // Resolve the transform at draw time so a horizontal drag never remeasures the editor.
                val face = Modifier.fillMaxSize().zIndex(if (front) 1f else 0f).graphicsLayer {
                    val relative = cardDistance(index, pager.currentPage, pager.currentPageOffsetFraction) * if (rtl) -1f else 1f
                    val t = abs(relative)
                    val tilt = if (motion) minOf(8.5f, 52.dp.toPx() * 57.3f / size.height.coerceAtLeast(1f)) else 0f
                    rotationZ = relative * tilt
                    rotationY = if (motion) -relative * 9f else 0f
                    cameraDistance = 24f * density
                    scaleX = 1f - .095f * t
                    scaleY = 1f - .12f * t
                    translationX = -relative * (size.width * .048f + (if (compact) 15.dp else 11.dp).toPx())
                    translationY = 6.dp.toPx() * t
                    shadowElevation = (6f - 4f * t).dp.toPx()
                    shape = corners
                    clip = true
                }.background(colors.sheet).border(1.dp, colors.line, corners).testTag("mean_card_$index")
                Box(face) {
                    val fill = Modifier.fillMaxSize().padding(horizontal = inner, vertical = 10.dp)
                    Box(if (front) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearAndSetSemantics { }) {
                        when (index) {
                            0 -> Column(fill.verticalScroll(rememberScrollState())) {
                                MeanModelPanel(desk.engine, Modifier.fillMaxWidth(), active = active, onManage = desk::openModelSettings)
                            }
                            1 -> if (home) PaperDrawer(desk, fill, question, history) else AnswerPanel(desk, fill, question)
                            else -> if (desk.pane == 3) ReadingCard(desk, fill, active, insertLink)
                                else ContextPanel(desk, fill)
                        }
                    }
                    // Fade to a card back at the outer edge. This avoids a sliver of cut-off text
                    // and keeps every field in composition when reversing direction mid-swipe.
                    if (!front) Box(Modifier.matchParentSize().drawWithContent {
                        drawContent()
                        val d = abs(cardDistance(index, pager.currentPage, pager.currentPageOffsetFraction))
                        val cover = ((d - .55f) / .37f).coerceIn(0f, 1f)
                        drawRect(colors.ink.copy(alpha = .105f).compositeOver(colors.sheet), alpha = cover)
                        val inset = 6.dp.toPx()
                        drawRoundRect(colors.ink, Offset(inset, inset),
                            Size((size.width - 2 * inset).coerceAtLeast(0f), (size.height - 2 * inset).coerceAtLeast(0f)),
                            CornerRadius(17.dp.toPx()), style = Stroke(1.dp.toPx()), alpha = cover * .14f)
                    }
                        .clickable(role = Role.Button, onClickLabel = pageNames[index]) { select(index) }
                        .semantics { contentDescription = pageNames[index] })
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
                Spacer(Modifier.weight(1f))
                desk.paper.replies.lastOrNull { it.chat && it.streaming }?.let { running ->
                    Action("停止回答", chosen = true) { desk.cancel(running.id) }
                }
            }
            AttachmentPanel(desk.files, desk.paper.id, desk.paper.replies, { desk.ask(it, chat = true) },
                { desk.insert(it) }, Modifier.height(room), !desk.options.quiet && !offline, onLink = insertLink,
                active = active, privateEdits = desk.paper.privateEdits, draft = desk.readingDraft)
        }
    }
}

@Composable
internal fun ModelSettings(desk: Desk) {
    val open = rememberEtaLauncher(desk)
    val offline by desk.engine.offline.collectAsState()
    val colors = Ink.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).background(colors.sheet).padding(16.dp)) {
            MeanModelPanel(desk.engine, Modifier.fillMaxWidth())
        }
        if (!offline) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).background(colors.sheet).padding(16.dp)) {
            PaperLink("服务商与模型") { open(EtaSection.PROVIDER) }
            PaperLink("工具管理") { open(EtaSection.TOOLS) }
            NativeTasks(desk)
        }
        Spacer(Modifier.height(16.dp))
    }
}

package io.github.mangi.eta.mean.editor

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafIcon
import kotlinx.coroutines.delay
import kotlin.math.abs

/** The view owns the IME connection. No document, Editable or View is retained here. */
internal class ShortcutDock {
    var owner by mutableStateOf<String?>(null)
    var page by mutableStateOf(ToolPage.PAPER)
    var returning by mutableStateOf(false)
    var sawHidden by mutableStateOf(false)
    var extent by mutableFloatStateOf(0f)
    var pulled by mutableFloatStateOf(0f)
    var dragging by mutableStateOf(false)
    var lastKeyboard = 0f
    var openedFromMenu = false
        private set
    private var lastPage = ToolPage.PAPER
    private var document: String? = null
    private var hadSelection = false

    fun choose(next: ToolPage) {
        if (next != ToolPage.SELECTION) lastPage = next
        page = next
    }

    fun selectionChanged(selected: Boolean) {
        if (selected && !hadSelection) page = ToolPage.SELECTION
        if (!selected && page == ToolPage.SELECTION) page = lastPage
        hadSelection = selected
    }

    fun open(id: String, keyboard: Float, usable: Float, selection: Boolean, fromMenu: Boolean = false) {
        extent = when {
            keyboard >= 132f -> keyboard
            lastKeyboard >= 132f -> lastKeyboard
            else -> 336f
        }.coerceAtMost((usable + keyboard - 144f).coerceAtLeast(0f))
        if (document != id) lastPage = ToolPage.PAPER
        document = id
        hadSelection = selection
        openedFromMenu = fromMenu
        page = if (selection) ToolPage.SELECTION else lastPage
        returning = false
        sawHidden = keyboard <= 0f
        dragging = false
        pulled = 0f
        owner = id
    }

    fun dismiss() {
        owner = null
        openedFromMenu = false
        returning = false
        sawHidden = false
        dragging = false
        pulled = 0f
    }
}

/** Explicit menu entry can be used without a visible strip, including on an empty sheet. */
internal fun EditorController.openToolbox(id: String): Boolean = showToolbox(id, fromMenu = true)

private fun EditorController.showToolbox(id: String, fromMenu: Boolean): Boolean {
    val view = target?.takeIf { it.idOfPaper == id && it.isAttachedToWindow && !it.busy } ?: return false
    val insets = view.rootWindowInsets
    val bars = insets?.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
    val ime = android.view.WindowInsets.Type.ime()
    val density = view.resources.displayMetrics.density
    val keyboard = ((insets?.getInsets(ime)?.bottom ?: 0) - (bars?.bottom ?: 0)).coerceAtLeast(0) / density
    val usable = (view.rootView.height - (bars?.top ?: 0) - (bars?.bottom ?: 0)) / density - keyboard
    if (usable + keyboard < 240f) return false
    tools.open(id, keyboard, usable, selectionOwner == id, fromMenu)
    tools.sawHidden = insets?.isVisible(ime) != true && keyboard == 0f
    hideImeOnly()
    return true
}

@Composable
private fun keyboardDp(): Float {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density)
    val bars = WindowInsets.navigationBars.getBottom(density)
    return with(density) { (keyboard - bars).coerceAtLeast(0).toDp().value }
}

/** The host already consumed safeDrawing. No empty strip remains when the IME closes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun editorToolbarHeight(controller: EditorController, id: String, usable: Dp, enabled: Boolean): Dp {
    val tools = controller.tools
    val owned = tools.owner == id
    val keyboard = keyboardDp()
    val visible = WindowInsets.isImeVisible
    val configuration = LocalConfiguration.current
    val hardware = controller.keyboardOwner == id || configuration.keyboard == android.content.res.Configuration.KEYBOARD_QWERTY
    val writing = controller.writingOwner == id
    val selection = controller.selectionOwner == id
    val returning = tools.returning
    val reduced = controller.target?.motion == false
    val activeHeight = if (owned) (tools.extent - tools.pulled).coerceAtLeast(0f) else 0f
    val limit = (usable.value + keyboard - 144f).coerceAtLeast(0f)
    LaunchedEffect(owned, limit) {
        if (owned && keyboard == 0f && tools.extent > limit) tools.extent = limit
    }
    val immediate = reduced || tools.dragging || keyboard > 0f || returning
    val animation by animateFloatAsState(activeHeight,
        if (immediate) snap() else tween(180), label = "toolHeight")
    LaunchedEffect(tools, keyboard, visible, owned, enabled, id) {
        when {
            tools.owner != null && tools.owner != id -> tools.dismiss()
            owned && !visible && keyboard == 0f -> tools.sawHidden = true
            owned && visible && tools.sawHidden -> tools.returning = true
            !owned && visible && keyboard >= 132f -> {
                // Do not memorize a partial height while the IME is following a finger.
                delay(180)
                tools.lastKeyboard = keyboard
            }
        }
    }
    LaunchedEffect(tools, owned, returning, visible, keyboard) {
        if (!owned || !returning) return@LaunchedEffect
        // A changed or floating keyboard may never report the previous height.
        if (!visible || keyboard + 1f < tools.extent) delay(if (visible && keyboard > 0f) 160L else 720L)
        if (tools.returning && tools.owner == id) tools.dismiss()
    }
    if (!owned && !enabled && !selection) return 0.dp
    if (!showShortcutStrip(writing, visible || keyboard > 0f, hardware, selection, owned)) return 0.dp
    return shortcutHeight(usable.value, keyboard, if (immediate) activeHeight else animation).dp
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Modifier.keyboardGestures(controller: EditorController, enabled: Boolean): Modifier {
    if (!enabled) return this
    val tools = controller.tools
    val density = LocalDensity.current
    val keyboard by rememberUpdatedState(WindowInsets.isImeVisible)
    if (controller.toolsVisible) {
        val drag = rememberDraggableState { delta ->
            tools.pulled = (tools.pulled + delta / density.density).coerceIn(0f, tools.extent)
        }
        return draggable(drag, Orientation.Vertical, onDragStarted = { tools.dragging = true }, onDragStopped = { velocity ->
            val close = tools.pulled > tools.extent * .42f || tools.pulled > 16f && velocity > 680f * density.density
            tools.dragging = false
            if (close) tools.dismiss() else tools.pulled = 0f
        })
    }
    val scroll = rememberScrollableState { 0f }
    // Android supplies the IME animation controller through imeNestedScroll. This observer does
    // not consume the horizontal strip or a key tap. Restore focus for the very first upward drag.
    return pointerInput(controller) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val wasVisible = keyboard
            var horizontal = false
            var vertical = false
            var distance = 0f
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val p = e.changes.firstOrNull { it.id == first.id } ?: break
                val offset = p.position - first.position
                if (!vertical && !horizontal && offset.getDistance() > viewConfiguration.touchSlop) {
                    horizontal = abs(offset.x) >= abs(offset.y)
                    vertical = !horizontal
                    if (vertical && offset.y < 0 && !wasVisible) controller.target?.requestFocus()
                }
                if (vertical) distance += p.position.y - p.previousPosition.y
                if (!p.pressed) {
                    // Also works for floating keyboards and IMEs without interactive insets.
                    if (vertical && !horizontal && !controller.toolsVisible) {
                        if (!wasVisible && !keyboard && distance < -36.dp.toPx()) controller.focus()
                        if (wasVisible && keyboard && distance > 48.dp.toPx()) controller.hideKeyboard()
                    }
                    break
                }
            }
        }
    }.imeNestedScroll().scrollable(scroll, Orientation.Vertical)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorShortcuts(
    controller: EditorController,
    style: PaperStyle,
    paper: Paper,
    dragKeyboard: Boolean = true,
    onSettings: ((String) -> Unit)? = null,
) {
    val selected = controller.selectionOwner == paper.id
    if (style.hideShortcuts || !style.shortcuts && !selected && controller.tools.owner != paper.id) return
    val app = LocalContext.current.applicationContext
    LaunchedEffect(app) { ShortcutStore.open { MeanVault(app) } }
    val loaded by ShortcutStore.state.collectAsState()
    val config = loaded ?: remember { ShortcutConfig() }
    val privateInput = style.privateTyping || controller.promptActive || controller.busy
    val context = when {
        privateInput || !config.recommend -> WritingContext.TEXT
        selected -> WritingContext.SELECTION
        else -> WritingContext.at(paper.text, Caret(paper.selection))
    }
    val suggested = remember(config, context, privateInput) { config.suggestions(context, privateInput) }
    val tools = controller.tools
    val opened = tools.owner == paper.id
    var hint by remember(paper.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(hint) { if (hint != null) { delay(1500); hint = null } }
    LaunchedEffect(tools, opened, selected) { if (opened) tools.selectionChanged(selected) }
    DisposableEffect(controller, paper.id) {
        onDispose { if (controller.tools.owner == paper.id) controller.dismissTools() }
    }
    fun toggle() {
        if (controller.busy) { hint = "请先完成组词"; return }
        if (opened) controller.focus()
        else if (!controller.showToolbox(paper.id, fromMenu = false)) hint = "请先展开书写区域"
    }
    fun dispatch(key: Shortcut) {
        val input = controller.target?.takeIf { it.idOfPaper == paper.id } ?: return
        if (input.busy) { hint = "请先完成组词"; return }
        val route = key.tool
        if (route == Tool.ATTACHMENTS || route == Tool.LIBRARY || route == Tool.VOICE) {
            if (onSettings == null) { hint = "请回到正文使用"; return }
            controller.hideKeyboard()
            onSettings(route.name)
            return
        }
        if (key.tool in listOf(Tool.IMAGE, Tool.LINK, Tool.CHAT, Tool.WRITE, Tool.TASKS, Tool.WAKE)) controller.dismissTools()
        input.useShortcut(key)
    }
    fun ask(action: String) {
        val input = controller.target?.takeIf { it.idOfPaper == paper.id && it.selectionStart != it.selectionEnd } ?: return
        if (input.busy) { hint = "请先完成组词"; return }
        controller.dismissTools()
        input.command(action)
    }
    // MeanRoot owns its own BackHandler while standalone editors provide the fallback here.
    if (controller.target?.style?.hideShortcuts != true) {
        BackHandler(enabled = opened) { controller.dismissTools() }
    }
    Column(Modifier.fillMaxWidth().background(Color(style.background))) {
        Box(Modifier.fillMaxWidth().keyboardGestures(controller, dragKeyboard).semantics {
            customActions = listOf(
                CustomAccessibilityAction("展开键盘") { controller.focus(); true },
                CustomAccessibilityAction("收起键盘和工具") { controller.hideKeyboard(); true },
            )
        }) {
            key(paper.id) {
                ShortcutStrip(style, config, suggested, selected && !opened, opened,
                    onKey = { dispatch(it.key) }, onAsk = ::ask, toggle = ::toggle, hint = { hint = it },
                    onDelete = { controller.target?.takeIf { it.idOfPaper == paper.id && !it.busy }?.deleteBackward() })
            }
            hint?.let {
                Box(Modifier.fillMaxWidth().height(48.dp).background(Color(style.background))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                        onClickLabel = "关闭提示") { hint = null }, contentAlignment = Alignment.Center) {
                    BasicText(it, Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        style = TextStyle(fontSize = 14.sp, color = Color(style.ink)), maxLines = 1)
                }
            }
        }
        if (opened) {
            // Reveal the fixed keyboard-sized grid behind the IME instead of recomputing the
            // number of grid rows on every frame of its animation.
            val extent = tools.extent.dp
            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().wrapContentHeight(Alignment.Top, unbounded = true)) {
                Box(Modifier.fillMaxWidth().height(extent)) {
                    ShortcutPanel(style, tools, selected, config, controller, onSettings, ::dispatch, ::ask) { hint = it }
                }
            }
        }
    }
}

/** Same row, sizing, ordering and scroll behavior for settings and actual input. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ShortcutStrip(
    style: PaperStyle, config: ShortcutConfig, suggested: List<Tool>, selection: Boolean, opened: Boolean,
    onKey: (StripSlot) -> Unit, onAsk: (String) -> Unit, toggle: () -> Unit, hint: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var held by remember { mutableStateOf<List<Tool>?>(null) }
    val latest by rememberUpdatedState(suggested)
    val entrance = remember { Animatable(if (style.reduceMotion) 1f else 0f) }
    LaunchedEffect(style.reduceMotion) {
        if (style.reduceMotion) entrance.snapTo(1f)
        else entrance.animateTo(1f, tween(210, easing = CubicBezierEasing(.22f, .87f, .17f, 1f)))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp).background(Color(style.background)).testTag("mean_shortcuts")
        .padding(horizontal = 6.dp).graphicsLayer { alpha = entrance.value }
        .pointerInput(Unit) {
            try {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    held = latest
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                    held = null
                }
            } finally { held = null }
        }) {
        val density = LocalDensity.current
        val slots = (maxWidth.value / 48f).toInt().coerceIn(2, 12)
        val slotWidth = 48.dp
        val stable = held ?: suggested
        val layout = remember(config.pinned, stable, slots) { shortcutStrip(config, stable, slots) }
        val menuLabel = when { opened -> "返回键盘"; selection -> "格式与段落"; else -> "更多工具" }
        val scroll = rememberLazyListState()
        val selectedScroll = rememberLazyListState()
        val selectionWidth = maxOf((32 * density.fontScale + 10).dp, 48.dp)
        val muted = Ink.current.muted
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (selection) {
                LazyRow(Modifier.weight(1f).testTag("mean_shortcut_selection"), state = selectedScroll,
                    flingBehavior = rememberSnapFlingBehavior(selectedScroll, SnapPosition.Start)) {
                    itemsIndexed(selectionActions, key = { _, name -> name }) { _, name ->
                        ToolButton(name, style, Modifier.width(selectionWidth).height(48.dp),
                            onHint = hint, action = { onAsk(name) }) { tint ->
                            BasicText(name, style = TextStyle(fontSize = 16.sp, color = tint, fontWeight = FontWeight.Medium), maxLines = 1)
                        }
                    }
                }
            } else {
                layout.leading.forEach { slot -> StripKey(slot, style, slotWidth, onKey, hint, fixed = true) }
                LazyRow(Modifier.weight(1f).testTag("mean_shortcut_rail"), state = scroll,
                    flingBehavior = rememberSnapFlingBehavior(scroll, SnapPosition.Start), verticalAlignment = Alignment.CenterVertically) {
                    itemsIndexed(layout.scrolling, key = { _, item -> item.pinnedIndex?.let { "p$it" } ?: item.key.symbol }) { _, item ->
                        StripKey(item, style, slotWidth, onKey, hint)
                    }
                    item(key = "delete") {
                        ToolButton("退格", style, Modifier.size(48.dp), onHint = hint, action = onDelete) { tint ->
                            BasicText("⌫", style = TextStyle(fontSize = 18.sp, color = tint))
                        }
                    }
                }
                layout.trailing.forEach { slot -> StripKey(slot, style, slotWidth, onKey, hint, fixed = true) }
            }
            ToolButton(menuLabel, style, Modifier.size(48.dp).testTag("mean_shortcut_toggle"),
                onHint = hint, action = toggle) { LeafIcon(if (opened) "tool" else "more", color = muted, size = 20.dp) }
        }
    }
}

@Composable
private fun StripKey(slot: StripSlot, style: PaperStyle, width: Dp, use: (StripSlot) -> Unit, hint: (String) -> Unit,
                     fixed: Boolean = false) {
    val key = slot.key
    val icon = key.tool?.iconName
    val muted = Ink.current.muted
    ToolButton(if (slot.recommended) "常用推荐，${key.title}" else key.title, style,
        Modifier.widthIn(min = width).height(48.dp).testTag("mean_key_${key.tool?.name ?: slot.pinnedIndex}"),
        active = slot.recommended,
        onHint = hint, action = { use(slot) }) { tint ->
        if (icon != null) LeafIcon(icon, color = if (fixed) muted else tint, size = 20.dp)
        else BasicText(key.keyLabel, Modifier.padding(horizontal = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontSize = 16.sp, color = tint, fontWeight = FontWeight.Medium))
    }
}

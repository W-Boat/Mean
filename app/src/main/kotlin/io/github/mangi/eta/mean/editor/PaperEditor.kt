package io.github.mangi.eta.mean.editor

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.files.AttachmentStore

internal class EditorController {
    internal var target: PaperInput? = null
    internal var selectionOwner by mutableStateOf<String?>(null)
    fun focus() {
        val v = target ?: return
        v.requestFocus()
        v.post {
            if (v === target && v.hasFocus() && v.isAttachedToWindow) {
                v.context.getSystemService(InputMethodManager::class.java)?.showSoftInput(v, 0)
            }
        }
    }
    fun hideKeyboard() {
        val v = target ?: return
        v.context.getSystemService(Context.INPUT_METHOD_SERVICE).let {
            (it as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
        }
    }
    fun undo() { target?.playHistory(false) }
    fun redo() { target?.playHistory(true) }
    fun select(start: Int, end: Int = start) { target?.place(Caret(start, end)) }
    fun scrollTo(offset: Int) { target?.reveal(offset) }
    fun insert(value: String) { target?.put(value) }
    fun dissolveSymbol(start: Int, end: Int) { target?.dissolveSymbol(start, end) }
    fun consumeSymbol(start: Int, symbol: String) = dissolveSymbol(start, start + symbol.length)
    fun depart(id: String, effect: Departure) { target?.replies?.prepare(id, effect) }
}

/** Separate display lists keep a pulsing caret from recording the document again every frame. */
internal class PaperSurface(context: Context) : FrameLayout(context) {
    val input = PaperInput(context)

    init {
        addView(input, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(input.createInkLayer(), LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    }
}

@Composable
internal fun PaperEditor(
    paper: Paper,
    onEdit: (EditorEdit) -> Unit,
    onReply: (Reply, ReplyGesture) -> Unit,
    onAsk: (String, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    style: PaperStyle = PaperStyle(),
    autoFocus: Boolean = true,
    onSelection: (Int, Int) -> Unit = { _, _ -> },
    controller: EditorController = remember { EditorController() },
    attachments: AttachmentStore? = null,
    onPickImage: () -> Unit = {},
    onInsertLink: () -> Unit = {},
    onChat: () -> Unit = {},
    onWrite: () -> Unit = {},
    onTasks: () -> Unit = {},
    quotedRange: IntRange? = null,
) {
    // Distinct documents never share the Editable, IME state, undo history or delayed callbacks.
    key(paper.id, controller) {
        val tracking = if (style.shortcuts && !style.privateTyping) {
            val settings = ShortcutStore.state.collectAsState()
            remember(settings) { derivedStateOf { settings.value?.recommend == true } }.value
        } else false
        DisposableEffect(controller) {
            val attachedId = paper.id
            onDispose {
                if (controller.target?.idOfPaper == attachedId) controller.target = null
                if (controller.selectionOwner == attachedId) controller.selectionOwner = null
            }
        }
        Column(modifier.background(Color(style.background))) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("mean_editor"),
                factory = { context ->
                    PaperSurface(context).also { surface ->
                        val view = surface.input
                        controller.target = view
                        if (autoFocus) view.post { if (controller.target === view) controller.focus() }
                    }
                },
                update = { surface ->
                    val view = surface.input
                    view.editListener = onEdit
                    view.replyListener = onReply
                    view.askListener = onAsk
                    view.pickImage = onPickImage
                    view.insertLink = onInsertLink
                    view.openChat = onChat
                    view.openWrite = onWrite
                    view.openTasks = onTasks
                    view.toolListener = if (tracking) { tool, context ->
                        ShortcutStore.change { it.record(tool, context, view.style.privateTyping) }
                    } else null
                    view.selectionListener = { a, b ->
                        controller.selectionOwner = paper.id.takeIf { a != b }
                        onSelection(a, b)
                    }
                    view.bind(paper, style)
                    view.quotedRange = quotedRange
                    controller.selectionOwner = paper.id.takeIf { view.selectionStart != view.selectionEnd }
                    view.connect(attachments)
                },
                onReset = null,
                onRelease = { surface ->
                    val view = surface.input
                    if (controller.target === view) controller.target = null
                    view.release()
                },
            )
            EditorShortcuts(controller, style, paper)
        }
    }
}

private data class Key(val label: String, val action: String, val item: Shortcut? = null, val recommended: Boolean = false) {
    constructor(item: Shortcut, recommended: Boolean = false) : this(item.symbol, item.title, item, recommended)
    val icon get() = when (item?.tool) {
        Tool.IMAGE, Tool.UNDO, Tool.REDO -> true
        else -> action == MORE && item == null
    }
    val textStyle get() = when {
        item == null -> TextStyle(fontSize = 15.sp, fontWeight = if (action == "询问") FontWeight.SemiBold else FontWeight.Normal)
        item.tool == Tool.COMMA || item.tool == Tool.PERIOD -> TextStyle(fontSize = 20.sp, fontFamily = FontFamily.Serif)
        else -> TextStyle(fontSize = if (label.length > 2) 14.sp else 17.sp, fontFamily = FontFamily.Serif)
    }
}
private const val MORE = "更多"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorShortcuts(controller: EditorController, style: PaperStyle, paper: Paper) {
    if (!style.shortcuts || style.hideShortcuts) return
    val app = LocalContext.current.applicationContext
    LaunchedEffect(app) { ShortcutStore.open { MeanVault(app) } }
    val density = LocalDensity.current
    if (!WindowInsets.isImeVisible) return
    val selected = controller.selectionOwner == paper.id
    val loaded by ShortcutStore.state.collectAsState()
    val config = loaded ?: remember { ShortcutConfig() }
    val context = when {
        style.privateTyping || !config.recommend -> WritingContext.TEXT
        selected -> WritingContext.SELECTION
        else -> WritingContext.at(paper.text, Caret(paper.selection))
    }
    val suggested = remember(config, context, style.privateTyping) { config.suggestions(context, style.privateTyping) }
    val primary = remember(selected, config.pinned, suggested) {
        if (selected) selectionActions.take(4).map { Key(it, it) }
        else config.pinned.map { Key(it) } + suggested.map { Key(Shortcut(it), true) }
    }
    val measurer = rememberTextMeasurer()
    val widths = remember(primary, measurer, density) {
        primary.map { k ->
            if (k.icon) 0 else {
                val size = measurer.measure(k.label, k.textStyle, softWrap = false).size
                if (size.height > with(density) { 48.dp.roundToPx() }) Int.MAX_VALUE
                else size.width + with(density) { 10.dp.roundToPx() }
            }
        }
    }
    var expanded by remember(paper.id, selected, paper.selection) { mutableStateOf(false) }
    fun use(k: Key) {
        expanded = false
        val input = controller.target?.takeIf { it.idOfPaper == paper.id } ?: return
        if (k.item != null) input.useShortcut(k.item) else if (input.selectionStart != input.selectionEnd) input.command(k.action)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp).background(Color(style.background)).testTag("mean_shortcuts")) {
        val count = visibleKeyCount(constraints.maxWidth, with(density) { 48.dp.roundToPx() }, widths)
        val stripWidth = maxWidth
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            repeat(count) { index ->
                val k = primary[index]
                val divider = !selected && index > 0 && primary[index - 1].icon != k.icon
                ShortcutKey(k, style, Modifier.weight(1f), divider = divider) { use(k) }
            }
            ShortcutKey(Key("…", MORE), style, Modifier.weight(1f)) { expanded = !expanded }
        }
        if (expanded) {
            BackHandler { expanded = false }
            val choices = remember(primary, count, selected, config.pinned, suggested) {
                buildList {
                    addAll(primary.drop(count))
                    if (selected) {
                        addAll(selectionActions.drop(4).map { Key(it, it) })
                        addAll(config.pinned.map { Key(it) })
                        addAll(suggested.map { Key(Shortcut(it), true) })
                    }
                    val fixed = config.pinned.mapNotNull { it.tool }.toSet() + suggested
                    val more = listOf(Tool.WAKE, Tool.LINK) + Tool.entries
                    addAll(more.distinct().filterNot { it in fixed }.map { Key(Shortcut(it)) })
                }
            }
            Popup(popupPositionProvider = AboveKeys, onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = false, dismissOnClickOutside = true)) {
                val shape = RoundedCornerShape(21.dp)
                FlowRow(Modifier.width(stripWidth).heightIn(max = 242.dp).padding(horizontal = 7.dp, vertical = 6.dp)
                    .shadow(6.dp, shape).background(Color(style.background), shape)
                    .verticalScroll(rememberScrollState()).padding(8.dp).testTag("mean_shortcut_menu")) {
                    choices.forEach { k -> ShortcutKey(k, style, Modifier, menu = true) { use(k) } }
                }
            }
        }
    }
}

private object AboveKeys : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        IntOffset(anchorBounds.left, (anchorBounds.top - popupContentSize.height).coerceAtLeast(0))
}

@Composable
private fun ShortcutKey(k: Key, style: PaperStyle, modifier: Modifier, divider: Boolean = false, menu: Boolean = false, click: () -> Unit) {
    val input = remember { MutableInteractionSource() }
    val pressed by input.collectIsPressedAsState()
    val focused by input.collectIsFocusedAsState()
    val strength by animateFloatAsState(
        if (pressed || focused) 1f else 0f,
        if (style.reduceMotion) snap() else tween(if (pressed) 65 else 150),
        label = "shortcutPress",
    )
    val ink = Color(if (k.recommended || k.action == "唤醒" || k.action == "询问") style.accent else style.ink)
    val icon = !menu && k.icon
    Box(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = if (k.recommended) "常用推荐，${k.action}" else k.action }
            .clickable(interactionSource = input, indication = null, role = Role.Button, onClick = click)
            .drawWithCache {
                val r = 12.dp.toPx()
                val unit = 21.dp.toPx() / 24f
                val stroke = Stroke(1.7f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val line = ink.copy(alpha = .68f)
                val path = Path().apply {
                    if (k.item?.tool == Tool.IMAGE) {
                        moveTo(3 * unit, 16 * unit); lineTo(8 * unit, 11 * unit); lineTo(13 * unit, 16 * unit)
                        lineTo(16.5f * unit, 12.5f * unit); lineTo(21 * unit, 17 * unit)
                    } else {
                        fun x(value: Int) = (if (k.item?.tool == Tool.REDO) 24 - value else value) * unit
                        moveTo(x(8), unit * 5); lineTo(x(3), unit * 10); lineTo(x(8), unit * 15)
                        moveTo(x(3), unit * 10); lineTo(x(14), unit * 10)
                        quadraticTo(x(21), unit * 10, x(21), unit * 17); lineTo(x(21), unit * 19)
                    }
                }
                onDrawBehind {
                    if (strength > 0f) drawRoundRect(Color(style.accent).copy(alpha = strength * .11f), cornerRadius = CornerRadius(r))
                    if (divider) drawLine(line.copy(alpha = .12f), Offset(0f, center.y - 8.dp.toPx()), Offset(0f, center.y + 8.dp.toPx()), 1.dp.toPx())
                    if (icon) translate(center.x - unit * 12, center.y - unit * 12) {
                        when (k.item?.tool) {
                            Tool.IMAGE -> {
                                drawRoundRect(line, Offset(3 * unit, 3.5f * unit), Size(18 * unit, 17 * unit), CornerRadius(3 * unit), style = stroke)
                                drawCircle(line, 1.45f * unit, Offset(16 * unit, 8 * unit))
                                drawPath(path, line, style = stroke)
                            }
                            Tool.UNDO, Tool.REDO -> drawPath(path, line, style = stroke)
                            else -> for (i in 1..3) drawCircle(line, 1.65f * unit, Offset(i * 6 * unit, 12 * unit))
                        }
                    }
                }
            }.padding(horizontal = if (menu) 12.dp else 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (!icon) BasicText(
            if (menu && k.item?.tool == Tool.WAKE) "@ 唤醒" else if (menu) k.action else k.label,
            modifier = Modifier.graphicsLayer {
                val scale = if (style.reduceMotion || !pressed && focused) 1f else 1f - .055f * strength
                scaleX = scale
                scaleY = scale
            },
            style = (if (menu) TextStyle(fontSize = 15.sp) else k.textStyle).copy(color = ink),
            maxLines = if (menu) Int.MAX_VALUE else 1,
        )
    }
}

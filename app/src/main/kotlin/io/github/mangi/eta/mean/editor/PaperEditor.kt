package io.github.mangi.eta.mean.editor

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.files.AttachmentStore
import kotlin.math.roundToInt

internal class EditorController {
    internal var target: PaperInput? = null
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
) {
    // Distinct documents never share the Editable, IME state, undo history or delayed callbacks.
    key(paper.id, controller) {
        var selected by remember { mutableStateOf(false) }
        val tracking = if (style.shortcuts && !style.privateTyping) {
            val settings = ShortcutStore.state.collectAsState()
            remember(settings) { derivedStateOf { settings.value?.recommend == true } }.value
        } else false
        DisposableEffect(controller) {
            val attachedId = paper.id
            onDispose {
                if (controller.target?.idOfPaper == attachedId) controller.target = null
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
                    view.selectionListener = { a, b -> selected = a != b; onSelection(a, b) }
                    view.bind(paper, style)
                    view.connect(attachments)
                },
                onReset = null,
                onRelease = { surface ->
                    val view = surface.input
                    if (controller.target === view) controller.target = null
                    view.release()
                },
            )
            if (style.shortcuts) ShortcutStrip(controller, style, selected, paper)
        }
    }
}

internal val selectionActions = listOf("讨论", "润色", "查证", "反驳", "改写", "翻译", "扩写", "压缩", "续写")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortcutStrip(controller: EditorController, style: PaperStyle, selected: Boolean, paper: Paper) {
    val app = LocalContext.current.applicationContext
    LaunchedEffect(app) { ShortcutStore.open { MeanVault(app) } }
    val ime = WindowInsets.ime
    val source = WindowInsets.imeAnimationSource
    val target = WindowInsets.imeAnimationTarget
    val density = LocalDensity.current
    val showing by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    if (!showing) return
    val loaded by ShortcutStore.state.collectAsState()
    val config = loaded ?: return
    val context = when {
        style.privateTyping || !config.recommend -> WritingContext.TEXT
        selected -> WritingContext.SELECTION
        else -> WritingContext.at(paper.text, Caret(paper.selection))
    }
    val suggested = remember(config, context, style.privateTyping) { config.suggestions(context, style.privateTyping) }
    val more = remember(config.pinned, suggested) {
        val shown = config.pinned.mapNotNull { it.tool }.toSet() + suggested
        Tool.entries.filterNot { it in shown }
    }
    key(selected) {
        LazyRow(
            Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                // Follow the system's reversible IME progress, including interactive drags.
                val child = measurable.measure(constraints)
                val extent = maxOf(source.getBottom(this), target.getBottom(this), 1)
                val progress = if (style.reduceMotion) 1f else (ime.getBottom(this).toFloat() / extent).coerceIn(0f, 1f)
                layout(child.width, (child.height * progress).roundToInt()) {
                    child.placeRelativeWithLayer(0, 0) { alpha = smoothStep(progress) }
                }
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(config.pinned, key = { index, _ -> "fixed:$index" }) { _, item ->
                ShortcutKey(item.symbol, item.title, style) { controller.target?.useShortcut(item) }
            }
            if (selected) items(selectionActions, key = { "selection:$it" }) { action ->
                ShortcutKey(action, action, style) { controller.target?.command(action) }
            }
            items(suggested, key = { "suggest:${it.name}" }) { tool ->
                ShortcutKey(tool.symbol, tool.title, style, suggested = true) { controller.target?.useShortcut(Shortcut(tool)) }
            }
            items(more, key = { "more:${it.name}" }) { tool ->
                ShortcutKey(tool.symbol, tool.title, style) { controller.target?.useShortcut(Shortcut(tool)) }
            }
        }
    }
}

@Composable
private fun ShortcutKey(symbol: String, action: String, style: PaperStyle, suggested: Boolean = false, click: () -> Unit) {
    val input = remember { MutableInteractionSource() }
    val pressed by input.collectIsPressedAsState()
    val focused by input.collectIsFocusedAsState()
    val strength by animateFloatAsState(
        if (pressed || focused) 1f else 0f,
        if (style.reduceMotion) snap() else tween(if (pressed) 65 else 150),
        label = "shortcutPress",
    )
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = if (suggested) "常用推荐，$action" else action }
            .clickable(interactionSource = input, indication = null, role = Role.Button, onClick = click)
            .background(Color(style.accent).copy(alpha = strength * .11f), RoundedCornerShape(14.dp))
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            symbol,
            modifier = Modifier.graphicsLayer {
                val scale = if (style.reduceMotion || !pressed && focused) 1f else 1f - .055f * strength
                scaleX = scale
                scaleY = scale
            },
            style = TextStyle(
                color = Color(if (suggested || action == "唤醒") style.accent else style.ink).copy(alpha = .88f),
                fontSize = if (action in selectionActions || symbol.length > 3) 14.sp else 17.sp,
            ),
            maxLines = 1,
        )
    }
}

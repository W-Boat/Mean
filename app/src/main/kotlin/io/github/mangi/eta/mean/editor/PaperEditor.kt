package io.github.mangi.eta.mean.editor

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.files.AttachmentStore

internal class EditorController {
    internal var target: PaperInput? = null
    internal var selectionOwner by mutableStateOf<String?>(null)
    internal var writingOwner by mutableStateOf<String?>(null)
    internal var keyboardOwner by mutableStateOf<String?>(null)
    private val positions = linkedMapOf<String, EditorPosition>()
    val busy get() = target?.busy == true
    val promptActive get() = target?.promptActive == true
    fun sync(paper: Paper, discardPrompt: Boolean = false): Boolean {
        if (discardPrompt && positions[paper.id]?.promptBase != null) positions.remove(paper.id)
        val input = target?.takeIf { it.idOfPaper == paper.id } ?: return false
        if (discardPrompt && input.promptActive) return input.discardPrompt(paper)
        if (input.busy) return false
        input.bind(paper, input.style, authoritative = true)
        if (discardPrompt) input.setPrompt(false)
        return true
    }
    fun setPrompt(active: Boolean) {
        target?.setPrompt(active)
        if (!active) positions.entries.removeAll { it.value.promptBase != null }
    }
    fun forgetPosition(id: String) { positions.remove(id) }
    /** Stop callbacks immediately on a document switch, before Compose releases the old View. */
    fun leaving(id: String) {
        val view = target?.takeIf { it.idOfPaper == id } ?: return
        if (tools.owner == id) dismissTools()
        view.editListener = {}
        view.askListener = { _, _, _ -> }
        view.replyListener = { _, _ -> }
        view.selectionListener = { _, _ -> }
        view.toolListener = null
        view.pickImage = {}
        view.insertLink = {}
        view.openChat = {}
        view.openWrite = {}
        view.openTasks = {}
        view.openToolbox = {}
        view.hardwareTools = {}
    }
    fun savedPosition(id: String): EditorPosition? {
        val input = target
        return if (input != null && input.idOfPaper == id) input.position() else positions[id]
    }
    fun restorePosition(id: String, position: EditorPosition) {
        positions.remove(id)
        positions[id] = position
        if (positions.size > 3) positions.remove(positions.keys.first())
    }
    internal fun attach(view: PaperInput, paper: Paper, promptBase: String? = null) {
        target = view
        val id = paper.id
        view.resumeAt = positions.remove(id)?.takeIf { it.source == paper.text && it.promptBase == promptBase }
        view.initialPromptBase = promptBase
        view.activityListener = {
            if (target === view) {
                selectionOwner = id.takeIf { view.selectionStart != view.selectionEnd }
                writingOwner = id.takeIf { view.isFocused && view.length() > 0 }
                if (!view.isFocused || view.length() == 0) keyboardOwner = null
                if (view.length() == 0 && tools.owner == id && !tools.openedFromMenu) dismissTools()
            }
        }
        view.hardwareTools = ::openToolsForKeyboard
        view.openToolbox = { if (target === view) openToolbox(id) }
    }
    internal fun detach(view: PaperInput) {
        val id = view.idOfPaper ?: return
        if (target !== view && target?.idOfPaper == id) return
        view.position()?.let { restorePosition(id, it) }
        if (target === view) target = null
        if (selectionOwner == id) selectionOwner = null
        if (writingOwner == id) writingOwner = null
        if (keyboardOwner == id) keyboardOwner = null
        if (tools.owner == id) dismissTools()
    }
    fun openToolsForKeyboard() {
        val input = target ?: return
        if (input.length() > 0 && (input.isFocused || input.requestFocus())) keyboardOwner = input.idOfPaper
    }
    internal val tools = ShortcutDock()
    val toolsVisible get() = tools.owner != null
    fun dismissTools() = tools.dismiss()
    fun focus() {
        val v = target ?: return
        if (toolsVisible) tools.returning = true
        v.requestFocus()
        v.post {
            if (v === target && v.hasFocus() && v.isAttachedToWindow && (!toolsVisible || tools.returning)) {
                v.context.getSystemService(InputMethodManager::class.java)?.showSoftInput(v, 0)
            }
        }
    }
    fun hideKeyboard() {
        keyboardOwner = null
        dismissTools()
        hideImeOnly()
    }
    internal fun hideImeOnly() {
        val v = target ?: return
        v.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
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
    promptBase: String? = null,
) {
    // Distinct documents never share the Editable, IME state, undo history or delayed callbacks.
    key(paper.id, controller) {
        val tracking = if (style.shortcuts && !style.privateTyping) {
            val settings = ShortcutStore.state.collectAsState()
            remember(settings) { derivedStateOf { settings.value?.recommend == true } }.value
        } else false
        Column(modifier.background(Color(style.background))) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("mean_editor"),
                factory = { context ->
                    PaperSurface(context).also { surface ->
                        val view = surface.input
                        controller.attach(view, paper, promptBase)
                        if (autoFocus) view.post { if (controller.target === view) controller.focus() }
                    }
                },
                update = { surface ->
                    val view = surface.input
                    view.editListener = { if (controller.target === view) onEdit(it) }
                    view.replyListener = { reply, gesture -> if (controller.target === view) onReply(reply, gesture) }
                    view.askListener = { action, start, end -> if (controller.target === view) onAsk(action, start, end) }
                    view.pickImage = onPickImage
                    view.insertLink = onInsertLink
                    view.openChat = onChat
                    view.openWrite = onWrite
                    view.openTasks = onTasks
                    view.toolListener = if (tracking) { tool, context ->
                        if (controller.target === view) ShortcutStore.change { it.record(tool, context, view.style.privateTyping) }
                    } else null
                    view.selectionListener = { a, b ->
                        if (controller.target === view) onSelection(a, b)
                    }
                    view.bind(paper, style)
                    view.quotedRange = quotedRange
                    view.connect(attachments)
                },
                onReset = null,
                onRelease = { surface ->
                    val view = surface.input
                    controller.detach(view)
                    view.release()
                },
            )
            // MeanRoot owns its toolbar so it can lay the handle out above it. Standalone hosts
            // reserve the same space without nesting a second strip in the paper.
            if (style.shortcuts && !style.hideShortcuts) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val height = editorToolbarHeight(controller, paper.id, maxHeight, true)
                    if (height > 0.dp) Box(Modifier.height(height)) { EditorShortcuts(controller, style, paper) }
                }
            }
        }
    }
}

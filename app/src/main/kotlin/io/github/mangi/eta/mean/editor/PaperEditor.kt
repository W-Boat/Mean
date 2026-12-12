package io.github.mangi.eta.mean.editor

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.files.AttachmentStore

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
) {
    // Distinct documents never share the Editable, IME state, undo history or delayed callbacks.
    key(paper.id, controller) {
        var selected by remember { mutableStateOf(false) }
        val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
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
                    PaperInput(context).also { view ->
                        controller.target = view
                        if (autoFocus) view.post { if (controller.target === view) controller.focus() }
                    }
                },
                update = { view ->
                    view.editListener = onEdit
                    view.replyListener = onReply
                    view.askListener = onAsk
                    view.selectionListener = { a, b -> selected = a != b; onSelection(a, b) }
                    view.bind(paper, style)
                    view.connect(attachments)
                },
                onReset = null,
                onRelease = { view ->
                    if (controller.target === view) controller.target = null
                    view.release()
                },
            )
            if (style.shortcuts && keyboard) ShortcutStrip(controller, style, selected)
        }
    }
}

private val normalTools = listOf(
    "↶" to "撤销", "↷" to "重做", "#" to "标题", "「」" to "引号", "✧" to "唤醒",
    "B" to "粗体", "I" to "斜体", "☐" to "待办", "›" to "引用", "⋯" to "列表",
    "《》" to "书名号", "—" to "分隔线", "∑" to "公式", "≡" to "表格", "</>" to "代码",
    "↗" to "链接", "^" to "脚注", "‥" to "折叠", "↑" to "段落上移", "↓" to "段落下移",
)
internal val selectionActions = listOf("讨论", "润色", "查证", "反驳", "改写", "翻译", "扩写", "压缩", "续写")

@Composable
private fun ShortcutStrip(controller: EditorController, style: PaperStyle, selected: Boolean) {
    key(selected) {
        val tools = remember(selected) {
            if (selected) selectionActions.map { it to it } + normalTools else normalTools
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            tools.forEach { (symbol, action) ->
                Box(
                    Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = action }
                        .clickable(role = Role.Button) { controller.target?.command(action) },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        symbol,
                        style = TextStyle(
                            color = Color(if (action == "唤醒") style.accent else style.ink).copy(alpha = 0.83f),
                            fontSize = if (action in selectionActions) 14.sp else 17.sp,
                        ),
                    )
                }
            }
        }
    }
}

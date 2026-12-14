package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.engine.Lane
import io.github.mangi.eta.mean.engine.LocalModelPanelData
import io.github.mangi.eta.mean.mind.MindIntent
import io.github.mangi.eta.mean.mind.gestures
import io.github.mangi.eta.mean.mind.wakeIntent
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

internal fun Reply.matchesOriginal(paper: Paper): Boolean = !stale && start >= 0 && end > start &&
    end <= paper.text.length && end - start == question.length && paper.text.startsWith(question, start)

internal const val CONTINUE_DISCUSSION = "请结合此前交流回答这次追问。"

/** null means no draft decision yet, empty means an explicit new question. */
internal fun Reply.canFollow(): Boolean = !chat && !waiting && !stale && error.isBlank() &&
    (streaming || text.isNotBlank()) && !suggestion && model != "本机"

internal fun questionTarget(selected: Reply?, reply: Reply?, history: Boolean): String =
    selected?.id ?: reply?.takeIf { history && it.canFollow() }?.id.orEmpty()

/** A selected passage is never submitted until the author confirms the question next to it. */
@Composable
internal fun AnswerComposer(
    desk: Desk,
    draft: MutableState<String>,
    reply: Reply?,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
) {
    val paperId = desk.paper.id
    val selected = desk.quote
    val options = desk.questionOptions
    val offline by desk.engine.offline.collectAsState()
    val colors = Ink.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focus = remember(paperId) { FocusRequester() }
    var focused by remember(paperId) { mutableStateOf(false) }
    val text = draft.value
    val mode = desk.answerDraftMode
    val waiting = reply?.streaming == true && selected == null
    val target = questionTarget(selected, reply, options.contextHistory && !desk.paper.privateEdits && !options.quiet && !offline)
    val parent = desk.questionParent ?: target
    val mismatch = if (selected != null) parent != selected.id else parent.isNotEmpty() && parent != target
    val follow = !mismatch && selected == null && parent.isNotEmpty()
    var editing by remember(paperId, selected?.id) { mutableStateOf(TextFieldValue()) }
    val value = if (editing.text == text) editing else TextFieldValue(text, mode.selection?.let {
        TextRange(it.first.coerceIn(0, text.length), it.last.coerceIn(0, text.length))
    } ?: TextRange(text.length))
    val canSend = value.composition == null && !mismatch && text.isNotBlank() && !waiting &&
        (selected == null || selected.matchesOriginal(desk.paper) && selected.question.isNotBlank())
    val hint = when {
        selected != null -> "想怎么改这句？"
        options.quiet -> "独处中，发送前确认"
        offline -> "离线，可设提醒"
        waiting -> "先写下追问…"
        follow -> "继续追问…"
        mode.purpose != "讨论" -> "想怎么${mode.purpose}？"
        else -> "想和我说什么？"
    }
    LaunchedEffect(paperId, desk.focusChat, desk.pane, selected?.id) {
        if (desk.focusChat && desk.pane == 1) {
            withFrameNanos { }
            if (desk.paper.id == paperId && desk.page == Page.WRITE && desk.focusChat && desk.height > 0f && desk.pane == 1) {
                focus.requestFocus()
                desk.focusChat = false
            }
        }
    }
    fun submit() {
        val current = desk.paper
        val message = draft.value.trim()
        if (message.isEmpty() || draft.value != text || current.id != paperId || desk.page != Page.WRITE ||
            desk.pane != 1 || selected != desk.quote || desk.pending != null ||
            editing.text == text && editing.composition != null || (desk.questionParent ?: target) != parent) return
        if (selected == null && follow && desk.active?.id != parent) return
        if (selected != null && !selected.matchesOriginal(current)) {
            desk.notice("原句有变化，请重新选取。")
            return
        }
        if (!canSend || (selected == null && desk.active?.streaming == true)) return
        val requestHint = mode.instruction().takeUnless { mode.style == "短答" && mode.purpose == "讨论" }.orEmpty()
        val requestId = if (selected != null) {
            desk.ask(selected.question, base = current.copy(selection = selected.end),
                action = listOf(message, requestHint).filter(String::isNotBlank).joinToString("\n"),
                start = selected.start, end = selected.end)
        } else {
            val purpose = when (mode.purpose) {
                "执行" -> MindIntent.EXECUTE
                "查证" -> MindIntent.RESEARCH
                "续写" -> MindIntent.CONTINUE
                "反驳" -> MindIntent.CHALLENGE
                "仿写" -> MindIntent.MIRROR
                else -> null
            }
            // The author may have rebound a shorthand. Never turn another purpose into an execution request.
            val symbol = if (follow || purpose == null) "@" else gestures.keys.firstOrNull {
                desk.mind.state.value.wakeIntent(it) == purpose
            } ?: "@"
            if (!follow && purpose == MindIntent.EXECUTE && symbol == "@") {
                desk.notice("请先为执行用途设置一个唤醒符号。")
                return
            }
            if (!follow && desk.questionParent == "") desk.updateQuestionOptions(options.copy(contextHistory = false))
            val direct = !follow && symbol != "@" && (purpose == MindIntent.EXECUTE || purpose == MindIntent.RESEARCH)
            val action = when {
                direct -> ""
                follow && requestHint.isEmpty() -> CONTINUE_DISCUSSION
                follow -> "$CONTINUE_DISCUSSION$requestHint"
                else -> requestHint
            }
            desk.ask(message, symbol = symbol, action = action, deep = mode.purpose == "查证",
                parentId = parent.takeIf { follow }, submitted = !follow)
        }
        if (requestId == null || desk.page == Page.TASKS) return
        focusManager.clearFocus()
        keyboard?.hide()
        // Keep both the instruction and the original selection until the last approval succeeds.
        val pending = desk.pending
        if (pending != null && pending.decision.id == requestId) {
            desk.pending = pending.copy(fromComposer = true)
            return
        }
        draft.value = ""
        mode.reset()
        desk.questionParent = null
        editing = TextFieldValue()
        desk.quote = null
        desk.show(1, .56f)
        desk.classicPanel = true
    }
    val motion = options.motion && ValueAnimator.areAnimatorsEnabled()
    val strength by animateFloatAsState(if (canSend || waiting) 1f else 0f,
        if (motion) tween(170) else snap(), label = "answerSend")
    val field: @Composable (Modifier) -> Unit = { bounds ->
        BasicTextField(value = value, onValueChange = { updated ->
            if (desk.paper.id == paperId && desk.quote == selected && desk.pane == 1 && desk.page == Page.WRITE) {
                editing = updated
                mode.selection = updated.selection.min..updated.selection.max
                if (updated.text.isEmpty() && desk.questionParent != "") desk.questionParent = null
                else if (desk.questionParent == null) desk.questionParent = target
                draft.value = updated.text
            }
        },
            modifier = bounds.heightIn(min = 48.dp).focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }.testTag("mean_answer_input")
                .semantics { contentDescription = when { selected != null -> "就选中的原句提问"; follow -> "追问这次回答"; else -> "写给伙伴" } },
            textStyle = TextStyle(color = colors.ink, fontSize = 16.sp, lineHeight = 24.sp),
            singleLine = singleLine, maxLines = if (singleLine) 1 else 3,
            keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Send else ImeAction.Default),
            keyboardActions = KeyboardActions(onSend = { submit() }),
            cursorBrush = SolidColor(colors.accent),
            decorationBox = { input ->
                Box(Modifier.fillMaxWidth().padding(vertical = 9.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Label(hint, size = 15, color = if (focused) colors.accent else colors.muted, lines = 1)
                    input()
                }
            })
    }
    val send: @Composable () -> Unit = {
        val action = when { waiting -> "停止回答"; options.quiet -> "仅这一次"; else -> "发送" }
        Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(CircleShape).testTag("mean_answer_send")
            .semantics { contentDescription = action }
            .clickable(enabled = waiting || canSend, role = Role.Button) {
                if (waiting && reply != null) desk.cancel(reply.id) else submit()
            }, contentAlignment = Alignment.Center) {
            if (options.quiet && !waiting) Label("仅这一次", Modifier.padding(horizontal = 6.dp),
                color = if (canSend) colors.blue else colors.muted, size = 13)
            else Box(Modifier.size(37.dp).graphicsLayer {
                scaleX = .94f + strength * .06f
                scaleY = scaleX
                alpha = .58f + .42f * strength
            }.background(colors.blue, CircleShape), contentAlignment = Alignment.Center) {
                if (waiting) Box(Modifier.size(12.dp).background(colors.inverse, RoundedCornerShape(3.dp)))
                else LeafIcon("enter", color = colors.inverse, size = 18.dp)
            }
        }
    }
    val shape = RoundedCornerShape(21.dp)
    Column(modifier.fillMaxWidth()) {
        if (selected != null) SelectedPassage(desk, selected)
        if (mismatch) {
            Label("草稿原先引用的内容已变化。", size = 14, color = colors.muted)
            Action(if (selected != null) "改问这段原文" else "改为新问题") {
                desk.questionParent = selected?.id.orEmpty()
            }
        }
        if (mode.purpose != "讨论" || mode.style != "短答") {
            Label("${mode.purpose} · ${mode.style}", Modifier.padding(start = 10.dp, bottom = 5.dp), size = 13, color = colors.blue)
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 55.dp).background(colors.mist, shape)
            .then(if (focused) Modifier.border(1.dp, colors.blue.copy(alpha = .3f), shape) else Modifier)
            .padding(start = 14.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            field(Modifier.weight(1f))
            AnswerGlyph("etc", "提问方式") {
                mode.selection = value.selection.min..value.selection.max
                focusManager.clearFocus()
                keyboard?.hide()
                desk.openQuestionIntent()
            }
            send()
        }
        if (selected != null) ModelAndScope(desk)
    }
}

@Composable
internal fun CloseAnswerAction(label: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Close1), contentDescription = label,
            modifier = Modifier.size(17.dp), tint = Ink.current.muted)
    }
}

@Composable
private fun SelectedPassage(desk: Desk, selected: Reply) {
    val colors = Ink.current
    var open by remember(selected.id) { mutableStateOf(false) }
    val changed = !selected.matchesOriginal(desk.paper)
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = if (open) "收起原句" else "查看完整原句") { open = !open }
            .padding(vertical = 4.dp).drawBehind {
                drawLine(colors.line, Offset(1.dp.toPx(), 0f), Offset(1.dp.toPx(), size.height), 2.dp.toPx())
            }.padding(start = 10.dp)) {
            Label(when { changed -> "原句有变化"; open -> "收起原句"; else -> "已选原句" }, size = 13, color = colors.muted)
            BasicText(selected.question, Modifier.fillMaxWidth(), style = TextStyle(fontFamily = PageFont,
                fontSize = 15.sp, lineHeight = 23.sp, color = colors.ink), maxLines = if (open) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis)
        }
        CloseAnswerAction("取消引用原句") {
            if (desk.questionDraft.value.isEmpty()) desk.questionParent = null
            desk.quote = null
            desk.focusChat = true
        }
    }
    if (changed) Label("请重新选取，或取消引用后单独发送问题。", size = 13, color = colors.muted)
}

@Composable
private fun ModelAndScope(desk: Desk) {
    val colors = Ink.current
    val keyboard = LocalSoftwareKeyboardController.current
    val snapshot = LocalModelPanelData.current
    var model by remember(desk.engine, snapshot) { mutableStateOf("") }
    val pane = desk.pane
    LaunchedEffect(desk.engine, pane, snapshot) {
        if (snapshot != null) {
            val id = snapshot.catalog.idFor(snapshot.options, Lane.PRIMARY)
            model = snapshot.catalog.find(id)?.second?.let { it.displayName.ifBlank { it.modelId } }.orEmpty()
        } else if (pane == 1) model = try {
            desk.engine.setupStatus().model.substringAfter(" / ")
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { "" }
    }
    val focus = LocalFocusManager.current
    fun open(index: Int) {
        focus.clearFocus()
        keyboard?.hide()
        desk.show(index, .94f)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "选择模型") { open(0) }
            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(model.ifBlank { "选择模型" }, Modifier.weight(1f, fill = false), size = 14, color = colors.muted, lines = 1)
            Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronForward), contentDescription = null,
                modifier = Modifier.size(12.dp).graphicsLayer { rotationZ = 90f }, tint = colors.muted)
        }
        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button) { open(2) }
            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Scan), contentDescription = null,
                modifier = Modifier.size(17.dp), tint = colors.muted)
            Label("参考范围", size = 14, color = colors.muted)
        }
    }
}

package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

internal fun Reply.matchesOriginal(paper: Paper): Boolean = !stale && start >= 0 && end > start &&
    end <= paper.text.length && end - start == question.length && paper.text.startsWith(question, start)

internal const val CONTINUE_DISCUSSION = "请结合此前交流回答这次追问。"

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
    val options = desk.options
    val offline by desk.engine.offline.collectAsState()
    val colors = Ink.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember(paperId) { FocusRequester() }
    var focused by remember(paperId) { mutableStateOf(false) }
    val text = draft.value
    val waiting = reply?.streaming == true && selected == null
    val canSend = text.isNotBlank() && !waiting && (selected == null || selected.matchesOriginal(desk.paper) && selected.question.isNotBlank())
    val follow = reply != null && !reply.waiting && options.contextHistory && !desk.paper.privateEdits && !options.quiet
    val hint = when {
        selected != null -> "想怎么写这句…"
        options.quiet -> "独写中，发送前会先确认…"
        offline -> "离线中，可安排本地提醒…"
        follow -> "接着说…"
        else -> "在这里提问…"
    }
    LaunchedEffect(paperId, desk.focusChat, desk.pane) {
        if (desk.focusChat && desk.pane == 1) {
            withFrameNanos { }
            if (desk.paper.id == paperId && desk.focusChat && desk.height > 0f && desk.pane == 1) {
                focus.requestFocus()
                desk.focusChat = false
            }
        }
    }
    fun submit() {
        val current = desk.paper
        val message = draft.value.trim()
        if (message.isEmpty() || current.id != paperId || desk.page != Page.WRITE || selected != desk.quote) return
        if (selected != null && !selected.matchesOriginal(current)) {
            desk.notice("原句有变化，请重新选取。")
            return
        }
        if (!canSend || (selected == null && desk.active?.streaming == true)) return
        val requestId = if (selected != null) {
            desk.ask(selected.question, base = current.copy(selection = selected.end), action = message,
                start = selected.start, end = selected.end)
        } else desk.ask(message, action = if (follow) CONTINUE_DISCUSSION else "")
        if (requestId == null) return
        draft.value = ""
        desk.quote = null
        keyboard?.hide()
        desk.show(1, .56f)
        desk.classicPanel = true
    }
    val motion = options.motion && ValueAnimator.areAnimatorsEnabled()
    val strength by animateFloatAsState(if (canSend || waiting) 1f else 0f,
        if (motion) tween(170) else snap(), label = "answerSend")
    val field: @Composable (Modifier) -> Unit = { bounds ->
        BasicTextField(value = text, onValueChange = { draft.value = it },
            modifier = bounds.heightIn(min = 48.dp).focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }.testTag("mean_answer_input")
                .semantics { contentDescription = if (selected != null) "就选中的原句提问" else "写给伙伴" },
            textStyle = TextStyle(color = colors.ink, fontSize = if (selected == null) 16.sp else 17.sp, lineHeight = 24.sp),
            singleLine = singleLine, maxLines = if (singleLine) 1 else 4,
            keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Send else ImeAction.Default),
            keyboardActions = KeyboardActions(onSend = { submit() }),
            cursorBrush = SolidColor(colors.ink),
            decorationBox = { input ->
                Box(Modifier.fillMaxWidth().padding(vertical = 9.dp), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Label(hint, size = 15, color = if (focused) colors.accent else colors.muted, lines = 1)
                    input()
                }
            })
    }
    val attach: @Composable () -> Unit = {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) {
            keyboard?.hide()
            desk.show(3, .94f)
        }, contentAlignment = Alignment.Center) {
            Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Add), contentDescription = "添加资料",
                modifier = Modifier.size(21.dp), tint = colors.muted)
        }
    }
    val send: @Composable () -> Unit = {
        val action = if (waiting) "停止回答" else "发送"
        Box(Modifier.size(48.dp).clip(CircleShape).testTag("mean_answer_send")
            .semantics { contentDescription = action }
            .clickable(enabled = waiting || canSend, role = Role.Button) {
                if (waiting && reply != null) desk.cancel(reply.id) else submit()
            }, contentAlignment = Alignment.Center) {
            // Keep the 36 dp disc inside a 48 dp target. The arrow keeps the same axis as the paper edge.
            Box(Modifier.size(36.dp).graphicsLayer {
                scaleX = .94f + strength * .06f
                scaleY = scaleX
            }.drawBehind {
                drawCircle(colors.accent.copy(alpha = .075f + .925f * strength))
                if (!waiting) {
                    val stroke = 1.85.dp.toPx()
                    val point = center.copy(y = center.y - 7.dp.toPx())
                    val ink = if (canSend) colors.paper else colors.muted
                    drawLine(ink, point, center.copy(y = center.y + 7.dp.toPx()), stroke, StrokeCap.Round)
                    drawLine(ink, point, center - Offset(6.dp.toPx(), 1.dp.toPx()), stroke, StrokeCap.Round)
                    drawLine(ink, point, center + Offset(6.dp.toPx(), -1.dp.toPx()), stroke, StrokeCap.Round)
                }
            }, contentAlignment = Alignment.Center) {
                if (waiting) Box(Modifier.size(12.dp).background(colors.paper, RoundedCornerShape(3.dp)))
            }
        }
    }
    if (selected != null) {
        Column(modifier.fillMaxWidth()) {
            SelectedPassage(desk, selected)
            field(Modifier.fillMaxWidth().padding(horizontal = 5.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                attach()
                ModelAndScope(desk)
                send()
            }
        }
    } else {
        Row(modifier.fillMaxWidth().heightIn(min = 52.dp).background(colors.field, RoundedCornerShape(23.dp))
            .padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            attach()
            field(Modifier.weight(1f))
            send()
        }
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
    Row(Modifier.fillMaxWidth().padding(start = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = if (open) "收起原句" else "查看完整原句") { open = !open }
            .padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Label(if (changed) "原句有变化" else "已选原句", size = 13, color = colors.accent, lines = 1)
            BasicText(selected.question, Modifier.weight(1f), style = TextStyle(fontFamily = FontFamily.Serif,
                fontSize = 14.sp, lineHeight = 22.sp, color = colors.muted), maxLines = if (open) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis)
        }
        CloseAnswerAction("取消引用原句") { desk.quote = null; desk.focusChat = true }
    }
    if (changed) Label("请重新选取，或取消引用后单独发送问题。", size = 13, color = colors.muted)
}

@Composable
private fun RowScope.ModelAndScope(desk: Desk) {
    val colors = Ink.current
    val keyboard = LocalSoftwareKeyboardController.current
    var model by remember(desk.engine) { mutableStateOf("") }
    val pane = desk.pane
    LaunchedEffect(desk.engine, pane) {
        if (pane == 1) model = try {
            desk.engine.setupStatus().model.substringAfter(" / ")
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { "" }
    }
    Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "选择模型") {
        keyboard?.hide()
        desk.show(0, .94f)
    }.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(model.ifBlank { "选择模型" }, Modifier.weight(1f, fill = false), size = 14, color = colors.muted, lines = 1)
        Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronForward), contentDescription = null,
            modifier = Modifier.size(12.dp).graphicsLayer { rotationZ = 90f }, tint = colors.muted)
    }
    Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button) {
        keyboard?.hide()
        desk.show(2, .94f)
    }.padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Scan), contentDescription = null,
            modifier = Modifier.size(17.dp), tint = colors.muted)
        Label("参考范围", size = 14, color = colors.muted, lines = 2)
    }
}

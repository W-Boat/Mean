package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.editor.ReplyGesture
import io.github.mangi.eta.mean.engine.linkAddress
import io.github.mangi.eta.mean.files.AttachmentIndex
import io.github.mangi.eta.mean.files.prefixSafely
import io.github.mangi.eta.mean.files.resolveSource
import io.github.mangi.eta.mean.mind.MindFeedback
import io.github.mangi.eta.mean.mind.MindIntent
import io.github.mangi.eta.mean.mind.feedbackSymbol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import java.text.BreakIterator
import java.util.Locale

private const val REPLACEMENT = "[替换原句]"
private val replacementLine = Regex("(?m)^[ \\t]*\\[替换原句\\][ \\t]*\\r?$")

/** The model must explicitly separate prose from the proposed replacement. Never infer it from quotes. */
internal fun Reply.editCandidate(): String? {
    if (start < 0 || end <= start || streaming || error.isNotBlank() || "```" in text) return null
    val marker = replacementLine.find(text) ?: return null
    if (text.indexOf(REPLACEMENT) != text.lastIndexOf(REPLACEMENT)) return null
    return text.substring(marker.range.last + 1).trim().ifBlank { null }
}

internal fun Reply.prompt() = if (start >= 0 && instruction.isNotBlank()) instruction else question

private fun Desk.askAgain(item: Reply) {
    val current = paper
    if (item.streaming || item.stale || pending != null || active?.id != item.id || page != Page.WRITE) return
    if (item.start >= 0 && !item.matchesOriginal(current)) {
        notice("原句已变化，请重新选取。")
        return
    }
    val base = if (item.start >= 0) current.copy(selection = item.end) else current
    ask(item.question, base = base, action = item.instruction, start = item.start, end = item.end,
        parentId = item.replyingTo.takeIf { it.isNotEmpty() }) ?: return
    if (page != Page.WRITE) return
    show(1, .56f)
    classicPanel = true
}

internal fun Desk.startQuestion(parent: String) {
    questionParent = parent
    answerDraftMode.newQuestion = parent.isEmpty()
    focusChat = true
    show(1, .94f)
    classicPanel = true
}

@Composable
internal fun AnswerPanel(desk: Desk, modifier: Modifier, draft: MutableState<String>, compactHome: Boolean = false) {
    val selected = desk.quote
    val reply = desk.active?.takeUnless { it.waiting || selected != null }
    if (selected != null) {
        Column(modifier.verticalScroll(key(selected.id) { rememberScrollState() })) {
            AnswerComposer(desk, draft, null)
        }
        return
    }
    if (compactHome) {
        AnswerComposer(desk, draft, reply, modifier, singleLine = true)
        return
    }
    val paper = desk.paper
    val motion = desk.pane == 1 && desk.page == Page.WRITE && desk.options.motion && ValueAnimator.areAnimatorsEnabled()
    if (reply == null || desk.answerDraftMode.newQuestion && desk.questionParent == "" && !reply.streaming) {
        StartConversation(desk, modifier, draft, reply)
        return
    }
    BoxWithConstraints(modifier) {
        // Keep the composer mounted while the IME changes the available height.
        val minimum = 82.dp + 28.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val room = if (constraints.hasBoundedHeight) maxOf(maxHeight, minimum) else minimum
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), enabled = maxHeight < minimum)
            .height(room)) {
            val reading = Modifier.fillMaxWidth().weight(1f)
            key(paper.id, reply.id) {
                Column(reading.verticalScroll(rememberScrollState())) { Exchange(desk, reply, motion) }
            }
            AnswerComposer(desk, draft, reply, Modifier.heightIn(max = room - 48.dp)
                .verticalScroll(rememberScrollState()).padding(top = 6.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartConversation(desk: Desk, modifier: Modifier, draft: MutableState<String>, reply: Reply?) {
    val colors = Ink.current
    val mind by desk.mind.state.collectAsState()
    val offline by desk.engine.offline.collectAsState()
    val paper = desk.paper
    val reference = remember(paper.text, paper.selection) {
        val end = paper.selection.coerceIn(0, paper.text.length)
        paper.text.substring((end - 256).coerceAtLeast(0), end).trim().substringAfterLast('\n')
            .ifBlank { paper.text.take(256).trim().substringBefore('\n') }.prefixSafely(44)
    }
    fun sample(message: String, kind: String) {
        if (draft.value.isNotBlank()) {
            desk.notice("提问框里还有草稿，请先发出或清空。")
            return
        }
        desk.answerDraftMode.purpose = kind
        draft.value = message
        desk.startQuestion("")
    }
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val visible = LocalWindowInfo.current.containerSize.height - WindowInsets.ime.getBottom(density)
        val compact = maxHeight < 205.dp
        val room = !compact && visible !in 1 until with(density) { 520.dp.roundToPx() }
        // Keep the first editable row and send action entirely inside a short landscape card.
        val showReference = maxHeight >= 64.dp + 36.dp * density.fontScale.coerceAtLeast(1f)
        val wide = room && maxWidth >= 555.dp && reference.isBlank()
        val width = if (wide) Modifier.width((maxWidth - 23.dp) / 2) else Modifier.fillMaxWidth()
        FlowRow(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(23.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 14.dp)) {
            if (reference.isNotBlank() && showReference) {
                BasicText(reference, width, style = TextStyle(fontFamily = PageFont, fontWeight = FontWeight.Bold,
                    fontSize = 18.sp, lineHeight = 32.sp, color = colors.ink), maxLines = if (room) 3 else 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            } else if (room && reference.isBlank()) MoonScene(width) { desk.tryWriting("她在起雾的车窗上擦了两个圆。") }
            Column(width) {
                AnswerComposer(desk, draft, reply)
                FlowRow(Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Action("静静陪我") { if (desk.options.quiet) sample("静静陪我", "陪伴") else desk.listenOnly() }
                    Action("接一句") { sample("接一句短的", "续写") }
                    Action("换你问我") { sample("换你问我", "讨论") }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Action("更多试写", chosen = true) { desk.openExamples() }
                    Row(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { desk.openCompanion() },
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        LeafIcon("moon", color = colors.blue, size = 17.dp)
                        Label(desk.options.presenceName(mind.presence), size = 14, color = colors.blue)
                    }
                    if (paper.replies.any { !it.chat }) Action("本篇回答", chosen = true) { desk.openAnswerMenu("answers") }
                }
                if (offline) Label("已离线，仍可安排本地提醒。", Modifier.padding(vertical = 8.dp), color = colors.muted, size = 14)
                if (desk.options.quiet) Action("恢复陪伴", chosen = true) { desk.configure(desk.options.copy(quiet = false)) }
                else if (desk.listening) Action("恢复回应", chosen = true) { desk.resumeListeningMode() }
            }
        }
    }
}

@Composable
private fun MoreButton(open: Boolean, toggle: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = toggle),
        contentAlignment = Alignment.Center) {
        Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.More), contentDescription = if (open) "收起操作" else "更多操作",
            modifier = Modifier.size(21.dp), tint = Ink.current.muted)
    }
}

@Composable
private fun WaitingPen(motion: Boolean, label: String) {
    val opacity = if (motion) rememberInfiniteTransition(label = "replyCursor").animateFloat(
        initialValue = .36f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(950, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "replyBreath",
    ) else null
    Box(Modifier.height(46.dp).semantics { contentDescription = label }, contentAlignment = Alignment.CenterStart) {
        Box(Modifier.width(2.dp).height(21.dp).graphicsLayer {
            alpha = opacity?.value ?: 1f
            scaleY = .86f + .14f * alpha
        }.background(Ink.current.partner, CircleShape))
    }
}

@Composable
internal fun Passage(text: String) {
    val tint = Ink.current.partner
    SelectionContainer {
        BasicText(text, Modifier.fillMaxWidth().padding(vertical = 14.dp).drawBehind {
            val x = 1.2.dp.toPx()
            drawLine(tint, Offset(x, 5.dp.toPx()), Offset(x, size.height - 5.dp.toPx()), x * 2, StrokeCap.Round)
        }.padding(start = 12.dp), style = TextStyle(color = tint, fontSize = 17.sp,
            lineHeight = 29.sp, fontFamily = PageFont))
    }
}

@Composable
private fun PrimaryAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = Ink.current
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
        .clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp)
        .background(colors.accent, RoundedCornerShape(22.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center) {
        Label(text, color = colors.paper, size = 15)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Exchange(desk: Desk, reply: Reply, motion: Boolean) {
    val colors = Ink.current
    var more by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val candidate = remember(reply.text, reply.streaming, reply.error, reply.start, reply.end) { reply.editCandidate() }
    val selected = reply.start >= 0
    val changed = reply.stale || selected && !reply.matchesOriginal(desk.paper)
    val prompt = reply.prompt()
    val choices = remember(reply.text, reply.streaming, reply.error, reply.instruction) { reply.answerChoices() }
    BackHandler(more && desk.pane == 1 && desk.page == Page.WRITE) { more = false }
    if (reply.replyingTo.isNotBlank()) {
        val prior = desk.paper.replies.find { it.id == reply.replyingTo && !it.chat }
        if (prior != null) PreviousExchange(prior)
        else Label("上次回答已移除", color = colors.muted, size = 14)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val toggle = selected || prompt.length > 10 || '\n' in prompt
        Box(Modifier.weight(1f).heightIn(min = 48.dp).then(if (toggle) Modifier.clickable(role = Role.Button,
            onClickLabel = if (expanded) "收起" else "展开原文") { expanded = !expanded } else Modifier),
            contentAlignment = Alignment.CenterStart) {
            BasicText(prompt.ifBlank { "这段话" }, Modifier.padding(vertical = 6.dp),
                style = TextStyle(fontFamily = PageFont, fontSize = 18.sp, lineHeight = 32.sp,
                    color = colors.ink, fontWeight = FontWeight.Bold), maxLines = if (expanded || !toggle) Int.MAX_VALUE else 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        MoreButton(more) { more = !more }
    }
    if (selected && prompt != reply.question && (expanded || more)) Label(reply.question, Modifier.padding(bottom = 10.dp), size = 14, color = colors.muted)
    if (more) {
        FlowRow(Modifier.fillMaxWidth()) {
            Action("上下文") { desk.show(2, .94f) }
            Action("资料与共读") { desk.show(3, .94f) }
            Action("选择模型") { desk.show(0, .94f) }
            if (!reply.streaming) {
                if (candidate != null && !reply.accepted && !changed) {
                    Action("另起一段") { desk.accept(reply) }
                }
                Action(if (reply.favorite) "取消收藏" else "收藏") { desk.gesture(reply, ReplyGesture.COLLECT) }
                Action("移除") { desk.remove(reply) }
            }
        }
        CompanionLinks(desk)
    }
    if (reply.accepted) Label("已写进正文", color = colors.accent, size = 13)
    else if (changed) Label("原句已变化，以下是之前的回答。", color = colors.accent, size = 13)
    if (reply.streaming && reply.details.isNotBlank()) {
        val progress = remember(reply.details) { reply.details.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty() }
        Label(progress, Modifier.padding(top = 6.dp), size = 13, color = colors.muted, lines = 2)
    }
    if (reply.streaming && reply.text.isBlank()) {
        var visible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(220); visible = true }
        if (visible) WaitingPen(motion && desk.options.breathing, "正在回答") else Spacer(Modifier.height(46.dp))
    }
    if (reply.quickAnswer.isNotBlank()) {
        val quick = remember(reply.quickAnswer) { presentAnswer(reply.quickAnswer).readable.replace(REPLACEMENT, "").trim() }
        var fullQuick by rememberSaveable(reply.id) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("即时回答", Modifier.weight(1f).semantics { heading() }, size = 14, color = colors.muted)
            Action(if (fullQuick) "收起" else "展开对照") { fullQuick = !fullQuick }
        }
        SelectionContainer { Label(quick, Modifier.padding(bottom = 12.dp), size = 15, color = colors.muted,
            lines = if (fullQuick) Int.MAX_VALUE else 3) }
        Label(if (reply.streaming) "正在进一步核实" else "深入回答", Modifier.semantics { heading() }, strong = true)
    } else if (!selected && reply.preview.isNotBlank() && !reply.text.trimStart().startsWith(reply.preview) &&
        !reply.text.contains("```mean", ignoreCase = true) && reply.text.isNotEmpty()) {
        Label("先前摘要", size = 14, color = colors.muted)
        Label(reply.preview, Modifier.padding(vertical = 8.dp), color = colors.muted)
        Label("完整回答", color = colors.accent)
    }
    val plain = remember(reply.text) { !formattedAnswer.containsMatchIn(reply.text) }
    if (choices.isNotEmpty() && !changed && !reply.accepted) {
        val presentation = remember(reply.text) { presentAnswer(reply.text) }
        if (presentation.card != null && presentation.intro.isNotBlank()) ReplyProse(presentation.intro, false, false)
        AlternativeLines(desk, reply, choices)
        if (presentation.rest.isNotBlank()) ReplyProse(presentation.rest, false, false)
    } else if (selected && "```" !in reply.text) {
        val body = remember(reply.text, reply.streaming, candidate) {
            when {
                candidate != null -> reply.text.substringBefore(REPLACEMENT).trimEnd()
                reply.streaming -> reply.text.substringBefore(REPLACEMENT).let { value ->
                    val last = value.substringAfterLast('\n').trim()
                    if (last.isNotEmpty() && REPLACEMENT.startsWith(last)) value.dropLast(last.length) else value
                }
                else -> reply.text.replace(REPLACEMENT, "").trim()
            }
        }
        val partial = if (reply.streaming) reply.text.substringAfter(REPLACEMENT, "").trim() else null
        if (body.isNotEmpty()) ReplyProse(body, reply.streaming && partial.isNullOrEmpty(), motion)
        (candidate ?: partial)?.takeIf { it.isNotBlank() }?.let { Passage(it) }
    } else if (plain && reply.text.isNotBlank()) {
        ReplyProse(reply.text, reply.streaming, motion)
    } else if (changed || reply.error.isNotBlank() || reply.accepted) {
        ReplyProse(remember(reply.text) { presentAnswer(reply.text).readable }, false, false)
    } else AnswerBody(reply.id, reply.text, reply.streaming, motion) { desk.insert(it, reply.id) }
    if (reply.error.isNotBlank()) {
        Label(reply.error, Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.accent)
        if (reply.error.contains("模型") || reply.error.contains("密钥") || reply.error.contains("预算")) {
            Action("检查模型与服务", click = desk::openModelSettings)
        }
    }
    SourceLinks(desk, reply)
    if (!reply.streaming) ReplyActions(desk, reply, candidate, changed, choices)
}

// Leave Markdown, formulas, links, code and all structured blocks to the existing renderer.
private val formattedAnswer = Regex("(?m)(?:^[ \\t]*(?:[-+>]|\\d+[.)])\\s|[`*_#~|\\[<$\\\\]|https?://)")

@Composable
private fun ReplyProse(text: String, writing: Boolean, motion: Boolean) {
    val colors = Ink.current
    val arrival = remember { Animatable(if (motion && writing) 0f else 1f) }
    LaunchedEffect(motion) {
        if (motion) arrival.animateTo(1f, tween(280)) else arrival.snapTo(1f)
    }
    // Measure the actual final glyph after wrapping. Only drawing consumes this value.
    var tail by remember { mutableStateOf<Rect?>(null) }
    SelectionContainer {
        BasicText(text, Modifier.fillMaxWidth().padding(vertical = 8.dp).graphicsLayer {
            alpha = arrival.value
            translationY = (1f - arrival.value) * 3.dp.toPx()
        }.drawBehind {
            val cursor = tail
            if (writing && cursor != null) {
                val x = (cursor.left + 1.dp.toPx()).coerceAtMost(size.width - 1.dp.toPx())
                val dy = cursor.height * .32f
                val y = cursor.center.y
                drawLine(colors.partner, Offset(x, y - dy), Offset(x, y + dy), 2.dp.toPx(), StrokeCap.Round)
            }
        }, style = TextStyle(fontFamily = PageFont, fontSize = 17.sp, lineHeight = 30.sp, color = colors.ink),
            onTextLayout = { result -> tail = if (writing) result.getCursorRect(result.layoutInput.text.length) else null })
    }
}

@Composable
private fun PreviousExchange(prior: Reply) {
    var open by remember(prior.id) { mutableStateOf(false) }
    val colors = Ink.current
    val previous = remember(prior.text, prior.preview, open) {
        if (open || prior.preview.isBlank()) presentAnswer(prior.text).readable.replace(REPLACEMENT, "").trim()
        else prior.preview
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button,
        onClickLabel = if (open) "收起上一次交流" else "展开上一次交流") { open = !open }
        .padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(if (open) prior.prompt() else "接着上次回答", size = 13, color = colors.muted, strong = open)
        BasicText(previous, style = TextStyle(fontFamily = PageFont, color = colors.muted,
            fontSize = 14.sp, lineHeight = 22.sp), maxLines = if (open) Int.MAX_VALUE else 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

internal fun answerParagraphs(content: String): List<String> = content.lineSequence()
    .map(String::trimEnd).filter(String::isNotBlank).toList()

@Composable
private fun ParagraphPicker(desk: Desk, reply: Reply, content: String, dismiss: () -> Unit) {
    val parts = remember(content) { answerParagraphs(content) }
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(PaperRhythm.cardRadius)).background(Ink.current.sheet).padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label("挑一段写进正文", Modifier.weight(1f).semantics { heading() }, strong = true, size = 17)
                CloseAnswerAction("取消选择", dismiss)
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                itemsIndexed(parts, key = { index, _ -> "${reply.id}:$index" }, contentType = { _, _ -> "paragraph" }) { _, part ->
                    Label(part, Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = "只写进这一段") {
                            dismiss()
                            if (desk.active == reply && desk.page == Page.WRITE && desk.pane == 1) desk.insert(part, reply.id)
                        }.padding(vertical = 12.dp), size = 16)
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Ink.current.line))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplyActions(desk: Desk, reply: Reply, candidate: String?, changed: Boolean, choices: List<String>) {
    val context = LocalContext.current
    val colors = Ink.current
    val presentation = remember(reply.text) { presentAnswer(reply.text) }
    val content = choices.getOrNull(reply.inkChoice.coerceAtLeast(0)) ?: candidate ?: presentation.readable.replace(REPLACEMENT, "").trim()
    val editable = !reply.accepted && reply.error.isBlank() && !changed && content.isNotBlank()
    var picking by remember(reply.id) { mutableStateOf(false) }
    if (picking && editable && desk.pane == 1 && desk.page == Page.WRITE) {
        ParagraphPicker(desk, reply, content) { picking = false }
    }
    if (editable && candidate != null) Action("对照原句") { desk.focused = reply.id; desk.page = Page.REPLACE }
    FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        if (editable && (presentation.card == null || choices.isNotEmpty())) {
            AnswerGlyph("yes", if (candidate != null) "替换原句" else "留下", primary = true) {
                when {
                    candidate != null -> desk.accept(reply, replace = true)
                    reply.start < 0 -> desk.accept(reply)
                    else -> desk.insert(content, reply.id)
                }
            }
        } else AnswerGlyph("edit", "继续写") { desk.closeSheet(); desk.editor.focus() }
        if (reply.canFollow()) AnswerGlyph("resume", "追问") {
            if (desk.options.quiet || desk.paper.privateEdits || desk.engine.offline.value) {
                desk.notice("当前无法引用旧回答，可另起新问。")
            } else if (!desk.questionOptions.contextHistory) {
                desk.show(2, .94f)
                desk.notice("请先允许引用本稿讨论。")
            } else desk.startQuestion(reply.id)
        }
        if (!changed && reply.question.isNotBlank()) AnswerGlyph("refresh", if (reply.error.isBlank()) "换一句" else "重试") { desk.askAgain(reply) }
        if (!reply.accepted) AnswerGlyph("close", "略过") { desk.gesture(reply, ReplyGesture.SKIP); desk.closeSheet() }
        AnswerGlyph("heart", "反馈与收藏") {
            desk.feedbackInput = ""
            desk.openAnswerMenu("feedback")
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Action("新问", chosen = true) { desk.startQuestion("") }
        Action("本篇回答", chosen = true) { desk.openAnswerMenu("answers") }
        Action("清除本篇 AI 内容") { desk.openCleanup() }
        if (editable && presentation.card == null && remember(content) { content.lineSequence().filter(String::isNotBlank).take(2).count() > 1 }) {
            Action("只取一段") { picking = true }
        }
        if (content.isNotBlank()) {
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) {
                val clip = ClipData.newPlainText("Mean", content)
                clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
            }, contentAlignment = Alignment.Center) {
                Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Copy), contentDescription = if (candidate == null) "复制回答" else "复制候选句",
                    modifier = Modifier.size(19.dp), tint = colors.muted)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompanionLinks(desk: Desk) {
    val scope = rememberCoroutineScope()
    FlowRow {
        if (desk.listening) Action("恢复回应") { desk.resumeListeningMode() }
        else if (!desk.options.quiet) Action("只陪着") { desk.listenOnly() }
        Action("人格与记忆") { desk.openPage(Page.PERSONALITY) }
        Action("思想回声") {
            val origin = desk.paper
            scope.launch {
                val result = try { withContext(Dispatchers.IO) { desk.library.echoes(origin) } }
                    catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                    catch (_: Exception) { null }
                if (desk.paper.id == origin.id && desk.page == Page.WRITE && desk.pane == 1 && desk.height > 0f) {
                    if (result == null) desk.notice("旧稿读取失败，请检查存储后重试。")
                    else {
                        desk.echoes = result
                        desk.openPage(Page.ECHOES)
                    }
                }
            }
        }
        Action("开始与权限") { desk.openPage(Page.SETUP) }
    }
}

@Composable
internal fun SourceLinks(desk: Desk, reply: Reply, manage: Boolean = false) {
    val context = LocalContext.current
    if (reply.sources.isEmpty()) return
    val attachments by desk.files.items.collectAsState()
    val paperId = desk.paper.id
    var all by rememberSaveable(reply.id) { mutableStateOf(false) }
    Label("来源 · ${reply.sources.size}", Modifier.padding(top = 14.dp), size = 14, color = Ink.current.muted)
    val seen = mutableSetOf<String>()
    (if (all) reply.sources else reply.sources.take(3)).forEachIndexed { index, source ->
        val local = AttachmentIndex.marker.find(source)?.takeIf { it.range.first == 0 }
        val fileId = if (local == null) null else attachments.resolveSource(paperId, source, false)?.first
        val label = if (local != null) source.removePrefix(local.value).trim().ifBlank { "资料片段" } else source
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
            if (desk.paper.id != paperId) return@clickable
            if (local != null) {
                if (desk.files.openSource(paperId, source)) {
                    if (desk.page == Page.ANSWER_MENU) desk.openPage(Page.WRITE)
                    desk.show(3, .92f)
                }
                else desk.notice("原资料已移除或重新解析，无法定位旧片段。")
            }
            else {
                val link = source.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }?.let(::linkAddress)
                if (link == null || desk.engine.offline.value) desk.notice("来源不可用或已离线")
                else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.toString())).addCategory(Intent.CATEGORY_BROWSABLE)) }
                    .onFailure { desk.notice("无法打开来源") }
            }
        }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("${index + 1}", color = Ink.current.muted, size = 14)
            Label(label.prefixSafely(200), Modifier.weight(1f), color = Ink.current.accent, size = 14, lines = 3)
        }
        if (manage && fileId != null && seen.add(fileId)) {
            if (attachments.any { it.id == fileId && it.paperId == paperId && it.selected }) {
                Action("停止引用这份资料") { desk.files.select(fileId, false) }
            } else Label("后续提问不再使用这份资料", color = Ink.current.muted, size = 13)
        }
    }
    if (reply.sources.size > 3) Action(if (all) "收起来源" else "查看全部来源") { all = !all }
}

@Composable
internal fun ContextPanel(desk: Desk, modifier: Modifier) {
    val p = desk.questionOptions
    val mind by desk.mind.state.collectAsState()
    val colors = Ink.current
    val paper = desk.paper
    val selected = desk.quote
    val reply = desk.active?.takeUnless { it.waiting || selected != null }
    val offline by desk.engine.offline.collectAsState()
    val attachments by desk.files.items.collectAsState()
    val chosen = remember(attachments, paper.id) { attachments.filter { it.paperId == paper.id && it.selected } }
    val pictures = chosen.count { it.vision }
    val limited = p.quiet || paper.privateEdits
    val keyboard = LocalSoftwareKeyboardController.current
    fun done() {
        keyboard?.hide()
        if (desk.page == Page.ANSWER_MENU) desk.openPage(Page.WRITE)
        desk.show(1, .56f)
        desk.classicPanel = true
    }
    val scroll = key(paper.id, selected?.id, reply?.id) { rememberScrollState() }
    val position = when {
        limited || !p.contextLocal -> 0
        p.fullPaper -> 2
        else -> 1
    }
    val scope = listOf("只提问", "选区附近", "本篇")
    val message = desk.questionDraft.value.ifBlank { reply?.prompt().orEmpty() }
    val excerpt = remember(position, selected, paper.text, paper.selection, message) {
        when (position) {
            0 -> message.ifBlank { "尚无指令" }
            1 -> selected?.question ?: paper.text.let { text ->
                val end = paper.selection.coerceIn(0, text.length)
                text.substring((end - 170).coerceAtLeast(0), end).substringAfterLast('\n').ifBlank { "没有已选文字" }
            }
            else -> paper.text.ifBlank { "新纸" }
        }.prefixSafely(160)
    }
    Column(modifier.verticalScroll(scroll)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("本轮范围", Modifier.weight(1f).semantics { heading() }, size = 17, strong = true)
            Action("历史用量", chosen = true) { desk.openModelSettings() }
        }
        if (!limited) SettingsSegments(scope, position) { i ->
            desk.updateQuestionOptions(p.copy(contextLocal = i != 0, fullPaper = i == 2,
                contextBook = false, contextHistory = false))
        }
        AnswerPreview(excerpt)
        LeafGroup {
            LeafMenu("允许引用的附件", "pin", when {
                limited -> "独处保护中，本次不附加资料"
                chosen.isEmpty() && paper.replies.any { it.chat } -> "查看本稿的共读对话或添加资料"
                chosen.isEmpty() -> "添加图片、文件或链接"
                pictures > 0 -> "已选 ${chosen.size} 份资料，含 $pictures 张压缩图片，可改为只读文字"
                else -> "已选 ${chosen.size} 份资料，将引用相关片段"
            }) {
                keyboard?.hide()
                if (desk.page == Page.ANSWER_MENU) desk.openPage(Page.WRITE)
                desk.show(3, .94f)
            }
            LeafMenu("本次偏好", "person", if (mind.enabled(paper) && mind.memory && !limited) "管理可引用的记忆" else "本稿已暂停引用") {
                desk.openPage(Page.PERSONALITY)
            }
        }
        Label(when {
            offline -> "已完全离线，联网回答暂停。"
            selected != null && !selected.matchesOriginal(paper) -> "原句有变化，请回到纸上重新选取。"
            selected != null && p.quiet -> "独处中。确认仅这一次后，选中的原句会随问题一起发送。"
            selected != null && limited -> "仅发送选中的原句和问题，不附加其他内容。"
            selected != null && p.fullPaper -> "将发送选中的原句，并按模型预算引用本篇正文。"
            selected != null -> "选中的原句会随问题发送。下方开关只对本次提问生效。"
            limited -> "独处保护中，提问时不附加文稿、讨论或资料。"
            p.fullPaper -> "下次提问可引用本篇全文，内容过长时按模型预算截取。"
            else -> "仅用于下次提问。附件和偏好单独管理。"
        }, Modifier.padding(bottom = 8.dp), size = 14, color = colors.muted)
        UsagePreview(reply)
        val linked = paper.book.isNotBlank()
        LeafGroup {
            LeafMenu("摘要与工具记录", "line", reply?.model.orEmpty()) { desk.openSummary() }
            LeafSwitch("本稿讨论", !limited && p.contextHistory, "最近三轮相关问答", enabled = !limited) {
                desk.updateQuestionOptions(desk.questionOptions.copy(contextHistory = it))
            }
            LeafSwitch("作品资料", !limited && linked && p.contextBook, if (linked) "《${paper.book}》的人物与设定" else "本稿尚未关联作品",
                enabled = !limited && linked) { desk.updateQuestionOptions(desk.questionOptions.copy(contextBook = it)) }
        }
        if (!limited && p != desk.options) Action("恢复默认范围", click = desk::resetScope)
        if (reply != null) key(reply.id) {
            SourceLinks(desk, reply, manage = true)
            val memories = remember(mind.memories, reply.memoryIds) { mind.memories.filter { it.id in reply.memoryIds } }
            for (memory in memories) {
                if (memory.visible(paper) && memory.source !in mind.blockedPapers && !limited && mind.enabled(paper)) {
                    Label(memory.from, Modifier.padding(top = 12.dp), size = 13, color = colors.muted)
                    Passage(memory.text)
                    if (memory.paused || !mind.memory) Label("已暂停引用", size = 13, color = colors.muted)
                    else Action("暂停引用这条记忆") { desk.mind.pauseMemory(memory.id) }
                }
            }
            if (!reply.streaming && !reply.stale && reply.question.isNotBlank() && !offline) {
                LeafButton("按当前范围重新提问", Modifier.fillMaxWidth()) {
                    if (desk.page == Page.ANSWER_MENU) desk.openPage(Page.WRITE)
                    desk.askAgain(reply)
                }
            }
        }
        Action("回到提问", Modifier.fillMaxWidth(), chosen = true, click = ::done)
    }
}

@Composable
internal fun ReplyDialog(desk: Desk) {
    val reply = desk.active
    val call = desk.pending
    val colors = Ink.current
    fun dismiss() {
        if (desk.pending !== call) return
        desk.pending = null
        desk.feedbackInput = ""
        desk.page = Page.WRITE
    }
    Dialog(onDismissRequest = ::dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(PaperRhythm.cardRadius)
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(16.dp).clip(shape)
            .background(colors.sheet).border(1.dp, colors.line, shape)
            .verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp)) {
            when {
                desk.page == Page.PERMISSION && call != null -> {
                    val quiet = desk.options.quiet && !call.once
                    val local = if (call.confirmedLocal) null else call.localApproval()
                    fun confirm(approved: Call, resume: Boolean = false) {
                        if (desk.pending !== call || desk.page != Page.PERMISSION || desk.paper.id != call.paper.id) return
                        dismiss()
                        if (resume) desk.configure(desk.options.copy(quiet = false))
                        desk.request(approved)
                    }
                    Label(if (quiet) "独处中" else local?.first ?: "允许这次任务申请工具？", Modifier.semantics { heading() }, size = 18, strong = true)
                    if (call.instruction.isNotBlank() && call.instruction != CONTINUE_DISCUSSION && call.instruction != call.question) {
                        Label(call.instruction, Modifier.padding(top = 10.dp))
                    }
                    var full by remember(call.decision.id) { mutableStateOf(false) }
                    Label(call.question, Modifier.fillMaxWidth().padding(vertical = 10.dp)
                        .background(colors.field, RoundedCornerShape(12.dp)).clickable(role = Role.Button,
                            onClickLabel = if (full) "收起" else "查看全文") { full = !full }.padding(12.dp),
                        lines = if (full) Int.MAX_VALUE else 6)
                    if (quiet) {
                        Label(if (call.start >= 0) "仅发送这次提问和选中的原句，之后继续独处。"
                            else "仅使用上方内容，之后继续独处。联网回答按模型服务计费。", color = colors.muted, size = 14)
                        PrimaryAction("仅这一次", Modifier.fillMaxWidth().padding(top = 12.dp)) { confirm(call.copy(once = true)) }
                        Action("恢复陪伴并继续", Modifier.fillMaxWidth()) { confirm(call, resume = true) }
                    } else if (local != null) {
                        Label(local.second, color = colors.muted, size = 14)
                        PrimaryAction("仅确认这次操作", Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            confirm(call.copy(confirmedLocal = true))
                        }
                    } else if (call.decision.intent == MindIntent.EXECUTE || call.decision.intent == MindIntent.RESEARCH) {
                        Label("这次提问将发送给已选模型，可能产生费用。使用工具前仍会逐项核对参数，拒绝后停止调用。", color = colors.muted, size = 14)
                        PrimaryAction("允许申请", Modifier.fillMaxWidth().padding(top = 12.dp)) { confirm(call.copy(tools = true)) }
                        Action("只用文字回答", Modifier.fillMaxWidth()) {
                            confirm(call.copy(decision = call.decision.copy(intent = MindIntent.DISCUSS)))
                        }
                    } else Label("请求已变化，请取消后重新提问。", color = colors.muted, size = 14)
                }
                desk.page == Page.REPLACE && reply != null -> {
                    val candidate = reply.editCandidate()
                    Label("原文", Modifier.semantics { heading() }.padding(bottom = 8.dp), strong = true)
                    if (candidate != null && reply.matchesOriginal(desk.paper) && !reply.accepted) {
                        RevisionText(reply.question, candidate, false)
                        PaperSection("建议改为")
                        RevisionText(candidate, reply.question, true)
                        PrimaryAction("替换原句", Modifier.fillMaxWidth()) { desk.accept(reply, replace = true) }
                    } else {
                        Label(reply.question)
                        Label("选区或建议已变化，原文已保留。", color = Ink.current.muted)
                    }
                }
                desk.page == Page.FEEDBACK && reply != null -> key(reply.id) { FeedbackActions(desk, reply) }
                else -> Label("内容已经变化，请返回文稿后重试。")
            }
            Action("取消", Modifier.fillMaxWidth(), click = ::dismiss)
        }
    }
}

/** Mark the replacement as a single span. Keep both ends on complete character boundaries. */
internal fun changedSpan(text: String, other: String): IntRange {
    var start = text.commonPrefixWith(other).length
    var end = text.length - minOf(text.commonSuffixWith(other).length, minOf(text.length, other.length) - start)
    if (start >= end) return IntRange.EMPTY
    val bounds = BreakIterator.getCharacterInstance(Locale.CHINA).apply { setText(text) }
    if (!bounds.isBoundary(start)) start = bounds.preceding(start)
    if (!bounds.isBoundary(end)) end = bounds.following(end)
    return start until end
}

@Composable
private fun RevisionText(text: String, other: String, addition: Boolean) {
    val colors = Ink.current
    val decoration = if (addition) TextDecoration.Underline else TextDecoration.LineThrough
    val marked = remember(text, other, colors, decoration) {
        val changed = changedSpan(text, other)
        buildAnnotatedString {
            append(text)
            if (!changed.isEmpty()) addStyle(SpanStyle(background = colors.field, textDecoration = decoration),
                changed.first, changed.last + 1)
        }
    }
    SelectionContainer {
        BasicText(marked, Modifier.fillMaxWidth().padding(vertical = 8.dp), style = TextStyle(
            fontFamily = PageFont, fontSize = 17.sp, lineHeight = 29.sp,
            color = if (addition) colors.partner else colors.ink))
    }
}

internal fun Call.localApproval(): Pair<String, String>? = when (decision.intent) {
    MindIntent.REMEMBER -> "保存这条记忆？" to (
        (if (paper.book.isBlank()) "保存到本稿。" else "保存到《${paper.book}》当前分支。") +
            "以后在授权范围内提问，相关内容可能随问题发给模型。")
    MindIntent.FORGET -> if ("不要记" in decision.subject) "暂停本稿学习？" to "暂停学习和引用记忆，保留原文与旧记录。"
        else "忘记这条记忆？" to "只删除当前范围内唯一完全匹配的记忆，文稿正文保留。"
    MindIntent.CHAPTER -> "新建下一章？" to if (paper.book.isBlank()) "请先在文稿与作品中关联作品。"
        else "在《${paper.book}》中新建并打开下一章，保留当前稿。若要求开头建议，将把上章末尾发给模型，可能产生费用。"
    else -> null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FeedbackActions(desk: Desk, reply: Reply) {
    val state by desk.mind.state.collectAsState()
    val colors = Ink.current
    val canLearn = reply.error.isBlank() && !desk.options.quiet && !desk.paper.privateEdits && state.enabled(desk.paper) && state.learn &&
        state.encounters.any { it.id == reply.id && it.paper == desk.paper.id }
    val canSave = canLearn && state.memory && reply.text.isNotBlank() && !reply.streaming && !reply.stale && reply.error.isBlank()
    val latest = remember(state.feedback, reply.id) { state.feedback.lastOrNull { it.decisionId == reply.id } }
    var saving by remember(reply.id) { mutableStateOf<MindFeedback?>(null) }
    fun allowed(vote: MindFeedback) = when (vote) {
        MindFeedback.REMEMBER, MindFeedback.SAMPLE -> canSave
        MindFeedback.DELETE -> true
        MindFeedback.REWRITE, MindFeedback.MORE, MindFeedback.VERIFY -> !reply.streaming && !reply.stale && reply.question.isNotBlank()
        else -> canLearn
    }
    fun send(vote: MindFeedback, confirmed: Boolean = false) {
        val inMenu = desk.page == Page.ANSWER_MENU && desk.answerRoute == "feedback"
        if ((!inMenu && desk.page != Page.FEEDBACK) || desk.active?.id != reply.id || !allowed(vote)) return
        desk.feedbackInput = ""
        if (!confirmed && (vote == MindFeedback.REMEMBER || vote == MindFeedback.SAMPLE)) {
            saving = vote
            return
        }
        if (inMenu) desk.backToSource()
        desk.feedback(reply, vote)
    }
    val choice = saving
    if (choice != null && canSave) {
        Label(if (choice == MindFeedback.SAMPLE) "存为偏好参考？" else "记住这次回答？", Modifier.semantics { heading() }, size = 18, strong = true)
        Passage(remember(reply.text) { presentAnswer(reply.text).readable.prefixSafely(2000) })
        Label(if (choice == MindFeedback.SAMPLE) "仅作本稿表达偏好参考，不计入本人文风。今后提问可能发给模型。"
            else "保存到本稿，相关内容以后可能随问题发给模型。请先核对隐私信息。", size = 14, color = colors.muted)
        PrimaryAction("确认保存", Modifier.fillMaxWidth().padding(top = 12.dp)) { send(choice, confirmed = true) }
        Action("返回反馈") { saving = null }
        return
    }
    if (desk.page == Page.FEEDBACK) Label("反馈与收藏", Modifier.semantics { heading() }, size = 18, strong = true)
    AnswerPreview(remember(reply) { reply.shortAnswer() })
    if (canLearn) {
        val votes = listOf(MindFeedback.LIKE, MindFeedback.TOO_LONG, MindFeedback.WRONG_FACT)
        SettingsSegments(listOf("喜欢", "说得太长", "事实不对"), votes.indexOfFirst { it == latest?.meaning }) { send(votes[it]) }
    } else Label("这次回答不参与学习，无法记录偏好或记忆。", Modifier.padding(top = 8.dp), size = 14, color = colors.muted)
    LeafGroup {
        if (!reply.streaming) LeafMenu(if (reply.favorite) "取消收藏" else "收藏这条回答", "star") {
            desk.gesture(reply, ReplyGesture.COLLECT)
        }
        if (allowed(MindFeedback.REWRITE)) LeafMenu("换一句", "refresh") { send(MindFeedback.REWRITE) }
        LeafMenu("记住我的偏好", "person", "查看、修改或删除偏好。") { desk.openCompanion() }
        if (canLearn) LeafMenu("刚才别打扰我", "moon", "移除这条回答，暂停主动回应 90 秒。") { send(MindFeedback.DISMISS) }
    }
    if (canLearn) {
        FlowRow {
            Action("不喜欢") { send(MindFeedback.DISLIKE) }
            Action("文风不合") { send(MindFeedback.WRONG_STYLE) }
            Action("用途不对") { send(MindFeedback.WRONG_INTENT) }
        }
        if (canSave) {
            FlowRow {
                Action("记住", chosen = true) { send(MindFeedback.REMEMBER) }
                Action("存为偏好参考", chosen = true) { send(MindFeedback.SAMPLE) }
            }
            Label("保存到本稿后，相关片段可供模型参考。", size = 13, color = colors.muted)
        } else if (!state.memory) Label("已暂停记忆。", size = 13, color = colors.muted)
    }
    FlowRow {
        listOf("展开讲" to MindFeedback.MORE, "查证" to MindFeedback.VERIFY,
            "删除" to MindFeedback.DELETE).forEach { (label, vote) ->
            Action(label, enabled = allowed(vote)) { send(vote) }
        }
    }
    val token = desk.feedbackInput
    Entry(token, "输入反馈符号", Modifier.fillMaxWidth()) { desk.feedbackInput = it.takeIf { value -> value.length <= 3 }.orEmpty() }
    val vote = feedbackSymbol(token)
    Label(when {
        token.isNotEmpty() && vote == null -> "没有识别出这个反馈符号。"
        token.isNotEmpty() && vote != null && !allowed(vote) -> "这次回答无法使用该反馈。"
        else -> "++ 喜欢   +++ 偏好参考   -- 不喜欢   --- 删除\n?? 追问   !! 查证   ~~ 换写   ^^ 记住"
    }, Modifier.padding(top = 6.dp), size = 13, color = colors.muted)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Action("应用反馈", chosen = true, enabled = vote != null && allowed(vote)) {
            if (vote != null && desk.feedbackInput == token) send(vote)
        }
        Action("撤销反馈", enabled = canLearn && latest != null && latest.kind !in setOf(MindFeedback.ACCEPT, MindFeedback.OPEN)) {
            if (desk.active?.id == reply.id && latest != null &&
                desk.mind.state.value.feedback.lastOrNull { it.decisionId == reply.id }?.id == latest.id) {
                desk.mind.undoFeedback(reply.id)
                desk.notice("已撤销反馈")
            }
        }
    }
    Label("符号只在这里生效，正文中的标点不变。", size = 13, color = colors.muted)
}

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.editor.ReplyGesture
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
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

private const val REPLACEMENT = "[替换原句]"
private val replacementLine = Regex("(?m)^[ \\t]*\\[替换原句\\][ \\t]*\\r?$")

/** The model must explicitly separate prose from the proposed replacement. Never infer it from quotes. */
internal fun Reply.editCandidate(): String? {
    if (start < 0 || end <= start || streaming || error.isNotBlank() || "```" in text) return null
    val marker = replacementLine.find(text) ?: return null
    if (text.indexOf(REPLACEMENT) != text.lastIndexOf(REPLACEMENT)) return null
    return text.substring(marker.range.last + 1).trim().ifBlank { null }
}

private fun Reply.prompt() = if (start >= 0 && instruction.isNotBlank()) instruction else question

private fun Desk.askAgain(item: Reply) {
    val current = paper
    if (item.start >= 0 && !item.matchesOriginal(current)) {
        notice("原句已变化，请重新选取。")
        return
    }
    val base = if (item.start >= 0) current.copy(selection = item.end) else current
    ask(item.question, base = base, action = item.instruction, start = item.start, end = item.end) ?: return
    show(1, .56f)
    classicPanel = true
}

@Composable
internal fun AnswerPanel(desk: Desk, modifier: Modifier, draft: MutableState<String>, compactHome: Boolean = false) {
    val selected = desk.quote
    val reply = desk.active?.takeUnless { it.waiting || selected != null }
    if (selected != null) {
        Column(modifier.verticalScroll(rememberScrollState())) {
            AnswerComposer(desk, draft, null)
        }
        return
    }
    if (compactHome) {
        AnswerComposer(desk, draft, reply, modifier, singleLine = true)
        return
    }
    val colors = Ink.current
    val paper = desk.paper
    var history by remember(paper.id, reply?.id) { mutableStateOf(false) }
    val offline by desk.engine.offline.collectAsState()
    val motion = desk.options.motion && ValueAnimator.areAnimatorsEnabled()
    BackHandler(history && desk.pane == 1 && desk.page == Page.WRITE) { history = false }
    BoxWithConstraints(modifier) {
        // Keep the composer mounted while the IME changes the available height.
        val minimum = 142.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val room = if (constraints.hasBoundedHeight) maxOf(maxHeight, minimum) else minimum
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), enabled = maxHeight < minimum)
            .height(room).padding(bottom = 6.dp)) {
            val reading = Modifier.fillMaxWidth().weight(1f)
            if (history) {
                val previous = remember(paper.replies) { paper.replies.asReversed().filterNot { it.chat } }
                LazyColumn(reading) {
                    item(key = "return", contentType = "return") {
                        Action("返回回答", chosen = true) { history = false }
                    }
                    items(previous, key = { "reply:${it.id}" }, contentType = { "exchange" }) { item ->
                        Column(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(role = Role.Button) {
                            desk.focused = item.id
                            history = false
                        }.padding(vertical = 11.dp)) {
                            Label(item.prompt().ifBlank { "这段话" }, size = 15, lines = 2,
                                color = if (item.id == reply?.id) colors.accent else colors.ink)
                            Label(item.preview.ifBlank { item.error }.take(180), size = 14, lines = 2, color = colors.muted)
                        }
                    }
                }
            } else {
                val scroll = key(paper.id, reply?.id) { rememberScrollState() }
                Column(reading.verticalScroll(scroll).padding(horizontal = 5.dp, vertical = 4.dp)) {
                    when {
                        reply != null -> key(reply.id) { Exchange(desk, reply, motion) { history = true } }
                        else -> {
                            if (desk.options.quiet) Action("恢复陪伴", chosen = true) {
                                desk.configure(desk.options.copy(quiet = false))
                            }
                            if (offline) Label("完全离线中，仍可写作和设置本地提醒。", color = colors.muted, size = 14)
                            if (!desk.options.quiet && !offline) WaitingPen(motion && desk.options.breathing, "等你开口")
                            CompanionLinks(desk)
                        }
                    }
                }
            }
            AnswerComposer(desk, draft, reply, Modifier.heightIn(max = room - 54.dp))
        }
    }
}

@Composable
private fun WaitingPen(motion: Boolean, label: String) {
    val opacity = if (motion) rememberInfiniteTransition(label = "replyCursor").animateFloat(
        initialValue = .36f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1325, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "replyBreath",
    ) else null
    Box(Modifier.fillMaxWidth().height(46.dp).semantics { contentDescription = label }, contentAlignment = Alignment.CenterStart) {
        Box(Modifier.width(2.dp).height(21.dp).graphicsLayer {
            alpha = opacity?.value ?: 1f
            scaleY = .86f + .14f * alpha
        }.background(Ink.current.partner, CircleShape))
    }
}

@Composable
private fun Passage(text: String) {
    val tint = Ink.current.partner
    SelectionContainer {
        BasicText(text, Modifier.fillMaxWidth().padding(vertical = 14.dp).drawBehind {
            val x = 1.2.dp.toPx()
            drawLine(tint, Offset(x, 5.dp.toPx()), Offset(x, size.height - 5.dp.toPx()), x * 2, StrokeCap.Round)
        }.padding(start = 14.dp), style = TextStyle(color = tint, fontSize = 18.sp,
            lineHeight = 31.5.sp, fontFamily = FontFamily.Serif))
    }
}

@Composable
private fun PrimaryAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = Ink.current
    Box(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
        .clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp)
        .background(colors.accent, RoundedCornerShape(22.dp)).padding(horizontal = 22.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center) {
        Label(text, color = colors.paper, size = 15)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Exchange(desk: Desk, reply: Reply, motion: Boolean, openHistory: () -> Unit) {
    val colors = Ink.current
    var more by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val candidate = remember(reply.text, reply.streaming, reply.error, reply.start, reply.end) { reply.editCandidate() }
    val selected = reply.start >= 0
    val changed = reply.stale || selected && !reply.matchesOriginal(desk.paper)
    val prompt = reply.prompt()
    val hasHistory = desk.paper.replies.any { !it.chat && it.id != reply.id }
    BackHandler(more && desk.pane == 1 && desk.page == Page.WRITE) { more = false }
    if (reply.replyingTo.isNotBlank() && hasHistory) {
        val prior = desk.paper.replies.find { it.id == reply.replyingTo && !it.chat }
        if (prior != null) PreviousExchange(prior)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val toggle = selected || prompt.length > 20 || '\n' in prompt
        Box(Modifier.weight(1f).heightIn(min = 48.dp).then(if (toggle) Modifier.clickable(role = Role.Button,
            onClickLabel = if (expanded) "收起" else "展开原文") { expanded = !expanded } else Modifier),
            contentAlignment = Alignment.CenterStart) {
            Label(prompt, color = colors.muted, size = 15, lines = if (expanded || !toggle) Int.MAX_VALUE else 2)
        }
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { more = !more },
            contentAlignment = Alignment.Center) {
            Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.More), contentDescription = if (more) "收起操作" else "更多操作",
                modifier = Modifier.size(21.dp), tint = colors.muted)
        }
    }
    if (selected && (expanded || more)) Label(reply.question, Modifier.padding(bottom = 10.dp), size = 14, color = colors.muted)
    if (more) {
        FlowRow {
            if (hasHistory) Action("之前的交流", click = openHistory)
            Action("参考范围") { desk.show(2, .94f) }
            Action("选择模型") { desk.show(0, .94f) }
            if (!reply.streaming) {
                if (candidate != null && !reply.accepted && !changed) {
                    Action("对照原句") { desk.focused = reply.id; desk.page = Page.REPLACE }
                    Action("另起一段") { desk.accept(reply) }
                }
                Action(if (reply.favorite) "取消收藏" else "收藏") { desk.gesture(reply, ReplyGesture.COLLECT) }
                Action("反馈") { desk.gesture(reply, ReplyGesture.MENU) }
                Action("移除") { desk.remove(reply) }
            }
        }
        CompanionLinks(desk)
    }
    if (reply.accepted) Label("已写进正文", color = colors.accent, size = 13)
    else if (changed) Label("原句已变化，以下是之前的回答。", color = colors.accent, size = 13)
    if (reply.streaming && reply.text.isBlank()) {
        var visible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(220); visible = true }
        if (visible) WaitingPen(motion && desk.options.breathing, "正在回答") else Spacer(Modifier.height(46.dp))
    }
    if (!selected && reply.preview.isNotBlank() && !reply.text.trimStart().startsWith(reply.preview) &&
        !reply.text.contains("```mean", ignoreCase = true) && reply.text.isNotEmpty()) {
        Label("即时回答", color = colors.accent)
        Label(reply.preview, Modifier.padding(vertical = 8.dp))
        Label("进一步研究 · 请对照核实", color = colors.accent)
    }
    val plain = remember(reply.text) { !formattedAnswer.containsMatchIn(reply.text) }
    if (selected && "```" !in reply.text) {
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
    } else AnswerBody(reply.id, reply.text, reply.streaming, motion) { desk.insert(it, reply.id) }
    if (reply.error.isNotBlank()) Label(reply.error, Modifier.padding(vertical = 8.dp), color = colors.accent)
    SourceLinks(desk, reply)
    if (!reply.streaming) ReplyActions(desk, reply, candidate, changed, more)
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
        }, style = TextStyle(fontFamily = FontFamily.Serif, fontSize = 17.sp, lineHeight = 30.sp, color = colors.ink),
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
        .padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (open) Label(prior.prompt(), size = 15, color = colors.muted)
        BasicText(previous, style = TextStyle(fontFamily = FontFamily.Serif, color = colors.accent,
            fontSize = 16.sp, lineHeight = 27.sp), maxLines = if (open) Int.MAX_VALUE else 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplyActions(desk: Desk, reply: Reply, candidate: String?, changed: Boolean, more: Boolean) {
    val context = LocalContext.current
    val colors = Ink.current
    if (!more && reply.start < 0 && !reply.suggestion && reply.error.isBlank()) return
    val presentation = remember(reply.text) { presentAnswer(reply.text) }
    val content = candidate ?: presentation.readable.replace(REPLACEMENT, "").trim()
    val editable = !reply.accepted && reply.error.isBlank() && !changed && content.isNotBlank()
    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (editable && presentation.card == null) {
            if (candidate != null) PrimaryAction("替换原句") { desk.accept(reply, replace = true) }
            else if (reply.start < 0) PrimaryAction("写进正文") { desk.accept(reply) }
        }
        if (!changed && reply.question.isNotBlank()) {
            Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) { desk.askAgain(reply) }
                .padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Refresh), contentDescription = null,
                    modifier = Modifier.size(17.dp), tint = colors.muted)
                Label(if (reply.error.isBlank()) "再答" else "重试", size = 14, color = colors.muted)
            }
        }
        if (content.isNotBlank()) {
            Spacer(Modifier.weight(1f))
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
        Action("人格与记忆") { desk.page = Page.PERSONALITY }
        Action("思想回声") {
            val origin = desk.paper
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { desk.library.echoes(origin) }.getOrDefault(emptyList()) }
                if (desk.paper.id == origin.id && desk.page == Page.WRITE) {
                    desk.echoes = result
                    desk.page = Page.ECHOES
                }
            }
        }
        Action("开始与权限") { desk.page = Page.SETUP }
    }
}

@Composable
private fun SourceLinks(desk: Desk, reply: Reply) {
    val context = LocalContext.current
    if (reply.sources.isEmpty()) return
    Label("来源 · ${reply.sources.size}", Modifier.padding(top = 14.dp), size = 13, color = Ink.current.muted)
    reply.sources.forEachIndexed { index, source ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
            if (desk.files.openSource(desk.paper.id, source)) desk.show(3, .92f)
            else {
                val link = Regex("https?://[^\\s)]+", RegexOption.IGNORE_CASE).find(source)?.value
                if (link == null || desk.engine.offline.value) desk.notice("来源不可用或已离线")
                else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                    .onFailure { desk.notice("无法打开来源") }
            }
        }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label("${index + 1}", color = Ink.current.muted, size = 14)
            Label(source.take(144), Modifier.weight(1f), color = Ink.current.accent, size = 14, lines = 3)
        }
    }
}

@Composable
internal fun ContextPanel(desk: Desk, modifier: Modifier) {
    val p = desk.options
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
        desk.show(1, .56f)
        desk.classicPanel = true
    }
    val scroll = key(paper.id, selected?.id, reply?.id) { rememberScrollState() }
    Column(modifier.verticalScroll(scroll).padding(horizontal = 5.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("本次参考范围", Modifier.weight(1f).semantics { heading() }, size = 21, strong = true)
            CloseAnswerAction("回到提问", ::done)
        }
        Label(when {
            offline -> "已完全离线，联网回答暂停。"
            selected != null && !selected.matchesOriginal(paper) -> "原句有变化，请回到纸上重新选取。"
            selected != null && p.quiet -> "独写中。确认仅这一次后，选中的原句会随问题一起发送。"
            selected != null -> "选中的这一句会随问题一起发送。"
            limited -> "独写保护中，提问时不附加文稿、讨论或资料。"
            else -> "只参考相关片段。更改会沿用于之后的提问。"
        }, Modifier.padding(bottom = 8.dp), size = 14, color = colors.muted)
        if (selected != null && !offline && !limited) {
            Label("下方偏好也用于之后的提问。", size = 13, color = colors.muted)
        }
        SwitchPreference(title = "附近正文", summary = if (selected != null) "原句前后的段落" else "光标前后的段落",
            checked = !limited && p.contextLocal, enabled = !limited,
            onCheckedChange = { desk.configure(desk.options.copy(contextLocal = it)) })
        SwitchPreference(title = "本稿讨论", summary = "这篇文稿里最近的提问与回答",
            checked = !limited && p.contextHistory, enabled = !limited,
            onCheckedChange = { desk.configure(desk.options.copy(contextHistory = it)) })
        SwitchPreference(title = "作品资料", summary = if (paper.book.isNotBlank()) "《${paper.book}》里的人物与设定" else "同一作品下的人物与设定",
            checked = !limited && p.contextBook, enabled = !limited,
            onCheckedChange = { desk.configure(desk.options.copy(contextBook = it)) })
        if (chosen.isNotEmpty() && !limited) {
            PaperLink("已选 ${chosen.size} 份资料", if (pictures > 0) "含 $pictures 张原图，发送前可改为只读文字。" else "提问时会引用相关片段。") {
                desk.show(3, .94f)
            }
        }
        PrimaryAction("完成", Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp), ::done)
        if (reply != null) key(reply.id) {
            PaperSection("刚才为什么出现？")
            if (reply.reason.isNotBlank()) Label(reply.reason, color = colors.muted)
            val memories = remember(mind.memories, reply.memoryIds) { mind.memories.filter { it.id in reply.memoryIds } }
            for (memory in memories) {
                if (memory.visible(paper) && memory.source !in mind.blockedPapers && !limited) {
                    Label(memory.from, Modifier.padding(top = 12.dp), size = 13, color = colors.muted)
                    Passage(memory.text)
                    if (memory.paused) Label("已暂停引用", size = 13, color = colors.muted)
                    else Action("暂停引用这条记忆") { desk.mind.pauseMemory(memory.id) }
                }
            }
            SourceLinks(desk, reply)
            if (reply.details.isNotBlank()) {
                var expanded by remember { mutableStateOf(false) }
                PaperLink(if (expanded) "收起用量与记录" else "用量与记录", detail = reply.model) { expanded = !expanded }
                if (expanded) SelectionContainer {
                    Label(reply.details, Modifier.fillMaxWidth().padding(vertical = 10.dp), color = colors.muted, size = 14)
                }
            }
            if (!reply.streaming && !reply.stale && reply.question.isNotBlank()) {
                Action("按当前范围再答", chosen = true) { desk.askAgain(reply) }
            }
        }
        if (chosen.isEmpty() || limited) PaperLink("选择附件范围") { desk.show(3, .94f) }
        CompanionLinks(desk)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReplyDialog(desk: Desk) {
    val reply = desk.active
    val call = desk.pending
    fun dismiss() { desk.pending = null; desk.page = Page.WRITE }
    Dialog(onDismissRequest = ::dismiss) {
        Column(Modifier.fillMaxWidth().background(Ink.current.sheet, RoundedCornerShape(22.dp))
            .verticalScroll(rememberScrollState()).padding(20.dp)) {
            when {
                desk.page == Page.PERMISSION && call != null -> {
                    val quiet = desk.options.quiet && !call.once
                    Label(if (quiet) "独写中" else "允许这次任务申请工具？", size = 18, strong = true)
                    if (call.start >= 0 && call.instruction.isNotBlank()) Label(call.instruction, Modifier.padding(top = 10.dp))
                    Label(call.question, Modifier.padding(vertical = 10.dp), lines = 6)
                    if (quiet) {
                        Label("仅这一次会把明确提出的问题发给选定模型，之后继续独写。", color = Ink.current.muted)
                        Action("仅这一次", chosen = true) { dismiss(); desk.request(call.copy(once = true)) }
                        Action("恢复陪伴") { dismiss(); desk.configure(desk.options.copy(quiet = false)); desk.request(call) }
                    } else {
                        Label("实际调用前仍需逐项确认。", color = Ink.current.muted)
                        Action("允许申请", chosen = true) { dismiss(); desk.request(call.copy(tools = true)) }
                        Action("只用文字回答") {
                            dismiss(); desk.request(call.copy(decision = call.decision.copy(intent = MindIntent.DISCUSS)))
                        }
                    }
                }
                desk.page == Page.REPLACE && reply != null -> {
                    val candidate = reply.editCandidate()
                    Label("原文", color = Ink.current.accent); Label(reply.question)
                    if (candidate != null && reply.matchesOriginal(desk.paper) && !reply.accepted) {
                        Passage(candidate)
                        PrimaryAction("替换原句") { desk.accept(reply, replace = true) }
                    } else Label("选区或建议已变化，原文已保留。", color = Ink.current.muted)
                }
                reply != null -> {
                    Label(reply.reason.ifBlank { "这次回应" }, strong = true)
                    FlowRow {
                        listOf("喜欢" to MindFeedback.LIKE, "文风样本" to MindFeedback.SAMPLE, "太长" to MindFeedback.TOO_LONG,
                            "文风不合" to MindFeedback.WRONG_STYLE, "刚才别打扰我" to MindFeedback.DISMISS,
                            "换写" to MindFeedback.REWRITE, "查证" to MindFeedback.VERIFY,
                            "记住" to MindFeedback.REMEMBER, "删除" to MindFeedback.DELETE).forEach { (name, vote) ->
                            Action(name) { desk.feedback(reply, vote) }
                        }
                    }
                    Entry(desk.feedbackInput, "++  +++  --  ---  ??  !!  ~~  ^^", Modifier.fillMaxWidth()) {
                        desk.feedbackInput = it.take(3)
                    }
                    LaunchedEffect(desk.feedbackInput) {
                        feedbackSymbol(desk.feedbackInput)?.let {
                            delay(380); desk.feedbackInput = ""; desk.feedback(reply, it)
                        }
                    }
                }
            }
            Action("取消", click = ::dismiss)
        }
    }
}

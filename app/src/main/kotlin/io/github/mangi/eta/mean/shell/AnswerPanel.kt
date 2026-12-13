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
import androidx.compose.ui.window.DialogProperties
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
        Column(modifier.verticalScroll(key(selected.id) { rememberScrollState() })) {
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
        val minimum = 82.dp + 28.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val room = if (constraints.hasBoundedHeight) maxOf(maxHeight, minimum) else minimum
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState(), enabled = maxHeight < minimum)
            .height(room)) {
            val reading = Modifier.fillMaxWidth().weight(1f)
            if (history) {
                val previous = remember(paper.replies) { paper.replies.asReversed().filterNot { it.chat } }
                LazyColumn(reading, contentPadding = PaddingValues(bottom = 8.dp)) {
                    item(key = "return", contentType = "return") {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Label("本稿对话", Modifier.weight(1f).semantics { heading() }, size = 17, strong = true)
                            CloseAnswerAction("返回回答") { history = false }
                        }
                    }
                    items(previous, key = { "reply:${it.id}" }, contentType = { "exchange" }) { item ->
                        val current = item.id == reply?.id
                        Column(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(12.dp))
                            .then(if (current) Modifier.background(colors.field) else Modifier).clickable(role = Role.Button) {
                            desk.focused = item.id
                            history = false
                        }.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Label(item.prompt().ifBlank { "这段话" }, size = 15, lines = 2, strong = current)
                            val summary = remember(item.text, item.preview, item.error) {
                                item.preview.ifBlank { item.error }.ifBlank { presentAnswer(item.text).readable }
                                    .replace(REPLACEMENT, "").trim().take(180)
                            }
                            if (summary.isNotBlank() || item.streaming) Label(summary.ifBlank { "正在回答…" }, size = 14, lines = 2, color = colors.muted)
                        }
                    }
                }
            } else {
                val scroll = key(paper.id, reply?.id) { rememberScrollState() }
                Column(reading.verticalScroll(scroll).padding(horizontal = 2.dp, vertical = 4.dp)) {
                    when {
                        reply != null -> key(reply.id) { Exchange(desk, reply, motion) { history = true } }
                        else -> {
                            StartConversation(desk, offline, motion)
                        }
                    }
                }
            }
            AnswerComposer(desk, draft, reply, Modifier.heightIn(max = room - 48.dp).padding(top = 6.dp))
        }
    }
}

@Composable
private fun StartConversation(desk: Desk, offline: Boolean, motion: Boolean) {
    val colors = Ink.current
    val mind by desk.mind.state.collectAsState()
    var more by remember(desk.paper.id) { mutableStateOf(false) }
    BackHandler(more && desk.page == Page.WRITE && desk.pane == 1) { more = false }
    val expressive = mind.ready && mind.expressive && !desk.options.quiet && !desk.paper.privateEdits
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!desk.options.quiet) WaitingPen(motion && !offline && desk.options.breathing, "伙伴光标")
        Column(Modifier.weight(1f)) {
            Label(when {
                desk.options.quiet -> "独写中"
                desk.listening -> "只陪着"
                expressive -> mind.name
                else -> "写作伙伴"
            }, Modifier.semantics { heading() }, size = 18, strong = true, lines = 2)
            if (expressive) Label("今天${mind.mood}", size = 14, color = colors.partner)
        }
        MoreButton(more) { more = !more }
    }
    if (offline) Label("已离线，仍可安排本地提醒。", Modifier.padding(vertical = 8.dp), color = colors.muted, size = 14)
    if (desk.options.quiet) {
        Label("发送前会先确认。", color = colors.muted, size = 14)
        Action("恢复陪伴", chosen = true) { desk.configure(desk.options.copy(quiet = false)) }
    }
    if (more) CompanionLinks(desk)
    else if (desk.listening) Action("恢复回应", chosen = true) { desk.resumeListeningMode() }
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
        animationSpec = infiniteRepeatable(tween(1325, easing = FastOutSlowInEasing), RepeatMode.Reverse),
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
private fun Passage(text: String) {
    val tint = Ink.current.partner
    SelectionContainer {
        BasicText(text, Modifier.fillMaxWidth().padding(vertical = 14.dp).drawBehind {
            val x = 1.2.dp.toPx()
            drawLine(tint, Offset(x, 5.dp.toPx()), Offset(x, size.height - 5.dp.toPx()), x * 2, StrokeCap.Round)
        }.padding(start = 12.dp), style = TextStyle(color = tint, fontSize = 17.sp,
            lineHeight = 29.sp, fontFamily = FontFamily.Serif))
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
        val toggle = selected || prompt.length > 10 || '\n' in prompt
        Box(Modifier.weight(1f).heightIn(min = 48.dp).then(if (toggle) Modifier.clickable(role = Role.Button,
            onClickLabel = if (expanded) "收起" else "展开原文") { expanded = !expanded } else Modifier),
            contentAlignment = Alignment.CenterStart) {
            Label(prompt.ifBlank { "这段话" }, Modifier.padding(vertical = 6.dp), color = colors.ink, size = 15,
                strong = true, lines = if (expanded || !toggle) Int.MAX_VALUE else 2)
        }
        if (hasHistory) Action("历史", click = openHistory)
        MoreButton(more) { more = !more }
    }
    if (selected && prompt != reply.question && (expanded || more)) Label(reply.question, Modifier.padding(bottom = 10.dp), size = 14, color = colors.muted)
    if (more) {
        FlowRow(Modifier.fillMaxWidth().background(colors.field, RoundedCornerShape(12.dp)).padding(4.dp)) {
            Action("参考范围") { desk.show(2, .94f) }
            Action("选择模型") { desk.show(0, .94f) }
            if (!reply.streaming) {
                if (candidate != null && !reply.accepted && !changed) {
                    Action("对照原句") { desk.focused = reply.id; desk.page = Page.REPLACE }
                    Action("另起一段") { desk.accept(reply) }
                }
                Action(if (reply.favorite) "取消收藏" else "收藏") { desk.gesture(reply, ReplyGesture.COLLECT) }
                Action("移除") { desk.remove(reply) }
            }
        }
        CompanionLinks(desk)
    }
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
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
    if (!reply.streaming) ReplyActions(desk, reply, candidate, changed)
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
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(colors.field).clickable(role = Role.Button,
        onClickLabel = if (open) "收起上一次交流" else "展开上一次交流") { open = !open }
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (open) Label(prior.prompt(), size = 14, strong = true)
        BasicText(previous, style = TextStyle(fontFamily = FontFamily.Serif, color = colors.muted,
            fontSize = 14.sp, lineHeight = 22.sp), maxLines = if (open) Int.MAX_VALUE else 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplyActions(desk: Desk, reply: Reply, candidate: String?, changed: Boolean) {
    val context = LocalContext.current
    val colors = Ink.current
    val presentation = remember(reply.text) { presentAnswer(reply.text) }
    val content = candidate ?: presentation.readable.replace(REPLACEMENT, "").trim()
    val editable = !reply.accepted && reply.error.isBlank() && !changed && content.isNotBlank()
    if (editable && presentation.card == null) {
        val button = Modifier.fillMaxWidth().padding(top = 4.dp)
        if (candidate != null) PrimaryAction("替换原句", button) { desk.accept(reply, replace = true) }
        else if (reply.start < 0) PrimaryAction("写进正文", button) { desk.accept(reply) }
    }
    FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!changed && reply.question.isNotBlank()) {
            Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) { desk.askAgain(reply) }
                .padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Refresh), contentDescription = null,
                    modifier = Modifier.size(17.dp), tint = colors.muted)
                Label(if (reply.error.isBlank()) "再答" else "重试", size = 14, color = colors.muted)
            }
        }
        Action("反馈") { desk.gesture(reply, ReplyGesture.MENU) }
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
                val result = withContext(Dispatchers.IO) { runCatching { desk.library.echoes(origin) }.getOrDefault(emptyList()) }
                if (desk.paper.id == origin.id && desk.page == Page.WRITE) {
                    desk.echoes = result
                    desk.openPage(Page.ECHOES)
                }
            }
        }
        Action("开始与权限") { desk.openPage(Page.SETUP) }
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
        desk.show(1, .56f)
        desk.classicPanel = true
    }
    val scroll = key(paper.id, selected?.id, reply?.id) { rememberScrollState() }
    Column(modifier.verticalScroll(scroll).padding(horizontal = 2.dp, vertical = 2.dp)) {
        PaperLink("资料与共读", when {
            limited -> "独写保护中，本次不附加资料"
            chosen.isEmpty() -> "添加图片、文件或链接"
            pictures > 0 -> "纸面与共读共用 ${chosen.size} 份资料，含 $pictures 张压缩图片，可改为只读文字"
            else -> "纸面与共读共用 ${chosen.size} 份资料，将引用相关片段"
        }) {
            keyboard?.hide()
            desk.show(3, .94f)
        }
        PaperSection("本次参考范围")
        Label(when {
            offline -> "已完全离线，联网回答暂停。"
            selected != null && !selected.matchesOriginal(paper) -> "原句有变化，请回到纸上重新选取。"
            selected != null && p.quiet -> "独写中。确认仅这一次后，选中的原句会随问题一起发送。"
            selected != null && limited -> "仅发送选中的原句和问题，不附加其他内容。"
            selected != null -> "选中的原句会随问题发送。下方开关只对本次提问生效。"
            limited -> "独写保护中，提问时不附加文稿、讨论或资料。"
            else -> "下方开关仅用于下一次提问，不改变默认设置。"
        }, Modifier.padding(bottom = 8.dp), size = 14, color = colors.muted)
        SwitchPreference(title = "附近正文", summary = if (selected != null) "原句前后的段落" else "光标前后的段落",
            checked = !limited && p.contextLocal, enabled = !limited,
            onCheckedChange = { desk.updateQuestionOptions(desk.questionOptions.copy(contextLocal = it)) })
        SwitchPreference(title = "本稿讨论", summary = "最近三轮相关问答",
            checked = !limited && p.contextHistory, enabled = !limited,
            onCheckedChange = { desk.updateQuestionOptions(desk.questionOptions.copy(contextHistory = it)) })
        val linked = paper.book.isNotBlank()
        SwitchPreference(title = "作品资料", summary = if (linked) "《${paper.book}》的人物与设定" else "本稿尚未关联作品",
            checked = !limited && linked && p.contextBook, enabled = !limited && linked,
            onCheckedChange = { desk.updateQuestionOptions(desk.questionOptions.copy(contextBook = it)) })
        if (!limited && p != desk.options) Action("恢复默认范围", click = desk::resetScope)
        PrimaryAction("回到提问", Modifier.fillMaxWidth().padding(top = 12.dp), ::done)
        if (reply != null) key(reply.id) {
            PaperSection("上次回答")
            if (reply.reason.isNotBlank()) Label(reply.reason, color = colors.muted)
            val memories = remember(mind.memories, reply.memoryIds) { mind.memories.filter { it.id in reply.memoryIds } }
            for (memory in memories) {
                if (memory.visible(paper) && memory.source !in mind.blockedPapers && !limited && mind.enabled(paper)) {
                    Label(memory.from, Modifier.padding(top = 12.dp), size = 13, color = colors.muted)
                    Passage(memory.text)
                    if (memory.paused || !mind.memory) Label("已暂停引用", size = 13, color = colors.muted)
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
        PaperLink("人格与记忆", if (mind.enabled(paper) && mind.memory && !limited) "管理可引用的记忆" else "本稿已暂停引用") {
            desk.openPage(Page.PERSONALITY)
        }
    }
}

@Composable
internal fun ReplyDialog(desk: Desk) {
    val reply = desk.active
    val call = desk.pending
    val colors = Ink.current
    fun dismiss() {
        desk.pending = null
        desk.feedbackInput = ""
        desk.page = Page.WRITE
    }
    Dialog(onDismissRequest = ::dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(24.dp)
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(16.dp).clip(shape)
            .background(colors.sheet).border(1.dp, colors.line, shape)
            .verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp)) {
            when {
                desk.page == Page.PERMISSION && call != null -> {
                    val quiet = desk.options.quiet && !call.once
                    Label(if (quiet) "独写中" else "允许这次任务申请工具？", Modifier.semantics { heading() }, size = 18, strong = true)
                    if (call.instruction.isNotBlank() && call.instruction != CONTINUE_DISCUSSION && call.instruction != call.question) {
                        Label(call.instruction, Modifier.padding(top = 10.dp))
                    }
                    var full by remember(call.decision.id) { mutableStateOf(false) }
                    Label(call.question, Modifier.fillMaxWidth().padding(vertical = 10.dp)
                        .background(colors.field, RoundedCornerShape(12.dp)).clickable(role = Role.Button,
                            onClickLabel = if (full) "收起" else "查看全文") { full = !full }.padding(12.dp),
                        lines = if (full) Int.MAX_VALUE else 6)
                    if (quiet) {
                        Label(if (call.start >= 0) "仅发送这次提问和选中的原句，之后继续独写。"
                            else "仅发送上方内容，之后继续独写。", color = colors.muted, size = 14)
                        PrimaryAction("仅这一次", Modifier.fillMaxWidth().padding(top = 12.dp)) { dismiss(); desk.request(call.copy(once = true)) }
                        Action("恢复陪伴并发送", Modifier.fillMaxWidth()) { dismiss(); desk.configure(desk.options.copy(quiet = false)); desk.request(call) }
                    } else {
                        Label("实际调用前仍需逐项确认。", color = colors.muted, size = 14)
                        PrimaryAction("允许申请", Modifier.fillMaxWidth().padding(top = 12.dp)) { dismiss(); desk.request(call.copy(tools = true)) }
                        Action("只用文字回答", Modifier.fillMaxWidth()) {
                            dismiss(); desk.request(call.copy(decision = call.decision.copy(intent = MindIntent.DISCUSS)))
                        }
                    }
                }
                desk.page == Page.REPLACE && reply != null -> {
                    val candidate = reply.editCandidate()
                    Label("原文", Modifier.semantics { heading() }.padding(bottom = 8.dp), strong = true)
                    Label(reply.question)
                    if (candidate != null && reply.matchesOriginal(desk.paper) && !reply.accepted) {
                        PaperSection("建议改为")
                        Passage(candidate)
                        PrimaryAction("替换原句", Modifier.fillMaxWidth()) { desk.accept(reply, replace = true) }
                    } else Label("选区或建议已变化，原文已保留。", color = Ink.current.muted)
                }
                desk.page == Page.FEEDBACK && reply != null -> key(reply.id) { FeedbackActions(desk, reply) }
                else -> Label("内容已经变化，请返回文稿后重试。")
            }
            Action("取消", Modifier.fillMaxWidth(), click = ::dismiss)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedbackActions(desk: Desk, reply: Reply) {
    val state by desk.mind.state.collectAsState()
    val colors = Ink.current
    val canLearn = !desk.options.quiet && state.enabled(desk.paper) && state.learn &&
        state.encounters.any { it.id == reply.id && it.paper == desk.paper.id }
    val canSave = canLearn && state.memory && reply.text.isNotBlank() && !reply.streaming
    fun allowed(vote: MindFeedback) = when (vote) {
        MindFeedback.REMEMBER, MindFeedback.SAMPLE -> canSave
        MindFeedback.DELETE -> true
        MindFeedback.REWRITE, MindFeedback.MORE, MindFeedback.VERIFY -> !reply.streaming && reply.question.isNotBlank()
        else -> canLearn
    }
    fun send(vote: MindFeedback) {
        if (desk.page != Page.FEEDBACK || desk.active?.id != reply.id || !allowed(vote)) return
        desk.feedbackInput = ""
        desk.feedback(reply, vote)
    }
    Label("这次回答怎么样？", Modifier.semantics { heading() }, size = 18, strong = true)
    if (reply.reason.isNotBlank()) Label(reply.reason, Modifier.padding(top = 6.dp), size = 14, color = colors.muted)
    if (canLearn) {
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("喜欢" to MindFeedback.LIKE, "不喜欢" to MindFeedback.DISLIKE, "太长" to MindFeedback.TOO_LONG,
                "文风不合" to MindFeedback.WRONG_STYLE, "刚才别打扰我" to MindFeedback.DISMISS).forEach { (label, vote) ->
                Action(label, Modifier.background(colors.field, RoundedCornerShape(12.dp)), chosen = true) { send(vote) }
            }
        }
        Label("选「刚才别打扰我」会移除这条回答，并暂停主动回应。", Modifier.padding(top = 8.dp), size = 13, color = colors.muted)
        if (canSave) {
            FlowRow {
                Action("记住", chosen = true) { send(MindFeedback.REMEMBER) }
                Action("存为文风样本", chosen = true) { send(MindFeedback.SAMPLE) }
            }
            Label("保存到本稿后，相关片段可供模型参考。", size = 13, color = colors.muted)
        } else if (!state.memory) Label("已暂停记忆。", size = 13, color = colors.muted)
    } else Label("这次回答不参与学习，无法记录偏好或记忆。", Modifier.padding(top = 8.dp), size = 14, color = colors.muted)
    Spacer(Modifier.padding(top = 14.dp).fillMaxWidth().height(1.dp).background(colors.line))
    FlowRow {
        listOf("换写" to MindFeedback.REWRITE, "展开讲" to MindFeedback.MORE, "查证" to MindFeedback.VERIFY,
            "删除" to MindFeedback.DELETE).forEach { (label, vote) ->
            Action(label, enabled = allowed(vote)) { send(vote) }
        }
    }
    val token = desk.feedbackInput
    Entry(token, "输入反馈符号", Modifier.fillMaxWidth()) { desk.feedbackInput = it.takeIf { value -> value.length <= 3 }.orEmpty() }
    val vote = feedbackSymbol(token)
    Label(when {
        token.isNotEmpty() && vote != null && !allowed(vote) -> "这次回答无法使用该反馈。"
        else -> "++ 喜欢   +++ 文风样本   -- 不喜欢   --- 删除\n?? 追问   !! 查证   ~~ 换写   ^^ 记住"
    }, Modifier.padding(top = 6.dp), size = 13, color = colors.muted)
    if (vote != null && allowed(vote)) LaunchedEffect(reply.id, token, reply.streaming) {
        delay(380)
        if (desk.feedbackInput == token) send(vote)
    }
}

package io.github.mangi.eta.mean.shell

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnswerPanel(desk: Desk, modifier: Modifier, draft: MutableState<String>) {
    val reply = desk.active
    val options = desk.options
    val scope = rememberCoroutineScope()
    val paper = desk.paper
    var question by draft
    val offline by desk.engine.offline.collectAsState()
    val previous = paper.replies.filter { !it.chat }
    val scroll = key(reply?.id) { rememberScrollState() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(desk.focusChat) {
        if (desk.focusChat) {
            withFrameNanos { }
            focus.requestFocus()
            desk.focusChat = false
        }
    }
    Column(modifier.verticalScroll(scroll).padding(top = 6.dp, bottom = 14.dp)) {
        if (previous.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
            previous.asReversed().forEach { item -> PaperChoice(item.question.lineSequence().first().take(10).ifBlank { "片段" }, item.id == reply?.id) {
                desk.focused = item.id
            } }
        }
        if (reply == null || reply.waiting) {
            val persona by desk.mind.state.collectAsState()
            Label(when {
                offline -> "完全离线"
                options.quiet -> "独写中"
                else -> "在纸上输入 ${persona.alias} 提问"
            }, size = 17, strong = true)
            Label(when {
                offline -> "联网回答已暂停。仍可写作、查看旧稿和安排本地提醒。"
                options.quiet -> "已暂停自动回应与学习。"
                !options.automaticSend -> "写下问题，按回车发送。向下深拉底边可进入独写。"
                else -> "停笔时，伙伴可能在下一行回应。向下深拉底边可进入独写。"
            }, Modifier.padding(top = 5.dp), size = 14, color = Ink.current.muted)
            if (options.quiet) Action("恢复陪伴", chosen = true) { desk.configure(options.copy(quiet = false)) }
            else Action("开始与权限  ›", chosen = true) { desk.page = Page.SETUP }
        } else key(reply.id) {
            var expanded by remember { mutableStateOf(false) }
            if (reply.question.isNotBlank()) {
                val long = reply.question.length > 30 || '\n' in reply.question
                val toggle = if (long) Modifier.clickable(role = Role.Button) { expanded = !expanded } else Modifier
                Row(Modifier.fillMaxWidth().then(toggle)
                    .heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(reply.question, Modifier.weight(1f), size = 14, color = Ink.current.muted,
                        lines = if (expanded || !long) Int.MAX_VALUE else 2)
                    if (long) Label(if (expanded) "收起" else "展开", Modifier.padding(start = 10.dp), size = 13, color = Ink.current.accent)
                }
            }
            if (reply.stale) Label("基于修改前的原文", color = Ink.current.accent)
            if (reply.accepted) Label("已融入正文", color = Ink.current.accent, size = 13)
            if (reply.streaming && reply.text.isBlank()) {
                var visible by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { delay(220); visible = true }
                Column(Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                    if (visible) {
                        Label("正在书写…", size = 13, color = Ink.current.muted)
                        Box(Modifier.padding(top = 9.dp).fillMaxWidth(.68f).height(8.dp)
                            .background(Ink.current.line, RoundedCornerShape(4.dp)))
                    }
                }
            }
            if (reply.preview.isNotBlank() && !reply.text.startsWith(reply.preview) && reply.text.isNotEmpty()) {
                Label("即时回答", color = Ink.current.accent)
                Label(reply.preview, Modifier.padding(vertical = 8.dp))
                Label("进一步研究 · 请对照核实", color = Ink.current.accent)
            }
            AnswerBody(reply.id, reply.text, reply.streaming) { desk.insert(it, reply.id) }
            if (reply.error.isNotBlank()) Label(reply.error, Modifier.padding(vertical = 8.dp), color = Ink.current.accent)
            SourceLinks(desk, reply)
            FlowRow(Modifier.padding(top = 6.dp)) {
                if (reply.streaming) Action("停止", chosen = true) { desk.cancel(reply.id) }
                else {
                    if (!reply.accepted && reply.text.isNotBlank()) {
                        Action("融入正文", chosen = true) { desk.accept(reply) }
                        if (reply.start >= 0 && !reply.stale) Action("对照替换") { desk.page = Page.REPLACE }
                    }
                    Action(if (reply.favorite) "取消收藏" else "收藏") { desk.gesture(reply, ReplyGesture.COLLECT) }
                    Action("反馈") { desk.gesture(reply, ReplyGesture.MENU) }
                    Action("再答") { desk.ask(reply.question, action = reply.instruction) }
                    Action("移除") { desk.remove(reply) }
                }
            }
        }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Entry(question, if (reply == null || !options.contextHistory || paper.privateEdits || options.quiet) "写下问题…" else "继续追问…",
                Modifier.weight(1f).focusRequester(focus)) { question = it }
            Action("询问", chosen = true, enabled = question.isNotBlank()) {
                if (question.isNotBlank()) {
                    desk.ask(question, action = if (reply == null) "" else "请结合此前交流回答这次追问。")
                    question = ""
                }
            }
        }
        FlowRow {
            Action("人格与记忆") { desk.page = Page.PERSONALITY }
            Action("思想回声") {
                scope.launch {
                    desk.echoes = withContext(Dispatchers.IO) { runCatching { desk.library.echoes(paper) }.getOrDefault(emptyList()) }
                    desk.page = Page.ECHOES
                }
            }
            Action("附件与讨论") { desk.show(3, .78f) }
        }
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
    val reply = desk.active
    val offline by desk.engine.offline.collectAsState()
    Column(modifier.verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 16.dp)) {
        Label("下次提问的参考范围", size = 17, strong = true)
        Label(when {
            offline -> "完全离线中，联网回答已暂停。"
            p.quiet || desk.paper.privateEdits -> "这篇文稿受独写保护，提问时不会附上附近正文、讨论、作品或附件。"
            else -> "按需选取片段。更改范围不会影响已经发出的内容。"
        }, Modifier.padding(top = 5.dp, bottom = 6.dp), size = 14, color = Ink.current.muted)
        Flag("光标附近的正文", p.contextLocal) { desk.configure(p.copy(contextLocal = it)) }
        Flag("本稿近期讨论", p.contextHistory) { desk.configure(p.copy(contextHistory = it)) }
        Flag("当前作品资料", p.contextBook) { desk.configure(p.copy(contextBook = it)) }
        PaperLink("选择附件范围") { desk.show(3, .78f) }
        PaperLink("记忆与学习设置") { desk.page = Page.PERSONALITY }
        if (reply != null && !reply.waiting) {
            PaperSection("本次依据")
            if (reply.reason.isNotBlank()) Label(reply.reason, color = Ink.current.muted)
            if (reply.details.isNotBlank()) SelectionContainer {
                Label(reply.details, Modifier.fillMaxWidth().padding(vertical = 10.dp)
                    .background(Ink.current.field, RoundedCornerShape(14.dp)).padding(14.dp), size = 14)
            }
            for (memory in mind.memories.filter { it.id in reply.memoryIds }) {
                Label(memory.text, Modifier.padding(top = 10.dp), lines = 3)
                if (memory.paused) Label("已排除", size = 13, color = Ink.current.muted)
                else Action("排除这条记忆") { desk.mind.pauseMemory(memory.id) }
            }
            SourceLinks(desk, reply)
            if (!reply.streaming) Action("按当前范围再答", chosen = true) { desk.show(); desk.ask(reply.question, action = reply.instruction) }
        }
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
                    Label("原文", color = Ink.current.accent); Label(reply.question)
                    Label("建议", Modifier.padding(top = 12.dp), color = Ink.current.accent); Label(reply.text)
                    Action("确认替换选区", chosen = true) { desk.accept(reply, replace = true) }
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

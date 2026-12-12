package io.github.mangi.eta.mean.shell

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
internal fun AnswerPanel(desk: Desk, modifier: Modifier) {
    val reply = desk.active
    val options = desk.options
    val scope = rememberCoroutineScope()
    val paper = desk.paper
    var question by remember(paper.id) { mutableStateOf("") }
    val previous = paper.replies.filter { !it.chat }
    Column(modifier.verticalScroll(rememberScrollState())) {
        if (previous.size > 1) Row(Modifier.horizontalScroll(rememberScrollState())) {
            previous.asReversed().forEach { item -> Action(item.question.take(10).ifBlank { "片段" }, chosen = item.id == reply?.id) {
                desk.focused = item.id
            } }
        }
        if (reply == null || reply.waiting) {
            val persona by desk.mind.state.collectAsState()
            Label(if (options.quiet) "独写中" else "在纸上输入 ${persona.alias} 提问", size = 17, strong = true)
            Label(when {
                options.quiet -> "已暂停自动回应与学习。"
                !options.automaticSend -> "只在你主动提问时发送。下拉底边可进入独写。"
                else -> "写完问号稍停，伙伴会在下一行回应。向下深拉可进入独写。"
            },
                Modifier.padding(vertical = 8.dp), color = Ink.current.muted)
            if (options.quiet) Action("恢复陪伴", chosen = true) { desk.configure(options.copy(quiet = false)) }
            else Action("开始与权限  ›", chosen = true) { desk.page = Page.SETUP }
        } else key(reply.id) {
            Label(reply.question, Modifier.padding(vertical = 12.dp), size = 14, color = Ink.current.muted, lines = 4)
            if (reply.stale) Label("基于修改前的原文", color = Ink.current.accent)
            if (reply.streaming && reply.text.isBlank()) {
                var visible by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { delay(220); visible = true }
                if (visible) for (width in listOf(.96f, .82f, .45f)) {
                    Box(Modifier.padding(vertical = 6.dp).fillMaxWidth(width).height(10.dp)
                        .background(Ink.current.line, RoundedCornerShape(5.dp)))
                }
            }
            if (reply.preview.isNotBlank() && !reply.text.startsWith(reply.preview) && reply.text.isNotEmpty()) {
                Label("即时回答", color = Ink.current.accent)
                Label(reply.preview, Modifier.padding(vertical = 8.dp))
                Label("进一步研究 · 请对照核实", color = Ink.current.accent)
            }
            AnswerBody(reply.id, reply.text, reply.streaming) { desk.insert(it, reply.id) }
            if (reply.error.isNotBlank()) Label(reply.error, color = Ink.current.accent)
            SourceLinks(desk, reply)
            FlowRow {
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Entry(question, if (reply == null) "仅这次想问…" else "继续追问…", Modifier.weight(1f)) { question = it }
            Action("询问", chosen = true) {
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
    reply.sources.forEach { source ->
        Action(source.take(144), chosen = true) {
            if (desk.files.openSource(desk.paper.id, source)) desk.show(3, .92f)
            else {
                val link = Regex("https?://[^\\s)]+", RegexOption.IGNORE_CASE).find(source)?.value
                if (link == null || desk.engine.offline.value) desk.notice("来源不可用或已离线")
                else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                    .onFailure { desk.notice("无法打开来源") }
            }
        }
    }
}

@Composable
internal fun ContextPanel(desk: Desk, modifier: Modifier) {
    val p = desk.options
    val mind by desk.mind.state.collectAsState()
    val reply = desk.active
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label("下次请求包含", size = 17, strong = true)
        Flag("光标附近的正文", p.contextLocal) { desk.configure(p.copy(contextLocal = it)) }
        Flag("本稿近期讨论", p.contextHistory) { desk.configure(p.copy(contextHistory = it)) }
        Flag("当前作品资料", p.contextBook) { desk.configure(p.copy(contextBook = it)) }
        Action("选择附件范围", chosen = true) { desk.show(3, .78f) }
        if (reply != null) {
            Label("本次依据", size = 17, strong = true)
            Label(reply.reason, color = Ink.current.muted)
            if (reply.details.isNotBlank()) SelectionContainer { Label(reply.details) }
            for (memory in mind.memories.filter { it.id in reply.memoryIds }) {
                Label(memory.text, lines = 3)
                if (!memory.paused) Action("排除这条记忆") { desk.mind.pauseMemory(memory.id) }
            }
            SourceLinks(desk, reply)
            if (!reply.streaming) Action("按当前范围再答", chosen = true) { desk.show(); desk.ask(reply.question, action = reply.instruction) }
        }
        Action("记忆与学习设置") { desk.page = Page.PERSONALITY }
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

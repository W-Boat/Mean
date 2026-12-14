package io.github.mangi.eta.mean.shell

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.files.prefixSafely
import io.github.mangi.eta.mean.mind.MindIntent
import io.github.mangi.eta.mean.mind.wakeIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val purposes = listOf("讨论", "续写", "改写", "陪伴", "查证", "反驳", "润色", "翻译", "压缩", "扩写", "执行", "仿写")
private val examples = linkedMapOf(
    "短答" to "一个给自己。",
    "备选" to "一个给自己。\n大的那个留给窗外。",
    "反问" to "她在看谁？",
    "展开" to "先写她的手，再写窗外。\n让第二个圆先空着。",
)
private val styles = examples.keys.toList()

internal class AnswerDraftMode {
    var purpose by mutableStateOf("讨论")
    var style by mutableStateOf("短答")
    var selection by mutableStateOf<IntRange?>(null)
    var inlineSymbol by mutableStateOf("")
    var newQuestion by mutableStateOf(false)

    fun reset() {
        purpose = "讨论"
        style = "短答"
        selection = null
        inlineSymbol = ""
        newQuestion = false
    }

    fun instruction(): String {
        val styleHint = when (style) {
            "备选" -> "提供两至四个备选短句，使用 choices 卡，每行只有一个完整短句。"
            "反问" -> "用一句反问引导我继续想。"
            "展开" -> "分段展开说明。"
            else -> "简短回答。"
        }
        return "用途为$purpose。$styleHint"
    }
}

private val numberedChoice = Regex("^([1-4])[.、．)]\\s*(.+)$")

/** Only bounded, complete single alternatives are eligible for inline adoption. */
internal fun Reply.answerChoices(): List<String> {
    if (streaming || waiting || error.isNotBlank() || start >= 0 || chat || text.length !in 1..32768) return emptyList()
    val entries = if (text.contains("```mean", ignoreCase = true)) {
        val card = presentAnswer(text).card ?: return emptyList()
        if (card.kind != "choices" || card.rows.size !in 2..4) return emptyList()
        card.rows.map { it.singleOrNull()?.trim() ?: return emptyList() }
    } else {
        if ("备选" !in instruction && "备选" !in question) return emptyList()
        val rows = text.lineSequence().map(String::trim).filter(String::isNotEmpty).take(5).toList()
        if (rows.size !in 2..4) return emptyList()
        rows.mapIndexed { index, row ->
            val parts = numberedChoice.matchEntire(row)?.groupValues ?: return emptyList()
            if (parts[1] != (index + 1).toString()) return emptyList()
            parts[2].trim()
        }
    }
    return entries.takeIf { it.distinct().size == it.size && it.all { line ->
        line.isNotBlank() && line.length <= 512 && !reservedCardText.containsMatchIn(line) && '\n' !in line && '\r' !in line
    } }.orEmpty()
}

@Composable
internal fun MoonScene(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val resources = LocalResources.current
    val background by produceState<ImageBitmap?>(null, resources) {
        value = withContext(Dispatchers.IO) {
            ImageBitmap.imageResource(resources, R.drawable.mean_window).also { it.prepareToDraw() }
        }
    }
    val motion = (LocalIndication.current as? PaperPress)?.motion == true
    val drift = if (motion) rememberInfiniteTransition(label = "月亮").animateFloat(0f, 1f,
        infiniteRepeatable(tween(10_000), RepeatMode.Reverse), label = "月亮微移") else null
    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(Color(0xFF102C79))
        .testTag(if (background == null) "mean_window_loading" else "mean_window_ready")
        .clickable(role = Role.Button, onClickLabel = "从第一句试写", onClick = onClick)) {
        val small = maxWidth < 285.dp
        val wide = maxWidth >= 390.dp
        background?.let { image ->
            Image(image, null, alignment = BiasAlignment(0f, .22f),
                contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().drawWithCache {
                    val shade = Brush.horizontalGradient(listOf(Color(0xBC071339), Color.Transparent), endX = size.width * .95f)
                    val radius = minOf(size.width * .072f, 20.dp.toPx()).coerceAtLeast(1f)
                    val moon = Offset(size.width * .91f - radius, size.height * .18f + radius)
                    val glow = Brush.radialGradient(listOf(Color(0x75FFE4AD), Color.Transparent), moon, radius * 3.8f)
                    val light = Brush.radialGradient(listOf(Color(0xFFFFFCEC), Color(0xFFFFEFAD), Color(0xFFFFC856)),
                        moon - Offset(radius * .22f, radius * .44f), radius * 1.6f)
                    onDrawWithContent {
                        drawContent()
                        drawRect(shade)
                        translate(top = 5.dp.toPx() * (drift?.value ?: 0f)) {
                            drawCircle(glow, radius * 3.8f, moon)
                            drawCircle(light, radius, moon)
                        }
                    }
                })
        }
        Column(Modifier.fillMaxWidth().heightIn(min = if (wide) 171.dp else 126.dp)
            .padding(if (small) 15.dp else 19.dp), verticalArrangement = Arrangement.Center) {
            BasicText("给月亮留扇窗", Modifier.fillMaxWidth(.78f), style = TextStyle(fontFamily = PageFont,
                fontWeight = FontWeight.Bold, fontSize = if (small) 18.sp else 21.sp, lineHeight = 32.sp,
                letterSpacing = .6.sp, color = Color.White))
            Label("她在起雾的车窗上擦了两个圆。", Modifier.padding(top = 7.dp), size = if (small) 13 else 14, color = Color.White)
        }
    }
}

internal fun Desk.openSummary() = openAnswerMenu("log")

/** openPage releases the editor's temporary prompt. Transfer it first, without sending it. */
internal fun Desk.openQuestionIntent() {
    if (page != Page.WRITE || pending != null) return
    val line = draft
    if (line != null) {
        if (composing || editor.busy || paper.id != line.base.id || paper.text != line.base.text) {
            notice("请先结束组词并核对文稿。")
            return
        }
        if (questionDraft.value.isNotEmpty() || quote != null) {
            notice("提问框里还有草稿，请先处理草稿。")
            return
        }
        answerDraftMode.reset()
        answerDraftMode.inlineSymbol = line.symbol
        answerDraftMode.purpose = when (mind.state.value.wakeIntent(line.symbol)) {
            MindIntent.MIRROR -> "仿写"
            MindIntent.CONTINUE -> "续写"
            MindIntent.CHALLENGE -> "反驳"
            MindIntent.RESEARCH -> "查证"
            MindIntent.EXECUTE -> "执行"
            MindIntent.COMPANION -> "陪伴"
            else -> "讨论"
        }
        val cursor = (line.cursor - line.start).coerceIn(0, line.input.length)
        answerDraftMode.selection = cursor..cursor
        questionDraft.value = line.input
        questionParent = ""
        answerDraftMode.newQuestion = true
        show(1, .56f)
        classicPanel = true
    }
    openAnswerMenu("intent")
}

@Composable
internal fun AnswerGlyph(name: String, label: String, primary: Boolean = false, modifier: Modifier = Modifier, click: () -> Unit) {
    val ink = Ink.current
    Box(modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = label }
        .clickable(role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        Box(Modifier.size(37.dp).then(if (primary) Modifier.background(ink.blue, CircleShape) else Modifier),
            contentAlignment = Alignment.Center) {
            LeafIcon(name, color = if (primary) ink.inverse else ink.muted, size = 19.dp)
        }
    }
}

@Composable
internal fun AnswerMenuPage(desk: Desk, modifier: Modifier = Modifier) {
    val route = desk.answerRoute
    val title = when (route) {
        "intent" -> "请伙伴做什么"
        "answers" -> "本篇回答"
        "feedback" -> "反馈与收藏"
        "context" -> "上下文"
        else -> "请求摘要"
    }
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AnswerGlyph("back", "返回", modifier = Modifier.testTag("mean_page_back")) { desk.backToSource() }
            Label(title, Modifier.weight(1f).semantics { heading() }, size = 19, strong = true)
            AnswerGlyph("close", "关闭") { desk.closePages() }
        }
        val body = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 22.dp)
        key(desk.paper.id, route) {
            when (route) {
                "answers" -> AnswerHistory(desk, body)
                "context" -> ContextPanel(desk, body)
                else -> Column(body.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                    val reply = desk.active?.takeUnless { it.waiting }
                    when {
                        route == "intent" -> QuestionIntent(desk)
                        route == "feedback" && reply != null -> key(reply.id) { FeedbackActions(desk, reply) }
                        route == "feedback" -> Label("先选一条回答。", color = Ink.current.muted)
                        else -> RequestLog(desk, reply)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionIntent(desk: Desk) {
    val mode = desk.answerDraftMode
    val ink = Ink.current
    val draft = desk.questionDraft
    Label("用途", Modifier.semantics { heading() }, size = 17, strong = true)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        purposes.forEach { kind ->
            val active = mode.purpose == kind
            Box(Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp).clip(RoundedCornerShape(12.dp))
                .selectable(active, role = Role.RadioButton) {
                    mode.purpose = kind
                    if (kind == "改写") mode.style = "备选"
                }.padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                Label(kind, size = 15, color = if (active) ink.ink else ink.muted, strong = active)
            }
        }
    }
    Label("回复方式", Modifier.padding(top = 14.dp, bottom = 6.dp), size = 14, color = ink.muted)
    SettingsSegments(styles, styles.indexOf(mode.style)) { mode.style = styles[it] }
    AnswerPreview(examples.getValue(mode.style))
    Label("样例 · 新问不带旧对话，追问接着所选回答。", size = 14, color = ink.muted)
    fun resume() {
        desk.backToSource()
        desk.focusChat = true
    }
    FlowRow(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LeafButton("回到提问") { resume() }
        LeafButton("换行", soft = true) {
            val text = draft.value
            val position = mode.selection
            val from = (position?.first ?: text.length).coerceIn(0, text.length)
            val to = (position?.last ?: text.length).coerceIn(from, text.length)
            draft.value = text.replaceRange(from, to, "\n")
            mode.selection = (from + 1)..(from + 1)
            resume()
        }
    }
    LeafGroup {
        if (mode.inlineSymbol.isNotBlank()) LeafMenu("还原 ${mode.inlineSymbol}", "undo", "把符号和输入的文字一起留在原处。") {
            desk.keepInstruction(mode.inlineSymbol + draft.value)
        }
        LeafMenu("把临时指令留作正文", detail = "只有选择此项才会写到纸上。") {
            if (draft.value.isBlank()) desk.notice("还没有临时指令") else desk.keepInstruction(draft.value)
        }
        LeafMenu("调整陪伴方式", "moon") { desk.openCompanion() }
    }
    Label("默认速记　@@ 仿写　@! 反驳　@+ 续写　@? 查证　@/ 执行　@~ 陪伴", size = 14, color = ink.muted)
}

@Composable
private fun AnswerHistory(desk: Desk, modifier: Modifier) {
    val paper = desk.paper
    val ink = Ink.current
    val records = remember(paper.replies) { paper.replies.filterNot { it.chat }.sortedByDescending { it.createdAt } }
    val time = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    val currentId = desk.active?.id
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 20.dp)) {
        item(key = "paper", contentType = "title") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val title = remember(paper.title, paper.text) { paper.title.ifBlank {
                    paper.text.take(512).lineSequence().firstOrNull { it.isNotBlank() }?.prefixSafely(60) ?: "新纸"
                } }
                Label(title, Modifier.weight(1f), size = 17, strong = true, lines = 2)
                Action("新问", chosen = true) { desk.backToSource(); desk.startQuestion("") }
            }
            if (records.isEmpty()) Label("本篇暂无回答。", Modifier.padding(vertical = 18.dp), color = ink.muted)
        }
        items(records, key = { "answer:${it.id}" }, contentType = { "answer" }) { item ->
            val current = item.id == currentId
            val whenAnswered = remember(item.createdAt) { time.format(Date(item.createdAt)) }
            Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp))
                .then(if (current) Modifier.background(ink.field) else Modifier).clickable(role = Role.Button) {
                    if (desk.paper.id == paper.id && desk.paper.replies.any { it.id == item.id }) {
                        desk.focused = item.id
                        desk.answerDraftMode.newQuestion = false
                        if (desk.questionDraft.value.isBlank()) desk.questionParent = null
                        desk.backToSource()
                        desk.show(1, .94f)
                    }
                }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Label(item.prompt().ifBlank { "这段话" }, size = 16, strong = current, lines = 2)
                val summary = remember(item) { item.shortAnswer() }
                Label(summary, size = 14, color = ink.muted, lines = 2)
                Label(listOfNotNull("收藏".takeIf { item.favorite }, "依据旧版".takeIf { item.stale },
                    whenAnswered).joinToString(" · "), color = ink.muted, size = 13)
            }
        }
        item(key = "cleanup", contentType = "action") {
            LeafButton("清除本篇 AI 内容", modifier = Modifier.fillMaxWidth().padding(top = 14.dp), soft = true) { desk.openCleanup() }
        }
    }
}

internal fun Reply.shortAnswer(): String = error.ifBlank {
    answerChoices().getOrNull(inkChoice.coerceAtLeast(0)) ?: preview.ifBlank {
        presentAnswer(text, streaming).readable.replace("[替换原句]", "").trim()
    }
}.ifBlank { if (streaming) "正在回答…" else "没有回答内容" }.prefixSafely(180)

@Composable
internal fun AlternativeLines(desk: Desk, reply: Reply, lines: List<String>) {
    val ink = Ink.current
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEachIndexed { index, text ->
            val picked = reply.inkChoice.takeIf { it in lines.indices } ?: 0
            val selected = index == picked
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(15.dp))
                .background(if (selected) ink.tint else Color.Transparent)
                .selectable(selected, role = Role.RadioButton) {
                    if (desk.active == reply && desk.page == Page.WRITE && desk.pane == 1 && !selected) {
                        desk.update(reply.id) { it.copy(inkChoice = index) }
                    }
                }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText(text, Modifier.weight(1f), style = TextStyle(fontSize = 17.sp, fontFamily = PageFont,
                    lineHeight = 28.sp, color = if (selected) ink.blue else ink.ink))
                if (selected) LeafIcon("yes", color = ink.blue, size = 18.dp)
            }
        }
    }
}

@Composable
internal fun AnswerPreview(text: String) {
    val ink = Ink.current
    SelectionContainer {
        BasicText(text, Modifier.fillMaxWidth().padding(vertical = 12.dp).background(ink.mist, RoundedCornerShape(18.dp))
            .padding(18.dp), style = TextStyle(fontFamily = PageFont, fontWeight = FontWeight.Bold,
            fontSize = 17.sp, lineHeight = 29.sp, color = ink.ink))
    }
}

private val usageRow = Regex("^(估计 )?输入 (\\d+) · 输出 (\\d+) · 缓存 (\\d+)$")
private val windowRow = Regex("^上下文 (\\d+) / (\\d+)$")

internal data class RequestUsage(val input: String, val output: String, val cached: String,
                                 val estimated: Boolean, val fraction: Float?, val cost: String?)

/** Parse the stable summary written by MeanReply.describe(), never guess missing provider data. */
internal fun requestUsage(details: String): RequestUsage {
    val rows = details.lineSequence().take(64).toList()
    val usage = rows.firstNotNullOfOrNull { usageRow.matchEntire(it)?.groupValues }
    val window = rows.firstNotNullOfOrNull { windowRow.matchEntire(it)?.groupValues }
    val used = window?.get(1)?.toLongOrNull()
    val limit = window?.get(2)?.toLongOrNull()
    val fraction = if (used != null && limit != null && limit > 0) (used.toFloat() / limit).coerceIn(0f, 1f) else null
    return RequestUsage(usage?.get(2) ?: "—", usage?.get(3) ?: "—", usage?.get(4) ?: "—",
        !usage?.get(1).isNullOrBlank(), fraction, rows.firstOrNull { it.startsWith("约 ¥") })
}

@Composable
internal fun UsagePreview(reply: Reply?) {
    val ink = Ink.current
    val usage = remember(reply?.details) { requestUsage(reply?.details.orEmpty()) }
    Label("用量预览", Modifier.semantics { heading() }, size = 17, strong = true)
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        listOf("输入" to usage.input, "输出" to usage.output, "缓存" to usage.cached).forEach { (name, value) ->
            Column(Modifier.weight(1f)) {
                Label(name, size = 13, color = ink.muted)
                Label(value, size = 18, strong = true)
            }
        }
    }
    usage.fraction?.let { ratio ->
        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(ink.mist)) {
            Spacer(Modifier.fillMaxWidth(ratio).fillMaxHeight().background(ink.blue, CircleShape))
        }
        Label("上下文占用 ${(ratio * 100).toInt()}%", Modifier.padding(top = 6.dp), size = 13, color = ink.muted)
    }
    Label(when {
        reply == null -> "还没有请求记录。"
        usage.input == "—" -> if (reply.streaming) "等待用量回传…" else "本次未记录用量。"
        else -> listOfNotNull(if (usage.estimated) "估算 Token" else "Token", reply.model.takeIf { it.isNotBlank() }, usage.cost)
            .joinToString(" · ")
    }, Modifier.padding(top = 6.dp), color = ink.muted, size = 13)
}

@Composable
private fun RequestLog(desk: Desk, reply: Reply?) {
    val ink = Ink.current
    if (reply != null) {
        Passage(reply.prompt().prefixSafely(180))
        if (reply.reason.isNotBlank()) Label(reply.reason, Modifier.padding(bottom = 14.dp), size = 14, color = ink.muted)
    }
    UsagePreview(reply)
    LeafGroup {
        LeafMenu("本轮模型", "layers", reply?.model?.ifBlank { "未记录" } ?: "尚无请求") { desk.openModelSettings() }
        LeafMenu("工具与权限", "shield") { desk.openPage(Page.SETUP) }
    }
    if (reply == null) return
    Label("摘要与工具记录", Modifier.semantics { heading() }, size = 17, strong = true)
    val details = reply.details.ifBlank { if (reply.streaming) "等待记录…" else "本次没有留下请求记录。" }
    SelectionContainer { Label(details, Modifier.padding(vertical = 10.dp), size = 14) }
    if (reply.error.isNotBlank()) Label(reply.error, color = ink.red, size = 14)
    SourceLinks(desk, reply, manage = true)
}

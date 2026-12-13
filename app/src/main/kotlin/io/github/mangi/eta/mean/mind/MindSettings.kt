@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.mangi.eta.mean.mind

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.shell.Action
import io.github.mangi.eta.mean.shell.Chevron
import io.github.mangi.eta.mean.shell.CloseAnswerAction
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.Label
import io.github.mangi.eta.mean.shell.PaperChoice
import io.github.mangi.eta.mean.shell.PaperLink
import io.github.mangi.eta.mean.shell.PaperSection
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.SwitchPreference

private enum class Detail(val title: String) {
    PROFILE("人格与心境"), TIMING("唤醒与时机"), MEMORY("管理记忆"), FEEDBACK("偏好与反馈"), BACKUP("备份与清除"),
}

/** Keep private drafts and passwords out of saved instance state. */
@Composable
internal fun MindSettings(mind: MeanMind, paper: Paper, modifier: Modifier = Modifier) {
    val state by mind.state.collectAsState()
    var detail by remember(paper.id) { mutableStateOf<Detail?>(null) }
    val colors = Ink.current
    LaunchedEffect(mind) {
        do {
            mind.refreshDay()
            val now = java.time.ZonedDateTime.now()
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            kotlinx.coroutines.delay(java.time.Duration.between(now, midnight).toMillis().coerceAtLeast(1000L))
        } while (true)
    }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 12.dp)) {
        if (!state.ready || state.error.isNotEmpty()) {
            Small(state.error.ifBlank { "正在打开本机记忆…" })
            if (state.error.isNotEmpty()) Link("重试", mind::retry)
            if (!state.ready) return@Column
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button,
            onClickLabel = Detail.PROFILE.title) { detail = Detail.PROFILE }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.width(3.dp).height(38.dp).background(colors.partner, RoundedCornerShape(2.dp)))
            Column(Modifier.weight(1f)) {
                Label(if (state.expressive) state.name else "人格与心境", size = 21, strong = true, lines = 2)
                Label(if (state.expressive) "今天${state.mood} · 编辑人格与心境" else "已关闭，使用默认语气",
                    size = 14, color = colors.muted)
            }
            Chevron()
        }
        PaperSection("陪伴方式")
        PresenceControls(state, mind)
        PaperLink(Detail.TIMING.title, if (state.presence == Presence.MANUAL) "${state.alias} 唤醒" else "${state.alias} 唤醒 · ${state.rhythm.title}") {
            detail = Detail.TIMING
        }
        PaperSection("记忆与学习")
        PaperLink(Detail.MEMORY.title, when {
            !state.memory -> "已暂停引用，原有记忆保留在本机"
            !state.enabled(paper) -> "本稿已暂停学习和引用"
            else -> "本机共 ${state.memories.size} 条，相关片段可提供给模型"
        }) { detail = Detail.MEMORY }
        PaperLink(Detail.FEEDBACK.title, if (state.learn && state.enabled(paper)) "查看本稿的反馈，撤回或修正" else "本稿已暂停学习") {
            detail = Detail.FEEDBACK
        }
        PaperLink(Detail.BACKUP.title, "加密导出、恢复或忘记") { detail = Detail.BACKUP }
        Spacer(Modifier.height(16.dp))
    }
    val open = detail ?: return
    key(paper.id, open) {
        var dirty by remember { mutableStateOf(false) }
        var confirming by remember { mutableStateOf(false) }
        fun close() {
            if (dirty) confirming = !confirming else detail = null
        }
        val edited: (Boolean) -> Unit = { dirty = it; confirming = false }
        Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val shape = RoundedCornerShape(24.dp)
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(12.dp).clip(shape)
                .background(colors.sheet).border(1.dp, colors.line, shape)) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, top = 6.dp, end = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Label(open.title, Modifier.weight(1f).semantics { heading() }, size = 18, strong = true)
                    CloseAnswerAction("关闭${open.title}", ::close)
                }
                Rule()
                if (confirming) Column(Modifier.fillMaxWidth().background(colors.field).padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Label("有未保存的修改，要放弃吗？", strong = true)
                    FlowRow {
                        Action("继续编辑", chosen = true) { confirming = false }
                        Action("放弃修改") { detail = null }
                    }
                }
                val content = Modifier.fillMaxWidth().weight(1f, fill = false)
                when (open) {
                    Detail.MEMORY -> Memories(state, mind, paper, content, edited)
                    Detail.FEEDBACK -> FeedbackList(state, mind, paper, content)
                    else -> Column(content.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp)) {
                        when (open) {
                            Detail.PROFILE -> Personality(state, mind, edited)
                            Detail.TIMING -> Timing(state, mind, paper)
                            Detail.BACKUP -> BackupControls(mind, paper)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresenceControls(state: MindState, mind: MeanMind) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.quietUntil) {
        now = System.currentTimeMillis()
        while (state.quietUntil > now) {
            kotlinx.coroutines.delay(minOf(30_000L, state.quietUntil - now))
            now = System.currentTimeMillis()
        }
    }
    Choices(Presence.entries.map { it.label }, state.presence.ordinal) { i -> mind.update { it.copy(presence = Presence.entries[i]) } }
    Small(when (state.presence) {
        Presence.MANUAL -> "等待你主动叫我。"
        Presence.QUIET -> "回应明确提问与学会的时机。"
        Presence.PARTNER -> "停笔时可以出现光标，在未完的句子后留一句建议。"
        Presence.ACTIVE -> "允许更主动的续写，遇到含糊的地方仍会等待。"
    })
    if (state.presence != Presence.MANUAL) {
        if (state.quietUntil > now) {
            val minute = (state.quietUntil - now + 59999L) / 60000L
            Link("还有 $minute 分钟 · 现在恢复") { mind.update { it.copy(quietUntil = 0L) } }
        } else {
            FlowRow {
                for (minutes in listOf(15, 60)) Link(if (minutes == 15) "安静 15 分钟" else "安静 1 小时") {
                    mind.update { it.copy(quietUntil = System.currentTimeMillis() + minutes * 60000L) }
                }
            }
        }
        if (state.quietUntil > now) Small("暂停期间仍可用 ${state.alias} 或选区提问。")
    }
}

@Composable
private fun Personality(state: MindState, mind: MeanMind, edited: (Boolean) -> Unit) {
    var name by remember(state.name) { mutableStateOf(state.name) }
    var character by remember(state.character) { mutableStateOf(state.character) }
    val focus = LocalFocusManager.current
    Toggle("使用伙伴人格", state.expressive) { enabled -> mind.update { it.copy(expressive = enabled) } }
    if (state.expressive) {
        Label("今天 · ${state.mood}", Modifier.padding(top = 8.dp).semantics { heading() },
            size = 18, strong = true, color = Ink.current.partner)
        Small(hearts[state.mood].orEmpty())
        Choices(hearts.keys.toList(), hearts.keys.indexOf(state.mood)) { i -> mind.update { it.copy(mood = hearts.keys.elementAt(i)) } }
        Toggle("每天换一种心境", !state.fixed) { enabled -> mind.update { it.copy(fixed = !enabled) } }
        PaperSection("名字与表达")
        Field("伙伴名字", name, 32) { name = it; edited(name != state.name || character != state.character) }
        Field("性格与表达", character, 360, multiline = true) { character = it; edited(name != state.name || character != state.character) }
        if (name != state.name || character != state.character) {
            if (name.isBlank()) Small("请填写伙伴名字。")
            FlowRow {
                Action("取消修改") { name = state.name; character = state.character; edited(false); focus.clearFocus() }
                Action("保存人格", chosen = true, enabled = name.isNotBlank()) {
                    name = name.trim()
                    character = character.trim()
                    mind.update { it.copy(name = name, character = character) }
                    edited(false)
                    focus.clearFocus()
                }
            }
        }
        PaperSection("本机便笺")
        Toggle("回顾标记过的记忆", state.echo) { allowed -> mind.update { it.copy(echo = allowed) } }
        Small("学习和记忆开启时，每天最多生成一则。仅用本稿明确标记的材料，可在记忆中删除，不推送。")
    }
}

@Composable
private fun Timing(state: MindState, mind: MeanMind, paper: Paper) {
    Heading("唤醒符号")
    Small("可另选一个符号，@ 始终可用。")
    Choices(wakeAliases, wakeAliases.indexOf(state.alias)) { i -> mind.update { it.copy(alias = wakeAliases[i]) } }
    Small("独立输入 ${state.alias} 后可以接 ! 反驳、+ 续写、? 查证、~ 陪伴、/ 执行或另一个 ${state.alias} 仿写。普通问号仍在原文中。")
    if (state.presence != Presence.MANUAL) {
        PaperSection("停笔后等多久")
        Choices(Rhythm.entries.map { it.title }, state.rhythm.ordinal) { index -> mind.update { it.copy(rhythm = Rhythm.entries[index]) } }
        val pace = state.rhythm
        Small("问句约 ${pace.question / 1000.0} 秒后判断。未完句约 ${pace.cursor / 1000} 秒后可出现光标，${pace.suggestion / 1000} 秒后才考虑续写。时机还取决于陪伴方式和反馈。")
        Small("停笔自动发送在「开始与权限」中单独控制。")
    }
    PaperSection("学习范围")
    Toggle("学习出现时机与写作习惯", state.learn) { enabled -> mind.update { it.copy(learn = enabled) } }
    if (paper.privateEdits) {
        Small("本稿包含独写内容，学习与记忆引用已暂停。请先在文稿中明确解除私密状态。")
    } else if (paper.learning) {
        Toggle("允许本稿参与学习和记忆", paper.id !in state.blockedPapers) { allowed ->
            mind.update { it.copy(blockedPapers = if (allowed) it.blockedPapers - paper.id else it.blockedPapers + paper.id) }
        }
    } else Small("文稿已禁用学习。如需调整，请先修改文稿设置。")
    Small("只保存情境、统计和主动反馈。普通删除不算拒绝。每类情境积累至少 20 次正负反馈，跨 3 个写作日后才自动判断。")
    PaperSection("允许主动回应的场景")
    Scene.entries.filterNot { it == Scene.PROTECTED }.forEach { scene ->
        val status = remember(state, paper.book, paper.branch, scene) {
            state.encounters.lastOrNull { it.features.scene == scene && it.features.book == paper.book && it.features.branch == paper.branch }
                ?.let { state.predict(it.features, System.currentTimeMillis()) }
        }
        Toggle(scene.label, scene !in state.muted) { active -> mind.update { it.copy(muted = if (active) it.muted - scene else it.muted + scene) } }
        if (status != null) Small(status.restrained.ifBlank {
            "${status.examples} 条时机反馈 · ${status.days} 天 · ${if (status.calibrated) "已个性化" else "使用保守规则"}"
        })
    }
    Confirm("清除学习，恢复初始判断", "清除时机、风格统计、反馈和便笺，恢复全部场景。手动记忆会保留。") { mind.update { it.resetLearning() } }
}

@Composable
private fun Memories(state: MindState, mind: MeanMind, paper: Paper, modifier: Modifier, edited: (Boolean) -> Unit) {
    var query by remember { mutableStateOf("") }
    var currentOnly by remember { mutableStateOf(true) }
    var editing by remember { mutableStateOf<Memory?>(null) }
    var adding by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val records = remember(state.memories, currentOnly, query, paper.id, paper.book, paper.branch, paper.chapter) {
        val term = query.trim()
        state.memories.asReversed().filter { item ->
            (!currentOnly || item.source == paper.id || item.reach == Reach.BOOK && item.visible(paper)) &&
                (term.isEmpty() || item.text.contains(term, true) || item.book.contains(term, true))
        }
    }
    val replaced = remember(state.memories) { state.memories.mapNotNull { it.replaces.ifEmpty { null } }.toSet() }
    if (adding || editing != null) {
        Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp)) {
            MemoryEditor(state, mind, paper, editing, edited) { saved ->
                edited(false)
                editing = null
                adding = false
                if (saved != null) {
                    query = ""
                    expanded = saved.id
                    list.requestScrollToItem(0)
                }
            }
        }
        return
    }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        item(key = "filters", contentType = "filters") {
            Toggle("将记忆用于回答", state.memory) { allowed -> mind.update { it.copy(memory = allowed) } }
            Small(when {
                !state.memory -> "已暂停引用，原有记忆保留在本机。"
                !state.enabled(paper) -> "本稿已暂停引用和新增记忆。请查看文稿隐私与学习设置。"
                else -> "相关记忆片段会提供给当前模型。可单独暂停或忘记。"
            })
            if (state.enabled(paper) && state.memory) Link("添加记忆") { adding = true }
            Field("查找记忆", query, 120) { query = it }
            Choices(listOf("本稿与本书", "全部"), if (currentOnly) 0 else 1) { currentOnly = it == 0 }
            if (records.isEmpty()) Small(when {
                query.isNotBlank() -> "没有匹配的记忆，试试其他词。"
                state.memories.isNotEmpty() -> "这里还没有记忆，切到「全部」可查看其他文稿的记录。"
                else -> "还没有保存过记忆。"
            })
        }
        items(records, key = { "memory:${it.id}" }, contentType = { "memory" }) { item ->
            Column(Modifier.fillMaxWidth()) {
                Rule()
                MemoryRow(mind, state, item, item.id in replaced, expanded == item.id,
                    toggle = { expanded = if (expanded == item.id) null else item.id }, edit = { editing = item })
            }
        }
    }
}

@Composable
private fun MemoryEditor(state: MindState, mind: MeanMind, paper: Paper, memory: Memory?,
                         edited: (Boolean) -> Unit, finish: (Memory?) -> Unit) {
    var draft by remember(memory) { mutableStateOf(memory?.text.orEmpty()) }
    var area by remember(paper.book) { mutableStateOf(Reach.PAGE) }
    var kind by remember { mutableStateOf(Kind.FACT) }
    var problem by remember { mutableStateOf("") }
    Field(if (memory == null) "写下一条记忆" else "更新记忆", draft, 2000, multiline = true) {
        draft = it
        problem = ""
        edited(draft != memory?.text.orEmpty())
    }
    if (memory == null) {
        val scopes = Reach.entries.filter { it != Reach.BOOK || paper.book.isNotBlank() }
        val kinds = listOf(Kind.FACT, Kind.PREFERENCE, Kind.SAMPLE)
        Small("引用范围")
        Choices(scopes.map { it.label }, scopes.indexOf(area)) { area = scopes[it]; problem = "" }
        if (area == Reach.PERSONAL) Small("个人记忆也可用于其他允许引用的文稿。")
        Small("记忆类型")
        Choices(kinds.map { it.label }, kinds.indexOf(kind)) { kind = kinds[it]; problem = "" }
    }
    if (problem.isNotBlank()) Small(problem)
    FlowRow {
        Action("取消") { finish(null) }
        Action(if (memory == null) "保存到${area.label}" else "保存修改", chosen = true,
            enabled = draft.isNotBlank() && draft.trim() != memory?.text) {
            val item = memory?.copy(id = java.util.UUID.randomUUID().toString(), text = draft.trim(), day = state.day,
                from = "你修改过的记忆", replaces = memory.id, originEvent = "")
                ?: memoryFrom(paper, draft, kind, area, state.day)
            mind.update { current ->
                if (memory == null && !current.enabled(paper) || memory != null && memory !in current.memories) current
                else current.add(item)
            }
            val updated = mind.state.value
            if (updated.memories.any { it.id == item.id }) finish(item)
            else problem = updated.error.ifBlank { "没有保存，请检查引用权限或是否已有相同记忆。" }
        }
    }
}

@Composable
private fun MemoryRow(mind: MeanMind, state: MindState, memory: Memory, replaced: Boolean, open: Boolean,
                      toggle: () -> Unit, edit: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button,
        onClickLabel = if (open) "收起记忆" else "展开记忆与操作", onClick = toggle).padding(vertical = 10.dp)) {
        Small(buildString {
            append("${LocalDate.ofEpochDay(memory.day)} · ${memory.kind.label} · ${memory.reach.label}")
            if (memory.paused || memory.source in state.blockedPapers) append(" · 已暂停")
            if (replaced) append(" · 已更新")
            memory.expires?.let { append(" · 有效至 ${LocalDate.ofEpochDay(it)}") }
        })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(memory.text, Modifier.weight(1f), size = 16, lines = if (open) Int.MAX_VALUE else 3)
            if (!open) Chevron()
        }
    }
    if (open) {
        Small(listOf(memory.book, memory.from, "来源 ${memory.source.take(8)}").filter { it.isNotBlank() }.joinToString(" · "))
        FlowRow {
            if (!replaced && memory.kind != Kind.THOUGHT && state.memory && memory.source !in state.blockedPapers) {
                Link("修改", edit)
                Link(if (memory.paused) "继续引用" else "暂停引用") {
                    mind.update { s -> s.copy(memories = s.memories.map { if (it.id == memory.id) it.copy(paused = !it.paused) else it }) }
                }
                Link(if (memory.expires == null) "30 天后过期" else "长期保留") {
                    mind.update { s -> s.copy(memories = s.memories.map {
                        if (it.id == memory.id) it.copy(expires = if (it.expires == null) s.day + 30 else null) else it
                    }) }
                }
            }
            Confirm("忘记", "移除该条、历史版本及其衍生便笺。已经发给模型的内容无法撤回。") {
                mind.update { it.forget(setOf(memory.id)) }
            }
        }
    }
}

@Composable
private fun FeedbackList(state: MindState, mind: MeanMind, paper: Paper, modifier: Modifier) {
    val runs = remember(state.encounters, paper.id) { state.encounters.asReversed().filter { it.paper == paper.id } }
    val votes = remember(state.feedback) { state.feedback.groupBy { it.decisionId } }
    val preferences = remember(state, paper.id, paper.learning, paper.privateEdits, paper.book, paper.branch) { state.preferences(paper) }
    val canLearn = state.enabled(paper) && state.learn
    var expanded by remember { mutableStateOf<String?>(null) }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        item(key = "preferences", contentType = "preferences") {
            Heading("写作偏好")
            Label(when {
                !canLearn -> "本稿已暂停学习。"
                preferences.isEmpty() -> "还没有反复出现的写作偏好。"
                else -> preferences.joinToString("\n")
            })
            PaperSection("本稿反馈")
            Small("喜欢和普通删除不改变打扰时机。选择「刚才别打扰我」会暂停主动回应。撤回反馈也会移除关联样本。")
            if (runs.isEmpty()) Small("本稿还没有反馈记录。")
        }
        items(runs, key = { "run:${it.id}" }, contentType = { "run" }) { run ->
            val history = votes[run.id].orEmpty()
            val open = expanded == run.id
            Column(Modifier.fillMaxWidth()) {
                Rule()
                PaperLink("${run.features.scene.label} · ${if (run.explicit) "主动召唤" else "自动出现"}",
                    listOf(LocalDate.ofEpochDay(run.day).toString(), history.joinToString(" · ") { it.kind.label() })
                        .filter { it.isNotEmpty() }.joinToString(" · ")) {
                    expanded = if (open) null else run.id
                }
                if (open) FlowRow {
                    if (canLearn) listOf(MindFeedback.DISMISS, MindFeedback.TOO_LONG, MindFeedback.WRONG_STYLE).forEach { kind ->
                        Link(kind.label()) { mind.feedback(run.id, kind) }
                    }
                    if (history.isNotEmpty()) Link("撤销上次反馈") { mind.undoFeedback(run.id) }
                    Confirm("移除此样本", "将移除这次记录、反馈和关联记忆。") { mind.cancel(run.id) }
                }
            }
        }
    }
}

private fun MindFeedback.label() = when (this) {
    MindFeedback.DISMISS -> "刚才别打扰我"
    MindFeedback.TOO_LONG -> "说得太长"
    MindFeedback.WRONG_STYLE -> "文风不对"
    MindFeedback.LIKE -> "喜欢"
    MindFeedback.DISLIKE -> "不喜欢"
    MindFeedback.REMEMBER -> "记住"
    MindFeedback.ACCEPT -> "接受"
    MindFeedback.OPEN -> "展开"
    MindFeedback.SAMPLE -> "样本"
    MindFeedback.VERIFY -> "查证"
    MindFeedback.MORE -> "追问"
    MindFeedback.REWRITE -> "改写"
    MindFeedback.DELETE -> "删除"
}

@Composable
private fun BackupControls(mind: MeanMind, paper: Paper) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pass by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<MindState?>(null) }
    fun transfer(uri: Uri?, write: Boolean) {
        if (uri == null || waiting || pass.length !in 10..256) return
        val chars = pass.toCharArray()
        pass = ""
        waiting = true
        pending = null
        result = "处理中…"
        scope.launch {
            try {
                val restored = withContext(Dispatchers.IO) {
                    if (write) {
                        requireNotNull(resolver.openOutputStream(uri, "wt")).use { MindBackup.write(mind.state.value, chars, it) }
                        null
                    } else requireNotNull(resolver.openInputStream(uri)).use { MindBackup.read(chars, it) }
                }
                pending = restored
                result = if (restored == null) "已导出加密备份。" else "已验证备份，包含 ${restored.memories.size} 条记忆与 ${restored.encounters.size} 份时机样本。"
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { result = "文件无法访问、备份损坏或口令不正确。原有记忆未被替换。" }
            finally { chars.fill('\u0000'); waiting = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { transfer(it, true) }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { transfer(it, false) }
    Heading("加密备份")
    Small("包括人格、记忆和反馈记录，不含文稿与服务商凭据。请输入至少 10 个字符的独立口令，丢失后无法恢复。")
    Field("备份口令", pass, 256, secret = true) { pass = it }
    FlowRow {
        val available = pass.length >= 10 && !waiting
        Action("导出备份", chosen = true, enabled = available) { save.launch("Mean-${LocalDate.now()}.mind") }
        Action("从文件恢复", enabled = available) { load.launch(arrayOf("*/*")) }
    }
    if (result.isNotEmpty()) Small(result)
    pending?.let { restored ->
        Confirm("恢复这份备份", "将替换本机记忆和偏好。恢复后默认暂停学习和引用，请先检查数据。") {
            mind.update { current -> restored.today(current.day).copy(learn = false, memory = false, echo = false,
                blockedPapers = current.blockedPapers + restored.blockedPapers, presence = Presence.MANUAL) }
            pending = null
            result = "已载入，学习与记忆引用已暂停。"
        }
        Link("取消恢复") { pending = null; result = "" }
    }
    if (waiting || pending != null) return
    PaperSection("清除本机数据")
    Confirm("忘记本稿", "移除本稿的反馈、记忆、便笺和个人样本，正文保留。") { mind.forgetPaper(paper.id) }
    Confirm("清空全部记忆与个性化", "此操作不可撤销，已导出的备份和原文稿保持不变。") {
        mind.update { MindState(ready = true, memory = false, learn = false, presence = Presence.MANUAL).today(it.day) }
        pending = null
        result = ""
    }
}

@Composable
private fun Rule() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(Ink.current.line))

@Composable
private fun Heading(value: String) = Label(value, Modifier.padding(bottom = 6.dp).semantics { heading() }, size = 17, strong = true)

@Composable
private fun Small(value: String) = Label(value, Modifier.padding(vertical = 5.dp), size = 14, color = Ink.current.muted)

@Composable
private fun Link(value: String, onClick: () -> Unit) = Action(value, chosen = true, click = onClick)

@Composable
private fun Confirm(label: String, description: String, onClick: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    if (!asking) Link(label) { asking = true } else Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Label(label, strong = true)
        Small(description)
        FlowRow {
            Action("取消") { asking = false }
            Link("确认") { asking = false; onClick() }
        }
    }
}

@Composable
private fun Toggle(label: String, active: Boolean, toggle: (Boolean) -> Unit) {
    SwitchPreference(title = label, checked = active, onCheckedChange = toggle)
}

@Composable
private fun Choices(values: List<String>, selected: Int, onChange: (Int) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        values.forEachIndexed { index, value -> PaperChoice(value, index == selected) { onChange(index) } }
    }
}

@Composable
private fun Field(label: String, value: String, limit: Int, multiline: Boolean = false, secret: Boolean = false, onChange: (String) -> Unit) {
    val colors = Ink.current
    val shape = RoundedCornerShape(14.dp)
    var focused by remember { mutableStateOf(false) }
    Small(label)
    BasicTextField(
        value = value,
        onValueChange = { if (it.length <= limit) onChange(it) },
        modifier = Modifier.fillMaxWidth().heightIn(min = if (multiline) 90.dp else 48.dp)
            .onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label }
            .background(colors.field, shape).border(1.dp, if (focused) colors.accent else colors.line, shape)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        singleLine = !multiline,
        maxLines = if (multiline) 6 else 1,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        textStyle = TextStyle(color = colors.ink, fontSize = 16.sp, lineHeight = 24.sp),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        cursorBrush = SolidColor(colors.accent),
    )
    if (multiline && focused) Small("${value.length} / $limit")
}

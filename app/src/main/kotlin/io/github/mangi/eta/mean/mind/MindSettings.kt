package io.github.mangi.eta.mean.mind

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.ui.components.ChoiceChip
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A single nonmodal list. Deliberately do not save private drafts to Bundle. */
@Composable
internal fun MindSettings(mind: MeanMind, paper: Paper, modifier: Modifier = Modifier) {
    val state by mind.state.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var currentOnly by remember { mutableStateOf(true) }
    LaunchedEffect(mind) { mind.refreshDay() }
    Column(modifier.fillMaxWidth()) {
        if (!state.ready || state.error.isNotEmpty()) {
            Small(state.error.ifBlank { "正在打开本机记忆…" })
            if (state.error.isNotEmpty()) Link("重试", mind::retry)
            if (!state.ready) return@Column
        }
        Choices(listOf("陪伴", "时机", "记忆", "反馈", "备份"), tab) { tab = it }
        key(tab, paper.id) {
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (tab) {
                    0 -> item { Personality(state, mind) }
                    1 -> item { Timing(state, mind, paper) }
                    2 -> {
                        item {
                            Toggle("将记忆用于回答", state.memory) { allowed -> mind.update { it.copy(memory = allowed) } }
                            Small("加入回答的相关片段会提供给当前模型。暂停记忆会停止引用，手动添加的内容仍保留在本机。")
                            if (state.enabled(paper) && state.memory) AddEntry(mind, paper, state.day)
                            Toggle("只看本稿和本书", currentOnly) { currentOnly = it }
                            Field("查找记忆", query, 120) { query = it }
                        }
                        val records = state.memories.asReversed().filter { item ->
                            (!currentOnly || item.source == paper.id || item.reach == Reach.BOOK && item.visible(paper)) &&
                                (query.isBlank() || item.text.contains(query, ignoreCase = true) || item.book.contains(query))
                        }
                        if (records.isEmpty()) item { Small("这里还没有匹配的记忆。个人记忆可切到全部查看。") }
                        items(records, key = { it.id }) { item -> MemoryRow(mind, state, item) }
                    }
                    3 -> {
                        item {
                            Heading("哪些反馈影响了回答")
                            Small("喜欢和普通删除不改变打扰时机。明确标为不合时宜才会暂停出现。撤回会同步移除关联样本。")
                            val preferences = state.preferences(paper)
                            Small(preferences.joinToString("\n").ifBlank { "还没有反复出现的写作偏好。" })
                        }
                        val runs = state.encounters.asReversed().filter { it.paper == paper.id }
                        if (runs.isEmpty()) item { Small("本稿没有记录。") }
                        items(runs, key = { it.id }) { run -> FeedbackRow(mind, state, run, state.enabled(paper) && state.learn) }
                    }
                    else -> item { BackupControls(mind, paper) }
                }
            }
        }
    }
}

@Composable
private fun Personality(state: MindState, mind: MeanMind) {
    var name by remember(state.name) { mutableStateOf(state.name) }
    var character by remember(state.character) { mutableStateOf(state.character) }
    var now by remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.quietUntil) {
        now = System.currentTimeMillis()
        while (state.quietUntil > now) {
            kotlinx.coroutines.delay(minOf(30_000L, state.quietUntil - now))
            now = System.currentTimeMillis()
        }
    }
    Heading(if (state.expressive) "${state.name} · ${state.mood}" else "陪你写作")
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
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (minutes in listOf(15, 60)) Link("安静 $minutes 分钟") {
                    mind.update { it.copy(quietUntil = System.currentTimeMillis() + minutes * 60000L) }
                }
            }
        }
        Small("暂停期间仍可用 ${state.alias} 或选区提问。停笔自动发送由「开始与权限」单独控制。")
        Heading("停笔后等多久")
        Choices(Rhythm.entries.map { it.title }, state.rhythm.ordinal) { index -> mind.update { it.copy(rhythm = Rhythm.entries[index]) } }
        val pace = state.rhythm
        Small("问句约 ${pace.question / 1000.0} 秒后判断。未完句约 ${pace.cursor / 1000} 秒后可出现光标，${pace.suggestion / 1000} 秒后才考虑续写。实际时机还取决于陪伴方式和反馈。")
    }
    Toggle("人格与心境", state.expressive) { enabled -> mind.update { it.copy(expressive = enabled) } }
    if (state.expressive) {
        Field("伙伴名字", name, 32) { name = it }
        Field("性格与表达", character, 360, multiline = true) { character = it }
        if (name != state.name || character != state.character) Link("保存人格") {
            mind.update { it.copy(name = name.trim().ifBlank { it.name }, character = character.trim()) }
        }
        Heading("今天 · ${state.mood}")
        Small(hearts[state.mood].orEmpty())
        Choices(hearts.keys.toList(), hearts.keys.indexOf(state.mood)) { i -> mind.update { it.copy(mood = hearts.keys.elementAt(i)) } }
        Toggle("每天换一种心境", !state.fixed) { enabled -> mind.update { it.copy(fixed = !enabled) } }
        Toggle("从已标记的记忆写一则本机便笺", state.echo) { allowed -> mind.update { it.copy(echo = allowed) } }
        Small("每天至多一则，仅用你在本稿明确保存的材料。可在记忆中查看和删除，不推送。")
    }
}

@Composable
private fun Timing(state: MindState, mind: MeanMind, paper: Paper) {
    Heading("从什么时候开始等你")
    Small("选择一个额外的唤醒符号。@ 始终可用。")
    Choices(wakeAliases, wakeAliases.indexOf(state.alias)) { i -> mind.update { it.copy(alias = wakeAliases[i]) } }
    Small("独立输入 ${state.alias} 后可以接 ! 反驳、+ 续写、? 查证、~ 陪伴、/ 执行或另一个 ${state.alias} 仿写。普通问号仍在原文中。")
    Toggle("学习出现时机与写作习惯", state.learn) { enabled -> mind.update { it.copy(learn = enabled) } }
    if (paper.privateEdits) {
        Small("本稿包含独写内容，学习与记忆引用已暂停。请先在文稿中明确解除私密状态。")
    } else if (paper.learning) {
        Toggle("允许本稿参与学习和记忆", paper.id !in state.blockedPapers) { allowed ->
            mind.update { it.copy(blockedPapers = if (allowed) it.blockedPapers - paper.id else it.blockedPapers + paper.id) }
        }
    } else Small("文稿已禁用学习。如需调整，请先修改文稿设置。")
    Small("只保存情境、统计和主动反馈。普通删除不算拒绝。每类情境积累至少 20 次正负反馈，跨 3 个写作日后才自动判断。")
    Heading("允许靠近的场景")
    Scene.entries.filterNot { it == Scene.PROTECTED }.forEach { scene ->
        val runs = state.encounters.filter { it.features.scene == scene && it.features.book == paper.book && it.features.branch == paper.branch }
        val status = runs.lastOrNull()?.let { state.predict(it.features, System.currentTimeMillis()) }
        Toggle(scene.label, scene !in state.muted) { active -> mind.update { it.copy(muted = if (active) it.muted - scene else it.muted + scene) } }
        if (status != null) Small(status.restrained.ifBlank {
            "${status.examples} 条时机反馈 · ${status.days} 天 · ${if (status.calibrated) "已个性化" else "使用保守规则"}"
        })
    }
    Confirm("清除学习，恢复初始判断", "删除时机、风格统计和反馈，保留手动记忆。") { mind.update { it.resetLearning() } }
}

@Composable
private fun AddEntry(mind: MeanMind, paper: Paper, day: Long) {
    var draft by remember { mutableStateOf("") }
    var area by remember(paper.book) { mutableStateOf(Reach.PAGE) }
    var kind by remember { mutableStateOf(Kind.FACT) }
    val scopes = Reach.entries.filter { it != Reach.BOOK || paper.book.isNotBlank() }
    val kinds = listOf(Kind.FACT, Kind.PREFERENCE, Kind.SAMPLE)
    Field("写下一条记忆", draft, 2000, multiline = true) { draft = it }
    if (draft.isNotBlank()) {
        Choices(scopes.map { it.label }, scopes.indexOf(area)) { area = scopes[it] }
        Choices(kinds.map { it.label }, kinds.indexOf(kind)) { kind = kinds[it] }
        Link("保存到${area.label}") {
            mind.update { it.add(memoryFrom(paper, draft, kind, area, day)) }
            draft = ""
        }
    }
}

@Composable
private fun MemoryRow(mind: MeanMind, state: MindState, memory: Memory) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember(memory.text) { mutableStateOf(memory.text) }
    val replaced = state.memories.any { it.replaces == memory.id }
    Small(buildString {
        append("${LocalDate.ofEpochDay(memory.day)} · ${memory.kind.label} · ${memory.reach.label}")
        if (memory.book.isNotBlank()) append(" · ${memory.book}")
        if (memory.paused || memory.source in state.blockedPapers) append(" · 已暂停")
        if (replaced) append(" · 已更新")
        memory.expires?.let { append(" · 有效至 ${LocalDate.ofEpochDay(it)}") }
    })
    if (editing) {
        Field("更新记忆", draft, 2000, multiline = true) { draft = it }
        Link("保存修改") {
            if (draft.isNotBlank() && draft != memory.text) mind.update { s ->
                s.add(memory.copy(id = java.util.UUID.randomUUID().toString(), text = draft, day = s.day,
                    from = "你修改过的记忆", replaces = memory.id, originEvent = ""))
            }
            editing = false
        }
        Link("取消") { draft = memory.text; editing = false }
    } else {
        Text(text = memory.text, fontSize = 16.sp)
        Small("${memory.from} · 来源 ${memory.source.take(8)}")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (!replaced && memory.kind != Kind.THOUGHT && state.memory && memory.source !in state.blockedPapers) {
                Link("修改") { editing = true }
                Link(if (memory.paused) "继续引用" else "暂停") {
                    mind.update { s -> s.copy(memories = s.memories.map { if (it.id == memory.id) it.copy(paused = !it.paused) else it }) }
                }
                Link(if (memory.expires == null) "30 天后过期" else "长期保留") {
                    mind.update { s -> s.copy(memories = s.memories.map {
                        if (it.id == memory.id) it.copy(expires = if (it.expires == null) s.day + 30 else null) else it
                    }) }
                }
            }
        }
        Confirm("忘记", "移除该条、历史版本及其衍生便笺。已经发给模型的内容无法撤回。") {
            mind.update { it.forget(setOf(memory.id)) }
        }
    }
}

@Composable
private fun FeedbackRow(mind: MeanMind, state: MindState, run: Encounter, canLearn: Boolean) {
    val votes = state.feedback.filter { it.decisionId == run.id }
    Small("${LocalDate.ofEpochDay(run.day)} · ${run.features.scene.label} · ${if (run.explicit) "主动召唤" else "自动出现"}")
    if (votes.isNotEmpty()) Small(votes.joinToString(" · ") { it.kind.label() })
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        if (canLearn) listOf(MindFeedback.DISMISS, MindFeedback.TOO_LONG, MindFeedback.WRONG_STYLE).forEach { kind ->
            Link(kind.label()) { mind.feedback(run.id, kind) }
        }
        if (votes.isNotEmpty()) Link("撤销上次反馈") { mind.undoFeedback(run.id) }
        Link("移除此样本") { mind.cancel(run.id) }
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
    Heading("记忆单独备份")
    Small("包括人格、记忆和反馈记录，不含文稿与服务商凭据。请输入至少 10 个字符的独立口令，丢失后无法恢复。")
    Field("备份口令", pass, 256, secret = true) { pass = it }
    if (pass.length >= 10 && !waiting) {
        Row {
            Link("导出") { save.launch("Mean-${LocalDate.now()}.mind") }
            Link("从文件恢复") { load.launch(arrayOf("*/*")) }
        }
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
    Confirm("忘记本稿", "移除本稿的反馈、记忆、便笺和个人样本，正文保留。") { mind.forgetPaper(paper.id) }
    Confirm("清空全部记忆与个性化", "此操作不可撤销，已导出的备份和原文稿保持不变。") {
        mind.update { MindState(ready = true, memory = false, learn = false, presence = Presence.MANUAL).today(it.day) }
        pending = null
        result = ""
    }
}

@Composable
private fun Heading(value: String) = Text(text = value, fontSize = 18.sp, fontWeight = FontWeight.Medium,
    modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))

@Composable
private fun Small(value: String) = Text(text = value, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceSecondary,
    modifier = Modifier.padding(vertical = 5.dp))

@Composable
private fun Link(value: String, onClick: () -> Unit) = Text(text = value, color = MiuixTheme.colorScheme.primary,
    fontSize = 15.sp, modifier = Modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(10.dp))

@Composable
private fun Confirm(label: String, description: String, onClick: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    if (!asking) Link(label) { asking = true } else Column {
        Small(description)
        Row {
            Link("取消") { asking = false }
            Link("确认") { asking = false; onClick() }
        }
    }
}

@Composable
private fun Toggle(label: String, active: Boolean, toggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = active, role = Role.Switch, onValueChange = toggle),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, modifier = Modifier.weight(1f), fontSize = 16.sp)
        Text(text = if (active) "开启" else "关闭", fontSize = 14.sp,
            color = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceSecondary)
    }
}

@Composable
private fun Choices(values: List<String>, selected: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        values.forEachIndexed { index, value -> ChoiceChip(text = value, selected = index == selected, onClick = { onChange(index) }) }
    }
}

@Composable
private fun Field(label: String, value: String, limit: Int, multiline: Boolean = false, secret: Boolean = false, onChange: (String) -> Unit) {
    Small(label)
    BasicTextField(
        value = value,
        onValueChange = { if (it.length <= limit) onChange(it) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = label }.padding(vertical = 8.dp),
        singleLine = !multiline,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        textStyle = MiuixTheme.textStyles.body1.copy(color = MiuixTheme.colorScheme.onSurface, fontSize = 16.sp),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
    )
}

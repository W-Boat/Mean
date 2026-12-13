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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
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
    PROFILE("补充描述"), TIMING("陪伴与唤醒"), MEMORY("管理记忆"), FEEDBACK("学习与反馈"), BACKUP("备份与恢复"),
}

/** Keep private drafts and passwords out of saved instance state. */
@Composable
internal fun MindSettings(mind: MeanMind, paper: Paper, modifier: Modifier = Modifier,
                          quiet: Boolean = false, onQuiet: ((Boolean) -> Unit)? = null, showMemories: Boolean = false) {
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
    if (showMemories && state.ready) {
        Column(modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Heading(Detail.MEMORY.title)
                StorageNotice(state, mind)
            }
            Memories(state, mind, paper, Modifier.fillMaxWidth().weight(1f)) {}
        }
        return
    }
    val alone = quiet || state.quiet
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 12.dp)) {
        StorageNotice(state, mind)
        if (!state.ready) return@Column
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button,
            onClickLabel = Detail.TIMING.title) { detail = Detail.TIMING }.padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.width(3.dp).height(38.dp).background(colors.partner, RoundedCornerShape(2.dp)))
            Column(Modifier.weight(1f)) {
                Label(if (alone) "独处" else if (state.expressive) state.name else "陪伴方式",
                    Modifier.semantics { heading() }, size = 21, strong = true, lines = 2)
                Label(when {
                    alone -> "暂停自动回应、学习和联想，重启后仍保持。"
                    state.quietUntil > System.currentTimeMillis() -> "暂时安静，输入 ${state.alias} 仍可提问。"
                    state.presence == Presence.MANUAL -> "输入 ${state.alias} 或主动提问时才回应。"
                    else -> state.presence.label + if (state.expressive) " · 语气${state.mood}" else " · 默认语气"
                }, size = 15, color = colors.muted)
            }
            Chevron()
        }
        PaperLink(Detail.PROFILE.title, when {
            !state.expressive -> "已停用个性化语气"
            alone || !state.enabled(paper) -> "本稿暂停使用描述"
            else -> (state.descriptions(paper).firstOrNull()?.text ?: state.character).take(90).ifBlank { "可选。留空时由伙伴随上下文调整表达。" }
        }) { detail = Detail.PROFILE }
        Spacer(Modifier.height(18.dp))
        Rule()
        PaperLink(Detail.MEMORY.title, status = if (state.memory && state.enabled(paper)) "${state.memories.size} 条" else "已暂停") { detail = Detail.MEMORY }
        PaperLink(Detail.FEEDBACK.title) { detail = Detail.FEEDBACK }
        PaperLink(Detail.BACKUP.title) { detail = Detail.BACKUP }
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
                if (state.error.isNotEmpty()) Column(Modifier.padding(horizontal = 20.dp)) { StorageNotice(state, mind) }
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
                            Detail.PROFILE -> Personality(state, mind, paper, edited)
                            Detail.TIMING -> {
                                if (onQuiet != null) Toggle("独处", alone, onQuiet)
                                if (alone) Small("不主动回应、学习或联想。手动提问时可选择仅这一次。")
                                else PresenceControls(state, mind)
                                Timing(state, mind, paper)
                            }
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
private fun StorageNotice(state: MindState, mind: MeanMind) {
    if (state.ready && state.error.isEmpty() && !state.saving) return
    val message = when {
        state.saving && !state.ready -> "正在重新读取加密记忆…"
        state.saving -> "正在写入加密记忆…"
        else -> state.error.ifBlank { "正在打开本机记忆…" }
    }
    Label(message, Modifier.padding(vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, size = 15)
    if (!state.saving && state.error.isNotEmpty() && !state.error.startsWith("记忆空间已满"))
        Link(if (state.ready) "重试保存" else "重新读取", mind::retry)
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
        Presence.ACTIVE -> "前台保留伙伴光标，回应条件与自动陪伴相同。离开页面后停止观察。"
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
private fun Personality(state: MindState, mind: MeanMind, paper: Paper, edited: (Boolean) -> Unit) {
    var name by remember(state.name) { mutableStateOf(state.name) }
    val scopes = Reach.entries.filter { it != Reach.BOOK || paper.book.isNotBlank() }
    var scope by remember(paper.id, paper.book) { mutableStateOf(Reach.PAGE) }
    val original = state.guidance.lastOrNull { it.reach == scope && it.appliesTo(paper) }?.text
        ?: if (scope == Reach.PERSONAL) state.character else ""
    var character by remember(original, scope) { mutableStateOf(original) }
    val focus = LocalFocusManager.current
    val changed = name != state.name || character != original
    if (!changed) Toggle("使用伙伴人格", state.expressive) { enabled -> mind.update { it.copy(expressive = enabled) } }
    if (state.expressive) {
        if (!state.enabled(paper)) {
            Small("已暂停本稿的描述与学习。恢复本稿授权后可编辑。")
            return
        }
        if (!changed) Choices(scopes.map { it.label }, scopes.indexOf(scope)) { scope = scopes[it] }
        Small(when (scope) {
            Reach.PAGE -> "只用于本稿。"
            Reach.BOOK -> "限本书当前分支，从这一章起生效。"
            Reach.PERSONAL -> "用于所有获准的文稿。"
        } + "描述会提供给当前模型，清空并保存可恢复自动判断。")
        Field("${scope.label}的表达偏好", character, 360, multiline = true) { character = it; edited(name != state.name || character != original) }
        Field("伙伴名字（所有文稿）", name, 32) { name = it; edited(name != state.name || character != original) }
        if (changed) {
            if (name.isBlank()) Small("请填写伙伴名字。")
            FlowRow {
                Action("取消修改") { name = state.name; character = original; edited(false); focus.clearFocus() }
                Action("保存修改", chosen = true, enabled = name.isNotBlank()) {
                    name = name.trim()
                    character = character.trim()
                    mind.update { current ->
                        val updated = if (character != original) current.describe(paper, scope, character) else current
                        updated.copy(name = name)
                    }
                    edited(false)
                    focus.clearFocus()
                }
            }
        }
        PaperSection("伙伴的语气")
        Label(state.mood, color = Ink.current.partner, strong = true)
        Small(hearts[state.mood].orEmpty() + "随近期互动调整，久未交流会回到平静。")
        Toggle("固定当前语气", state.fixed) { enabled -> mind.update { it.copy(fixed = enabled) } }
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
    var custom by remember(state.alias) { mutableStateOf(state.alias.takeUnless { it in wakeAliases }.orEmpty()) }
    Field("自定义符号（单个箭头、几何或数学符号）", custom, 2) { custom = it }
    if (custom.isNotEmpty() && custom != state.alias) {
        if (validWakeAlias(custom)) Link("使用 $custom 唤醒") { mind.update { it.copy(alias = custom) } }
        else Small("请选择单个独立符号，例如 △。正文标点、表情和格式符号不能用于唤醒。")
    }
    Small("在空行输入 ${state.alias} 进入待命。写好要求后按回车，普通问号会留在正文里。")
    val labels = listOf("仿写", "反驳", "续写", "查证", "执行", "静听", "普通提问")
    val actions = gestures.values.toList()
    var editing by remember { mutableStateOf("") }
    gestures.keys.filter { it != "@" }.forEach { key ->
        val index = actions.indexOf(state.wakeIntent(key) ?: gestures.getValue(key))
        PaperLink(key.replace("@", state.alias), status = labels[index]) { editing = if (editing == key) "" else key }
        if (editing == key) Choices(labels, index) { selected ->
            mind.update { it.copy(bindings = it.bindings + (key to actions[selected])) }
            editing = ""
        }
    }
    if (state.bindings.isNotEmpty()) Link("恢复默认唤醒方式") { mind.update { it.copy(bindings = emptyMap()) } }
    if (state.presence != Presence.MANUAL) {
        PaperSection("停笔后等多久")
        Choices(Rhythm.entries.map { it.title }, state.rhythm.ordinal) { index -> mind.update { it.copy(rhythm = Rhythm.entries[index]) } }
        val pace = state.rhythm
        Small("起初会在停笔约 ${pace.question / 1000.0}、${pace.cursor / 1000}、${pace.suggestion / 1000} 秒时判断。把握不足时保持安静。")
        Small("自动发送在「隐私与联网」中单独控制。")
    }
    PaperSection("学习范围")
    Toggle("学习出现时机与写作习惯", state.learn) { enabled -> mind.update { it.copy(learn = enabled) } }
    if (paper.privateEdits) {
        Small("本稿包含独处期间写下的内容，恢复陪伴后仍暂停学习和记忆引用。")
    } else if (paper.learning) {
        Toggle("允许本稿参与学习和记忆", paper.id !in state.blockedPapers) { allowed ->
            mind.update { it.copy(blockedPapers = if (allowed) it.blockedPapers - paper.id else it.blockedPapers + paper.id) }
        }
    } else Small("文稿已禁用学习。如需调整，请先修改文稿设置。")
    Small("只保存情境、统计和主动反馈。普通删除不算拒绝。每类情境积累至少 20 次正负反馈，跨 3 个写作日后才自动判断。")
    PaperSection("允许主动回应的场景")
    Scene.entries.filterNot { it == Scene.PROTECTED }.forEach { scene ->
        val status = remember(state, paper.book, paper.branch, paper.chapter, paper.id, paper.privateEdits, paper.learning, scene) {
            if (!state.enabled(paper)) null else state.encounters.lastOrNull { it.features.scene == scene &&
                it.features.inScope(paper.book, paper.branch, paper.chapter) }
                ?.let { state.predict(it.features.copy(chapter = paper.chapter), System.currentTimeMillis()) }
        }
        Toggle(scene.label, scene !in state.muted) { active -> mind.update { it.copy(muted = if (active) it.muted - scene else it.muted + scene) } }
        if (status != null) Small(status.restrained.ifBlank {
            "${status.examples} 条时机反馈 · ${status.days} 天 · ${if (status.calibrated) "已个性化" else "使用保守规则"}"
        })
    }
    Confirm("清除学习，恢复初始判断", "清除时机、风格统计、反馈和便笺。保留手动记忆和已关闭的场景。") { mind.update { it.resetLearning() } }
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
            (!currentOnly || item.visible(paper) && (item.source == paper.id || item.reach == Reach.BOOK)) &&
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
    var approved by remember(draft, area, kind) { mutableStateOf(false) }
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
    val sensitive = sensitiveMemory(draft)
    if (sensitive) {
        Small("可能含有敏感信息。保存后，相关片段可发送给当前模型。请先去掉凭据和不想分享的内容。")
        Toggle("确认允许在${(memory?.reach ?: area).label}范围使用这条记忆", approved) { approved = it }
    }
    FlowRow {
        Action("取消") { finish(null) }
        Action(if (memory == null) "保存到${area.label}" else "保存修改", chosen = true,
            enabled = draft.isNotBlank() && draft.trim() != memory?.text && (!sensitive || approved) && !state.quiet) {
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
        Small(listOf(memory.book, memory.branch, if (memory.chapter > 0) "第 ${memory.chapter} 章起" else "",
            memory.from, "来源 ${memory.source.take(8)}").filter { it.isNotBlank() }.joinToString(" · "))
        if (memory.from == "主动标记的伙伴回答") Small("这是主动保留的伙伴回答，不计入你的写作样本。")
        if (memory.replaces.isNotEmpty()) Small("已按你的纠正更新。旧版本不再用于回答。")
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
    val preferences = remember(state, paper.id, paper.learning, paper.privateEdits, paper.book, paper.branch, paper.chapter) { state.preferences(paper) }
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
                    listOf(LocalDate.ofEpochDay(run.day).toString(), history.joinToString(" · ") { it.meaning.label() })
                        .filter { it.isNotEmpty() }.joinToString(" · ")) {
                    expanded = if (open) null else run.id
                }
                if (open) {
                    Small(if (run.timingEligible) "停笔约 ${run.features.pause} 秒。已保留当时的写作情境。" else "本次不参与时机判断。")
                    if (run.voice != null) Small("本人样本，平均句长约 ${run.voice.sentence} 字。")
                    FlowRow {
                        if (canLearn) listOf(MindFeedback.DISMISS, MindFeedback.WRONG_INTENT, MindFeedback.WRONG_FACT,
                            MindFeedback.TOO_LONG, MindFeedback.WRONG_STYLE).forEach { kind ->
                            Link(kind.label()) { mind.feedback(run.id, kind) }
                        }
                        if (history.isNotEmpty()) Link("撤销上次反馈") { mind.undoFeedback(run.id) }
                        Confirm("移除此样本", "将移除这次记录、反馈和关联记忆。") { mind.cancel(run.id) }
                    }
                }
            }
        }
    }
}

private fun MindFeedback.label() = when (this) {
    MindFeedback.DISMISS -> "刚才别打扰我"
    MindFeedback.TOO_LONG -> "说得太长"
    MindFeedback.WRONG_STYLE -> "文风不对"
    MindFeedback.WRONG_INTENT -> "用途不对"
    MindFeedback.WRONG_FACT -> "事实有误"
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
    var undo by remember { mutableStateOf<(() -> Boolean)?>(null) }
    fun transfer(uri: Uri?, write: Boolean) {
        if (uri == null || waiting || pass.length !in 10..256) return
        if (uri.scheme != "content") {
            result = "无法访问这个位置，请重新选择文件。"
            return
        }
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
            val rollback = mind.restoreBackup(restored)
            if (rollback == null) result = "本机记忆尚未保存，请先完成保存再恢复。"
            else {
                pending = null
                undo = rollback
                result = "已载入本次会话。人格、学习与记忆引用已暂停。离开此页前可撤销。"
            }
        }
        Link("取消恢复") { pending = null; result = "" }
    }
    if (waiting || pending != null) return
    undo?.let { rollback ->
        Link("撤销本次恢复") {
            result = if (rollback()) "已撤销恢复，请留意加密保存状态。" else "数据已更新，不能覆盖后续修改。"
            undo = null
        }
    }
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

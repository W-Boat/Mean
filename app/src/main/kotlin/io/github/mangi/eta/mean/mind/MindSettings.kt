@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.mangi.eta.mean.mind

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.shell.Action
import io.github.mangi.eta.mean.shell.Desk
import io.github.mangi.eta.mean.shell.LeafButton
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.LeafIcon
import io.github.mangi.eta.mean.shell.LeafMenu
import io.github.mangi.eta.mean.shell.LeafSwitch
import io.github.mangi.eta.mean.shell.PageFont
import io.github.mangi.eta.mean.shell.Setting
import io.github.mangi.eta.mean.shell.SettingsConfirmation
import io.github.mangi.eta.mean.shell.SettingsSegments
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

/** Keep private drafts and passwords out of saved instance state. */
@Composable
internal fun MindSettings(mind: MeanMind, paper: Paper, modifier: Modifier = Modifier,
                          showMemories: Boolean = false, desk: Desk? = null, page: Setting = Setting.MIND,
                          visit: (Setting) -> Unit = {}, back: () -> Unit = {}) {
    val state by mind.state.collectAsState()
    LaunchedEffect(mind) {
        do {
            mind.refreshDay()
            val now = java.time.ZonedDateTime.now()
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            kotlinx.coroutines.delay(java.time.Duration.between(now, midnight).toMillis().coerceAtLeast(1000L))
        } while (true)
    }
    Column(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            if (showMemories) Heading(Setting.MEMOS.title)
            StorageNotice(state, mind)
        }
        if (!state.ready) return@Column
        val content = Modifier.fillMaxWidth().weight(1f)
        when (val current = if (showMemories) Setting.MEMOS else page) {
            Setting.MEMOS, Setting.LEARNED, Setting.REVIEW -> Memories(state, mind, paper, content, current,
                if (showMemories) null else visit)
            Setting.FEEDBACK -> FeedbackList(state, mind, paper, content)
            else -> if (desk != null) Column(content.verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                when (current) {
                    Setting.MIND -> Companion(state, desk, visit)
                    Setting.MODE -> Boundaries(state, desk, visit)
                    Setting.SIGNALS -> Signals(state, desk, visit)
                    Setting.WHY -> Explanation(state, desk)
                    Setting.DESCRIPTION -> Description(state, mind, paper, back)
                    Setting.PERSONA -> Personality(state, mind, paper, visit, back)
                    Setting.LEARNING -> Learning(state, mind, paper, visit, back)
                    Setting.MIND_BACKUP -> BackupControls(mind, paper)
                    else -> Unit
                }
            }
        }
    }
}

private fun MindState.description(paper: Paper): String = if (!enabled(paper) || !expressive) ""
    else (descriptions(paper).firstOrNull()?.text ?: character).take(90)

private val modes = listOf("独处", "自动陪伴", "全时段陪伴")
private val modeNotes = listOf("只在你明确同意时回应一次。独写时不检测、不学习。",
    "停笔时，偶尔递来一句。你继续写，它就让开。", "纸面上留一支安静的光标。离开编辑器就停下，不在后台读稿。")

private fun Desk.mode(state: MindState) = when {
    options.quiet || state.quiet -> 0
    state.presence == Presence.ACTIVE -> 2
    state.presence == Presence.MANUAL -> -1
    else -> 1
}

private fun Desk.chooseMode(index: Int) {
    if (index == 0) configure(options.copy(quiet = true)) else {
        if (options.quiet) configure(options.copy(quiet = false))
        resumeListeningMode()
        mind.update { it.copy(presence = if (index == 2) Presence.ACTIVE else Presence.PARTNER, quietUntil = 0) }
    }
}

@Composable
private fun Companion(state: MindState, desk: Desk, visit: (Setting) -> Unit) {
    val mode = desk.mode(state)
    val paper = desk.paper
    val desc = state.description(paper)
    val colors = Ink.current
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 19.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.padding(top = 5.dp).width(3.dp).height(29.dp).background(colors.blue, RoundedCornerShape(2.dp)))
        Column(Modifier.weight(1f)) {
            BasicText(when {
                mode == 0 -> "留给你一个人写。"
                desk.listening -> "我在。"
                !state.expressive -> "陪伴方式"
                else -> "${state.name} · ${state.mood}"
            }, Modifier.semantics { heading() }, style = TextStyle(color = colors.ink, fontFamily = PageFont,
                fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 37.sp))
            Small(when {
                mode == 0 -> "只在你明确叫我时出现一次。"
                desk.listening -> "不追问，不给建议。"
                !state.enabled(paper) -> "本篇暂停自动学习与记忆引用。"
                mode == -1 -> "仅召唤，主动提问时才回应。"
                state.quietUntil > System.currentTimeMillis() -> "暂时安静，仍可主动提问。"
                desc.isNotBlank() -> "由你的描述决定。"
                else -> if (state.expressive) hearts[state.mood].orEmpty() else "使用默认语气。"
            })
        }
    }
    SettingsSegments(modes, mode, desk::chooseMode)
    Small(modeNotes.getOrNull(mode) ?: "当前只响应主动提问，可在陪伴边界中调整。")
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        LeafButton(if (desk.listening) "结束安静陪伴" else "静静陪我", Modifier.weight(1f), soft = true) {
            desk.closePages()
            if (desk.listening) desk.resumeListeningMode() else desk.listenOnly()
        }
        LeafButton("继续写", Modifier.weight(1f)) { desk.closePages() }
    }
    LeafMenu("补充描述", "edit", desc.ifBlank { "不填也可以。心境、文风和意图会跟着这段话走。" }) { visit(Setting.DESCRIPTION) }
    LeafGroup {
        LeafMenu("长期记忆与文风", "book", if (state.learn && state.enabled(paper)) "从反馈中归纳稳定偏好。" else "暂停自动学习。") { visit(Setting.MEMOS) }
        LeafMenu("符号与意图", "line", if (state.enabled(paper)) "${state.alias} · 唤醒与意图判断" else "独处或私密稿不推断。") { visit(Setting.SIGNALS) }
        LeafMenu("自动学习", "layers", if (state.learn) "开启" else "关闭") { visit(Setting.LEARNING) }
        LeafMenu("陪伴边界", "shield", "独处、私密稿与停顿时间。") { visit(Setting.MODE) }
        LeafMenu("伙伴名字与表达", "person", state.name) { visit(Setting.PERSONA) }
    }
    Small("只有你能改正文。联网回答和自动发送分别由你授权。")
}

@Composable
private fun Boundaries(state: MindState, desk: Desk, visit: (Setting) -> Unit) {
    val paper = desk.paper
    val mode = desk.mode(state)
    val mind = desk.mind
    val options = desk.options
    var release by remember(paper.id, paper.privateEdits) { mutableStateOf(false) }
    LeafGroup {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            modes.forEachIndexed { index, name ->
                Row(Modifier.fillMaxWidth().heightIn(min = 53.dp).selectable(mode == index, role = Role.RadioButton) {
                    desk.chooseMode(index)
                }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label(name, size = 16, color = if (mode == index) Ink.current.blue else Ink.current.ink)
                        Small(modeNotes[index])
                    }
                    if (mode == index) LeafIcon("yes", color = Ink.current.blue)
                }
                if (index < modes.lastIndex) Rule()
            }
        }
    }
    if (mode == 1) {
        Heading("停笔多久再靠近")
        val durations = listOf(3, 8, 15)
        SettingsSegments(durations.map { "$it 秒" }, durations.indexOf(options.pauseSeconds)) {
            desk.configure(desk.options.copy(pauseSeconds = durations[it]))
        }
        Small("最早在这段停顿后判断。引用、对白和连续输入时保持安静。")
    }
    LeafGroup {
        LeafSwitch("隐藏纸上的回答", options.hide, "仍可在本篇回答中查看。") { desk.configure(desk.options.copy(hide = it)) }
        ExcludePaper(state, mind, paper)
        LeafSwitch("保持本篇私密", paper.privateEdits, "解除前不参与自动判断。") {
            if (it) desk.setPaperPrivate(true) else release = true
        }
        LeafMenu("自动学习", detail = if (state.learn) "自动" else "已关闭") { visit(Setting.LEARNING) }
        LeafMenu("刚才为什么出现") { visit(Setting.WHY) }
        LeafMenu("工具与权限", "shield") { visit(Setting.TOOLS) }
        LeafMenu("隐私与联网") { visit(Setting.PRIVACY) }
    }
    if (release) SettingsConfirmation("解除本篇私密？", "包括独处期间写下的内容在内，本稿会按当前授权参与判断、学习或引用。", "解除私密", { release = false }) {
        release = false
        if (desk.paper.id == paper.id) desk.setPaperPrivate(false)
    }
    if (mode != 0) {
        Heading("更多陪伴方式")
        PresenceControls(state, mind)
        if (state.presence != Presence.MANUAL) {
            Heading("判断节奏")
            Choices(Rhythm.entries.map { it.title }, state.rhythm.ordinal) { index -> mind.update { it.copy(rhythm = Rhythm.entries[index]) } }
            val pace = state.rhythm
            Small("问题、光标和建议的基础等待时间分别是 ${pace.question / 1000.0}、${pace.cursor / 1000} 和 ${pace.suggestion / 1000} 秒。把握不足时保持安静。")
        }
    }
}

@Composable
private fun ExcludePaper(state: MindState, mind: MeanMind, paper: Paper) {
    LeafSwitch("本篇不参与学习", !paper.learning || paper.id in state.blockedPapers,
        if (paper.learning) "同时暂停本篇的记忆引用。" else "已在文稿详情中禁止学习。", enabled = paper.learning) { exclude ->
        mind.update { it.copy(blockedPapers = if (exclude) it.blockedPapers + paper.id else it.blockedPapers - paper.id) }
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
private fun GuardDraft(changed: Boolean, close: () -> Unit) {
    var confirm by remember(changed) { mutableStateOf(false) }
    BackHandler(changed) { confirm = true }
    if (confirm) SettingsConfirmation("放弃未保存的修改？", "返回后将丢弃这次修改。", "放弃修改", { confirm = false }) {
        confirm = false
        close()
    }
}

@Composable
private fun Preview(text: String) {
    BasicText(text, Modifier.fillMaxWidth().padding(vertical = 12.dp).background(Ink.current.mist, RoundedCornerShape(18.dp))
        .padding(18.dp), style = TextStyle(color = Ink.current.ink, fontFamily = PageFont, fontSize = 18.sp, lineHeight = 31.sp))
}

@Composable
private fun Description(state: MindState, mind: MeanMind, paper: Paper, back: () -> Unit) {
    Small("想让我换一种方式，就补充一句。它会优先于自动判断。")
    if (!state.expressive || !state.enabled(paper)) {
        Small("已暂停个性化表达。请先开启伙伴人格，并确认本篇允许使用描述。")
        return
    }
    val scopes = Reach.entries.filter { it != Reach.BOOK || paper.book.isNotBlank() }
    var scope by remember(paper.id, paper.book) { mutableStateOf(Reach.PAGE) }
    val original = state.guidance.lastOrNull { it.reach == scope && it.appliesTo(paper) }?.text
        ?: if (scope == Reach.PERSONAL) state.character else ""
    var character by remember(original, scope) { mutableStateOf(original) }
    val focus = LocalFocusManager.current
    val changed = character != original
    GuardDraft(changed, back)
    if (!changed) SettingsSegments(scopes.map { it.label }, scopes.indexOf(scope)) { scope = scopes[it] }
    Small(when (scope) {
        Reach.PAGE -> "只用于本稿。"
        Reach.BOOK -> "限本书当前分支，从这一章起生效。"
        Reach.PERSONAL -> "用于所有获准的文稿。"
    } + "描述会提供给当前模型。")
    Field("${scope.label}的表达偏好", character, 360, multiline = true) { character = it }
    if (character.isEmpty()) Small("例如，温柔一点，短句，只提问，不续写。")
    fun save(value: String) {
        character = value.trim()
        mind.update { it.describe(paper, scope, character) }
        focus.clearFocus()
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        LeafButton("恢复自动", Modifier.weight(1f), soft = true, enabled = original.isNotEmpty() || changed) { save("") }
        LeafButton("按描述来", Modifier.weight(1f), enabled = changed && character.isNotBlank()) { save(character) }
    }
    if (changed) Link("取消修改") { character = original; focus.clearFocus() }
}

private val roles = linkedMapOf("倾听" to "先倾听，不急着建议。", "共创" to "和我一起探索下一句。",
    "反驳" to "指出我的推理漏洞，给出不同看法。", "编辑" to "像编辑一样帮我打磨措辞。")

@Composable
private fun Personality(state: MindState, mind: MeanMind, paper: Paper, visit: (Setting) -> Unit, back: () -> Unit) {
    var name by remember(state.name) { mutableStateOf(state.name) }
    val focus = LocalFocusManager.current
    val changed = name != state.name
    GuardDraft(changed, back)
    Field("给伙伴取个名字", name, 32) { name = it }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Action("保留名字", chosen = true, enabled = changed && name.isNotBlank()) {
            name = name.trim()
            mind.update { it.copy(name = name) }
            focus.clearFocus()
        }
        if (changed) Link("取消修改") { name = state.name; focus.clearFocus() } else Small("所有文稿")
    }
    if (changed) return
    Toggle("使用伙伴人格", state.expressive) { enabled -> mind.update { it.copy(expressive = enabled) } }
    if (state.expressive) {
        if (state.enabled(paper)) {
            Heading("表达倾向")
            val current = state.descriptions(paper).firstOrNull { it.reach == Reach.PAGE }?.text.orEmpty()
            var replacement by remember(current) { mutableStateOf<String?>(null) }
            SettingsSegments(roles.keys.toList(), roles.values.indexOf(current)) { index ->
                val value = roles.values.elementAt(index)
                if (current.isNotEmpty() && current !in roles.values) replacement = value
                else mind.update { it.describe(paper, Reach.PAGE, value) }
            }
            Small("只修改本篇补充描述，提问时会提供给当前模型。")
            replacement?.let { value -> SettingsConfirmation("替换本篇描述？", value, "替换", { replacement = null }) {
                replacement = null
                mind.update { it.describe(paper, Reach.PAGE, value) }
            } }
        }
        Heading("此刻的心境")
        Preview(state.mood)
        Small(hearts[state.mood].orEmpty() + "随近期互动调整，久未交流会回到平静。")
        Toggle("固定当前语气", state.fixed) { enabled -> mind.update { it.copy(fixed = enabled) } }
    }
    LeafGroup {
        LeafMenu("补充描述", detail = "优先于自动心境和文风。") { visit(Setting.DESCRIPTION) }
        LeafMenu("文风与学习", "edit") { visit(Setting.LEARNING) }
        LeafMenu("思想回顾", "book") { visit(Setting.REVIEW) }
        LeafMenu("备份与恢复", "archive") { visit(Setting.MIND_BACKUP) }
    }
    Small("人格不改变事实、权限或预算。")
}

@Composable
private fun Explanation(state: MindState, desk: Desk) {
    val paper = desk.paper
    val latest = if (state.enabled(paper)) state.encounters.lastOrNull { it.paper == paper.id && !it.explicit } else null
    Preview(when {
        !state.enabled(paper) -> "本篇已暂停判断。"
        latest == null -> "本篇还没有主动出现的记录。"
        else -> "${latest.features.scene.label} · 停笔约 ${latest.features.pause} 秒"
    })
    Heading("本地判断")
    Small(when (latest?.action) {
        MindAction.CURSOR -> "当时只留下光标。"
        MindAction.ANSWER -> "当时判断适合回应。"
        MindAction.SUGGEST -> "当时判断可以递来一句建议。"
        MindAction.SILENT -> "当时保持安静。"
        null -> "只在获准的文稿上记录时机。"
    })
    Heading("动作限制")
    Small("建议不会自动写入正文。${if (desk.options.automaticSend) "已授权自动发送，实际发送仍受离线状态等限制。" else "自动发送已关闭。"}")
    Heading("冷却")
    Small(if (state.waitingForSummons(System.currentTimeMillis())) "目前只响应主动提问。" else "继续输入时，建议就会让开。")
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        LeafButton("这次别打扰", Modifier.weight(1f), soft = true) {
            desk.discardTransient()
            desk.mind.update { it.copy(quietUntil = maxOf(it.quietUntil, System.currentTimeMillis() + 15 * 60_000L)) }
        }
        LeafButton("本篇安静", Modifier.weight(1f), soft = true) { desk.setPaperPrivate(true) }
    }
    Small("这次暂停 15 分钟。本篇安静会将本稿设为私密，可在陪伴边界中解除。")
}

@Composable
private fun Signals(state: MindState, desk: Desk, visit: (Setting) -> Unit) {
    val mind = desk.mind
    val paper = desk.paper
    val reading = remember(paper, state.enabled(paper)) {
        if (state.enabled(paper) && paper.text.isNotBlank()) readContext(paper, "", "", false, false) else null
    }
    Heading("想做什么")
    Preview(reading?.scene?.label ?: "未判断")
    Small("独立疑问偏向讨论。引号内的对白不自动接话。")
    Heading("合适的符号")
    Preview(when (reading?.scene) {
        null, Scene.PROTECTED -> "未判断"
        Scene.QUESTION -> "？　……　——"
        Scene.PROSE, Scene.OPEN -> "「」　“”　……"
        else -> "，　。　《》"
    })
    Small("这里只给出建议，不会替你插入。")
    LeafMenu("为什么出现") { visit(Setting.WHY) }
    LeafButton("回到纸上", Modifier.fillMaxWidth()) { desk.closePages() }
    Spacer(Modifier.height(20.dp))
    Heading("唤醒符号")
    Small(if (desk.options.literal) "已把 @ 当普通字符，输入唤醒已暂停。" else "可另选一个符号，@ 始终可用。")
    Choices(wakeAliases, wakeAliases.indexOf(state.alias)) { i -> mind.update { it.copy(alias = wakeAliases[i]) } }
    var custom by remember(state.alias) { mutableStateOf(state.alias.takeUnless { it in wakeAliases }.orEmpty()) }
    Field("自定义符号（单个箭头、几何或数学符号）", custom, 2) { custom = it }
    if (custom.isNotEmpty() && custom != state.alias) {
        if (validWakeAlias(custom)) Link("使用 $custom 唤醒") { mind.update { it.copy(alias = custom) } }
        else Small("请选择单个独立符号，例如 △。正文标点、表情和格式符号不能用于唤醒。")
    }
    if (!desk.options.literal) Small("在空行输入 ${state.alias} 进入待命。写好要求后按回车，普通问号会留在正文里。")
    val labels = listOf("仿写", "反驳", "续写", "查证", "执行", "静听", "普通提问")
    val actions = gestures.values.toList()
    var editing by remember { mutableStateOf("") }
    gestures.keys.filter { it != "@" }.forEach { key ->
        val index = actions.indexOf(state.wakeIntent(key) ?: gestures.getValue(key))
        PaperLink(key.replace("@", state.alias), status = labels.getOrNull(index) ?: "普通提问") { editing = if (editing == key) "" else key }
        if (editing == key) Choices(labels, index) { selected ->
            mind.update { it.copy(bindings = it.bindings + (key to actions[selected])) }
            editing = ""
        }
    }
    if (state.bindings.isNotEmpty()) Link("恢复默认唤醒方式") { mind.update { it.copy(bindings = emptyMap()) } }
}

@Composable
private fun Learning(state: MindState, mind: MeanMind, paper: Paper, visit: (Setting) -> Unit, back: () -> Unit) {
    var draft by remember(paper.id) { mutableStateOf("") }
    var approved by remember(draft) { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val enabled = state.enabled(paper)
    val focus = LocalFocusManager.current
    GuardDraft(draft.isNotEmpty(), back)
    LeafGroup {
        LeafSwitch("允许自动学习", state.learn, "只在本机归纳写作偏好，文稿原句不自动记入长期记忆。") {
            mind.update { s -> s.copy(learn = it) }
        }
        ExcludePaper(state, mind, paper)
    }
    if (!state.learn || !enabled) Small("本篇不采样。既有记录仍可查看、修改或忘记。")
    if (enabled && state.memory) {
        Field("本篇偏好", draft, 200, multiline = true) { draft = it; result = "" }
        Small("供当前模型参考，只用于本篇。")
        val sensitive = sensitiveMemory(draft)
        if (sensitive) Toggle("这条偏好可能含敏感信息，确认允许引用", approved) { approved = it }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Action(if (draft.isEmpty()) "只提问，不续写" else "取消修改", Modifier.weight(1f)) {
                draft = if (draft.isEmpty()) "只提问，不续写" else ""
            }
            LeafButton("记住", enabled = draft.isNotBlank() && (!sensitive || approved)) {
                val item = memoryFrom(paper, draft.trim(), Kind.PREFERENCE, Reach.PAGE, state.day)
                mind.update { if (it.enabled(paper)) it.add(item) else it }
                if (mind.state.value.memories.any { it.id == item.id }) {
                    result = "已记住。"
                    draft = ""
                    focus.clearFocus()
                } else result = "没有保存。请检查是否已记过这条偏好。"
            }
        }
        if (result.isNotEmpty()) Small(result)
    }
    if (draft.isNotEmpty() && enabled && state.memory) return
    LeafGroup {
        LeafSwitch("下次提问时使用", state.memory, "管理所有获准文稿的记忆引用。") { allow -> mind.update { it.copy(memory = allow) } }
        LeafMenu("偏好与出处", detail = "本机保存，不跨设备。") { visit(Setting.LEARNED) }
        LeafMenu("长期记忆与文风", detail = "查看自动归纳的偏好。") { visit(Setting.MEMOS) }
        LeafMenu("学习与反馈", detail = "查看样本或撤回反馈。") { visit(Setting.FEEDBACK) }
    }
    Heading("本篇行为")
    val events = remember(paper.id, state.encounters, state.feedback) {
        val ids = state.encounters.filter { it.paper == paper.id }.map { it.id }.toSet()
        state.feedback.filter { it.decisionId in ids }
    }
    Small("已记录 ${events.size} 次选择。")
    events.takeLast(4).asReversed().forEach { event ->
        val date = java.time.Instant.ofEpochMilli(event.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        Label("${event.meaning.label()} · $date", Modifier.padding(vertical = 5.dp))
    }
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
private fun Memories(state: MindState, mind: MeanMind, paper: Paper, modifier: Modifier,
                     page: Setting, visit: ((Setting) -> Unit)?) {
    var query by remember { mutableStateOf("") }
    var currentOnly by remember { mutableStateOf(page != Setting.LEARNED) }
    var editing by remember { mutableStateOf<Memory?>(null) }
    var adding by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val records = remember(state.memories, page, currentOnly, query, paper.id, paper.book, paper.branch, paper.chapter) {
        val term = query.trim()
        state.memories.asReversed().filter { item ->
            (page != Setting.LEARNED || item.kind == Kind.PREFERENCE) &&
                (page != Setting.REVIEW || item.kind == Kind.THOUGHT) &&
                (!currentOnly || item.visible(paper) && (item.source == paper.id || item.reach == Reach.BOOK)) &&
                (term.isEmpty() || item.text.contains(term, true) || item.book.contains(term, true))
        }
    }
    val replaced = remember(state.memories) { state.memories.mapNotNull { it.replaces.ifEmpty { null } }.toSet() }
    if (adding || editing != null) {
        BackHandler { editing = null; adding = false }
        Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp)) {
            MemoryEditor(state, mind, paper, editing) { saved ->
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
    val selected = records.firstOrNull { it.id == expanded }
    if (selected != null) {
        BackHandler { expanded = null }
        Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            Heading(selected.kind.label)
            MemoryDetails(mind, state, selected, selected.id in replaced) { editing = selected }
            LeafButton("返回列表", Modifier.fillMaxWidth().padding(top = 12.dp), soft = true) { expanded = null }
        }
        return
    }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        if (page == Setting.MEMOS) item(key = "voice") {
            val voice = remember(paper, state.learn, state.enabled(paper)) {
                if (state.learn && state.enabled(paper)) voiceOf(paper) else null
            }
            Heading("文风拟合")
            Preview(when {
                !state.learn || !state.enabled(paper) -> "本篇学习已暂停。"
                voice == null -> "还没有足够的本人写作样本。"
                else -> buildList {
                    add("平均每句约 ${voice.sentence} 字")
                    if (voice.firstPerson) add("第一人称")
                    if (voice.ellipsis) add("省略号留白")
                    if (voice.questioning) add("常用问句")
                    if (voice.spare) add("标点简净")
                }.joinToString(" · ")
            })
            Small("只估算本篇光标附近的文字，采纳的原句不计入你的文风样本。")
            if (visit != null) LeafMenu("补充描述", detail = state.description(paper).ifEmpty { "使用自动判断" }) { visit(Setting.DESCRIPTION) }
            Heading("长期记忆")
            val preferences = remember(state, paper) { state.preferences(paper) }
            if (preferences.isNotEmpty()) {
                Small("根据反馈和样本自动归纳")
                preferences.forEach { Label(it, Modifier.padding(vertical = 5.dp)) }
                if (visit != null) LeafMenu("查看反馈与样本") { visit(Setting.FEEDBACK) }
            }
            if (visit != null) LeafMenu("调整或清空", detail = if (state.learn) "自动学习" else "自动学习已关") { visit(Setting.LEARNING) }
        }
        if (page == Setting.REVIEW) item(key = "echo") {
            Toggle("回顾标记过的记忆", state.echo) { allowed -> mind.update { it.copy(echo = allowed) } }
            Small("开启人格、学习和记忆后，每天最多生成一则便笺。只用明确标记的材料，不推送。")
        }
        item(key = "filters", contentType = "filters") {
            if (page == Setting.MEMOS) {
                Toggle("将记忆用于回答", state.memory) { allowed -> mind.update { it.copy(memory = allowed) } }
                Small(when {
                    !state.memory -> "已暂停引用，原有记忆保留在本机。"
                    !state.enabled(paper) -> "本稿已暂停引用和新增记忆。请查看文稿隐私与学习设置。"
                    else -> "相关记忆片段会提供给当前模型。可单独暂停或忘记。"
                })
                if (state.enabled(paper) && state.memory) Link("添加记忆") { adding = true }
            }
            Field("查找记忆", query, 120) { query = it }
            SettingsSegments(listOf("本稿与本书", "全部"), if (currentOnly) 0 else 1) { currentOnly = it == 0 }
            if (records.isEmpty()) Small(when {
                query.isNotBlank() -> "没有匹配的记忆，试试其他词。"
                page == Setting.REVIEW -> "还没有可回顾的便笺。"
                page == Setting.LEARNED -> "尚未保存偏好。"
                currentOnly && state.memories.isNotEmpty() -> "这里还没有记忆，切到「全部」可查看其他文稿的记录。"
                else -> "还没有保存过记忆。"
            })
        }
        items(records, key = { "memory:${it.id}" }, contentType = { "memory" }) { item ->
            Column(Modifier.fillMaxWidth()) {
                Rule()
                PaperLink(item.text.take(96), buildString {
                    append("${item.kind.label} · ${item.reach.label} · ${LocalDate.ofEpochDay(item.day)}")
                    if (item.paused || item.source in state.blockedPapers) append(" · 已暂停")
                    if (item.id in replaced) append(" · 已更新")
                }) { expanded = item.id }
            }
        }
    }
}

@Composable
private fun MemoryEditor(state: MindState, mind: MeanMind, paper: Paper, memory: Memory?, finish: (Memory?) -> Unit) {
    var draft by remember(memory) { mutableStateOf(memory?.text.orEmpty()) }
    var area by remember(paper.book) { mutableStateOf(Reach.PAGE) }
    var kind by remember { mutableStateOf(Kind.FACT) }
    var problem by remember { mutableStateOf("") }
    var approved by remember(draft, area, kind) { mutableStateOf(false) }
    GuardDraft(draft != memory?.text.orEmpty()) { finish(null) }
    Field(if (memory == null) "写下一条记忆" else "更新${memory.kind.label}", draft, 2000, multiline = true) {
        draft = it
        problem = ""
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
private fun MemoryDetails(mind: MeanMind, state: MindState, memory: Memory, replaced: Boolean, edit: () -> Unit) {
    Preview(memory.text)
    LeafGroup {
        Label("范围　${memory.reach.label}", Modifier.padding(vertical = 12.dp))
        Label("来源　${memory.from}", Modifier.padding(vertical = 12.dp))
        Label("日期　${LocalDate.ofEpochDay(memory.day)}", Modifier.padding(vertical = 12.dp))
        Label("有效期　${memory.expires?.let { LocalDate.ofEpochDay(it) } ?: "直到忘记"}", Modifier.padding(vertical = 12.dp))
    }
    if (memory.kind == Kind.PREFERENCE) {
        val resolver = LocalContext.current.contentResolver
        val scope = rememberCoroutineScope()
        var status by remember(memory.id) { mutableStateOf("") }
        var approved by remember(memory.id) { mutableStateOf(false) }
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            val authorized = approved
            approved = false
            if (authorized && uri?.scheme == "content" && memory in mind.state.value.memories) scope.launch {
                status = try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(memory.text) }
                    }
                    "已导出这条偏好。"
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { "无法写入此位置，请重新选择。" }
            }
        }
        Confirm("导出偏好", "将这条偏好以明文保存到你选择的位置。") {
            approved = true
            runCatching { save.launch("Mean-偏好.txt") }.onFailure { approved = false; status = "无法打开文件选择器。" }
        }
        if (status.isNotBlank()) Small(status)
    }
    Column {
        Small(listOf(memory.book, memory.branch, if (memory.chapter > 0) "第 ${memory.chapter} 章起" else "",
            "来源文稿 ${memory.source.take(8)}").filter { it.isNotBlank() }.joinToString(" · "))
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
    LeafSwitch(label, active, change = toggle)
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

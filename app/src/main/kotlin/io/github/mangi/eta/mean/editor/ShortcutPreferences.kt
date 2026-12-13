package io.github.mangi.eta.mean.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.shell.Action
import io.github.mangi.eta.mean.shell.Entry
import io.github.mangi.eta.mean.shell.Flag
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.Label
import io.github.mangi.eta.mean.shell.PaperChoice
import io.github.mangi.eta.mean.shell.PaperLink

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShortcutPreferences(vault: MeanVault, expandedInitially: Boolean = false) {
    LaunchedEffect(vault) { ShortcutStore.open { vault } }
    val loaded by ShortcutStore.state.collectAsState()
    val failed by ShortcutStore.failed.collectAsState()
    if (failed) {
        Action(if (loaded == null) "快捷栏未能读取，点此重试" else "快捷栏尚未保存，点此重试", chosen = true) {
            ShortcutStore.retry(vault)
        }
    }
    val config = loaded ?: return
    var expanded by remember { mutableStateOf(expandedInitially) }
    if (!expandedInitially) {
        PaperLink("编辑快捷栏", "固定顺序、自定义片段与本机推荐", if (expanded) "收起" else "${config.pinned.size} 项") {
            expanded = !expanded
        }
    }
    if (!expanded) return
    var editing by remember { mutableStateOf<Int?>(null) }
    var reset by remember { mutableStateOf(false) }
    val colors = Ink.current
    var previewHint by remember { mutableStateOf("") }
    var proposed by remember { mutableStateOf<Tool?>(null) }
    fun showHint(text: String) {
        proposed = null
        previewHint = text
    }
    val previewStyle = PaperStyle(background = colors.paper.toArgb(), ink = colors.ink.toArgb(), accent = colors.accent.toArgb())
    val suggestions = remember(config) { config.suggestions(WritingContext.TEXT, false) }
    Label("快捷栏预览", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), strong = true)
    Box(Modifier.fillMaxWidth().testTag("mean_shortcut_preview")) {
        ShortcutStrip(previewStyle, config, suggestions, selection = false, opened = false,
            onKey = { slot ->
                val pinned = slot.pinnedIndex
                if (pinned != null) {
                    editing = pinned.takeUnless { editing == it }
                    showHint("")
                } else if (config.pinned.any { it.symbol == slot.key.symbol }) {
                    showHint("这个符号已用作自定义按键")
                } else if (config.pinned.size < ShortcutConfig.LIMIT) {
                    proposed = slot.key.tool
                    previewHint = "${slot.key.title} · 点击下方按钮固定"
                    editing = null
                } else showHint("常用区已满，可先移除一项")
                reset = false
            }, onAsk = {}, toggle = { showHint("更多 · 打开格式、符号和光标工具") },
            hint = ::showHint, onDelete = { showHint("退格 · 删除选区或前一个字符") }, editing = editing)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.ink.copy(alpha = .1f)))
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(previewHint.ifEmpty { "长按下方按键拖动排序，轻点编辑。" }, size = 14, color = colors.muted)
        if (config.pinned.isNotEmpty()) ShortcutOrder(config.pinned, editing) {
            editing = it
            reset = false
            showHint("")
        }
        val candidate = proposed
        if (candidate != null && config.pinned.none { it.tool == candidate } && config.pinned.size < ShortcutConfig.LIMIT) {
            Action("固定${candidate.title}", chosen = true) {
                ShortcutStore.change { it.copy(pinned = it.pinned + Shortcut(candidate)) }
                showHint("已固定${candidate.title}")
                editing = config.pinned.size
            }
        }
        if (config.pinned.size < ShortcutConfig.LIMIT) {
            Action("＋ 添加操作、符号或片段", chosen = true) { editing = config.pinned.size; showHint(""); reset = false }
        }
        val index = editing
        if (index != null) {
            key(index, config.pinned.getOrNull(index)) {
                config.pinned.getOrNull(index)?.let { item -> Label("${index + 1} / ${config.pinned.size}　${item.title}", strong = true) }
                ShortcutForm(config, index) { editing = it }
            }
        } else if (reset) {
            Label("恢复默认顺序会删除自定义项，保留使用记录。", size = 14)
            FlowRow {
                Action("确认恢复", chosen = true) {
                    ShortcutStore.change { it.copy(pinned = ShortcutConfig.defaults) }
                    reset = false
                }
                Action("取消") { reset = false }
            }
        } else if (config.pinned != ShortcutConfig.defaults) {
            Action("恢复默认常用区") { reset = true; showHint("") }
        }
        Flag("按输入习惯推荐", config.recommend) { enabled ->
            ShortcutStore.change { it.copy(recommend = enabled) }
        }
        Label("按频率、最近使用和书写场景推荐，固定顺序不变。本机加密保存内置按键计数和最近 16 次按键及场景。独处或关闭学习时暂停。",
            size = 14, color = colors.muted)
        Action(if (config.counts.isEmpty()) "暂无使用记录" else "清除使用记录", enabled = config.counts.isNotEmpty()) {
            ShortcutStore.change { it.copy(counts = emptyMap(), recent = emptyList()) }
        }
    }
}

private enum class KeyKind(val title: String) { ACTION("操作"), SYMBOL("符号"), PAIR("成对符号"), TEXT("文本片段") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortcutForm(config: ShortcutConfig, index: Int, select: (Int?) -> Unit) {
    val previous = config.pinned.getOrNull(index)
    var kind by remember {
        mutableStateOf(when {
            previous == null -> KeyKind.SYMBOL
            previous.tool != null -> KeyKind.ACTION
            previous.pair -> KeyKind.PAIR
            previous.right.isEmpty() && previous.left == previous.label -> KeyKind.SYMBOL
            else -> KeyKind.TEXT
        })
    }
    var chosen by remember { mutableStateOf(previous?.tool) }
    var label by remember { mutableStateOf(previous?.label.orEmpty()) }
    var left by remember { mutableStateOf(previous?.left.orEmpty()) }
    var right by remember { mutableStateOf(previous?.right.orEmpty()) }
    var removing by remember { mutableStateOf(false) }
    val colors = Ink.current
    if (previous != null) {
        FlowRow {
            Action("前移", enabled = index > 0) { ShortcutStore.change { it.move(index, -1) }; select(index - 1) }
            Action("后移", enabled = index < config.pinned.lastIndex) { ShortcutStore.change { it.move(index, 1) }; select(index + 1) }
            Action(if (removing) "确认删除" else "移除") {
                if (previous.tool == null && !removing) removing = true else {
                    ShortcutStore.change { it.copy(pinned = it.pinned.filterIndexed { i, _ -> i != index }) }
                    select(null)
                }
            }
            if (removing) Action("保留") { removing = false }
        }
    }
    FlowRow(Modifier.fillMaxWidth().selectableGroup()) {
        KeyKind.entries.forEach { option -> PaperChoice(option.title, kind == option) { kind = option } }
    }
    val candidate = when (kind) {
        KeyKind.ACTION -> {
            val groups = remember {
                val formats = formatFaces.map { it.tool }.toSet()
                val symbols = punctuationKeys.toSet()
                mapOf("常规" to Tool.entries.filter { it !in symbols && it !in formats },
                    "格式" to formats.toList(), "标点" to symbols.toList())
            }
            var group by remember { mutableStateOf(groups.entries.firstOrNull { previous?.tool in it.value }?.key ?: "常规") }
            val available = groups.getValue(group).filter { tool -> tool == previous?.tool || config.pinned.none { it.tool == tool } }
            FlowRow(Modifier.fillMaxWidth().selectableGroup()) {
                groups.keys.forEach { name -> PaperChoice(name, group == name) { group = name; chosen = null } }
            }
            Label(if (available.isEmpty()) "这一组的按键都已固定" else "选择要固定的按键", size = 14, color = colors.muted)
            FlowRow(Modifier.fillMaxWidth().selectableGroup()) {
                available.forEach { tool -> PaperChoice(tool.title, chosen == tool) { chosen = tool } }
            }
            chosen?.let { Shortcut(it) }
        }
        KeyKind.SYMBOL -> {
            Entry(left, "输入符号，如 ※ 或 @", Modifier.fillMaxWidth()) { left = it }
            Label("按字面插入，不触发唤醒。最多 12 个字符。", size = 14, color = colors.muted)
            Shortcut(label = left, left = left)
        }
        KeyKind.PAIR, KeyKind.TEXT -> {
            val pair = kind == KeyKind.PAIR
            Entry(label, "按键名称，最多 12 个字符", Modifier.fillMaxWidth()) { label = it }
            Entry(left, if (pair) "左侧符号" else "光标前的文字", Modifier.fillMaxWidth()) { left = it }
            Entry(right, if (pair) "右侧符号" else "光标后的文字，可留空", Modifier.fillMaxWidth()) { right = it }
            Label(if (pair) "插入后光标居中，有选区时包住原文。" else "片段替换选区，光标停在两段之间。上下两段合计最多 2048 个字符。",
                size = 14, color = colors.muted)
            Label(left + "▏" + right, color = colors.accent, lines = 4)
            Shortcut(label = label.trim(), left = left, right = right, pair = pair)
        }
    }
    val duplicate = candidate != null && config.pinned.withIndex().any { (i, item) -> i != index && item.symbol == candidate.symbol }
    if (duplicate) Label("这个按键已在常用区，请换个名称。", size = 14, color = colors.accent)
    FlowRow {
        Action(if (previous == null) "加入常用区" else "保存更改", chosen = true,
            enabled = candidate?.valid == true && !duplicate && candidate != previous) {
            if (candidate != null) {
                ShortcutStore.change { config ->
                    val updated = config.pinned.toMutableList()
                    if (previous == null) updated.add(candidate) else updated[index] = candidate
                    config.copy(pinned = updated)
                }
                select(null)
            }
        }
        Action("取消") { select(null) }
    }
}

package io.github.mangi.eta.mean.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
internal fun ShortcutPreferences(vault: MeanVault) {
    LaunchedEffect(vault) { ShortcutStore.open { vault } }
    val loaded by ShortcutStore.state.collectAsState()
    val failed by ShortcutStore.failed.collectAsState()
    if (failed) {
        Action(if (loaded == null) "快捷栏未能读取，点此重试" else "快捷栏尚未保存，点此重试", chosen = true) {
            ShortcutStore.retry(vault)
        }
    }
    val config = loaded ?: return
    var expanded by remember { mutableStateOf(false) }
    PaperLink("编辑快捷栏", "固定顺序、自定义片段与本机推荐", if (expanded) "收起" else "${config.pinned.size} 项") {
        expanded = !expanded
    }
    if (!expanded) return
    var editing by remember { mutableStateOf<Int?>(null) }
    var reset by remember { mutableStateOf(false) }
    val colors = Ink.current
    Column(Modifier.fillMaxWidth().background(colors.sheet, RoundedCornerShape(16.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label("常用区", strong = true)
        Label("点按一项即可更改或移动。放不下的按键和其余工具都在快捷栏末尾的「更多」里。", size = 14, color = colors.muted)
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            config.pinned.forEachIndexed { i, item ->
                PaperChoice(item.title, editing == i) { editing = if (editing == i) null else i; reset = false }
            }
            if (config.pinned.size < ShortcutConfig.LIMIT) {
                Action("＋ 添加", chosen = true) { editing = config.pinned.size; reset = false }
            }
        }
        val index = editing
        if (index != null) {
            key(index, config.pinned.getOrNull(index)) {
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
            Action("恢复默认常用区") { reset = true }
        }
        Flag("按输入习惯推荐", config.recommend) { enabled ->
            ShortcutStore.change { it.copy(recommend = enabled) }
        }
        Label("按行首、正文、对白、标记和选区分别计数。常用区后最多推荐三项，使用强调色。只在本机加密保存内置符号和操作的次数，不记录原文或自定义片段的使用情况。独写或关闭学习时暂停。",
            size = 14, color = colors.muted)
        Action(if (config.counts.isEmpty()) "暂无使用记录" else "清除使用记录", enabled = config.counts.isNotEmpty()) {
            ShortcutStore.change { it.copy(counts = emptyMap()) }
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
            val available = Tool.entries.filter { tool -> tool == previous?.tool || config.pinned.none { it.tool == tool } }
            Label("选择一个尚未固定的操作或内置符号", size = 14, color = colors.muted)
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

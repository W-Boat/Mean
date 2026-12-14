package io.github.mangi.eta.mean.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.PaperChoice
import io.github.mangi.eta.mean.shell.PaperLink

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShortcutPreferences(vault: MeanVault, expandedInitially: Boolean = false, newTemplate: Boolean = false,
                                 visible: Boolean? = null, onVisibility: ((Boolean) -> Unit)? = null,
                                 onTemplateClose: (() -> Unit)? = null) {
    LaunchedEffect(vault) { ShortcutStore.open { vault } }
    val loaded by ShortcutStore.state.collectAsState()
    val failed by ShortcutStore.failed.collectAsState()
    if (failed) {
        Action(if (loaded == null) "快捷栏未能读取，点此重试" else "快捷栏尚未保存，点此重试", chosen = true) {
            ShortcutStore.retry(vault)
        }
    }
    val config = loaded ?: return
    var expanded by remember(expandedInitially) { mutableStateOf(expandedInitially) }
    if (!expandedInitially) {
        PaperLink("编排快捷键", "符号、格式和自定义模板。", if (expanded) "收起" else "${config.pinned.size} 项") {
            expanded = !expanded
        }
    }
    if (!expanded) return
    val colors = Ink.current
    var editing by remember(newTemplate) { mutableStateOf<Int?>(if (newTemplate) config.pinned.size else null) }
    var hint by remember { mutableStateOf("") }
    var page by remember(newTemplate) { mutableStateOf(if (newTemplate) ToolPage.TEMPLATE else ToolPage.PAPER) }
    val style = PaperStyle(background = colors.paper.toArgb(), ink = colors.ink.toArgb(), accent = colors.accent.toArgb())
    fun choose(key: Shortcut) {
        val index = config.pinned.indexOf(key)
        editing = null
        if (index >= 0) {
            ShortcutStore.change { it.unpin(index) }
            hint = "已移除${key.title}"
        } else if (config.pinned.size >= ShortcutConfig.LIMIT) hint = "固定键已满，请先移除一项。"
        else if (config.pinned.any { it.symbol == key.symbol }) hint = "这个名称已被其他按键使用。"
        else {
            ShortcutStore.change { it.pin(key) }
            hint = "已固定${key.title}"
        }
    }
    val index = editing
    if (index != null) {
        BackHandler(enabled = !newTemplate) { editing = null }
        val previous = config.pinned.getOrNull(index)
        key(index, previous) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!newTemplate) Label(previous?.let { "编辑${it.title}" } ?: "新建模板", size = 17, strong = true)
                ShortcutForm(config, index) {
                    if (newTemplate && onTemplateClose != null) onTemplateClose()
                    else { editing = null; hint = "" }
                }
            }
        }
        return
    }
    val pins: @Composable ColumnScope.() -> Unit = {
        PinnedShortcuts(style, config, visible, onVisibility, ::choose, { editing = it }, { hint = it })
    }
    val available: @Composable ColumnScope.() -> Unit = {
        Label("点按添加，最多 ${ShortcutConfig.LIMIT} 个", Modifier.padding(vertical = 12.dp), size = 14, color = colors.muted)
        ToolTabs(style, page, { page = it; hint = "" }, { hint = it })
        if (hint.isNotEmpty()) Label(hint, Modifier.padding(top = 10.dp), size = 14, color = colors.accent)
        ToolboxGrid(style, page, config, true, ::choose, { hint = it }, addTemplate = {
            when {
                config.pinned.size >= ShortcutConfig.LIMIT -> hint = "固定键已满，请先移除一项。"
                config.catalog.size >= ShortcutConfig.LIMIT -> hint = "请先删除一个不再需要的模板。"
                else -> editing = config.pinned.size
            }
        })
        if (page == ToolPage.TEMPLATE && config.templates.isNotEmpty()) UnpinnedTemplates(config.templates)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 694.dp) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(23.dp)) {
            Column(Modifier.weight(1f), content = pins)
            Column(Modifier.weight(1f), content = available)
        } else Column(Modifier.fillMaxWidth()) {
            pins()
            available()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PinnedShortcuts(style: PaperStyle, config: ShortcutConfig, visible: Boolean?, onVisibility: ((Boolean) -> Unit)?,
                            choose: (Shortcut) -> Unit, edit: (Int?) -> Unit, hint: (String) -> Unit) {
    val colors = Ink.current
    var reset by remember(config.pinned) { mutableStateOf(false) }
    LeafGroup {
        if (visible != null && onVisibility != null) Flag("显示快捷栏", visible, onVisibility)
        Flag("习惯推荐", config.recommend) { enabled -> ShortcutStore.change { it.copy(recommend = enabled) } }
    }
    Label("只在本机记录内置按键次数和最近 16 次使用场景。独处、私密稿和暂停学习时不记录。",
        size = 14, color = colors.muted)
    if (config.counts.isNotEmpty()) Action("清除使用记录") {
        ShortcutStore.change { it.copy(counts = emptyMap(), recent = emptyList()) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label("固定键", Modifier.weight(1f), size = 17, strong = true)
        Action("恢复默认", enabled = config.pinned != ShortcutConfig.defaults) { reset = true }
    }
    if (reset) {
        Label("恢复默认顺序并保留模板和使用记录。", size = 14, color = colors.muted)
        FlowRow {
            Action("确认恢复", chosen = true) { ShortcutStore.change { it.resetPins() }; reset = false; hint("") }
            Action("取消") { reset = false }
        }
    }
    Box(Modifier.fillMaxWidth().testTag("mean_shortcut_preview")) {
        ShortcutStrip(style, config, config.suggestions(WritingContext.TEXT, false), selection = false, opened = false,
            onKey = { item ->
                if (item.pinnedIndex != null) edit(item.pinnedIndex) else choose(item.key)
            }, onAsk = {}, toggle = { hint("更多工具　常用、符号、排版和模板") }, hint = hint,
            onDelete = { hint("退格　删除选区或前一个字符") })
    }
    if (config.pinned.isNotEmpty()) {
        Label("轻点键名可编辑，长按可拖动排序。", size = 14, color = colors.muted)
        ShortcutOrder(config.pinned, null) { edit(it); reset = false; hint("") }
    }
}

@Composable
private fun UnpinnedTemplates(templates: List<Shortcut>) {
    var deletion by remember(templates) { mutableStateOf<Shortcut?>(null) }
    Label("未固定的模板", strong = true)
    for (item in templates) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(item.label, Modifier.weight(1f))
            if (deletion == item) {
                Action("确认删除") {
                    ShortcutStore.change { it.copy(templates = it.templates - item) }
                    deletion = null
                }
                Action("取消") { deletion = null }
            } else Action("删除") { deletion = item }
        }
    }
}

private enum class KeyKind(val title: String) { ACTION("操作"), SYMBOL("符号"), PAIR("成对符号"), TEXT("文本片段") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortcutForm(config: ShortcutConfig, index: Int, close: () -> Unit) {
    val previous = config.pinned.getOrNull(index)
    var kind by remember {
        mutableStateOf(when {
            previous == null -> KeyKind.TEXT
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
    val colors = Ink.current
    FlowRow(Modifier.fillMaxWidth().selectableGroup()) {
        KeyKind.entries.forEach { option -> PaperChoice(option.title, kind == option) { kind = option } }
    }
    val candidate = when (kind) {
        KeyKind.ACTION -> {
            val groups = remember { mapOf("常用" to frequentKeys, "符号" to symbolKeys, "排版" to layoutKeys) }
            var group by remember { mutableStateOf(groups.entries.firstOrNull { previous?.tool in it.value }?.key ?: "常用") }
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
            Entry(label, "模板名称，最多 12 个字符", Modifier.fillMaxWidth()) { label = it }
            Label("光标左侧", size = 14, color = colors.muted)
            Entry(left, if (pair) "左侧符号" else "例如，信的开头", Modifier.fillMaxWidth()) { left = it }
            Label("光标右侧", size = 14, color = colors.muted)
            Entry(right, if (pair) "右侧符号" else "也可以留空", Modifier.fillMaxWidth()) { right = it }
            Label(if (pair) "插入后光标居中，有选区时包住原文。" else "片段替换选区，光标停在两段之间。上下两段合计最多 2048 个字符。",
                size = 14, color = colors.muted)
            Label(left + "▏" + right, color = colors.accent, lines = 4)
            Shortcut(label = label.trim(), left = left, right = right, pair = pair)
        }
    }
    val duplicate = candidate != null && (config.pinned.withIndex().any { (i, item) -> i != index && item.symbol == candidate.symbol } ||
        config.templates.any { it.symbol == candidate.symbol })
    val full = previous == null && config.pinned.size >= ShortcutConfig.LIMIT
    val templateFull = candidate?.tool == null && (previous == null || previous.tool != null) && config.catalog.size >= ShortcutConfig.LIMIT
    when {
        duplicate -> Label("这个按键已存在，请换个名称。", size = 14, color = colors.accent)
        full -> Label("固定键已满，请先移除一项。", size = 14, color = colors.muted)
        templateFull -> Label("请先删除一个不再需要的模板。", size = 14, color = colors.muted)
    }
    FlowRow {
        Action(if (previous == null) "加入快捷栏" else "保存更改", chosen = true,
            enabled = candidate?.valid == true && !duplicate && !full && !templateFull && candidate != previous) {
            if (candidate != null) {
                ShortcutStore.change { state ->
                    if (previous == null) state.pin(candidate)
                    else if (state.pinned.getOrNull(index) != previous) state
                    else state.copy(pinned = state.pinned.toMutableList().apply { set(index, candidate) })
                }
                close()
            }
        }
        Action("取消") { close() }
    }
}

package io.github.mangi.eta.mean.editor

import android.text.Selection
import android.view.inputmethod.BaseInputConnection
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.LeafGroup
import io.github.mangi.eta.mean.shell.LeafIcon
import io.github.mangi.eta.mean.shell.LeafMenu

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ToolButton(
    label: String, style: PaperStyle, modifier: Modifier, active: Boolean = false,
    onHint: (String) -> Unit, action: () -> Unit, content: @Composable (Color) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val strength by animateFloatAsState(if (down) .65f else 1f,
        if (style.reduceMotion) snap() else tween(if (down) 56 else 145), label = "shortcutPress")
    val accent = Color(style.accent)
    Box(modifier.semantics { contentDescription = label }
        .combinedClickable(interactionSource = source, indication = null, role = Role.Button,
            onLongClickLabel = "查看用法", onLongClick = { onHint(label) }, onClick = action)
        .drawBehind {
            if (focused) drawRoundRect(accent, cornerRadius = CornerRadius(10.dp.toPx()), style = Stroke(2.dp.toPx()))
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { alpha = strength }, contentAlignment = Alignment.Center) {
            content(if (active || focused) accent else Color(style.ink))
        }
    }
}

internal enum class ToolPage(val label: String) {
    PAPER("常用"), SYMBOLS("符号"), FORMAT("排版"), TEMPLATE("模板"), CURSOR("光标"), SELECTION("选区"),
}

internal data class FormatFace(val tool: Tool, val mark: String) {
    val hint get() = when (tool) {
        Tool.BLOCK_MATH -> "独立公式　用 $$ 包围公式行"
        Tool.MATH -> "公式　$│$"
        Tool.CENTER -> "居中　<center>│</center>"
        Tool.COLOR -> "文字颜色　<span style=…>│</span>"
        Tool.TABLE -> "表格　插入两列 Markdown 表格"
        Tool.WIDTH -> "图片宽度　<img width=\"80%\" />"
        Tool.UNDERLINE -> "下划线　<u>│</u>"
        Tool.CODE -> "代码块　用三反引号围住选区"
        Tool.HEADING, Tool.HEADING2, Tool.HEADING3, Tool.CITE, Tool.LIST, Tool.BULLET, Tool.NUMBERED, Tool.TASK, Tool.DONE ->
            "${tool.title}　行首插入 $mark"
        else -> "${tool.title}　$mark"
    }
}

internal val formatFaces = listOf(
    FormatFace(Tool.BOLD, "**│**"), FormatFace(Tool.ITALIC, "*│*"), FormatFace(Tool.CITE, ">"),
    FormatFace(Tool.LIST, "-"), FormatFace(Tool.BULLET, "*"), FormatFace(Tool.HEADING, "#"),
    FormatFace(Tool.HEADING2, "##"), FormatFace(Tool.HEADING3, "###"), FormatFace(Tool.INLINE_CODE, "`│`"),
    FormatFace(Tool.CODE, "```"), FormatFace(Tool.LINK, "[]()"), FormatFace(Tool.IMAGE, "![]()"),
    FormatFace(Tool.STRIKE, "~~│~~"), FormatFace(Tool.TASK, "[ ]"), FormatFace(Tool.DONE, "[x]"),
    FormatFace(Tool.CENTER, "居中"), FormatFace(Tool.WIDTH, "<img />"), FormatFace(Tool.BLOCK_MATH, "LaTeX"),
    FormatFace(Tool.COLOR, "颜色"), FormatFace(Tool.TABLE, "表格"), FormatFace(Tool.UNDERLINE, "<u>"),
    FormatFace(Tool.GT, ">"), FormatFace(Tool.MATH, "行内"), FormatFace(Tool.MINUS, "-"),
    FormatFace(Tool.UNDERSCORE, "_"), FormatFace(Tool.PLUS, "+"), FormatFace(Tool.SLASH, "/"),
    FormatFace(Tool.BACKSLASH, "\\"), FormatFace(Tool.EQUAL, "="), FormatFace(Tool.NUMBERED, "1."),
)

private val syntax = formatFaces.associate { it.tool to it.hint } + mapOf(
    Tool.FOOTNOTE to "脚注　[^│]", Tool.RULE to "分割线　---", Tool.FOLD to "折叠或展开当前段落",
)

private enum class CaretAction(val label: String) {
    START("文首"), LEFT("向左"), RIGHT("向右"), END("文末"),
    LINE_START("行首"), UP("上行"), DOWN("下行"), LINE_END("行尾"),
    ALL("全选"), LINE("选本行"), CLEAR("取消选择"), ENTER("换行"),
    COPY("复制"), CUT("剪切"), PASTE("粘贴"), DELETE("退格"),
}

private fun PaperInput.moveCaret(action: CaretAction) {
    if (busy) return
    val text = editableText
    if (BaseInputConnection.getComposingSpanStart(text) >= 0) return
    val at = Caret(selectionStart, selectionEnd).bounded(length())
    val lines = layout ?: return
    val line = lines.getLineForOffset(at.end)
    val start = lines.getLineStart(line)
    val end = lines.getLineEnd(line).let { if (it > start && text[it - 1] == '\n') it - 1 else it }
    when (action) {
        CaretAction.START -> place(Caret(0))
        CaretAction.END -> place(Caret(text.length))
        CaretAction.LEFT -> Selection.moveLeft(text, lines)
        CaretAction.RIGHT -> Selection.moveRight(text, lines)
        CaretAction.UP -> Selection.moveUp(text, lines)
        CaretAction.DOWN -> Selection.moveDown(text, lines)
        CaretAction.LINE_START -> place(Caret(start))
        CaretAction.LINE_END -> place(Caret(end))
        CaretAction.ALL -> place(Caret(0, length()))
        CaretAction.LINE -> place(Caret(start, end))
        CaretAction.CLEAR -> place(Caret(at.end))
        CaretAction.ENTER -> useShortcut(Shortcut(Tool.BREAK))
        CaretAction.DELETE -> deleteBackward()
        CaretAction.COPY -> if (at.left != at.right) onTextContextMenuItem(android.R.id.copy)
        CaretAction.CUT -> if (at.left != at.right) onTextContextMenuItem(android.R.id.cut)
        CaretAction.PASTE -> onTextContextMenuItem(android.R.id.paste)
    }
    if (selectionEnd >= 0) reveal(selectionEnd)
}

private val directions = mapOf(CaretAction.UP to 0f, CaretAction.LEFT to -90f,
    CaretAction.RIGHT to 90f, CaretAction.DOWN to 180f)
private val cursorRows = listOf(listOf(CaretAction.START, CaretAction.UP, CaretAction.END),
    listOf(CaretAction.LEFT, CaretAction.LINE, CaretAction.RIGHT),
    listOf(CaretAction.LINE_START, CaretAction.DOWN, CaretAction.LINE_END),
    listOf(CaretAction.COPY, CaretAction.CUT, CaretAction.PASTE),
    listOf(CaretAction.ALL, CaretAction.CLEAR, CaretAction.ENTER, CaretAction.DELETE))

private val gridShape = RoundedCornerShape(14.dp)

@Composable
private fun KeyText(label: String, color: Color, strong: Boolean = false) {
    BasicText(label, Modifier.padding(horizontal = 2.dp, vertical = 4.dp), style = TextStyle(fontSize = if (label.length >= 4) 14.sp else 15.sp,
        color = color, lineHeight = 22.sp, textAlign = TextAlign.Center,
        fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal))
}

@Composable
private fun CursorPad(style: PaperStyle, controller: EditorController, dock: ShortcutDock, hint: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        for (row in cursorRows) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                for (action in row) {
                    val rotation = directions[action]
                    ToolButton(action.label, style, Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                        .background(Color(style.ink).copy(alpha = .047f), gridShape).testTag("mean_tool_${action.label}"),
                        onHint = hint, action = {
                            controller.target?.takeIf { it.idOfPaper == dock.owner }?.moveCaret(action)
                        }) { tint ->
                        if (rotation != null) LeafIcon("up", Modifier.graphicsLayer { rotationZ = rotation }, color = tint)
                        else KeyText(action.label, tint)
                    }
                }
            }
        }
    }
}

private val mainTabs = listOf(ToolPage.PAPER, ToolPage.SYMBOLS, ToolPage.FORMAT, ToolPage.TEMPLATE)

/** The pin editor and keyboard use the same categories, key order, captions and insertion targets. */
@Composable
internal fun ToolTabs(style: PaperStyle, page: ToolPage, select: (ToolPage) -> Unit, hint: (String) -> Unit,
                      cursor: Boolean = false, selection: Boolean = false) {
    val tabs = mainTabs + (if (cursor) listOf(ToolPage.CURSOR) else emptyList()) +
        (if (selection) listOf(ToolPage.SELECTION) else emptyList())
    val muted = Ink.current.muted
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color(style.ink).copy(alpha = .047f), RoundedCornerShape(17.dp))
        .padding(4.dp)) {
        val width = maxOf(48.dp, (28 * LocalDensity.current.fontScale + 10).dp, maxWidth / tabs.size)
        val scroll = rememberScrollState()
        val density = LocalDensity.current
        val index = tabs.indexOf(page)
        LaunchedEffect(index, maxWidth, width) {
            if (index >= 0) with(density) {
                val start = (width * index).roundToPx()
                val end = start + width.roundToPx()
                if (start < scroll.value) scroll.scrollTo(start)
                else if (end > scroll.value + maxWidth.roundToPx()) scroll.scrollTo(end - maxWidth.roundToPx())
            }
        }
        Row(Modifier.horizontalScroll(scroll)) {
            for (tab in tabs) {
                val active = page == tab
                ToolButton(tab.label, style, Modifier.width(width).heightIn(min = 48.dp)
                    .background(if (active) Color(style.background) else Color.Transparent, RoundedCornerShape(13.dp))
                    .testTag("mean_tool_page_${tab.name}").semantics { if (active) stateDescription = "已选中" },
                    onHint = hint, action = { select(tab) }) { color ->
                    BasicText(tab.label, maxLines = 1, style = TextStyle(color = if (active) color else muted,
                        fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal))
                }
            }
        }
    }
}

private data class PanelKey(val tag: String, val label: String, val display: String, val key: Shortcut? = null)

@Composable
internal fun ToolboxGrid(
    style: PaperStyle, page: ToolPage, config: ShortcutConfig, pinning: Boolean,
    dispatch: (Shortcut) -> Unit, hint: (String) -> Unit, addTemplate: (() -> Unit)?, ask: (String) -> Unit = {},
) {
    val keys = remember(page, config.pinned, config.templates) {
        buildList {
            val tools = when (page) {
                ToolPage.PAPER -> frequentKeys
                ToolPage.SYMBOLS -> symbolKeys
                ToolPage.FORMAT -> layoutKeys
                ToolPage.TEMPLATE, ToolPage.CURSOR -> emptyList()
                ToolPage.SELECTION -> listOf(Tool.BOLD, Tool.ITALIC, Tool.QUOTE, Tool.BOOK, Tool.LINK, Tool.STRIKE, Tool.CITE, Tool.CODE)
            }
            if (page == ToolPage.SELECTION) selectionActions.forEach { add(PanelKey(it, it, it)) }
            for (tool in tools) {
                val key = Shortcut(tool)
                add(PanelKey(tool.name, tool.title, key.keyLabel, key))
            }
            if (page == ToolPage.TEMPLATE) {
                config.catalog.forEach { key -> add(PanelKey("snippet_${key.label}", key.title, key.label, key)) }
            }
        }
    }
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        val columns = shortcutColumns(maxWidth.value, scale)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            for (row in keys.chunked(columns)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (item in row) {
                        val key = item.key
                        val picked = pinning && key != null && key in config.pinned
                        val color = if (picked) Color(style.accent).copy(alpha = .09f) else Color(style.ink).copy(alpha = .047f)
                        ToolButton(item.label, style, Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                            .background(color, gridShape).testTag("mean_tool_${item.tag}")
                            .semantics { if (picked) stateDescription = "已固定" }, active = picked,
                            onHint = { hint(key?.tool?.let { tool -> syntax[tool] } ?: it) }, action = {
                                if (key != null) dispatch(key) else ask(item.label)
                            }) { tint ->
                            val icon = key?.tool?.iconName
                            if (pinning) KeyText(when (key?.tool) {
                                Tool.SPACE, Tool.WAKE, Tool.UNDO, Tool.REDO -> item.label
                                Tool.VOICE -> "语音"
                                else -> item.display
                            }, tint)
                            else if (icon == null) KeyText(item.display, tint) else LeafIcon(icon, color = tint)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (page == ToolPage.TEMPLATE && addTemplate != null) {
                LeafMenu("新建模板", "add", "设置光标左右两侧的文字。", Modifier.testTag("mean_tool_new_template"), addTemplate)
            }
        }
    }
}

@Composable
internal fun ShortcutPanel(
    style: PaperStyle, dock: ShortcutDock, selected: Boolean, config: ShortcutConfig,
    controller: EditorController, onSettings: ((String) -> Unit)?, dispatch: (Shortcut) -> Unit,
    ask: (String) -> Unit, hint: (String) -> Unit,
) {
    val page = dock.page
    fun open(route: String) {
        if (dock.owner != controller.target?.idOfPaper) return
        controller.hideKeyboard()
        onSettings?.invoke(route)
    }
    Column(Modifier.fillMaxSize().testTag("mean_shortcut_menu").padding(horizontal = 14.dp)) {
        ToolTabs(style, page, dock::choose, hint, cursor = true, selection = selected)
        val scroll = key(page) { rememberScrollState() }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).testTag("mean_shortcut_grid")) {
            if (page == ToolPage.CURSOR) CursorPad(style, controller, dock, hint)
            else ToolboxGrid(style, page, config, false, dispatch, hint,
                addTemplate = if (onSettings == null) null else ({ open("TEMPLATE") }), ask = ask)
            if (onSettings != null) LeafGroup {
                LeafMenu("编排快捷键", "tool", modifier = Modifier.testTag("mean_tool_定制快捷栏")) { open("SHORTCUTS") }
                LeafMenu("书写与输入", "edit") { open("KEYS") }
                LeafMenu("操作手势", "help") { open("GESTURES") }
                LeafMenu("纸面排版", "paper", modifier = Modifier.testTag("mean_tool_纸面排版")) { open("TYPE") }
            }
        }
    }
}

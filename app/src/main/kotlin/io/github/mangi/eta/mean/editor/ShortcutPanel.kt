package io.github.mangi.eta.mean.editor

import android.text.Selection
import android.view.inputmethod.BaseInputConnection
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class ToolIcon(val geometry: String) {
    IMAGE("M3 4H21V20H3ZM3 16L8 11L13 16L16 13L21 18M16 8H16.4"),
    UNDO("M9 5L3 11L9 17M3 11H13Q20 11 21 18"), REDO("M15 5L21 11L15 17M21 11H11Q4 11 3 18"),
    KEYBOARD("M2 5H22V19H2ZM6 9H6.2M10 9H10.2M14 9H14.2M18 9H18.2M6 12H6.2M10 12H10.2M14 12H14.2M18 12H18.2M8 15.5H16"),
    DELETE("M21 5H9L2 12L9 19H21ZM11 9L17 15M17 9L11 15"),
    MORE("M5 12H5.2M12 12H12.2M19 12H19.2"),
    LIST("M8 6H21M8 12H21M8 18H21M3 6H3.2M3 12H3.2M3 18H3.2"),
    NUMBER("M10 6H21M10 12H21M10 18H21M4 4V8M3 13Q5 11 6 13L3 18H6"),
    PAINT("M4 3H18V9H4ZM18 6H21V13H11V21"),
    CURSOR("M7 3Q12 3 12 8V16Q12 21 7 21M17 3Q12 3 12 8V16Q12 21 17 21M8 12H16"),
    TABLE("M3 3H21V21H3ZM3 9H21M3 15H21M9 3V21M15 3V21"),
    CHECK("M3 3H21V21H3ZM6 12L10 16L18 8"), BOX("M3 3H21V21H3Z"),
    LINK("M9 7H7C0 7 0 17 7 17H9M15 7H17C24 7 24 17 17 17H15M7 12H17"),
    CODE("M8 6L2 12L8 18M16 6L22 12L16 18"),
    CENTER("M7 4H17M3 9H21M6 14H18M3 19H21"),
    COLOR("M12 3C1 3 0 20 12 21Q15 21 14 18Q13 15 17 15Q22 15 21 10Q19 3 12 3M7 10H7.1M10 7H10.1M15 8H15.1M7 14H7.1"),
    FORMAT("M2 5H22V19H2ZM6 15V9L9 13L12 9V15M17 9V15M15 13L17 15L19 13"),
    SELECT("M4 8V4H8M16 4H20V8M20 16V20H16M8 20H4V16M8 12H16"),
    LEFT("M20 12H4M11 5L4 12L11 19"), RIGHT("M4 12H20M13 5L20 12L13 19"),
    UP("M12 20V4M5 11L12 4L19 11"), DOWN("M12 4V20M5 13L12 20L19 13"),
}

@Composable
internal fun ToolGlyph(icon: ToolIcon, tint: Color, side: Int = 21) {
    Spacer(Modifier.size(side.dp).drawWithCache {
        val path = PathParser().parsePathString(icon.geometry).toPath()
        val line = Stroke(width = if (icon == ToolIcon.MORE) 3.2f else 2.05f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind { scale(size.minDimension / 24f, pivot = Offset.Zero) { drawPath(path, tint, style = line) } }
    })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ToolButton(
    label: String, style: PaperStyle, modifier: Modifier, active: Boolean = false,
    onHint: (String) -> Unit, action: () -> Unit, content: @Composable (Color) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val strength by animateFloatAsState(if (down || focused) 1f else 0f,
        if (style.reduceMotion) snap() else tween(if (down) 56 else 145), label = "shortcutPress")
    val ink = Color(style.ink)
    val tint = if (active || down || focused) Color(style.accent) else ink.copy(alpha = .73f)
    Box(modifier.semantics { contentDescription = label }
        .combinedClickable(interactionSource = source, indication = null, role = Role.Button,
            onLongClickLabel = "查看用法", onLongClick = { onHint(label) }, onClick = action)
        .drawBehind {
            if (strength > 0f) drawRoundRect(ink.copy(alpha = .105f * strength), cornerRadius = CornerRadius(11.dp.toPx()))
            if (focused) drawRoundRect(ink, cornerRadius = CornerRadius(11.dp.toPx()), style = Stroke(2.dp.toPx()))
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer {
            val s = if (style.reduceMotion || focused && !down) 1f else 1f - .05f * strength
            scaleX = s
            scaleY = s
        }, contentAlignment = Alignment.Center) { content(tint) }
    }
}

internal enum class ToolPage(val label: String, val icon: ToolIcon) {
    FORMAT("Markdown 格式", ToolIcon.FORMAT), PAPER("纸面与常用操作", ToolIcon.PAINT),
    SYMBOLS("标点与符号", ToolIcon.MORE), CURSOR("移动光标", ToolIcon.CURSOR), SELECTION("选中文字", ToolIcon.SELECT),
}

internal data class FormatFace(val tool: Tool, val mark: String, val glyph: ToolIcon? = null, val letter: String = "") {
    val hint get() = when (tool) {
        Tool.BLOCK_MATH -> "独立公式　用 $$ 包围公式行"
        Tool.MATH -> "行内公式　$│$"
        Tool.CENTER -> "居中　<center>│</center>"
        Tool.COLOR -> "文字颜色　<span style=…>│</span>"
        Tool.TABLE -> "表格　插入两列 Markdown 表格"
        Tool.WIDTH -> "图片宽度　<img width=\"80%\" />"
        Tool.UNDERLINE -> "下划线　<u>│</u>"
        Tool.CODE -> "代码块　用三反引号围住选区"
        Tool.STRIKE -> "删除线　~~│~~"
        Tool.HEADING, Tool.HEADING2, Tool.HEADING3, Tool.CITE, Tool.LIST, Tool.BULLET, Tool.NUMBERED, Tool.TASK, Tool.DONE ->
            "${tool.title}　行首插入 $mark"
        else -> "${tool.title}　$mark"
    }
}

internal val formatFaces = listOf(
    FormatFace(Tool.BOLD, "**│**", letter = "B"), FormatFace(Tool.ITALIC, "*│*", letter = "I"),
    FormatFace(Tool.CITE, ">", letter = "❞"), FormatFace(Tool.LIST, "-", ToolIcon.LIST), FormatFace(Tool.BULLET, "*", ToolIcon.LIST),
    FormatFace(Tool.HEADING, "#", letter = "T"), FormatFace(Tool.HEADING2, "##", letter = "T"),
    FormatFace(Tool.HEADING3, "###", letter = "T"), FormatFace(Tool.INLINE_CODE, "`│`", ToolIcon.CODE), FormatFace(Tool.CODE, "```", letter = "{}"),
    FormatFace(Tool.LINK, "[]()", ToolIcon.LINK), FormatFace(Tool.IMAGE, "![]()", ToolIcon.IMAGE),
    FormatFace(Tool.STRIKE, "~~", letter = "S̶"), FormatFace(Tool.TASK, "[ ]", ToolIcon.BOX), FormatFace(Tool.DONE, "[x]", ToolIcon.CHECK),
    FormatFace(Tool.CENTER, "居中", ToolIcon.CENTER), FormatFace(Tool.WIDTH, "<img\nw/>", ToolIcon.IMAGE),
    FormatFace(Tool.BLOCK_MATH, "LaTeX", letter = "√"), FormatFace(Tool.COLOR, "颜色", ToolIcon.COLOR), FormatFace(Tool.TABLE, "表格", ToolIcon.TABLE),
    FormatFace(Tool.UNDERLINE, "<u>", letter = "U̲"), FormatFace(Tool.GT, ">"), FormatFace(Tool.MATH, "行内", letter = "√"),
    FormatFace(Tool.MINUS, "-"), FormatFace(Tool.UNDERSCORE, "_"), FormatFace(Tool.PLUS, "+"), FormatFace(Tool.SLASH, "/"),
    FormatFace(Tool.BACKSLASH, "\\"), FormatFace(Tool.EQUAL, "="), FormatFace(Tool.NUMBERED, "1.", ToolIcon.NUMBER),
)

@Composable
private fun FormatKey(face: FormatFace, color: Color) {
    val sample = when (face.tool) {
        Tool.HEADING -> "大标题"
        Tool.HEADING2 -> "小标题"
        Tool.HEADING3 -> "副标题"
        Tool.WIDTH -> "图宽"
        Tool.BULLET -> "• 列表"
        Tool.MATH -> "行内式"
        Tool.BLOCK_MATH -> "公式块"
        Tool.CODE -> "代码块"
        else -> null
    }
    if (sample == null && face.glyph != null) return ToolGlyph(face.glyph, color)
    val size = when (face.tool) {
        Tool.HEADING -> 18
        Tool.HEADING2 -> 16
        Tool.HEADING3 -> 14
        else -> if (sample != null) 14 else 20
    }
    BasicText(sample ?: face.letter.ifBlank { face.mark }, maxLines = 1,
        style = TextStyle(fontSize = size.sp, color = color,
            fontWeight = if (face.letter.isNotEmpty()) FontWeight.Bold else FontWeight.Medium,
            fontStyle = if (face.tool == Tool.ITALIC) FontStyle.Italic else FontStyle.Normal))
}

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

private data class PanelKey(val name: String, val label: String, val face: FormatFace? = null,
    val tag: String = name, val action: () -> Unit)

private val directions = mapOf(CaretAction.UP to ToolIcon.UP, CaretAction.LEFT to ToolIcon.LEFT,
    CaretAction.RIGHT to ToolIcon.RIGHT, CaretAction.DOWN to ToolIcon.DOWN)

/** Keep the four directions in the same spatial relationship even when type scales or wraps. */
@Composable
private fun CursorPad(style: PaperStyle, controller: EditorController, dock: ShortcutDock, hint: (String) -> Unit) {
    val rows = remember {
        listOf(listOf(CaretAction.START, CaretAction.UP, CaretAction.END),
            listOf(CaretAction.LEFT, CaretAction.LINE, CaretAction.RIGHT),
            listOf(CaretAction.LINE_START, CaretAction.DOWN, CaretAction.LINE_END),
            listOf(CaretAction.COPY, CaretAction.CUT, CaretAction.PASTE),
            listOf(CaretAction.ALL, CaretAction.CLEAR, CaretAction.ENTER, CaretAction.DELETE))
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("mean_shortcut_grid")) {
        rows.forEachIndexed { index, row ->
            Row(Modifier.fillMaxWidth().then(if (index != 3) Modifier else Modifier.drawBehind {
                drawLine(Color(style.ink).copy(alpha = .12f), Offset(16.dp.toPx(), 0f), Offset(size.width - 16.dp.toPx(), 0f))
            })) {
                row.forEach { action ->
                    val icon = directions[action]
                    ToolButton(action.label, style, Modifier.weight(1f).heightIn(min = 48.dp).testTag("mean_tool_${action.label}"),
                        active = icon != null, onHint = hint, action = {
                            controller.target?.takeIf { it.idOfPaper == dock.owner }?.moveCaret(action)
                        }) { tint ->
                        if (icon != null) ToolGlyph(icon, tint, 24) else BasicText(action.label,
                            style = TextStyle(color = tint, fontSize = 14.sp, textAlign = TextAlign.Center))
                    }
                }
            }
        }
    }
}

/** A five-column panel shares one physical area with the keyboard. At reduced heights, render a
 * whole number of rows and snap to the next row, rather than clipping the last line of labels. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShortcutPanel(
    style: PaperStyle, dock: ShortcutDock, selected: Boolean, config: ShortcutConfig,
    controller: EditorController, onSettings: ((String) -> Unit)?, dispatch: (Shortcut) -> Unit,
    ask: (String) -> Unit, hint: (String) -> Unit,
) {
    val page = dock.page
    val keys = buildList<PanelKey> {
        fun builtIn(tool: Tool, label: String = tool.title, face: FormatFace? = null) {
            add(PanelKey(tool.title, label, face, tool.name) { dispatch(Shortcut(tool)) })
        }
        when (page) {
            ToolPage.FORMAT -> formatFaces.forEach { builtIn(it.tool, it.mark, it) }
            ToolPage.SYMBOLS -> {
                punctuationKeys.forEach { builtIn(it, it.symbol) }
                builtIn(Tool.BREAK)
                config.pinned.filter { it.tool == null }.forEach { key -> add(PanelKey(key.title, key.symbol, tag = "snippet_${key.label}") { dispatch(key) }) }
            }
            ToolPage.PAPER -> {
                if (onSettings != null) {
                    add(PanelKey("纸面排版", "纸面排版") { controller.hideKeyboard(); onSettings("TYPE") })
                    add(PanelKey("定制快捷栏", "定制按键") { controller.hideKeyboard(); onSettings("SHORTCUTS") })
                }
                listOf(Tool.WAKE, Tool.WRITE, Tool.CHAT, Tool.TASKS, Tool.UP, Tool.DOWN, Tool.FOLD,
                    Tool.FOOTNOTE, Tool.RULE, Tool.IMAGE, Tool.LINK, Tool.UNDO, Tool.REDO).forEach { builtIn(it) }
            }
            ToolPage.CURSOR -> Unit
            ToolPage.SELECTION -> {
                selectionActions.forEach { name -> add(PanelKey(name, name) { ask(name) }) }
                listOf(Tool.BOLD, Tool.ITALIC, Tool.QUOTE, Tool.BOOK, Tool.LINK, Tool.STRIKE, Tool.CITE, Tool.CODE).forEach { builtIn(it) }
            }
        }
    }
    val density = LocalDensity.current
    Column(Modifier.fillMaxSize().testTag("mean_shortcut_menu")) {
        if (page == ToolPage.CURSOR) Box(Modifier.fillMaxWidth().weight(1f)) {
            CursorPad(style, controller, dock, hint)
        } else BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val columns = when (page) {
                ToolPage.FORMAT, ToolPage.SYMBOLS -> shortcutColumns(maxWidth.value, density.fontScale)
                else -> (maxWidth.value / (81 * density.fontScale.coerceAtLeast(1f))).toInt().coerceIn(1, 4)
            }
            val rows = (maxHeight.value / maxOf(48f, 35f * density.fontScale)).toInt().coerceIn(1, 6)
            val cell = maxOf(48.dp, maxHeight / rows)
            val gridState = key(page, columns) { rememberLazyGridState() }
            if (maxHeight >= 1.dp) LazyVerticalGrid(columns = GridCells.Fixed(columns), state = gridState,
                flingBehavior = rememberSnapFlingBehavior(lazyGridState = gridState, snapPosition = SnapPosition.Start),
                modifier = Modifier.fillMaxSize().testTag("mean_shortcut_grid")) {
                items(keys, key = { it.tag }, contentType = { if (it.face != null) "format" else "label" }) { item ->
                    ToolButton(item.name, style, Modifier.height(cell).testTag("mean_tool_${item.tag}"),
                        onHint = { hint(item.face?.hint ?: it) }, action = item.action) { tint ->
                        if (item.face != null) FormatKey(item.face, tint)
                        else BasicText(item.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = TextStyle(fontSize = if (page == ToolPage.SYMBOLS && item.label.length <= 2) 18.sp else 14.sp,
                                color = tint, textAlign = TextAlign.Center))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(48.dp).drawBehind {
            drawLine(Color(style.ink).copy(alpha = .12f), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
        }, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            for (tab in ToolPage.entries) {
                if (tab == ToolPage.SELECTION && !selected) continue
                ToolButton(tab.label, style, Modifier.weight(1f).height(48.dp).testTag("mean_tool_page_${tab.name}")
                    .drawBehind {
                        if (page == tab) drawLine(Color(style.accent), Offset(center.x - 9.dp.toPx(), 2.dp.toPx()),
                            Offset(center.x + 9.dp.toPx(), 2.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                    }
                    .semantics { if (page == tab) stateDescription = "已选中" },
                    active = page == tab, onHint = hint, action = { dock.choose(tab) }) { tint -> ToolGlyph(tab.icon, tint) }
            }
        }
    }
}

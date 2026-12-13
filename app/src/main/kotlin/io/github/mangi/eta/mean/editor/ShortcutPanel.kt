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
            onLongClickLabel = "显示名称", onLongClick = { onHint(label) }, onClick = action)
        .drawBehind {
            if (strength > 0f) drawRoundRect(ink.copy(alpha = .105f * strength), cornerRadius = CornerRadius(11.dp.toPx()))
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

internal data class FormatFace(val tool: Tool, val mark: String, val glyph: ToolIcon? = null, val letter: String = "")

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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (face.glyph != null) ToolGlyph(face.glyph, color, 18)
        if (face.letter.isNotEmpty()) BasicText(face.letter, style = TextStyle(fontSize = 18.sp,
            fontWeight = FontWeight.Bold, color = color, fontStyle = if (face.tool == Tool.ITALIC) FontStyle.Italic else FontStyle.Normal))
        val size = when {
            face.letter.isEmpty() && face.glyph == null -> 18
            face.mark.length >= 5 -> 11
            else -> 13
        }
        BasicText(face.mark, maxLines = 2, style = TextStyle(fontSize = size.sp, lineHeight = (size + 2).sp,
            color = color, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center))
    }
}

private enum class CaretAction(val label: String) {
    START("文首"), LEFT("向左"), RIGHT("向右"), END("文末"),
    LINE_START("行首"), UP("上行"), DOWN("下行"), LINE_END("行尾"),
    ALL("全选"), LINE("选本行"), CLEAR("取消选择"), ENTER("换行"),
    COPY("复制"), CUT("剪切"), PASTE("粘贴"), DELETE("退格"),
}

private fun PaperInput.moveCaret(action: CaretAction) {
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
        CaretAction.ENTER -> put("\n")
        CaretAction.DELETE -> deleteBackward()
        CaretAction.COPY -> if (at.left != at.right) onTextContextMenuItem(android.R.id.copy)
        CaretAction.CUT -> if (at.left != at.right) onTextContextMenuItem(android.R.id.cut)
        CaretAction.PASTE -> onTextContextMenuItem(android.R.id.paste)
    }
    if (selectionEnd >= 0) reveal(selectionEnd)
}

private data class PanelKey(val name: String, val label: String, val face: FormatFace? = null,
    val tag: String = name, val action: () -> Unit)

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
                config.pinned.filter { it.tool == null }.forEach { key -> add(PanelKey(key.title, key.symbol) { dispatch(key) }) }
            }
            ToolPage.PAPER -> {
                if (onSettings != null) {
                    add(PanelKey("纸面排版", "纸面排版") { controller.hideKeyboard(); onSettings("TYPE") })
                    add(PanelKey("定制快捷栏", "定制按键") { controller.hideKeyboard(); onSettings("SHORTCUTS") })
                }
                listOf(Tool.WAKE, Tool.WRITE, Tool.CHAT, Tool.TASKS, Tool.UP, Tool.DOWN, Tool.FOLD,
                    Tool.FOOTNOTE, Tool.RULE, Tool.IMAGE, Tool.LINK, Tool.UNDO, Tool.REDO).forEach { builtIn(it) }
            }
            ToolPage.CURSOR -> CaretAction.entries.forEach { action ->
                add(PanelKey(action.label, action.label) {
                    controller.target?.takeIf { it.idOfPaper == dock.owner }?.moveCaret(action)
                })
            }
            ToolPage.SELECTION -> {
                selectionActions.forEach { name -> add(PanelKey(name, name) { ask(name) }) }
                listOf(Tool.BOLD, Tool.ITALIC, Tool.QUOTE, Tool.BOOK, Tool.LINK, Tool.STRIKE, Tool.CITE, Tool.CODE).forEach { builtIn(it) }
            }
        }
    }
    val density = LocalDensity.current
    Column(Modifier.fillMaxSize().testTag("mean_shortcut_menu")) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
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
                items(keys) { item ->
                    ToolButton(item.name, style, Modifier.height(cell).testTag("mean_tool_${item.tag}"),
                        onHint = hint, action = item.action) { tint ->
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
                ToolButton(tab.label, style, Modifier.size(48.dp).testTag("mean_tool_page_${tab.name}")
                    .semantics { if (page == tab) stateDescription = "已选中" },
                    active = page == tab, onHint = hint, action = { dock.page = tab }) { tint -> ToolGlyph(tab.icon, tint) }
            }
            ToolButton("切回输入法", style, Modifier.size(48.dp), onHint = hint,
                action = { controller.focus() }) { tint -> ToolGlyph(ToolIcon.KEYBOARD, tint) }
        }
    }
}

package io.github.mangi.eta.mean.editor

import kotlinx.serialization.Serializable

/** Only stable, built-in identifiers are eligible for usage counters. */
@Serializable
internal enum class Tool(val symbol: String, val title: String, val before: String = "", val after: String = "") {
    UNDO("↶", "撤销"), REDO("↷", "重做"), IMAGE("图片", "插入图片"), HEADING("#", "标题"), QUOTE("「」", "引号"), WAKE("✧", "唤醒"),
    BOLD("B", "粗体"), ITALIC("I", "斜体"), TASK("☐", "待办"), CITE("›", "引用"), LIST("⋯", "列表"),
    BOOK("《》", "书名号"), RULE("—", "分隔线"), MATH("∑", "公式"), TABLE("≡", "表格"), CODE("</>", "代码"),
    LINK("链接", "插入链接"), FOOTNOTE("^", "脚注"), FOLD("‥", "折叠"), UP("↑", "段落上移"), DOWN("↓", "段落下移"),
    COMMA("，", "逗号", "，"), PERIOD("。", "句号", "。"), PAUSE("、", "顿号", "、"),
    QUESTION("？", "问号", "？"), EXCLAIM("！", "感叹号", "！"), COLON("：", "冒号", "："), SEMI("；", "分号", "；"),
    ELLIPSIS("……", "省略号", "……"), DASH("——", "破折号", "——"), DOT("·", "间隔号", "·"),
    DOUBLE("“”", "双引号", "“", "”"), SINGLE("‘’", "单引号", "‘", "’"), ROUND("（）", "圆括号", "（", "）"),
    SQUARE("【】", "方头括号", "【", "】"), PAREN("()", "半角括号", "(", ")"), BRACKET("[]", "中括号", "[", "]"),
    BREAK("↵", "换行", "\n"), AT("@", "字面 @", "@"),
    CHAT("对话", "对话"), WRITE("写作", "写作"), TASKS("任务", "任务"),
    CORNER("『』", "双直角引号", "『", "』"), ANGLE("〈〉", "单书名号", "〈", "〉"),
    CURLY("{}", "花括号", "{", "}"), SPACE("空格", "全角空格", "　"),
    HEADING2("##", "二级标题", "## "), HEADING3("###", "三级标题", "### "),
    BULLET("* ·", "星号列表", "* "), NUMBERED("1.", "有序列表", "1. "), DONE("☑", "已完成", "- [x] "),
    INLINE_CODE("` `", "行内代码", "`", "`"), STRIKE("S̶", "删除线", "~~", "~~"),
    BLOCK_MATH("∑∑", "独立公式", "$$\n", "\n$$"), UNDERLINE("U̲", "下划线", "<u>", "</u>"),
    CENTER("居中", "居中", "<center>", "</center>"), COLOR("颜色", "文字颜色", "<span style=\"color:#665544\">", "</span>"),
    WIDTH("图宽", "图片宽度", "<img src=\"", "\" width=\"80%\" />"),
    GT(">", "大于号", ">"), MINUS("-", "连字符", "-"), UNDERSCORE("_", "下划字符", "_"),
    PLUS("+", "加号", "+"), SLASH("/", "斜杠", "/"), BACKSLASH("\\", "反斜杠", "\\"), EQUAL("=", "等号", "="),
    ATTACHMENTS("附件", "附件"), LIBRARY("文稿", "文稿"), VOICE("语音", "语音与手写");

    val linePrefix get() = this == HEADING2 || this == HEADING3 || this == BULLET || this == NUMBERED || this == DONE

    val learnable get() = when (this) {
        WAKE, AT, UNDO, REDO, IMAGE, LINK, CHAT, WRITE, TASKS, ATTACHMENTS, LIBRARY, VOICE -> false
        else -> true
    }

    companion object {
        private val punctuation = buildMap<String, Tool> {
            for (tool in Tool.entries) if (tool.before.isNotEmpty() && tool.learnable && !tool.linePrefix &&
                tool.before.length <= 2 && tool != STRIKE && tool != INLINE_CODE) {
                put(tool.before, tool)
                if (tool.after.isNotEmpty()) put(tool.before + tool.after, tool)
            }
            put("「", QUOTE); put("「」", QUOTE); put("《", BOOK); put("《》", BOOK)
        }
        fun typed(value: String): Tool? = if (value.length in 1..2) punctuation[value] else null
    }
}

internal enum class WritingContext {
    START, TEXT, DIALOGUE, MARKUP, SELECTION;

    companion object {
        fun at(text: CharSequence, caret: Caret): WritingContext {
            if (caret.start != caret.end) return SELECTION
            val end = caret.end.coerceIn(0, text.length)
            var start = end
            while (start > 0 && end - start < 64 && text[start - 1] != '\n') {
                when (text[--start]) {
                    '“', '「', '『', '‘' -> return DIALOGUE
                    '”', '」', '』', '’' -> return TEXT
                    '`' -> return MARKUP
                }
            }
            if (start == end) return START
            if ((start == 0 || text[start - 1] == '\n') && text[start] in "#>-*|") return MARKUP
            return TEXT
        }
    }
}

/** A template's caret is between [left] and [right]. Paired keys keep the selection between them. */
@Serializable
internal data class Shortcut(
    val tool: Tool? = null,
    val label: String = "",
    val left: String = "",
    val right: String = "",
    val pair: Boolean = false,
) {
    val symbol get() = tool?.symbol ?: label
    val title get() = tool?.title ?: label
    val valid get() = tool != null || (label.isNotBlank() && label.length <= 12 && '\n' !in label &&
        left.length + right.length in 1..2048 && (!pair || left.isNotEmpty() && right.isNotEmpty()))

    fun insertion(source: String, caret: Caret): Splice {
        val prefix = tool?.before ?: left
        if (tool?.linePrefix == true) {
            val start = source.lineBegin(caret.left)
            val target = Caret(caret.start + prefix.length, caret.end + prefix.length)
            return Splice(start, "", prefix, caret, target)
        }
        val suffix = tool?.after ?: right
        val wrap = tool?.let { it.after.isNotEmpty() } ?: pair
        val selected = source.substring(caret.left, caret.right)
        val target = if (wrap) Caret(caret.start + prefix.length, caret.end + prefix.length)
            else Caret(caret.left + prefix.length)
        return Splice(caret.left, selected, prefix + (if (wrap) selected else "") + suffix, caret, target)
    }
}

@Serializable
internal data class ShortcutConfig(
    val pinned: List<Shortcut> = defaults,
    val recommend: Boolean = true,
    val counts: Map<String, Int> = emptyMap(),
    val layoutVersion: Int = 0,
    /** A bounded list of tool ids only. Never retain surrounding text, times, or paper ids. */
    val recent: List<String> = emptyList(),
    // Keep unpinned user snippets accessible from the toolbox. Old profiles stored only pins.
    val templates: List<Shortcut> = emptyList(),
) {
    val catalog get() = (pinned.filter { it.tool == null } + templates).distinctBy { it.label }

    fun pin(key: Shortcut): ShortcutConfig {
        if (!key.valid || pinned.size >= LIMIT || pinned.any { it.symbol == key.symbol }) return this
        if (key.tool == null && key !in templates && (catalog.size >= LIMIT || templates.any { it.label == key.label })) return this
        return copy(pinned = pinned + key, templates = templates.filterNot { it.label == key.label })
    }

    fun unpin(index: Int): ShortcutConfig {
        val key = pinned.getOrNull(index) ?: return this
        val other = pinned.filterIndexed { i, _ -> i != index }
        return copy(pinned = other, templates = if (key.tool == null) (templates + key).distinctBy { it.label } else templates)
    }

    fun resetPins() = copy(pinned = defaults, templates = catalog)

    fun currentLayout(): ShortcutConfig = when {
        layoutVersion > 0 -> this
        pinned == originalDefaults -> copy(layoutVersion = 1, pinned = defaults)
        else -> copy(layoutVersion = 1)
    }

    fun record(tool: Tool, context: WritingContext, privateTyping: Boolean): ShortcutConfig {
        if (privateTyping || !recommend || !tool.learnable) return this
        val id = "${context.name}.${tool.name}"
        return copy(counts = counts + (id to ((counts[id] ?: 0).coerceIn(0, 999_999) + 1)),
            recent = (recent.takeLast(RECENT_LIMIT - 1) + id))
    }

    fun suggestions(context: WritingContext, privateTyping: Boolean): List<Tool> {
        if (!recommend || privateTyping || counts.isEmpty()) return emptyList()
        val fixed = pinned.mapNotNull { it.tool }.toSet()
        val recency = mutableMapOf<String, Int>()
        recent.asReversed().take(RECENT_LIMIT).forEachIndexed { index, key ->
            val name = key.substringAfter('.')
            recency[name] = (recency[name] ?: 0) + (if (key.substringBefore('.') == context.name) 2 else 1) + if (index < 4) 1 else 0
        }
        return Tool.entries.mapNotNull { tool ->
            if (!tool.learnable || tool in fixed) return@mapNotNull null
            val total = WritingContext.entries.sumOf { counts["${it.name}.${tool.name}"] ?: 0 }
            val nearby = counts["${context.name}.${tool.name}"] ?: 0
            val freshness = recency[tool.name] ?: 0
            if (total < 3) null else tool to (total.coerceAtMost(12) + nearby.coerceAtMost(8) * 3 + freshness)
        }.sortedByDescending { it.second }.take(3).map { it.first }
    }

    fun move(index: Int, step: Int): ShortcutConfig {
        if (index !in pinned.indices || index + step !in pinned.indices) return this
        return copy(pinned = pinned.toMutableList().apply { add(index + step, removeAt(index)) })
    }

    companion object {
        const val LIMIT = 24
        const val RECENT_LIMIT = 16
        val defaults = listOf(Tool.IMAGE, Tool.UNDO, Tool.COMMA, Tool.PERIOD, Tool.QUOTE, Tool.REDO).map { Shortcut(it) }
        private val originalDefaults = listOf(Tool.UNDO, Tool.REDO, Tool.IMAGE, Tool.LINK, Tool.WAKE).map { Shortcut(it) }
    }
}

internal val selectionActions = listOf("询问", "润色", "改写", "翻译", "讨论", "查证", "反驳", "扩写", "压缩", "续写")

/** The editor and settings render the same single-line strip. Only the middle scrolls. */
internal data class StripSlot(val key: Shortcut, val pinnedIndex: Int? = null, val recommended: Boolean = false)

internal data class StripLayout(val leading: List<StripSlot>, val scrolling: List<StripSlot>, val trailing: List<StripSlot>)

internal val punctuationKeys = listOf(
    Tool.COMMA, Tool.PERIOD, Tool.QUOTE, Tool.SEMI, Tool.QUESTION, Tool.EXCLAIM, Tool.PAUSE, Tool.COLON,
    Tool.BOOK, Tool.ROUND, Tool.DOUBLE, Tool.SINGLE, Tool.DASH, Tool.ELLIPSIS, Tool.DOT, Tool.SQUARE,
    Tool.CORNER, Tool.ANGLE, Tool.PAREN, Tool.BRACKET, Tool.CURLY, Tool.SPACE, Tool.AT,
)

internal val frequentKeys = listOf(Tool.IMAGE, Tool.UNDO, Tool.REDO, Tool.WAKE, Tool.ATTACHMENTS,
    Tool.LIBRARY, Tool.VOICE, Tool.TASKS, Tool.LINK, Tool.CHAT, Tool.WRITE)
internal val symbolKeys = punctuationKeys + listOf(Tool.GT, Tool.MINUS, Tool.UNDERSCORE, Tool.PLUS,
    Tool.SLASH, Tool.BACKSLASH, Tool.EQUAL)
internal val layoutKeys = listOf(Tool.HEADING, Tool.HEADING2, Tool.HEADING3, Tool.BOLD, Tool.ITALIC,
    Tool.STRIKE, Tool.UNDERLINE, Tool.CITE, Tool.TASK, Tool.DONE, Tool.LIST, Tool.NUMBERED, Tool.BULLET,
    Tool.RULE, Tool.INLINE_CODE, Tool.CODE, Tool.MATH, Tool.BLOCK_MATH, Tool.TABLE, Tool.FOOTNOTE, Tool.FOLD,
    Tool.CENTER, Tool.COLOR, Tool.WIDTH, Tool.BREAK, Tool.UP, Tool.DOWN)

internal val Tool.iconName: String? get() = when (this) {
    Tool.IMAGE -> "image"
    Tool.UNDO -> "undo"
    Tool.REDO -> "redo"
    Tool.WAKE -> "ask"
    Tool.ATTACHMENTS -> "pin"
    Tool.LIBRARY -> "book"
    Tool.VOICE -> "voice"
    Tool.TASKS -> "task"
    Tool.LINK -> "layers"
    else -> null
}

internal val Shortcut.keyLabel get() = when (tool) {
    Tool.SPACE -> "␣"
    Tool.CODE -> "代码块"
    Tool.DONE -> "完成"
    Tool.NUMBERED -> "编号"
    Tool.RULE -> "分割线"
    in layoutKeys -> title
    else -> symbol
}

internal fun shortcutStrip(config: ShortcutConfig, suggested: List<Tool>, slots: Int): StripLayout {
    val pins = config.pinned.mapIndexed { index, key -> StripSlot(key, index) }
    // Keep space for at least two moving keys and the permanent panel switch on narrow phones.
    val maxFixed = (slots - 3).coerceAtLeast(0)
    val icons = setOf(Tool.IMAGE, Tool.UNDO, Tool.REDO)
    val leading = pins.take(2).filter { it.key.tool in icons }.take(maxFixed)
    val trailing = pins.takeLast(1).filter { it.key.tool in icons && it !in leading && leading.size < maxFixed }
    val middle = buildList {
        addAll(pins.filterNot { it in leading || it in trailing })
        val used = pins.mapTo(mutableSetOf()) { it.key.symbol }
        for (tool in suggested) if (tool.learnable && used.add(tool.symbol)) add(StripSlot(Shortcut(tool), recommended = true))
        for (tool in punctuationKeys) if (used.add(tool.symbol)) add(StripSlot(Shortcut(tool)))
    }
    return StripLayout(leading, middle, trailing)
}

internal fun shortcutColumns(widthDp: Float, fontScale: Float): Int =
    ((widthDp + 7f) / (66f * fontScale.coerceAtLeast(1f) + 7f)).toInt().coerceAtLeast(1)

internal fun showShortcutStrip(writing: Boolean, ime: Boolean, hardware: Boolean, selection: Boolean, panel: Boolean): Boolean =
    panel || writing && (ime || hardware || selection)

/** One drop is one persisted move. Moving off the grid or cancellation keeps the old order. */
internal fun shortcutDropIndex(x: Float, y: Float, width: Float, height: Float, columns: Int, size: Int): Int? {
    if (x < 0f || y < 0f || x >= width || y >= height || columns < 1 || size < 1) return null
    val rows = (size + columns - 1) / columns
    val index = (y / height * rows).toInt() * columns + (x / width * columns).toInt()
    return index.coerceAtMost(size - 1)
}

/** Safe-drawing padding already consumes the IME. Replace only its uncovered part, including
 * transient insets, and never let the tools cover the handle or the last readable line. */
internal fun shortcutHeight(usableDp: Float, imeDp: Float, toolDp: Float): Float {
    if (usableDp < 144f) return 0f
    return 48f + (toolDp - imeDp).coerceIn(0f, (usableDp - 144f).coerceAtLeast(0f))
}

/** Equal-width slots including the permanent panel switch. */
internal fun visibleKeyCount(width: Int, minimum: Int, labels: List<Int>): Int {
    var widest = minimum.coerceAtLeast(1)
    for ((index, labelWidth) in labels.withIndex()) {
        widest = maxOf(widest, labelWidth)
        if (width / (index + 2) < widest) return index // last slot always belongs to More
    }
    return labels.size
}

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
    CHAT("对话", "对话"), WRITE("写作", "写作"), TASKS("任务", "任务");

    val learnable get() = when (this) {
        WAKE, AT, UNDO, REDO, IMAGE, LINK, CHAT, WRITE, TASKS -> false
        else -> true
    }

    companion object {
        private val punctuation = buildMap<String, Tool> {
            for (tool in Tool.entries) if (tool.before.isNotEmpty() && tool.learnable) {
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
) {
    fun currentLayout(): ShortcutConfig = when {
        layoutVersion > 0 -> this
        pinned == originalDefaults -> copy(layoutVersion = 1, pinned = defaults)
        else -> copy(layoutVersion = 1)
    }

    fun record(tool: Tool, context: WritingContext, privateTyping: Boolean): ShortcutConfig {
        if (privateTyping || !recommend || !tool.learnable) return this
        val id = "${context.name}.${tool.name}"
        return copy(counts = counts + (id to ((counts[id] ?: 0).coerceIn(0, 999_999) + 1)))
    }

    fun suggestions(context: WritingContext, privateTyping: Boolean): List<Tool> {
        if (!recommend || privateTyping || counts.isEmpty()) return emptyList()
        val fixed = pinned.mapNotNull { it.tool }.toSet()
        return Tool.entries.mapNotNull { tool ->
            if (!tool.learnable || tool in fixed) return@mapNotNull null
            val total = WritingContext.entries.sumOf { counts["${it.name}.${tool.name}"] ?: 0 }
            val nearby = counts["${context.name}.${tool.name}"] ?: 0
            if (total < 3) null else tool to (total + nearby * 3)
        }.sortedByDescending { it.second }.take(3).map { it.first }
    }

    fun move(index: Int, step: Int): ShortcutConfig {
        if (index !in pinned.indices || index + step !in pinned.indices) return this
        return copy(pinned = pinned.toMutableList().apply { add(index + step, removeAt(index)) })
    }

    companion object {
        const val LIMIT = 24
        val defaults = listOf(Tool.IMAGE, Tool.UNDO, Tool.COMMA, Tool.PERIOD, Tool.QUOTE, Tool.REDO).map { Shortcut(it) }
        private val originalDefaults = listOf(Tool.UNDO, Tool.REDO, Tool.IMAGE, Tool.LINK, Tool.WAKE).map { Shortcut(it) }
    }
}

internal val selectionActions = listOf("询问", "润色", "改写", "翻译", "讨论", "查证", "反驳", "扩写", "压缩", "续写")

/** Equal-width slots. A long custom label and everything after it move to the menu together. */
internal fun visibleKeyCount(width: Int, minimum: Int, labels: List<Int>): Int {
    var widest = minimum.coerceAtLeast(1)
    for ((index, labelWidth) in labels.withIndex()) {
        widest = maxOf(widest, labelWidth)
        if (width / (index + 2) < widest) return index // last slot always belongs to More
    }
    return labels.size
}

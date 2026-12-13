package io.github.mangi.eta.mean.markdown

/** Native equivalents of the Retypeset/Heti heading scale, relative to 16 px body text. */
internal fun headingScale(level: Int): Float = when (level) {
    1 -> 1.75f
    2 -> 1.5f
    3 -> 1.25f
    4 -> 1.125f
    else -> 1f
}

internal enum class InlineKind {
    TEXT, STRONG, EMPHASIS, CODE, STRIKE, LINK, IMAGE, MATH, NOTE, HIGHLIGHT, UNDERLINE, KEY, SUP, SUB,
}

/** All ranges are half-open UTF-16 offsets into the original slice. No source normalization. */
internal data class InlineMark(
    val kind: InlineKind, val start: Int, val end: Int, val left: Int, val right: Int, val target: String = "",
)

// The editable viewport and the exporter share the same, deliberately non-recursive grammar.
// Put code and destinations ahead of emphasis. Tags are a fixed allow-list without attributes.
private val syntax = Regex(
    "!?\\[[^\\]\\n]{0,256}\\]\\([^\\n)]{1,2048}\\)|\\[\\^[^\\]\\n]{1,64}\\]|`[^`\\n]+`|" +
        "\\*\\*[^*\\n]+\\*\\*|__[^_\\n]+__|~~[^~\\n]+~~|==[^=\\n]+==|" +
        "\\*[^*\\n]+\\*|(?<!\\w)_[^_\\n]+_(?!\\w)|\\$\\$[^$\\n]+\\$\\$|\\$[^$\\n]+\\$|" +
        "<(mark|u|kbd|sub|sup)>[^<\\n]+</\\1>",
)

internal fun inlineMarks(text: String, consume: (InlineMark) -> Unit) {
    for (match in syntax.findAll(text)) {
        val start = match.range.first
        val end = match.range.last + 1
        var pos = start
        while (pos > 0 && text[pos - 1] == '\\') pos--
        if ((start - pos) % 2 == 1) continue
        val first = text[start]
        val second = text[start + 1]
        if (first == '<') {
            val tag = match.groupValues[1]
            val kind = when (tag) {
                "u" -> InlineKind.UNDERLINE
                "kbd" -> InlineKind.KEY
                "sup" -> InlineKind.SUP
                "sub" -> InlineKind.SUB
                else -> InlineKind.HIGHLIGHT
            }
            consume(InlineMark(kind, start, end, start + tag.length + 2, end - tag.length - 3))
        } else if (first == '!' || first == '[') {
            val close = text.indexOf(']', start + 1)
            if (close == end - 1) {
                consume(InlineMark(InlineKind.NOTE, start, end, start + 2, close))
            } else {
                val image = first == '!'
                val kind = if (image) InlineKind.IMAGE else InlineKind.LINK
                consume(InlineMark(kind, start, end, start + if (image) 2 else 1, close, text.substring(close + 2, end - 1)))
            }
        } else {
            val n = if (first == second) 2 else 1
            val kind = when (first) {
                '`' -> InlineKind.CODE
                '~' -> InlineKind.STRIKE
                '=' -> InlineKind.HIGHLIGHT
                '$' -> InlineKind.MATH
                else -> if (n == 2) InlineKind.STRONG else InlineKind.EMPHASIS
            }
            consume(InlineMark(kind, start, end, start + n, end - n))
        }
    }
}

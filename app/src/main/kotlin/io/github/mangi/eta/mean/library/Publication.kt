package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.markdown.InlineKind
import io.github.mangi.eta.mean.markdown.inlineMarks
import java.io.OutputStream
import java.io.Writer

internal enum class PublicationFormat(val label: String, val extension: String, val mime: String) {
    MARKDOWN("Markdown", "md", "text/markdown"),
    TEXT("TXT", "txt", "text/plain"),
    HTML("HTML", "html", "text/html"),
    WORD("Word", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    EPUB("EPUB", "epub", "application/epub+zip"),
    IMAGE("长图", "png", "image/png"),
}

internal fun String.clipped(length: Int): String = if (this.length <= length) this else
    take(if (length > 0 && this[length - 1].isHighSurrogate()) length - 1 else length)

// A reply-only page must not disclose a question via its filename, heading or table of contents.
internal fun Paper.printTitle(): String = title.ifBlank {
    text.lineSequence().map { it.trim().trimStart('#', ' ') }.firstOrNull { it.isNotBlank() }
        ?: if (chapter > 0) "第 $chapter 章" else "未命名文稿"
}.replace('\n', ' ').replace('\r', ' ').trim().clipped(72)

internal data class Publication(val papers: List<Paper>, val title: String, val answers: Boolean = false) {
    init { require(papers.isNotEmpty()) }
    val name = title.trim().ifBlank { if (papers.size == 1) papers.first().printTitle() else "文集" }.clipped(96)
    val fileStem = name.replace(Regex("[\\p{Cc}\\p{Cf}\\\\/:*?\"<>|]"), "_").trim('.', ' ').clipped(54).ifBlank { "文集" }

    fun separate(): List<Publication> = papers.map { paper -> Publication(listOf(paper), paper.printTitle(), answers) }

    fun write(format: PublicationFormat, output: OutputStream) {
        when (format) {
            PublicationFormat.MARKDOWN -> writeMarkdown(output.bufferedWriter())
            PublicationFormat.TEXT -> writeText(output.bufferedWriter())
            PublicationFormat.HTML -> writeHtml(output.bufferedWriter())
            PublicationFormat.WORD -> writeWord(output)
            PublicationFormat.EPUB -> writeEpub(output)
            PublicationFormat.IMAGE -> error("Image export requires a page destination")
        }
    }

    private fun writeText(out: Writer) {
        papers.forEachIndexed { index, paper ->
            checkExportActive()
            if (index > 0) out.appendLine().appendLine()
            out.append(paper.text)
            if (answers) paper.appendAnswers { _, text -> out.appendLine().appendLine().appendLine("回答").append(text) }
        }
        out.flush()
    }

    private fun writeMarkdown(out: Writer) {
        if (papers.size > 1) out.appendLine("# $name").appendLine()
        papers.forEachIndexed { index, paper ->
            checkExportActive()
            if (index > 0) out.appendLine().appendLine().appendLine("---").appendLine()
            if (papers.size > 1 && (paper.title.isNotBlank() || paper.text.isBlank()) && !paper.startsWithHeading(paper.printTitle())) {
                out.appendLine("## ${paper.printTitle()}").appendLine()
            }
            out.append(paper.text)
            if (answers) paper.appendAnswers { _, text ->
                out.appendLine().appendLine().appendLine("### 回答").appendLine().append(text)
            }
        }
        out.flush()
    }

    fun sectionTitle(paper: Paper): String = if (papers.size > 1) paper.printTitle() else name

    fun blocks(paper: Paper, consume: (PrintBlock) -> Unit) {
        val title = sectionTitle(paper)
        if (paper.startsWithHeading(title)) parseBlocks(paper.text, consume, promoteFirst = true)
        else {
            // An inferred title is already the first line of the body.
            if (paper.title.isNotBlank() || paper.text.isBlank() || title != paper.printTitle()) {
                consume(PrintBlock(BlockType.TITLE, title))
            }
            parseBlocks(paper.text, consume)
        }
        if (answers) paper.appendAnswers { index, text ->
            consume(PrintBlock(BlockType.ANSWER, "回答 ${index + 1}"))
            parseBlocks(text, consume)
        }
    }
}

internal val Reply.publishable: Boolean
    get() = !accepted && !streaming && !waiting && !suggestion && !stale && error.isBlank() && text.isNotBlank()

private fun Paper.appendAnswers(consume: (Int, String) -> Unit) {
    var index = 0
    for (reply in replies) {
        if (reply.publishable) {
            consume(index++, reply.text)
        }
    }
}

internal fun checkExportActive() {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
}

internal enum class BlockType { TITLE, HEADING, SUBHEADING, BODY, QUOTE, LIST, CODE, RULE, ANSWER, TABLE }
internal data class PrintBlock(
    val type: BlockType,
    val text: String,
    val level: Int = 0,
    val cells: List<String> = emptyList(),
)
private val heading = Regex("^(#{1,6})[ \\t]+(.+)")
private val bullet = Regex("^(?:[-+*] +|([0-9]{1,9}[.)]) +)(.+)")
private val checkbox = Regex("^\\[([xX ])\\] +")
private val columnRule = Regex(":?-{3,}:?")

// Only commit a table after seeing a matching delimiter. Limit each row, never collect a book.
private fun String.tableCells(): List<String>? {
    if (length !in 5..4096 || first() != '|' || last() != '|') return null
    var start = 1
    val cells = mutableListOf<String>()
    for (i in 1 until length) {
        if (this[i] != '|' || this[i - 1] == '\\') continue
        if (cells.size == 24) return null
        cells += substring(start, i).trim().replace("\\|", "|")
        start = i + 1
    }
    return cells.takeIf { it.size >= 2 && start == length }
}

private fun Paper.startsWithHeading(title: String): Boolean {
    val first = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return false
    return heading.matchEntire(first)?.groupValues?.get(2)?.trim() == title
}

/** Layout works in small slices even for a pasted, unbroken chapter. Keep Unicode pairs together. */
internal fun splitPrintLine(text: String, consume: (String) -> Unit) {
    var offset = 0
    while (text.length - offset > 4096) {
        checkExportActive()
        var end = offset + 4096
        if (text[end - 1].isHighSurrogate()) end--
        consume(text.substring(offset, end))
        offset = end
    }
    consume(text.substring(offset))
}

private fun parseBlocks(text: String, consume: (PrintBlock) -> Unit, promoteFirst: Boolean = false) {
    var fence = ""
    var first = true
    var pending: PrintBlock? = null
    var columns = 0
    for (line in text.lineSequence()) {
        checkExportActive()
        val raw = line.trim()
        val cells = if (fence.isEmpty() && line.length <= 4096) raw.tableCells() else null
        val header = pending
        pending = null
        if (header != null) {
            if (cells != null && cells.size == header.cells.size && cells.all { columnRule.matches(it) }) {
                columns = cells.size
                consume(header)
                continue
            }
            consume(PrintBlock(BlockType.BODY, header.text))
        }
        if (cells != null) {
            if (cells.size == columns) consume(PrintBlock(BlockType.TABLE, line, cells = cells))
            else {
                columns = 0
                pending = PrintBlock(BlockType.TABLE, line, 1, cells)
            }
            first = false
            continue
        }
        columns = 0
        when {
            fence.isNotEmpty() && raw.startsWith(fence) && raw.all { it == fence[0] } -> fence = ""
            fence.isNotEmpty() -> splitPrintLine(line) { consume(PrintBlock(BlockType.CODE, it)) }
            raw.startsWith("```") || raw.startsWith("~~~") -> fence = raw.takeWhile { it == raw[0] }
            raw.isEmpty() -> continue
            else -> {
                val h = heading.matchEntire(raw)
                val list = bullet.matchEntire(raw)
                val block = when {
                    h != null -> PrintBlock(when {
                        first && promoteFirst -> BlockType.TITLE
                        h.groupValues[1].length <= 2 -> BlockType.HEADING
                        else -> BlockType.SUBHEADING
                    }, h.groupValues[2], h.groupValues[1].length)
                    raw == "---" || raw == "***" || raw == "___" -> PrintBlock(BlockType.RULE, "*   *   *")
                    raw.startsWith('>') -> PrintBlock(BlockType.QUOTE, raw.drop(1).trimStart())
                    list != null -> {
                        val depth = (line.indexOfFirst { !it.isWhitespace() } / 2).coerceIn(0, 4)
                        val body = list.groupValues[2]
                        val task = checkbox.find(body)
                        val marker = when {
                            task != null -> if (task.groupValues[1] == " ") "☐" else "☑"
                            list.groupValues[1].isNotEmpty() -> list.groupValues[1]
                            depth == 0 -> "•"
                            depth == 1 -> "◦"
                            else -> "▪"
                        }
                        PrintBlock(BlockType.LIST, marker + "  " + body.drop(task?.value?.length ?: 0), depth)
                    }
                    else -> PrintBlock(BlockType.BODY, line)
                }
                splitPrintLine(block.text) { consume(block.copy(text = it)) }
            }
        }
        first = false
    }
    pending?.let { consume(PrintBlock(BlockType.BODY, it.text)) }
}

internal data class PrintRun(val text: String, val type: InlineKind = InlineKind.TEXT, val url: String = "")
private val webAddress = Regex("https?://[^\\s()<>]+", RegexOption.IGNORE_CASE)

internal fun PrintBlock.runs(consume: (PrintRun) -> Unit) {
    if (type == BlockType.CODE || type == BlockType.RULE || type == BlockType.TITLE && level == 0) {
        consume(PrintRun(text))
        return
    }
    var offset = 0
    inlineMarks(text) { item ->
        if (item.start > offset) consume(PrintRun(text.substring(offset, item.start)))
        val value = text.substring(item.left, item.right)
        val run = when (item.kind) {
            InlineKind.IMAGE, InlineKind.LINK -> if (value.isNotEmpty() && webAddress.matches(item.target)) {
                // An image remains an explicit link. Exporting must never fetch external resources.
                PrintRun(value, InlineKind.LINK, item.target)
            } else PrintRun(text.substring(item.start, item.end))
            InlineKind.MATH -> PrintRun(text.substring(item.start, item.end))
            else -> PrintRun(value, item.kind)
        }
        consume(run)
        offset = item.end
    }
    if (offset < text.length) consume(PrintRun(text.substring(offset)))
}

/** XML 1.0 has a narrower alphabet than Kotlin strings. Never pass source HTML through. */
internal fun String.xml(): String = buildString(length) {
    var i = 0
    while (i < this@xml.length) {
        val char = this@xml[i++]
        when (char) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            '\t', '\r', '\n', in '\u0020'..'\uD7FF', in '\uE000'..'\uFFFD' -> append(char)
            else -> if (char.isHighSurrogate() && i < this@xml.length && this@xml[i].isLowSurrogate()) {
                append(char).append(this@xml[i++])
            } else append('\uFFFD')
        }
    }
}

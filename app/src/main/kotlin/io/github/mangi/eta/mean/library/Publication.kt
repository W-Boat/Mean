package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
import java.io.OutputStream
import java.io.Writer

internal enum class PublicationFormat(val label: String, val extension: String, val mime: String) {
    MARKDOWN("Markdown", "md", "text/markdown"),
    HTML("HTML", "html", "text/html"),
    WORD("DOCX", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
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

    fun write(format: PublicationFormat, output: OutputStream) {
        when (format) {
            PublicationFormat.MARKDOWN -> writeMarkdown(output.bufferedWriter())
            PublicationFormat.HTML -> writeHtml(output.bufferedWriter())
            PublicationFormat.WORD -> writeWord(output)
            PublicationFormat.EPUB -> writeEpub(output)
            PublicationFormat.IMAGE -> error("Image export requires a page destination")
        }
    }

    private fun writeMarkdown(out: Writer) {
        if (papers.size > 1) out.appendLine("# $name").appendLine()
        papers.forEachIndexed { index, paper ->
            checkExportActive()
            if (index > 0) out.appendLine().appendLine().appendLine("---").appendLine()
            if (papers.size > 1 && !paper.startsWithHeading(paper.printTitle())) {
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

private fun Paper.appendAnswers(consume: (Int, String) -> Unit) {
    var index = 0
    for (reply in replies) {
        if (!reply.accepted && !reply.streaming && !reply.waiting && reply.text.isNotBlank()) {
            consume(index++, reply.text)
        }
    }
}

internal fun checkExportActive() {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
}

internal enum class BlockType { TITLE, HEADING, SUBHEADING, BODY, QUOTE, LIST, CODE, RULE, ANSWER }
internal data class PrintBlock(val type: BlockType, val text: String)
private val heading = Regex("^(#{1,6})[ \\t]+(.+)")
private val bullet = Regex("^(?:[-+*] +|([0-9]{1,9}[.)]) +)(.+)")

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
    for (line in text.lineSequence()) {
        checkExportActive()
        val raw = line.trim()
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
                    }, h.groupValues[2])
                    raw == "---" || raw == "***" || raw == "___" -> PrintBlock(BlockType.RULE, "")
                    raw.startsWith('>') -> PrintBlock(BlockType.QUOTE, raw.drop(1).trimStart())
                    list != null -> PrintBlock(BlockType.LIST, list.groupValues[1].ifEmpty { "•" } + "  " + list.groupValues[2])
                    else -> PrintBlock(BlockType.BODY, line)
                }
                splitPrintLine(block.text) { consume(block.copy(text = it)) }
            }
        }
        first = false
    }
}

internal enum class RunType { NORMAL, STRONG, EMPHASIS, MONO, STRIKE, LINK }
internal data class PrintRun(val text: String, val type: RunType = RunType.NORMAL, val url: String = "")
private val inlineMark = Regex("\\*\\*([^*]+)\\*\\*|__([^_]+)__|`([^`]+)`|~~([^~]+)~~|\\*([^*]+)\\*|!?\\[([^\\]]+)]\\((https?://[^\\s()<>]+)\\)", RegexOption.IGNORE_CASE)

internal fun PrintBlock.runs(consume: (PrintRun) -> Unit) {
    if (type == BlockType.CODE || type == BlockType.TITLE) {
        consume(PrintRun(text))
        return
    }
    var offset = 0
    for (item in inlineMark.findAll(text)) {
        if (item.range.first > offset) consume(PrintRun(text.substring(offset, item.range.first)))
        val values = item.groupValues
        consume(when {
            values[1].isNotEmpty() -> PrintRun(values[1], RunType.STRONG)
            values[2].isNotEmpty() -> PrintRun(values[2], RunType.STRONG)
            values[3].isNotEmpty() -> PrintRun(values[3], RunType.MONO)
            values[4].isNotEmpty() -> PrintRun(values[4], RunType.STRIKE)
            values[5].isNotEmpty() -> PrintRun(values[5], RunType.EMPHASIS)
            else -> PrintRun(values[6], RunType.LINK, values[7])
        })
        offset = item.range.last + 1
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

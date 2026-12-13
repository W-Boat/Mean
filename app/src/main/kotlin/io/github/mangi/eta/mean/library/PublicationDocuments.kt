package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.markdown.InlineKind
import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.Writer
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
private const val XHTML = "http://www.w3.org/1999/xhtml"
// Offline typography informed by Retypeset's Heti adaptation. No remote fonts or injected markup.
private const val BOOK_STYLE = """
body{font-family:Georgia,'Noto Serif CJK SC','Songti SC',serif;line-height:1.8;letter-spacing:.025em;overflow-wrap:anywhere;margin:0 auto;max-width:40em;padding:2.8em 6% 5em}
h1,h2,h3,h4,h5,h6{line-height:1.33;font-weight:600;margin:1.5em 0 1rem;break-after:avoid}h1,h2,h3{letter-spacing:.05em;text-wrap:balance}
h1{font-size:1.75em}h2{font-size:1.5em}h3{font-size:1.25em}h4{font-size:1.125em}h5,h6{font-size:1em}h6{font-weight:400}
h1.title,nav h1{font-size:2.125em;font-weight:700;margin:0 0 .5rem}h1+h2,h2+h3,h3+h4,h4+h5,h5+h6{margin-top:1rem}
article+article,nav+article{border-top:1px solid #b6b6b8;padding-top:3em;margin-top:3.5em;break-before:page}
p,blockquote{white-space:pre-wrap;margin:0 0 1em;orphans:2;widows:2;text-wrap:pretty}p{text-align:justify}.item{margin:.25em 0;text-indent:-1.5em;text-align:start}
blockquote{border-left:.24em solid rgba(125,125,125,.38);padding:.1em 1em;opacity:.84;margin:1.5rem 0}blockquote+blockquote{margin-top:-1.25rem}
.rule{margin:2.3em auto 1.6em;text-align:center;font-size:1.45em;opacity:.42;white-space:pre}strong,a{font-weight:600}
a{color:inherit;text-decoration-color:#969698;text-decoration-thickness:.075em;text-underline-offset:.12em;letter-spacing:normal}li{padding:.4em 0}
pre,code,kbd{background:rgba(124,124,124,.09);font-family:monospace;font-size:.85em;letter-spacing:normal;border-radius:.3em}code,kbd{padding:.15em .4em}
pre{white-space:pre-wrap;padding:.8em 1em;margin:1.5rem 0;line-height:1.55}pre:empty{min-height:1.55em}pre+pre{margin-top:-1.5rem;padding-top:0;border-top-right-radius:0;border-top-left-radius:0}
kbd{border:1px solid rgba(124,124,124,.4);font-weight:600}mark{background:rgba(128,128,128,.21);color:inherit}sup,sub{font-size:.75em;line-height:0}
table{border-collapse:collapse;table-layout:fixed;width:100%;margin:1.5rem 0}td,th{padding:.375em .75em;text-align:start;border-bottom:1px solid rgba(124,124,124,.3)}tr:last-child td{border:0}
.answer{margin-top:2.4em;border-top:1px solid #b6b6b8;padding-top:1.6em;font-size:.95em;letter-spacing:.08em}
"""

private fun Writer.htmlRuns(block: PrintBlock) {
    block.runs { run ->
        val text = run.text.xml()
        append(when (run.type) {
            InlineKind.STRONG -> "<strong>$text</strong>"
            InlineKind.EMPHASIS -> "<em>$text</em>"
            InlineKind.STRIKE -> "<s>$text</s>"
            InlineKind.CODE -> "<code>$text</code>"
            InlineKind.LINK -> "<a href=\"${run.url.xml()}\">$text</a>"
            InlineKind.NOTE, InlineKind.SUP -> "<sup>$text</sup>"
            InlineKind.SUB -> "<sub>$text</sub>"
            InlineKind.KEY -> "<kbd>$text</kbd>"
            InlineKind.HIGHLIGHT -> "<mark>$text</mark>"
            InlineKind.UNDERLINE -> "<u>$text</u>"
            else -> text
        })
    }
}

private class HtmlPage(val out: Writer) {
    private var table = false

    fun finishTable() {
        if (table) out.appendLine("</tbody></table>")
        table = false
    }

    fun write(block: PrintBlock) {
        if (block.type != BlockType.TABLE) {
            finishTable()
            out.htmlBlock(block)
            return
        }
        if (block.level == 1) finishTable()
        if (!table) out.appendLine("<table><tbody>")
        table = true
        val tag = if (block.level == 1) "th" else "td"
        out.append("<tr>")
        for (cell in block.cells) {
            out.append("<$tag>")
            out.htmlRuns(PrintBlock(BlockType.BODY, cell))
            out.append("</$tag>")
        }
        out.appendLine("</tr>")
    }
}

private fun Writer.htmlBlock(block: PrintBlock) {
    val element = when (block.type) {
        BlockType.TITLE -> "h1 class=\"title\""
        BlockType.HEADING, BlockType.SUBHEADING -> "h${block.level.coerceIn(1, 6)}"
        BlockType.QUOTE -> "blockquote"
        BlockType.CODE -> "pre"
        BlockType.LIST -> "p class=\"item\" style=\"padding-left:${2 + block.level}em\""
        BlockType.ANSWER -> "h3 class=\"answer\""
        BlockType.BODY -> "p"
        BlockType.RULE -> "div class=\"rule\" role=\"separator\""
        BlockType.TABLE -> error("Table rows require a table context")
    }
    append("<$element>")
    htmlRuns(block)
    appendLine("</${element.substringBefore(' ')}>")
}

internal fun Publication.writeHtml(out: Writer) {
    out.appendLine("""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8" />
        <meta name="viewport" content="width=device-width, initial-scale=1" />
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'" />
        <meta name="referrer" content="no-referrer" /><title>${name.xml()}</title><style>$BOOK_STYLE
        html{background:#fff;color:#252527;font-size:clamp(16px,2.1vw,19px)}
        @media(prefers-color-scheme:dark){html{background:#171b1c;color:#eaebe7}}
        @media print{html{background:white;color:black;font-size:11pt}body{padding:0}h1,h2,h3{break-after:avoid}}
        </style></head><body>""")
    if (papers.size > 1) {
        out.appendLine("<nav><h1>${name.xml()}</h1><ol>")
        papers.forEachIndexed { index, paper -> out.appendLine("<li><a href=\"#s$index\">${paper.printTitle().xml()}</a></li>") }
        out.appendLine("</ol></nav>")
    }
    papers.forEachIndexed { index, paper ->
        out.appendLine("<article id=\"s$index\">")
        val page = HtmlPage(out)
        blocks(paper, page::write)
        page.finishTable()
        out.appendLine("</article>")
    }
    out.appendLine("</body></html>")
    out.flush()
}

// The caller owns the destination stream. Closing the ZIP must still release its native deflater.
private fun OutputStream.archive(body: ZipOutputStream.() -> Unit) {
    val destination = object : FilterOutputStream(this) {
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun close() = flush()
    }
    ZipOutputStream(destination.buffered()).use { zip -> zip.setLevel(3); zip.body() }
}

private fun ZipOutputStream.entry(path: String, writeContents: Writer.() -> Unit) {
    checkExportActive()
    putNextEntry(ZipEntry(path))
    val writer = bufferedWriter()
    writer.writeContents()
    writer.flush()
    closeEntry()
}

internal fun Publication.writeEpub(output: OutputStream) = output.archive {
    val mime = "application/epub+zip".toByteArray()
    putNextEntry(ZipEntry("mimetype").apply {
        method = ZipEntry.STORED
        size = mime.size.toLong()
        compressedSize = size
        crc = CRC32().apply { update(mime) }.value
    })
    write(mime)
    closeEntry()
    entry("META-INF/container.xml") {
        append("""$XML<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="EPUB/package.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
    }
    entry("EPUB/style.css") { append(BOOK_STYLE) }
    entry("EPUB/nav.xhtml") {
        append("""$XML<html xmlns="$XHTML" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="zh-CN"><head><title>目录</title><link href="style.css" rel="stylesheet" type="text/css" /></head><body><nav epub:type="toc"><h1>${name.xml()}</h1><ol>""")
        papers.forEachIndexed { index, paper -> append("""<li><a href="s$index.xhtml">${sectionTitle(paper).xml()}</a></li>""") }
        append("</ol></nav></body></html>")
    }
    val parts = mutableListOf<String>()
    papers.forEachIndexed { index, paper ->
        // Several EPUB readers fail on very large XHTML files. Split between complete blocks.
        val title = sectionTitle(paper).xml()
        var part = 0
        var length = 0
        var writer: HtmlPage? = null
        fun finish() {
            val page = writer ?: return
            page.finishTable()
            page.out.append("</body></html>")
            page.out.flush()
            closeEntry()
            writer = null
        }
        fun begin() {
            val key = if (part == 0) "s$index" else "s${index}_$part"
            parts.add(key)
            putNextEntry(ZipEntry("EPUB/$key.xhtml"))
            writer = HtmlPage(bufferedWriter().apply {
                append("""$XML<html xmlns="$XHTML" xml:lang="zh-CN"><head><title>$title</title><link href="style.css" rel="stylesheet" type="text/css" /></head><body>""")
            })
            part++
            length = 0
        }
        begin()
        blocks(paper) { block ->
            if (length >= 52_000) { finish(); begin() }
            requireNotNull(writer).write(block)
            length += block.text.length + 30
        }
        finish()
    }
    entry("EPUB/package.opf") {
        val stamp = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        append("""$XML<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid" xml:lang="zh-CN">
            <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">urn:uuid:${UUID.randomUUID()}</dc:identifier><dc:title>${name.xml()}</dc:title><dc:language>zh-CN</dc:language><meta property="dcterms:modified">$stamp</meta></metadata>
            <manifest><item id="toc" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="css" href="style.css" media-type="text/css"/>""")
        for (part in parts) append("""<item id="$part" href="$part.xhtml" media-type="application/xhtml+xml"/>""")
        append("</manifest><spine>")
        if (papers.size > 1) append("""<itemref idref="toc"/>""")
        for (part in parts) append("""<itemref idref="$part"/>""")
        append("</spine></package>")
    }
}

private const val WORD_XML = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val REL = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val OFFICE_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

internal fun Publication.writeWord(output: OutputStream) = output.archive {
    entry("[Content_Types].xml") {
        append("""$XML<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
            <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
            <Default Extension="xml" ContentType="application/xml"/>
            <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>""")
    }
    entry("_rels/.rels") {
        append("""$XML<Relationships xmlns="$REL"><Relationship Id="rId1" Type="$OFFICE_REL/officeDocument" Target="word/document.xml"/></Relationships>""")
    }
    entry("word/_rels/document.xml.rels") {
        append("""$XML<Relationships xmlns="$REL"><Relationship Id="rStyles" Type="$OFFICE_REL/styles" Target="styles.xml"/></Relationships>""")
    }
    entry("word/styles.xml") {
        append("""$XML<w:styles xmlns:w="$WORD_XML"><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/>
            <w:pPr><w:widowControl/><w:spacing w:after="120" w:line="384" w:lineRule="auto"/></w:pPr>
            <w:rPr><w:rFonts w:ascii="Cambria" w:hAnsi="Cambria" w:eastAsia="宋体"/><w:color w:val="252527"/><w:sz w:val="23"/><w:lang w:val="en-US" w:eastAsia="zh-CN"/></w:rPr></w:style>""")
        listOf(40, 35, 29, 26, 23, 23).forEachIndexed { index, size ->
            val level = index + 1
            append("""<w:style w:type="paragraph" w:styleId="Heading$level"><w:name w:val="heading $level"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/>
                <w:pPr><w:keepNext/><w:keepLines/><w:spacing w:before="320" w:after="180"/><w:outlineLvl w:val="$index"/></w:pPr>
                <w:rPr><w:rFonts w:ascii="Calibri" w:eastAsia="微软雅黑"/>${if (level < 6) "<w:b/>" else ""}<w:sz w:val="$size"/></w:rPr></w:style>""")
        }
        append("</w:styles>")
    }
    entry("word/document.xml") {
        append("""$XML<w:document xmlns:w="$WORD_XML"><w:body>""")
        if (papers.size > 1) wordParagraph(PrintBlock(BlockType.TITLE, name))
        papers.forEachIndexed { index, paper ->
            var newPage = index > 0
            var table = false
            blocks(paper) { block ->
                if (table && (block.type != BlockType.TABLE || block.level == 1)) {
                    append("</w:tbl>")
                    table = false
                }
                if (block.type == BlockType.TABLE) {
                    if (newPage) wordParagraph(PrintBlock(BlockType.BODY, ""), true)
                    if (!table) {
                        append("""<w:tbl><w:tblPr><w:tblW w:w="5000" w:type="pct"/><w:tblBorders><w:insideH w:val="single" w:sz="4" w:color="D6D6D8"/></w:tblBorders></w:tblPr><w:tblGrid>""")
                        repeat(block.cells.size) { append("""<w:gridCol w:w="${9186 / block.cells.size}"/>""") }
                        append("</w:tblGrid>")
                        table = true
                    }
                    append("<w:tr>")
                    if (block.level == 1) append("<w:trPr><w:tblHeader/></w:trPr>")
                    for (cell in block.cells) {
                        append("<w:tc>")
                        wordParagraph(block.copy(text = cell, cells = emptyList()))
                        append("</w:tc>")
                    }
                    append("</w:tr>")
                } else wordParagraph(block, newPage)
                newPage = false
            }
            if (table) append("</w:tbl>")
        }
        append("""<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1360" w:right="1360" w:bottom="1360" w:left="1360" w:header="720" w:footer="720" w:gutter="0"/></w:sectPr></w:body></w:document>""")
    }
}

private fun Writer.wordParagraph(block: PrintBlock, newPage: Boolean = false) {
    val style = when (block.type) {
        BlockType.TITLE -> "Heading1"
        BlockType.HEADING, BlockType.SUBHEADING -> "Heading${block.level.coerceIn(1, 6)}"
        BlockType.ANSWER -> "Heading3"
        else -> "Normal"
    }
    append("""<w:p><w:pPr><w:pStyle w:val="$style"/>""")
    if (newPage) append("<w:pageBreakBefore/>")
    when (block.type) {
        BlockType.QUOTE -> append("""<w:pBdr><w:left w:val="single" w:sz="16" w:space="10" w:color="969698"/></w:pBdr><w:ind w:left="420"/>""")
        BlockType.RULE -> append("""<w:spacing w:before="320" w:after="240"/><w:jc w:val="center"/>""")
        BlockType.CODE -> append("""<w:shd w:val="clear" w:fill="F4F4F5"/><w:spacing w:after="0" w:line="300" w:lineRule="auto"/>""")
        BlockType.LIST -> append("""<w:ind w:left="${420 + 300 * block.level}" w:hanging="300"/>""")
        else -> Unit
    }
    append("</w:pPr>")
    block.runs { run ->
        append("<w:r><w:rPr>")
        if (run.type == InlineKind.CODE || run.type == InlineKind.KEY || block.type == BlockType.CODE) append("""<w:rFonts w:ascii="Consolas" w:hAnsi="Consolas"/>""")
        if (block.type == BlockType.TABLE && block.level == 1 && run.type != InlineKind.STRONG && run.type != InlineKind.LINK && run.type != InlineKind.KEY) append("<w:b/>")
        when (run.type) {
            InlineKind.STRONG -> append("<w:b/>")
            InlineKind.EMPHASIS -> append("<w:i/>")
            InlineKind.STRIKE -> append("<w:strike/>")
            InlineKind.LINK -> append("""<w:b/><w:color w:val="171719"/><w:u w:val="single"/>""")
            InlineKind.SUB -> append("""<w:vertAlign w:val="subscript"/>""")
            InlineKind.SUP, InlineKind.NOTE -> append("""<w:vertAlign w:val="superscript"/>""")
            InlineKind.UNDERLINE -> append("""<w:u w:val="single"/>""")
            InlineKind.HIGHLIGHT -> append("""<w:shd w:val="clear" w:fill="E5E5E5"/>""")
            InlineKind.KEY, InlineKind.CODE -> {
                if (run.type == InlineKind.KEY) append("<w:b/>")
                append("""<w:sz w:val="20"/><w:shd w:val="clear" w:fill="F4F4F5"/>""")
            }
            else -> Unit
        }
        append("""</w:rPr><w:t xml:space="preserve">""")
        append(run.text.xml().replace("\t", "</w:t><w:tab/><w:t xml:space=\"preserve\">"))
        if (run.url.isNotEmpty()) append(" (${run.url.xml()})")
        append("</w:t></w:r>")
    }
    append("</w:p>")
}

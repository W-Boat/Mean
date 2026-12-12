package io.github.mangi.eta.mean.library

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
private const val BOOK_STYLE = """
body{font-family:Georgia,'Noto Serif CJK SC',serif;line-height:1.92;overflow-wrap:anywhere;margin:0 auto;max-width:40em;padding:2.8em 6% 5em}
h1,h2,h3,nav{font-family:system-ui,sans-serif;line-height:1.45}h1{font-size:1.9em;letter-spacing:.02em;margin:0 0 1.2em}h2{font-size:1.4em;margin:1.8em 0 .8em}h3{font-size:1.13em}
article+article,nav+article{border-top:1px solid #a6b7b4;padding-top:3em;margin-top:3.5em;break-before:page}
p,blockquote{white-space:pre-wrap;margin:.8em 0;orphans:2;widows:2}.item{margin:.3em 0;padding-left:1.5em;text-indent:-1.5em}
blockquote{border-left:.18em solid #819a96;padding-left:1.3em;opacity:.82}hr{width:16%;margin:2em auto;border:0;border-top:1px solid #819a96}
a{color:inherit;text-decoration-color:#819a96;text-underline-offset:.2em}li{padding:.4em 0}pre{white-space:pre-wrap;background:rgba(132,154,150,.12);padding:.2em .8em;margin:0;line-height:1.55}
code{font-family:monospace;font-size:.91em}.answer{margin-top:2.4em;border-top:1px solid #a6b7b4;padding-top:1.6em;font-size:.95em;letter-spacing:.08em}
"""

private fun Writer.htmlBlock(block: PrintBlock) {
    val element = when (block.type) {
        BlockType.TITLE -> "h1"
        BlockType.HEADING -> "h2"
        BlockType.SUBHEADING -> "h3"
        BlockType.QUOTE -> "blockquote"
        BlockType.CODE -> "pre"
        BlockType.LIST -> "p class=\"item\""
        BlockType.ANSWER -> "h3 class=\"answer\""
        BlockType.BODY -> "p"
        BlockType.RULE -> { appendLine("<hr />"); return }
    }
    append("<$element>")
    block.runs { run ->
        val text = run.text.xml()
        append(when (run.type) {
            RunType.NORMAL -> text
            RunType.STRONG -> "<strong>$text</strong>"
            RunType.EMPHASIS -> "<em>$text</em>"
            RunType.STRIKE -> "<s>$text</s>"
            RunType.MONO -> "<code>$text</code>"
            RunType.LINK -> "<a href=\"${run.url.xml()}\">$text</a>"
        })
    }
    appendLine("</${element.substringBefore(' ')}>")
}

internal fun Publication.writeHtml(out: Writer) {
    out.appendLine("""<!doctype html><html lang="zh-CN"><head><meta charset="utf-8" />
        <meta name="viewport" content="width=device-width, initial-scale=1" />
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'" />
        <meta name="referrer" content="no-referrer" /><title>${name.xml()}</title><style>$BOOK_STYLE
        html{background:#fbfaf7;color:#242b2a;font-size:clamp(16px,2.1vw,19px)}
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
        blocks(paper) { out.htmlBlock(it) }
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
        var writer: Writer? = null
        fun finish() {
            val page = writer ?: return
            page.append("</body></html>")
            page.flush()
            closeEntry()
            writer = null
        }
        fun begin() {
            val key = if (part == 0) "s$index" else "s${index}_$part"
            parts.add(key)
            putNextEntry(ZipEntry("EPUB/$key.xhtml"))
            writer = bufferedWriter().apply {
                append("""$XML<html xmlns="$XHTML" xml:lang="zh-CN"><head><title>$title</title><link href="style.css" rel="stylesheet" type="text/css" /></head><body>""")
            }
            part++
            length = 0
        }
        begin()
        blocks(paper) { block ->
            if (length >= 52_000) { finish(); begin() }
            requireNotNull(writer).htmlBlock(block)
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
            <w:rPr><w:rFonts w:ascii="Cambria" w:hAnsi="Cambria" w:eastAsia="宋体"/><w:color w:val="232B2A"/><w:sz w:val="23"/><w:lang w:val="en-US" w:eastAsia="zh-CN"/></w:rPr></w:style>""")
        listOf(40, 32, 27).forEachIndexed { index, size ->
            val level = index + 1
            append("""<w:style w:type="paragraph" w:styleId="Heading$level"><w:name w:val="heading $level"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/>
                <w:pPr><w:keepNext/><w:keepLines/><w:spacing w:before="320" w:after="180"/><w:outlineLvl w:val="$index"/></w:pPr>
                <w:rPr><w:rFonts w:ascii="Calibri" w:eastAsia="微软雅黑"/><w:b/><w:sz w:val="$size"/></w:rPr></w:style>""")
        }
        append("</w:styles>")
    }
    entry("word/document.xml") {
        append("""$XML<w:document xmlns:w="$WORD_XML"><w:body>""")
        if (papers.size > 1) wordParagraph(PrintBlock(BlockType.TITLE, name))
        papers.forEachIndexed { index, paper ->
            var newPage = index > 0
            blocks(paper) { block -> wordParagraph(block, newPage); newPage = false }
        }
        append("""<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1360" w:right="1360" w:bottom="1360" w:left="1360" w:header="720" w:footer="720" w:gutter="0"/></w:sectPr></w:body></w:document>""")
    }
}

private fun Writer.wordParagraph(block: PrintBlock, newPage: Boolean = false) {
    val style = when (block.type) {
        BlockType.TITLE -> "Heading1"
        BlockType.HEADING -> "Heading2"
        BlockType.SUBHEADING, BlockType.ANSWER -> "Heading3"
        else -> "Normal"
    }
    append("""<w:p><w:pPr><w:pStyle w:val="$style"/>""")
    if (newPage) append("<w:pageBreakBefore/>")
    when (block.type) {
        BlockType.QUOTE -> append("""<w:pBdr><w:left w:val="single" w:sz="16" w:space="10" w:color="819A96"/></w:pBdr><w:ind w:left="420"/>""")
        BlockType.RULE -> append("""<w:pBdr><w:bottom w:val="single" w:sz="6" w:color="99AFAB"/></w:pBdr>""")
        BlockType.CODE -> append("""<w:shd w:val="clear" w:fill="F1F5F4"/><w:spacing w:after="0" w:line="300" w:lineRule="auto"/>""")
        BlockType.LIST -> append("""<w:ind w:left="420" w:hanging="300"/>""")
        else -> Unit
    }
    append("</w:pPr>")
    block.runs { run ->
        append("<w:r><w:rPr>")
        if (run.type == RunType.MONO || block.type == BlockType.CODE) append("""<w:rFonts w:ascii="Consolas" w:hAnsi="Consolas"/>""")
        when (run.type) {
            RunType.STRONG -> append("<w:b/>")
            RunType.EMPHASIS -> append("<w:i/>")
            RunType.STRIKE -> append("<w:strike/>")
            RunType.LINK -> append("""<w:color w:val="366C65"/><w:u w:val="single"/>""")
            else -> Unit
        }
        append("""</w:rPr><w:t xml:space="preserve">""")
        append(run.text.xml().replace("\t", "</w:t><w:tab/><w:t xml:space=\"preserve\">"))
        if (run.url.isNotEmpty()) append(" (${run.url.xml()})")
        append("</w:t></w:r>")
    }
    append("</w:p>")
}

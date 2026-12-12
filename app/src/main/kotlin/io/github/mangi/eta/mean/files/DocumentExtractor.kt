package io.github.mangi.eta.mean.files

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.ZipInputStream
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/** All text processing here is local. HTML resources and XML relationships are never fetched. */
internal object DocumentExtractor {
    private const val TEXT_BYTES = 3 * 1024 * 1024
    private const val MAX_INFLATED = 32 * 1024 * 1024
    private const val MAX_ENTRIES = 1024
    private const val MAX_XML_BYTES = 2 * 1024 * 1024
    private const val MAX_RETAINED = 8 * 1024 * 1024
    private val slide = Regex("ppt/slides/slide(\\d+)\\.xml")
    private val sheet = Regex("xl/worksheets/sheet(\\d+)\\.xml")
    private val textFiles = setOf("md", "txt", "csv", "tsv", "js", "ts", "kt", "py", "json", "srt", "vtt", "log", "html", "htm")
    private val heading = Regex("^#{1,6}\\s|^第.{1,12}[章回节卷]")

    fun extract(source: InputStream, filename: String, mime: String): Extraction {
        val stream = source.buffered()
        stream.mark(8)
        val header = stream.readNBytes(4)
        stream.reset()
        if (header.size == 4 && header[0] == 0x50.toByte() && header[1] == 0x4b.toByte()) {
            return archive(stream, filename.substringAfterLast('.').lowercase(Locale.ROOT))
        }
        val bytes = stream.readNBytes(TEXT_BYTES + 1)
        val value = decode(bytes) ?: return Extraction(emptyList(), false, "当前格式无法提取文字，可另存为文本或 PDF 后分享")
        val output = PassageBuilder()
        val ext = filename.substringAfterLast('.').lowercase(Locale.ROOT)
        if (ext in setOf("html", "htm", "xhtml") || mime.startsWith("text/html")) {
            html(output, filename, value)
        } else {
            lines(output, value, ext)
        }
        val truncated = bytes.size > TEXT_BYTES || output.full
        val note = when {
            truncated -> "已索引开头部分，可将目标章节单独分享"
            value.trim().startsWith("https://") || value.trim().startsWith("http://") -> "仅收录分享的文字与链接，未联网读取网页"
            value.isBlank() -> "文档中没有文字"
            else -> ""
        }
        return output.finish(note, truncated)
    }

    private fun decode(bytes: ByteArray): String? {
        val bom = bytes.size > 1 && ((bytes[0] == (-1).toByte() && bytes[1] == (-2).toByte()) ||
            (bytes[0] == (-2).toByte() && bytes[1] == (-1).toByte()))
        val result = if (bom) {
            String(bytes, Charsets.UTF_16)
        } else {
            if (bytes.take(4096).any { it == 0.toByte() }) return null
            val utf = bytes.decodeToString().removePrefix("\uFEFF")
            if (utf.count { it == '\uFFFD' } > 1) String(bytes, Charset.forName("GB18030")) else utf
        }
        val sample = result.take(4096)
        if (sample.count { (it < ' ' && !it.isWhitespace()) || it == '\uFFFD' } > 1 + sample.length / 80) return null
        return result
    }

    private fun lines(out: PassageBuilder, value: String, ext: String) {
        var start = 1
        var end = 0
        var section = ""
        val buffer = StringBuilder()
        fun flush() {
            if (buffer.isNotBlank()) {
                val lines = if (end == start) "第 $start 行" else "第 $start–$end 行"
                out.add(listOf(section, lines).filter { it.isNotEmpty() }.joinToString(" · "), buffer.toString())
            }
            buffer.setLength(0)
        }
        for ((index, line) in value.lineSequence().withIndex()) {
            if (out.full) break
            val title = when {
                ext in setOf("srt", "vtt") && "-->" in line -> line.substringBefore("-->").trim()
                heading.containsMatchIn(line) -> line.trimStart('#', ' ').prefixSafely(50)
                else -> null
            }
            if (title != null || buffer.length + line.length >= 700) flush()
            if (title != null) section = title
            if (buffer.isEmpty()) start = index + 1
            end = index + 1
            buffer.appendLine(line)
        }
        flush()
    }

    private fun html(out: PassageBuilder, title: String, source: String) {
        val doc = Jsoup.parse(source.take(MAX_XML_BYTES))
        doc.select("script, style, noscript, iframe, nav, form, hidden, [hidden]").remove()
        val location = doc.title().ifBlank { title }
        out.add(location, doc.body().wholeText().trim())
    }

    private fun parseXml(bytes: ByteArray): Element {
        val value = bytes.decodeToString()
        if (value.contains("<!ENTITY", ignoreCase = true)) throw IOException("Entity declarations are unsupported")
        return Jsoup.parse(value, "", Parser.xmlParser())
    }

    private fun archive(source: InputStream, ext: String): Extraction {
        var inflated = 0
        var retained = 0
        var count = 0
        var truncated = false
        val names = mutableListOf<String>()
        val docs = linkedMapOf<String, ByteArray>()
        ZipInputStream(source).use { zip ->
            val buffer = ByteArray(8192)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++count > MAX_ENTRIES) throw IOException("Too many entries")
                val path = entry.name.replace('\\', '/')
                if (path.startsWith('/') || path.length > 512 || path.split('/').any { it == ".." } ||
                    path.count { it == '/' } > 16 || ':' in path || '\u0000' in path) throw IOException("Invalid archive path")
                val type = path.substringAfterLast('.').lowercase(Locale.ROOT)
                val include = path in setOf("word/document.xml", "content.xml", "xl/sharedStrings.xml", "xl/workbook.xml") ||
                    sheet.matches(path) || slide.matches(path) ||
                    (ext == "epub" && type in setOf("xhtml", "html", "htm", "opf")) || (ext == "zip" && type in textFiles)
                val part = if (include) ByteArrayOutputStream() else null
                var over = false
                while (true) {
                    val size = zip.read(buffer)
                    if (size < 0) break
                    inflated += size
                    if (inflated > MAX_INFLATED) throw IOException("Inflated data limit")
                    if (part != null && !over) {
                        if (part.size() + size > MAX_XML_BYTES || retained + part.size() + size > MAX_RETAINED) {
                            over = true
                            truncated = true
                        } else part.write(buffer, 0, size)
                    }
                }
                if (!entry.isDirectory) names += path
                if (part != null && !over) {
                    if (path in docs) throw IOException("Duplicate entry")
                    retained += part.size()
                    docs[path] = part.toByteArray()
                }
            }
        }
        val out = PassageBuilder()
        when {
            ext == "zip" -> {
                out.add("压缩包目录", names.joinToString("\n"))
                for ((key, data) in docs) {
                    if (out.full) break
                    if (key.substringAfterLast('.').lowercase(Locale.ROOT) in textFiles) decode(data)?.let { out.add(key, it) }
                }
                return out.finish("仅索引文件清单和可读文本，不解开嵌套压缩包", true)
            }
            "word/document.xml" in docs -> {
                val doc = parseXml(docs.getValue("word/document.xml"))
                val group = StringBuilder()
                var from = 1
                var last = 0
                for ((i, p) in doc.getElementsByTag("w:p").withIndex()) {
                    if (out.full) break
                    val text = p.getElementsByTag("w:t").joinToString("") { it.wholeText() }
                    if (group.length + text.length > 650 && group.isNotEmpty()) {
                        out.add("第 $from–$last 段", group.toString())
                        group.setLength(0)
                        from = i + 1
                    }
                    last = i + 1
                    group.appendLine(text)
                }
                out.add("第 $from–$last 段", group.toString())
            }
            docs.keys.any(slide::matches) -> for ((i, key) in numbered(docs, slide)) {
                if (out.full) break
                val doc = parseXml(docs.getValue(key))
                out.add("幻灯片 $i", doc.getElementsByTag("a:t").joinToString("\n") { it.text() })
            }
            docs.keys.any(sheet::matches) -> workbook(out, docs)
            "content.xml" in docs -> {
                val paragraphs = parseXml(docs.getValue("content.xml")).getElementsByTag("text:p")
                out.add("正文", paragraphs.joinToString("\n") { it.text() })
            }
            ext == "epub" -> {
                val opf = docs.entries.firstOrNull { it.key.endsWith(".opf") }
                val book = opf?.let { parseXml(it.value) }
                val folder = opf?.key?.substringBeforeLast('/', "").orEmpty()
                val paths = book?.getElementsByTag("item")?.associate { item ->
                    val url = item.attr("href").removePrefix("./").substringBefore('#')
                    item.attr("id") to if (folder.isBlank()) url else "$folder/$url"
                }.orEmpty()
                val ordered = book?.getElementsByTag("itemref")?.mapNotNull { paths[it.attr("idref")] }.orEmpty()
                val parts = docs.keys.filter { it.endsWith("html") || it.endsWith(".htm") }
                for (path in (ordered.filter { it in parts } + parts).distinct()) {
                    if (out.full) break
                    html(out, path, docs.getValue(path).decodeToString())
                }
            }
            else -> return out.finish("无可索引的正文，可能为空、受保护或超出解析上限")
        }
        return out.finish(if (truncated) "部分条目超出解析上限" else "只收录正文与表格文字", truncated || out.full)
    }

    private fun numbered(parts: Map<String, ByteArray>, pattern: Regex) = parts.keys.mapNotNull { key ->
        pattern.matchEntire(key)?.groupValues?.get(1)?.toIntOrNull()?.let { it to key }
    }.sortedBy { it.first }

    private fun workbook(out: PassageBuilder, docs: Map<String, ByteArray>) {
        val strings = docs["xl/sharedStrings.xml"]?.let { parseXml(it).getElementsByTag("si").map { s -> s.text() } }.orEmpty()
        val names = docs["xl/workbook.xml"]?.let { parseXml(it).getElementsByTag("sheet").map { s -> s.attr("name") } }.orEmpty()
        for ((index, key) in numbered(docs, sheet)) {
            if (out.full) return
            val name = names.getOrNull(index - 1) ?: "工作表 $index"
            val rows = parseXml(docs.getValue(key)).getElementsByTag("row")
            val block = StringBuilder()
            var start = ""
            var end = ""
            for (row in rows) {
                for (cell in row.getElementsByTag("c")) {
                    if (out.full) return
                    val ref = cell.attr("r")
                    val raw = cell.getElementsByTag("v").firstOrNull()?.text().orEmpty()
                    val value = when (cell.attr("t")) {
                        "s" -> raw.toIntOrNull()?.let { strings.getOrNull(it) }.orEmpty()
                        "inlineStr" -> cell.getElementsByTag("t").joinToString("") { it.text() }
                        else -> raw
                    }
                    if (value.isBlank()) continue
                    if (block.isEmpty()) start = ref
                    end = ref
                    block.append(ref).append('=').append(value.prefixSafely(4096)).append(' ')
                    if (block.length >= 600) {
                        out.add("$name $start–$end", block.toString())
                        block.setLength(0)
                    }
                }
                if (block.isNotEmpty()) block.appendLine()
            }
            if (block.isNotEmpty()) out.add("$name $start–$end", block.toString())
        }
    }
}

package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicationTest {
    private val first = Paper(title = "雪和雾", text = "## 早晨\n外面有**薄雾**。\n> 静谧\n- 雪松\n\n```\n*未排版*\n```",
        replies = listOf(Reply(question = "旧提问", text = "独立回答", details = "幕后细节", sources = listOf("来源地址")),
            Reply(text = "已采纳文字", accepted = true), Reply(text = "加载中", streaming = true)))
    private val second = Paper(title = "风 & 云", text = "日暮。\n[云](https://example.org/?x=1&y=2)\n<script>alert(1)</script>")
    private val collection = Publication(listOf(second, first), "年鉴 <一>")

    private fun Publication.bytes(format: PublicationFormat) = ByteArrayOutputStream().also { write(format, it) }.toByteArray()

    private fun unpack(bytes: ByteArray): Map<String, String> {
        val output = linkedMapOf<String, String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "mimetype") assertEquals(ZipEntry.STORED, entry.method)
                val value = zip.readBytes()
                if (entry.name.substringAfterLast('.') in setOf("xml", "rels", "opf", "xhtml")) {
                    DocumentBuilderFactory.newInstance().apply {
                        isNamespaceAware = true
                        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                    }.newDocumentBuilder().parse(value.inputStream())
                }
                assertFalse(entry.name in output)
                output[entry.name] = value.decodeToString(throwOnInvalidSequence = true)
            }
        }
        return output
    }

    @Test fun markdownIsLosslessByDefaultAndRespectsSelectionOrder() {
        val single = Publication(listOf(first), "单篇")
        assertEquals(first.text, single.bytes(PublicationFormat.MARKDOWN).decodeToString())
        val joined = collection.bytes(PublicationFormat.MARKDOWN).decodeToString()
        assertTrue(joined.indexOf(second.text) in 0 until joined.indexOf(first.text))
        assertTrue("年鉴 <一>" in joined)
        assertFalse("独立回答" in joined)
    }

    @Test fun textKeepsExactBodyAndSeparatesPapersWithoutMarkdownDividers() {
        assertEquals("${second.text}\n\n${first.text}", collection.bytes(PublicationFormat.TEXT).decodeToString())
        val single = Publication(listOf(first), "标题")
        assertEquals(first.text, single.bytes(PublicationFormat.TEXT).decodeToString())
        assertEquals("txt", PublicationFormat.TEXT.extension)
    }

    @Test fun includingRepliesNeverExposesQuestionsCredentialsOrInternalFields() {
        val onlyAnswer = Paper(replies = listOf(Reply(question = "私密问题", text = "一条答复")))
        val edition = Publication(listOf(onlyAnswer), "")
        assertFalse("私密问题" in edition.fileStem)
        for (format in PublicationFormat.entries.filterNot { it == PublicationFormat.IMAGE }) {
            for (enabled in listOf(false, true)) {
                val bytes = collection.copy(answers = enabled).bytes(format)
                val text = if (format == PublicationFormat.WORD || format == PublicationFormat.EPUB)
                    unpack(bytes).values.joinToString() else bytes.decodeToString()
                assertEquals(enabled, "独立回答" in text)
                assertTrue(listOf("旧提问", "幕后细节", "来源地址", "已采纳文字", "加载中").none { it in text })
            }
        }
    }

    @Test fun htmlRendersCommonMarkdownEscapesRawMarkupAndNeverLoadsExternalImages() {
        val attack = Paper(text = "![说明](https://example.org/1.jpg)\n[危险](javascript:alert(1))\n<img src=x onerror=alert(1)>")
        val html = collection.copy(papers = collection.papers + attack).bytes(PublicationFormat.HTML).decodeToString()
        assertTrue("<strong>薄雾</strong>" in html && "<blockquote>静谧</blockquote>" in html)
        assertTrue("<pre>*未排版*</pre>" in html)
        assertTrue("https://example.org/?x=1&amp;y=2" in html)
        assertTrue("&lt;script&gt;" in html && "&lt;img" in html)
        assertFalse("<script" in html || "<img" in html || "href=\"javascript:" in html)
        assertTrue("default-src 'none'" in html)
    }

    @Test fun wordPackageHasValidRelationshipsHeadingsAndPageBreaks() {
        val entries = unpack(collection.bytes(PublicationFormat.WORD))
        assertTrue("/word/document.xml" in entries.getValue("[Content_Types].xml"))
        assertTrue("word/document.xml" in entries.getValue("_rels/.rels"))
        assertTrue("styles.xml" in entries.getValue("word/_rels/document.xml.rels"))
        assertTrue("Heading2" in entries.getValue("word/styles.xml"))
        val main = entries.getValue("word/document.xml")
        assertTrue(main.indexOf("风 &amp; 云") in 0 until main.indexOf("雪和雾"))
        assertTrue("<w:pageBreakBefore/>" in main && "<w:b/>" in main)
    }

    @Test fun epubSplitsLongChaptersBetweenBlocksAndKeepsAnOrderedSpine() {
        val chapter = Paper(title = "长篇", text = "一行📕".repeat(32_000))
        val book = unpack(collection.copy(papers = listOf(chapter, first)).bytes(PublicationFormat.EPUB))
        assertEquals("mimetype", book.keys.first())
        assertEquals("application/epub+zip", book.getValue("mimetype"))
        assertTrue("EPUB/package.opf" in book.getValue("META-INF/container.xml"))
        val spine = book.getValue("EPUB/package.opf").substringAfter("<spine>")
        assertTrue(spine.indexOf("s0_1") in 0 until spine.indexOf("s1"))
        assertTrue("s1.xhtml" in book.getValue("EPUB/nav.xhtml"))
        assertEquals(32_000, book.filterKeys { it.startsWith("EPUB/s0") }.values.sumOf { Regex("📕").findAll(it).count() })
    }

    @Test fun invalidXmlAndPathCharactersAreSanitizedWithoutBreakingSurrogatePairs() {
        assertEquals("�📖�", "\u0000📖\ud800".xml())
        val stem = collection.copy(title = "..\\../../cache/a\n<bad>\u0000").fileStem
        assertFalse(stem.any { it in "\\/\n<>\u0000" })
        val line = "A".repeat(4095) + "📖" + "结尾"
        val slices = mutableListOf<String>()
        splitPrintLine(line) { slices.add(it) }
        assertEquals(line, slices.joinToString(""))
        assertFalse(slices.first().last().isHighSurrogate())
    }

    @Test fun failedWritesPropagateToTheCallerAndDoNotModifyTheDraft() {
        val full = object : OutputStream() { override fun write(b: Int) { throw IOException("full") } }
        val before = collection.papers.map { it.copy() }
        for (format in PublicationFormat.entries.filterNot { it == PublicationFormat.IMAGE }) {
            assertThrows(IOException::class.java) { collection.write(format, full) }
        }
        assertEquals(before, collection.papers)
    }

    @Test fun publicationKeepsSixHeadingLevelsAndOnlyConvertsSafeInlineForms() {
        val source = (1..6).joinToString("\n") { "${"#".repeat(it)} 第 $it 节" } +
            "\n==重点== <kbd>Enter</kbd> H<sub>2</sub>O x<sup>2</sup> [^3] <u>下划</u>\n" +
            "`**源码**` \\**字面量** <mark onclick=\"bad()\">文字</mark>\n---"
        val edition = Publication(listOf(Paper(title = "文章", text = source)), "文章")
        val html = edition.bytes(PublicationFormat.HTML).decodeToString()
        for (level in 1..6) assertTrue("<h$level>第 $level 节</h$level>" in html)
        assertTrue("<mark>重点</mark> <kbd>Enter</kbd> H<sub>2</sub>O x<sup>2</sup> <sup>3</sup> <u>下划</u>" in html)
        assertTrue("<code>**源码**</code> \\**字面量**" in html)
        assertTrue("&lt;mark onclick=" in html && "<mark onclick=" !in html)
        assertTrue("*   *   *" in html)
        val word = unpack(edition.bytes(PublicationFormat.WORD)).getValue("word/document.xml")
        assertTrue("Heading6" in word && "superscript" in word && "subscript" in word)
        assertEquals(source, edition.bytes(PublicationFormat.MARKDOWN).decodeToString())
    }

    @Test fun tableNeedsMatchingDelimitersAndNeverEatsPlainPipesOrFencedCode() {
        val source = "| 甲 | 乙 |\n| :--- | ---: |\n| a\\|b | **丙** |\n\n| 仅 | 原文 |\n" +
            "~~~\n| 名称 | 单位 |\n| --- | --- |\n~~~\n- [x] 完成\n  - 次级"
        val edition = Publication(listOf(Paper(text = source)), "列表示例")
        val html = edition.bytes(PublicationFormat.HTML).decodeToString()
        assertTrue("<th>甲</th><th>乙</th>" in html)
        assertTrue("<td>a|b</td><td><strong>丙</strong></td>" in html)
        assertTrue("<p>| 仅 | 原文 |</p>" in html && "<pre>| --- | --- |</pre>" in html)
        assertTrue("☑  完成" in html && "◦  次级" in html)
        assertEquals(1, Regex("<table>").findAll(html).count())
        val word = unpack(edition.bytes(PublicationFormat.WORD)).getValue("word/document.xml")
        assertTrue("<w:tbl>" in word && "<w:tblHeader/>" in word && "a|b" in word)
        val epub = unpack(edition.bytes(PublicationFormat.EPUB))
        assertTrue("</tbody></table>" in epub.getValue("EPUB/s0.xhtml"))
    }

    @Test fun longTablesRemainValidWhenSplitBetweenEpubParts() {
        val source = "| 甲 | 乙 |\n| --- | --- |\n" + "| 数据 | 12 |\n".repeat(1600)
        val edition = Publication(listOf(Paper(text = source)), "测量")
        val chapters = unpack(edition.bytes(PublicationFormat.EPUB)).filterKeys { it.startsWith("EPUB/s0") }.values
        assertTrue(chapters.size > 1)
        assertTrue(chapters.all { "<table>" in it && "</table>" in it })
        assertEquals(1600, chapters.sumOf { Regex("<td>数据</td>").findAll(it).count() })
    }

    @Test fun previewUsesOnlyFirstPaperAndBoundedUnicodeSafeTextWithOptInReplies() {
        val source = Paper(text = "# 初雪\n> 窗外\n风起", replies = first.replies)
        val edition = Publication(listOf(source, second), "合集")
        val basic = edition.previewBlocks()
        assertEquals(listOf(BlockType.TITLE, BlockType.QUOTE, BlockType.BODY), basic.map { it.type })
        val included = edition.copy(answers = true).previewBlocks().joinToString { it.text }
        assertTrue("独立回答" in included)
        assertFalse(listOf("日暮", "旧提问", "幕后细节", "已采纳文字", "加载中").any { it in included })
        val long = Paper(text = "文".repeat(4095) + "📕尾")
        val preview = Publication(listOf(long), "长文").previewBlocks()
        assertEquals(4095, preview.last().text.length)
        assertFalse(preview.last().text.last().isHighSurrogate())
        assertEquals(8, Publication(listOf(Paper(text = "一行\n".repeat(20))), "试写").previewBlocks().size)
    }

    @Test fun separateFilesRespectOrderingAndKeepArgumentsAndUnacceptedSuggestionsOutOfEveryPreview() {
        val source = Paper(title = "同名", text = "第一页", replies = listOf(
            Reply(suggestion = true, text = "临时候选"), Reply(text = "已过时", stale = true),
            Reply(text = "请求失败", error = "中断"), Reply(text = "完整回答", question = "未公开的问题")))
        val other = Paper(title = source.title, text = "第二页")
        val edition = Publication(listOf(other, source), "合订本", answers = true)
        val separate = edition.separate()
        assertEquals(listOf("0001-同名.md", "0002-同名.md"), separate.mapIndexed { i, part -> part.documentName(i, PublicationFormat.MARKDOWN) })
        assertEquals(other.text, separate.first().markdownSample())
        val secondPart = separate.last()
        val markdown = secondPart.bytes(PublicationFormat.MARKDOWN).decodeToString()
        assertEquals(markdown, secondPart.markdownSample())
        assertTrue("完整回答" in markdown)
        val preview = secondPart.previewBlocks().joinToString { it.text }
        for (value in listOf("临时候选", "已过时", "请求失败", "未公开的问题", "第二页")) {
            assertFalse(value in markdown || value in preview)
        }
        assertEquals(source.text, secondPart.copy(answers = false).markdownSample())
    }
}

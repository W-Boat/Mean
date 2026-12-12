package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.PaperBlock
import io.github.mangi.eta.mean.Reply
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperLibraryTest {
    @Test fun previousVersionsSurviveEmojiBoundaryAndJsonRoundTrip() {
        val first = Paper(text = "写📕书", selection = 3, blocks = listOf(PaperBlock(start = 0, end = 4)))
        val second = first.copy(text = "写📗书", title = "蓝", replies = listOf(Reply(text = "答案")))
        val journal = PaperJournal(first).append(second, first.updatedAt + 5)
        val third = journal.head.copy(text = "短", selection = 1, blocks = emptyList(), origins = listOf(Origin(0, 1, "assistant")))
        val saved = journal.append(third, first.updatedAt + 10)
        val restored = libraryJson.decodeFromString<PaperJournal>(libraryJson.encodeToString(saved))
        restored.validate()
        assertEquals(first, restored.version(2))
        assertEquals(journal.head, restored.version(1))
        assertEquals(saved.head, restored.version(0))
        assertEquals(2L, restored.head.revision)
        assertThrows(IllegalArgumentException::class.java) { restored.version(3) }
    }

    @Test fun cursorOnlyMovementDoesNotFillHistoryOrPostponeReminders() {
        val original = Paper(text = "one", updatedAt = 123)
        val result = PaperJournal(original).append(original.copy(selection = 2), 999)
        assertEquals(2, result.head.selection)
        assertEquals(123L, result.head.updatedAt)
        assertTrue(result.undo.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            result.copy(trashedAt = 5).append(original, 1000)
        }
    }

    @Test fun inverseSplicesAreBoundedAndExactOverRepeatedEdits() {
        val rng = Random(518)
        var journal = PaperJournal(Paper())
        val snapshots = mutableListOf(journal.head)
        repeat(250) { step ->
            val text = journal.head.text
            val start = rng.nextInt(text.length + 1)
            val end = rng.nextInt(start, text.length + 1)
            journal = journal.append(journal.head.copy(text = text.replaceRange(start, end, "雨$step")), step.toLong())
            snapshots += journal.head
        }
        assertEquals(100, journal.undo.size)
        for (i in 0..100) assertEquals(snapshots[snapshots.lastIndex - i], journal.version(i))
    }

    @Test fun authorSearchAndMarkdownKeepAuthorshipSeparate() {
        val paper = Paper(text = "我的外来片段尾声", origins = listOf(Origin(2, 5, "AI"), Origin(4, 6, "file")),
            replies = listOf(Reply(text = "解释", sources = listOf("第 8 页"))))
        assertEquals("我的尾声", paper.authorText())
        assertTrue(findPapers(listOf(paper), LibraryFilter("外来", Source.AUTHOR)).isEmpty())
        assertEquals(paper, findPapers(listOf(paper), LibraryFilter("解释", Source.AI)).single().paper)
        assertFalse(paper.markdown().contains("解释"))
        assertTrue(paper.markdown(true).contains("第 8 页"))
    }

    @Test fun localSearchRespectsSourcesDatesAndRelatedPhrases() {
        val time = Instant.parse("2026-12-10T22:30:00Z").toEpochMilli()
        val paper = Paper(text = "夜深了，他感到寂寞。", updatedAt = time)
        assertEquals(LocalDate.of(2026, 12, 11), paper.localDay(ZoneId.of("Asia/Shanghai")))
        assertTrue(findPapers(listOf(paper), LibraryFilter("孤独")).isEmpty())
        assertEquals(paper, findPapers(listOf(paper), LibraryFilter("孤独", approximate = true)).single().paper)
        val extras = mapOf(paper.id to mapOf(Source.FILE to "论文", Source.TASK to "取药"))
        assertEquals(paper, findPapers(listOf(paper), LibraryFilter("取药", Source.TASK), extras).single().paper)
        assertTrue(findPapers(listOf(paper), LibraryFilter("取药", Source.FILE), extras).isEmpty())
    }

    @Test fun twoUniqueCharactersIdentifyABookButAmbiguousNamesDoNot() {
        val paper = Paper(text = "林远慢慢地走进了白塔。")
        val a = Paper(book = "潮汐", title = "林远", tags = listOf("人物"))
        val b = Paper(book = "潮汐", title = "白塔", tags = listOf("地点"))
        val c = Paper(book = "另一部书", title = "林远", tags = listOf("人物"))
        assertEquals("潮汐", inferBook(paper, listOf(a, b)))
        assertNull(inferBook(paper, listOf(a, b, c)))
        assertNull(inferBook(paper.copy(learning = false), listOf(a, b)))
    }

    @Test fun futureEventsAndParallelBranchesNeverJoinThePrompt() {
        val a = Paper(book = "书", chapter = 1, text = "第一章公开信息")
        val b = Paper(book = "书", chapter = 2, text = "原稿秘密")
        val fork = Paper(book = "书", chapter = 2, branch = "B", parentId = b.id, text = "路口")
        val future = Paper(book = "书", chapter = 3, branch = "B", text = "未来秘密")
        val personal = Paper(book = "书", chapter = 1, text = "私人秘密", learning = false)
        val context = writingContext(fork, listOf(a, b, fork, future, personal), 1024)
        assertTrue("公开信息" in context)
        assertFalse("秘密" in context)
        assertEquals("", writingContext(fork.copy(learning = false), listOf(a, fork), 1024))
        assertTrue(writingContext(fork, listOf(a, fork), 20).length <= 20)
    }

    @Test fun authenticatedArchiveRoundTripsRandomDataAndRejectsTruncation() {
        val paths = mapOf("library/paper/a" to "日记".repeat(30_000).toByteArray(),
            "files/a/b/raw" to Random(1).nextBytes(140_000), "files/a/b/index" to byteArrayOf())
        val output = ByteArrayOutputStream()
        val secret = "test passphrase".toCharArray()
        packArchive(output, secret, paths.keys.toList()) { ByteArrayInputStream(paths.getValue(it)) }
        val blob = output.toByteArray()
        val result = mutableMapOf<String, ByteArray>()
        unpackArchive(blob.inputStream(), secret) { name, stream -> result[name] = stream.readBytes() }
        assertEquals(paths.keys, result.keys)
        paths.forEach { (key, data) -> assertArrayEquals(data, result.getValue(key)) }
        assertThrows(Exception::class.java) {
            unpackArchive(blob.copyOf(blob.size - 1).inputStream(), secret) { _, stream -> stream.readBytes() }
        }
        assertThrows(Exception::class.java) {
            unpackArchive(blob.inputStream(), "other password".toCharArray()) { _, _ -> error("Not authenticated") }
        }
    }

    @Test fun legacyImportUsesStableIdsAndIgnoresNonDialogueData() {
        val json = """{"conversations":[{"id":"c","title":"旧稿"}],"messages":[
          {"conversationId":"c","type":"assistant","content":"答","sortIndex":1},
          {"conversationId":"c","type":"user","content":"问","sortIndex":0},
          {"conversationId":"c","type":"tool","content":"忽略这个","sortIndex":2}
        ]}"""
        val paper = legacyPapers(json).single()
        assertEquals(paper.id, legacyPapers(json).single().id)
        assertEquals("问", paper.text)
        assertEquals("问", paper.replies.single().question)
        assertEquals("答", paper.replies.single().text)
        assertFalse(paper.learning)
    }

    @Test fun naturalRecallRespectsTimeAndNeverOffersPrivateEdits() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = LocalDate.of(2027, 1, 1)
        val december = Instant.parse("2026-12-20T04:00:00Z").toEpochMilli()
        val paper = Paper(text = "人很难真正理解另一个人", createdAt = december, updatedAt = december)
        val other = paper.copy(id = "other", createdAt = 0L, updatedAt = 0L)
        val matches = recallMatches("帮我找到上个月我写过的关于理解的那段话", listOf(
            other, paper, paper.copy(id = "own", privateEdits = true), paper.copy(id = "off", learning = false),
        ), zone, now)
        assertEquals(listOf(paper), matches.map { it.paper })
        assertEquals(LocalDate.of(2026, 12, 29), recallQuery("三天前的笔记", now)?.start)
        assertEquals(LocalDate.of(2026, 12, 1), recallQuery("上月关于孤独的笔记", now)?.start)
        assertEquals(17, recallQuery("《潮汐》第十七章", now)?.chapter)
        assertNull(recallQuery("二月三十日", now))
    }

    @Test fun viewpointOnlyIncludesKnowledgeExplicitlyAvailableToTheSpeaker() {
        val paper = Paper(book = "书", chapter = 4, text = "林远回来时…")
        val character = Paper(book = "书", chapter = 1, title = "林远", tags = listOf("人物"), text = "作者笔记")
        val clue = character.copy(id = "clue", title = "线索", tags = listOf("设定", "知情：陈曦、林远"), text = "他在昨夜看见了火光")
        val other = clue.copy(id = "other", tags = listOf("设定", "知情：陈曦"), text = "其他角色的秘密")
        val hidden = clue.copy(id = "hid", text = "不能外传", privateEdits = true)
        val context = writingContext(paper, listOf(character, clue, other, hidden), 2000, "以林远的口吻回答")
        assertTrue("火光" in context)
        assertFalse("作者笔记" in context)
        assertFalse("秘密" in context)
        assertFalse("不能外传" in context)
    }
}

package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class PaperTransactionsTest {
    @Test fun stableParagraphIdentityWithMultilinePrefix() {
        val source = Paper(text = "一\n二\n三").indexed()
        val after = source.insert(2, 2, "标题\n新行\n")
        assertEquals(source.blocks.map { it.id }, listOf(after.blocks[0].id, after.blocks[3].id, after.blocks[4].id))
        assertEquals("一\n标题\n新行\n二\n三", after.text)
    }

    @Test fun randomEditProjectionAlwaysMatchesPlainText() {
        val rng = Random(7143)
        var paper = Paper()
        var plain = ""
        repeat(2500) {
            val from = rng.nextInt(plain.length + 1)
            val end = rng.nextInt(from, plain.length + 1)
            val add = listOf("# 秋", "", "\n", "雨，", "\n一\n二\n", "- 1", "\n\n").random(rng)
            paper = paper.insert(from, end, add)
            plain = plain.replaceRange(from, end, add)
            assertEquals(plain, paper.text)
            assertEquals(plain, paper.blocks.joinToString("\n") { plain.substring(it.start, it.end) })
            assertEquals(paper.blocks.size, paper.blocks.distinctBy { it.id }.size)
            assertEquals(from + add.length, paper.selection)
        }
    }

    @Test fun learningProvenanceSplitsAroundUserChanges() {
        val original = Paper(text = "我").insert(1, 1, "123456", "model")
        val after = original.insert(3, 5, "我写的")
        assertEquals(listOf(Origin(1, 3, "model"), Origin(6, 8, "model")), after.origins)
        assertEquals("我12我写的56", after.text)
        assertTrue(after.insert(0, 8, "").origins.isEmpty())
    }

    @Test fun concurrentStreamsDoNotResurrectRemovedOrCancelledRows() {
        val paper = Paper(text = "一\n二").indexed()
        val a = Reply(anchor = 1, id = "a", question = "一", blockId = paper.blocks[0].id, streaming = true)
        val b = Reply(anchor = 3, id = "b", question = "二", blockId = paper.blocks[1].id, streaming = true)
        val stream = paper.copy(replies = listOf(a, b)).receive(paper.id, "b", 3) { it.copy(text = "晚") }
        assertSame(stream, stream.receive(paper.id, "b", 2) { error("late") })
        val after = stream.insert(0, 2, "")
        assertTrue(after.replies.first().stale)
        assertSame(after, after.receive(paper.id, "a", 5) { error("removed") })
        assertSame(after, after.receive("different", "b", 4) { error("foreign") })
        val done = after.receive(paper.id, "b", 4) { it.copy(text = "结束", streaming = false) }
        assertSame(done, done.receive(paper.id, "b", 5) { error("ended") })
        assertEquals("二", done.text)
        assertEquals(1, done.replies.last().anchor)
    }

    @Test fun changingSelectionNeverAuthorizesAnOutdatedReplacement() {
        val answer = Reply(question = "选区", anchor = 4, start = 2, end = 4)
        val paper = Paper(text = "🌱选区", replies = listOf(answer))
        val shifted = paper.insert(0, 0, "字")
        assertEquals(3, shifted.replies.single().start)
        assertFalse(shifted.replies.single().stale)
        assertTrue(shifted.insert(4, 5, "词").replies.single().stale)
    }

    @Test fun cardsAreClosedBoundedAndVersioned() {
        val body = "总结\n```mean\n{\"v\":1,\"kind\":\"chart\",\"title\":\"量\",\"rows\":[[\"周一\",\"9\"]]}\n```\n说明"
        assertEquals("总结\n\n量\n周一 · 9\n\n说明", presentAnswer(body).readable)
        assertNull(presentAnswer(body.replace("chart", "shell")).card)
        assertNull(presentAnswer(body.replace("1,", "2,")).card)
        assertNull(presentAnswer(body.replace("周一", "x".repeat(4096))).card)
        assertEquals("总结\n", presentAnswer(body.substringBeforeLast("```"), true).intro)
        assertEquals("```mean\n?", presentAnswer("```mean\n?").readable)
    }

    @Test fun defaultsDoNotGrantUnattendedNetworkAccess() {
        assertFalse(PaperOptions().automaticSend)
        assertFalse(PaperOptions().notificationAsked)
        assertFalse(PaperOptions().autoBook)
        assertEquals("提问？", currentLine(Paper(text = "头\n提问？尾", selection = 5)))
    }
}

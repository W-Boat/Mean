package io.github.mangi.eta.mean.mind

import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Paper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun page(text: String, id: String = "p1", book: String = "") = Paper(id = id, text = text, selection = text.length, book = book)
internal val today = localDay(1_765_000_000_000L)
internal val available = MindState(ready = true).today(today)

class MindLanguageTest {
    @Test fun `longest suffix is consumed at UTF16 coordinates`() {
        val prefix = "👨‍👩‍👧‍👧 昨天的我是什么样？"
        mapOf("@" to MindIntent.DISCUSS, "@@" to MindIntent.MIRROR, "@!" to MindIntent.CHALLENGE,
            "@+" to MindIntent.CONTINUE, "@?" to MindIntent.RESEARCH, "@/" to MindIntent.EXECUTE,
            "@~" to MindIntent.COMPANION, "＠？" to MindIntent.RESEARCH).forEach { (suffix, expected) ->
            val text = prefix + suffix
            val wake = requireNotNull(wakeAt(text, text.length))
            assertEquals(expected, wake.intent)
            assertEquals(prefix, text.removeRange(wake.start, wake.end))
        }
    }

    @Test fun `literal at signs quotes and fenced blocks are untouched`() {
        listOf("foo@", "http://example.com/@", "https://x.co/a?@", "\\@", "  > 引文 @", "`code @",
            "```kotlin\n@", "~~~\nnormal\n@", "“你会吗？@", "    @", "\t@", "《日记》@",
            "```\n" + "一行\n".repeat(4000) + "@", "这里的@", "@t").forEach {
            assertNull(it, wakeAt(it, it.length))
        }
        assertNull(wakeAt("@example", 1))
        assertNull(wakeAt("@", -1))
        assertNull(wakeAt("@", 2))
        val closed = "```\nx\n```\n@"
        assertEquals("@", wakeAt(closed, closed.length)?.symbol)
        assertEquals("@!", wakeAt("◇!", 2, "◇")?.symbol)
        assertNull(wakeAt("#!", 2, "#"))
        assertNull(wakeAt("※", 1))
    }

    @Test fun `feedback only maps exact tokens`() {
        assertEquals(MindFeedback.SAMPLE, feedbackSymbol("+++"))
        assertEquals(MindFeedback.DISLIKE, feedbackSymbol("--"))
        assertEquals(MindFeedback.DELETE, feedbackSymbol("---"))
        assertEquals(MindFeedback.VERIFY, feedbackSymbol("！！"))
        assertNull(feedbackSymbol("---文字"))
        assertNull(feedbackSymbol("+"))
    }

    @Test fun `rhetorical questions quotes protected ranges and ongoing edits stay quiet`() {
        listOf("“你真的要离开吗？”她问道。", "难道不是吗？", "怎么可能？", "他问：你是谁？", "这里是我的记录。", "# 问题？", "```\n为什么？")
            .forEach { assertEquals(it, MindAction.SILENT, inferMind(available, page(it), 15_000).action) }
        val doc = page("为什么月亮显得更大？")
        assertEquals(MindAction.SILENT, inferMind(available, doc.copy(origins = listOf(Origin(0, 2, "paste"))), 15000).action)
        assertEquals(MindAction.SILENT, inferMind(available, doc.copy(text = doc.text + "   他问。"), 15000).action)
        assertEquals(MindAction.SILENT, inferMind(available, doc, 2999).action)
        val first = inferMind(available, doc, 3000)
        assertEquals(MindAction.ANSWER, first.action)
        assertFalse(first.explicit)
        assertEquals(MindAction.SILENT, inferMind(available, doc, 8000, shownStamp = first.stamp).action)
        assertEquals(MindAction.CURSOR, inferMind(available, doc.copy(book = "白塔"), 3000).action)
        assertEquals(MindIntent.FILE, inferMind(available, doc, 3000, hasFiles = true).intent)
    }

    @Test fun `natural language actions require a real direct command`() {
        val cases = mapOf(
            "明天早上八点提醒我去拿快递。" to MindIntent.SCHEDULE,
            "每隔一天检查一下这个项目，有重要更新时通知我。" to MindIntent.SCHEDULE,
            "如果我连续三天没有继续写小说，就提醒我一下。" to MindIntent.SCHEDULE,
            "帮我新建下一章，给我三个开头。" to MindIntent.CHAPTER,
            "请记住我喜欢青色。" to MindIntent.REMEMBER,
            "忘记我喜欢青色。" to MindIntent.FORGET,
            "你对我的写作习惯有什么理解？" to MindIntent.RECALL,
            "帮我查一下这种说法的出处" to MindIntent.RESEARCH,
            "帮我打开日历" to MindIntent.EXECUTE,
        )
        for ((text, intent) in cases) {
            val doc = page(text)
            assertEquals(MindAction.SILENT, inferMind(available, doc, 400).action)
            val prose = inferMind(available, doc, 90_000)
            assertFalse(text, prose.explicit)
            assertEquals(text, MindAction.SILENT, prose.action)
            assertTrue(text, prose.prompt.isBlank())
            assertNull(text, prose.sample)
            val selection = inferMind(available, doc, symbol = "@", instruction = text, manual = true, submitted = true)
            assertFalse(text, selection.intent in guardedIntents)
            val decision = inferMind(available, doc, symbol = "@", instruction = text, manual = true, submitted = true, allowCommands = true)
            assertTrue(text, decision.explicit)
            assertEquals(text, intent, decision.intent)
            assertEquals(text, MindAction.ANSWER, decision.action)
            assertFalse(decision.sample?.timingEligible == true)
        }
        listOf("今天小明提醒我明天要上课。", "明天别提醒我。", "他说：明早提醒我去散步。", "明天不要提醒我。", "我想象你明天提醒我。", "忘记了昨天。", "新建下一章是什么意思？")
            .forEach { assertFalse(it, inferMind(available, page(it), 1000).explicit) }
    }

    @Test fun `conservative timing and explicit escape hatch`() {
        val s = available.copy(presence = Presence.PARTNER)
        val doc = page("他仍然站在窗前，因为")
        assertEquals(MindAction.SILENT, inferMind(s, doc, 3000).action)
        assertEquals(MindAction.CURSOR, inferMind(s, doc, 8000).action)
        assertEquals(MindAction.SUGGEST, inferMind(s, doc, 15000).action)
        assertEquals(MindAction.SILENT, inferMind(s.copy(muted = setOf(Scene.OPEN)), doc, 15000).action)
        val passive = s.copy(presence = Presence.MANUAL)
        assertEquals(MindAction.SILENT, inferMind(passive, page("今天星期几？"), 15000).action)
        assertEquals(MindAction.CURSOR, inferMind(passive, doc, symbol = "@!").action)
        assertEquals(MindAction.ANSWER, inferMind(passive, doc, symbol = "@!", instruction = "试试看").action)
        assertEquals(MindAction.CURSOR, inferMind(passive, page(""), symbol = "@").action)
    }
}

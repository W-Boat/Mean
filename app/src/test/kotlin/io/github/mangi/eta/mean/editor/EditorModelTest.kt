package io.github.mangi.eta.mean.editor

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorModelTest {
    @Test fun arbitraryUtf16ChangesCanBeReplayedAndReversed() {
        val random = Random(983212)
        val alphabet = listOf("字", "羽", "🫧", "🙂", "👩🏽‍🦱", "@", "\n", "", "*", "a\u0301")
        fun sample() = buildString { repeat(random.nextInt(20)) { append(alphabet.random(random)) } }
        repeat(1000) {
            val prefix = sample()
            val suffix = sample()
            val old = prefix + sample() + suffix
            val new = prefix + sample() + suffix
            val delta = Splice.between(old, new, Caret(old.length), Caret(new.length), prefix.length)
            assertEquals(new, delta.applyTo(old))
            assertEquals(old, delta.inverse().applyTo(new))
            assertFalse(delta.inserted.firstOrNull()?.isLowSurrogate() == true)
            assertFalse(delta.removed.lastOrNull()?.isHighSurrogate() == true)
        }
    }

    @Test fun actualImeOffsetWinsWhenLettersAreIdentical() {
        val delta = Splice.between("哈哈哈", "哈哈", Caret(1), Caret(0), 0)
        assertEquals(0, delta.start)
        assertEquals("哈", delta.removed)
        assertEquals(0, Splice.between("📁", "📂", Caret(2), Caret(2)).start)
    }

    @Test fun historyTracksOffsetsAndDropsAbandonedFuture() {
        val log = EditHistory(maxOperations = 2)
        log.record(Splice(0, "", "a", Caret(0), Caret(1)))
        log.record(Splice(1, "", "b", Caret(1), Caret(2)))
        log.record(Splice(2, "", "c", Caret(2), Caret(3)))
        assertEquals("ab", log.take(false, "abc")!!.applyTo("abc"))
        assertEquals("a", log.take(false, "ab")!!.applyTo("ab"))
        assertNull(log.take(false, "a"))
        assertEquals("ab", log.take(true, "a")!!.applyTo("a"))
        log.record(Splice(2, "", "!", Caret(2), Caret(3)))
        assertNull(log.take(true, "ab!"))
        assertNull(log.take(false, "unrelated"))
    }

    private fun complete(text: String, at: Int = text.length, style: PaperStyle = PaperStyle()) =
        WritingRules.completion(text, at, text[at - 1], style)?.applyTo(text) ?: text

    @Test fun autoPairsNeverDuplicateTheClosingMark() {
        assertEquals("故事《》", complete("故事《"))
        assertEquals("「你好」", complete("「你好」」", 4))
        assertEquals("（", complete("（", style = PaperStyle(autoPairs = false)))
        assertEquals("（甲", complete("（甲", 1))
        assertTrue(WritingRules.pairedAt("故事《》", 3))
        assertFalse(WritingRules.pairedAt("故事《》", 4))
    }

    @Test fun listContinuationIsContextualAndAnEmptyBulletExits() {
        assertEquals("- [x] 好了\n- [ ] ", complete("- [x] 好了\n"))
        assertEquals("9. 好了\n10. ", complete("9. 好了\n"))
        assertEquals("   + 深处\n   + ", complete("   + 深处\n"))
        assertEquals("上一行\n", complete("上一行\n- [ ] \n"))
        assertEquals("- 条目\n", complete("- 条目\n", style = PaperStyle(markdown = false)))
        assertEquals("原文\n", complete("原文\n"))
    }

    @Test fun fencedCodeAndNativeLinePositions() {
        val source = "开始\n```kt\ntrue\n```\n结尾"
        assertTrue(WritingRules.insideFence(source, source.indexOf("true")))
        assertFalse(WritingRules.insideFence(source, source.lastIndex))
        assertEquals(3, source.lineBegin(4))
        assertEquals(2, source.lineLimit(0))
        assertEquals("``````", complete("```"))
        assertEquals("```kt\n\n```", complete("```kt\n```", 6))
        assertEquals("```md\n- example\n", complete("```md\n- example\n"))
    }

    @Test fun moveKeepsSelectionOnTheSameSentence() {
        val source = "one\n二\nthree"
        val move = WritingRules.moveLine(source, Caret(4, 5), true)!!
        val new = move.applyTo(source)
        assertEquals("二\none\nthree", new)
        assertEquals("二", new.substring(move.to.left, move.to.right))
        assertEquals(source, WritingRules.moveLine(new, move.to, false)!!.applyTo(new))
        assertNull(WritingRules.moveLine(new, move.to, true))
    }
}

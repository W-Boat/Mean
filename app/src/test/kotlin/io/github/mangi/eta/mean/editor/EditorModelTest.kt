package io.github.mangi.eta.mean.editor

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorModelTest {
    @Test fun exactNativeSplicesAndMultiWriteFallbackReplayAtBookScale() {
        for (size in listOf(100_000, 300_000)) {
            val old = "字".repeat(size)
            for (start in listOf(0, size / 2, size - 1)) {
                val copy = old.replaceRange(start, start, "字")
                val op = Splice.nativeChange(old, copy, Caret(start), Caret(start + 1), start, 0, 1)
                assertEquals(start, op.start)
                assertEquals(copy, op.applyTo(old))
                assertEquals(old, op.inverse().applyTo(copy))
            }
            val multi = old.replaceRange(2, 4, "月").replaceRange(size - 3, size - 2, "窗")
            val fallback = Splice.nativeChange(old, multi, Caret(2), Caret(size - 1), 2, -1, 1)
            assertEquals(multi, fallback.applyTo(old))
            assertEquals(old, fallback.inverse().applyTo(multi))
        }
        val cluster = Splice.nativeChange("📁", "📂", Caret(2), Caret(2), 1, 1, 1)
        assertEquals(0, cluster.start)
        assertEquals("📂", cluster.inserted)
    }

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

    @Test fun markdownPairsRespectAllThreeSwitchesAndSelectionOnlyCharacters() {
        val style = PaperStyle()
        for (mark in "*_`$") {
            assertEquals("$mark$mark", complete("$mark"))
            assertTrue(WritingRules.pairedAt("$mark$mark", 1))
            for (off in listOf(style.copy(autoPairs = false), style.copy(markdown = false), style.copy(markdownPairs = false))) {
                assertEquals("$mark", complete("$mark", style = off))
                assertFalse(WritingRules.pairedAt("$mark$mark", 1, off))
                assertNull(WritingRules.wrapSelection("选", Caret(0, 1), mark, off))
            }
        }
        assertEquals("（）", complete("（", style = style.copy(markdownPairs = false)))
        val text = "前文🪶后"
        for (mark in "~=^") {
            assertEquals("$mark", complete("$mark"))
            val wrap = requireNotNull(WritingRules.wrapSelection(text, Caret(4, 1), mark, style))
            assertEquals("前${mark}文🪶${mark}后", wrap.applyTo(text))
            assertEquals(Caret(5, 2), wrap.to)
            assertEquals(text, wrap.inverse().applyTo(wrap.applyTo(text)))
        }
    }

    @Test fun pairingHonorsEscapesContractionsCodeAndExistingText() {
        for (literal in listOf("\\*", "\\'", "\\（", "don'", "snake_", "`a*", "```kt\nx_", "```\n[")) {
            assertEquals(literal, complete(literal))
        }
        assertEquals("\\\\**", complete("\\\\*"))
        assertEquals("''", complete("'"))
        assertEquals("`x` **", complete("`x` *"))
        assertEquals("*词", complete("*词", 1))
        assertEquals("****", complete("***", 2))
        assertEquals("**词**", complete("**词***", 5))
        assertFalse(WritingRules.pairedAt("\\()", 2))
        assertNull(WritingRules.wrapSelection("`code`", Caret(1, 5), '*', PaperStyle()))
    }

    @Test fun authorCaretRetargetsAfterRestAndSettlesWithinOneShortStep() {
        val light = CursorLight()
        assertFalse(light.follow(0f, 25f, 20f, 100))
        assertTrue(light.follow(20f, 25f, 20f, 4500))
        val first = light.x
        assertTrue(first in 0f..19f)
        assertTrue(light.follow(40f, 25f, 20f, 4516))
        assertTrue(light.x in first..40f)
        assertFalse(light.follow(40f, 25f, 20f, 4612))
        assertEquals(40f, light.x, 0f)
        assertFalse(light.follow(0f, 52f, 20f, 4628))
        assertEquals(0f, light.x, 0f)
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

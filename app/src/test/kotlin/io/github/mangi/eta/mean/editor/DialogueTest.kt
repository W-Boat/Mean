package io.github.mangi.eta.mean.editor

import org.junit.Assert.*
import org.junit.Test

class DialogueTest {
    private fun enter(marked: String, style: PaperStyle = PaperStyle()): String {
        val at = marked.indexOf('|') + 1
        val text = marked.replace('|', '\n')
        val edit = WritingRules.completion(text, at, '\n', style)
        val result = edit?.applyTo(text) ?: text
        val cursor = edit?.to?.end ?: at
        return result.substring(0, cursor) + "|" + result.substring(cursor)
    }

    @Test fun dialogueClosesBeforeLineBreak() {
        assertEquals("他说：“你好。”\n|", enter("他说：“你好。|”"))
        assertEquals("  「他说『走吧』」\n  |", enter("  「他说『走吧|』」"))
        assertEquals("“好”\n|后来", enter("“好|”后来"))
    }

    @Test fun emptyUnmatchedLiteralAndCodeStayLiteral() {
        assertEquals("“\n|”", enter("“|”"))
        assertEquals("原文\n|”", enter("原文|”"))
        assertEquals("```\n“字\n|”", enter("```\n“字|”"))
        assertEquals("“字\n|”", enter("“字|”", PaperStyle(dialogueEnter = false)))
        for (pair in listOf("()", "[]", "{}", "（）", "【】", "“”", "‘’", "〈〉", "《》", "「」", "『』", "\"\"", "〔〕", "〖〗", "［］")) {
            assertTrue(WritingRules.pairedAt(pair, 1))
        }
    }
}

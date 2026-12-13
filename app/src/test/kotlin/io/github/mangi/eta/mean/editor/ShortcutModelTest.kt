package io.github.mangi.eta.mean.editor

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutModelTest {
    @Test fun pairedKeysPreserveSelectionDirectionAndTemplatePlacesCaretBetweenParts() {
        val pair = Shortcut(label = "引用", left = "「", right = "」", pair = true)
        val op = pair.insertion("甲乙丙", Caret(3, 1))
        assertEquals("甲「乙丙」", op.applyTo("甲乙丙"))
        assertEquals(Caret(4, 2), op.to)
        assertEquals("甲乙丙", op.inverse().applyTo("甲「乙丙」"))
        val snippet = Shortcut(label = "章", left = "第", right = "章\n")
        val insert = snippet.insertion("旧标题", Caret(0, 3))
        assertEquals("第章\n", insert.applyTo("旧标题"))
        assertEquals(Caret(1), insert.to)
        assertFalse(pair.copy(right = "").valid)
        assertFalse(snippet.copy(left = "甲".repeat(2049)).valid)
    }

    @Test fun rankingUsesOnlyKnownToolsAndContextAndDoesNotMovePinnedItems() {
        // Simulate the saved pre-redesign order. New defaults must never reorder a user's own list.
        val original = listOf(Tool.UNDO, Tool.REDO, Tool.IMAGE, Tool.LINK, Tool.WAKE).map { Shortcut(it) }
        val upgraded = ShortcutConfig(pinned = original).currentLayout()
        assertEquals(ShortcutConfig.defaults, upgraded.pinned)
        assertEquals(original, upgraded.copy(pinned = original).currentLayout().pinned)
        val initial = ShortcutConfig(pinned = original + Shortcut(Tool.HEADING))
        assertEquals(initial.pinned, initial.currentLayout().pinned)
        assertEquals(Tool.IMAGE, initial.pinned[2].tool)
        assertEquals(Tool.LINK, initial.pinned[3].tool)
        var config = initial.move(2, -1)
        assertEquals(Tool.IMAGE, config.pinned[1].tool)
        repeat(2) { config = config.record(Tool.COMMA, WritingContext.TEXT, false) }
        assertTrue(config.suggestions(WritingContext.TEXT, false).isEmpty())
        repeat(3) { config = config.record(Tool.COMMA, WritingContext.TEXT, false) }
        repeat(3) { config = config.record(Tool.EXCLAIM, WritingContext.DIALOGUE, false) }
        repeat(6) { config = config.record(Tool.HEADING, WritingContext.START, false) }
        assertEquals(listOf(Tool.EXCLAIM, Tool.COMMA), config.suggestions(WritingContext.DIALOGUE, false))
        assertEquals(listOf(Tool.COMMA, Tool.EXCLAIM), config.suggestions(WritingContext.TEXT, false))
        assertEquals(initial.pinned, config.move(1, 1).pinned)
        assertTrue(config.copy(counts = emptyMap()).suggestions(WritingContext.DIALOGUE, false).isEmpty())
        assertEquals(config, Json.decodeFromString<ShortcutConfig>(Json.encodeToString(config)))
    }

    @Test fun everyKeyboardWidthReservesTheLastWholeSlotForMore() {
        assertEquals(listOf(Tool.IMAGE, Tool.UNDO, Tool.COMMA, Tool.PERIOD, Tool.QUOTE, Tool.REDO),
            ShortcutConfig.defaults.map { it.tool })
        assertEquals(listOf("询问", "润色", "改写", "翻译"), selectionActions.take(4))
        val labels = listOf(0, 0, 30, 30, 44, 0)
        assertEquals(6, visibleKeyCount(390, 48, labels))
        assertEquals(5, visibleKeyCount(320, 48, labels))
        assertEquals(4, visibleKeyCount(320, 48, List(4) { 59 }))
        assertEquals(1, visibleKeyCount(320, 48, listOf(48, 185, 24)))
        assertEquals(0, visibleKeyCount(280, 48, listOf(Int.MAX_VALUE)))
        for (w in 48..850) {
            val n = visibleKeyCount(w, 48, labels)
            val slot = w / (n + 1)
            assertTrue(slot >= 48)
            assertTrue(labels.take(n).all { it <= slot })
        }
    }

    @Test fun navigationIsOptInAndPersistsInChosenOrderWithoutTraining() {
        val routes = listOf(Tool.CHAT, Tool.WRITE, Tool.TASKS).map { Shortcut(it) }
        val config = ShortcutConfig()
        assertTrue(routes.none { it in config.pinned })
        assertTrue(routes.none { it.tool?.learnable == true })
        val pinned = config.copy(pinned = config.pinned + routes).move(config.pinned.size, 1)
        val loaded = Json.decodeFromString<ShortcutConfig>(Json.encodeToString(pinned))
        assertEquals(listOf(Tool.WRITE, Tool.CHAT, Tool.TASKS), loaded.pinned.takeLast(3).map { it.tool })
    }

    @Test fun privateAndOptedOutTypingCannotFeedRecommendations() {
        val config = ShortcutConfig()
        assertEquals(config, config.record(Tool.DOUBLE, WritingContext.TEXT, true))
        val off = config.copy(recommend = false)
        assertEquals(off, off.record(Tool.COMMA, WritingContext.TEXT, false))
        for (tool in listOf(Tool.AT, Tool.WAKE, Tool.IMAGE, Tool.LINK, Tool.UNDO, Tool.REDO)) {
            assertEquals(config, config.record(tool, WritingContext.START, false))
        }
        val text = "个人未公开的叙述：“你好"
        val context = WritingContext.at(text, Caret(text.length))
        assertEquals(WritingContext.DIALOGUE, context)
        val used = config.record(Tool.PERIOD, context, false)
        assertEquals(mapOf("DIALOGUE.PERIOD" to 1), used.counts)
        assertNull(Tool.typed("你好"))
        assertNull(Tool.typed("@"))
        assertEquals(Tool.DOUBLE, Tool.typed("“”"))
        assertEquals(WritingContext.START, WritingContext.at("标题\n", Caret(3)))
        assertEquals(WritingContext.MARKUP, WritingContext.at("# 标题", Caret(4)))
        assertEquals(WritingContext.SELECTION, WritingContext.at("正文", Caret(0, 2)))
    }
}

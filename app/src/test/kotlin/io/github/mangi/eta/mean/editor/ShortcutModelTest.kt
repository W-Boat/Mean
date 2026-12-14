package io.github.mangi.eta.mean.editor

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutModelTest {
    @Test fun catalogCoversEveryOperationOnceAndNeverLearnsNavigation() {
        val groups = frequentKeys + symbolKeys + layoutKeys
        assertEquals(Tool.entries.toSet(), groups.toSet())
        assertEquals(Tool.entries.size, groups.size)
        assertEquals(27, layoutKeys.size)
        assertEquals(30, symbolKeys.size)
        assertTrue(frequentKeys.none { it.learnable })
        assertEquals("␣", Shortcut(Tool.SPACE).keyLabel)
        assertEquals("代码块", Shortcut(Tool.CODE).keyLabel)
        assertTrue(Tool.ATTACHMENTS in frequentKeys && Tool.LIBRARY in frequentKeys && Tool.VOICE in frequentKeys)
    }

    @Test fun onlyEligiblePinsFromFirstTwoAndLastSlotsStayOutsideTheRail() {
        val custom = Shortcut(label = "，", left = "， ")
        val config = ShortcutConfig(pinned = listOf(custom, Shortcut(Tool.REDO), Shortcut(Tool.UNDO), Shortcut(Tool.IMAGE)))
        val strip = shortcutStrip(config, listOf(Tool.COMMA, Tool.VOICE, Tool.DOUBLE, Tool.DOUBLE), 7)
        assertEquals(1, strip.leading.single().pinnedIndex)
        assertEquals(3, strip.trailing.single().pinnedIndex)
        assertEquals(listOf(0, 2), strip.scrolling.mapNotNull { it.pinnedIndex })
        assertEquals(1, strip.scrolling.count { it.key.symbol == "，" })
        assertEquals(Tool.DOUBLE, strip.scrolling.single { it.recommended }.key.tool)
        assertTrue(strip.scrolling.none { it.key.tool == Tool.VOICE })
        val single = shortcutStrip(ShortcutConfig(pinned = listOf(Shortcut(Tool.UNDO))), emptyList(), 6)
        assertTrue(single.trailing.isEmpty())
    }

    @Test fun reorderingUnpinningAndRestoringDefaultsKeepTemplatesButNeverTrainOnThem() {
        val template = Shortcut(label = "章", left = "第", right = "章\n")
        val saved = ShortcutConfig().pin(template).move(6, -6)
        val removed = saved.unpin(0)
        assertEquals(listOf(template), removed.templates)
        assertEquals(removed, removed.pin(template.copy(right = "节")))
        assertEquals(listOf(template), removed.pin(template).catalog)
        assertTrue(removed.pin(template).templates.isEmpty())
        assertEquals(removed, saved.resetPins())
        assertEquals(removed, Json.decodeFromString<ShortcutConfig>(Json.encodeToString(removed)))
        assertTrue(removed.counts.isEmpty() && removed.recent.isEmpty())
        val full = (0 until ShortcutConfig.LIMIT).fold(ShortcutConfig(pinned = emptyList())) { state, i ->
            state.pin(Shortcut(label = "片段$i", left = "$i"))
        }
        assertEquals(full, full.pin(Shortcut(Tool.UNDO)))
        val reset = full.resetPins()
        assertEquals(full.pinned, reset.catalog)
        assertEquals(reset, reset.pin(template))
        assertEquals(full.pinned.last(), reset.pin(full.pinned.last()).pinned.last())
    }

    @Test fun dropsCanCrossRowsAndNeverDeleteAnOutOfBoundsKey() {
        val current = ShortcutConfig()
        fun to(x: Float, y: Float) = shortcutDropIndex(x, y, 300f, 104f, 5, current.pinned.size)
        assertEquals(0, to(0f, 1f))
        assertEquals(3, to(190f, 8f))
        assertEquals(5, to(298f, 97f))
        assertNull(to(-1f, 33f))
        assertNull(to(300f, 23f))
        assertNull(to(250f, 104f))
        val moved = current.move(0, requireNotNull(to(1f, 100f)))
        assertEquals(current.pinned.first(), moved.pinned.last())
        assertEquals(current.pinned.toSet(), moved.pinned.toSet())
        assertEquals(current, moved.move(5, -5))
    }

    @Test fun recentToolsBreakFrequencyTiesAndNeverCollectPrivateCommandsOrDrafts() {
        var state = ShortcutConfig()
        repeat(16) { state = state.record(Tool.EXCLAIM, WritingContext.TEXT, false) }
        repeat(16) { state = state.record(Tool.QUESTION, WritingContext.TEXT, false) }
        assertEquals(List(16) { "TEXT.QUESTION" }, state.recent)
        assertEquals(Tool.QUESTION, state.suggestions(WritingContext.TEXT, false).first())
        assertEquals(state, state.record(Tool.DOUBLE, WritingContext.SELECTION, true))
        assertEquals(state, state.record(Tool.WAKE, WritingContext.SELECTION, false))
        assertTrue(state.suggestions(WritingContext.TEXT, true).isEmpty())
        assertEquals(ShortcutConfig.defaults, state.pinned)
        val old = Json.decodeFromString<ShortcutConfig>("{\"layoutVersion\":1}")
        assertTrue(old.recent.isEmpty())
    }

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

    @Test fun editorAndPreviewKeepAllPinnedKeysOnOneAxisAtEveryWidth() {
        val custom = Shortcut(label = "第二章时间标记", left = "第二章")
        val defaults = ShortcutConfig()
        val narrow = shortcutStrip(defaults, emptyList(), 7)
        assertEquals(listOf(Tool.IMAGE, Tool.UNDO), narrow.leading.map { it.key.tool })
        assertEquals(listOf(Tool.COMMA, Tool.PERIOD, Tool.QUOTE), narrow.scrolling.take(3).map { it.key.tool })
        assertEquals(Tool.REDO, narrow.trailing.single().key.tool)
        val config = defaults.copy(pinned = defaults.pinned + custom).move(6, -4)
        for (slots in 2..14) {
            val row = shortcutStrip(config, listOf(Tool.QUOTE, Tool.BOOK, Tool.BOOK, Tool.QUESTION), slots)
            val all = row.leading + row.scrolling + row.trailing
            assertEquals(config.pinned, all.filter { it.pinnedIndex != null }.map { it.key })
            assertEquals(config.pinned.indices.toList(), all.mapNotNull { it.pinnedIndex })
            assertEquals(listOf(Tool.BOOK, Tool.QUESTION), all.filter { it.recommended }.map { it.key.tool })
            assertEquals(1, all.count { it.key == custom })
            assertTrue(punctuationKeys.all { tool -> all.count { it.key.tool == tool } == 1 })
        }
    }

    @Test fun formatTemplatesAreLiteralUndoableAndPreserveBackwardSelection() {
        val before = "甲\n天气晴朗"
        val at = Caret(6, 3)
        for (tool in listOf(Tool.INLINE_CODE, Tool.STRIKE, Tool.UNDERLINE, Tool.CENTER, Tool.COLOR, Tool.BLOCK_MATH)) {
            val edit = Shortcut(tool).insertion(before, at)
            assertEquals("甲\n天" + tool.before + "气晴朗" + tool.after, edit.applyTo(before))
            assertEquals(Caret(at.start + tool.before.length, at.end + tool.before.length), edit.to)
            assertEquals(before, edit.inverse().applyTo(edit.applyTo(before)))
        }
        for (tool in Tool.entries.filter { it.linePrefix }) {
            val edit = Shortcut(tool).insertion(before, at)
            assertEquals("甲\n" + tool.before + "天气晴朗", edit.applyTo(before))
            assertEquals(at, edit.inverse().to)
        }
        assertNull(Tool.typed("* "))
        assertNull(Tool.typed("~~"))
    }
}

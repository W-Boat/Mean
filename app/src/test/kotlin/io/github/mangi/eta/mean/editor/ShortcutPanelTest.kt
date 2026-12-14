package io.github.mangi.eta.mean.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutPanelTest {
    @Test fun explicitMenuSessionCanOpenBeforeTypingAndIsBoundToOneDocument() {
        val dock = ShortcutDock()
        dock.open("空白稿", 0f, 700f, selection = false, fromMenu = true)
        assertTrue(dock.openedFromMenu)
        assertEquals(ToolPage.PAPER, dock.page)
        dock.choose(ToolPage.TEMPLATE)
        dock.dismiss()
        assertFalse(dock.openedFromMenu)
        dock.open("空白稿", 0f, 700f, selection = false)
        assertEquals(ToolPage.TEMPLATE, dock.page)
        assertFalse(dock.openedFromMenu)
        dock.open("新稿", 0f, 700f, selection = false)
        assertEquals(ToolPage.PAPER, dock.page)
    }

    @Test fun toolbarRequiresActiveWritingOrAnExplicitPanelAndPreservesThePageAcrossSelection() {
        assertFalse(showShortcutStrip(false, true, true, true, false))
        assertFalse(showShortcutStrip(true, false, false, false, false))
        assertTrue(showShortcutStrip(true, true, false, false, false))
        assertTrue(showShortcutStrip(true, false, true, false, false))
        assertTrue(showShortcutStrip(true, false, false, true, false))
        assertTrue(showShortcutStrip(false, false, false, false, true))
        val dock = ShortcutDock()
        dock.open("纸", 280f, 450f, false)
        dock.choose(ToolPage.CURSOR)
        dock.selectionChanged(true)
        assertEquals(ToolPage.SELECTION, dock.page)
        dock.choose(ToolPage.CURSOR)
        dock.selectionChanged(true)
        assertEquals(ToolPage.CURSOR, dock.page)
        dock.choose(ToolPage.SELECTION)
        dock.selectionChanged(false)
        assertEquals(ToolPage.CURSOR, dock.page)
        dock.dismiss()
        dock.open("纸", 0f, 730f, true)
        dock.selectionChanged(false)
        assertEquals(ToolPage.CURSOR, dock.page)
        dock.open("另一张", 0f, 730f, false)
        assertEquals(ToolPage.PAPER, dock.page)
    }

    @Test fun narrowDefaultGivesBackWidthButExplicitInsetsAndTabletMeasureAreRespected() {
        assertEquals(18, paperInsetPx(320, 18f, 24f, 1f))
        assertEquals(48, paperInsetPx(780, 36f, 24f, 2f))
        assertEquals(40, paperInsetPx(320, 30f, 40f, 1f))
        assertEquals(176, paperInsetPx(1000, 18f, 24f, 1f))
    }

    @Test fun hintsKeepTheSyntaxOnLongPress() {
        assertTrue(formatFaces.single { it.tool == Tool.BOLD }.hint.contains("**│**"))
        assertTrue(formatFaces.single { it.tool == Tool.HEADING3 }.hint.contains("###"))
        assertTrue(formatFaces.single { it.tool == Tool.IMAGE }.hint.contains("![]()"))
        assertTrue(formatFaces.all { it.hint.isNotBlank() })
    }

    @Test fun gridContainsAllThirtyRealOperationsAndReflowsAtLargeScale() {
        assertEquals(30, formatFaces.size)
        assertEquals(30, formatFaces.map { it.tool }.distinct().size)
        assertTrue(formatFaces.all { it.mark.isNotBlank() && it.tool.title.isNotBlank() })
        assertEquals(5, shortcutColumns(363f, 1f))
        assertEquals(4, shortcutColumns(320f, 1f))
        assertEquals(3, shortcutColumns(363f, 1.3f))
        assertEquals(4, shortcutColumns(365f, 1.3f))
        assertEquals(9, shortcutColumns(712f, 1f))
        assertEquals(1, shortcutColumns(48f, 2f))
        assertEquals(2, shortcutColumns(320f, 2f))
    }

    @Test fun replacingImeKeepsTheWritingBaselineThroughEveryIntermediateInset() {
        val full = 747f
        val dock = ShortcutDock()
        dock.open("first", 288f, full - 288f, selection = false)
        for (px in (288 downTo 0) + (0..288)) {
            val visible = px.toFloat()
            val usable = full - visible
            assertEquals(full - 288f - 48f, usable - shortcutHeight(usable, visible, dock.extent), .001f)
        }
        assertEquals(48f, shortcutHeight(full, 288f, 0f), .001f)
        assertEquals(48f, shortcutHeight(full, 0f, 0f), .001f)
    }

    @Test fun repeatedSwitchAndDismissDoNotRestoreStaleSelectionOrDrag() {
        val controller = EditorController()
        val dock = controller.tools
        repeat(10) {
            dock.open("first", 0f, 741f, selection = true)
            assertTrue(controller.toolsVisible)
            assertEquals(ToolPage.SELECTION, dock.page)
            dock.pulled = 137f
            dock.dragging = true
            dock.returning = true
            controller.dismissTools()
            controller.dismissTools()
            assertFalse(controller.toolsVisible)
            assertNull(dock.owner)
            assertFalse(dock.returning || dock.dragging)
            assertEquals(0f, dock.pulled, .001f)
            dock.open("second", 0f, 741f, selection = false)
            assertEquals(ToolPage.PAPER, dock.page)
            assertEquals(336f, dock.extent, .001f)
            controller.dismissTools()
        }
    }

    @Test fun splitWindowAndRotatedKeyboardCannotConsumeTheEntirePage() {
        val dock = ShortcutDock().apply { lastKeyboard = 340f }
        dock.open("landscape", 0f, 310f, selection = false)
        assertEquals(166f, dock.extent, .001f)
        assertEquals(214f, shortcutHeight(310f, 0f, 340f), .001f)
        assertEquals(0f, shortcutHeight(120f, 0f, 340f), .001f)
        assertEquals(48f, shortcutHeight(340f, 286f, 220f), .001f)
    }
}

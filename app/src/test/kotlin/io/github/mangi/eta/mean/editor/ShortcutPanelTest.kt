package io.github.mangi.eta.mean.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutPanelTest {
    @Test fun gridContainsAllThirtyRealOperationsAndReflowsAtLargeScale() {
        assertEquals(30, formatFaces.size)
        assertEquals(30, formatFaces.map { it.tool }.distinct().size)
        assertTrue(formatFaces.all { it.mark.isNotBlank() && it.tool.title.isNotBlank() })
        assertEquals(5, shortcutColumns(363f, 1f))
        assertEquals(4, shortcutColumns(320f, 1f))
        assertEquals(4, shortcutColumns(363f, 1.3f))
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
            assertEquals(ToolPage.FORMAT, dock.page)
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

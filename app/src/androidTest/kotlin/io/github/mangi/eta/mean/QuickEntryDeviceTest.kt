package io.github.mangi.eta.mean

import android.content.Intent
import android.content.pm.ShortcutManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mangi.eta.mean.shell.Desk
import io.github.mangi.eta.mean.shell.MeanActivity
import io.github.mangi.eta.mean.shell.Page
import io.github.mangi.eta.mean.shell.QuickEntry
import io.github.mangi.eta.mean.shell.quickEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QuickEntryDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MeanActivity>()

    private fun openDraft(): Desk {
        ui.waitUntil(25_000) { ui.onAllNodesWithTag("mean_editor").fetchSemanticsNodes().isNotEmpty() }
        return ui.runOnIdle {
            ViewModelProvider(ui.activity)[Desk::class.java].apply {
                switch(Paper(text = "不向外发送的测试文稿", privateEdits = true))
            }
        }
    }

    @Test fun localWebPanelHandshakePreservesTheNativeEditorAndDoesNotStartARequest() {
        val desk = openDraft()
        val origin = ui.runOnIdle {
            desk.configure(desk.options.copy(webPanel = true, autoFocus = false))
            desk.show(1, .94f)
            desk.paper
        }
        ui.waitUntil(15_000) { ui.onAllNodesWithTag("mean_mobile_ready").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle {
            assertEquals(origin.text, desk.editor.target?.text.toString())
            assertEquals(origin.id, desk.paper.id)
            assertTrue(desk.runs.isEmpty())
            assertNull(desk.pending)
            desk.height = 0f
        }
    }

    @Test fun launcherRoutesDoNotSubmitTextOrReopenAnOldTask() {
        val desk = openDraft()
        val manager = requireNotNull(ui.activity.getSystemService(ShortcutManager::class.java))
        val shortcuts = manager.manifestShortcuts.associateBy { it.id }
        assertEquals(setOf("mean_chat", "mean_write", "mean_tasks"), shortcuts.keys)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun deliver(id: String) {
            val intent = Intent(requireNotNull(shortcuts.getValue(id).intent))
            assertEquals(ui.activity.componentName, intent.component)
            intent.putExtra(Intent.EXTRA_TEXT, "不应成为问题")
            ui.runOnIdle { instrumentation.callActivityOnNewIntent(ui.activity, intent) }
            ui.waitForIdle()
        }
        val before = ui.runOnIdle { desk.paper }
        deliver("mean_chat")
        ui.runOnIdle {
            assertEquals(Page.WRITE, desk.page)
            assertEquals(1, desk.pane)
            assertEquals(.94f, desk.height, .001f)
            assertEquals(before.text, desk.paper.text)
            assertTrue(desk.paper.replies.isEmpty() && desk.runs.isEmpty())
            assertNull(desk.pending)
            desk.taskId = "old-notification"
        }
        deliver("mean_tasks")
        ui.runOnIdle {
            assertEquals(Page.TASKS, desk.page)
            assertNull(desk.taskId)
            assertEquals(before.id, desk.paper.id)
        }
    }

    @Test fun writingPersistsTheDraftBeforeOpeningANewPage() {
        val desk = openDraft()
        val draft = ui.runOnIdle { desk.paper.also { desk.quickEntry(QuickEntry.WRITE) } }
        ui.waitUntil(25_000) { desk.paper.id != draft.id }
        ui.runOnIdle {
            assertEquals(Page.WRITE, desk.page)
            assertEquals(draft.id, desk.previous)
            assertTrue(desk.paper.text.isEmpty() && desk.paper.replies.isEmpty())
            assertTrue(desk.runs.isEmpty())
        }
        val saved = requireNotNull(desk.library.load(draft.id))
        assertEquals(draft.text, saved.text)
        assertTrue(saved.privateEdits)
    }
}

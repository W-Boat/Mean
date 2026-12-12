package io.github.mangi.eta.mean

import android.os.Build
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mangi.eta.mean.editor.Departure
import io.github.mangi.eta.mean.library.PaperLibrary
import io.github.mangi.eta.mean.shell.*
import java.util.UUID
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real window, editor, composing spans and Android Keystore. No personal data or API keys. */
@RunWith(AndroidJUnit4::class)
class MeanDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MeanActivity>()
    private lateinit var desk: Desk

    private fun awaitEditor() = ui.waitUntil(25_000) {
        ui.onAllNodesWithTag("mean_editor").fetchSemanticsNodes().isNotEmpty()
    }

    @Before fun open() {
        awaitEditor()
        ui.runOnIdle {
            desk = ViewModelProvider(ui.activity)[Desk::class.java]
            desk.switch(Paper())
            desk.configure(PaperOptions(discovered = true))
        }
        ui.waitForIdle()
    }

    @Test fun launcherAndOptionalSetupNeverRequireRootOrRuntimeGrants() {
        val context = ui.activity
        assertEquals("io.github.wboat.mean", context.packageName)
        assertEquals(MeanActivity::class.java.name, context.packageManager.getLaunchIntentForPackage(context.packageName)?.component?.className)
        assertTrue(Build.SUPPORTED_ABIS.contains("arm64-v8a"))
        ui.onNodeWithTag("mean_handle").performClick()
        ui.runOnIdle { assertTrue(desk.height > 0f); desk.page = Page.SETUP }
        ui.onNodeWithTag("mean_setup").assertExists()
        ui.runOnIdle {
            assertFalse(desk.wantNotification)
            assertFalse(desk.options.automaticSend)
            assertTrue(desk.runs.isEmpty())
            desk.page = Page.WRITE
        }
        awaitEditor()
    }

    @Test fun compositionDoesNotDispatchAndCompanionCannotMoveCaret() {
        ui.runOnIdle {
            val input = requireNotNull(desk.editor.target)
            input.requestFocus()
            val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
            connection.setComposingText("nihao@", 1)
            assertNull(desk.draft)
            assertTrue(desk.runs.isEmpty())
            connection.commitText("你好，🌙", 1)
            connection.finishComposingText()
            assertEquals("你好，🌙", desk.paper.text)
            input.setSelection(1, 2)
            desk.paper = desk.paper.copy(replies = listOf(Reply(id = "flow", anchor = 2, streaming = true)))
            repeat(64) { n -> desk.paper = desk.paper.receive(desk.paper.id, "flow", n + 1L) { it.copy(text = "答".repeat(n + 1)) } }
        }
        ui.runOnIdle {
            val input = requireNotNull(desk.editor.target)
            assertEquals(1, input.selectionStart)
            assertEquals(2, input.selectionEnd)
            assertEquals("你好，🌙", input.text.toString())
        }
    }

    @Test fun dialogueAndKeyboardDragKeepTheNativeSelection() {
        ui.runOnIdle {
            val editor = requireNotNull(desk.editor.target)
            val connection = requireNotNull(editor.onCreateInputConnection(EditorInfo()))
            connection.commitText("「", 1)
            assertEquals("「」", desk.paper.text)
            connection.deleteSurroundingText(1, 0)
            assertEquals("", desk.paper.text)
            connection.commitText("“", 1)
            connection.commitText("明天见。", 1)
            connection.commitText("\n", 1)
            assertEquals("“明天见。”\n", desk.paper.text)
        }
        ui.onNodeWithTag("mean_ime_drag").performTouchInput { swipeDown() }
        ui.onNodeWithTag("mean_ime_drag").performTouchInput { swipeUp() }
        ui.runOnIdle {
            assertEquals("“明天见。”\n", desk.paper.text)
            assertEquals(desk.paper.text.length, desk.editor.target?.selectionEnd)
            assertTrue(desk.runs.isEmpty())
        }
    }

    @Test fun quietWritingSurvivesRotationWithoutLearningOrSending() {
        val before = ui.runOnIdle {
            desk.configure(desk.options.copy(quiet = true))
            val ic = requireNotNull(desk.editor.target?.onCreateInputConnection(EditorInfo()))
            ic.commitText("为什么会下雨？", 1)
            assertTrue(desk.paper.privateEdits)
            desk.ask("只问一次")
            assertEquals(Page.PERMISSION, desk.page)
            assertTrue(desk.runs.isEmpty())
            desk.pending = null
            desk.page = Page.WRITE
            desk.paper
        }
        ui.activityRule.scenario.recreate()
        awaitEditor()
        ui.runOnIdle {
            val reopened = ViewModelProvider(ui.activity)[Desk::class.java]
            assertEquals(before.id, reopened.paper.id)
            assertEquals(before.text, reopened.paper.text)
            assertTrue(reopened.options.quiet)
            assertTrue(reopened.runs.isEmpty())
            assertTrue(reopened.mind.state.value.encounters.none { it.paper == before.id })
        }
    }

    @Test fun undoEveryDismissalAndPreserveDocument() {
        ui.runOnIdle { desk.switch(Paper(text = "纸", selection = 1, replies = listOf(Reply(anchor = 1, text = "墨")))) }
        for (effect in Departure.entries) {
            ui.runOnIdle { desk.remove(desk.paper.replies.single(), effect) }
            ui.runOnIdle {
                assertTrue(desk.paper.replies.isEmpty())
                requireNotNull(desk.message).action()
                assertEquals("墨", desk.paper.replies.single().text)
                assertEquals("纸", desk.paper.text)
            }
        }
    }

    @Test fun encryptedMultiChunkAndInterruptedSaveRoundTrip() {
        val vault = MeanVault(ui.activity)
        val key = "instrumentation/${UUID.randomUUID()}"
        val bytes = ByteArray(210_000) { (it * 31).toByte() }
        try {
            vault.writeStream(key, bytes.inputStream())
            val failed = runCatching { vault.writeStream(key, object : java.io.InputStream() {
                override fun read(): Int = throw java.io.IOException("fixture")
            }) }
            assertTrue(failed.isFailure)
            assertArrayEquals(bytes, MeanVault(ui.activity).openStream(key).use { it.readBytes() })
            assertTrue(key in vault.keys("instrumentation/"))
        } finally { vault.remove(key) }
        assertNull(vault.read(key))
    }

    @Test fun longChineseDocumentsRemainEditableWhileIndexed() {
        val library = PaperLibrary(MeanVault(ui.activity))
        val instrument = InstrumentationRegistry.getInstrumentation()
        for (length in listOf(100_000, 300_000)) {
            val text = ("风吹过河岸，夜色渐深。".repeat(12) + "\n").repeat(length / 100 + 1).take(length)
            val source = Paper(text = text, selection = length).indexed()
            library.save(source)
            ui.runOnIdle { desk.switch(source) }
            val samples = mutableListOf<Long>()
            repeat(25) {
                ui.runOnIdle {
                    val ic = requireNotNull(desk.editor.target?.onCreateInputConnection(EditorInfo()))
                    val start = System.nanoTime()
                    ic.commitText("云", 1)
                    samples.add(System.nanoTime() - start)
                }
            }
            ui.runOnIdle {
                assertEquals(text + "云".repeat(25), desk.paper.text)
                assertEquals(desk.paper.text, desk.editor.target?.text.toString())
                desk.editor.scrollTo(length / 2)
            }
            assertEquals(text, library.load(source.id)?.text?.take(length))
            instrument.sendStatus(0, Bundle().apply {
                putString("stream", "Mean ${Build.MODEL} $length UTF-16 commit P95 ns=${samples.sorted()[23]} (input only)\n")
            })
        }
    }
}

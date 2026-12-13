package io.github.mangi.eta.mean

import android.os.Build
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mangi.eta.mean.editor.Departure
import io.github.mangi.eta.mean.shell.*
import io.github.mangi.eta.mean.time.MeanTime
import io.github.mangi.eta.ui.IncomingShareRequest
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
            desk.cancel("flow")
            val stopped = desk.paper
            desk.paper = stopped.receive(stopped.id, "flow", 65L) { it.copy(text = "迟到的片段") }
            assertEquals(stopped, desk.paper)
            assertFalse(desk.paper.replies.single().streaming)
        }
    }

    @Test fun cancelledInstructionNeverEntersTheEncryptedJournal() {
        val original = "她把车票放回了口袋。\n"
        val input = ui.runOnIdle {
            val target = requireNotNull(desk.editor.target)
            assertTrue(target.requestFocus())
            requireNotNull(target.onCreateInputConnection(EditorInfo()))
        }
        ui.runOnIdle { assertTrue(input.commitText(original, 1)) }
        ui.runOnIdle { assertTrue(input.commitText("@", 1)) }
        ui.runOnIdle { assertTrue(input.commitText("这次先不问了", 1)) }
        val pending = ui.runOnIdle {
            assertEquals("这次先不问了", desk.draft?.input)
            assertEquals(original, desk.paper.text)
            desk.flush(force = true)
            desk.paper
        }
        ui.waitUntil(15_000) { desk.savedRevision == pending.revision }
        assertEquals(original, desk.library.load(pending.id)?.text)
        ui.onNodeWithTag("mean_handle").performClick()
        ui.runOnIdle {
            assertNull(desk.draft)
            assertTrue(desk.startedCalls.isEmpty() && desk.runs.isEmpty())
            assertEquals(original, desk.editor.target?.text.toString())
            assertEquals(original.length, desk.editor.target?.selectionEnd)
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

    @Test fun sharedTextCanLeaveTheFourthCardWithoutLosingTheDiscussion() {
        val original = ui.runOnIdle {
            desk.questionDraft.value = "这次只问原稿。"
            desk.readingDraft.value = "资料里还写了什么？"
            desk.paper = desk.paper.copy(replies = listOf(Reply(chat = true, text = "一段已有讨论。")))
            desk.attach(IncomingShareRequest(mimeType = "text/plain", text = "明天早上八点提醒我去拿快递。"))
            desk.paper
        }
        ui.waitUntil(25_000) {
            desk.route.hasFiles && desk.files.items.value.any { it.paperId == original.id && it.usable }
        }
        ui.onNodeWithTag("mean_card_3").assertExists()
        ui.runOnIdle {
            assertEquals(PaperCard.READING, desk.route.current)
            assertEquals(4, desk.route.cards.size)
            val file = desk.files.items.value.single { it.paperId == original.id }
            assertFalse(file.selected)
            desk.files.remove(file.id)
        }
        ui.waitUntil(5_000) { desk.route.current == PaperCard.CONTEXT && desk.route.cards.size == 3 }
        ui.runOnIdle {
            assertEquals(original.id, desk.paper.id)
            assertEquals(original.text, desk.paper.text)
            assertEquals(original.replies, desk.paper.replies)
            assertEquals("这次只问原稿。", desk.questionDraft.value)
            assertEquals("资料里还写了什么？", desk.readingDraft.value)
            assertTrue(desk.runs.isEmpty() && desk.startedCalls.isEmpty() && desk.pending == null)
            assertTrue(MeanTime.entries.value.none { it.paperId == original.id })
        }
    }

    @Test fun quotedReminderAndDiscussionNeverCreateAnAppointment() {
        val sentence = "明天早上八点提醒我去拿快递。"
        val offline = desk.engine.offline.value
        try {
            ui.runOnIdle {
                desk.engine.setOffline(true)
                val connection = requireNotNull(desk.editor.target?.onCreateInputConnection(EditorInfo()))
                assertTrue(connection.commitText(sentence, 1))
            }
            ui.runOnIdle {
                assertEquals(sentence, desk.paper.text)
                assertTrue(desk.startedCalls.isEmpty() && desk.pending == null)
                desk.selectionAction("讨论", 0, sentence.length)
                assertEquals(sentence, desk.quote?.question)
                assertTrue(desk.startedCalls.isEmpty())
            }
            ui.onNodeWithTag("mean_answer_input").performTextInput("这句话适合放在哪里？")
            ui.onNodeWithTag("mean_answer_send").performClick()
            ui.waitUntil(5_000) { ui.runOnUiThread { desk.runs.isEmpty() && desk.startedCalls.size == 1 } }
            ui.runOnIdle {
                assertEquals(Page.WRITE, desk.page)
                assertEquals(sentence, desk.paper.text)
                assertTrue(desk.pending == null && desk.taskDraft.isEmpty() && !desk.wantNotification)
                assertTrue(MeanTime.entries.value.none { it.paperId == desk.paper.id })
            }
        } finally { ui.runOnUiThread { desk.engine.setOffline(offline) } }
    }

    @Test fun syntheticParentIsBoundToTheSelectedExchangeBeforeOfflineFallback() {
        val offline = desk.engine.offline.value
        try {
            val parent = Reply(question = "另一个呢？", text = "这个给月亮。", model = "合成夹具")
            val other = Reply(question = "天亮了吗？", text = "还没有。", model = "合成夹具")
            val request = ui.runOnIdle {
                desk.engine.setOffline(true)
                desk.paper = desk.paper.copy(replies = listOf(parent, other))
                desk.focused = parent.id
                val target = questionTarget(null, desk.active, history = true)
                assertEquals(parent.id, target)
                assertEquals("", questionTarget(null, desk.active, history = false))
                requireNotNull(desk.ask("反过来呢？", action = CONTINUE_DISCUSSION, parentId = target))
            }
            ui.waitUntil(5_000) { ui.runOnUiThread { desk.runs.isEmpty() } }
            ui.runOnIdle {
                val result = desk.paper.replies.single { it.id == request }
                assertEquals(parent.id, result.replyingTo)
                assertTrue(desk.engine.offline.value && !result.streaming)
                assertEquals(1, desk.startedCalls.size)
                assertNull(desk.ask("再来一句", action = CONTINUE_DISCUSSION, parentId = "missing-parent"))
                assertEquals(1, desk.startedCalls.size)
            }
        } finally { ui.runOnUiThread { desk.engine.setOffline(offline) } }
    }

    @Test fun cleanupSkipsMixedRangesAndUndoRestoresTheExactMarks() {
        ui.waitUntil(20_000) { desk.mind.state.value.ready }
        ui.runOnIdle {
            val candidate = Reply(text = "月色如水。", suggestion = true)
            desk.transient = candidate
            desk.accept(candidate)
        }
        ui.runOnIdle {
            val input = requireNotNull(desk.editor.target)
            input.requestFocus()
            input.setSelection(2)
            assertTrue(requireNotNull(input.onCreateInputConnection(EditorInfo())).commitText("依然", 1))
            assertEquals("月色依然如水。", desk.paper.text)
            input.setSelection(input.length())
        }
        ui.runOnIdle {
            val other = Reply(anchor = desk.paper.text.length, text = "天快亮了。", suggestion = true)
            desk.transient = other
            desk.accept(other)
        }
        val before = ui.runOnIdle {
            val original = desk.paper
            assertEquals("月色依然如水。天快亮了。", original.text)
            val plan = original.cleanupPlan()
            assertEquals(1, plan.defaults.size)
            assertTrue(plan.items.any { it.mark.mixed && it.key !in plan.defaults })
            desk.confirmCleanup(plan, plan.defaults)
            original
        }
        ui.runOnIdle {
            assertEquals("月色依然如水。", desk.paper.text)
            requireNotNull(desk.message).action()
        }
        ui.runOnIdle {
            assertEquals(before.text, desk.paper.text)
            assertEquals(before.selection, desk.paper.selection)
            assertEquals(before.origins, desk.paper.origins)
            assertEquals(before.text, desk.editor.target?.text.toString())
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
        ui.runOnIdle { desk.configure(desk.options.copy(autoFocus = false)); desk.editor.hideKeyboard() }
        for (length in listOf(100_000, 300_000)) {
            val source = longPaper(length)
            desk.library.save(source)
            ui.runOnIdle { desk.switch(source) }
            ui.waitForIdle()
            val record = measureWriting(ui.activity, desk, source)
            writeEvidence("pressure-$length", record)
            ui.runOnIdle {
                assertEquals(source.text + "云".repeat(record.getInt("samples")), desk.paper.text)
                assertEquals(desk.paper.text, desk.editor.target?.text.toString())
                assertEquals(desk.paper.text.length, desk.editor.target?.selectionEnd)
                assertTrue(desk.paper.replies.single().sequence > 0)
                desk.editor.scrollTo(length / 2)
            }
            assertEquals(source.text, desk.library.load(source.id)?.text?.take(length))
            assertTrue(record.getInt("index_passes") > 0)
            assertTrue(record.getInt("frames") > 0)
        }
    }
}

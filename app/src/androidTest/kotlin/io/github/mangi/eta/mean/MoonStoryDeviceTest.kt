package io.github.mangi.eta.mean

import android.os.SystemClock
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mangi.eta.mean.shell.*
import io.github.mangi.eta.mean.time.MeanTime
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** One uncut Test Lab recording. Only the test supplies candidates. The engine stays offline. */
@RunWith(AndroidJUnit4::class)
class MoonStoryDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MeanActivity>()

    @Test fun writingInterruptionsCleanupAndQuietReturn() {
        val started = SystemClock.elapsedRealtime()
        val events = JSONArray()
        val trace = JSONObject().put("started_utc", Instant.now().toString()).put("events", events)
            .put("source", "InputConnection + synthetic candidates + offline engine")
        fun mark(step: String) {
            events.put(JSONObject().put("step", step).put("elapsed_ms", SystemClock.elapsedRealtime() - started))
        }
        fun waitForEditor() = ui.waitUntil(25_000) {
            ui.onAllNodesWithTag("mean_editor").fetchSemanticsNodes().isNotEmpty()
        }
        waitForEditor()
        val desk = ui.runOnIdle { ViewModelProvider(ui.activity)[Desk::class.java] }
        val original = ui.runOnIdle { desk.options }
        val initialCalls = ui.runOnIdle { desk.startedCalls.size }
        val wasOffline = desk.engine.offline.value
        val density = ui.activity.resources.displayMetrics.density
        val opening = "她在起雾的车窗上擦了两个圆。\n"
        val suggestion = "一个给自己。"
        val own = "“另一个呢？”她没吭声。鼻尖贴到了玻璃上。这个给月亮。"
        fun write(text: String) {
            ui.runOnIdle {
                val input = requireNotNull(desk.editor.target)
                assertTrue(input.requestFocus())
                assertTrue(requireNotNull(input.onCreateInputConnection(EditorInfo())).commitText(text, 1))
            }
            ui.waitForIdle()
        }
        fun showCandidate(text: String) {
            ui.runOnIdle {
                assertTrue(desk.engine.offline.value && desk.runs.isEmpty())
                desk.closeSheet()
                desk.editor.hideKeyboard()
                desk.paper = desk.paper.retireInline()
                desk.transient = Reply(anchor = desk.paper.selection, text = text, suggestion = true,
                    model = "合成夹具", baseRevision = desk.paper.revision)
            }
            ui.waitUntil(5_000) { ui.runOnUiThread { desk.editor.target?.replies?.candidateBounds() != null } }
        }
        try {
            ui.waitUntil(20_000) { desk.mind.state.value.ready }
            ui.runOnIdle {
                desk.engine.setOffline(true)
                desk.configure(PaperOptions(discovered = true))
                desk.switch(Paper())
            }
            ui.waitForIdle()
            mark("blank")
            write(opening)
            val connection = ui.runOnIdle { requireNotNull(desk.editor.target?.onCreateInputConnection(EditorInfo())) }
            ui.runOnIdle { assertTrue(connection.setComposingText("@", 1)) }
            ui.runOnIdle {
                assertNull(desk.draft)
                assertTrue(desk.runs.isEmpty() && desk.paper.replies.isEmpty())
                assertTrue(connection.commitText("@", 1))
                connection.finishComposingText()
            }
            ui.waitUntil(3_000) { desk.draft != null }
            ui.runOnIdle {
                assertEquals(opening, desk.paper.text)
                assertTrue(desk.runs.isEmpty() && desk.paper.replies.isEmpty())
                assertEquals(initialCalls, desk.startedCalls.size)
            }
            mark("committed-prefix-waiting")
            write("接一句短的")
            ui.runOnIdle { assertEquals(opening, desk.paper.text) }
            write("\n")
            ui.waitUntil(5_000) { ui.runOnUiThread { desk.runs.isEmpty() && desk.draft == null } }
            ui.runOnIdle {
                assertEquals(opening, desk.paper.text)
                assertTrue(desk.paper.replies.size <= 1)
                assertEquals(initialCalls + 1, desk.startedCalls.size)
            }
            mark("offline-submit")
            showCandidate(suggestion)
            val origin = ui.runOnIdle {
                val rect = requireNotNull(desk.editor.target?.replies?.candidateBounds())
                Offset(rect.left + 8 * density, rect.centerY())
            }
            ui.onNodeWithTag("mean_editor").performTouchInput { swipe(origin, origin + Offset(83 * density, 0f), 230) }
            ui.runOnIdle {
                assertEquals(opening + suggestion, desk.paper.text)
                assertEquals(desk.paper.text.length, desk.editor.target?.selectionEnd)
            }
            mark("swipe-accept")
            write("“另一个呢？”")
            val count = ui.runOnIdle { desk.paper.replies.size }
            // Let the first observation window elapse while a question mark remains in dialogue.
            SystemClock.sleep(3_300)
            ui.runOnIdle {
                assertEquals(count, desk.paper.replies.size)
                assertTrue(desk.runs.isEmpty() && desk.transient == null)
                assertEquals(initialCalls + 1, desk.startedCalls.size)
            }
            write("她没吭声。")
            showCandidate("窗外的灯又暗了一盏。")
            write("鼻尖贴到了玻璃上。")
            ui.runOnIdle {
                assertNull(desk.transient)
                assertEquals(opening + suggestion + own.substringBefore("这个"), desk.paper.text)
                // An explicitly synthetic prior exchange makes the answer card reproducible without credentials.
                val answer = Reply(question = "接一句短的", text = suggestion, model = "合成夹具",
                    anchor = desk.paper.selection, folded = true)
                desk.paper = desk.paper.copy(replies = desk.paper.replies + answer)
                desk.focused = answer.id
            }
            mark("typing-interrupts")
            ui.onNodeWithTag("mean_handle").performClick()
            ui.onNodeWithTag("mean_answer_input").performTextInput("反过来呢？")
            ui.onNodeWithTag("mean_answer_send").performClick()
            ui.waitUntil(5_000) { ui.runOnUiThread { desk.runs.isEmpty() && desk.questionDraft.value.isEmpty() } }
            ui.runOnIdle {
                assertEquals(PaperCard.ANSWER, desk.route.current)
                assertEquals("反过来呢？", desk.paper.replies.last().question)
                assertEquals("", desk.paper.replies.last().replyingTo)
                assertEquals(initialCalls + 2, desk.startedCalls.size)
                assertTrue(desk.engine.offline.value)
            }
            mark("same-card-offline-new-question")
            fun slide(right: Boolean, expected: PaperCard) {
                ui.onNodeWithTag("mean_deck").performTouchInput {
                    val left = Offset(width * .18f, height * .34f)
                    val far = Offset(width * .82f, left.y)
                    if (right) swipe(left, far, 280) else swipe(far, left, 280)
                }
                ui.waitUntil(5_000) { desk.route.current == expected }
            }
            val motion = WindowFrames(ui.activity)
            motion.use {
                slide(true, PaperCard.MODEL)
                slide(false, PaperCard.ANSWER)
                slide(false, PaperCard.CONTEXT)
                slide(true, PaperCard.ANSWER)
                ui.onNodeWithTag("mean_deck").performTouchInput {
                    down(center)
                    moveBy(Offset(-width * .26f, 0f), 150)
                    moveTo(center, 150)
                    advanceEventTime(160)
                    up()
                }
                ui.runOnIdle { assertEquals(PaperCard.ANSWER, desk.route.current) }
            }
            trace.put("card_motion", motion.report())
            ui.onNodeWithTag("mean_handle").performClick()
            mark("cards-and-reversal")
            write("这个给月亮。")
            val before = ui.runOnIdle {
                assertEquals(opening + suggestion + own, desk.paper.text)
                assertEquals(1, desk.paper.cleanupPlan().defaults.size)
                desk.editor.hideKeyboard()
                desk.paper
            }
            ui.onNodeWithTag("mean_handle").performClick()
            ui.onNodeWithTag("mean_menu").performClick()
            ui.onNodeWithText("清除本篇 AI 内容").performScrollTo().assertIsDisplayed().performClick()
            ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and hasAnyAncestor(isDialog()))
                .performScrollToNode(hasText("确认清理"))
            mark("cleanup-preview")
            ui.onNodeWithText("确认清理").performClick()
            ui.runOnIdle {
                assertEquals(opening + own, desk.paper.text)
                assertTrue(desk.paper.replies.isEmpty())
            }
            ui.onNodeWithText("已清理本稿 AI").assertIsDisplayed()
            ui.onNode(hasText("撤销") and hasClickAction() and
                hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))).performClick()
            ui.runOnIdle {
                assertEquals(before.text, desk.paper.text)
                assertEquals(before.origins, desk.paper.origins)
                assertTrue(before.revision < desk.paper.revision)
                desk.editor.focus()
            }
            mark("cleanup-undo")
            ui.onNodeWithTag("mean_handle").performTouchInput {
                swipe(center, center + Offset(0f, 112 * density), 340)
            }
            ui.waitUntil(5_000) { desk.options.quiet }
            val samples = ui.runOnIdle {
                desk.mind.state.value.encounters.filter { it.paper == before.id }.map { it.id }.toSet()
            }
            write("\n明天早上八点提醒我去拿快递。")
            ui.runOnIdle { desk.flush() }
            ui.waitUntil(15_000) { desk.savedRevision == desk.paper.revision }
            assertEquals(ui.runOnIdle { desk.paper.text }, desk.library.load(before.id)?.text)
            ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            ui.activityRule.scenario.recreate()
            waitForEditor()
            ui.runOnIdle {
                val restored = ViewModelProvider(ui.activity)[Desk::class.java]
                assertTrue(restored.options.quiet && restored.paper.privateEdits)
                assertEquals(before.id, restored.paper.id)
                assertTrue(restored.paper.text.endsWith("明天早上八点提醒我去拿快递。"))
                val added = restored.mind.state.value.encounters.count { it.paper == before.id && it.id !in samples }
                val taskCount = MeanTime.entries.value.count { it.paperId == before.id }
                trace.put("quiet_new_encounters", added).put("paper_tasks", taskCount)
                assertEquals(0, added)
                assertTrue(restored.runs.isEmpty() && restored.pending == null && restored.transient == null)
                assertEquals(initialCalls + 2, restored.startedCalls.size)
                assertEquals(0, taskCount)
            }
            assertTrue(readPaperOptions(desk.vault.read("desk/options")).quiet)
            mark("quiet-background-activity-recreation")
            trace.put("complete", true)
        } finally {
            ui.runOnUiThread { desk.configure(original); desk.engine.setOffline(wasOffline) }
            writeEvidence("story", trace)
        }
    }
}

package io.github.mangi.eta.mean.shell

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

class StorySurfaceTest {
    private val opening = listOf("彩排", "她还不知道观众席有人。", "“再来一次。”", "“你先走，我再练一会儿。”")
    private val ending = listOf("谢幕", "灯亮了。", "“原来你来了。”", "“那束花是你的？”", "她深深鞠了一躬。")
    private val script = ResponseCard(1, "dialogue", "她看见他了吗？", listOf(opening, ending))

    private fun fence(card: ResponseCard) = "```mean\n${Json.encodeToString(ResponseCard.serializer(), card)}\n```"

    @Test fun rendersOnlyFromTheModelRowsAndInsertsOnlyAfterConfirmation() {
        val body = "灯光会改变她的回答。\n${fence(script)}\n也可以让她沉默。"
        val result = presentAnswer(body)
        assertEquals("灯光会改变她的回答。", result.intro)
        assertEquals("也可以让她沉默。", result.rest)
        val moments = requireNotNull(result.card).moments()
        assertEquals(listOf("彩排", "谢幕"), moments.map { it.label })
        assertEquals(opening[1], moments.first().context)
        assertEquals(ending.drop(2), moments.last().lines)
        val start = StoryPick()
        assertNull(start.insertion(moments, streaming = false))
        val selected = start.copy(line = 1)
        assertNull(selected.insertion(moments, streaming = true))
        assertEquals(opening.last(), selected.at(0).insertion(moments, streaming = false))
        assertNull(selected.at(1).insertion(moments, streaming = false))
        assertEquals(ending[2], selected.at(1).copy(line = 0).insertion(moments, streaming = false))
        assertNull(StoryPick(7, 2).insertion(moments, streaming = false))
        assertNull(StoryPick(0, 4).insertion(moments, streaming = false))
    }

    @Test fun everyStreamingPrefixKeepsTheWireFormatOutOfPublicText() {
        val body = "有两处可以试试。\n${fence(script)}"
        for (i in 0 until body.length) {
            val fragment = body.take(i)
            val snapshot = presentAnswer(fragment, streaming = true)
            assertNull(snapshot.card)
            assertFalse(snapshot.readable.contains('`'))
            assertFalse(snapshot.readable.contains('{'))
            assertFalse(answerPreview(fragment, true).contains("kind"))
        }
        assertEquals(script, presentAnswer(body, true).card)
        assertEquals("有两处可以试试。", answerPreview(body))
        assertEquals(script.title, answerPreview(fence(script)))
        assertEquals(script.title, answerPreview(fence(script).replace("\n", "\r\n")))
        assertEquals(script, presentAnswer(fence(script).replace("\n", "")).card)
        assertEquals("正文", answerPreview("正文\n  ```mea", true))
        assertEquals("好".repeat(259), answerPreview("好".repeat(259) + "🌿"))
        assertFalse(presentAnswer(body.dropLast(1)).readable.contains("rows"))
    }

    @Test fun invalidSizesAndPayloadsDoNotCreateActionableUi() {
        val bad = listOf(
            script.copy(v = 3), script.copy(title = " "), script.copy(title = "题".repeat(161)),
            script.copy(rows = emptyList()), script.copy(rows = List(7) { opening }),
            script.copy(rows = listOf(opening.dropLast(1))),
            script.copy(rows = listOf(ending + listOf("还有", "太多"))),
            script.copy(rows = listOf(listOf("章".repeat(25)) + opening.drop(1))),
            script.copy(rows = listOf(opening + "行".repeat(513))),
            script.copy(rows = listOf(ending + "  ")), script.copy(rows = listOf(opening + " ${opening[2]} ")),
            script.copy(rows = listOf(ending + "```mean")), script.copy(rows = listOf(opening + "\u202E隐藏")),
        )
        for (card in bad) {
            val result = presentAnswer("前言\n${fence(card)}\n后记")
            assertNull(result.card)
            assertEquals("前言\n\n后记", result.readable)
        }
        val injected = fence(script).replace("\"v\":1", "\"v\":1,\"onClick\":\"intent://unsafe\"")
        assertNull(presentAnswer(injected).card)
        assertFalse(presentAnswer(injected).readable.contains("intent:"))
        assertNull(presentAnswer("```mean\n{" + "x".repeat(33000) + "}\n```").card)
    }

    @Test fun oneOrSixMomentsAndFourLinesAreAllowed() {
        val maximum = listOf("章".repeat(24), "情".repeat(512), "句".repeat(512), "甲", "乙", "丙")
        for (count in listOf(1, 6)) {
            val card = script.copy(rows = List(count) { maximum })
            assertEquals(card, presentAnswer(fence(card)).card)
        }
    }

    @Test fun oldCardsStillRenderAndUnknownComponentsRemainInertText() {
        for (kind in listOf("table", "chart", "timeline", "weather", "schedule", "form", "choices", "relations", "list")) {
            val previous = ResponseCard(1, kind, "清单", listOf(listOf("杏子", "2")))
            val result = presentAnswer(fence(previous))
            assertEquals(previous, result.card)
            assertEquals("清单\n杏子 · 2", result.readable)
        }
        val fallback = presentAnswer(fence(script.copy(kind = "future")))
        assertNull(fallback.card)
        assertTrue(fallback.readable.contains(opening[1]))
        assertFalse(fallback.readable.contains("kind"))
        val duplicate = presentAnswer("引言\n${fence(script)}\n尾声\n${fence(script.copy(title = "不渲染"))}")
        assertEquals(script, duplicate.card)
        assertEquals("尾声", duplicate.rest)
        assertFalse(duplicate.readable.contains("不渲染"))
        assertEquals("普通的代码\n```json\n{}\n```", presentAnswer("普通的代码\n```json\n{}\n```").readable)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w320dp-h760dp-xhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class StorySurfaceRenderTest {
    @Test fun changingMomentAndFinishingAStreamRespectTheSelectedLine() {
        val body = """
            ```mean
            {"v":1,"kind":"dialogue","title":"在哪儿见面？","rows":[["站台","第一班车还没来。","坐一会儿吧。","我去看时刻表。"],["车上","已剪票。","靠窗的位置给你。","你先睡吧。"]]}
            ```
        """.trimIndent()
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        val streaming = mutableStateOf(true)
        val inserted = mutableListOf<String>()
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            val view = ComposeView(controller.get()).apply {
                setParentCompositionContext(recomposer)
                setContent { AnswerBody("sample", body, streaming.value, motion = false) { inserted.add(it) } }
            }
            controller.get().setContentView(view)
            val root = view.getChildAt(0) as ViewRootForTest
            fun settle() {
                repeat(4) {
                    Snapshot.sendApplyNotifications()
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                    clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                    root.measureAndLayoutForTest()
                }
            }
            fun node(text: String): SemanticsNode {
                fun find(n: SemanticsNode): SemanticsNode? {
                    if (n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return n
                    return n.children.firstNotNullOfOrNull(::find)
                }
                return requireNotNull(find(root.semanticsOwner.rootSemanticsNode)) { "缺少 $text" }
            }
            fun click(text: String) {
                assertEquals(true, node(text).config[SemanticsActions.OnClick].action?.invoke())
                settle()
            }
            fun blocked() = node("写进正文").config.contains(SemanticsProperties.Disabled)
            settle()
            click("坐一会儿吧。")
            assertTrue(blocked())
            streaming.value = false
            settle()
            assertFalse(blocked())
            click("车上")
            assertTrue(blocked())
            click("你先睡吧。")
            assertTrue(inserted.isEmpty())
            click("写进正文")
            assertEquals(listOf("你先睡吧。"), inserted)
            assertTrue(blocked())
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }
}

package io.github.mangi.eta.mean.shell

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** Render the actual root with a fresh application and synthetic paper. No model or device data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "zh-rCN-w390dp-h850dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativePaperRenderTest {
    @Test fun nativeDrawerAndQuotedQuestionLeaveThePaperUntouched() = render(false)

    @Config(qualifiers = "zh-rCN-w320dp-h600dp-xhdpi")
    @Test fun narrowPaperKeepsWritingAndDeckControlsReachable() = render(true)

    private fun render(narrow: Boolean) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        val activity = controller.get()
        val desk = ViewModelProvider(activity)[Desk::class.java]
        val text = "# 屋檐下的雨\n站台上已经没有人了。\n从这里看去，河面上只剩一盏灯。\n她把车票放回了口袋。"
        try {
            desk.applyRestored(PaperOptions(discovered = true),
                Paper(text = text, title = "屋檐下的雨", selection = text.length), resume = true)
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            val view = ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent { MeanRoot(desk) {} }
            }
            activity.setContentView(view)
            val root = view.getChildAt(0) as ViewRootForTest
            fun advance(frames: Int) {
                repeat(frames) {
                    Snapshot.sendApplyNotifications()
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                    clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                    root.measureAndLayoutForTest()
                }
            }
            fun lookup(label: String): SemanticsNode? {
                fun find(n: SemanticsNode): SemanticsNode? {
                    if (n.config.getOrNull(SemanticsProperties.TestTag) == label ||
                        n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return n
                    return n.children.firstNotNullOfOrNull(::find)
                }
                return find(root.semanticsOwner.rootSemanticsNode)
            }
            fun node(label: String) = requireNotNull(lookup(label)) { "未找到 $label" }
            fun capture(name: String) {
                val prefix = if (narrow) "narrow-" else ""
                val path = File("build/reports/mean-paper", "$prefix$name.png")
                path.parentFile!!.mkdirs()
                val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image))
                path.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                if (name == "27-motion") {
                    val bounds = node("mean_motion_preview").boundsInRoot
                    val left = bounds.left.toInt() + 8
                    val right = bounds.right.toInt() - 8
                    val top = bounds.top.toInt() + 6
                    val bottom = bounds.bottom.toInt() - 6
                    // Ignore the rounded group corners. Verify the actual two lines of ink, not just a test tag.
                    val rows = (top until bottom).filter { y ->
                        (left until right).count { x -> android.graphics.Color.green(image.getPixel(x, y)) < 200 } >= 5
                    }
                    assertTrue("动效示例应显示原文和回答", rows.size > 16 && rows.last() - rows.first() > 64)
                }
                image.recycle()
            }
            advance(10)
            assertEquals(text, desk.editor.target?.text.toString())
            capture("01-writing")
            assertTrue(node("mean_shortcut_toggle").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(30)
            for (key in listOf("mean_shortcut_menu", "mean_tool_BOLD", "mean_tool_page_CURSOR", "mean_tool_page_SYMBOLS")) {
                assertTrue(key, node(key).boundsInRoot.height > 0f)
            }
            capture("02-format")
            assertTrue(node("mean_tool_page_CURSOR").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(18)
            capture("03-cursor")
            desk.editor.dismissTools()
            advance(24)
            assertTrue(node("mean_handle").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(50)
            assertTrue(desk.toolsHome)
            assertTrue(node("mean_editor").boundsInRoot.bottom <= node("mean_handle").boundsInRoot.top + 1f)
            for (item in listOf("新纸", "文稿", "任务", "设置", "mean_answer_input")) {
                assertTrue(item, node(item).boundsInRoot.height > 0f)
            }
            capture("11-drawer")
            if (narrow) {
                desk.show(2, .94f)
                advance(60)
                assertEquals(2, desk.pane)
                capture("12-context")
                assertEquals(text, desk.paper.text)
                return
            }
            desk.questionDraft.value = "这一段的节奏如何？"
            desk.show(2, .94f)
            advance(65)
            assertEquals(2, desk.pane)
            assertTrue(node("mean_card_2").boundsInRoot.width > 0f)
            desk.updateQuestionOptions(desk.options.copy(contextHistory = false))
            advance(18)
            assertFalse(desk.questionOptions.contextHistory)
            assertTrue(desk.options.contextHistory)
            capture("12-context")
            desk.show(3, .94f)
            advance(22)
            assertEquals(3, desk.pane)
            capture("13-reading")
            desk.show(0, .94f)
            advance(70)
            assertEquals(0, desk.pane)
            for (frame in 1..120) {
                if (lookup("正在读取模型…") == null) break
                advance(2)
            }
            assertTrue(node("管理模型与用量").boundsInRoot.height > 0f)
            capture("14-model")
            assertTrue(node("管理模型与用量").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(24)
            capture("15-manage")
            activity.onBackPressedDispatcher.onBackPressed()
            advance(18)
            assertEquals(Page.WRITE, desk.page)
            assertEquals(0, desk.pane)
            assertEquals("这一段的节奏如何？", desk.questionDraft.value)
            desk.questionDraft.value = ""
            desk.closeSheet()
            advance(48)
            assertEquals(desk.options, desk.questionOptions)
            val start = text.indexOf("她把")
            desk.editor.target?.setSelection(start, text.length)
            desk.selectionAction("询问", start, text.length)
            advance(48)
            assertEquals(text.substring(start), desk.quote?.question)
            assertEquals(start until text.length, desk.editor.target?.quotedRange)
            assertTrue(node("mean_answer_send").boundsInRoot.height > 0f)
            assertTrue(desk.runs.isEmpty() && desk.paper.replies.isEmpty() && desk.pending == null)
            capture("06-quote")
            desk.quote = null
            val reply = Reply(question = text.substring(start), start = start, end = text.length, anchor = text.length,
                instruction = "把犹豫写进动作里。", text = "可以让手上的动作慢半拍。\n[替换原句]\n她把票角捋平，才将车票收进口袋。")
            desk.paper = desk.paper.copy(replies = listOf(reply))
            desk.show(1, .56f)
            advance(48)
            capture("07-answer")
            assertEquals(text, desk.paper.text)
            desk.closeSheet()
            advance(60)
            assertTrue(desk.editor.target?.quotedRange == null)
            assertEquals(reply.id, desk.active?.id)
            capture("08-inline")
            desk.openPage(Page.PERSONALITY)
            advance(20)
            capture("16-personality")
            desk.backToSource()
            desk.openPage(Page.APPEARANCE)
            advance(12)
            capture("18-settings")
            assertTrue(node("纸张与排版").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(12)
            capture("19-appearance")
            activity.onBackPressedDispatcher.onBackPressed()
            advance(14)
            for ((label, name) in listOf("键盘与手势" to "26-keys", "光标与动效" to "27-motion",
                "隐私与联网" to "28-privacy", "电脑连接" to "29-desktop", "高级设置" to "30-advanced")) {
                assertTrue(label, node(label).config[SemanticsActions.OnClick].action?.invoke() == true)
                advance(22)
                capture(name)
                activity.onBackPressedDispatcher.onBackPressed()
                advance(14)
            }
            activity.onBackPressedDispatcher.onBackPressed()
            advance(12)
            assertEquals(Page.WRITE, desk.page)
            desk.accept(reply, replace = true)
            advance(16)
            val rewritten = text.substring(0, start) + "她把票角捋平，才将车票收进口袋。"
            assertEquals(rewritten, desk.paper.text)
            assertEquals(rewritten.length, desk.paper.selection)
            assertEquals(rewritten, desk.editor.target?.text.toString())
            assertEquals("撤销", requireNotNull(desk.message).button)
            capture("09-replace")
            requireNotNull(desk.message).action()
            advance(8)
            assertEquals(text, desk.editor.target?.text.toString())
            assertTrue(desk.runs.isEmpty())
            desk.notice("已保存")
            assertNull(requireNotNull(desk.message).button)
            desk.message = null
            val sample = "# 南站\n\n## 迟来的信\n> 这是她第一次独自旅行。\n\n**末班车** 开走了。\n- 一张旧票\n- 一本 `日记`\n\n***\n\n天光微亮。"
            desk.applyRestored(desk.options.copy(theme = 3, motion = false),
                Paper(text = sample, selection = sample.length), resume = true)
            advance(24)
            capture("20-night-markdown")
            desk.openTools()
            advance(18)
            capture("21-night-deck")
            desk.closeSheet()
            desk.applyRestored(desk.options.copy(theme = 1), Paper(), resume = true)
            advance(20)
            capture("22-blank")
            desk.openPage(Page.LIBRARY)
            advance(24)
            capture("23-library")
            desk.backToSource()
            desk.openPage(Page.TASKS)
            advance(26)
            capture("24-tasks")
            desk.backToSource()
            desk.openPage(Page.SETUP)
            advance(22)
            capture("25-setup")
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }
}

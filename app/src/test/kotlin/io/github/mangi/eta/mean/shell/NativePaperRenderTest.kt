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
    @Test fun nativeDrawerAndQuotedQuestionLeaveThePaperUntouched() {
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
            fun node(label: String): SemanticsNode {
                fun find(n: SemanticsNode): SemanticsNode? {
                    if (n.config.getOrNull(SemanticsProperties.TestTag) == label ||
                        n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true) return n
                    return n.children.firstNotNullOfOrNull(::find)
                }
                return requireNotNull(find(root.semanticsOwner.rootSemanticsNode)) { "未找到 $label" }
            }
            fun capture(name: String) {
                val path = File("build/reports/mean-paper", "$name.png")
                path.parentFile!!.mkdirs()
                val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image))
                path.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                image.recycle()
            }
            advance(10)
            assertEquals(text, desk.editor.target?.text.toString())
            capture("01-writing")
            assertTrue(node("mean_handle").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(50)
            assertTrue(desk.toolsHome)
            assertTrue(node("mean_editor").boundsInRoot.bottom <= node("mean_handle").boundsInRoot.top + 1f)
            for (item in listOf("新纸", "文稿", "任务", "设置", "mean_answer_input")) {
                assertTrue(item, node(item).boundsInRoot.height > 0f)
            }
            capture("11-drawer")
            desk.closeSheet()
            advance(48)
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
            desk.page = Page.APPEARANCE
            advance(12)
            capture("18-settings")
            assertTrue(node("纸张与排版").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(12)
            capture("19-appearance")
            desk.page = Page.WRITE
            advance(12)
            desk.accept(reply, replace = true)
            advance(16)
            val rewritten = text.substring(0, start) + "她把票角捋平，才将车票收进口袋。"
            assertEquals(rewritten, desk.paper.text)
            assertEquals(rewritten.length, desk.paper.selection)
            assertEquals(rewritten, desk.editor.target?.text.toString())
            capture("09-replace")
            requireNotNull(desk.message).action()
            advance(8)
            assertEquals(text, desk.editor.target?.text.toString())
            assertTrue(desk.runs.isEmpty())
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
        }
    }
}

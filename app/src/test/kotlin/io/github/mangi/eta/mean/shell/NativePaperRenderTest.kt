package io.github.mangi.eta.mean.shell

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.engine.*
import io.github.mangi.eta.mean.library.LocalLibraryPapers
import io.github.mangi.eta.mean.mind.*
import io.github.mangi.eta.mean.time.LocalTaskEntries
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @Config(qualifiers = "zh-rCN-w850dp-h390dp-land-xhdpi")
    @Test fun landscapeKeepsTheSourceAndTheAnswerTogether() = render(false, "39-landscape")

    @Config(qualifiers = "zh-rCN-sw800dp-w800dp-h1100dp-port-xhdpi")
    @Test fun tabletPreservesTheWritingColumn() = render(false, "40-tablet")

    @Config(qualifiers = "zh-rCN-w320dp-h600dp-xhdpi")
    @Test fun largeTypeOnNarrowPaper() = render(false, "41-large-text", 1.3f)

    @Test fun maximumTypeKeepsControlsReachable() = render(false, "42-accessible", 2f)

    @Test fun restoredCoordinatesRequireTheSameRevisionAndNeverReplayApproval() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val desk = ViewModelProvider(controller.get())[Desk::class.java]
            val paper = Paper(id = "return-test", text = "窗前的两盏灯。", revision = 9, selection = 3)
            desk.applyRestored(PaperOptions(), paper, resume = true)
            desk.show(PaperCard.CONTEXT.code, .56f)
            desk.openPage(Page.APPEARANCE)
            desk.questionDraft.value = "未提交的问题"
            val saved = android.os.Bundle()
            PaperReturn.capture(desk).save(saved)
            val point = requireNotNull(PaperReturn.read(saved))
            assertEquals(setOf("paper", "paperRevision", "paperBlank", "paperPage", "paperCard", "paperEdge", "paperPosition"), saved.keySet())
            desk.switch(paper.copy(selection = 0, revision = 10))
            point.applyTo(desk)
            assertEquals(Page.WRITE, desk.page)
            assertEquals(0, desk.paper.selection)
            assertEquals(0f, desk.height, 0f)
            desk.switch(paper.copy(selection = 0))
            point.applyTo(desk)
            assertEquals(Page.APPEARANCE, desk.page)
            desk.backToSource()
            assertEquals(PaperCard.CONTEXT, desk.route.current)
            assertEquals(.56f, desk.height, .001f)
            assertEquals(paper.selection, desk.paper.selection)
            desk.switch(paper)
            point.copy(page = Page.PERMISSION).applyTo(desk)
            assertEquals(Page.WRITE, desk.page)
            assertNull(desk.pending)
            assertTrue(desk.startedCalls.isEmpty() && desk.questionDraft.value.isEmpty())
        } finally { controller.pause().stop().destroy() }
    }

    private fun render(narrow: Boolean, viewport: String? = null, fontScale: Float = 1f) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        val activity = controller.get()
        val text = "# 屋檐下的雨\n站台上已经没有人了。\n从这里看去，河面上只剩一盏灯。\n她把车票放回了口袋。"
        val manuscript = Paper(id = "station", text = text, title = "屋檐下的雨", selection = text.length)
        val day = localDay(System.currentTimeMillis())
        val memory = memoryFrom(manuscript, "车票夹在旧日记里。", Kind.FACT, Reach.PAGE, day)
        var stored = mindJson.encodeToString(MindState(day = day, memories = listOf(memory)))
        val failed = java.util.concurrent.atomic.AtomicBoolean(true)
        val mind = MeanMind(read = {
            if (failed.getAndSet(false)) throw java.io.IOException("synthetic unavailable storage")
            stored
        }, write = { stored = it })
        fun awaitMind(predicate: (MindState) -> Boolean) = runBlocking { withTimeout(5000) { mind.state.first(predicate) } }
        awaitMind { it.error.isNotEmpty() }
        val desk = ViewModelProvider(activity, viewModelFactory {
            initializer { Desk(activity.application, mind) }
        })[Desk::class.java]
        val papers = mutableStateOf(emptyList<Paper>())
        val modelData = mutableStateOf(ModelPanelData(EngineOptions(), ModelCatalog(emptyList(), null), emptyList()))
        val preview = mutableStateOf<CleanupPlan?>(null)
        val memories = mutableStateOf(false)
        try {
            desk.applyRestored(PaperOptions(discovered = true), manuscript, resume = true)
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            val view = ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale),
                        LocalModelPanelData provides modelData.value,
                        LocalLibraryPapers provides papers.value, LocalTaskEntries provides emptyList()) {
                        MeanRoot(desk) {}
                        if (memories.value) MindSettings(mind, manuscript,
                            Modifier.fillMaxSize().background(Ink.current.paper), showMemories = true)
                        preview.value?.let { plan ->
                            Box(Modifier.fillMaxSize().background(Ink.current.ink.copy(alpha = .22f)).padding(18.dp),
                                contentAlignment = Alignment.Center) {
                                CleanupContent(plan, { preview.value = null }) {
                                    preview.value = null
                                    desk.confirmCleanup(plan, it)
                                }
                            }
                        }
                    }
                }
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
                if (name == "45-examples" || name == "58-window") {
                    // The full-size artwork is decoded off the main thread, outside the Compose clock.
                    val until = System.nanoTime() + 10_000_000_000L
                    while (lookup("mean_window_ready") == null && System.nanoTime() < until) advance(2)
                    assertTrue(node("mean_window_ready").boundsInRoot.height > 0f)
                    advance(2)
                }
                val prefix = if (narrow) "narrow-" else ""
                val path = File("build/reports/mean-paper", "$prefix$name.png")
                path.parentFile!!.mkdirs()
                val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image))
                path.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                if (name == "22-blank") {
                    // No title, toolbar or handle is in this area. Check for both edges and a paper core.
                    val strokes = (image.height / 8 until image.height / 3).count { y ->
                        (2 until image.width / 3 - 4).any { x ->
                            android.graphics.Color.green(image.getPixel(x, y)) < 180 &&
                                android.graphics.Color.green(image.getPixel(x + 2, y)) > 220 &&
                                android.graphics.Color.green(image.getPixel(x + 4, y)) < 180
                        }
                    }
                    val input = desk.editor.target
                    assertTrue("新纸应有空心光标，焦点 ${input?.isFocused}，窗体 ${input?.hasWindowFocus()}，选区 ${input?.selectionStart}，滚动 ${input?.scrollY}，顶距 ${input?.paddingTop}，笔画 $strokes", strokes >= 18)
                }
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
            if (viewport != null) {
                if (viewport == "39-landscape") {
                    assertTrue(view.width > view.height)
                    desk.openTools()
                    advance(50)
                    assertTrue(node("mean_deck").boundsInRoot.height > 0)
                    for (control in listOf("mean_answer_input", "mean_answer_send")) {
                        assertTrue("横屏首屏应完整显示 $control", node(control).boundsInRoot.height >= 48f * activity.resources.displayMetrics.density - 1f)
                    }
                } else if (fontScale > 1f) {
                    desk.show(1, .94f)
                    advance(54)
                    assertTrue(node("mean_answer_input").boundsInRoot.height > 0f)
                    assertTrue(node("mean_menu").boundsInRoot.height >= 48f * activity.resources.displayMetrics.density)
                } else assertTrue(view.width >= 1500)
                capture(viewport)
                return
            }
            capture("01-writing")
            desk.editor.target?.requestFocus()
            desk.editor.openToolsForKeyboard()
            advance(8)
            assertTrue(node("mean_shortcut_toggle").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(30)
            capture("43-toolbox")
            assertTrue(node("mean_tool_page_FORMAT").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(24)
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
            assertFalse(desk.toolsHome)
            assertEquals(PaperCard.ANSWER, desk.route.current)
            assertTrue(node("mean_answer_input").boundsInRoot.height > 0f)
            assertTrue(node("mean_editor").boundsInRoot.bottom <= node("mean_handle").boundsInRoot.top + 1f)
            capture("11-drawer")
            assertTrue(node("mean_menu").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(46)
            assertEquals(Page.UTILITIES, desk.page)
            for (item in listOf("书桌", "文稿", "任务", "设置", "书写工具")) {
                assertTrue(item, node(item).boundsInRoot.height > 0f)
            }
            assertTrue(node("新纸").config.contains(SemanticsActions.OnClick))
            capture("44-utilities")
            if (!narrow) {
                for ((entry, name) in listOf("更多试写" to "45-examples", "手势" to "46-gestures", "关于 MEAN" to "47-about")) {
                    assertTrue(node(entry).config[SemanticsActions.OnClick].action?.invoke() == true)
                    advance(28)
                    capture(name)
                    if (entry == "更多试写") {
                        assertTrue(node("同一句，三种处境").config[SemanticsActions.OnClick].action?.invoke() == true)
                        advance(28)
                        assertEquals(Page.TYPING, desk.page)
                        capture("48-typing")
                        desk.backToSource()
                        advance(24)
                    }
                    assertTrue(node("mean_page_back").config[SemanticsActions.OnClick].action?.invoke() == true)
                    advance(26)
                    assertEquals(Page.UTILITIES, desk.page)
                }
            }
            desk.backToSource()
            advance(30)
            assertEquals(Page.WRITE, desk.page)
            assertEquals(.56f, desk.height, .001f)
            assertTrue(desk.runs.isEmpty() && desk.pending == null)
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
            advance(60)
            assertEquals(3, desk.pane)
            capture("13-reading")
            val discussion = Reply(chat = true, question = "车站在哪一段？", text = "第二段写到站台，下一段转向河面。")
            desk.paper = desk.paper.copy(replies = listOf(discussion))
            desk.readingDraft.value = "再看一次站台的描写"
            advance(30)
            assertEquals(4, desk.route.cards.size)
            assertTrue(node("mean_card_3").boundsInRoot.width > 0f)
            capture("31-reading-fourth")
            desk.reconcileCards(true)
            desk.reconcileCards(false)
            advance(45)
            assertEquals(PaperCard.CONTEXT, desk.route.current)
            assertEquals(discussion, desk.paper.replies.single())
            assertEquals("再看一次站台的描写", desk.readingDraft.value)
            desk.paper = desk.paper.copy(replies = emptyList())
            desk.show(0, .94f)
            advance(70)
            assertEquals(0, desk.pane)
            for (frame in 1..120) {
                if (lookup("正在读取模型…") == null) break
                advance(2)
            }
            assertTrue(node("查找模型").boundsInRoot.height > 0f)
            assertTrue(node("模型分工与预算").config.contains(SemanticsActions.OnClick))
            capture("14-model")
            val model = PrivateModel(id = "fixture", url = "https://example.invalid/v1", name = "纸面测试模型",
                secret = "fixture", wire = Wire.CHAT)
            modelData.value = ModelPanelData(EngineOptions(routes = mapOf(Lane.PRIMARY to model.id)),
                ModelCatalog(listOf(model.provider()), model.id), emptyList())
            advance(30)
            capture("34-model-ready")
            assertTrue(node("模型分工与预算").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(24)
            capture("15-manage")
            activity.onBackPressedDispatcher.onBackPressed()
            advance(18)
            assertEquals(Page.WRITE, desk.page)
            assertEquals(0, desk.pane)
            assertEquals("这一段的节奏如何？", desk.questionDraft.value)
            assertFalse(desk.questionOptions.contextHistory)
            capture("37-return")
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
            for ((route, name) in listOf("intent" to "49-intent", "answers" to "50-answers", "feedback" to "51-feedback", "log" to "52-summary")) {
                desk.openAnswerMenu(route)
                advance(28)
                assertEquals(route, desk.answerRoute)
                capture(name)
                assertTrue(node("mean_page_back").config[SemanticsActions.OnClick].action?.invoke() == true)
                advance(26)
                assertEquals(Page.WRITE, desk.page)
                assertEquals(text, desk.paper.text)
            }
            desk.closeSheet()
            advance(60)
            assertTrue(desk.editor.target?.quotedRange == null)
            assertEquals(reply.id, desk.active?.id)
            capture("08-inline")
            desk.openPage(Page.PERSONALITY)
            advance(20)
            capture("16-personality")
            mind.retry()
            val recovered = awaitMind { it.ready && !it.saving && it.error.isEmpty() }
            assertEquals(memory.id, recovered.memories.single().id)
            memories.value = true
            advance(24)
            capture("33-memory-saved")
            memories.value = false
            desk.backToSource()
            desk.openPage(Page.APPEARANCE)
            advance(28)
            capture("18-settings")
            assertTrue(node("纸面").config[SemanticsActions.OnClick].action?.invoke() == true)
            advance(28)
            capture("19-appearance")
            activity.onBackPressedDispatcher.onBackPressed()
            advance(14)
            for ((label, name) in listOf("书写与输入" to "26-keys", "动效与触感" to "27-motion",
                "隐私与联网" to "28-privacy", "连接电脑" to "29-desktop", "原生高级设置" to "30-advanced",
                "开始与权限" to "53-mode", "长期记忆与文风" to "54-memos", "自动学习" to "55-learning",
                "工具权限" to "56-tools", "文稿库与备份" to "57-access")) {
                assertTrue(label, node(label).config[SemanticsActions.OnClick].action?.invoke() == true)
                advance(28)
                capture(name)
                activity.onBackPressedDispatcher.onBackPressed()
                advance(14)
            }
            activity.onBackPressedDispatcher.onBackPressed()
            advance(12)
            assertEquals(Page.WRITE, desk.page)
            // Exercise the same direct-entry path as the writing strip and the settings search.
            for ((entry, name) in listOf(
                Setting.VOICE to "60-voice", Setting.SHORTCUTS to "61-strip", Setting.TEMPLATE to "62-template",
                Setting.PERSONA to "63-persona", Setting.DESCRIPTION to "64-description", Setting.SIGNALS to "65-signals",
                Setting.WHY to "66-why", Setting.LEARNED to "67-learned", Setting.REVIEW to "68-review",
                Setting.MIND_BACKUP to "69-mind-backup", Setting.FEEDBACK to "70-learning-feedback",
            )) {
                desk.writingSettingsRequested = entry.name
                desk.openPage(Page.APPEARANCE)
                advance(30)
                assertTrue(entry.title, node(entry.title).boundsInRoot.height > 0f)
                capture(name)
                assertTrue(node("mean_page_close").config[SemanticsActions.OnClick].action?.invoke() == true)
                advance(24)
                assertEquals(Page.WRITE, desk.page)
                assertEquals(text, desk.paper.text)
                assertEquals(0f, desk.height, 0f)
            }
            desk.openReader()
            advance(24)
            val deadline = System.nanoTime() + 5_000_000_000L
            while (lookup("正在排版…") != null && System.nanoTime() < deadline) advance(2)
            assertNull(lookup("正在排版…"))
            capture("71-reader")
            activity.onBackPressedDispatcher.onBackPressed()
            advance(24)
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
            val mixed = desk.paper.adopt(text.length, text.length, "窗上的雾又浓了。", reply)
            val edited = mixed.insert(text.length + 3, text.length + 4, "水汽")
            val clean = edited.adopt(edited.text.length, edited.text.length, "她抬起头。", reply)
            desk.paper = clean
            advance(10)
            val plan = clean.cleanupPlan()
            preview.value = plan
            advance(16)
            capture("35-cleanup")
            preview.value = null
            desk.confirmCleanup(plan, plan.defaults)
            assertEquals(edited.text, desk.paper.text)
            assertTrue(desk.paper.replies.isEmpty())
            requireNotNull(desk.message).action()
            assertEquals(clean.text, desk.paper.text)
            assertEquals(clean.origins, desk.paper.origins)
            desk.message = null
            advance(24)
            capture("36-cleanup-undo")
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
            desk.applyRestored(desk.options.copy(theme = 4, motion = false), manuscript, resume = true)
            advance(28)
            capture("38-oled")
            desk.applyRestored(desk.options.copy(theme = 1), Paper(), resume = true)
            advance(20)
            assertNull(lookup("mean_shortcuts"))
            assertNull(lookup("mean_shortcut_toggle"))
            assertNull(lookup("mean_menu"))
            capture("22-blank")
            desk.openTools()
            advance(38)
            capture("58-window")
            desk.closeSheet()
            advance(24)
            desk.listenOnly()
            advance(24)
            capture("59-listening")
            desk.resumeListeningMode()
            advance(16)
            desk.openPage(Page.LIBRARY)
            advance(24)
            capture("23-library")
            desk.backToSource()
            advance(18)
            papers.value = listOf(manuscript, Paper(id = "window", title = "给月亮留扇窗", text = "她在起雾的车窗上擦了两个圆。"),
                Paper(id = "collection", book = "南站", chapter = 3, title = "站台上那盏一直没有熄灭的灯和一封尚未寄出的长信", text = "一班车驶过。"))
            desk.openPage(Page.LIBRARY)
            advance(32)
            capture("32-library-results")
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

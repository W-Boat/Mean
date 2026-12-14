package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.library.label
import io.github.mangi.eta.mean.library.PaperReader
import io.github.mangi.eta.mean.library.LibraryScreen
import io.github.mangi.eta.mean.time.TaskCenter

private const val WINDOW = "她在起雾的车窗上擦了两个圆。"
private const val QUESTION = "如果一个人失去了全部记忆，他还是原来的那个人吗？"
private const val MARKDOWN = "# 沿海慢车\n\n> 她在玻璃上画了一扇窗。\n\n## 车窗边\n\n**月亮**落在两个圆中间。\n\n- [x] 写下开头\n- [ ] 留一句对白\n\n| 站点 | 到达 |\n| --- | --- |\n| 海岸 | 18:30 |\n| 灯塔 | 19:15 |"

/** A sample never sends a message. The suggested question is an editable draft. */
internal fun Desk.tryWriting(text: String, title: String = "给月亮留扇窗", ask: String = "", solo: Boolean? = null, read: Boolean = false) {
    val from = page
    val token = sheetCommand
    val last = paper.id.takeUnless { paper.text.isBlank() && paper.replies.isEmpty() && !withAttachments } ?: previous
    leave {
        if (page != from || token != sheetCommand) return@leave
        if (solo != null && options.quiet != solo) configure(options.copy(quiet = solo))
        switch(Paper(text = text, selection = text.length, revision = 1, title = title, privateEdits = options.quiet))
        previous = last
        changed()
        if (solo == false) observePause(rehearsal = true)
        if (read) openReader()
        else if (ask.isNotBlank()) { questionDraft.value = ask; focusChat = true; show() }
    }
}

@Composable
internal fun LeafPages(desk: Desk, motion: Boolean) {
    val colors = Ink.current
    val route = desk.page
    val rounded = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    var pull by remember { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxSize().background(colors.paper), contentAlignment = Alignment.BottomCenter) {
        Column(Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(top = 18.dp).fillMaxHeight()
            .graphicsLayer { if (motion) translationY = pull.coerceAtLeast(0f) }
            .shadow(if (desk.options.glass) 16.dp else 1.dp, rounded).background(colors.paper)
            .testTag("mean_page_${route.name}"), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.height(44.dp).widthIn(max = 360.dp).fillMaxWidth(.7f).testTag("mean_page_handle")
                .semantics { contentDescription = "收起" }.clickable(role = Role.Button) { desk.closePages() }
                .pointerInput(desk, route) {
                    detectVerticalDragGestures(onDragStart = { pull = 0f }, onDragCancel = { pull = 0f }, onDragEnd = {
                        if (pull > 244.dp.toPx() && desk.draft == null) desk.configure(desk.options.copy(quiet = true))
                        if (pull > 28.dp.toPx()) desk.closePages()
                        pull = 0f
                    }) { _, dy -> pull = (pull + dy).coerceAtLeast(0f) }
                }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(44.dp, 3.dp).background(colors.ink.copy(.42f), RoundedCornerShape(2.dp)))
            }
            val full = Modifier.fillMaxSize()
            Box(Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth()) {
                when (route) {
                    Page.LIBRARY -> LibraryScreen(desk.library, desk.paper, desk::switch, desk::backToSource, full,
                        onPurge = desk::forgetPaper, onImported = desk.files::refresh,
                        onCurrentUpdated = { if (desk.paper.id == it.id) desk.paper = it })
                    Page.TASKS -> TaskCenter(desk.paper, { id -> desk.leave { desk.load(id) } }, desk.taskId, full,
                        onBack = desk::backToSource, initialDraft = desk.taskDraft, onDraftConsumed = { desk.taskDraft = "" },
                        workbench = { NativeTasks(desk) })
                    Page.PERSONALITY -> CompanionSettings(desk)
                    Page.APPEARANCE -> Options(desk)
                    Page.READER -> PaperReader(desk.paper, full, desk::backToSource, desk::closePages)
                    Page.ANSWER_MENU -> AnswerMenuPage(desk, full)
                    Page.SETUP -> SettingsFrame("工具与权限", desk::backToSource) { Setup(desk) }
                    Page.DESKTOP -> SettingsFrame("连接电脑", desk::backToSource) { DesktopPanel(desk) }
                    else -> UtilityPage(desk, route)
                }
            }
            PageDock(desk)
        }
    }
}

@Composable
private fun UtilityPage(desk: Desk, route: Page) {
    val colors = Ink.current
    val title = when (route) {
        Page.UTILITIES -> "工具与设置"
        Page.GESTURES -> "手势"
        Page.EXAMPLES -> "试写"
        Page.TYPING -> "输入预览"
        Page.ABOUT -> "关于 MEAN"
        else -> "思想回顾"
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).semantics { contentDescription = "返回" }.testTag("mean_page_back")
                .clickable(role = Role.Button) { desk.backToSource() }, contentAlignment = Alignment.Center) { LeafIcon("back") }
            Label(title, Modifier.weight(1f), 19, strong = true)
            Box(Modifier.size(48.dp).semantics { contentDescription = "收起" }.clickable(role = Role.Button) { desk.closePages() },
                contentAlignment = Alignment.Center) { LeafIcon("close") }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 28.dp)) {
            when (route) {
                Page.UTILITIES -> {
                    LeafGroup(Modifier.testTag("mean_native_drawer")) {
                        LeafMenu("文稿", "book", desk.paper.label()) { desk.navigate(Page.LIBRARY) }
                        LeafMenu("任务", "task") { desk.navigate(Page.TASKS) }
                        LeafMenu("设置", "gear") { desk.navigate(Page.APPEARANCE) }
                        LeafMenu("书写工具", "tool") { desk.toolboxPending = true; desk.closePages() }
                    }
                    LeafGroup {
                        LeafMenu("我的伙伴", "moon", if (desk.options.quiet) "独处" else "陪伴方式与记忆") { desk.openCompanion() }
                        LeafMenu("更多试写", "edit") { desk.openExamples() }
                        LeafMenu("手势", "help") { desk.openGestures() }
                        LeafMenu("关于 MEAN", "line") { desk.openAbout() }
                    }
                    if (desk.paper.replies.isNotEmpty() || desk.paper.origins.isNotEmpty() || desk.transient != null)
                        LeafMenu("清除本篇 AI 内容", "trash", "先看预览，手改保留。") { desk.openCleanup() }
                    if (desk.failure) Action("重试保存") { desk.flush(force = true) }
                    desk.previous?.takeIf { desk.paper.text.isEmpty() }?.let { id -> LeafMenu("继续上篇", "resume") { desk.leave { desk.load(id) } } }
                    LeafMenu("新纸", "add") { desk.quickEntry(QuickEntry.WRITE) }
                }
                Page.EXAMPLES -> {
                    MoonScene(Modifier.fillMaxWidth()) { desk.tryWriting(WINDOW) }
                    Label("输入 @，写「接一句短的」后回车。右滑蓝字留下，左滑换一句。另起一行写「她没吭声。」，停一停。",
                        Modifier.padding(vertical = 12.dp), 14, colors.muted)
                    LeafGroup {
                        LeafMenu("等等月亮", detail = "“月亮为什么总跟着我？” · 三种回答") {
                            desk.tryWriting("“月亮为什么总跟着我？”", "等等月亮", "给我三种回答")
                        }
                        LeafMenu("换你问我", detail = "继续追问「反过来呢？」") { desk.tryWriting("$WINDOW\n“另一个呢？”\n她没吭声。\n鼻尖贴到了玻璃上。", ask = "换你问我") }
                        LeafMenu("同一句，三种处境", detail = "独立设问、小说对白、独写") { desk.openTyping() }
                        LeafMenu("试读 Markdown", detail = "标题、引用、待办与表格") { desk.tryWriting(MARKDOWN, "沿海慢车", read = true) }
                    }
                    Label("每次试写都另开新纸。问题会留在输入框，确认后才发送。", size = 14, color = colors.muted)
                }
                Page.TYPING -> {
                    Sample(QUESTION)
                    LeafGroup {
                        LeafMenu("独立问句", detail = "停笔后试着问一句，不会写入正文。") { desk.tryWriting(QUESTION, "独立问句", solo = false) }
                        LeafMenu("在引号里", detail = "小说对白不主动靠近。") { desk.tryWriting("她问：“$QUESTION”", "在引号里", solo = false) }
                        LeafMenu("独处试写", detail = "不开检测，不生成学习记录。") { desk.tryWriting(QUESTION, "独处试写", solo = true) }
                    }
                    Label("这些试写会切换独处状态。停笔后按陪伴设置在本机判断。点按出现的蓝色光标可查看问题，确认后才发送。", size = 14, color = colors.muted)
                }
                Page.ABOUT -> {
                    Label("MEAN", size = 26, strong = true)
                    Sample("把下一句，留给你。")
                    LeafMenu("从一个场景试起", "edit") { desk.openExamples() }
                    var license by rememberSaveable { mutableStateOf(false) }
                    LeafMenu("字体许可", if (license) "up" else "down", "Noto Serif CJK Bold · SIL OFL 1.1") { license = !license }
                    if (license) {
                        val resources = LocalContext.current.resources
                        Label(remember(resources) { resources.openRawResource(R.raw.mean_page_license).bufferedReader().use { it.readText() } }, size = 14)
                    }
                }
                Page.GESTURES -> {
                    GestureList("在纸上", "输入 @，回车" to "提问", "空指令退格" to "还原 @", "右滑蓝字" to "留下",
                        "左滑、深左滑" to "换一句、略过", "轻点、长按蓝字" to "详情、追问", "继续书写" to "自动让开")
                    GestureList("在底边", "轻点、长按" to "回答、文稿", "上下拖动" to "调节高度", "向下深拉" to "独处",
                        "横滑、点邻页" to "翻卡", "轻点下方圆点" to "切换卡片")
                    GestureList("外接键盘", "Alt + M" to "展开或收起", "Alt + H" to "文稿", "Alt + K" to "书写工具", "Alt + J" to "提问", "Alt + ← / →" to "翻卡", "Esc" to "返回上一级")
                    LeafButton("试写", Modifier.fillMaxWidth()) { desk.openExamples() }
                }
                Page.ECHOES -> {
                    if (desk.echoes.isEmpty()) Label("没有找到相关的旧稿。试试另一段文字。", color = colors.muted)
                    for (candidate in desk.echoes) {
                        val day = java.time.Instant.ofEpochMilli(candidate.updatedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                        LeafMenu(candidate.label(), "paper", "$day · ${candidate.text.take(150)}") { desk.leave { desk.load(candidate.id) } }
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun GestureList(title: String, vararg rows: Pair<String, String>) {
    Label(title, Modifier.padding(top = 12.dp), 17, strong = true)
    LeafGroup {
        for ((gesture, effect) in rows) Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(gesture, Modifier.weight(1f), 15)
            Label(effect, Modifier.widthIn(max = 135.dp), 14, Ink.current.muted)
        }
    }
}

@Composable
private fun Sample(text: String) {
    BasicText(text, Modifier.padding(vertical = 20.dp), style = TextStyle(color = Ink.current.ink, fontFamily = PageFont,
        fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 31.5.sp, letterSpacing = .648.sp))
}

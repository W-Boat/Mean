package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import android.os.PowerManager
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.editor.Departure
import io.github.mangi.eta.mean.editor.PaperStyle
import io.github.mangi.eta.mean.editor.PaperInput
import io.github.mangi.eta.mean.editor.ShortcutPreferences
import io.github.mangi.eta.mean.library.LibraryTransfer
import io.github.mangi.eta.mean.library.Publication
import io.github.mangi.eta.mean.library.PublicationScreen
import io.github.mangi.eta.mean.mind.MindSettings
import io.github.mangi.eta.mean.mind.Presence
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class Setting(val title: String, val terms: String = "") {
    HOME("设置"),
    TYPE("纸面", "纸张与排版 主题 暖纸 白纸 纸白 青灰 青纸 雾白 茶夜 墨黑 纯黑 OLED 系统 字体 宋体 楷体 衬线 字号 行高 缩进 段落 页边距 显示文稿栏 字数 标题 试读 全屏预览 面板材质"),
    KEYS("书写与输入", "键盘与手势 输入法 快捷栏 符号 引号 打字机 专注 补齐 补全 Markdown @"),
    VOICE("语音与手写", "转写 听写 输入"), SHORTCUTS("编排快捷键", "自定义快捷栏 排序 固定 推荐 工具栏"),
    TEMPLATE("自定义模板"), GESTURES("操作手势"), EXAMPLES("试写与引导"), TYPING("输入情境"),
    MOTION("动效与触感", "光标与动效 呼吸 动态效果 伙伴色 消弭 退格 尘化 粉碎 收墨 隐藏 速度 触觉"),
    MODEL("模型分工与预算", "模型与服务 输出长度 服务商 配置 快答 深研 用量"),
    MIND("我的伙伴", "记忆与偏好 人格 陪伴"), MODE("陪伴方式", "开始与权限 自动 全时段 独处 仅召唤 停笔 私密"),
    MEMOS("长期记忆与文风", "管理记忆 文风拟合"), LEARNING("自动学习", "采样 学习范围"), LEARNED("偏好与出处"),
    DESCRIPTION("补充描述"), SIGNALS("符号与意图", "唤醒 @"), WHY("刚才为什么出现", "时机"),
    PERSONA("人格与记忆", "伙伴名字与表达"), REVIEW("思想回顾", "便笺"), MIND_BACKUP("备份与恢复", "人格 记忆"),
    FEEDBACK("学习与反馈"),
    TOOLS("工具与权限", "开始 通知 附件 资料与共读 提醒 自动发送"),
    PRIVACY("隐私与联网", "独处 独写 完全离线 作品 关联 临时指令 默认参考范围 附近正文 本稿讨论 作品资料 上下文 自动发送"),
    DESKTOP("连接电脑", "电脑连接 局域网 书桌 浏览器 配对"),
    BACKUP("文稿库与备份", "备份与导出 导入 恢复 存取 长图 分享"),
    ADVANCED("原生高级设置", "网页面板 内置 Web Eta 原生 完整任务工作台"),
}

// A shortcut can enter directly, or from a search, or via the keyboard page.
// Only route identifiers and a bounded settings query belong in the saved state.
internal data class SettingsRoute(val path: List<Setting> = listOf(Setting.HOME), val search: String? = null) {
    val current get() = path.last()
    fun visit(next: Setting) = if (current == next) this else copy(path = path + next)
    fun back(): SettingsRoute? = when {
        path.size > 1 -> copy(path = path.dropLast(1))
        search != null -> copy(search = null)
        else -> null
    }
    fun saved() = listOf(if (search == null) "" else "search", search.orEmpty()) + path.map { it.name }

    companion object {
        fun restore(values: List<String>): SettingsRoute {
            val path = values.drop(2).map { name -> Setting.entries.find { it.name == name } ?: return SettingsRoute() }
            if (path.isEmpty()) return SettingsRoute()
            return SettingsRoute(path, values[1].take(60).takeIf { values[0] == "search" && path.first() == Setting.HOME })
        }
        val saver = listSaver<SettingsRoute, String>(save = { it.saved() }, restore = { restore(it) })
    }
}

internal fun PaperOptions.presenceName(presence: Presence) = if (quiet) "独处" else presence.label

@Composable
internal fun CompanionSettings(desk: Desk) = Options(desk, companion = true)

@Composable
internal fun Options(desk: Desk, companion: Boolean = false) {
    val entry = when {
        companion -> Setting.MIND
        desk.modelSettingsRequested || desk.addModelRequested -> Setting.MODEL
        else -> Setting.entries.find { it.name == desk.writingSettingsRequested } ?: Setting.HOME
    }
    var route by rememberSaveable(stateSaver = SettingsRoute.saver) { mutableStateOf(SettingsRoute(listOf(entry))) }
    val page = route.current
    val searching = route.search != null
    val focus = LocalFocusManager.current
    val state = rememberSaveableStateHolder()
    fun visit(next: Setting) {
        focus.clearFocus()
        when (next) {
            Setting.GESTURES -> desk.openGestures()
            Setting.EXAMPLES -> desk.openExamples()
            Setting.TYPING -> desk.openTyping()
            else -> route = route.visit(next)
        }
    }
    // Requests from an already visible model panel keep its parent stack.
    var receivedEntry by remember { mutableStateOf(false) }
    LaunchedEffect(entry) {
        if (!companion && entry != Setting.HOME) {
            desk.modelSettingsRequested = false
            desk.writingSettingsRequested = ""
            if (entry in listOf(Setting.GESTURES, Setting.EXAMPLES, Setting.TYPING)) {
                if (!receivedEntry) route = SettingsRoute()
                visit(entry)
            } else route = if (receivedEntry) route.visit(entry) else SettingsRoute(listOf(entry))
        }
        receivedEntry = true
    }
    fun back() {
        focus.clearFocus()
        val previous = route.back()
        route = previous ?: if (companion) SettingsRoute(listOf(Setting.MIND)) else SettingsRoute()
        if (previous == null) desk.backToSource()
    }
    BackHandler(page != Setting.HOME || searching, ::back)
    val colors = Ink.current
    val background = settingsBackground()
    val indication = LocalIndication.current
    val base = MiuixTheme.colorScheme
    val theme = remember(base, background) { base.copy(surface = background, background = background) }
    MiuixTheme(colors = theme) {
        CompositionLocalProvider(LocalIndication provides indication) {
            state.SaveableStateProvider(page.name) {
                when (page) {
                    Setting.TYPE -> PaperAppearance(desk, ::back)
                    Setting.BACKUP -> Box(Modifier.fillMaxSize().background(colors.paper)) { BackupSettings(desk, ::back) }
                    else -> SettingsFrame(page.title, ::back,
                        search = if (page == Setting.HOME && !searching) ({ route = route.copy(search = "") }) else null,
                        compact = searching && page == Setting.HOME,
                        about = if (page == Setting.HOME && !searching) ({ desk.openAbout() }) else null) {
                        when (page) {
                            Setting.HOME -> SettingsIndex(desk, searching, route.search.orEmpty(), { route = route.copy(search = it) }) { target ->
                                if (target == Setting.BACKUP) desk.leave {
                                    if (desk.page == Page.APPEARANCE && route.current == Setting.HOME) visit(target)
                                } else visit(target)
                            }
                            Setting.MIND, Setting.MODE, Setting.MEMOS, Setting.LEARNING, Setting.LEARNED,
                            Setting.DESCRIPTION, Setting.SIGNALS, Setting.WHY, Setting.PERSONA, Setting.REVIEW,
                            Setting.MIND_BACKUP, Setting.FEEDBACK -> MindSettings(desk.mind, desk.paper, Modifier.fillMaxSize(),
                                desk = desk, page = page, visit = ::visit, back = ::back)
                            Setting.TOOLS -> Setup(desk, modelSettings = { visit(Setting.MODEL) },
                                memory = { visit(Setting.MIND) }, back = ::back)
                            Setting.DESKTOP -> DesktopPanel(desk)
                            Setting.MODEL -> ModelSettings(desk)
                            Setting.SHORTCUTS, Setting.TEMPLATE -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .padding(horizontal = 18.dp).padding(bottom = 24.dp)) {
                                ShortcutPreferences(desk.vault, expandedInitially = true, newTemplate = page == Setting.TEMPLATE,
                                    visible = desk.options.shortcuts, onVisibility = { desk.configure(desk.options.copy(shortcuts = it)) },
                                    onTemplateClose = if (page == Setting.TEMPLATE) ::back else null)
                            }
                            else -> PreferenceList(desk, page, ::visit)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupSettings(desk: Desk, back: () -> Unit) {
    val holder = rememberSaveableStateHolder()
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    val exporting = exportId == desk.paper.id
    holder.SaveableStateProvider(if (exporting) "preview" else "transfer") {
        if (exporting) {
            val paper = desk.paper
            val edition = remember(paper) { Publication(listOf(paper), "") }
            PublicationScreen(edition, Modifier.fillMaxSize()) { exportId = null }
        } else LibraryTransfer(desk.library, Modifier.fillMaxSize(), back,
            onExport = { exportId = desk.paper.id }, onImported = { desk.files.refresh(); back() })
    }
}

@Composable
internal fun settingsBackground() = Ink.current.paper

/** MeanRoot consumes the insets. Keep the same return target even when the IME changes height. */
@Composable
internal fun SettingsFrame(title: String, back: () -> Unit, search: (() -> Unit)? = null,
                           compact: Boolean = false, about: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    Column(Modifier.fillMaxSize().background(settingsBackground())) {
        if (about != null) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 20.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Label(title, Modifier.weight(1f).semantics { heading() }, size = 22, strong = true)
            if (search != null) HeaderIcon(MiuixIcons.Symbol.Search, "搜索设置", search)
            Action("关于 MEAN", chosen = true, click = about)
        } else SettingsTitle(if (compact) "搜索设置" else title, {
            if (dispatcher?.hasEnabledCallbacks() == true) dispatcher.onBackPressed() else back()
        }, search)
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

internal val LocalClosePages = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun SettingsTitle(title: String, back: () -> Unit, search: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).testTag("mean_page_back").semantics { contentDescription = "返回" }
            .clickable(role = Role.Button, onClick = back), contentAlignment = Alignment.Center) { LeafIcon("back") }
        Label(title, Modifier.weight(1f).semantics { heading() }, size = 19, strong = true)
        if (search != null) HeaderIcon(MiuixIcons.Symbol.Search, "搜索设置", search)
        LocalClosePages.current?.let { close ->
            Box(Modifier.size(48.dp).clip(CircleShape).testTag("mean_page_close").semantics { contentDescription = "收起" }
                .clickable(role = Role.Button, onClick = close), contentAlignment = Alignment.Center) { LeafIcon("close") }
        }
    }
}

@Composable
private fun HeaderIcon(icon: VariableSymbol, description: String, click: () -> Unit) {
    Box(Modifier.size(PaperRhythm.target).clip(CircleShape).clickable(role = Role.Button, onClick = click), Alignment.Center) {
        Icon(painter = rememberSymbolPainter(icon), contentDescription = description,
            modifier = Modifier.size(23.dp), tint = Ink.current.ink)
    }
}

@Composable
internal fun SettingsGroup(title: String = "", content: @Composable ColumnScope.() -> Unit) {
    if (title.isNotBlank()) {
        Label(title, Modifier.padding(start = 2.dp, top = 6.dp).semantics { heading() }, size = 17, strong = true)
    }
    LeafGroup(content = content)
}

@Composable
internal fun SettingsHint(value: String) {
    Label(value, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), size = 13, color = Ink.current.muted)
}

@Composable
internal fun SettingRow(title: String, status: String = "", action: () -> Unit) = LeafMenu(title, detail = status, click = action)

internal val settingGroups = listOf(
    listOf(Setting.TYPE to "paper", Setting.KEYS to "edit", Setting.MOTION to "layers"),
    listOf(Setting.MIND to "moon", Setting.MODE to "", Setting.MEMOS to "person", Setting.LEARNING to "line"),
    listOf(Setting.MODEL to "layers", Setting.TOOLS to "shield", Setting.DESKTOP to "pc"),
    listOf(Setting.BACKUP to "archive", Setting.ADVANCED to "gear", Setting.GESTURES to "ask", Setting.EXAMPLES to "book"),
)

private fun Setting.menuTitle() = when (this) {
    Setting.MODE -> "开始与权限"
    Setting.MODEL -> "模型与预算"
    Setting.TOOLS -> "工具权限"
    else -> title
}

@Composable
private fun SettingsIndex(desk: Desk, searching: Boolean, query: String, find: (String) -> Unit, open: (Setting) -> Unit) {
    val offline by desk.engine.offline.collectAsState()
    val mind by desk.mind.state.collectAsState()
    val p = desk.options
    val term = query.trim()
    val visible = remember(term) {
        if (term.isEmpty()) settingGroups else {
            val icons = settingGroups.flatten().toMap()
            listOf(Setting.entries.filter { it != Setting.HOME && "${it.menuTitle()} ${it.title} ${it.terms}".contains(term, true) }
                .map { it to icons[it].orEmpty() }).filter { it.isNotEmpty() }
        }
    }
    val native = remember(term, offline) { if (term.isEmpty()) emptyList() else EtaSection.entries.filter {
        (!offline || it == EtaSection.PERMISSIONS) && it.matches(term)
    } }
    val openNative = rememberEtaLauncher(desk)
    val indexScroll = rememberScrollState()
    val resultsScroll = key(term) { rememberScrollState() }
    Column(Modifier.fillMaxSize()) {
        if (searching) {
            val field = remember { FocusRequester() }
            var requestFocus by rememberSaveable { mutableStateOf(true) }
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Entry(query, "搜索设置", Modifier.weight(1f).focusRequester(field)) {
                    find(it.substringBefore('\n').take(60))
                }
                if (query.isNotEmpty()) Action("清空") { find(""); field.requestFocus() }
            }
            LaunchedEffect(field) {
                if (requestFocus) field.requestFocus()
                requestFocus = false
            }
        }
        key(searching) {
            val scroll = if (searching) resultsScroll else indexScroll
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                if (visible.isEmpty() && native.isEmpty()) SettingsHint("没有匹配的设置，试试「字体」或「键盘」。")
                @Composable fun section(rows: List<Pair<Setting, String>>) {
                    LeafGroup {
                        for ((item, icon) in rows) {
                            val status = when (item) {
                                Setting.TYPE -> "${paperName(p.theme)}，${p.font.toInt()} 号字"
                                Setting.KEYS -> "快捷栏、语音与专注"
                                Setting.MIND -> p.presenceName(mind.presence)
                                Setting.MEMOS -> if (mind.learn && mind.enabled(desk.paper)) "自动提炼偏好" else "学习已暂停"
                                Setting.LEARNING -> if (mind.learn) "自动学习本机偏好" else "已关闭"
                                else -> ""
                            }
                            LeafMenu(item.menuTitle(), icon, status) { open(item) }
                        }
                        if (term.isEmpty() && rows.any { it.first == Setting.DESKTOP })
                            LeafSwitch("完全离线", offline, "本机普通提醒不受影响。", change = desk::offline)
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 690.dp && visible.size == 4) Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        Column(Modifier.weight(1f)) { section(visible[0]); section(visible[1]) }
                        Column(Modifier.weight(1f)) { section(visible[2]); section(visible[3]) }
                    } else Column { visible.forEach { section(it) } }
                }
                if (term.isEmpty()) {
                    LeafMenu(Setting.PRIVACY.title, "shield", if (p.automaticSend) "已授权自动发送" else "默认参考范围与自动发送") {
                        open(Setting.PRIVACY)
                    }
                }
                if (native.isNotEmpty()) SettingsGroup("Eta 原生设置") {
                    native.forEach { item -> SettingRow(item.title) { openNative(item) } }
                }
            }
        }
    }
}

@Composable
private fun PreferenceList(desk: Desk, page: Setting, open: (Setting) -> Unit) {
    val p = desk.options
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        when (page) {
            Setting.KEYS -> {
                LeafGroup {
                    LeafSwitch("自动聚焦", p.autoFocus, "打开时聚焦正文并唤起键盘。") { desk.configure(desk.options.copy(autoFocus = it)) }
                    LeafSwitch("快捷输入栏", p.shortcuts, "书写或选择文字时出现。") { desk.configure(desk.options.copy(shortcuts = it)) }
                    LeafMenu(Setting.SHORTCUTS.title, detail = "符号、格式和自定义模板。") { open(Setting.SHORTCUTS) }
                    LeafSwitch("打字机模式", p.typewriter) { desk.configure(desk.options.copy(typewriter = it)) }
                    LeafSwitch("成对符号", p.autoPairs) { desk.configure(desk.options.copy(autoPairs = it)) }
                    LeafSwitch("把 @ 当普通字符", p.literal) { desk.configure(desk.options.copy(literal = it)) }
                }
                LeafGroup {
                    LeafMenu("语音与手写", "voice", "先核对文字，再放进正文。") { open(Setting.VOICE) }
                    LeafMenu("输入情境", detail = "同一个问题的三种处理方式。") { open(Setting.TYPING) }
                    LeafMenu("阅读当前稿") { desk.openReader() }
                }
                SettingsGroup("输入与补全") {
                    LeafSwitch("专注当前段落", p.focus) { desk.configure(desk.options.copy(focus = it)) }
                    LeafSwitch("对话回车时跳出引号", p.dialogueEnter) { desk.configure(desk.options.copy(dialogueEnter = it)) }
                    LeafSwitch("Markdown 符号补全", p.markdownPairs) { desk.configure(desk.options.copy(markdownPairs = it)) }
                    LeafSwitch("Markdown 即时排版", p.markdown) { desk.configure(desk.options.copy(markdown = it)) }
                    LeafSwitch("滑动升降键盘", p.dragKeyboard, "沿快捷栏或纸面右侧上下滑动。") { desk.configure(desk.options.copy(dragKeyboard = it)) }
                    LeafMenu("操作手势", "ask") { open(Setting.GESTURES) }
                }
            }
            Setting.VOICE -> VoiceAndHandwriting(desk)
            Setting.MOTION -> MotionPreferences(desk)
            Setting.PRIVACY -> {
                val offline by desk.engine.offline.collectAsState()
                val mind by desk.mind.state.collectAsState()
                SettingsGroup("写作方式") {
                    LeafSwitch("独处", p.quiet, "暂停自动回应、学习和联想，重启后仍生效。") { desk.configure(desk.options.copy(quiet = it)) }
                    if (desk.paper.privateEdits) SettingsHint("本稿含独处时的内容。恢复陪伴后，仍不自动学习、归书或在后台引用本稿。")
                    SettingRow("陪伴方式", p.presenceName(mind.presence)) { open(Setting.MODE) }
                }
                SettingsGroup("联网") {
                    NetworkPreferences(desk, offline)
                }
                SettingsGroup("默认参考范围") {
                    LeafSwitch("附近正文", p.contextLocal, "光标或原句前后的段落") { desk.configure(desk.options.copy(contextLocal = it)) }
                    LeafSwitch("本稿讨论", p.contextHistory, "这篇文稿里最近的提问与回答") { desk.configure(desk.options.copy(contextHistory = it)) }
                    LeafSwitch("作品资料", p.contextBook, "同一作品下的人物与设定") { desk.configure(desk.options.copy(contextBook = it)) }
                }
                SettingsHint("如需临时调整，在回答卡向左滑到${PaperCard.CONTEXT.label}。那里的改动只用于下一次提问。")
                SettingsGroup("文稿处理") {
                    LeafSwitch("自动关联作品", p.autoBook) { desk.configure(desk.options.copy(autoBook = it)) }
                    SettingsHint("临时指令不写进正文，也不随文稿导出。")
                }
            }
            Setting.ADVANCED -> {
                val native = rememberEtaLauncher(desk)
                LeafGroup {
                    LeafMenu("服务商与分工") { open(Setting.MODEL) }
                    LeafMenu("语音与手写") { open(Setting.VOICE) }
                    LeafMenu("工具与权限") { open(Setting.TOOLS) }
                    LeafMenu("Eta 会话迁移") { native(EtaSection.BACKUP) }
                }
                SettingsGroup("写作面板") {
                    LeafSwitch("使用内置网页面板", p.webPanel) {
                        desk.classicPanel = false
                        desk.configure(desk.options.copy(webPanel = it))
                    }
                    SettingsHint("内置网页与原生面板共用当前文稿和回答。网页不可用时可回到原生面板。")
                }
                EtaPreferences(desk)
            }
            else -> Unit
        }
    }
}

@Composable
internal fun SettingsSegments(options: List<String>, selected: Int, select: (Int) -> Unit) {
    val colors = Ink.current
    Row(Modifier.fillMaxWidth().selectableGroup().background(colors.mist, RoundedCornerShape(17.dp)).padding(4.dp)) {
        options.forEachIndexed { index, label ->
            val active = selected == index
            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp))
                .then(if (active) Modifier.background(colors.paper) else Modifier)
                .selectable(active, role = Role.RadioButton) { select(index) }.padding(horizontal = 3.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center) {
                Label(label, size = 14, strong = active, color = if (active) colors.ink else colors.muted)
            }
        }
    }
}

@Composable
private fun VoiceAndHandwriting(desk: Desk) {
    val colors = Ink.current
    val sample = "“这个给月亮。”"
    var hand by rememberSaveable { mutableStateOf(false) }
    var transcript by remember(desk.paper.id) { mutableStateOf(sample) }
    SettingsSegments(listOf("语音", "手写"), if (hand) 1 else 0) { hand = it == 1 }
    if (hand) {
        var ink by remember { mutableStateOf(Path()) }
        var revision by remember { mutableIntStateOf(0) }
        Canvas(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(176.dp).clip(RoundedCornerShape(18.dp))
            .background(colors.mist).semantics { contentDescription = "手写练习区" }
            .pointerInput(Unit) {
                detectDragGestures(onDragStart = { ink.moveTo(it.x, it.y) }) { change, _ ->
                    change.consume()
                    ink.lineTo(change.position.x, change.position.y)
                    revision++
                }
            }) {
            if (revision > 0) drawPath(ink, colors.ink, style = Stroke(2.dp.toPx()))
        }
        SettingsHint("在这里试写。笔迹不识别、不保存。")
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            LeafButton("重写", Modifier.weight(1f), soft = true) { ink = Path(); revision = 0 }
            LeafButton("试填示例", Modifier.weight(1f)) { transcript = sample; hand = false }
        }
    } else {
        Label("00:12　$sample", Modifier.fillMaxWidth().padding(vertical = 12.dp)
            .background(colors.mist, RoundedCornerShape(18.dp)).padding(18.dp), size = 18)
        SettingsHint("转写示例，未录音。可用输入法听写，核对文字后再放进正文。")
        Entry(transcript, "检查转写", Modifier.fillMaxWidth()) { transcript = it.take(4000) }
        LeafButton("按原样插入", Modifier.fillMaxWidth().padding(top = 12.dp), enabled = transcript.isNotBlank()) {
            val before = desk.paper
            desk.insert(transcript)
            if (before.text != desk.paper.text) desk.closePages()
        }
        val native = rememberEtaLauncher(desk)
        LeafMenu("语音识别设置", "voice") { native(EtaSection.RECOGNITION) }
    }
}

internal fun appliedDeparture(choice: String) = if (choice == Departure.DISSOLVE.name) choice else ""

private val departures = listOf(Departure.DISSOLVE to "消弭", Departure.REWIND to "退格",
    Departure.DUST to "尘化", Departure.SHATTER to "粉碎", Departure.INK to "收墨")

@Composable
private fun MotionPreferences(desk: Desk) {
    val p = desk.options
    val context = LocalContext.current
    var choice by rememberSaveable { mutableStateOf(Departure.DISSOLVE) }
    var play by remember { mutableIntStateOf(0) }
    var animations by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        animations = ValueAnimator.areAnimatorsEnabled() &&
            context.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true &&
            context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true
        onPauseOrDispose { play = 0; animations = false }
    }
    LeafGroup {
        LeafSwitch("动态效果", p.motion, "关闭后不播放转场和光标呼吸。") { desk.configure(desk.options.copy(motion = it)) }
        LeafSwitch("呼吸光标", p.breathing, enabled = p.motion) { desk.configure(desk.options.copy(breathing = it)) }
        LeafSwitch("触觉提示", p.haptic) { desk.configure(desk.options.copy(haptic = it)) }
    }
    Label("过渡速度", Modifier.padding(bottom = 8.dp), color = Ink.current.muted, size = 14)
    SettingsSegments(listOf("轻快", "自然", "舒缓"), p.speed) { desk.configure(desk.options.copy(speed = it)) }
    SettingsGroup("退场预览") {
        if (p.motion && animations) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                departures.forEach { (key, name) ->
                    PaperChoice(name, choice == key) { choice = key; play++ }
                }
            }
            MotionSample(p, choice.name, play)
            SettingsHint(when (choice) {
                Departure.DISSOLVE -> "删除回答时，字迹逐渐淡去。"
                Departure.REWIND -> "换一句时，原回答从末尾退去。"
                Departure.DUST -> "拖走回答时，字迹散成微尘。"
                Departure.SHATTER -> "甩出回答时，字迹碎开。"
                Departure.INK -> "进入独处时，伙伴收墨。"
            })
        } else SettingsHint(if (p.motion) "系统正在减少动态效果，已暂停试播。" else "开启动效后可在这里试播。")
    }
    LeafButton("看一次效果", Modifier.fillMaxWidth(), enabled = p.motion && animations) { play++ }
    LeafGroup {
        LeafSwitch("固定伙伴色", p.fixedColor, if (p.fixedColor) "使用纸张搭配的颜色" else "随伙伴的心境变化") {
            desk.configure(desk.options.copy(fixedColor = it))
        }
        LeafSwitch("隐藏纸上的回答", p.hide) { desk.configure(desk.options.copy(hide = it)) }
        LeafSwitch("仅用消弭", appliedDeparture(p.departure).isNotEmpty(), "关闭后随动作切换退场方式。", enabled = p.motion) {
            desk.configure(desk.options.copy(departure = if (it) Departure.DISSOLVE.name else ""))
        }
    }
}

/** A non-editable PaperInput plays the same AnswerLayer paths as a real inline reply. */
@Composable
private fun MotionSample(p: PaperOptions, choice: String, play: Int) {
    val colors = Ink.current
    val style = PaperStyle(background = colors.mist.toArgb(), ink = colors.ink.toArgb(), accent = colors.accent.toArgb(),
        speed = p.speed, haptic = p.haptic,
        partner = colors.partner.toArgb(), breathing = p.breathing, breathMillis = 1600, margin = 16f, shortcuts = false,
        fontFamily = p.family, serif = p.serif, fontSize = p.font.coerceIn(15f, 20f), privateTyping = true, motionSample = true,
        departure = Departure.entries.firstOrNull { it.name == choice } ?: Departure.DISSOLVE)
    val sample = remember {
        val text = "她望向月亮。"
        Paper(text = text, replies = listOf(Reply(anchor = text.length, text = "“它也怕黑。”", streaming = true)))
    }
    val empty = remember(sample) { sample.copy(replies = emptyList()) }
    var removed by remember { mutableStateOf(false) }
    LaunchedEffect(play) {
        removed = false
        if (play == 0) return@LaunchedEffect
        // Rapid switches restart the same preview without queuing animated departures.
        delay(380)
        removed = true
        delay(780)
        removed = false
    }
    val paper = if (removed) empty else sample
    AndroidView(factory = { context ->
        PaperInput(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isFocusable = false
            isClickable = false
            isLongClickable = false
            showSoftInputOnFocus = false
            isCursorVisible = false
        }
    }, modifier = Modifier.fillMaxWidth().height(138.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
        .testTag("mean_motion_preview").semantics { contentDescription = "动效示例。她望向月亮。它也怕黑。" },
        onReset = null, onRelease = { it.release() }, update = { it.bind(paper, style) })
}

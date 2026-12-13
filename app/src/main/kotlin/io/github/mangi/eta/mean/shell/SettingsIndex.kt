package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import android.os.PowerManager
import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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
import top.yukonga.miuix.kmp.icon.symbol.BookCourseSchedule
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Computer
import top.yukonga.miuix.kmp.icon.symbol.Document
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Keyboard
import top.yukonga.miuix.kmp.icon.symbol.Maintenance
import top.yukonga.miuix.kmp.icon.symbol.Notes
import top.yukonga.miuix.kmp.icon.symbol.Processor
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Security2
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class Setting(val title: String, val terms: String = "") {
    HOME("设置"),
    TYPE("纸张与排版", "主题 暖纸 纸白 青纸 雾白 茶夜 墨黑 纯黑 OLED 系统 字体 楷体 衬线 字号 行高 缩进 段落 页边距 显示文稿栏 字数 标题 试读 全屏预览"),
    KEYS("键盘与手势", "输入法 快捷栏 符号 引号 打字机 专注 补齐 补全 Markdown"),
    SHORTCUTS("自定义快捷栏", "排序 固定 推荐 工具栏"),
    MOTION("光标与动效", "呼吸 动态效果 伙伴色 消弭 退格 尘化 粉碎 收墨 隐藏"),
    MODEL("模型与服务", "输出长度 服务商 配置 快答 深研 用量"),
    MIND("记忆与偏好", "伙伴 人格 学习 唤醒 时机 反馈 陪伴 自动 全时段 独处 仅召唤 @"),
    TOOLS("工具与权限", "开始 通知 附件 资料与共读 提醒 自动发送"),
    PRIVACY("隐私与联网", "独处 独写 完全离线 作品 关联 临时指令 默认参考范围 附近正文 本稿讨论 作品资料 上下文 自动发送"),
    DESKTOP("电脑连接", "局域网 书桌 浏览器 配对"),
    BACKUP("备份与导出", "导入 恢复 存取 长图 分享"),
    ADVANCED("高级设置", "网页面板 内置 Web Eta 原生 完整任务工作台"),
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
internal fun Options(desk: Desk) {
    val entry = when {
        desk.modelSettingsRequested -> Setting.MODEL
        desk.writingSettingsRequested == "TYPE" -> Setting.TYPE
        desk.writingSettingsRequested == "SHORTCUTS" -> Setting.SHORTCUTS
        else -> Setting.HOME
    }
    var route by rememberSaveable(stateSaver = SettingsRoute.saver) { mutableStateOf(SettingsRoute(listOf(entry))) }
    val page = route.current
    val searching = route.search != null
    val focus = LocalFocusManager.current
    val state = rememberSaveableStateHolder()
    fun visit(next: Setting) {
        focus.clearFocus()
        route = route.visit(next)
    }
    LaunchedEffect(entry) {
        if (entry != Setting.HOME) {
            desk.modelSettingsRequested = false
            desk.writingSettingsRequested = ""
            route = SettingsRoute(listOf(entry))
        }
    }
    fun back() {
        focus.clearFocus()
        val previous = route.back()
        route = previous ?: SettingsRoute()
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
                        compact = searching && page == Setting.HOME) {
                        when (page) {
                            Setting.HOME -> SettingsIndex(desk, searching, route.search.orEmpty(), { route = route.copy(search = it) }) { target ->
                                if (target == Setting.BACKUP) desk.leave {
                                    if (desk.page == Page.APPEARANCE && route.current == Setting.HOME) visit(target)
                                } else visit(target)
                            }
                            Setting.MIND -> MindSettings(desk.mind, desk.paper, Modifier.fillMaxSize(), quiet = desk.options.quiet,
                                onQuiet = { desk.configure(desk.options.copy(quiet = it)) })
                            Setting.TOOLS -> Setup(desk, modelSettings = { visit(Setting.MODEL) },
                                memory = { visit(Setting.MIND) }, back = ::back)
                            Setting.DESKTOP -> DesktopPanel(desk)
                            Setting.MODEL -> ModelSettings(desk)
                            Setting.SHORTCUTS -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp).padding(bottom = 24.dp)) {
                                Flag("键盘快捷栏", desk.options.shortcuts) {
                                    desk.configure(desk.options.copy(shortcuts = it))
                                }
                                ShortcutPreferences(desk.vault, expandedInitially = true)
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
                           compact: Boolean = false, content: @Composable () -> Unit) {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    Column(Modifier.fillMaxSize().background(settingsBackground())) {
        SettingsTitle(if (compact) "搜索设置" else title, {
            if (dispatcher?.hasEnabledCallbacks() == true) dispatcher.onBackPressed() else back()
        }, search)
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

@Composable
internal fun SettingsTitle(title: String, back: () -> Unit, search: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        HeaderIcon(MiuixIcons.Symbol.ChevronBackward, "返回", back)
        Label(title, Modifier.weight(1f).semantics { heading() }, size = 18, strong = true)
        if (search != null) HeaderIcon(MiuixIcons.Symbol.Search, "搜索设置", search)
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
        Label(title, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 9.dp)
            .semantics { heading() }, size = 14, color = Ink.current.muted, strong = true)
        Spacer(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Ink.current.line))
    } else Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), content = content)
}

@Composable
internal fun SettingsHint(value: String) {
    Label(value, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), size = 13, color = Ink.current.muted)
}

@Composable
internal fun SettingRow(title: String, status: String = "", icon: VariableSymbol? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 57.dp).clickable(role = Role.Button, onClick = action)
        .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(painter = rememberSymbolPainter(icon), contentDescription = null,
                modifier = Modifier.size(21.dp), tint = Ink.current.ink)
            Spacer(Modifier.width(13.dp))
        }
        val stacked = LocalDensity.current.fontScale > 1.15f || status.length > 7 || title.length > 8
        Column(Modifier.weight(1f)) {
            Label(title, size = 16)
            if (stacked && status.isNotBlank()) Label(status, size = 14, color = Ink.current.muted)
        }
        if (!stacked && status.isNotBlank()) Label(status, Modifier.widthIn(max = 115.dp).padding(horizontal = 7.dp),
            size = 14, color = Ink.current.muted, lines = 1)
        Chevron()
    }
}

@Composable
private fun SettingsIndex(desk: Desk, searching: Boolean, query: String, find: (String) -> Unit, open: (Setting) -> Unit) {
    val offline by desk.engine.offline.collectAsState()
    val mind by desk.mind.state.collectAsState()
    val p = desk.options
    val model = rememberSettingsModel(desk, offline)
    val groups = remember { listOf(
        "书写" to listOf(Setting.TYPE to MiuixIcons.Symbol.Notes, Setting.KEYS to MiuixIcons.Symbol.Keyboard,
            Setting.MOTION to MiuixIcons.Symbol.Edit),
        "伙伴" to listOf(Setting.MODEL to MiuixIcons.Symbol.Processor, Setting.MIND to MiuixIcons.Symbol.BookCourseSchedule,
            Setting.TOOLS to MiuixIcons.Symbol.Scan),
        "隐私与数据" to listOf(Setting.PRIVACY to MiuixIcons.Symbol.Security2, Setting.DESKTOP to MiuixIcons.Symbol.Computer,
            Setting.BACKUP to MiuixIcons.Symbol.Document, Setting.ADVANCED to MiuixIcons.Symbol.Maintenance),
    ) }
    val term = query.trim()
    val visible = remember(groups, term) {
        groups.mapNotNull { (group, rows) ->
            val matches = rows.filter { (key, _) -> "$group ${key.title} ${key.terms}".contains(term, true) }
            if (matches.isEmpty()) null else group to matches
        }
    }
    val native = remember(term, offline) { if (term.isEmpty()) emptyList() else EtaSection.entries.filter {
        (!offline || it == EtaSection.PERMISSIONS) && it.matches(term)
    } }
    val shortcuts = term.isNotEmpty() && "${Setting.SHORTCUTS.title} ${Setting.SHORTCUTS.terms}".contains(term, true)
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
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(horizontal = 8.dp).padding(bottom = 24.dp)) {
                if (visible.isEmpty() && native.isEmpty() && !shortcuts) SettingsHint("没有匹配的设置，试试「字体」或「键盘」。")
                for ((group, rows) in visible) SettingsGroup(group) {
                    for ((item, icon) in rows) {
                        val status = when (item) {
                            Setting.TYPE -> "${paperName(p.theme)} ${p.font.toInt()}sp"
                            Setting.KEYS -> if (p.shortcuts) "快捷栏已开" else "快捷栏已关"
                            Setting.MOTION -> when { !p.motion -> "已关闭"; p.breathing -> "呼吸光标"; else -> "静态光标" }
                            Setting.MODEL -> model.summary.substringAfter(" / ")
                            Setting.MIND -> p.presenceName(mind.presence)
                            Setting.DESKTOP -> if (offline) "完全离线" else "未配对"
                            Setting.PRIVACY -> when { offline -> "完全离线"; p.quiet -> "独处"; p.automaticSend -> "允许自动发送"; else -> "" }
                            else -> ""
                        }
                        SettingRow(item.title, status, icon) { open(item) }
                        if (item == Setting.MODEL && model.failed) Action("重新读取模型", Modifier.fillMaxWidth(), click = model.retry)
                    }
                }
                if (shortcuts) SettingsGroup { SettingRow(Setting.SHORTCUTS.title) { open(Setting.SHORTCUTS) } }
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp).padding(bottom = 24.dp)) {
        when (page) {
            Setting.KEYS -> {
                SettingsGroup("键盘") {
                    Flag("打开时唤起键盘", p.autoFocus) { desk.configure(desk.options.copy(autoFocus = it)) }
                    SwitchPreference(title = "滑动升降键盘", summary = "沿快捷栏或纸面右侧上下滑动", checked = p.dragKeyboard,
                        onCheckedChange = { desk.configure(desk.options.copy(dragKeyboard = it)) })
                    Flag("键盘快捷栏", p.shortcuts) { desk.configure(desk.options.copy(shortcuts = it)) }
                    SettingRow(Setting.SHORTCUTS.title, "预览与排序") { open(Setting.SHORTCUTS) }
                }
                SettingsGroup("输入与补全") {
                    Flag("成对补齐符号", p.autoPairs) { desk.configure(desk.options.copy(autoPairs = it)) }
                    Flag("对话回车时跳出引号", p.dialogueEnter) { desk.configure(desk.options.copy(dialogueEnter = it)) }
                    Flag("Markdown 符号补全", p.markdownPairs) { desk.configure(desk.options.copy(markdownPairs = it)) }
                    Flag("Markdown 即时排版", p.markdown) { desk.configure(desk.options.copy(markdown = it)) }
                }
                SettingsGroup("专注书写") {
                    Flag("打字机模式", p.typewriter) { desk.configure(desk.options.copy(typewriter = it)) }
                    Flag("专注当前段落", p.focus) { desk.configure(desk.options.copy(focus = it)) }
                }
                SettingsGroup("纸边手势") {
                    SettingsHint("轻点或上拉看回答，长按回文稿，深拉进入独处。")
                    SettingsHint("从回答向右滑看模型，向左滑看${PaperCard.CONTEXT.label}。添加附件或开启共读后，再向左滑可看资料与共读。")
                }
            }
            Setting.MOTION -> MotionPreferences(desk)
            Setting.PRIVACY -> {
                val offline by desk.engine.offline.collectAsState()
                val mind by desk.mind.state.collectAsState()
                SettingsGroup("写作方式") {
                    SwitchPreference(title = "独处", summary = "暂停自动回应、学习和联想，重启后仍生效。", checked = p.quiet,
                        onCheckedChange = { desk.configure(desk.options.copy(quiet = it)) })
                    if (desk.paper.privateEdits) SettingsHint("本稿含独处时的内容。恢复陪伴后，仍不自动学习、归书或在后台引用本稿。")
                    SettingRow("陪伴方式", p.presenceName(mind.presence)) { open(Setting.MIND) }
                }
                SettingsGroup("联网") {
                    NetworkPreferences(desk, offline)
                }
                SettingsGroup("默认参考范围") {
                    SwitchPreference(title = "附近正文", summary = "光标或原句前后的段落", checked = p.contextLocal,
                        onCheckedChange = { desk.configure(desk.options.copy(contextLocal = it)) })
                    SwitchPreference(title = "本稿讨论", summary = "这篇文稿里最近的提问与回答", checked = p.contextHistory,
                        onCheckedChange = { desk.configure(desk.options.copy(contextHistory = it)) })
                    SwitchPreference(title = "作品资料", summary = "同一作品下的人物与设定", checked = p.contextBook,
                        onCheckedChange = { desk.configure(desk.options.copy(contextBook = it)) })
                }
                SettingsHint("如需临时调整，在回答卡向左滑到${PaperCard.CONTEXT.label}。那里的改动只用于下一次提问。")
                SettingsGroup("文稿处理") {
                    Flag("自动关联作品", p.autoBook) { desk.configure(desk.options.copy(autoBook = it)) }
                    SettingsHint("临时指令不写进正文，也不随文稿导出。")
                }
            }
            Setting.ADVANCED -> {
                SettingsGroup("写作面板") {
                    Flag("使用内置网页面板", p.webPanel) {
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

internal fun appliedDeparture(choice: String) = if (choice == Departure.DISSOLVE.name) choice else ""

private val departures = listOf(Departure.DISSOLVE to "消弭", Departure.REWIND to "退格",
    Departure.DUST to "尘化", Departure.SHATTER to "粉碎", Departure.INK to "收墨")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotionPreferences(desk: Desk) {
    val p = desk.options
    val mind by desk.mind.state.collectAsState()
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
    SettingsGroup("光标与伙伴") {
        Flag("动态效果", p.motion) { desk.configure(desk.options.copy(motion = it)) }
        if (p.motion) Flag("呼吸光标", p.breathing) { desk.configure(desk.options.copy(breathing = it)) }
        SwitchPreference(title = "固定伙伴色", summary = if (p.fixedColor) "使用纸张搭配的颜色" else "随伙伴的心境变化",
            checked = p.fixedColor, onCheckedChange = { desk.configure(desk.options.copy(fixedColor = it)) })
        Flag("隐藏纸面上的伙伴回答", p.hide) { desk.configure(desk.options.copy(hide = it)) }
    }
    SettingsGroup("回答退场") {
        if (p.motion) SwitchPreference(title = "仅用消弭", checked = appliedDeparture(p.departure).isNotEmpty(),
            summary = "关闭后随动作切换退场方式。",
            onCheckedChange = { desk.configure(desk.options.copy(departure = if (it) Departure.DISSOLVE.name else "")) })
        if (p.motion && animations) {
            MotionSample(p, if (mind.expressive) mind.mood else "", choice.name, play)
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                departures.forEach { (key, name) ->
                    PaperChoice(name, choice == key) { choice = key; play++ }
                }
            }
            SettingsHint(when (choice) {
                Departure.DISSOLVE -> "删除回答时，字迹逐渐淡去。"
                Departure.REWIND -> "换一句时，原回答从末尾退去。"
                Departure.DUST -> "拖走回答时，字迹散成微尘。"
                Departure.SHATTER -> "甩出回答时，字迹碎开。"
                Departure.INK -> "进入独处时，伙伴收墨。"
            })
            Action("重播示例", Modifier.fillMaxWidth()) { play++ }
        } else SettingsHint(if (p.motion) "系统正在减少动态效果，已暂停试播。" else "开启动效后可在这里试播。")
    }
}

/** A non-editable PaperInput plays the same AnswerLayer paths as a real inline reply. */
@Composable
private fun MotionSample(p: PaperOptions, mood: String, choice: String, play: Int) {
    val colors = Ink.current
    val tone = when {
        p.fixedColor -> 0
        mood == "好奇" || mood == "轻快" -> -180
        mood == "温柔" || mood == "沉思" -> 160
        else -> 0
    }
    val style = PaperStyle(background = colors.paper.toArgb(), ink = colors.ink.toArgb(), accent = colors.accent.toArgb(),
        partner = colors.partner.toArgb(), breathing = p.breathing, breathMillis = 1900 + tone, margin = 16f, shortcuts = false,
        fontFamily = p.family, serif = p.serif, fontSize = p.font.coerceIn(15f, 20f), privateTyping = true, motionSample = true,
        departure = Departure.entries.firstOrNull { it.name == choice } ?: Departure.DISSOLVE)
    val sample = remember {
        val text = "雨停了。"
        Paper(text = text, replies = listOf(Reply(anchor = text.length, text = "屋檐还在滴水。", streaming = true)))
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
        .testTag("mean_motion_preview").semantics { contentDescription = "动效示例。雨停了。屋檐还在滴水。" },
        onReset = null, onRelease = { it.release() }, update = { it.bind(paper, style) })
}

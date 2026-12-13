package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import io.github.mangi.eta.mean.editor.PaperSurface
import io.github.mangi.eta.mean.editor.ShortcutPreferences
import io.github.mangi.eta.mean.library.LibraryTransfer
import io.github.mangi.eta.mean.library.Publication
import io.github.mangi.eta.mean.library.PublicationScreen
import io.github.mangi.eta.mean.mind.MindSettings
import io.github.mangi.eta.ui.components.AdaptiveTopAppBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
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

private enum class Setting(val title: String, val terms: String = "") {
    HOME("设置"),
    TYPE("纸张与排版", "主题 暖纸 纸白 青纸 雾白 茶夜 墨黑 纯黑 系统 字体 楷体 衬线 字号 行高 缩进 段落 页边距 显示文稿栏"),
    KEYS("键盘与手势", "输入法 快捷栏 符号 引号 打字机 专注 补齐 补全 Markdown"),
    SHORTCUTS("自定义快捷栏", "排序 固定 推荐 工具栏"),
    MOTION("光标与动效", "呼吸 动态效果 伙伴色 消弭 退格 尘化 粉碎 收墨 隐藏"),
    MODEL("模型与服务", "输出长度 服务商 配置 快答 深研 用量"),
    MIND("记忆与偏好", "伙伴 人格 学习 唤醒 时机 反馈 陪伴 @"),
    TOOLS("工具与权限", "开始 通知 附件 提醒 自动发送"),
    PRIVACY("隐私与联网", "独写 完全离线 作品 关联 临时指令 默认参考范围 附近正文 本稿讨论 作品资料 上下文"),
    DESKTOP("电脑连接", "局域网 书桌 浏览器 配对"),
    BACKUP("备份与导出", "导入 恢复 存取 长图 分享"),
    ADVANCED("高级设置", "网页面板 内置 Web Eta 原生"),
}

@Composable
internal fun Options(desk: Desk) {
    val entry = when {
        desk.modelSettingsRequested -> Setting.MODEL
        desk.writingSettingsRequested == "TYPE" -> Setting.TYPE
        desk.writingSettingsRequested == "SHORTCUTS" -> Setting.SHORTCUTS
        else -> Setting.HOME
    }
    var page by rememberSaveable { mutableStateOf(entry) }
    var parent by rememberSaveable { mutableStateOf(Setting.HOME) }
    var direct by rememberSaveable { mutableStateOf(entry != Setting.HOME) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val state = rememberSaveableStateHolder()
    fun visit(next: Setting) {
        focus.clearFocus()
        parent = page
        page = next
    }
    LaunchedEffect(entry) {
        if (entry != Setting.HOME) {
            desk.modelSettingsRequested = false
            desk.writingSettingsRequested = ""
            direct = true
            parent = Setting.HOME
            page = entry
        }
    }
    fun back() {
        focus.clearFocus()
        when {
            direct -> {
                page = Setting.HOME
                direct = false
                searching = false
                query = ""
                desk.backToSource()
            }
            page != Setting.HOME -> { page = parent; parent = Setting.HOME }
            searching -> { searching = false; query = "" }
            else -> desk.backToSource()
        }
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
                        search = if (page == Setting.HOME && !searching) ({ searching = true }) else null,
                        compact = searching && page == Setting.HOME) {
                        when (page) {
                            Setting.HOME -> SettingsIndex(desk, searching, query, { query = it }) { target ->
                                if (target == Setting.BACKUP) desk.leave {
                                    if (desk.page == Page.APPEARANCE && page == Setting.HOME) visit(target)
                                } else visit(target)
                            }
                            Setting.MIND -> MindSettings(desk.mind, desk.paper, Modifier.fillMaxSize())
                            Setting.TOOLS -> Setup(desk, modelSettings = { visit(Setting.MODEL) },
                                memory = { visit(Setting.MIND) }, back = ::back)
                            Setting.DESKTOP -> DesktopPanel(desk)
                            Setting.MODEL -> ModelSettings(desk)
                            Setting.SHORTCUTS -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                                .padding(bottom = 24.dp)) {
                                Flag("键盘快捷栏", desk.options.shortcuts) {
                                    desk.configure(desk.options.copy(shortcuts = it))
                                }
                                ShortcutPreferences(desk.vault, expandedInitially = true)
                            }
                            else -> PreferenceList(desk, page) { visit(Setting.SHORTCUTS) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupSettings(desk: Desk, back: () -> Unit) {
    var export by remember { mutableStateOf<Publication?>(null) }
    val edition = export
    if (edition == null) {
        LibraryTransfer(desk.library, Modifier.fillMaxSize(), back,
            onExport = { export = Publication(listOf(desk.paper), "") },
            onImported = { desk.files.refresh(); back() })
    } else PublicationScreen(edition, Modifier.fillMaxSize()) { export = null }
}

@Composable
internal fun settingsBackground() = with(Ink.current) {
    if (dark) paper else ink.copy(alpha = .045f).compositeOver(paper)
}

/** MeanRoot consumes the insets. The same nested scroll connection works for lazy and ordinary lists. */
@Composable
internal fun SettingsFrame(title: String, back: () -> Unit, search: (() -> Unit)? = null,
                           compact: Boolean = false, content: @Composable () -> Unit) {
    val behavior = MiuixScrollBehavior()
    BoxWithConstraints(Modifier.fillMaxSize().background(settingsBackground())) {
        val expand = !compact && maxHeight >= 480.dp && maxWidth < 600.dp
        val scroll = if (expand) Modifier.nestedScroll(behavior.nestedScrollConnection) else Modifier
        Column(Modifier.fillMaxSize().then(scroll)) {
            if (!expand) SettingsTitle(title, back, search)
            else AdaptiveTopAppBar(title = title, expandable = true, progressiveBlur = false,
                scrollBehavior = behavior,
                navigationIcon = { HeaderIcon(MiuixIcons.Symbol.ChevronBackward, "返回", back) },
                actions = { if (search != null) HeaderIcon(MiuixIcons.Symbol.Search, "搜索设置", search) })
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
    }
}

@Composable
internal fun SettingsTitle(title: String, back: () -> Unit, search: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        HeaderIcon(MiuixIcons.Symbol.ChevronBackward, "返回", back)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Label(title, Modifier.semantics { heading() }, size = 18, strong = true)
        }
        if (search == null) Spacer(Modifier.width(48.dp))
        else HeaderIcon(MiuixIcons.Symbol.Search, "搜索设置", search)
    }
}

@Composable
private fun HeaderIcon(icon: VariableSymbol, description: String, click: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click), Alignment.Center) {
        Icon(painter = rememberSymbolPainter(icon), contentDescription = description,
            modifier = Modifier.size(23.dp), tint = Ink.current.ink)
    }
}

@Composable
internal fun SettingsGroup(title: String = "", content: @Composable ColumnScope.() -> Unit) {
    if (title.isNotBlank()) Label(title, Modifier.padding(start = 15.dp, top = 16.dp, bottom = 8.dp)
        .semantics { heading() }, size = 14, color = Ink.current.muted, strong = true)
    else Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).background(Ink.current.sheet)
        .padding(vertical = 4.dp), content = content)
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
        val stacked = LocalDensity.current.fontScale > 1.15f || status.length > 12
        Column(Modifier.weight(1f)) {
            Label(title, size = 16)
            if (stacked && status.isNotBlank()) Label(status, size = 14, color = Ink.current.muted, lines = 2)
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
    var model by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(desk) { refresh++; onPauseOrDispose { } }
    LaunchedEffect(desk, offline, refresh) {
        model = if (offline) "完全离线" else try {
            val status = desk.engine.setupStatus()
            if (status.ready) status.model.substringAfter(" / ") else "未连接"
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { "暂不可用" }
    }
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
    val resultsScroll = rememberScrollState()
    LaunchedEffect(term) { if (searching) resultsScroll.scrollTo(0) }
    Column(Modifier.fillMaxSize()) {
        if (searching) {
            val field = remember { FocusRequester() }
            Entry(query, "搜索设置", Modifier.padding(horizontal = 14.dp).fillMaxWidth().focusRequester(field)) {
                find(it.substringBefore('\n').take(60))
            }
            LaunchedEffect(field) { if (query.isEmpty()) field.requestFocus() }
        }
        key(searching) {
            val scroll = if (searching) resultsScroll else indexScroll
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(horizontal = 13.dp).padding(bottom = 24.dp)) {
                if (visible.isEmpty() && native.isEmpty() && !shortcuts) SettingsHint("没有匹配的设置，试试「字体」或「键盘」。")
                for ((group, rows) in visible) SettingsGroup(group) {
                    for ((item, icon) in rows) {
                        val status = when (item) {
                            Setting.TYPE -> "${paperName(p.theme)} · ${p.font.toInt()} sp"
                            Setting.KEYS -> if (p.shortcuts) "快捷栏已开" else "快捷栏已关"
                            Setting.MOTION -> when { !p.motion -> "已关闭"; p.breathing -> "呼吸光标"; else -> "静态光标" }
                            Setting.MODEL -> model
                            Setting.MIND -> if (mind.expressive) "${mind.name} · ${mind.mood}" else mind.alias
                            Setting.DESKTOP -> if (offline) "已离线" else "未连接"
                            Setting.PRIVACY -> when { offline -> "完全离线"; p.quiet -> "独写"; else -> "" }
                            else -> ""
                        }
                        SettingRow(item.title, status, icon) { open(item) }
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
private fun PreferenceList(desk: Desk, page: Setting, customize: () -> Unit) {
    val p = desk.options
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 13.dp).padding(bottom = 24.dp)) {
        when (page) {
            Setting.KEYS -> {
                SettingsGroup("键盘") {
                    Flag("打开时唤起键盘", p.autoFocus) { desk.configure(desk.options.copy(autoFocus = it)) }
                    Flag("沿快捷栏或纸面右侧滑动升降键盘", p.dragKeyboard) { desk.configure(desk.options.copy(dragKeyboard = it)) }
                    Flag("键盘快捷栏", p.shortcuts) { desk.configure(desk.options.copy(shortcuts = it)) }
                    SettingRow(Setting.SHORTCUTS.title, "预览与排序", action = customize)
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
            }
            Setting.MOTION -> MotionPreferences(desk)
            Setting.PRIVACY -> {
                val offline by desk.engine.offline.collectAsState()
                SettingsGroup("写作方式") {
                    SwitchPreference(title = "独写", summary = "暂停自动回应和学习。", checked = p.quiet,
                        onCheckedChange = { desk.configure(desk.options.copy(quiet = it)) })
                    if (desk.paper.privateEdits && !p.quiet) {
                        SettingsHint("这篇文稿包含独写内容。自动学习、归书和后台引用已暂停。")
                        Action("允许此稿重新参与学习与授权任务", Modifier.fillMaxWidth(), chosen = true) {
                            desk.paper = desk.paper.copy(privateEdits = false)
                            desk.changed()
                        }
                    }
                    SwitchPreference(title = "完全离线", summary = "暂停联网回答、研究和联网任务。本地提醒照常。",
                        checked = offline, onCheckedChange = desk::offline)
                }
                SettingsGroup("默认参考范围") {
                    SwitchPreference(title = "附近正文", summary = "光标或原句前后的段落", checked = p.contextLocal,
                        onCheckedChange = { desk.configure(desk.options.copy(contextLocal = it)) })
                    SwitchPreference(title = "本稿讨论", summary = "这篇文稿里最近的提问与回答", checked = p.contextHistory,
                        onCheckedChange = { desk.configure(desk.options.copy(contextHistory = it)) })
                    SwitchPreference(title = "作品资料", summary = "同一作品下的人物与设定", checked = p.contextBook,
                        onCheckedChange = { desk.configure(desk.options.copy(contextBook = it)) })
                }
                SettingsHint("这里保存默认值。提问前可在右侧参考卡临时调整，只影响下一次提问。")
                SettingsGroup("文稿处理") {
                    Flag("自动关联作品", p.autoBook) { desk.configure(desk.options.copy(autoBook = it)) }
                    Flag("临时指令保留在正文", p.retainInstructions) { desk.configure(desk.options.copy(retainInstructions = it)) }
                }
            }
            Setting.ADVANCED -> {
                SettingsGroup("写作面板") {
                    Flag("使用内置网页面板", p.webPanel) {
                        desk.classicPanel = false
                        desk.configure(desk.options.copy(webPanel = it))
                    }
                }
                EtaPreferences(desk)
            }
            else -> Unit
        }
    }
}

private val departures = listOf("" to "随手势", Departure.DISSOLVE.name to "消弭", Departure.REWIND.name to "退格",
    Departure.DUST.name to "尘化", Departure.SHATTER.name to "粉碎", Departure.INK.name to "收墨")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotionPreferences(desk: Desk) {
    val p = desk.options
    val mind by desk.mind.state.collectAsState()
    var choice by rememberSaveable(p.departure) { mutableStateOf(p.departure) }
    var play by remember { mutableIntStateOf(0) }
    var animations by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    LifecycleResumeEffect(Unit) { animations = ValueAnimator.areAnimatorsEnabled(); onPauseOrDispose { } }
    SettingsGroup("移除回答时的效果") {
        if (p.motion && animations) {
            MotionSample(p, if (mind.expressive) mind.mood else "", choice, play)
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                departures.forEach { (key, name) ->
                    PaperChoice(name, choice == key) { choice = key; play++ }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                Action("重播", Modifier.weight(1f)) { play++ }
                Action(if (choice == p.departure) "已应用" else "应用效果", Modifier.weight(1f),
                    chosen = true, enabled = choice != p.departure) { desk.configure(desk.options.copy(departure = choice)) }
            }
        } else SettingsHint(if (p.motion) "系统已关闭动画，移除回答时会直接消失。" else "开启动效后可在这里试播。")
    }
    if (p.motion && animations) SettingsHint(if (choice.isBlank()) "随手势切换效果。这里演示轻点移除时的消弭。" else "点选效果试播，应用后用于移除回答。")
    SettingsGroup("光标与伙伴") {
        Flag("动态效果", p.motion) { desk.configure(desk.options.copy(motion = it)) }
        if (p.motion) Flag("呼吸光标", p.breathing) { desk.configure(desk.options.copy(breathing = it)) }
        SwitchPreference(title = "固定伙伴色", summary = if (p.fixedColor) "使用纸张搭配的颜色" else "随伙伴的心境变化",
            checked = p.fixedColor, onCheckedChange = { desk.configure(desk.options.copy(fixedColor = it)) })
        Flag("隐藏伙伴回答", p.hide) { desk.configure(desk.options.copy(hide = it)) }
    }
}

/** A private, non-editable PaperSurface plays the same AnswerLayer paths as a real inline reply. */
@Composable
private fun MotionSample(p: PaperOptions, mood: String, choice: String, play: Int) {
    val colors = Ink.current
    val tone = when {
        p.fixedColor -> 0
        mood == "好奇" || mood == "轻快" -> -180
        mood == "温柔" || mood == "沉思" -> 160
        else -> 0
    }
    val style = PaperStyle(background = colors.sheet.toArgb(), ink = colors.ink.toArgb(), accent = colors.accent.toArgb(),
        partner = colors.partner.toArgb(), breathing = p.breathing, breathMillis = 1900 + tone, margin = 16f, shortcuts = false,
        fontFamily = p.family, serif = p.serif, fontSize = p.font.coerceIn(15f, 20f), privateTyping = true,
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
        PaperSurface(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            input.isFocusable = false
            input.isClickable = false
            input.isLongClickable = false
            input.showSoftInputOnFocus = false
            input.isEnabled = false
            // Keep the example passive even over the editor's custom reply touch targets.
            addView(View(context).apply { isClickable = true }, MATCH_PARENT, MATCH_PARENT)
        }
    }, modifier = Modifier.fillMaxWidth().height(124.dp * LocalDensity.current.fontScale.coerceAtLeast(1f))
        .testTag("mean_motion_preview").semantics { contentDescription = "动效示例。雨停了。屋檐还在滴水。" },
        onReset = null, onRelease = { it.input.release() }, update = { it.input.bind(paper, style) })
}

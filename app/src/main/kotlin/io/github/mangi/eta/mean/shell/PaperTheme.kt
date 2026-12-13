package io.github.mangi.eta.mean.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.editor.Departure
import io.github.mangi.eta.mean.editor.ShortcutPreferences
import io.github.mangi.eta.mean.library.LibraryTransfer
import io.github.mangi.eta.mean.library.Publication
import io.github.mangi.eta.mean.library.PublicationScreen
import io.github.mangi.eta.mean.mind.MindSettings
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.BookCourseSchedule
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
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

internal data class Inks(val paper: Color, val sheet: Color, val ink: Color, val partner: Color, val dark: Boolean) {
    // Controls use monochrome ink. The second pen alone carries the companion's colour.
    val accent = if (dark) Color.White else Color.Black
    val muted = if (dark) ink.copy(alpha = .76f) else Color(0xff646464)
    val line = ink.copy(alpha = if (dark) .16f else .12f)
    val field = ink.copy(alpha = if (dark) .085f else .05f)
    val tint = accent.copy(alpha = if (dark) .14f else .085f)
}

internal fun inks(theme: Int, dark: Boolean): Inks = when (if (theme == 0) if (dark) 3 else 1 else theme) {
    2 -> Inks(Color(0xffeef2f6), Color(0xfff8fafd), Color(0xff242932), Color(0xff3e5f86), false)
    3 -> Inks(Color(0xff1c1d1f), Color(0xff242629), Color(0xffedeae3), Color(0xff99d0c4), true)
    4 -> Inks(Color.Black, Color(0xff111113), Color(0xffedeae3), Color(0xffa2dacf), true)
    5 -> Inks(Color(0xff332923), Color(0xff40342d), Color(0xffedeae3), Color(0xffe7b98a), true)
    6 -> Inks(Color(0xffe4ebe2), Color(0xfff4f8f2), Color(0xff222d29), Color(0xff345f54), false)
    7 -> Inks(Color(0xfffcf8ef), Color(0xfffffcf6), Color(0xff272829), Color(0xff356761), false)
    else -> Inks(Color.White, Color(0xfffcfcfc), Color(0xff272829), Color(0xff356761), false)
}

internal val Ink = staticCompositionLocalOf { inks(1, false) }

@Composable
internal fun Label(value: String, modifier: Modifier = Modifier, size: Int = 15, color: Color = Ink.current.ink,
                   strong: Boolean = false, lines: Int = Int.MAX_VALUE) {
    BasicText(value, modifier, style = TextStyle(color = color, fontSize = size.sp,
        fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal, lineHeight = (size * 1.55f).sp),
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Action(label: String, modifier: Modifier = Modifier, chosen: Boolean = false,
                    enabled: Boolean = true, click: () -> Unit) {
    val colors = Ink.current
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = click).padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        Label(label, size = 14, color = when {
            !enabled -> colors.ink.copy(alpha = .42f)
            chosen -> colors.accent
            else -> colors.muted
        }, strong = chosen)
    }
}

@Composable
internal fun Entry(value: String, hint: String, modifier: Modifier = Modifier, edit: (String) -> Unit) {
    val colors = Ink.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(value, edit, modifier.heightIn(min = 48.dp).onFocusChanged { focused = it.isFocused }
        .semantics { if (hint.isNotBlank()) contentDescription = hint }
        .background(colors.field, shape)
        .border(1.dp, if (focused) colors.accent.copy(alpha = .65f) else Color.Transparent, shape),
        textStyle = TextStyle(color = colors.ink, fontSize = 16.sp, lineHeight = 24.sp),
        cursorBrush = SolidColor(colors.accent), maxLines = 5,
        decorationBox = { field ->
            Box(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Label(hint, color = colors.muted)
                field()
            }
        })
}

@Composable
internal fun Flag(label: String, enabled: Boolean, flip: (Boolean) -> Unit) {
    SwitchPreference(title = label, checked = enabled, onCheckedChange = flip)
}

@Composable
internal fun PaperSection(title: String) {
    Spacer(Modifier.height(18.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.current.line))
    Label(title, Modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading() }, size = 17, strong = true)
}

@Composable
internal fun PaperLink(title: String, detail: String = "", status: String = "", go: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(10.dp))
        .clickable(role = Role.Button, onClick = go).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(title, size = 16)
            if (detail.isNotBlank()) Label(detail, size = 14, color = Ink.current.muted)
        }
        if (status.isNotBlank()) Label(status, size = 14, color = Ink.current.accent)
        Chevron()
    }
}

@Composable
private fun Chevron() {
    Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronForward), contentDescription = null,
        modifier = Modifier.size(15.dp), tint = Ink.current.ink.copy(alpha = .47f))
}

@Composable
internal fun PaperChoice(name: String, chosen: Boolean, choose: () -> Unit) {
    val colors = Ink.current
    Row(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(12.dp))
        .selectable(chosen, role = Role.RadioButton, onClick = choose).padding(vertical = 4.dp)
        .background(if (chosen) colors.tint else Color.Transparent, RoundedCornerShape(10.dp))
        .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Label(name, size = 14, color = if (chosen) colors.accent else colors.muted, strong = chosen)
    }
}

private enum class Setting(val title: String, val terms: String = "") {
    HOME("设置"),
    TYPE("纸张与排版", "主题 暖纸 纸白 青纸 雾白 茶夜 墨黑 纯黑 系统 字体 楷体 衬线 字号 行高 缩进 段落 页边距"),
    KEYS("键盘与手势", "输入法 快捷栏 符号 引号 打字机 专注 补齐 Markdown"),
    MOTION("光标与动效", "呼吸 动态效果 伙伴色 消弭 退格 尘化 粉碎 收墨 隐藏"),
    MODEL("模型与服务", "输出长度 服务商 配置 快答 深研"),
    MIND("记忆与偏好", "伙伴 人格 学习 唤醒 时机 反馈 陪伴 @"),
    TOOLS("工具与权限", "开始 通知 附件 提醒 自动发送"),
    PRIVACY("隐私与联网", "独写 完全离线 作品 关联 临时指令"),
    DESKTOP("电脑连接", "局域网 书桌 浏览器 配对"),
    BACKUP("备份与导出", "导入 恢复 存取 长图 分享"),
    ADVANCED("高级设置", "网页面板 内置 Web Eta 原生"),
}

@Composable
internal fun Options(desk: Desk) {
    var page by rememberSaveable { mutableStateOf(Setting.HOME) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val state = rememberSaveableStateHolder()
    fun back() {
        focus.clearFocus()
        when {
            page != Setting.HOME -> page = Setting.HOME
            searching -> { searching = false; query = "" }
            else -> desk.page = Page.WRITE
        }
    }
    BackHandler(page != Setting.HOME || searching, ::back)
    val colors = Ink.current
    Box(Modifier.fillMaxSize().background(if (colors.dark) colors.paper else Color.White), Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
            state.SaveableStateProvider(page.name) {
                when (page) {
                    Setting.TYPE -> PaperAppearance(desk, ::back)
                    Setting.BACKUP -> BackupSettings(desk, ::back)
                    else -> Column(Modifier.fillMaxSize()) {
                        SettingsTitle(page.title, ::back, if (page == Setting.HOME && !searching) ({ searching = true }) else null)
                        when (page) {
                            Setting.HOME -> SettingsIndex(desk, searching, query, { query = it }) { target ->
                                focus.clearFocus()
                                when (target) {
                                    Setting.MODEL -> { desk.page = Page.WRITE; desk.show(0, .94f) }
                                    Setting.BACKUP -> desk.leave {
                                        if (desk.page == Page.APPEARANCE && page == Setting.HOME) page = target
                                    }
                                    else -> page = target
                                }
                            }
                            Setting.MIND -> MindSettings(desk.mind, desk.paper, Modifier.weight(1f))
                            Setting.TOOLS -> Setup(desk)
                            Setting.DESKTOP -> DesktopPanel(desk)
                            else -> PreferenceList(desk, page)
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
internal fun SettingsTitle(title: String, back: () -> Unit, search: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp),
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
internal fun SettingRow(title: String, status: String = "", icon: VariableSymbol? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = action)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(painter = rememberSymbolPainter(icon), contentDescription = null,
                modifier = Modifier.size(21.dp), tint = Ink.current.ink)
            Spacer(Modifier.width(18.dp))
        }
        Label(title, Modifier.weight(1f), size = 16)
        if (status.isNotEmpty()) Label(status, Modifier.widthIn(max = 112.dp).padding(horizontal = 8.dp),
            size = 14, color = Ink.current.muted, lines = 1)
        Chevron()
    }
}

@Composable
private fun SettingsIndex(desk: Desk, searching: Boolean, query: String, find: (String) -> Unit, open: (Setting) -> Unit) {
    val offline by desk.engine.offline.collectAsState()
    val p = desk.options
    var model by remember { mutableStateOf("") }
    LaunchedEffect(desk, offline) {
        model = try {
            val status = desk.engine.setupStatus()
            if (status.ready) status.model.substringAfter(" / ") else "未设置"
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { "" }
    }
    val groups = remember { listOf(
        "书写" to listOf(Setting.TYPE to MiuixIcons.Symbol.Notes, Setting.KEYS to MiuixIcons.Symbol.Keyboard,
            Setting.MOTION to MiuixIcons.Symbol.Edit),
        "助手" to listOf(Setting.MODEL to MiuixIcons.Symbol.Processor, Setting.MIND to MiuixIcons.Symbol.BookCourseSchedule,
            Setting.TOOLS to MiuixIcons.Symbol.Scan),
        "隐私与数据" to listOf(Setting.PRIVACY to MiuixIcons.Symbol.Security2, Setting.DESKTOP to MiuixIcons.Symbol.Computer,
            Setting.BACKUP to MiuixIcons.Symbol.Document, Setting.ADVANCED to MiuixIcons.Symbol.Maintenance),
    ) }
    val visible = remember(groups, query) {
        val term = query.trim()
        groups.mapNotNull { (group, rows) ->
            val match = rows.filter { (key, _) ->
                "$group ${key.title} ${key.terms}".contains(term, true) || key == Setting.ADVANCED &&
                    EtaSection.entries.any { "${it.group} ${it.title} ${it.search}".contains(term, true) }
            }
            if (match.isEmpty()) null else group to match
        }
    }
    if (searching) {
        val field = remember { FocusRequester() }
        Entry(query, "搜索设置", Modifier.padding(horizontal = 20.dp).fillMaxWidth().focusRequester(field)) { find(it.take(60)) }
        LaunchedEffect(field) { field.requestFocus() }
    }
    key(searching) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            if (visible.isEmpty()) Label("没有匹配的设置", Modifier.padding(vertical = 24.dp), color = Ink.current.muted)
            visible.forEachIndexed { index, (group, rows) ->
                if (index > 0) {
                    Spacer(Modifier.height(10.dp))
                    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Ink.current.line))
                }
                Label(group, Modifier.padding(top = if (index == 0) 10.dp else 27.dp, bottom = 10.dp)
                    .semantics { heading() }, size = 13, color = Ink.current.muted)
                rows.forEach { (key, icon) ->
                    val status = when (key) {
                        Setting.TYPE -> paperName(p.theme)
                        Setting.MODEL -> model
                        Setting.DESKTOP -> if (offline) "已离线" else "未连接"
                        Setting.PRIVACY -> when { offline -> "完全离线"; p.quiet -> "独写"; else -> "" }
                        else -> ""
                    }
                    SettingRow(key.title, status, icon) { open(key) }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreferenceList(desk: Desk, page: Setting) {
    val p = desk.options
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        when (page) {
            Setting.KEYS -> {
                Flag("打开时唤起键盘", p.autoFocus) { desk.configure(p.copy(autoFocus = it)) }
                Flag("沿纸面右侧滑动升降键盘", p.dragKeyboard) { desk.configure(p.copy(dragKeyboard = it)) }
                Flag("键盘快捷栏", p.shortcuts) { desk.configure(p.copy(shortcuts = it)) }
                if (p.shortcuts) Column(Modifier.padding(horizontal = 20.dp)) { ShortcutPreferences(desk.vault) }
                Flag("成对补齐符号", p.autoPairs) { desk.configure(p.copy(autoPairs = it)) }
                Flag("对话回车时跳出引号", p.dialogueEnter) { desk.configure(p.copy(dialogueEnter = it)) }
                Flag("Markdown 即时排版", p.markdown) { desk.configure(p.copy(markdown = it)) }
                Flag("打字机模式", p.typewriter) { desk.configure(p.copy(typewriter = it)) }
                Flag("专注当前段落", p.focus) { desk.configure(p.copy(focus = it)) }
            }
            Setting.MOTION -> {
                Flag("动态效果", p.motion) { desk.configure(p.copy(motion = it)) }
                if (p.motion) Flag("呼吸光标", p.breathing) { desk.configure(p.copy(breathing = it)) }
                Flag("固定伙伴色", p.fixedColor) { desk.configure(p.copy(fixedColor = it)) }
                Flag("隐藏伙伴回答", p.hide) { desk.configure(p.copy(hide = it)) }
                if (p.motion) Column(Modifier.padding(horizontal = 20.dp)) {
                    PaperSection("移除回答时的效果")
                    FlowRow(Modifier.selectableGroup()) {
                        PaperChoice("随手势", p.departure.isEmpty()) { desk.configure(p.copy(departure = "")) }
                        for (effect in Departure.entries) {
                            val label = when (effect) {
                                Departure.DISSOLVE -> "消弭"
                                Departure.REWIND -> "退格"
                                Departure.DUST -> "尘化"
                                Departure.SHATTER -> "粉碎"
                                Departure.INK -> "收墨"
                            }
                            PaperChoice(label, p.departure == effect.name) { desk.configure(p.copy(departure = effect.name)) }
                        }
                    }
                }
            }
            Setting.PRIVACY -> {
                val offline by desk.engine.offline.collectAsState()
                SwitchPreference(title = "独写", summary = "暂停自动回应和学习。", checked = p.quiet,
                    onCheckedChange = { desk.configure(p.copy(quiet = it)) })
                if (desk.paper.privateEdits && !p.quiet) Column(Modifier.padding(horizontal = 20.dp)) {
                    Label("这篇文稿包含独写内容。自动学习、归书和后台引用已暂停。", color = Ink.current.muted, size = 13)
                    Action("允许此稿重新参与学习与授权任务", chosen = true) {
                        desk.paper = desk.paper.copy(privateEdits = false)
                        desk.changed()
                    }
                }
                SwitchPreference(title = "完全离线", summary = "暂停联网回答、研究和需要网络的约定，本地提醒照常。",
                    checked = offline, onCheckedChange = desk::offline)
                Flag("自动关联作品", p.autoBook) { desk.configure(p.copy(autoBook = it)) }
                Flag("临时指令保留在正文", p.retainInstructions) { desk.configure(p.copy(retainInstructions = it)) }
            }
            Setting.ADVANCED -> {
                Flag("使用内置网页面板", p.webPanel) {
                    desk.classicPanel = false
                    desk.configure(p.copy(webPanel = it))
                }
                Column(Modifier.padding(horizontal = 20.dp)) { EtaPreferences(desk) }
            }
            else -> Unit
        }
        Spacer(Modifier.height(24.dp))
    }
}

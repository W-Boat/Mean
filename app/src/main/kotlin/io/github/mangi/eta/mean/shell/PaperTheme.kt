package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.editor.Departure

internal data class Inks(val paper: Color, val sheet: Color, val ink: Color, val accent: Color, val dark: Boolean) {
    val muted = ink.copy(alpha = if (dark) .78f else .74f)
    val line = ink.copy(alpha = if (dark) .18f else .13f)
    val field = ink.copy(alpha = if (dark) .085f else .05f)
    val tint = accent.copy(alpha = if (dark) .14f else .085f)
}

internal fun inks(theme: Int, dark: Boolean): Inks = when (if (theme == 0) if (dark) 3 else 1 else theme) {
    2 -> Inks(Color(0xfff4f6fa), Color(0xfffdfdff), Color(0xff242932), Color(0xff3e5f86), false)
    3 -> Inks(Color(0xff151516), Color(0xff202022), Color(0xffe8e8ea), Color.White, true)
    4 -> Inks(Color.Black, Color(0xff111113), Color(0xffe8e8ea), Color.White, true)
    5 -> Inks(Color(0xff211b18), Color(0xff302722), Color(0xffeee1d1), Color(0xffe7b98a), true)
    6 -> Inks(Color(0xffedf2ed), Color(0xfff8fbf7), Color(0xff222d29), Color(0xff345f54), false)
    else -> Inks(Color.White, Color(0xfff8f8f9), Color(0xff252527), Color(0xff171719), false)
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
    val colors = Ink.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp))
        .toggleable(value = enabled, role = Role.Switch, onValueChange = flip).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Label(label, Modifier.weight(1f).padding(end = 16.dp))
        Box(Modifier.size(40.dp, 24.dp).background(if (enabled) colors.accent else colors.field, CircleShape)
            .border(1.dp, if (enabled) colors.accent else colors.ink.copy(alpha = .48f), CircleShape).padding(4.dp)) {
            Box(Modifier.size(16.dp).align(if (enabled) Alignment.CenterEnd else Alignment.CenterStart)
                .background(if (enabled) colors.sheet else colors.muted, CircleShape))
        }
    }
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
        Label("›", size = 20, color = Ink.current.muted)
    }
}

@Composable
private fun Step(label: String, value: String, less: Boolean, more: Boolean, shift: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(label, Modifier.weight(1f))
        Action("−", Modifier.semantics { contentDescription = "减小$label" }, enabled = less) { shift(-1) }
        Box(Modifier.widthIn(min = 52.dp), contentAlignment = Alignment.Center) { Label(value, strong = true) }
        Action("＋", Modifier.semantics { contentDescription = "增大$label" }, enabled = more) { shift(1) }
    }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemePalette(p: PaperOptions, choose: (Int) -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = Ink.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minimum = maxOf(62.dp, 36.dp * LocalDensity.current.fontScale + 14.dp)
        val count = ((maxWidth + 8.dp) / (minimum + 8.dp)).toInt().coerceIn(1, 7)
        val columns = if (count in 5..6) 4 else count
        val width = (maxWidth - 8.dp * (columns - 1)) / columns
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("系统", "纸", "雾", "墨", "纯黑", "茶夜", "青灰").forEachIndexed { i, title ->
                val sample = inks(i, dark)
                val active = p.theme == i
                val shape = RoundedCornerShape(12.dp)
                Column(Modifier.width(width).clip(shape).background(sample.paper)
                    .border(if (active) 2.dp else 1.dp, if (active) colors.accent else colors.line, shape)
                    .selectable(active, role = Role.RadioButton) { choose(i) }.padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Label(title, size = 14, color = sample.ink, strong = active)
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.width(if (active) 26.dp else 14.dp).height(3.dp).background(sample.accent, CircleShape))
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp)
        .background(colors.sheet, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Label("排版预览", size = 13, color = colors.accent, strong = true)
        BasicText("风从窗边经过，翻动了书页。", Modifier.padding(top = 6.dp),
            style = TextStyle(color = colors.ink, fontSize = p.font.sp, lineHeight = (p.font * p.spacing).sp,
                fontFamily = if (p.serif) FontFamily.Serif else FontFamily.Default), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Options(desk: Desk) {
    val p = desk.options
    val offline by desk.engine.offline.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        PaperLink("开始与权限") { desk.page = Page.SETUP }
        PaperLink("电脑连接") { desk.page = Page.DESKTOP }
        EtaPreferences(desk)
        PaperLink("模型与输出长度") { desk.page = Page.WRITE; desk.show(0, .9f) }
        PaperLink("人格与记忆") { desk.page = Page.PERSONALITY }
        PaperSection("纸面")
        Flag("使用内置网页面板", p.webPanel) {
            desk.classicPanel = false
            desk.configure(p.copy(webPanel = it))
        }
        ThemePalette(p) { desk.configure(p.copy(theme = it)) }
        Step("字号", p.font.toInt().toString(), p.font > 13f, p.font < 36f) { desk.configure(p.copy(font = (p.font + it).coerceIn(13f, 36f))) }
        Step("行高", "%.2f".format(p.spacing), p.spacing > 1.1f, p.spacing < 2.5f) { desk.configure(p.copy(spacing = (p.spacing + it * .05f).coerceIn(1.1f, 2.5f))) }
        Step("页边距", p.margins.toInt().toString(), p.margins > 12f, p.margins < 54f) { desk.configure(p.copy(margins = (p.margins + 2 * it).coerceIn(12f, 54f))) }
        Step("段间距", p.gap.toInt().toString(), p.gap > 0f, p.gap < 36f) { desk.configure(p.copy(gap = (p.gap + 2 * it).coerceIn(0f, 36f))) }
        Step("首行缩进", "${p.indent} 字", p.indent > 0, p.indent < 4) { desk.configure(p.copy(indent = (p.indent + it).coerceIn(0, 4))) }
        Flag("衬线字体", p.serif) { desk.configure(p.copy(serif = it)) }
        Entry(p.family, "系统字体族名称，留空跟随默认", Modifier.fillMaxWidth()) { desk.configure(p.copy(family = it.take(80))) }
        PaperSection("书写")
        Flag("打开时唤起键盘", p.autoFocus) { desk.configure(p.copy(autoFocus = it)) }
        Flag("键盘快捷栏", p.shortcuts) { desk.configure(p.copy(shortcuts = it)) }
        if (p.shortcuts) io.github.mangi.eta.mean.editor.ShortcutPreferences(desk.vault)
        Flag("打字机模式", p.typewriter) { desk.configure(p.copy(typewriter = it)) }
        Flag("专注当前段落", p.focus) { desk.configure(p.copy(focus = it)) }
        Flag("Markdown 即时排版", p.markdown) { desk.configure(p.copy(markdown = it)) }
        Flag("成对补齐符号", p.autoPairs) { desk.configure(p.copy(autoPairs = it)) }
        Flag("对话回车时跳出引号", p.dialogueEnter) { desk.configure(p.copy(dialogueEnter = it)) }
        Flag("沿纸面右侧滑动升降键盘", p.dragKeyboard) { desk.configure(p.copy(dragKeyboard = it)) }
        PaperSection("光标与陪伴")
        Flag("动态效果", p.motion) { desk.configure(p.copy(motion = it)) }
        if (p.motion) Flag("呼吸光标", p.breathing) { desk.configure(p.copy(breathing = it)) }
        Flag("固定伙伴色", p.fixedColor) { desk.configure(p.copy(fixedColor = it)) }
        Label("移除回答时的效果", Modifier.padding(top = 8.dp), size = 14, color = Ink.current.muted)
        FlowRow(Modifier.selectableGroup()) {
            val effects = listOf("") + Departure.entries.map { it.name }
            listOf("随手势", "消弭", "退格", "尘化", "粉碎", "收墨").forEachIndexed { index, label ->
                PaperChoice(label, p.departure == effects[index]) { desk.configure(p.copy(departure = effects[index])) }
            }
        }
        Flag("自动关联作品", p.autoBook) { desk.configure(p.copy(autoBook = it)) }
        Flag("临时指令保留在正文", p.retainInstructions) { desk.configure(p.copy(retainInstructions = it)) }
        Flag("隐藏伙伴回答", p.hide) { desk.configure(p.copy(hide = it)) }
        PaperSection("隐私与联网")
        Flag("独写", p.quiet) { desk.configure(p.copy(quiet = it)) }
        if (desk.paper.privateEdits && !p.quiet) {
            Label("这篇文稿包含独写内容。自动学习、归书和后台引用已暂停。", color = Ink.current.muted, size = 13)
            Action("允许此稿重新参与学习与授权任务") {
                desk.paper = desk.paper.copy(privateEdits = false)
                desk.changed()
            }
        }
        Flag("完全离线", offline, desk::offline)
        Label("独写会暂停自动回应和学习。完全离线还会暂停联网研究和需要网络的约定。", color = Ink.current.muted, size = 13)
        Spacer(Modifier.height(30.dp))
    }
}

package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.mean.editor.Departure

internal data class Inks(val paper: Color, val sheet: Color, val ink: Color, val accent: Color, val dark: Boolean) {
    val muted = ink.copy(alpha = .7f)
    val line = ink.copy(alpha = .12f)
}

internal fun inks(theme: Int, dark: Boolean): Inks = when (if (theme == 0) if (dark) 3 else 1 else theme) {
    2 -> Inks(Color(0xfff7f8fa), Color.White, Color(0xff25272b), Color(0xff4d6588), false)
    3 -> Inks(Color(0xff151617), Color(0xff202223), Color(0xffdadbd8), Color(0xffa1bfbc), true)
    4 -> Inks(Color.Black, Color(0xff101011), Color(0xffe0e0dc), Color(0xffa8c7bd), true)
    else -> Inks(Color(0xfff8f7f3), Color(0xfffdfcf9), Color(0xff292925), Color(0xff42695e), false)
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
internal fun Action(label: String, modifier: Modifier = Modifier, chosen: Boolean = false, click: () -> Unit) {
    Box(modifier.defaultMinSize(48.dp, 48.dp).clip(RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClick = click).padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        Label(label, size = 14, color = if (chosen) Ink.current.accent else Ink.current.muted, strong = chosen)
    }
}

@Composable
internal fun Entry(value: String, hint: String, modifier: Modifier = Modifier, edit: (String) -> Unit) {
    val colors = Ink.current
    BasicTextField(value, edit, modifier.defaultMinSize(minHeight = 48.dp)
        .background(colors.ink.copy(alpha = .055f), RoundedCornerShape(12.dp)).padding(12.dp),
        textStyle = TextStyle(color = colors.ink, fontSize = 16.sp), cursorBrush = SolidColor(colors.accent),
        maxLines = 5, decorationBox = { field -> Box { if (value.isEmpty()) Label(hint, color = colors.muted); field() } })
}

@Composable
internal fun Flag(label: String, enabled: Boolean, flip: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics { stateDescription = if (enabled) "开" else "关" }
        .clickable(role = Role.Switch) { flip(!enabled) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(label, Modifier.weight(1f))
        Box(Modifier.size(36.dp, 21.dp).background(if (enabled) Ink.current.accent else Ink.current.line, RoundedCornerShape(20.dp)).padding(3.dp)) {
            Box(Modifier.size(15.dp).align(if (enabled) Alignment.CenterEnd else Alignment.CenterStart)
                .background(Ink.current.sheet, RoundedCornerShape(10.dp)))
        }
    }
}

@Composable
private fun Step(label: String, value: String, shift: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label(label, Modifier.weight(1f)); Action("−") { shift(-1) }; Label(value); Action("＋") { shift(1) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Options(desk: Desk) {
    val p = desk.options
    val offline by desk.engine.offline.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        Action("开始与权限  ›", chosen = true) { desk.page = Page.SETUP }
        Action("模型与输出长度  ›") { desk.page = Page.WRITE; desk.show(0, .9f) }
        Action("人格与记忆  ›") { desk.page = Page.PERSONALITY }
        Spacer(Modifier.height(18.dp))
        Label("纸面", strong = true, size = 18)
        FlowRow {
            listOf("系统", "纸", "雾", "墨", "纯黑").forEachIndexed { i, name ->
                Action(name, chosen = p.theme == i) { desk.configure(p.copy(theme = i)) }
            }
        }
        Step("字号", p.font.toInt().toString()) { desk.configure(p.copy(font = (p.font + it).coerceIn(13f, 36f))) }
        Step("行高", "%.2f".format(p.spacing)) { desk.configure(p.copy(spacing = (p.spacing + it * .05f).coerceIn(1.1f, 2.5f))) }
        Step("页边距", p.margins.toInt().toString()) { desk.configure(p.copy(margins = (p.margins + 2 * it).coerceIn(12f, 54f))) }
        Step("段间距", p.gap.toInt().toString()) { desk.configure(p.copy(gap = (p.gap + 2 * it).coerceIn(0f, 36f))) }
        Step("首行缩进", "${p.indent} 字") { desk.configure(p.copy(indent = (p.indent + it).coerceIn(0, 4))) }
        Flag("衬线字体", p.serif) { desk.configure(p.copy(serif = it)) }
        Entry(p.family, "系统字体族名称，留空跟随默认", Modifier.fillMaxWidth()) { desk.configure(p.copy(family = it.take(80))) }
        Spacer(Modifier.height(20.dp))
        Label("书写", strong = true, size = 18)
        Flag("打开时唤起键盘", p.autoFocus) { desk.configure(p.copy(autoFocus = it)) }
        Flag("键盘快捷栏", p.shortcuts) { desk.configure(p.copy(shortcuts = it)) }
        Flag("打字机模式", p.typewriter) { desk.configure(p.copy(typewriter = it)) }
        Flag("专注当前段落", p.focus) { desk.configure(p.copy(focus = it)) }
        Flag("Markdown 即时排版", p.markdown) { desk.configure(p.copy(markdown = it)) }
        Flag("成对补齐符号", p.autoPairs) { desk.configure(p.copy(autoPairs = it)) }
        Flag("对话回车时跳出引号", p.dialogueEnter) { desk.configure(p.copy(dialogueEnter = it)) }
        Flag("沿纸面右侧滑动升降键盘", p.dragKeyboard) { desk.configure(p.copy(dragKeyboard = it)) }
        Spacer(Modifier.height(20.dp))
        Label("光标与陪伴", strong = true, size = 18)
        Flag("动态效果", p.motion) { desk.configure(p.copy(motion = it)) }
        if (p.motion) Flag("呼吸光标", p.breathing) { desk.configure(p.copy(breathing = it)) }
        Flag("固定伙伴色", p.fixedColor) { desk.configure(p.copy(fixedColor = it)) }
        FlowRow {
            val effects = listOf("") + Departure.entries.map { it.name }
            listOf("随手势", "消弭", "退格", "尘化", "粉碎", "收墨").forEachIndexed { index, label ->
                Action(label, chosen = p.departure == effects[index]) { desk.configure(p.copy(departure = effects[index])) }
            }
        }
        Flag("自动关联作品", p.autoBook) { desk.configure(p.copy(autoBook = it)) }
        Flag("临时指令保留在正文", p.retainInstructions) { desk.configure(p.copy(retainInstructions = it)) }
        Flag("隐藏伙伴回答", p.hide) { desk.configure(p.copy(hide = it)) }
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

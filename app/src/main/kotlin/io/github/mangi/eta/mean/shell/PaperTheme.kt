package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.preference.SwitchPreference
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
    else -> Inks(Color.White, Color(0xfffcfcfc), Color(0xff252527), Color(0xff405f5b), false)
}

internal object PaperRhythm {
    val target = 48.dp
    val side = 24.dp
    val cardRadius = 19.dp
    const val press = 72
    const val release = 145
    const val returnDuration = 180
    const val edgeDamping = .94f
    const val edgeStiffness = 395f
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
internal fun Chevron() {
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

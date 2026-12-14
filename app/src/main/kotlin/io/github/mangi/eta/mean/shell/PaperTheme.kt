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

// The paper palette uses CSS color-mix(in srgb), including for the companion's pen.
internal fun Color.mixInk(other: Color, amount: Float) = Color(
    red + (other.red - red) * amount,
    green + (other.green - green) * amount,
    blue + (other.blue - blue) * amount,
)

internal data class Inks(
    val paper: Color, val sheet: Color, val ink: Color, val partner: Color, val dark: Boolean,
    val muted: Color = if (dark) Color(0xffb3b6c1) else Color(0xff696e76),
    val blue: Color = if (dark) Color(0xffa7c5ff) else Color(0xff234eab),
) {
    val accent = blue
    val inverse = paper
    val red = if (dark) Color(0xffffada7) else Color(0xffad362e)
    val mist = paper.mixInk(ink, .047f)
    val stroke = paper.mixInk(ink, .10f)
    val wash = paper.mixInk(blue, .09f)
    val line = stroke
    val field = mist
    val tint = wash
}

private fun palette(paper: Color, ink: Color, muted: Color, blue: Color, dark: Boolean = false) =
    Inks(paper, paper, ink, ink.mixInk(blue, .8f), dark, muted, blue)

// Persisted IDs 1–6 match the palette order. Keep warm paper at 7 for existing manuscripts.
private val paperInks = listOf(
    palette(Color.White, Color(0xff252527), Color(0xff696e76), Color(0xff234eab)),
    palette(Color(0xfff4f5f7), Color(0xff242830), Color(0xff606873), Color(0xff184aab)),
    palette(Color(0xff212226), Color(0xfff4f4f2), Color(0xffb3b6c1), Color(0xffa7c5ff), dark = true),
    palette(Color.Black, Color(0xfff4f4f4), Color(0xffbbbcc2), Color(0xffa9c6ff), dark = true),
    palette(Color(0xff302b27), Color(0xfffff2df), Color(0xffd4c1b2), Color(0xfff0c28d), dark = true),
    palette(Color(0xffe9f0ee), Color(0xff162f32), Color(0xff556763), Color(0xff136362)),
    palette(Color(0xfffcf8ef), Color(0xff272829), Color(0xff646464), Color(0xff356761)),
)

internal fun inks(theme: Int, dark: Boolean): Inks =
    paperInks.getOrNull(if (theme == 0 && dark) 2 else theme - 1) ?: paperInks.first()

internal object PaperRhythm {
    val target = 48.dp
    val side = 24.dp
    val cardRadius = 26.dp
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
        Label(label, size = if (compactMenu()) 14 else 15,
            color = if (enabled) colors.blue else colors.blue.copy(alpha = .45f), strong = chosen)
    }
}

@Composable
internal fun Entry(value: String, hint: String, modifier: Modifier = Modifier, edit: (String) -> Unit) {
    val colors = Ink.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(15.dp)
    BasicTextField(value, edit, modifier.heightIn(min = 48.dp).onFocusChanged { focused = it.isFocused }
        .semantics { if (hint.isNotBlank()) contentDescription = hint }
        .background(colors.field, shape)
        .border(1.5.dp, if (focused) colors.blue else Color.Transparent, shape),
        textStyle = TextStyle(color = colors.ink, fontSize = 16.sp, lineHeight = 25.6.sp),
        cursorBrush = SolidColor(colors.accent), maxLines = 5,
        decorationBox = { field ->
            Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Label(hint, size = 16, color = colors.muted)
                field()
            }
        })
}

@Composable
internal fun Flag(label: String, enabled: Boolean, flip: (Boolean) -> Unit) {
    LeafSwitch(label, enabled, change = flip)
}

@Composable
internal fun PaperSection(title: String) {
    Spacer(Modifier.height(18.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.current.line))
    Label(title, Modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading() }, size = 17, strong = true)
}

@Composable
internal fun PaperLink(title: String, detail: String = "", status: String = "", go: () -> Unit) {
    LeafMenuRow(title, "", detail, status, Modifier, go)
}

@Composable
internal fun Chevron() {
    LeafIcon("next", color = Ink.current.muted, size = 16.dp)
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

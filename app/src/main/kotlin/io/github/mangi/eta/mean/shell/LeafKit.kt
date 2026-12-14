package io.github.mangi.eta.mean.shell

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Original 24 × 24 geometry. The surrounding control owns the label and touch target.
internal val leafPaths = mapOf(
    "back" to "M15 5 8 12l7 7",
    "next" to "m9 5 7 7-7 7",
    "close" to "M6 6l12 12M6 18 18 6",
    "yes" to "M4.5 12.7 9.4 17 20 6.5",
    "add" to "M5 12h14M12 5v14",
    "paper" to "M6 3h8l5 5v11q0 2-2 2H6q-2 0-2-2V5q0-2 2-2ZM14 3v5h5M8 12h7M8 16h5",
    "book" to "M3 5Q7 3 12 6q5-3 9-1v14q-4-2-9 1-5-3-9-1ZM12 6v14",
    "task" to "M20 12a8 8 0 1 1-16 0 8 8 0 1 1 16 0M12 7v5l3 2",
    "gear" to "M4 7h5M13 7h7M4 17h8M16 17h4M13 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M16 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0",
    "pin" to "M9 12v-5a4 4 0 0 1 8 0v9a6 6 0 0 1-12 0V7M13 7v9a2 2 0 0 1-4 0v-4",
    "edit" to "M5 14 16 3l5 5-11 11-6 1Zm8-8 5 5",
    "ask" to "M14 16a5 5 0 1 1 2-4v2a2.5 2.5 0 0 0 5 0v-2a9 9 0 1 0-4 7.5M16 12V8",
    "search" to "M16 10a6 6 0 1 1-12 0 6 6 0 0 1 12 0m-1 5 5 5",
    "undo" to "M4 10h10a6 6 0 0 1 0 12M9 5l-5 5 5 5",
    "redo" to "M20 10H10a6 6 0 0 0 0 12M15 5l5 5-5 5",
    "etc" to "M5 12h.15M12 12h.15M19 12h.15",
    "star" to "M12 3 15 9 21 10 16.5 14.5 18 21 12 18 6 21l1.5-6.5L3 10l6-1Z",
    "moon" to "M20 15A9 9 0 0 1 9 4a9 9 0 1 0 11 11Z",
    "voice" to "M9 6a3 3 0 1 1 6 0v5a3 3 0 1 1-6 0ZM5 10a7 7 0 0 0 14 0M12 17v4",
    "person" to "M16 7a4 4 0 1 1-8 0 4 4 0 1 1 8 0M4 21a8 7 0 0 1 16 0",
    "pc" to "M3 5h18v12H3ZM12 17v4M8 21h8",
    "shield" to "M12 3 4 6v6q1 6 8 9 7-3 8-9V6ZM9 12l2 2 4-4",
    "branch" to "M7 3v18m0-9q10 0 10-8M14 18h6m-3-3v6",
    "layers" to "M3 8 12 3l9 5-9 5ZM3 12l9 5 9-5M3 16l9 5 9-5",
    "archive" to "M3 4h18v4H3ZM5 8v12h14V8m-9 4h4",
    "line" to "M5 7h14M5 12h9M5 17h14",
    "enter" to "M20 5v8q0 2-2 2H5m5-5-5 5 5 5",
    "image" to "M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2ZM3 16l5-5 6 6 3-3 4 4M15 8.5a1.5 1.5 0 1 0 3 0 1.5 1.5 0 1 0-3 0",
    "tool" to "M4 6h16v12H4zM8 10h.2M12 10h.2M16 10h.2M9 14h6",
    "more" to "M4 5h6v5H4zM14 5h6v5h-6zM4 14h6v5H4zM14 14h6v5h-6z",
    "resume" to "M5 7h14v10H8l-3 3zM9 11h6",
    "refresh" to "M4 11a8 8 0 1 1 2 7M4 5v6h6",
    "trash" to "M5 6h14M10 3h4m-8 3 1 14h10l1-14m-8 4v6m4-6v6",
    "help" to "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M9 9a3 3 0 1 1 5 2c-1.5 1-2 1.5-2 3m0 3h.01",
    "down" to "m6 9 6 6 6-6",
    "up" to "m6 15 6-6 6 6",
    "expand" to "M4 10V4h6M14 4h6v6M20 14v6h-6M10 20H4v-6",
    "heart" to "M12 20C8 16 3 13 3 8c0-5 6-6 9-2 3-4 9-3 9 2 0 5-5 8-9 12Z",
)

@Composable
internal fun LeafIcon(name: String, modifier: Modifier = Modifier, color: Color = Ink.current.ink, size: Dp = 21.dp) {
    if (name.isBlank()) return
    val path = remember(name) {
        PathParser().parsePathString(leafPaths[name] ?: leafPaths.getValue("help")).toPath()
    }
    val directional = when (name) {
        "back", "next", "undo", "redo", "enter" -> true
        else -> false
    }
    val line = if (name == "etc") dotsStroke else iconStroke
    Spacer(modifier.size(size).drawBehind {
        val factor = this.size.minDimension / 24f
        val mirror = directional && layoutDirection == LayoutDirection.Rtl
        translate(center.x - 12f * factor, center.y - 12f * factor) {
            scale(factor, pivot = Offset.Zero) {
                if (mirror) scale(-1f, 1f, pivot = Offset(12f, 12f)) { drawPath(path, color, style = line) }
                else drawPath(path, color, style = line)
            }
        }
    })
}

private val iconStroke = Stroke(width = 1.65f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val dotsStroke = Stroke(width = 3.3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
internal val LocalLeafFlow = staticCompositionLocalOf { false }

@Composable
internal fun compactMenu(): Boolean {
    val px = LocalWindowInfo.current.containerSize.width
    return px > 0 && px < with(LocalDensity.current) { 375.dp.roundToPx() }
}

// Column measures all children once, including wrapped text. The draw pass alone reads row offsets.
private class LeafRows : Arrangement.Vertical {
    override val spacing = 1.dp
    var starts by mutableStateOf(IntArray(0))
        private set

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val gap = spacing.roundToPx()
        var y = 0
        for (index in sizes.indices) {
            outPositions[index] = y
            y += sizes[index] + gap
        }
        starts = outPositions
    }
}

@Composable
internal fun LeafGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = Ink.current
    val rows = remember { LeafRows() }
    val inset = if (compactMenu() || LocalLeafFlow.current) 12.dp else 16.dp
    Column(modifier.fillMaxWidth().padding(top = 12.dp, bottom = 17.dp)
        .clip(RoundedCornerShape(20.dp)).background(colors.mist).padding(horizontal = inset, vertical = 4.dp)
        .drawBehind {
            val starts = rows.starts
            val thickness = rows.spacing.roundToPx().toFloat()
            for (index in 1 until starts.size) {
                drawRect(colors.stroke, Offset(0f, starts[index] - thickness), Size(size.width, thickness))
            }
        }, verticalArrangement = rows, content = content)
}

@Composable
private fun RowScope.MenuLabel(title: String, detail: String, status: String, compact: Boolean) {
    val colors = Ink.current
    val stacked = compact || LocalLeafFlow.current || LocalDensity.current.fontScale >= 1.3f || status.length > 6
    val size = if (compact || LocalLeafFlow.current) 15 else 16
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        BasicText(title, style = TextStyle(color = colors.ink, fontSize = size.sp, lineHeight = (size * 1.5f).sp,
            letterSpacing = (size * .01f).sp))
        if (detail.isNotBlank()) BasicText(detail, style = TextStyle(color = colors.muted, fontSize = 13.6.sp,
            lineHeight = 21.sp, letterSpacing = .16.sp))
        if (status.isNotBlank() && stacked) Label(status, size = 14, color = colors.muted)
    }
    if (status.isNotBlank() && !stacked) Label(status, size = 14, color = colors.muted)
}

@Composable
internal fun LeafMenu(title: String, icon: String = "", detail: String = "", modifier: Modifier = Modifier, click: () -> Unit) {
    LeafMenuRow(title, icon, detail, "", modifier, click)
}

@Composable
internal fun LeafMenuRow(title: String, icon: String, detail: String, status: String, modifier: Modifier, click: () -> Unit) {
    val compact = compactMenu()
    Row(modifier.fillMaxWidth().heightIn(min = 53.dp).clip(RoundedCornerShape(10.dp))
        .clickable(role = Role.Button, onClick = click).padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 13.dp)) {
        if (icon.isNotBlank()) LeafIcon(icon)
        MenuLabel(title, detail, status, compact)
        Chevron()
    }
}

@Composable
internal fun LeafSwitch(title: String, checked: Boolean, detail: String = "", modifier: Modifier = Modifier,
                        enabled: Boolean = true, change: (Boolean) -> Unit) {
    val compact = compactMenu()
    val colors = Ink.current
    val feedback = LocalIndication.current as? PaperPress
    val haptic = LocalHapticFeedback.current
    val motion = feedback?.motion != false
    val progress by animateFloatAsState(if (checked) 1f else 0f,
        if (motion) tween(200, easing = CubicBezierEasing(.21f, .79f, .2f, 1f)) else snap(), label = "leafSwitch")
    Row(modifier.fillMaxWidth().heightIn(min = 53.dp).alpha(if (enabled) 1f else .45f)
        .clip(RoundedCornerShape(10.dp)).toggleable(checked, enabled = enabled, role = Role.Switch) { next ->
            if (feedback?.haptic == true) {
                haptic.performHapticFeedback(if (next) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            }
            change(next)
        }.padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 13.dp)) {
        MenuLabel(title, detail, "", compact)
        Spacer(Modifier.size(42.dp, 25.dp).drawWithCache {
            val off = colors.paper.mixInk(colors.ink, .21f)
            onDrawBehind {
                val amount = if (motion) progress else if (checked) 1f else 0f
                val direction = if (layoutDirection == LayoutDirection.Rtl) 1f - amount else amount
                drawRoundRect(off.mixInk(colors.blue, amount), cornerRadius = CornerRadius(size.height / 2f))
                drawCircle(Color.White, 9.5.dp.toPx(), Offset((12.5f + 17f * direction).dp.toPx(), center.y))
            }
        })
    }
}

@Composable
internal fun LeafButton(label: String, modifier: Modifier = Modifier, icon: String = "", soft: Boolean = false,
                        danger: Boolean = false, enabled: Boolean = true, click: () -> Unit) {
    val colors = Ink.current
    val fill = when {
        danger -> colors.red
        soft -> colors.mist
        else -> colors.blue
    }
    val foreground = if (soft && !danger) colors.ink else colors.inverse
    val inset = if (compactMenu()) 12.dp else 19.dp
    Row(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).alpha(if (enabled) 1f else .45f)
        .clip(RoundedCornerShape(18.dp)).clickable(enabled = enabled, role = Role.Button, onClick = click).background(fill)
        .padding(horizontal = inset, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)) {
        if (icon.isNotBlank()) LeafIcon(icon, color = foreground, size = 18.dp)
        BasicText(label, style = TextStyle(color = foreground, fontSize = 15.sp, fontWeight = FontWeight(550),
            letterSpacing = .15.sp, lineHeight = 21.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center))
    }
}

package io.github.mangi.eta.mean.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Each row is one point in the story. The model supplies text only, never UI or actions.
internal val reservedCardText = Regex("```|[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u202A-\\u202E\\u2066-\\u2069]")

internal fun ResponseCard.validDialogue(): Boolean {
    if (kind != "dialogue" || v != 1 || title.isBlank() || title.length > 160 || reservedCardText.containsMatchIn(title)) return false
    if (rows.size !in 1..6) return false
    return rows.all { row ->
        row.size in 4..6 && row.first().length <= 24 && row.none {
            it.isBlank() || it.length > 512 || reservedCardText.containsMatchIn(it)
        } && row.drop(2).map { it.trim() }.distinct().size == row.size - 2
    }
}

internal data class StoryMoment(val label: String, val context: String, val lines: List<String>)

internal fun ResponseCard.moments(): List<StoryMoment> = rows.map { row ->
    StoryMoment(row[0].trim(), row[1].trim(), row.drop(2).map { it.trim() })
}

/** Keep just two ordinals in saved state. No manuscript text goes into the instance bundle. */
internal data class StoryPick(val moment: Int = 0, val line: Int = -1) {
    fun at(index: Int) = if (index == moment) this else StoryPick(index)
    fun insertion(moments: List<StoryMoment>, streaming: Boolean): String? =
        if (streaming) null else moments.getOrNull(moment)?.lines?.getOrNull(line)
}

private val pickSaver = listSaver<StoryPick, Int>(
    save = { listOf(it.moment, it.line) },
    restore = { StoryPick(it[0], it[1]) },
)

@Composable
internal fun StorySurface(
    id: String,
    card: ResponseCard,
    streaming: Boolean,
    motion: Boolean,
    insert: (String) -> Unit,
) {
    val ink = Ink.current
    val moments = remember(card) { card.moments() }
    var pick by rememberSaveable(id, card, stateSaver = pickSaver) { mutableStateOf(StoryPick()) }
    val index = pick.moment.coerceIn(moments.indices)
    val active = moments[index]
    val available = pick.insertion(moments, streaming)
    val appear = remember(id, card, motion) { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(appear) {
        if (motion) appear.animateTo(1f, tween(490))
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Label(card.title, Modifier.semantics { heading() }, size = 18, strong = true)
        if (moments.size > 1) StoryRail(moments, index, motion, Modifier.fillMaxWidth().graphicsLayer {
            alpha = .45f + .55f * appear.value
            translationY = 4.dp.toPx() * (1f - appear.value)
        }) { pick = pick.at(it) }
        else Label(active.label, Modifier.padding(top = 8.dp), color = ink.muted, size = 14)

        // Key the entrance only. Replacing the whole panel would drop the scroll position.
        val change = remember(index, motion) { Animatable(if (motion) 0f else 1f) }
        LaunchedEffect(change) {
            if (motion) change.animateTo(1f, tween(310))
        }
        Column(Modifier.fillMaxWidth().graphicsLayer {
            val progress = minOf(appear.value, change.value)
            alpha = .22f + .78f * progress
            translationY = 7.dp.toPx() * (1f - progress)
        }) {
            val context = if (moments.size > 1 && active.label.length > 4) "${active.label}\n${active.context}" else active.context
            Label(context, Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, size = 15, color = ink.muted)
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                active.lines.forEachIndexed { at, line ->
                    DialogueLine(line, pick.line == at, motion) { pick = StoryPick(index, at) }
                }
            }
        }
        val caption = when {
            streaming -> "正在生成对白…"
            available == null -> "请选择一句对白"
            else -> "已选第 ${pick.line + 1} 句"
        }
        Label(caption, Modifier.padding(top = 12.dp), color = ink.muted, size = 13)
        Action("写进正文", Modifier.fillMaxWidth().padding(top = 6.dp)
            .semantics { stateDescription = caption }
            .background(if (available != null) ink.tint else ink.field, RoundedCornerShape(14.dp)),
            chosen = true, enabled = available != null) {
            // Read the live selection again on click, including a rapid second tap.
            val selected = pick.insertion(moments, streaming) ?: return@Action
            pick = StoryPick(index)
            insert(selected)
        }
    }
}

@Composable
private fun DialogueLine(line: String, selected: Boolean, motion: Boolean, choose: () -> Unit) {
    val ink = Ink.current
    val amount = animateFloatAsState(if (selected) 1f else 0f, if (motion) tween(185) else snap(), label = "对白选中")
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(shape)
        .border(1.dp, if (selected) ink.accent else ink.line, shape)
        .selectable(selected, role = Role.RadioButton, onClick = choose)
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(line, Modifier.weight(1f), style = TextStyle(color = if (selected) ink.accent else ink.ink,
            fontSize = 17.sp, lineHeight = 29.sp, fontFamily = FontFamily.Serif))
        Spacer(Modifier.padding(start = 10.dp).size(18.dp).drawBehind {
            drawCircle(if (selected) ink.accent else ink.muted, radius = 7.dp.toPx(), style = Stroke(1.2.dp.toPx()))
            if (amount.value > 0f) drawCircle(ink.accent, radius = 4.5.dp.toPx() * amount.value)
        })
    }
}

@Composable
private fun StoryRail(
    moments: List<StoryMoment>,
    index: Int,
    motion: Boolean,
    modifier: Modifier,
    choose: (Int) -> Unit,
) {
    val ink = Ink.current
    val cursor = animateFloatAsState(index.toFloat(), if (motion) tween(500, easing = FastOutSlowInEasing) else snap(),
        label = "情节点")
    val count = moments.size
    // Equal slots keep the animated marker centred on its label, including in RTL.
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val scale = density.fontScale.coerceAtLeast(1f)
        val slot = maxOf(maxWidth / count, 74.dp * scale)
        val scroll = rememberScrollState()
        val target = with(density) { (slot * (index + .5f) - maxWidth / 2).roundToPx().coerceAtLeast(0) }
        LaunchedEffect(scroll, target, motion) {
            if (motion) scroll.animateScrollTo(target, tween(260)) else scroll.scrollTo(target)
        }
        Row(Modifier.horizontalScroll(scroll).selectableGroup().drawWithCache {
            val step = size.width / count
            val y = 23.dp.toPx()
            val radius = 3.dp.toPx()
            val stroke = Stroke(1.dp.toPx())
            val path = Path().apply {
                moveTo(step * .5f, y)
                for (i in 1 until count) {
                    val x = (i - .5f) * step
                    cubicTo(x + step * .4f, y - radius * 2, x + step * .6f, y + radius * 2, x + step, y)
                }
            }
            onDrawBehind {
                drawPath(path, ink.line, style = stroke)
                repeat(count) { drawCircle(ink.muted, radius, Offset((it + .5f) * step, y)) }
                val x = step * (.5f + cursor.value)
                val point = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - x else x, y)
                drawCircle(ink.tint, radius * 3.5f, point)
                drawCircle(ink.accent, radius * 2.45f, point, style = stroke)
                drawCircle(ink.accent, radius * 1.35f, point)
            }
        }) {
            moments.forEachIndexed { i, moment ->
                Box(Modifier.width(slot).heightIn(min = 62.dp).selectable(i == index, role = Role.Tab) { choose(i) }
                    .padding(start = 4.dp, end = 4.dp, top = 36.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                    Label(moment.label, size = 14, color = if (i == index) ink.accent else ink.muted, strong = i == index, lines = 2)
                }
            }
        }
    }
}

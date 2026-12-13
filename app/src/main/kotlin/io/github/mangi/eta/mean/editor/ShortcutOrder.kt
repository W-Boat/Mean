package io.github.mangi.eta.mean.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.mangi.eta.mean.shell.Action
import io.github.mangi.eta.mean.shell.Ink

/** One pointer owner for all rows. Only the moving key reads the displacement, during drawing. */
@Composable
internal fun ShortcutOrder(pinned: List<Shortcut>, selected: Int?, select: (Int?) -> Unit) {
    val colors = Ink.current
    val density = LocalDensity.current
    val updateSelection by rememberUpdatedState(select)
    val currentSelection by rememberUpdatedState(selected)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth.value / (60f * density.fontScale.coerceAtLeast(1f))).toInt().coerceIn(1, 8)
        val height = maxOf(52.dp, (40f * density.fontScale).dp)
        var held by remember(pinned, columns) { mutableStateOf<Int?>(null) }
        var drop by remember(pinned, columns) { mutableStateOf<Int?>(null) }
        var displacement by remember(pinned, columns) { mutableStateOf(Offset.Zero) }
        fun move(from: Int, to: Int): Boolean {
            if (from == to || to !in pinned.indices) return false
            ShortcutStore.change { if (it.pinned == pinned) it.move(from, to - from) else it }
            updateSelection(to.takeIf { currentSelection == from })
            return true
        }
        fun cancelDrag() {
            held = null
            drop = null
            displacement = Offset.Zero
        }
        Column(Modifier.fillMaxWidth().testTag("mean_shortcut_order").pointerInput(pinned, columns) {
            var origin = Offset.Zero
            fun index(at: Offset) = shortcutDropIndex(at.x, at.y, size.width.toFloat(), size.height.toFloat(), columns, pinned.size)
            detectDragGesturesAfterLongPress(
                onDragStart = { point -> origin = point; held = index(point); drop = held },
                onDragCancel = { cancelDrag() },
                onDragEnd = {
                    val from = held
                    val to = drop
                    cancelDrag()
                    if (from != null && to != null) move(from, to)
                },
                onDrag = { change, _ ->
                    if (held != null) {
                        change.consume()
                        displacement = change.position - origin
                        drop = index(change.position)
                    }
                },
            )
        }) {
            repeat((pinned.size + columns - 1) / columns) { row ->
                Row(Modifier.fillMaxWidth().zIndex(if (held?.div(columns) == row) 1f else 0f)) {
                    repeat(columns) { column ->
                        val index = row * columns + column
                        val item = pinned.getOrNull(index)
                        val cell = Modifier.weight(1f).height(height)
                        if (item == null) Box(cell) else {
                            val dragging = index == held
                            val location = index == drop
                            Action(item.symbol, modifier = cell.zIndex(if (dragging) 1f else 0f)
                                .drawBehind {
                                    if (location) drawLine(colors.ink, Offset(0f, 8.dp.toPx()),
                                        Offset(0f, size.height - 8.dp.toPx()), 2.dp.toPx())
                                }.graphicsLayer {
                                    translationX = if (dragging) displacement.x else 0f
                                    translationY = if (dragging) displacement.y else 0f
                                }.background(if (dragging) colors.sheet else androidx.compose.ui.graphics.Color.Transparent)
                                .semantics {
                                    stateDescription = "${item.title}，第 ${index + 1} 项，共 ${pinned.size} 项"
                                    customActions = buildList {
                                        if (index > 0) add(CustomAccessibilityAction("前移") { move(index, index - 1) })
                                        if (index < pinned.lastIndex) add(CustomAccessibilityAction("后移") { move(index, index + 1) })
                                    }
                                }, chosen = dragging || selected == index) { select(index.takeUnless { selected == index }) }
                        }
                    }
                }
            }
        }
    }
}

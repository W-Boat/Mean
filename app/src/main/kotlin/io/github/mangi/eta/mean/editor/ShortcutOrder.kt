package io.github.mangi.eta.mean.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.mangi.eta.mean.shell.Ink
import io.github.mangi.eta.mean.shell.Label
import io.github.mangi.eta.mean.shell.LeafIcon

@Composable
private fun OrderAction(label: String, icon: String, enabled: Boolean = true, click: () -> Unit) {
    val colors = Ink.current
    Box(Modifier.size(48.dp).semantics { contentDescription = label }
        .clickable(role = Role.Button, enabled = enabled, onClick = click), contentAlignment = Alignment.Center) {
        LeafIcon(icon, color = if (enabled) colors.muted else colors.muted.copy(alpha = .45f))
    }
}

/** The text area owns the long drag. Keyboard and accessibility users have the same move commands. */
@Composable
internal fun ShortcutOrder(pinned: List<Shortcut>, selected: Int?, select: (Int?) -> Unit) {
    val colors = Ink.current
    val updateSelection by rememberUpdatedState(select)
    val currentSelection by rememberUpdatedState(selected)
    val height = maxOf(48.dp, (28 * LocalDensity.current.fontScale + 8).dp)
    var held by remember(pinned) { mutableStateOf<Int?>(null) }
    var drop by remember(pinned) { mutableStateOf<Int?>(null) }
    var displacement by remember(pinned) { mutableFloatStateOf(0f) }
    fun move(from: Int, to: Int): Boolean {
        if (from == to || to !in pinned.indices) return false
        ShortcutStore.change { if (it.pinned == pinned) it.move(from, to - from) else it }
        updateSelection(to.takeIf { currentSelection == from })
        return true
    }
    fun cancelDrag() {
        held = null
        drop = null
        displacement = 0f
    }
    Column(Modifier.fillMaxWidth().testTag("mean_shortcut_order")) {
        pinned.forEachIndexed { index, item ->
            val dragging = index == held
            Row(Modifier.fillMaxWidth().height(height).zIndex(if (dragging) 1f else 0f)
                .drawBehind {
                    if (index == drop && !dragging) {
                        val y = if (index < (held ?: index)) 0f else size.height
                        drawLine(colors.accent, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                    }
                }.graphicsLayer { translationY = if (dragging) displacement else 0f }
                .background(when { dragging -> colors.sheet; selected == index -> colors.wash; else -> Color.Transparent },
                    RoundedCornerShape(14.dp)), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).fillMaxHeight().pointerInput(pinned, index) {
                    var start = 0f
                    detectDragGesturesAfterLongPress(
                        onDragStart = { origin -> start = origin.y; held = index; drop = index },
                        onDragCancel = ::cancelDrag,
                        onDragEnd = {
                            val to = drop
                            cancelDrag()
                            if (to != null) move(index, to)
                        },
                        onDrag = { change, delta ->
                            change.consume()
                            displacement += delta.y
                            val rowHeight = size.height.toFloat()
                            drop = shortcutDropIndex(change.position.x, index * rowHeight + start + displacement,
                                size.width.toFloat(), rowHeight * pinned.size, 1, pinned.size)
                        },
                    )
                }.clickable(role = Role.Button, onClickLabel = "编辑${item.title}") {
                    select(index.takeUnless { selected == index })
                }.semantics {
                    stateDescription = "${item.title}，第 ${index + 1} 项，共 ${pinned.size} 项"
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction("前移") { move(index, index - 1) })
                        if (index < pinned.lastIndex) add(CustomAccessibilityAction("后移") { move(index, index + 1) })
                    }
                }.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(when (item.tool) {
                        Tool.SPACE -> "全角空格"
                        Tool.UNDO, Tool.REDO, Tool.WAKE -> item.title
                        Tool.VOICE -> "语音"
                        else -> item.keyLabel
                    }, size = 16, lines = 1)
                }
                OrderAction("前移${item.title}", "up", index > 0) { move(index, index - 1) }
                OrderAction("后移${item.title}", "down", index < pinned.lastIndex) { move(index, index + 1) }
                OrderAction("移除${item.title}", "close") {
                    ShortcutStore.change { if (it.pinned == pinned) it.unpin(index) else it }
                    updateSelection(null)
                }
            }
        }
    }
}

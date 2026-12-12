package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.mean.Paper

@Composable
internal fun PaperTools(desk: Desk, history: () -> Unit) {
    val ink = Ink.current.muted
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
        listOf("新纸", "文稿", "约定", "设置").forEachIndexed { i, label ->
            Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button) {
                when (i) {
                    0 -> desk.leave { desk.switch(Paper()) }
                    1 -> history()
                    2 -> { desk.taskId = null; desk.page = Page.TASKS }
                    else -> desk.page = Page.APPEARANCE
                }
            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Canvas(Modifier.size(17.dp)) {
                    val r = size.width / 2f
                    val pen = 1.35.dp.toPx()
                    fun line(a: Float, b: Float, c: Float, d: Float) = drawLine(ink,
                        Offset(r * a, r * b), Offset(r * c, r * d), pen, StrokeCap.Round)
                    when (i) {
                        0 -> { line(.2f, 1f, 1.8f, 1f); line(1f, .2f, 1f, 1.8f) }
                        1 -> { line(.2f, .38f, 1.8f, .38f); line(.2f, 1f, 1.8f, 1f); line(.2f, 1.62f, 1.22f, 1.62f) }
                        2 -> { drawCircle(ink, r * .87f, style = Stroke(pen)); line(1f, .48f, 1f, 1f); line(1f, 1f, 1.4f, 1.2f) }
                        3 -> {
                            line(.14f, .6f, 1.86f, .6f); line(.14f, 1.4f, 1.86f, 1.4f)
                            drawCircle(ink, .22f * r, Offset(.68f * r, .6f * r))
                            drawCircle(ink, .22f * r, Offset(1.31f * r, 1.4f * r))
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                Label(label, size = 13, color = ink)
            }
        }
    }
}

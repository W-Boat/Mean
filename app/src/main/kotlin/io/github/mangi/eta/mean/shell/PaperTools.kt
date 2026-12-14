package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R

internal val PageFont = FontFamily(Font(R.font.mean_page, weight = FontWeight.Bold))

@Composable
internal fun ManuscriptBar(desk: Desk, modifier: Modifier, history: () -> Unit) {
    val colors = Ink.current
    val doc = desk.paper
    val heading = doc.headerTitle().ifBlank { "文稿" }
    val status = when {
        desk.failure -> "重试保存"
        doc.text.isEmpty() -> "未落笔"
        desk.savedRevision == doc.revision -> "已保存"
        else -> "保存中"
    }
    Row(modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp)
        .height(PaperRhythm.target).testTag("mean_manuscript_bar"), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button, onClickLabel = "打开文稿", onClick = history)
            .padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LeafIcon("book")
            Label(heading, size = 16, strong = true, lines = 1)
        }
        if (desk.failure) Action("重试保存") { desk.flush() }
        else Column(Modifier.widthIn(max = 92.dp).padding(end = 4.dp).semantics { contentDescription = status },
            horizontalAlignment = Alignment.End) {
            Label("${doc.text.length} 字", size = 13, color = colors.muted, lines = 1)
        }
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(13.dp)).semantics { contentDescription = "写作设置" }
            .clickable(role = Role.Button) { desk.openPage(Page.APPEARANCE) }, contentAlignment = Alignment.Center) {
            LeafIcon("gear")
        }
    }
}

private val destinations = listOf(
    Triple(Page.WRITE, "书桌", "edit"), Triple(Page.LIBRARY, "文稿", "paper"),
    Triple(Page.TASKS, "任务", "task"), Triple(Page.APPEARANCE, "设置", "gear"),
)

internal fun Desk.navigate(destination: Page) {
    if (page == destination && destination != Page.WRITE) return
    val source = page
    val command = sheetCommand
    editor.hideKeyboard()
    fun go() {
        if (page != source || sheetCommand != command) return
        closePages()
        if (destination != Page.WRITE) openPage(destination) else openTools()
    }
    if (destination == Page.LIBRARY) leave(::go) else go()
}

@Composable
internal fun PageDock(desk: Desk) {
    val colors = Ink.current
    val root = desk.rootPage.let { root -> destinations.find { it.first == root }?.first ?: Page.WRITE }
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.stroke))
    Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 10.dp).padding(top = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        destinations.forEach { (page, text, icon) ->
            val current = page == root
            val color = if (current) colors.ink else colors.muted
            Row(Modifier.weight(1f).heightIn(min = 48.dp).testTag("mean_nav_${page.name}")
                .selectable(current, role = Role.Tab, onClick = { desk.navigate(page) }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                LeafIcon(icon, color = color, size = 19.dp)
                Label(text, size = 14, strong = current, color = color)
            }
        }
    }
}

package io.github.mangi.eta.mean.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.markdown.StaticMarkdown
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val CARD_INSTRUCTION = "当比较、趋势、日程、关系、章节备选或清单需要可视化时，先用一句话回答，再追加一个独立的 ```mean 围栏代码块。块内只放 JSON，格式为 {\"v\":1,\"kind\":\"table\",\"title\":\"标题\",\"rows\":[[\"项目\",\"说明\"]]}。kind 可选 table、chart（第2列是数值）、timeline、weather、schedule、form、choices、relations、list。不要写可执行代码。普通文字回答无需卡片。"

@Serializable
internal data class ResponseCard(val v: Int, val kind: String, val title: String, val rows: List<List<String>>) {
    val readable get() = (listOf(title) + rows.map { it.joinToString(" · ") }).joinToString("\n")
}

internal data class Presentation(val intro: String, val card: ResponseCard?, val rest: String = "") {
    val readable get() = listOfNotNull(intro, card?.readable, rest).filter(String::isNotBlank).joinToString("\n\n")
}

private val kinds = setOf("table", "chart", "timeline", "weather", "schedule", "form", "choices", "relations", "list")

/** Only closed, bounded, inert JSON may allocate a composable. No reflection, intents or URLs. */
internal fun presentAnswer(text: String, streaming: Boolean = false): Presentation {
    val marker = "```mean"
    val start = text.indexOf(marker)
    if (start < 0 || start > 0 && text[start - 1] != '\n') return Presentation(text, null)
    val end = text.indexOf("```", start + marker.length)
    if (end < 0) return Presentation(if (streaming) text.substring(0, start) else text, null)
    if (end - start > 32_768) return Presentation(text, null)
    val parsed = runCatching { Json.decodeFromString<ResponseCard>(text.substring(start + marker.length, end).trim()) }.getOrNull()
    if (parsed == null || parsed.v != 1 || parsed.kind !in kinds || parsed.title.length > 160 || parsed.rows.size !in 1..48 ||
        parsed.rows.any { row -> row.size !in 1..8 || row.any { it.length > 2048 } }) return Presentation(text, null)
    return Presentation(text.substring(0, start).trimEnd(), parsed, text.substring(end + 3).trimStart())
}

@Composable
internal fun AnswerBody(id: String, text: String, streaming: Boolean, insert: (String) -> Unit) {
    val answer = remember(text, streaming) { presentAnswer(text, streaming) }
    if (answer.intro.isNotBlank()) {
        if (streaming) Label(answer.intro, size = 16)
        else StaticMarkdown(answer.intro, MarkdownTone.Answer)
    }
    answer.card?.let { card -> key(id, card) {
        val colors = Ink.current
        var entries by rememberSaveable(id) { mutableStateOf(ArrayList(List(card.rows.size) { "" })) }
        var marked by rememberSaveable(id) { mutableStateOf(arrayListOf<Int>()) }
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp).background(colors.paper, RoundedCornerShape(16.dp))
            .padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(card.title, size = 18, strong = true)
            when (card.kind) {
                "table" -> Column(Modifier.horizontalScroll(rememberScrollState())) {
                    card.rows.forEachIndexed { at, cells ->
                        Row { cells.forEach { Label(it, Modifier.width(142.dp).padding(7.dp), strong = at == 0) } }
                    }
                }
                "chart" -> {
                    val values = card.rows.map { it.getOrNull(1)?.toFloatOrNull()?.takeIf { n -> n.isFinite() } ?: 0f }
                    val max = values.maxOf { kotlin.math.abs(it) }.coerceAtLeast(.0001f)
                    card.rows.forEachIndexed { i, cells ->
                        Label(cells.joinToString("   "), size = 14)
                        Box(Modifier.fillMaxWidth(kotlin.math.abs(values[i]) / max).height(5.dp)
                            .background(colors.accent, RoundedCornerShape(4.dp)))
                    }
                }
                "form" -> card.rows.forEachIndexed { i, cells ->
                    Label(cells.first())
                    Entry(entries[i], cells.getOrNull(1).orEmpty(), Modifier.fillMaxWidth()) { value ->
                        entries = ArrayList(entries).apply { set(i, value.take(1024)) }
                    }
                }
                "choices" -> card.rows.forEach { cells ->
                    Action(cells.joinToString("\n"), chosen = true) { insert(cells.last()) }
                }
                "schedule", "list" -> card.rows.forEachIndexed { i, cells ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                        marked = ArrayList(marked).apply { if (!remove(i)) add(i) }
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Label(if (i in marked) "✓  " else "○  ", color = colors.accent)
                        Label(cells.joinToString(" · "))
                    }
                }
                else -> card.rows.forEach { cells ->
                    Label(cells.first(), size = if (card.kind == "weather") 22 else 16, color = colors.accent)
                    Label(cells.drop(1).joinToString(if (card.kind == "relations") " → " else " · "))
                }
            }
            Action("将卡片内容插入正文", chosen = true) {
                val content = card.rows.mapIndexed { i, cells ->
                    when (card.kind) {
                        "form" -> cells.first() + "  " + entries[i].orEmpty()
                        "schedule", "list" -> (if (i in marked) "- [x] " else "- [ ] ") + cells.joinToString(" · ")
                        else -> cells.joinToString(" · ")
                    }
                }
                insert((listOf(card.title) + content).joinToString("\n"))
            }
        }
    } }
    if (answer.rest.isNotBlank()) StaticMarkdown(answer.rest, MarkdownTone.Answer)
}

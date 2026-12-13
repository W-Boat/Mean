package io.github.mangi.eta.mean.shell

import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.mean.files.prefixSafely
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.markdown.StaticMarkdown
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val CARD_INSTRUCTION = "普通回答、倾听和陪伴不用卡片。仅在适合可视化或用户明确要创作备选时，先用一句话回应，再追加一个独立的 ```mean 围栏代码块，另起一行用 ``` 结束。" +
    "块内只放 JSON，格式为 {\"v\":1,\"kind\":\"table\",\"title\":\"标题\",\"rows\":[[\"项目\",\"说明\"]]}。kind 可选 table、chart（第2列是数值）、timeline、weather、schedule、form、choices、relations、list、dialogue。" +
    "请求人物的几种回答或对白时用 dialogue。按情节先后写 1 至 6 行，每行是 [\"情节点\",\"此时人物知道的事\",\"完整对白一\",\"完整对白二\",\"完整对白三\"]。" +
    "情节点至多24字，情境和每句各至多512字，每行提供2至4句不同的、可直接写入原稿的文本，不加编号和解释。仅依据给出的故事，没有其他时点就只写一行。标题不超过160字。不要写代码、动作指令或链接。"

@Serializable
internal data class ResponseCard(val v: Int, val kind: String, val title: String, val rows: List<List<String>>) {
    val readable get() = if (kind == "dialogue") {
        title + rows.joinToString("") { row -> "\n\n${row[0]} · ${row[1]}\n" + row.drop(2).joinToString("\n") }
    } else (listOf(title) + rows.map { it.joinToString(" · ") }).joinToString("\n")
}

internal data class Presentation(val intro: String, val card: ResponseCard?, val rest: String = "", val fallback: String = "") {
    val readable get() = listOfNotNull(intro, card?.readable, fallback, rest).filter(String::isNotBlank).joinToString("\n\n")
}

private val kinds = setOf("table", "chart", "timeline", "weather", "schedule", "form", "choices", "relations", "list", "dialogue")
private const val marker = "```mean"
private const val maxCardSize = 32_768
private val opening = Regex("```mean(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)
// Earlier clients also accepted a compact block ending directly after the JSON object.
private val closing = Regex("(?m)(?:^|(?<=\\}))[ \\t]*```[ \\t]*\\r?$")

private fun decodeCard(json: String): ResponseCard? {
    val card = try {
        Json.decodeFromString<ResponseCard>(json)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (card.v != 1 || card.title.length > 160 || card.rows.size !in 1..48 ||
        reservedCardText.containsMatchIn(card.title) ||
        card.rows.any { row -> row.size !in 1..8 || row.any { it.length > 2048 || reservedCardText.containsMatchIn(it) } }) return null
    if (card.kind == "dialogue" && !card.validDialogue()) return null
    return card
}

// A stream can end mid-marker. Never put a framing token in the writer's line.
private fun String.withoutPartialMarker(): String {
    var start = lastIndexOf('\n') + 1
    while (start < this.length && (this[start] == ' ' || this[start] == '\t')) start++
    val length = this.length - start
    return if (length in 1 until marker.length && regionMatches(start, marker, 0, length, true)) substring(0, start) else this
}

/** Only closed, bounded, inert JSON may allocate a composable. No reflection, intents or URLs. */
internal fun presentAnswer(text: String, streaming: Boolean = false): Presentation {
    val start = opening.find(text)?.range?.first
        ?: return Presentation(if (streaming) text.withoutPartialMarker() else text, null)
    val body = start + marker.length
    val end = closing.find(text, body)
    val intro = text.substring(0, start)
    if (end == null) {
        if (streaming) return Presentation(intro, null)
        // Preserve literal non-JSON examples from existing documents.
        if (text.indexOf('{', body) < 0 && text.indexOf('[', body) < 0) return Presentation(text, null)
        return Presentation(intro.trimEnd().ifBlank { "卡片未写完" }, null)
    }
    val validLine = start == 0 || text.substring(text.lastIndexOf('\n', start) + 1, start).isBlank()
    val card = if (validLine && end.range.first - start <= maxCardSize) decodeCard(text.substring(body, end.range.first).trim()) else null
    // Only one surface per response. Extra protocol blocks are never Markdown or insertion text.
    val tail = text.substring(end.range.last + 1).trimStart().let { rest ->
        val plain = opening.find(rest)?.let { rest.substring(0, it.range.first).trimEnd() } ?: rest
        if (streaming) plain.withoutPartialMarker() else plain
    }
    if (card == null) return Presentation(intro.trimEnd().ifBlank { if (tail.isBlank()) "卡片无法显示" else "" }, null, tail)
    if (card.kind !in kinds) return Presentation(intro.trimEnd(), null, tail, card.readable)
    return Presentation(intro.trimEnd(), card, tail)
}

/** A preview is intentionally shorter than the accessible, full plain-text export. */
internal fun answerPreview(text: String, streaming: Boolean = false): String {
    // Preview is requested for each delta, so skip decoding the growing card when an intro exists.
    val at = opening.find(text)?.range?.first
    if (at != null && at > 0) {
        val intro = text.substring(0, at).trim()
        if (intro.isNotEmpty()) return intro.take(260).dropLastWhile { it.isHighSurrogate() }
    }
    val presentation = presentAnswer(text, streaming)
    val preview = presentation.intro.trim().ifBlank {
        presentation.card?.title ?: presentation.fallback.ifBlank { presentation.rest.trim() }
    }
    return preview.take(260).dropLastWhile { it.isHighSurrogate() }
}

@Composable
internal fun AnswerBody(id: String, text: String, streaming: Boolean, insert: (String) -> Unit) {
    AnswerBody(id, text, streaming, motion = true, insert = insert)
}

@Composable
internal fun AnswerBody(id: String, text: String, streaming: Boolean, motion: Boolean, insert: (String) -> Unit) {
    val answer = remember(text, streaming) { presentAnswer(text, streaming) }
    if (answer.intro.isNotBlank()) {
        if (streaming) Label(answer.intro, size = 16)
        else StaticMarkdown(answer.intro, MarkdownTone.Answer)
    }
    val card = answer.card
    if (card != null) key(id, card) {
        if (card.kind == "dialogue") {
            StorySurface(id, card, streaming, motion && ValueAnimator.areAnimatorsEnabled(), insert)
        } else StandardCard(id, card, streaming, insert)
    }
    if (answer.fallback.isNotBlank()) Label(answer.fallback, size = 16)
    if (answer.rest.isNotBlank()) StaticMarkdown(answer.rest, MarkdownTone.Answer)
}

@Composable
private fun StandardCard(id: String, card: ResponseCard, streaming: Boolean, insert: (String) -> Unit) {
    val colors = Ink.current
    // A form may contain private text. Only explicit insertion persists those answers.
    val entries = remember(id, card) { mutableStateMapOf<Int, String>() }
    var marked by rememberSaveable(id) { mutableStateOf(0L) } // The decoder accepts up to 48 rows.
    fun checked(index: Int) = (marked and (1L shl index)) != 0L
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (card.title.isNotBlank()) Label(card.title, Modifier.semantics { heading() }, size = 17, strong = true)
        when (card.kind) {
            "table" -> {
                val columns = card.rows.maxOf { it.size }
                val width = if (columns > 2) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
                Column(width) {
                    card.rows.forEachIndexed { at, cells ->
                        Row {
                            repeat(columns) { column ->
                                val cell = if (columns > 2) Modifier.width(142.dp) else Modifier.weight(1f)
                                Label(cells.getOrNull(column).orEmpty(), cell.padding(7.dp), size = 14, strong = at == 0)
                            }
                        }
                        val rule = if (columns > 2) Modifier.width((142 * columns).dp) else Modifier.fillMaxWidth()
                        Spacer(rule.height(1.dp).background(colors.line))
                    }
                }
            }
            "chart" -> {
                val values = remember(card) { card.rows.map { it.getOrNull(1)?.toFloatOrNull()?.takeIf { n -> n.isFinite() } ?: 0f } }
                val max = values.maxOf { kotlin.math.abs(it) }.coerceAtLeast(.0001f)
                card.rows.forEachIndexed { i, cells ->
                    Label(cells.joinToString("   "), size = 14)
                    Box(Modifier.fillMaxWidth(kotlin.math.abs(values[i]) / max).height(5.dp)
                        .background(colors.accent, RoundedCornerShape(4.dp)))
                }
            }
            "form" -> card.rows.forEachIndexed { i, cells ->
                Label(cells.first())
                Entry(entries[i].orEmpty(), cells.getOrNull(1) ?: cells.first(), Modifier.fillMaxWidth()) { value ->
                    entries[i] = value.prefixSafely(1024)
                }
            }
            "choices" -> card.rows.forEach { cells ->
                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !streaming && cells.last().isNotBlank(), role = Role.Button,
                        onClickLabel = "将这一项写进正文") { insert(cells.last()) }
                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (cells.size > 1) Label(cells.dropLast(1).joinToString("\n"), size = 13, color = colors.muted)
                    Label(cells.last(), color = colors.accent)
                }
            }
            "schedule", "list" -> card.rows.forEachIndexed { i, cells ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .toggleable(checked(i), role = Role.Checkbox) { marked = marked xor (1L shl i) }
                    .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(if (checked(i)) "✓" else "○", Modifier.width(28.dp), color = colors.accent)
                    Label(cells.joinToString(" · "), Modifier.weight(1f), color = if (checked(i)) colors.muted else colors.ink)
                }
            }
            else -> card.rows.forEach { cells ->
                Label(cells.first(), size = if (card.kind == "weather") 22 else 16, color = colors.accent)
                if (cells.size > 1) Label(cells.drop(1).joinToString(if (card.kind == "relations") " → " else " · "))
            }
        }
        Action(if (card.kind == "choices") "全部写进正文" else "写进正文", chosen = true, enabled = !streaming) {
            val content = card.rows.mapIndexed { i, cells ->
                when (card.kind) {
                    "form" -> cells.first() + "  " + entries[i].orEmpty()
                    "schedule", "list" -> (if (checked(i)) "- [x] " else "- [ ] ") + cells.joinToString(" · ")
                    else -> cells.joinToString(" · ")
                }
            }
            insert((listOf(card.title) + content).joinToString("\n").trimStart('\n'))
        }
    }
}

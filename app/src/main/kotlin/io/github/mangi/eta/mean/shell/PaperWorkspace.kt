package io.github.mangi.eta.mean.shell

import android.os.Bundle
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.editor.Caret
import io.github.mangi.eta.mean.editor.EditorEdit
import io.github.mangi.eta.mean.editor.EditorPosition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** The integer is the existing host action code. It is never the identity of a Pager slot. */
internal enum class PaperCard(val code: Int, val label: String) {
    MODEL(0, "模型"), ANSWER(1, "回答"), CONTEXT(2, "上下文"), READING(3, "资料与共读");

    companion object {
        fun from(code: Int) = entries.firstOrNull { it.code == code } ?: ANSWER
        val regular = listOf(MODEL, ANSWER, CONTEXT)
        val withReading = regular + READING
    }
}

internal data class CardRoute(
    val current: PaperCard = PaperCard.ANSWER,
    val openedReading: Boolean = false,
    val hasFiles: Boolean = false,
) {
    val cards get() = if (openedReading || hasFiles) PaperCard.withReading else PaperCard.regular
    fun select(card: PaperCard) = copy(current = card, openedReading = openedReading || card == PaperCard.READING)
    fun files(present: Boolean): CardRoute = when {
        present == hasFiles -> this
        present -> copy(hasFiles = true)
        else -> CardRoute(if (current == PaperCard.READING) PaperCard.CONTEXT else current)
    }
}

// Older builds omitted default values. Absence in an existing record meant visible.
internal val deskJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
internal fun readPaperOptions(raw: String?): PaperOptions {
    if (raw == null) return PaperOptions()
    val record = deskJson.parseToJsonElement(raw).jsonObject
    val prefs = deskJson.decodeFromString<PaperOptions>(raw)
    return if ("paperHeader" in record) prefs else prefs.copy(paperHeader = true)
}

internal fun Paper.headerTitle(): String {
    val first = text.take(512).lineSequence().firstOrNull { it.isNotBlank() }
        ?.trim()?.trimStart('#')?.trim().orEmpty()
    return title.trim().takeUnless { it.isEmpty() || it == first } ?: book.takeUnless { it == first }.orEmpty()
}

/** Only the editor sees the instruction. The journal, title, services and exports see Paper. */
internal fun PromptLine.project(paper: Paper): Paper {
    if (paper.id != base.id || paper.text != base.text || start !in 0..paper.text.length) return paper
    return paper.copy(text = paper.text.replaceRange(start, start, input), selection = cursor)
}

internal fun PromptLine.editWithin(edit: EditorEdit): PromptLine? {
    val end = start + input.length
    if (edit.start !in start..end || edit.before !in 0..(end - edit.start)) return null
    val nextEnd = end + edit.count - edit.before
    if (nextEnd !in start..edit.text.length || edit.selection !in start..nextEnd || edit.selectionStart !in start..nextEnd ||
        edit.text.length != base.text.length + nextEnd - start || !edit.text.regionMatches(0, base.text, 0, start) ||
        !edit.text.regionMatches(nextEnd, base.text, start, base.text.length - start)) return null
    return copy(input = edit.text.substring(start, nextEnd), cursor = edit.selection)
}

/** Save coordinates only. A restored activity never replays approval, share, voice or model events. */
internal data class PaperReturn(val id: String, val revision: Long, val page: Page, val card: PaperCard,
                               val level: Float, val caret: Caret, val first: Int, val offset: Int, val blank: Boolean = false) {
    fun save(bundle: Bundle) = with(bundle) {
        putString("paper", id)
        putLong("paperRevision", revision)
        putBoolean("paperBlank", blank)
        putString("paperPage", page.name)
        putString("paperCard", card.name)
        putFloat("paperEdge", level)
        putIntArray("paperPosition", intArrayOf(caret.start, caret.end, first, offset))
    }

    fun applyTo(desk: Desk) {
        val current = desk.paper
        if (id != current.id || current.revision != revision || caret != caret.bounded(current.text.length)) return
        desk.paper = current.copy(selection = caret.end)
        if (first in 0..current.text.length) desk.editor.restorePosition(id, EditorPosition(current.text, caret, first, offset))
        if (level.isFinite() && level > 0f) desk.show(card.code, level)
        if (page in restorable) desk.openPage(page)
    }

    companion object {
        private val restorable = setOf(Page.APPEARANCE, Page.PERSONALITY, Page.LIBRARY, Page.TASKS, Page.SETUP, Page.DESKTOP)
        fun capture(desk: Desk): PaperReturn {
            val doc = desk.paper
            val saved = if (desk.draft == null) desk.editor.savedPosition(doc.id)?.takeIf { it.source == doc.text } else null
            return PaperReturn(doc.id, doc.revision, desk.page, desk.route.current, desk.height,
                saved?.caret ?: Caret(doc.selection), saved?.firstVisible ?: -1, saved?.lineOffset ?: 0,
                doc.text.isEmpty() && doc.replies.isEmpty() && doc.title.isEmpty() && doc.book.isEmpty() && !desk.withAttachments)
        }
        fun read(bundle: Bundle): PaperReturn? {
            val id = bundle.getString("paper") ?: return null
            val coords = bundle.getIntArray("paperPosition")?.takeIf { it.size == 4 } ?: return null
            val page = Page.entries.find { it.name == bundle.getString("paperPage") } ?: Page.WRITE
            val card = PaperCard.entries.find { it.name == bundle.getString("paperCard") } ?: PaperCard.ANSWER
            return PaperReturn(id, bundle.getLong("paperRevision", -1L), page, card, bundle.getFloat("paperEdge"),
                Caret(coords[0], coords[1]), coords[2], coords[3], bundle.getBoolean("paperBlank"))
        }
    }
}

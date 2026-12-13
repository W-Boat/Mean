package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
import kotlinx.serialization.Serializable

/** Head and undo information share the same vault write, including the recycle-bin flag. */
@Serializable
internal data class PaperJournal(
    val head: Paper,
    val undo: List<PreviousPaper> = emptyList(),
    val trashedAt: Long = 0,
    val archived: Boolean = false,
) {
    fun atRevision(revision: Long): Paper? {
        if (trashedAt != 0L) return null
        if (head.revision == revision) return head.interrupted()
        val index = undo.indexOfFirst { it.old.revision == revision }
        return if (index < 0) null else version(index + 1).interrupted()
    }

    fun version(index: Int): Paper {
        require(index in 0..undo.size)
        var current = head
        for (i in 0 until index) current = undo[i].applyTo(current)
        return current
    }

    fun append(candidate: Paper, now: Long): PaperJournal {
        require(candidate.id == head.id && trashedAt == 0L)
        val content = candidate.copy(
            createdAt = head.createdAt,
            updatedAt = head.updatedAt,
            revision = head.revision,
            selection = candidate.selection.coerceIn(0, candidate.text.length),
        )
        if (content.copy(selection = head.selection) == head) return copy(head = content)
        val next = content.copy(
            updatedAt = maxOf(now, head.updatedAt),
            revision = maxOf(candidate.revision, Math.addExact(head.revision, 1L)),
        )
        // One inverse text splice per saved revision, with a bounded history for very large pastes.
        val prior = undo.firstOrNull()
        val streamProgress = prior != null && prior.removed == 0 && prior.insert.isEmpty() &&
            !prior.sameReplies && prior.sameBlocks && prior.sameOrigins && head.replies.any { it.streaming } &&
            head.replies.map { it.id } == next.replies.map { it.id } &&
            head.copy(replies = next.replies, selection = next.selection) == content
        // Coalesce only assistant deltas. A concurrent author edit always gets its own splice.
        val base = if (streamProgress) undo.first().applyTo(head) else head
        val history = buildList<PreviousPaper> {
            var remaining = 4_000_000L
            val remainingUndo = if (streamProgress) undo.drop(1) else undo
            for (item in listOf(PreviousPaper.between(base, next)) + remainingUndo) {
                remaining -= item.cost()
                if (size >= 100 || (remaining < 0 && isNotEmpty())) break
                add(item)
            }
        }
        return copy(head = next, undo = history)
    }

    fun validate() {
        require(head.revision in 0L until Long.MAX_VALUE && undo.size <= 100 && head.selection in 0..head.text.length)
        require(head.id.matches(PAPER_ID) && head.chapter >= 0)
        require(head.blocks.all { it.start in 0..it.end && it.end <= head.text.length })
        require(head.origins.all { it.start in 0..it.end && it.end <= head.text.length })
        require(head.replies.all { it.anchor in 0..head.text.length })
        var length = head.text.length
        var rev = head.revision
        for (step in undo) {
            require(step.old.id == head.id && step.old.revision in 0L until rev)
            require(step.offset in 0..length && step.removed in 0..(length - step.offset))
            length = Math.addExact(length - step.removed, step.insert.length)
            require(step.old.selection in 0..length)
            rev = step.old.revision
        }
    }
}

internal val PAPER_ID = Regex("[A-Za-z0-9_-]{1,128}")

@Serializable
internal data class PreviousPaper(
    val old: Paper,
    val offset: Int,
    val removed: Int,
    val insert: String,
    val sameReplies: Boolean,
    val sameBlocks: Boolean,
    val sameOrigins: Boolean,
) {
    fun applyTo(newer: Paper): Paper = old.copy(
        text = newer.text.replaceRange(offset, offset + removed, insert),
        replies = if (sameReplies) newer.replies else old.replies,
        blocks = if (sameBlocks) newer.blocks else old.blocks,
        origins = if (sameOrigins) newer.origins else old.origins,
    )

    fun cost(): Long = insert.length.toLong() + old.blocks.size * 80L + old.origins.sumOf {
        96L + it.source.length + it.adoptionId.length + it.originalText.length + it.fingerprint.length + it.originalMarks.size * 64L
    } +
        old.replies.sumOf { it.text.length.toLong() + it.question.length + it.details.length + it.quickAnswer.length + 256 }

    companion object {
        fun between(older: Paper, newer: Paper): PreviousPaper {
            val a = older.text
            val b = newer.text
            val max = minOf(a.length, b.length)
            var start = 0
            while (start < max && a[start] == b[start]) start++
            // A splice cannot split an emoji into isolated UTF-16 surrogates in the JSON payload.
            if (start > 0 && a[start - 1].isHighSurrogate()) start--
            var tail = 0
            while (tail < max - start && a[a.lastIndex - tail] == b[b.lastIndex - tail]) tail++
            if (tail > 0 && a[a.length - tail].isLowSurrogate()) tail--
            val sameReplies = older.replies == newer.replies
            val sameBlocks = older.blocks == newer.blocks
            val sameOrigins = older.origins == newer.origins
            return PreviousPaper(
                old = older.copy(
                    text = "",
                    replies = if (sameReplies) emptyList() else older.replies,
                    blocks = if (sameBlocks) emptyList() else older.blocks,
                    origins = if (sameOrigins) emptyList() else older.origins,
                ),
                offset = start,
                removed = b.length - start - tail,
                insert = a.substring(start, a.length - tail),
                sameReplies = sameReplies,
                sameBlocks = sameBlocks,
                sameOrigins = sameOrigins,
            )
        }
    }
}

internal fun Paper.interrupted(): Paper = if (replies.none { it.streaming || it.waiting }) this else copy(
    replies = replies.map { if (it.streaming || it.waiting) it.copy(streaming = false, waiting = false, stale = true) else it },
)

internal fun Paper.label(): String = title.ifBlank {
    text.lineSequence().map { it.trim().trimStart('#', ' ') }.firstOrNull { it.isNotBlank() }
        ?: replies.firstOrNull()?.question?.takeIf { it.isNotBlank() }
        ?: if (chapter > 0) "第 $chapter 章" else "未命名文稿"
}.clipped(72)

internal fun Paper.authorText(): String {
    if (origins.isEmpty()) return text
    return buildString {
        var position = 0
        for (range in origins.sortedBy { it.start }) {
            if (range.end <= range.start) continue
            val left = range.start.coerceIn(0, text.length)
            if (left > position) append(text, position, left)
            position = maxOf(position, range.end.coerceIn(0, text.length))
        }
        append(text, position, text.length)
    }
}

internal fun Paper.markdown(withAnswers: Boolean = false): String = buildString {
    append(text)
    if (!withAnswers) return@buildString
    for (reply in replies.filterNot { it.accepted }) {
        append("\n\n---\n\n")
        if (reply.question.isNotBlank()) appendLine("> " + reply.question.replace("\n", "\n> "))
        appendLine()
        appendLine(reply.text)
        reply.sources.forEach { appendLine("\n- $it") }
        if (reply.details.isNotBlank()) appendLine("\n${reply.details}")
    }
}

package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.OriginalMark
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.PaperBlock
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.editor.EditorEdit
import java.security.MessageDigest
import java.util.UUID

internal fun Paper.indexed(): Paper = if (blocks.isNotEmpty() || text.isEmpty()) this
    else copy(blocks = paragraphs(text, 0, text.length))

/** Continuing to write only folds the visual layer. The original exchange is still readable. */
internal fun Paper.retireInline(): Paper {
    fun Reply.onPage() = !chat && !accepted && !folded
    if (replies.none { it.onPage() }) return this
    return copy(replies = replies.map { if (it.onPage()) it.copy(folded = true) else it })
}

internal fun Paper.restoreInsertion(before: Paper, at: Int, count: Int): Paper {
    if (id != before.id || at !in 0..text.length || count !in 1..(text.length - at) ||
        text.removeRange(at, at + count) != before.text) return this
    val originals = before.replies.associateBy { it.id }
    val restored = insert(at, at + count, "")
    return restored.copy(blocks = before.blocks, origins = before.origins, selection = before.selection,
        replies = restored.replies.map { current -> originals[current.id]?.let { prior ->
            current.copy(anchor = prior.anchor, start = prior.start, end = prior.end, stale = prior.stale, folded = prior.folded)
        } ?: current })
}

private fun paragraphs(text: String, start: Int, end: Int): List<PaperBlock> = buildList {
    var at = start
    while (at <= end) {
        val newline = text.indexOf('\n', at)
        val to = if (newline in at..end) newline else end
        val prefix = text.substring(at, minOf(at + 10, to)).trimStart()
        val kind = when {
            prefix.startsWith('#') -> "heading"
            prefix.startsWith('>') -> "quote"
            prefix.startsWith("```") -> "fence"
            prefix.startsWith("- ") -> "item"
            prefix.startsWith('|') -> "table"
            prefix.startsWith("![") -> "image"
            else -> "paragraph"
        }
        add(PaperBlock(start = at, end = to, kind = kind))
        at = to + 1
    }
}

/** Map the document's stable marks through one Android UTF-16 replacement. */
internal fun Paper.splice(
    start: Int,
    before: Int,
    next: String,
    cursor: Int,
    source: String? = null,
): Paper {
    if (next == text) return copy(selection = cursor.coerceIn(0, next.length))
    val from = start.coerceIn(0, minOf(text.length, next.length))
    val until = (from + before).coerceIn(from, text.length)
    val delta = next.length - text.length
    val after = (until + delta).coerceIn(from, next.length)
    val old = indexed().blocks
    val first = old.indexOfFirst { it.end >= from }.takeIf { it >= 0 } ?: 0
    val last = old.indexOfLast { it.start <= until }.coerceAtLeast(first)
    val left = old.getOrNull(first)?.start ?: 0
    val right = ((old.getOrNull(last)?.end ?: text.length) + delta).coerceIn(left.coerceAtMost(next.length), next.length)
    val replaced = paragraphs(next, left.coerceAtMost(right), right).toMutableList()
    val previous = old.getOrNull(first)
    if (previous != null && replaced.isNotEmpty()) {
        val keep = if (from == previous.start && before == 0 && replaced.size > 1) replaced.lastIndex else 0
        // If entire preceding lines were removed, the surviving line still owns its stream.
        val retained = if (last > first && from == previous.start && until == old[last].start && replaced.size == 1)
            old[last] else previous
        replaced[keep] = replaced[keep].copy(id = retained.id)
        if (last != first && replaced.size > 1) replaced[replaced.lastIndex] = replaced.last().copy(id = old[last].id)
    }
    val updated = buildList {
        addAll(old.take(first))
        addAll(replaced)
        for (i in last + 1..old.lastIndex) {
            val block = old[i]
            add(if (delta == 0) block else block.copy(start = block.start + delta, end = block.end + delta))
        }
    }
    fun shift(offset: Int) = when {
        offset < 0 -> offset
        offset <= from -> offset
        offset < until -> after
        else -> (offset + delta).coerceIn(0, next.length)
    }
    val affected = old.subList(first, minOf(last + 1, old.size))
    val mapped = replies.map { reply ->
        val block = if (reply.blockId.isEmpty()) null else affected.find { it.id == reply.blockId }
        val gone = block != null && block.start >= from && block.end <= until && before > 0 && block.start < until
        val changed = when {
            reply.start >= 0 -> from < reply.end && until > reply.start
            reply.chat -> false
            reply.streaming && reply.blockId.isNotEmpty() -> block != null && replaced.none { candidate ->
                candidate.id == block.id && candidate.end - candidate.start == block.end - block.start &&
                    text.regionMatches(block.start, next, candidate.start, block.end - block.start)
            }
            else -> from < reply.anchor && until > reply.anchor - reply.question.length
        }
        val movedStart = if (reply.start == from && before == 0 && reply.end > from) after else shift(reply.start)
        val freeze = changed || gone
        reply.copy(anchor = shift(reply.anchor), start = movedStart, end = shift(reply.end),
            stale = reply.stale || freeze, streaming = reply.streaming && !freeze)
    }
    val attributed = buildList {
        for (span in origins) {
            when {
                span.end <= from -> add(span)
                span.start >= until -> add(if (delta == 0) span else span.copy(start = span.start + delta, end = span.end + delta))
                else -> {
                    // Keep only surviving source runs. User edits between them must never be cleaned or excluded from author text.
                    val fragment = if (span.adoptionId.isEmpty()) span else span.copy(mixed = true, fingerprint = "")
                    if (span.start < from) add(fragment.copy(end = from))
                    if (span.end > until) {
                        // Keep one copy of the old sentence for inspection even if the run is split many times.
                        val tail = if (span.start < from) fragment.copy(originalText = "", originalMarks = emptyList()) else fragment
                        add(tail.copy(start = after, end = span.end + delta))
                    }
                }
            }
        }
        if (source != null && after > from) add(Origin(from, after, source))
    }
    return copy(text = next, selection = cursor.coerceIn(0, next.length), blocks = updated,
        revision = revision + 1, updatedAt = System.currentTimeMillis(), replies = mapped, origins = attributed)
}

internal fun Paper.insert(start: Int, end: Int, value: String, source: String? = null): Paper {
    val from = start.coerceIn(0, text.length)
    val until = end.coerceIn(from, text.length)
    return splice(from, until - from, text.replaceRange(from, until, value), from + value.length, source)
}

internal fun String.validBoundary(offset: Int): Boolean = offset in 0..length &&
    (offset == 0 || offset == length || !this[offset - 1].isHighSurrogate() || !this[offset].isLowSurrogate())

internal fun String.adoptionFingerprint(): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(toByteArray(Charsets.UTF_8))
    val hex = "0123456789abcdef"
    return buildString(digest.size * 2) {
        for (byte in digest) {
            append(hex[(byte.toInt() ushr 4) and 15])
            append(hex[byte.toInt() and 15])
        }
    }
}

/** Only explicit adoption writes a verified mark, including partial answers and transient suggestions. */
internal fun Paper.adopt(from: Int, to: Int, content: String, reply: Reply): Paper {
    if (reply.id.isBlank() || reply.streaming || reply.waiting || reply.stale || reply.error.isNotEmpty() || content.isBlank() ||
        !text.validBoundary(from) || !text.validBoundary(to) || from > to) return this
    val prior = text.substring(from, to)
    if (prior == content) return this
    val displaced = if (from == to) emptyList() else origins.mapNotNull { mark ->
        val left = maxOf(from, mark.start)
        val right = minOf(to, mark.end)
        if (left < right) OriginalMark(left - from, right - from, mark.source) else null
    }
    val mark = Origin(from, from + content.length, reply.id, UUID.randomUUID().toString(),
        content.adoptionFingerprint(), prior, mixed = displaced.isNotEmpty(), originalMarks = displaced)
    val next = insert(from, to, content)
    return next.copy(origins = next.origins + mark)
}

internal fun Paper.receive(document: String, replyId: String, seq: Long, update: (Reply) -> Reply): Paper {
    val frame = replies.find { it.id == replyId } ?: return this
    return receive(document, replyId, frame.blockId, frame.baseRevision, seq, update)
}

/** The request's original revision, not the current document revision, identifies this stream. */
internal fun Paper.receive(document: String, replyId: String, blockId: String, baseRevision: Long,
                           seq: Long, update: (Reply) -> Reply): Paper {
    if (id != document) return this
    val at = replies.indexOfFirst { it.id == replyId && it.blockId == blockId && it.baseRevision == baseRevision &&
        it.streaming && !it.stale && !it.accepted && it.sequence < seq }
    if (at < 0) return this
    val reply = update(replies[at]).copy(id = replyId, blockId = blockId, baseRevision = baseRevision, sequence = seq)
    return copy(replies = replies.toMutableList().apply { set(at, reply) })
}

/** The preview is tied to one immutable document. Only the listed ranges can ever be selected. */
internal data class CleanupItem(
    val key: String,
    val mark: Origin,
    val paragraph: Int,
    val current: String,
    val restore: String,
    val reason: String,
    val selectable: Boolean,
) {
    val automatic get() = selectable && reason.isEmpty()
}

internal class CleanupPlan(val base: Paper, val items: List<CleanupItem>, val inlineId: String?) {
    val defaults: Set<String> = items.filter { it.automatic }.mapTo(mutableSetOf()) { it.key }
    val replyCount = base.replies.size + if (inlineId != null) 1 else 0

    fun applyTo(current: Paper, selected: Set<String>): CleanupEdit? {
        // Content streaming may continue while the preview is open. Never apply a stale range to new text.
        if (base.id != current.id || base.revision != current.revision || base.text != current.text ||
            base.origins != current.origins || base.replies.map { it.id } != current.replies.map { it.id }) return null
        val changes = items.filter { it.selectable && it.key in selected }
        if (changes.size != selected.size || changes.isEmpty() && replyCount == 0) return null
        val before = current.copy(replies = current.replies.map {
            if (it.streaming || it.waiting) it.copy(streaming = false, waiting = false, stale = true, folded = true) else it
        })
        val cleaned = if (changes.isEmpty()) before else before.cleanRanges(changes)
        return CleanupEdit(before, cleaned.copy(replies = emptyList(), revision = current.revision + 1,
            updatedAt = System.currentTimeMillis()))
    }
}

internal data class CleanupEdit(val before: Paper, val after: Paper) {
    fun undo(current: Paper): Paper? {
        if (current.copy(selection = after.selection) != after) return null
        return before.copy(revision = current.revision + 1, updatedAt = System.currentTimeMillis())
    }
}

// Never reinterpret an imported or pasted passage as an answer, even if it happens to match one.
private val externalSources = setOf("clipboard", "paste", "attachment", "file", "import", "quote")

internal fun Paper.cleanupPlan(inline: Reply? = null): CleanupPlan {
    val ordered = origins.sortedBy { it.start }
    var right = -1
    var cursor = 0
    var paragraph = 1
    val items = buildList {
        for ((i, mark) in ordered.withIndex()) {
            val overlap = right > mark.start || (ordered.getOrNull(i + 1)?.start ?: Int.MAX_VALUE) < mark.end
            right = maxOf(right, mark.end)
            if (mark.source in externalSources && mark.adoptionId.isEmpty()) continue
            val safe = !overlap && mark.start < mark.end && text.validBoundary(mark.start) && text.validBoundary(mark.end)
            if (safe) while (cursor < mark.start) if (text[cursor++] == '\n') paragraph++
            val value = if (safe) text.substring(mark.start, mark.end) else ""
            val verified = safe && mark.source.isNotBlank() && mark.adoptionId.isNotBlank() &&
                mark.fingerprint.isNotEmpty() && value.adoptionFingerprint() == mark.fingerprint
            val validPrior = mark.originalMarks.all { it.start < it.end && mark.originalText.validBoundary(it.start) &&
                mark.originalText.validBoundary(it.end) }
            val reason = when {
                !safe || !validPrior -> "位置不完整，保留原文"
                mark.adoptionId.isBlank() -> "旧稿来源不明"
                mark.mixed || mark.originalMarks.isNotEmpty() -> "已混编或改写"
                !verified -> "内容已变化"
                else -> ""
            }
            add(CleanupItem("${mark.adoptionId}:${mark.start}:${mark.end}:$i", mark, paragraph, value,
                if (verified && validPrior) mark.originalText else "", reason, safe && validPrior))
        }
    }
    return CleanupPlan(this, items, inline?.takeIf { !it.waiting }?.id)
}

/** Apply all replacements in a single pass. No searching for repeated prose and no per-row document copies. */
private fun Paper.cleanRanges(changes: List<CleanupItem>): Paper {
    val shifts = IntArray(changes.size + 1)
    val removed = HashSet<Origin>()
    val restored = mutableListOf<Origin>()
    val result = buildString {
        var cursor = 0
        for ((i, change) in changes.withIndex()) {
            val mark = change.mark
            removed += mark
            append(text, cursor, mark.start)
            if (change.restore.isNotEmpty()) {
                for (part in mark.originalMarks) restored += Origin(length + part.start, length + part.end, part.source)
                append(change.restore)
            }
            cursor = mark.end
            shifts[i + 1] = length - cursor
        }
        append(text, cursor, text.length)
    }
    fun mapped(offset: Int): Int {
        var lo = 0
        var hi = changes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (changes[mid].mark.end <= offset) lo = mid + 1 else hi = mid
        }
        val mark = changes.getOrNull(lo)?.mark
        return if (mark != null && offset > mark.start) mark.end + shifts[lo + 1] else offset + shifts[lo]
    }
    val remaining = origins.filterNot { it in removed }.map { it.copy(start = mapped(it.start), end = mapped(it.end)) }
    // Reuse surviving paragraph identities. Later lines win when an entire preceding paragraph vanished.
    val identities = blocks.associate { mapped(it.start) to it.id }
    val indexed = paragraphs(result, 0, result.length).map { block ->
        identities[block.start]?.let { block.copy(id = it) } ?: block
    }
    return copy(text = result, selection = mapped(selection).coerceIn(0, result.length), blocks = indexed,
        origins = remaining + restored)
}

/** Sparse metadata companions to the native editor's undo stack. Never write text into the input connection here. */
internal class ProvenanceHistory {
    private class Entry(val before: Paper, val after: Paper, val onUndo: () -> Unit, val onRedo: () -> Unit) {
        val weight = before.text.length.toLong() + after.text.length + before.blocks.size * 40L + after.blocks.size * 40L +
            before.replies.sumOf { it.text.length.toLong() } + after.replies.sumOf { it.text.length.toLong() }
    }

    // Null slots track ordinary keystrokes. A later edit can coincidentally reproduce both strings of an adoption.
    private val past = ArrayDeque<Entry?>()
    private val future = ArrayDeque<Entry?>()
    private var composition: Paper? = null

    fun clear() {
        past.clear()
        future.clear()
        composition = null
    }

    fun record(before: Paper, after: Paper, onUndo: () -> Unit = {}, onRedo: () -> Unit = {}) {
        if (before.id != after.id || before.text == after.text) return
        push(Entry(before, after, onUndo, onRedo))
    }

    private fun push(entry: Entry?) {
        future.clear()
        past.addLast(entry)
        if (past.size > 250) past.removeFirst()
        if (entry == null) return
        var total = past.sumOf { it?.weight ?: 0L }
        while (past.size > 1 && total > 4_000_000L) total -= past.removeFirst()?.weight ?: 0L
    }

    fun edit(old: Paper, e: EditorEdit): Paper {
        val next = old.splice(e.start, e.before, e.text, e.selection, if (e.pasted) "clipboard" else null)
        if (e.composing) {
            if (composition == null) composition = old
            return next
        }
        val from = composition ?: old
        composition = null
        if (!e.history) {
            if (from.text != next.text) {
                // Shifts outside source runs round-trip through splice. Keep snapshots only for irreversible splits.
                if (e.pasted || from !== old && from.origins != next.origins ||
                    old.origins.any { e.start < it.end && e.start + e.before > it.start }) record(from, next)
                else push(null)
            } else if (from !== old && from.id == next.id) {
                // The IME abandoned its provisional characters. No native history item was recorded.
                return next.copy(origins = from.origins, blocks = from.blocks)
            }
            return next
        }
        // A native stack can outlive bounded metadata. Unknown reinserted text must not become a writing sample.
        fun untracked(): Paper = if (e.count <= 0 || e.start !in 0..next.text.length - e.count) next
            else next.copy(origins = next.origins + Origin(e.start, e.start + e.count, "history"))
        val stack = if (e.redo) future else past
        if (stack.isEmpty()) return untracked()
        val destination = if (e.redo) past else future
        val entry = stack.last() ?: run {
            stack.removeLast()
            destination.addLast(null)
            return next
        }
        val source = if (e.redo) entry.before else entry.after
        val target = if (e.redo) entry.after else entry.before
        if (old.id != source.id || old.text != source.text || next.text != target.text || old.origins != source.origins) return untracked()
        stack.removeLast()
        destination.addLast(entry)
        if (e.redo) entry.onRedo() else entry.onUndo()

        // Preserve unrelated/newer replies. Only a reply deliberately removed by the transaction can be restored.
        val was = source.replies.associateBy { it.id }
        val now = old.replies.associateBy { it.id }
        val rows = buildList {
            for (mark in target.replies) {
                val latest = now[mark.id]
                if (latest != null) add(latest.copy(anchor = mark.anchor, start = mark.start, end = mark.end,
                    stale = mark.stale, accepted = mark.accepted, folded = mark.folded))
                else if (mark.id !in was) add(mark.copy(streaming = false, waiting = false))
            }
            val restored = target.replies.mapTo(mutableSetOf()) { it.id }
            addAll(next.replies.filter { it.id !in was && it.id !in restored })
        }
        return next.copy(blocks = target.blocks, origins = target.origins, replies = rows)
    }
}

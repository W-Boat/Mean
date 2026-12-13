package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.PaperBlock
import io.github.mangi.eta.mean.Reply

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
        replaced[keep] = replaced[keep].copy(id = previous.id)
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
    val mapped = replies.map { reply ->
        val gone = reply.blockId.isNotEmpty() && old.subList(first, minOf(last + 1, old.size)).any {
            it.id == reply.blockId && it.start >= from && it.end <= until && before > 0
        }
        val changed = (reply.start >= 0 && from < reply.end && until > reply.start) ||
            (reply.start < 0 && from < reply.anchor && until > reply.anchor - reply.question.length)
        reply.copy(anchor = shift(reply.anchor), start = shift(reply.start), end = shift(reply.end),
            stale = reply.stale || changed || gone, streaming = reply.streaming && !gone)
    }
    val attributed = buildList {
        for (span in origins) {
            if (span.start < from) add(span.copy(end = minOf(span.end, from)))
            if (span.end > until) add(span.copy(start = maxOf(span.start, until) + delta, end = span.end + delta))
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

internal fun Paper.receive(document: String, replyId: String, seq: Long, update: (Reply) -> Reply): Paper {
    if (id != document) return this
    val at = replies.indexOfFirst { it.id == replyId && it.streaming && it.sequence < seq }
    if (at < 0) return this
    val reply = update(replies[at]).copy(sequence = seq)
    return copy(replies = replies.toMutableList().apply { set(at, reply) })
}

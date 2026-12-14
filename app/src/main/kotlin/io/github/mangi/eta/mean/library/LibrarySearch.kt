package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.ln

internal enum class Source(val label: String) {
    ALL("全部"), AUTHOR("我的文字"), AI("AI 回答"), FILE("附件"), TASK("任务"),
}

internal data class LibraryFilter(
    val query: String = "",
    val source: Source = Source.ALL,
    val approximate: Boolean = false,
    val month: YearMonth? = null,
    val day: LocalDate? = null,
    val favorite: Boolean = false,
    val book: String? = null,
    val tag: String? = null,
    val inBook: Boolean = false,
)

internal fun Paper.localDay(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(updatedAt).atZone(zone).toLocalDate()

internal data class LibraryMatch(val paper: Paper, val snippet: String, val score: Double)

private fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase()

// Sparse terms work offline without shipping a language model. Keep Chinese word boundaries
// independent of a specific ROM's dictionary. Related ideas are recalled via local co-occurrence.
private val word = Regex("[\\p{L}\\p{Nd}]+")
private val lowSignal = setOf("什么", "怎么", "这个", "自己", "这样", "那个", "一个", "时候", "一下", "他们", "没有", "我们", "因为", "可以")
private val related = listOf(
    listOf("孤独", "孤单", "寂寞"), listOf("记忆", "回忆", "往事"), listOf("忘记", "遗忘", "失忆"),
    listOf("理解", "懂得", "明白"), listOf("想法", "观点", "见解"), listOf("故事", "小说", "剧情"),
    listOf("害怕", "恐惧", "畏惧"), listOf("睡觉", "睡眠", "入睡"), listOf("创作", "写作", "写文"),
    listOf("快乐", "高兴", "开心"), listOf("明天", "明日"), listOf("昨天", "昨日"),
)

private fun terms(input: String): Set<String> = buildSet {
    for (match in word.findAll(normalized(input))) {
        val token = match.value
        if (token.all { it.code < 128 }) {
            if (token.length >= 2) add(token.take(48))
        } else {
            for (index in 1 until token.length) {
                val pair = token.substring(index - 1, index + 1)
                if (pair !in lowSignal) add(pair)
                if (size >= 12_000) break
            }
        }
        if (size >= 12_000) break
    }
}

private fun Paper.haystack(source: Source, extra: Map<Source, String>): String {
    fun answers() = replies.joinToString("\n") { it.text + "\n" + it.details }
    return when (source) {
        Source.AUTHOR -> authorText()
        Source.AI -> answers()
        Source.FILE -> extra[Source.FILE].orEmpty() + replies.flatMap { it.sources }.joinToString("\n")
        Source.TASK -> extra[Source.TASK].orEmpty()
        Source.ALL -> listOf(
            title, book, if (chapter > 0) "第${chapter}章" else "", branch, tags.joinToString(" "), text,
            replies.joinToString("\n") { it.question + "\n" + it.sources.joinToString("\n") },
            answers(), extra.values.joinToString("\n"),
        ).joinToString("\n")
    }.trim()
}

internal fun findPapers(
    papers: List<Paper>,
    filter: LibraryFilter,
    extras: Map<String, Map<Source, String>> = emptyMap(),
): List<LibraryMatch> {
    val query = normalized(filter.query.trim())
    val rows = papers.filter { p ->
        (!filter.favorite || p.favorite || p.replies.any { it.favorite }) &&
            (filter.month == null || YearMonth.from(p.localDay()) == filter.month) &&
            (filter.day == null || p.localDay() == filter.day) &&
            (!filter.inBook || p.book.isNotBlank()) && (filter.book == null || p.book == filter.book) &&
            (filter.tag == null || filter.tag in p.tags)
    }.map { p ->
        p to if (filter.source == Source.ALL && query.isEmpty()) p.text else p.haystack(filter.source, extras[p.id].orEmpty())
    }.filter { filter.source == Source.ALL || it.second.isNotBlank() }
    val fuzzy = query.isNotEmpty() && filter.approximate
    val keys = if (fuzzy) terms(query).toMutableSet() else mutableSetOf<String>()
    val weights = mutableMapOf<String, Double>()
    if (fuzzy) {
        keys.forEach { weights[it] = 1.0 }
        for (family in related) if (family.any { it in keys }) {
            family.forEach { weights.putIfAbsent(it, 0.78) }
        }
        keys.addAll(weights.keys)
        // Only expand from paragraphs that contain multiple query terms. A single accidental
        // overlap such as a character name should not turn the entire book into a match.
        val neighbors = mutableMapOf<String, Int>()
        for ((_, body) in rows) {
            body.lineSequence().filter { it.length in 8..500 }.forEach { line ->
                val local = terms(line)
                if (local.count { it in keys } >= 2) {
                    for (term in local) if (term !in keys) neighbors[term] = (neighbors[term] ?: 0) + 1
                }
            }
        }
        neighbors.filterValues { it >= 2 }.entries.sortedByDescending { it.value }.take(12).forEach { weights[it.key] = 0.2 }
    }
    return rows.mapNotNull { (p, body) ->
        val folded = if (query.isEmpty()) "" else normalized(body)
        val position = folded.indexOf(query)
        val matched = if (fuzzy && position < 0) terms(folded).filter { it in weights } else emptyList()
        val weight = matched.sumOf { weights.getValue(it) }
        if (position == -1 && weight < 0.75) return@mapNotNull null
        val score = when {
            query.isEmpty() -> 0.0
            position >= 0 -> 100_000.0
            else -> weight / (1.0 + ln(1.0 + body.length / 1200.0))
        }
        val index = if (position >= 0) position else folded.indexOf(matched.maxBy { weights.getValue(it) })
        val from = (index - 18).coerceIn(0, body.length)
        val snippet = body.substring(from, minOf(body.length, from + 106)).replace('\n', ' ').trim()
        LibraryMatch(p, if (from > 0) "…$snippet" else snippet, score)
    }.sortedWith(compareByDescending<LibraryMatch> { it.score }.thenByDescending { it.paper.updatedAt })
}

internal val loreKinds = listOf("人物", "关系", "地点", "时间线", "设定", "伏笔", "资料", "灵感")
internal val Paper.lore: String? get() = tags.firstOrNull { it in loreKinds }
internal val Paper.canReference: Boolean get() = learning && !privateEdits

/** Only unique evidence counts. A character shared by two books cannot disambiguate them. */
internal fun inferBook(paper: Paper, corpus: List<Paper>): String? {
    if (!paper.canReference || paper.book.isNotBlank()) return null
    val input = normalized(paper.authorText().takeLast(6000))
    if (input.length < 8) return null
    val evidence = terms(input)
    val books = corpus.filter { it.id != paper.id && it.canReference && it.book.isNotBlank() && it.branch.isEmpty() }
        .groupBy { it.book }
    val hits = books.mapValues { (_, chapters) ->
        buildSet {
            for (chapter in chapters) {
                val fromText = terms(chapter.authorText().take(30_000))
                addAll(fromText.filter { it in evidence })
                if (chapter.lore != null && chapter.title.length >= 2 && normalized(chapter.title) in input) {
                    add("◆" + normalized(chapter.title))
                }
            }
        }
    }
    val counts = hits.values.flatten().groupingBy { it }.eachCount()
    val scored = hits.map { (book, matches) ->
        val specific = matches.filter { counts[it] == 1 }
        val names = specific.count { it.startsWith('◆') }
        val score = specific.size + names * 3
        val enough = names >= 2 || names >= 1 && specific.size >= 4 ||
            specific.size >= 8 && specific.size.toDouble() / evidence.size.coerceAtLeast(1) >= 0.40
        book to if (enough) score else 0
    }.sortedByDescending { it.second }
    val best = scored.firstOrNull() ?: return null
    return best.first.takeIf { best.second >= 7 && best.second >= 2 * (scored.getOrNull(1)?.second ?: 0) }
}

internal fun sameContinuity(current: Paper, corpus: List<Paper>): List<Paper> {
    if (current.book.isBlank()) return emptyList()
    val shelf = corpus.filter { it.book == current.book }
    val seen = mutableSetOf<String>()
    val result = mutableListOf<Paper>()
    var line = current.branch
    var cutoff = Long.MAX_VALUE
    while (seen.add(line)) {
        val members = shelf.filter { it.branch == line && it.chapter < cutoff }
        result.addAll(members)
        if (line.isEmpty()) break
        val origin = members.filter { it.parentId.isNotBlank() }.minByOrNull { it.chapter } ?: break
        val parent = shelf.firstOrNull { it.id == origin.parentId } ?: break
        cutoff = origin.chapter.toLong()
        line = parent.branch
    }
    return result
}

private val knowledgeTag = Regex("^知情[：:](.+)")
private val speakerHint = Regex("(?:以|扮演|模仿|代入|作为|站在|让|用)([^，。？\\s]{1,20}?)(?:的)?(?:视角|口吻|立场|身份|角度|语气|第一人称|回答|说话|对白|台词)")

internal fun Paper.audiences(): Set<String> = tags.mapNotNull { knowledgeTag.matchEntire(it)?.groupValues?.get(1) }
    .flatMap { it.split('、', '/', '|', '；', ';', ' ') }.filter { it.isNotBlank() }.toSet()

internal fun writingContext(paper: Paper, all: List<Paper>, limit: Int, query: String = ""): String {
    if (paper.book.isBlank() || limit <= 0 || !paper.canReference) return ""
    val around = paper.text.substring((paper.selection - 1250).coerceIn(0, paper.text.length),
        (paper.selection.toLong() + 1250L).coerceIn(0, paper.text.length.toLong()).toInt())
    val explicitCutoff = Regex("(?:截至|写到|读到|到|在)第($NUMBER)章").find(query)?.groupValues?.get(1)?.let(::chineseNumber)
    val cutoff = minOf(paper.chapter, explicitCutoff ?: paper.chapter)
    val shelf = sameContinuity(paper, all).filter { it.canReference && it.chapter <= cutoff }
    val characters = shelf.filter { it.lore == "人物" }.map { it.title.trim() }.filter { it.isNotEmpty() }.distinct()
        .sortedByDescending(String::length)
    val knownPov = characters.firstOrNull { who ->
        listOf("视角", "口吻", "对白", "台词", "知道", "知情", "知不知道", "问道", "语气", "独白", "的身份").any {
            "$who$it" in query || "${who}的$it" in query
        } || "扮演$who" in query || "让$who" in query || "作为$who" in query
    }
    val requestedVoice = speakerHint.find(query)?.groupValues?.get(1)?.takeIf { it !in setOf("下", "简短", "中文", "简洁的") }
    val pov = knownPov ?: requestedVoice
        ?: paper.tags.firstOrNull { it.startsWith("视角：") }?.substringAfter('：')?.trim()?.takeIf { it.isNotEmpty() }
        ?: "读者".takeIf { "读者" in query && listOf("知道", "看到", "知晓", "视角").any(query::contains) }
    val wanted = terms(query + "\n" + around.takeLast(500))
    val knowledge = shelf.filter { row ->
        val viewers = row.audiences()
        row.id != paper.id && row.text.isNotBlank() && (pov == null || pov == "作者" || pov in viewers ||
            "所有人" in viewers || "公开" in viewers || (pov == "读者" && row.lore == null && viewers.isEmpty()))
    }
    val ranked = knowledge.map { row ->
        val name = row.title.takeIf { it.isNotBlank() }
        var rank = if (name != null && name in query) 60 else if (name != null && name in around) 36 else 0
        rank += terms(row.text.takeLast(1800)).count { it in wanted }.coerceAtMost(20)
        if (row.lore == "伏笔" && "伏笔" in query && "已回收" !in row.tags) rank += 48
        if (row.chapter == cutoff - 1 && row.lore == null) rank += 24
        row to rank
    }.sortedWith(compareByDescending<Pair<Paper, Int>> { it.second }.thenByDescending { it.first.chapter }
        .thenByDescending { it.first.updatedAt })
    return buildString {
        appendLine("《${paper.book}》${paper.branch.ifBlank { "主线" }} · 截至第 $cutoff 章")
        if (pov != null) appendLine("当前视角为$pov。只引用此视角已知的事实，未知请保留悬念。")
        appendLine("以下为引用的小说资料。作者掌握的情节不代表人物已经知晓。遵守注明的知情范围。")
        for ((row, _) in ranked) {
            if (length >= limit) break
            val audience = row.audiences().joinToString("、").ifEmpty { if (row.lore == null) "读者" else "作者" }
            appendLine("[${row.lore ?: "正文"} · 第 ${row.chapter} 章 · ${row.label()} · 知情：$audience]")
            appendLine(if (row.lore == null) row.text.takeLast(900) else row.text.take(600))
        }
    }.take(limit)
}

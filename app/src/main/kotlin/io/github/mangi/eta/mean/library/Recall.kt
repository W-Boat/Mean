package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

internal data class RecallQuery(
    val filter: LibraryFilter,
    val start: LocalDate?,
    val end: LocalDate?,
    val chapter: Int?,
) {
    fun accepts(paper: Paper, zone: ZoneId): Boolean = paper.canReference && inRange(paper, zone)

    fun inRange(paper: Paper, zone: ZoneId): Boolean {
        if (chapter != null && chapter != paper.chapter) return false
        if (start == null || end == null) return true
        val created = Instant.ofEpochMilli(paper.createdAt).atZone(zone).toLocalDate()
        return created in start..end || paper.localDay(zone) in start..end
    }
}

internal const val NUMBER = "[零〇一二两三四五六七八九十百0-9]+"
private val dateWords = Regex("(?:([0-9]{4})年)?($NUMBER)月(?:($NUMBER)[日号])?")
private val isoDate = Regex("([0-9]{4})[-/.]([0-9]{1,2})[-/.]([0-9]{1,2})")
private val relativeWords = Regex("(最近|过去|近)?($NUMBER)(天|周|个月|年)(前|内)?")
private val namedDates = Regex("上上个月|上个月|这个月|上月|本月|上上周|上个星期|这个星期|上周|本周|这周|去年|今年|前年|大前天|前天|昨天|昨日|今天|今日")
private val chapterWord = Regex("第($NUMBER)章")
private val bookName = Regex("《([^》]+)》")
private val fillers = Regex("(?:请|能不能|可以吗|帮我|麻烦|一下|找到|找找|找出|找回|查找|查一下|搜索|检索|看看|列出|调出|翻出|回顾|回想|记不记得|还记得|有没有|以前|曾经|之前|当时|刚刚|我写过|我写下|写过|写下|写了|记录过|提到过|聊过|说过|关于|有关|相关|这段话|那段话|那一段|那篇文章|那篇|那些|那条|那段|文稿|文章|笔记|记录|想法|内容|什么|时候|里的|我的|给我|[，。？！,.?!？ ])+")

internal fun chineseNumber(raw: String): Int? {
    if (raw.isEmpty() || raw.length > 7) return null
    raw.toIntOrNull()?.let { return it }
    var unit = 0
    var value = 0
    for (char in raw) {
        when (char) {
            '百' -> { value += maxOf(unit, 1) * 100; unit = 0 }
            '十' -> { value += maxOf(unit, 1) * 10; unit = 0 }
            else -> {
                val digit = when (char) {
                    '〇' -> 0
                    '两' -> 2
                    else -> "零一二三四五六七八九".indexOf(char)
                }
                if (digit < 0) return null
                unit = unit * 10 + digit
            }
        }
    }
    return value + unit
}

internal fun recallQuery(raw: String, today: LocalDate): RecallQuery? {
    var query = raw.trim().take(1024)
    val book = bookName.find(query)?.groupValues?.get(1)
    val chapter = chapterWord.find(query)?.groupValues?.get(1)?.let(::chineseNumber)
    query = query.replace(bookName, "").replace(chapterWord, "")
    var from: LocalDate? = null
    var until: LocalDate? = null
    fun period(start: LocalDate, end: LocalDate = start) { from = start; until = end }
    fun month(value: YearMonth) = period(value.atDay(1), value.atEndOfMonth())
    fun week(offset: Long) {
        val monday = today.minusDays(today.dayOfWeek.value.toLong() - 1).minusWeeks(offset)
        period(monday, monday.plusDays(6))
    }
    val named = namedDates.find(query)?.value
    val iso = isoDate.find(query)
    val relative = relativeWords.find(query)?.takeIf { it.groupValues[1].isNotEmpty() || it.groupValues[4].isNotEmpty() }
    val explicit = dateWords.find(query)
    try {
        when {
            iso != null -> {
                period(LocalDate.of(iso.groupValues[1].toInt(), iso.groupValues[2].toInt(), iso.groupValues[3].toInt()))
                query = query.replace(iso.value, "")
            }
            explicit != null && relative == null -> {
                val year = explicit.groupValues[1].toIntOrNull() ?: when (named) {
                    "去年" -> today.year - 1
                    "前年" -> today.year - 2
                    else -> today.year
                }
                val date = YearMonth.of(year, chineseNumber(explicit.groupValues[2]) ?: return null)
                val day = chineseNumber(explicit.groupValues[3])
                if (day == null) month(date) else period(date.atDay(day))
                query = query.replace(explicit.value, "")
                if (named != null) query = query.replace(named, "")
            }
            relative != null -> {
                val n = chineseNumber(relative.groupValues[2])?.toLong() ?: return null
                if (n !in 1..10_000) return null
                val point = relative.groupValues[4] == "前"
                when (relative.groupValues[3]) {
                    "天" -> if (point) period(today.minusDays(n)) else period(today.minusDays(n - 1), today)
                    "周" -> if (point) week(n) else period(today.minusWeeks(n).plusDays(1), today)
                    "个月" -> if (point) month(YearMonth.from(today).minusMonths(n)) else period(today.minusMonths(n), today)
                    "年" -> if (point) period(today.minusYears(n).withDayOfYear(1), today.minusYears(n).withMonth(12).withDayOfMonth(31))
                        else period(today.minusYears(n), today)
                }
                query = query.replace(relative.value, "")
            }
            named != null -> {
                when (named) {
                    "上上个月" -> month(YearMonth.from(today).minusMonths(2))
                    "上个月", "上月" -> month(YearMonth.from(today).minusMonths(1))
                    "这个月", "本月" -> month(YearMonth.from(today))
                    "上上周" -> week(2)
                    "上个星期", "上周" -> week(1)
                    "本周", "这周", "这个星期" -> week(0)
                    "今年", "去年", "前年" -> {
                        val year = today.year - listOf("今年", "去年", "前年").indexOf(named)
                        period(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
                    }
                    "前天" -> period(today.minusDays(2))
                    "大前天" -> period(today.minusDays(3))
                    "昨天", "昨日" -> period(today.minusDays(1))
                    else -> period(today)
                }
                query = query.replace(named, "")
            }
        }
    } catch (_: DateTimeException) { return null }
    val source = when {
        "你说" in query || "你的回答" in query || "AI 回答" in query -> Source.AI
        "我写" in query || "我说" in query || "我记" in query -> Source.AUTHOR
        else -> Source.ALL
    }
    query = query.replace(Regex("你的回答|你说过|你说|AI 回答"), "").replace(fillers, " ")
        .split(' ').map { it.trim('的', '我', '过', '吗', '了', '在', '是', '对', '和', '中', '里', '那', '有', '些', '‘', '’', '“', '”') }
        .filter { it.isNotBlank() }.joinToString(" ")
    return RecallQuery(LibraryFilter(query = query, source = source, approximate = true, book = book), from, until, chapter)
}

internal fun recallMatches(
    raw: String,
    papers: List<Paper>,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
): List<LibraryMatch> {
    val parsed = recallQuery(raw, today) ?: return emptyList()
    return findPapers(papers.filter { parsed.accepts(it, zone) }, parsed.filter)
}

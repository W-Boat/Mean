package io.github.mangi.eta.mean.time

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import kotlinx.serialization.Serializable

/** Absolute instants stay put when travelling. Calendar rules follow local wall time unless pinned. */
@Serializable
internal data class Timing(
    val once: Long = 0,
    val minute: Int = 0,
    val weekdays: Set<Int> = emptySet(),
    val monthDay: Int = 0, // -1 means the last day
    val interval: Long = 0,
    val pinnedZone: String = "",
) {
    val repeated get() = interval > 0 || weekdays.isNotEmpty() || monthDay != 0
    fun zone(local: ZoneId): ZoneId = if (pinnedZone.isEmpty()) local else ZoneId.of(pinnedZone)

    fun next(after: Long, local: ZoneId = ZoneId.systemDefault()): Long? {
        if (interval > 0) return if (after < once) once else once + ((after - once) / interval + 1) * interval
        if (!repeated) return once.takeIf { it > after }
        val zone = zone(local)
        val start = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
        for (offset in 0L..64L) {
            val day = start.plusDays(offset)
            val match = when (monthDay) {
                -1 -> day.dayOfMonth == day.lengthOfMonth()
                0 -> day.dayOfWeek.value in weekdays
                else -> day.dayOfMonth == monthDay
            }
            if (!match) continue
            // atZone shifts spring gaps forward and selects the earlier offset in autumn overlaps.
            val wall = day.atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
            if (wall > after) return wall
        }
        return null
    }

    fun display(at: Long, local: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(at).atZone(zone(local)).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss VV (XXX)"))
}

internal sealed interface TimeIntent {
    data object None : TimeIntent
    data class Clarify(val message: String) : TimeIntent
    data class Plan(
        val timing: Timing,
        val words: String,
        val agent: Boolean,
        val idleDays: Int = 0,
        val onlyChanges: Boolean = false,
    ) : TimeIntent
}

/** A deliberately finite grammar. Guessing from an ambiguous sentence can create a real alarm. */
internal object TimeLanguage {
    private const val NUM = "[零〇一二两三四五六七八九十百0-9]+"
    private val relative = Regex("(半|$NUM)(?:个)?(秒钟?|分钟|刻钟|小时|天|周)(?:以|之|过)?后")
    private val interval = Regex("每(?:隔)?(半|$NUM)(?:个)?(分钟|小时|天|周)")
    private val clock = Regex("(凌晨|清晨|早上|上午|中午|下午|傍晚|晚上|夜里|晚间|早|晚)?($NUM)(?:[:：](\\d{2})(?!\\d)|[点时](半|一刻|三刻|$NUM)?分?(?:整)?)")
    private val dayWord = Regex("大后天|后天|明天|今天|明日|今日|(?=[今明][早晚])[今明]")
    private val calendar = Regex("(?:(\\d{4})[年/-])?($NUM)[月/-]($NUM)[日号]?")
    private val weekday = Regex("(下下|下|本|这|每)?(?:个)?(?:周|星期|礼拜)([一二三四五六日天1234567])")
    private val month = Regex("每(?:个)?月(?:的)?(最后一天|底|末|$NUM[号日])")
    private val idle = Regex("(?:连续)?($NUM)天(?:都)?(?:没有|没|未).{0,8}(?:写|更新|续|动笔)")
    private val recurring = Regex("每天|每日|每早|每晚|工作日|每周|每星期|每月|每个月|每隔|每个周")
    private val dateHint = Regex("今[早晚天日]|明[早晚天日]|后天|下周|(?:周|星期)[一二三四五六日天]|[月][0-9一二三四五六七八九十]")
    private val explicit = Regex("提醒我|提醒一下|提醒下|叫我|通知我|喊我|问问我|再(?:来)?问我|推送|定时任务|设置(?:一个)?提醒|闹钟|回顾这篇|拿给我|到时问我")
    private val research = Regex("[查搜]一?[查搜]|搜索|检查|查阅|研究|追踪|整理|汇总|总结|校稿|校对|监测|跟踪|分析|看看|看下|筛选|汇报|生成|写一|日报|早报|简报|查找|报告|复盘|回顾|查询")
    private val action = Regex("帮我|替我|给我|请你|发我|提醒|创建|安排|定时")
    private val dangerous = Regex("付款|支付|转账|汇款|下单|买入|购买|删除|清空|发给|发邮件|发送|打电话|发消息|更改设置|执行命令|运行脚本|操作手机|发微信|发短信|提交订单|自动回复|自动发")
    private val excluded = Regex("^([>“「『‘\"'`]|他说|她说|假如|比如|例如|假设|如果我说)|(?:不要|别再|不用|无需|别|取消|撤销|删除|停止|没让).{0,8}(?:提醒|任务|定时|通知|闹钟|帮我|推送)|(?:能否|怎么|如何|能不能).{0,8}(?:设置|创建|定时)|[：:][“「\"]")
    private val zoneName = Regex("北京时间|东京时间|伦敦时间|纽约时间|UTC|(?:Africa|America|Antarctica|Arctic|Asia|Atlantic|Australia|Europe|Indian|Pacific)(?:/[A-Za-z_]+)+")
    private val simpleReminder = Regex("提醒我|提醒一下|提醒下|叫我|喊我|闹钟")

    private fun number(text: String): Int? {
        text.toIntOrNull()?.let { return it }
        val digits = text.replace('两', '二').replace('〇', '零')
        if (digits.isEmpty() || digits.length > 4) return null
        if ('十' !in digits) return digits.map { "零一二三四五六七八九".indexOf(it).takeIf { d -> d >= 0 } ?: return null }
            .joinToString("").toIntOrNull()
        if (!digits.matches(Regex("[一二三四五六七八九]?十[一二三四五六七八九]?"))) return null
        val tens = digits.substringBefore('十').let { if (it.isEmpty()) 1 else number(it) ?: return null }
        val units = digits.substringAfter('十').let { if (it.isEmpty()) 0 else number(it) ?: return null }
        return if (tens in 1..9 && units in 0..9) tens * 10 + units else null
    }

    private fun duration(match: MatchResult): Long? {
        val raw = match.groupValues[1]
        val unit = when (match.groupValues[2]) {
            "秒", "秒钟" -> 1000L
            "分钟" -> 60_000L
            "刻钟" -> 900_000L
            "小时" -> 3_600_000L
            "天" -> 86_400_000L
            "周" -> 604_800_000L
            else -> return null
        }
        return if (raw == "半") unit / 2 else (number(raw)?.takeIf { it in 1..10000 } ?: return null) * unit
    }

    fun parse(input: String, now: ZonedDateTime = ZonedDateTime.now()): TimeIntent {
        val original = input.trim().removePrefix("@").trim()
        if (original.isBlank() || original.length > 2048 || '\n' in original || '\r' in original) return TimeIntent.None
        val text = original.replace(Regex("(?<=\\d)\\s+(?=\\d)"), "日").replace(Regex("\\s+"), "").replace("明儿", "明天")
            .replace(Regex("((?:周|星期|礼拜)[一二三四五六日天])(?=\\d{1,2}[:：])")) { it.value + " " }
        val instruction = text.substringBefore("提醒我")
        if (excluded.containsMatchIn(text) || Regex("(?:(?<!小)说|写道|问道|台词|对白|例句|原句|引文|引用)[：:,，]|[“「『‘\"'`][^”」』’\"'`]*$")
                .containsMatchIn(instruction)) return TimeIntent.None
        val hasTime = dateHint.containsMatchIn(text) || recurring.containsMatchIn(text) || relative.containsMatchIn(text) ||
            clock.containsMatchIn(text) || interval.containsMatchIn(text) || calendar.containsMatchIn(text)
        if (!explicit.containsMatchIn(text) && !(hasTime && (action.containsMatchIn(text) || recurring.containsMatchIn(text)) &&
                (research.containsMatchIn(text) || dangerous.containsMatchIn(text) || "提醒" in text || "问我" in text))) {
            return TimeIntent.None
        }
        if (Regex("\\d{1,2}[:：]\\d{1,2}[:：]\\d+|UTC[+-]|每年|每季度|下个月|下月|(?<!每)周末|(?i:(?<![a-z])[ap]m(?![a-z]))|(?:周|星期)[一二三四五六日天][、和到至]").containsMatchIn(text) ||
            Regex("[\\p{L}]{1,8}时间|(?i:gmt|utc)[+-]|(?:^|\\D)[负−-]$NUM(?:分钟|小时|天|周|秒)|\\d+[.．]\\d+(?:个)?(?:分钟|小时|天|周|秒)")
                .containsMatchIn(zoneName.replace(text.substringBefore("提醒我"), ""))) {
            return TimeIntent.Clarify("暂不能准确识别这个日期、时区或间隔，请写成具体年月日和时分，或改用每周、每月。")
        }
        val reminder = simpleReminder.find(text)
        val simple = reminder != null && !research.containsMatchIn(text.take(reminder.range.first))
        if (!simple && dangerous.containsMatchIn(text)) return TimeIntent.Clarify("这件事需要你到时亲自确认。请改写为「在指定时间提醒我……」，不会自动执行外部操作。")
        if (Regex("大约|左右|过几天|改天|有空|差不多|稍后|晚一点|一会儿|或者|还是[上下午早晚]").containsMatchIn(text)) {
            return TimeIntent.Clarify("请给出一个确定的日期和时间，暂未安排。")
        }
        if (zoneName.findAll(text).count() > 1) return TimeIntent.Clarify("请指定一个时区。")
        val selected = zoneName.find(text)?.value
        val zone = when (selected) {
            null -> now.zone
            "北京时间" -> ZoneId.of("Asia/Shanghai")
            "东京时间" -> ZoneId.of("Asia/Tokyo")
            "伦敦时间" -> ZoneId.of("Europe/London")
            "纽约时间" -> ZoneId.of("America/New_York")
            else -> runCatching { ZoneId.of(selected) }.getOrNull() ?: return TimeIntent.Clarify("无法确定时区，请填写有效的时区名。")
        }
        val localNow = now.withZoneSameInstant(zone)
        val epoch = now.toInstant().toEpochMilli()
        val fixed = if (selected == null) "" else zone.id
        val inactivity = idle.find(text)
        val idleDays = inactivity?.let { number(it.groupValues[1])?.takeIf { d -> d in 1..365 } ?: return TimeIntent.Clarify("请指定 1 至 365 天的未写作时长。") } ?: 0
        val changes = Regex("(?:只有|仅|才|如果|有).{0,8}(?:变化|变化时|更新|新版本|重要|变动)|(?:更新|变化).{0,5}才").containsMatchIn(text)
        val returnPaper = listOf("拿给我", "再问我", "再来问我", "问问我").any { it in text }
        val agent = !simple && !returnPaper && (research.containsMatchIn(text) || changes || "推送" in text) && idleDays == 0
        val message = when {
            idleDays > 0 -> "已经 $idleDays 天没动笔了。上一次停下来的地方，还在这里。"
            returnPaper && Regex("认同|同意").containsMatchIn(text) -> "现在的你，还认同当时写下的这段话吗？"
            simple -> original.substringAfter(simpleReminder.find(original)?.value ?: "提醒我").trim(' ', '，', '。', ',', '：', ':')
                .takeIf { it.isNotBlank() } ?: original
            else -> original
        }
        fun plan(timing: Timing) = TimeIntent.Plan(timing, message, agent, idleDays, changes)
        if (simple && text.substringAfter(requireNotNull(reminder).value).trim('，', '。', ',', '：', ':', '！', '!').isBlank() && idleDays == 0) {
            return TimeIntent.Clarify("到时要提醒你做什么？请连同时间一起写下。")
        }
        val rel = relative.find(text)
        val gap = interval.find(text)
        val clocks = clock.findAll(text).toList()
        if (clocks.size > 1 || relative.findAll(text).count() > 1 || interval.findAll(text).count() > 1 ||
            (rel != null && gap != null) || (gap != null && clocks.isNotEmpty()) ||
            (rel != null && clocks.isNotEmpty() && rel.groupValues[2] != "天")) {
            return TimeIntent.Clarify("这里有多个时间，请为每个任务分别指定一个触发时间。")
        }
        val durationToken = gap ?: rel
        if (durationToken != null) {
            val remaining = text.removeRange(durationToken.range).substringBefore("提醒我")
            if (dayWord.containsMatchIn(remaining) || weekday.containsMatchIn(remaining) || calendar.containsMatchIn(remaining) ||
                recurring.containsMatchIn(remaining) || Regex("$NUM(?:个)?(?:小时|分钟|刻钟|天|周|秒)").containsMatchIn(remaining)) {
                return TimeIntent.Clarify("请只写一个间隔，或改用具体日期和时间。")
            }
        }
        if (gap != null) {
            val period = duration(gap)?.takeIf { it in 300_000L..31_536_000_000L }
                ?: return TimeIntent.Clarify("请把定期间隔设在 5 分钟到 365 天之间。")
            return plan(Timing(once = epoch + period, interval = period, pinnedZone = fixed))
        }
        if (rel != null && clocks.isEmpty()) {
            val delay = duration(rel) ?: return TimeIntent.Clarify("请指定有效的提醒间隔。")
            if (delay !in 1_000L..315_360_000_000L) return TimeIntent.Clarify("提醒间隔应在 1 秒至 10 年之间。")
            return plan(Timing(once = epoch + delay, pinnedZone = zone.id))
        }
        val clockMatch = clocks.firstOrNull()
        if (clockMatch == null && idleDays > 0) {
            return plan(Timing(once = epoch + idleDays * 86_400_000L, interval = 86_400_000L))
        }
        if (clockMatch == null) return TimeIntent.Clarify("请补充具体时刻，例如「明天 08:30 提醒我取书」。")
        val part = clockMatch.groupValues[1]
        val hour = number(clockMatch.groupValues[2]) ?: return TimeIntent.Clarify("无法辨认小时，请改用 24 小时制。")
        val minutes = when (val raw = clockMatch.groupValues[3].ifEmpty { clockMatch.groupValues[4] }) {
            "" -> 0
            "一刻" -> 15
            "半" -> 30
            "三刻" -> 45
            else -> number(raw) ?: -1
        }
        if (hour !in 0..23 || minutes !in 0..59 || (part.isNotEmpty() && (hour > 12 || hour == 0 && part != "凌晨")) ||
            (part == "中午" && hour !in 1..3 && hour !in 11..12)) {
            return TimeIntent.Clarify("时间超出有效范围，请用 00:00 到 23:59 之间的时刻。")
        }
        val adjusted = when (part) {
            "下午", "傍晚", "晚上", "晚", "晚间", "夜里" -> if (hour == 12 && part != "下午") return TimeIntent.Clarify("请明确午夜对应的日期，并写成 00:00。") else hour % 12 + 12
            "中午" -> if (hour in 1..3) hour + 12 else hour
            "凌晨" -> hour % 12
            "" -> if (hour in 1..12 && clockMatch.groupValues[3].isEmpty()) return TimeIntent.Clarify("是上午还是下午？请加上时段或用 24 小时制。") else hour
            else -> hour
        }
        val rule = Timing(minute = adjusted * 60 + minutes, pinnedZone = fixed)
        // The reminder may quote earlier writing (e.g. “今天的自己”) after the time clause.
        // Calendar words in that body must not be treated as a second target date.
        val clause = text.substring(0, clockMatch.range.last + 1)
        val prefix = text.substring(0, clockMatch.range.first)
        if (Regex("(?:^|[^0-9])[0-9]{1,3}年|(?:明年|去年|后年|(?<!每)(?<!每个)月底|后周|隔周)").containsMatchIn(prefix) ||
            Regex("星期[089]|周[089]|\\d[:：]\\d").containsMatchIn(prefix)) {
            return TimeIntent.Clarify("请用完整日期或明确的重复规则指定时间。")
        }
        val week = weekday.find(clause)
        val monthly = month.find(clause)
        val date = calendar.find(clause)
        val day = dayWord.find(clause)?.value
        val daily = Regex("每天|每日|每早|每晚|工作日|每周末").findAll(clause).count()
        if (listOf(week, monthly, date, day, rel).count { it != null } + daily > 1 || month.findAll(clause).count() > 1 ||
            weekday.findAll(clause).count() > 1 || dayWord.findAll(clause).count() > 1 || calendar.findAll(clause).count() > 1 ||
            idleDays > 0 && (date != null || day != null || rel != null)) {
            return TimeIntent.Clarify("请只保留一个日期或重复规则。")
        }
        if (monthly != null) {
            val item = monthly.groupValues[1]
            val dom = if (item in setOf("底", "末", "最后一天")) -1 else number(item.dropLast(1))?.takeIf { it in 1..31 }
                ?: return TimeIntent.Clarify("请指定每月 1 至 31 日或最后一天。")
            return plan(rule.copy(monthDay = dom))
        }
        if ("工作日" in clause) return plan(rule.copy(weekdays = (1..5).toSet()))
        if ("每周末" in clause) return plan(rule.copy(weekdays = setOf(6, 7)))
        if (Regex("每天|每日|每早|每晚").containsMatchIn(clause)) return plan(rule.copy(weekdays = (1..7).toSet()))
        val today = localNow.toLocalDate()
        val target = when {
            week != null -> {
                val dow = number(week.groupValues[2]) ?: 7
                val wd = DayOfWeek.of(dow)
                when (week.groupValues[1]) {
                    "每" -> return plan(rule.copy(weekdays = setOf(dow)))
                    "下", "下下", "本", "这" -> today.with(wd).plusWeeks(week.groupValues[1].count { it == '下' }.toLong())
                    else -> today.with(TemporalAdjusters.nextOrSame(wd))
                }
            }
            date != null -> {
                val year = date.groupValues[1].toIntOrNull() ?: today.year
                val m = number(date.groupValues[2]) ?: 0
                val d = number(date.groupValues[3]) ?: 0
                runCatching { LocalDate.of(year, m, d) }.getOrNull() ?: return TimeIntent.Clarify("日期不存在，请核对年月日。")
            }
            day != null -> today.plusDays(when (day) {
                "大后天" -> 3L
                "后天" -> 2L
                "明", "明天", "明日" -> 1L
                else -> 0L
            })
            rel != null -> today.plusDays(number(rel.groupValues[1])?.takeIf { it in 1..3650 }?.toLong()
                ?: return TimeIntent.Clarify("请指定 1 至 3650 天内的日期。"))
            recurring.containsMatchIn(clause) -> return TimeIntent.Clarify("请指定要重复的星期或每月几号。")
            else -> today
        }
        if (idleDays > 0) return plan(rule.copy(weekdays = (1..7).toSet()))
        val wall = target.atTime(LocalTime.of(adjusted, minutes))
        if (zone.rules.getValidOffsets(wall).size != 1) return TimeIntent.Clarify("当地夏令时使此刻不存在或重复，请换一个明确的时间。")
        val instant = wall.atZone(zone).toInstant().toEpochMilli()
        if (instant <= epoch) return TimeIntent.Clarify("这个时间已经过去，请指定未来的日期和时刻。")
        return plan(Timing(once = instant, pinnedZone = zone.id))
    }
}

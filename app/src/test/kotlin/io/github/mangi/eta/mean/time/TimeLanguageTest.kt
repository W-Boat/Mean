package io.github.mangi.eta.mean.time

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeLanguageTest {
    private val now = ZonedDateTime.parse("2026-12-13T01:08:51+08:00[Asia/Shanghai]")
    private val epoch = now.toInstant().toEpochMilli()
    private fun parse(input: String) = TimeLanguage.parse(input, now)
    private fun plan(input: String) = parse(input) as TimeIntent.Plan
    private fun at(input: String) = plan(input).timing.next(epoch, now.zone)
    private fun local(iso: String) = java.time.LocalDateTime.parse(iso).atZone(now.zone).toInstant().toEpochMilli()

    @Test fun oneShotAndWeekBoundary() {
        val task = plan("明天早上八点提醒我去拿快递")
        assertEquals("去拿快递", task.words)
        assertEquals(false, task.agent)
        assertEquals(local("2026-12-14T08:00"), task.timing.next(epoch, now.zone))
        assertNull(task.timing.next(local("2026-12-14T08:00"), now.zone))
        assertEquals(local("2026-12-19T21:00"), at("下周六晚上九点，把这篇文章重新拿给我看看。到时候，问问我还认不认同今天的自己。"))
        assertEquals(local("2026-12-13T22:30"), at("今晚十点半提醒我散步"))
        assertEquals(local("2026-12-14T08:15"), at("明天上午八点一刻提醒我看邮件"))
        assertEquals(local("2026-12-15T17:45"), at("后天下午五点三刻提醒我出门"))
        assertEquals(local("2027-01-02T08:30"), at("2027-01-02 08:30 提醒我取书"))
    }

    @Test fun relativeAndIntervalsStayAnchored() {
        assertEquals(epoch + 1800000L, at("半小时后提醒我休息"))
        assertEquals(epoch + 3 * 86400000L, at("三天之后再来问问我"))
        val rule = plan("每隔两个小时提醒我喝水").timing
        assertEquals(epoch + 2 * 3600000L, rule.next(epoch))
        assertEquals(epoch + 8 * 3600000L, rule.next(epoch + 7 * 3600000L + 345L))
        assertTrue(parse("每隔两分钟提醒我看表") is TimeIntent.Clarify)
    }

    @Test fun calendarRecurrenceUsesTheNextActualDate() {
        assertEquals(local("2026-12-14T08:30"), at("每个工作日早上八点半提醒我出门"))
        assertEquals(local("2026-12-13T23:00"), at("每晚十一点提醒我睡觉"))
        assertEquals(local("2026-12-13T21:00"), at("每周日晚上九点帮我整理这周写过的小说"))
        val last = plan("每个月最后一天 20:00 帮我总结笔记").timing
        assertEquals(local("2026-12-31T20:00"), last.next(epoch, now.zone))
        assertEquals(local("2028-02-29T20:00"), last.next(local("2028-02-01T14:00"), now.zone))
        val thirtyFirst = plan("每月31号 15:30 提醒我取书").timing
        assertEquals(local("2027-03-31T15:30"), thirtyFirst.next(local("2027-01-31T15:31"), now.zone))
    }

    @Test fun rejectQuotedOrAmbiguousCommands() {
        listOf("“明天早上八点提醒我”，她轻声说。", "她说：\"明天 08:00 提醒我\"", "> 每天 08:00 提醒我准备", "明天想去爬山。",
            "不要明天提醒我", "如何设置定时任务", "取消今天的提醒", "如果我说明天提醒我，你会怎么办？",
            "作者写道：明天 08:30 提醒我取书。", "把“明天 08:00 提醒我”改写为一句话。")
            .forEach { assertEquals(it, TimeIntent.None, parse(it)) }
        listOf("明天八点提醒我取书", "明天提醒我去散步", "明天 08:61 提醒我", "2027年2月29日 08:30 提醒我买票",
            "明天 08:30 或者 10:00 提醒我取件", "今天 00:00 提醒我开会", "明天晚上十二点提醒我交报告",
            "明天 09:00 帮我付款", "每周 08:00 帮我整理新书", "明天 24:00 提醒我开会", "5分钟后或10分钟后提醒我取件")
            .forEach { assertTrue(it, parse(it) is TimeIntent.Clarify) }
    }

    @Test fun ordinaryRemindersStayLocalEvenIfTheirWordsDescribeAnExternalAction() {
        assertEquals(false, plan("明天 10:00 提醒我给妈妈转账").agent)
        assertEquals(false, plan("今天 11:00 提醒我整理笔记").agent)
        val report = plan("每天早上八点帮我看看昨天的 AI 研究")
        assertEquals(true, report.agent)
        val changed = plan("每隔一天检查这个开源项目，只有重要更新才提醒我")
        assertTrue(changed.agent && changed.onlyChanges)
        val idle = plan("如果我连续三天都没有继续写这本小说，就提醒我一下。")
        assertEquals(3, idle.idleDays)
        assertEquals(false, idle.agent)
    }

    @Test fun springGapAndAutumnOverlapCannotSilentlyScheduleAnAmbiguousInstant() {
        val ny = ZoneId.of("America/New_York")
        val winter = now.withZoneSameInstant(ny)
        for (date in listOf("2027-03-14 02:30", "2027-11-07 01:30")) {
            assertTrue(TimeLanguage.parse("$date 提醒我取书", winter) is TimeIntent.Clarify)
        }
        val repeated = Timing(minute = 90, weekdays = (1..7).toSet())
        val first = ZonedDateTime.parse("2027-11-07T01:30:00-04:00[America/New_York]")
        assertEquals(first.plusDays(1).toInstant().toEpochMilli(), repeated.next(first.toInstant().toEpochMilli(), ny))
    }

    @Test fun ambiguousIntervalsAndMixedCalendarRulesNeverChooseAnArbitraryTrigger() {
        listOf("明天半小时后提醒我洗衣", "每隔10分钟每隔20分钟提醒我记录", "1小时30分钟后提醒我出门",
            "每天每周末 08:30 提醒我读书", "每天每月1号 09:00 提醒我开会", "下午零点提醒我散步",
            "1.5小时后提醒我起身", "-5分钟后提醒我出门", "明年2月3日 10:00 提醒我整理",
            "巴黎时间明天 18:00 提醒我出发", "每周三 08:00 提醒我。", "0天后 09:00 提醒我去读书")
            .forEach { assertTrue(it, parse(it) is TimeIntent.Clarify) }
    }

    @Test fun editorShorthandStaysLocalAndTheTimePickerProducesAnExactDate() {
        assertEquals("明天早上八点半 提醒我去取书", reminderText("明天早上八点半去取书"))
        assertEquals("明天早上八点不要提醒我", reminderText("明天早上八点不要提醒我"))
        assertEquals(local("2026-12-16T08:00"), at("每周三 08:00 提醒我取书"))
        assertEquals(local("2026-12-31T20:00"), at("每月底 20:00 提醒我查账"))
        assertEquals(local("2027-02-24T13:45"), at("2027年2月24日 13:45 提醒我散步"))
        assertEquals("Asia/Tokyo", plan("东京时间明天 13:45 提醒我散步").timing.pinnedZone)
    }
}

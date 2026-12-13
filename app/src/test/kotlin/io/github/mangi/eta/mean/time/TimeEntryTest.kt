package io.github.mangi.eta.mean.time

import io.github.mangi.eta.mean.Paper
import java.time.ZoneId
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeEntryTest {
    private val draft = TimeEntry(paperId = "paper", revision = 37, book = "春天", original = "明天 08:00 提醒我读文章",
        words = "读文章", timing = Timing(once = 40_000L), agent = false, created = 0, next = 40_000L)

    @Test fun claimingAdvancesBeforePostingAndSurvivesRestart() {
        assertNull(draft.claim(39_999L))
        val claimed = requireNotNull(draft.claim(40_000L))
        assertTrue(claimed.running)
        val restored = Json.decodeFromString<TimeEntry>(Json.encodeToString(claimed))
        assertEquals(draft.revision, restored.revision)
        assertNull(restored.claim(41_000L))
        val complete = restored.updateRun(restored.history.first().id) { it.copy(running = false, saved = true) }
        assertTrue(complete.done)
        assertFalse(complete.history.first().posted)
    }

    @Test fun lateOrOverlappingOccurrencesAreSkipped() {
        val every = draft.copy(timing = Timing(once = 40000L, interval = 300000L))
        val late = requireNotNull(every.claim(4 * 3600000L))
        assertFalse(late.running)
        assertFalse(requireNotNull(every.copy(catchUp = false).claim(105_000L)).running)
        assertTrue(requireNotNull(every.claim(105_000L)).running)
        assertTrue(requireNotNull(late.next) > 4 * 3600000L)
        val first = requireNotNull(every.claim(40000L))
        val overlap = requireNotNull(first.claim(340000L))
        assertFalse(overlap.history.first().running)
        assertTrue(overlap.history.last().running)
        assertNull(overlap.claim(340000L))
    }

    @Test fun noExecutionWithoutAnActiveApproval() {
        assertNull(draft.copy(paused = true).claim(40000L))
        assertNull(draft.copy(agent = true).claim(40000L))
        assertTrue(requireNotNull(draft.copy(agent = true, approved = true).claim(40000L)).running)
    }

    @Test fun idleConditionUsesMostRecentWritingAndDoesNotRepeatForTheSameSource() {
        val idle = draft.copy(idleDays = 3)
        val now = 5 * 86_400_000L
        assertFalse(idle.inactiveSince(now - 1000L, now))
        assertTrue(idle.inactiveSince(300L, now))
        assertFalse(idle.copy(lastIdleSource = 300L).inactiveSince(300L, now))
    }

    @Test fun snoozingDoesNotRescheduleTheUnderlyingAgent() {
        val attached = draft.copy(next = null, snoozeAt = 600_000L, snoozeSource = "receipt")
        val repeated = requireNotNull(attached.claim(600_000L))
        assertNull(repeated.next)
        assertNull(repeated.snoozeAt)
        assertEquals("receipt", repeated.snoozeSource)
        assertNull(repeated.claim(600_000L))
    }

    @Test fun changingTimezoneKeepsAbsoluteAndMovesFloatingRules() {
        val east = ZoneId.of("Asia/Shanghai")
        val west = ZoneId.of("America/New_York")
        assertEquals(draft, draft.resync(1, west, true))
        val floating = Timing(minute = 720, weekdays = (1..7).toSet())
        val shifted = draft.copy(timing = floating, next = floating.next(1, east)).resync(1, west, true)
        assertEquals(floating.next(1, west), shifted.next)
        assertFalse(shifted.next == floating.next(1, east))
        val pinned = floating.copy(pinnedZone = east.id)
        assertEquals(pinned.next(1, east), pinned.next(1, west))
    }

    @Test fun privateEditsAndDisabledLearningCanNeverEnterScheduledMaterial() {
        val now = java.time.Instant.parse("2026-12-20T11:00:00Z").toEpochMilli()
        val oneDay = 86_400_000L
        val candidate = Paper(id = draft.paperId, updatedAt = now, text = "本篇最新内容", book = draft.book)
        val papers = listOf(candidate,
            candidate.copy(id = "private", privateEdits = true), candidate.copy(id = "no-learning", learning = false),
            candidate.copy(id = "other", book = "另一部", updatedAt = now - oneDay),
            candidate.copy(id = "old", updatedAt = now - oneDay * 9),
            candidate.copy(id = "previous-month", updatedAt = now - oneDay * 30))
        fun ids(scope: TimeSource) = TimeMaterial.selected(draft.copy(source = scope), papers, now, ZoneId.of("UTC")).map { it.id }
        assertTrue(ids(TimeSource.NONE).isEmpty())
        assertTrue(ids(TimeSource.SNAPSHOT).isEmpty())
        assertEquals(listOf("paper"), ids(TimeSource.WEEK))
        assertEquals(listOf("paper"), ids(TimeSource.LATEST))
        assertEquals(listOf("paper", "other", "old"), ids(TimeSource.MONTH))
        val pinned = draft.copy(source = TimeSource.SNAPSHOT, snapshotAllowed = true)
        val loaded = TimeMaterial.selected(pinned, papers, now)
        val body = TimeMaterial.excerpts(pinned, loaded, "原文").single()
        assertTrue("原文" in body && "本篇最新内容" !in body)
        assertTrue(TimeMaterial.selected(pinned, listOf(candidate.copy(privateEdits = true)), now).isEmpty())
    }

    @Test fun westboundClockChangeAndRollbackCannotRepeatTheSameCalendarDay() {
        val east = ZoneId.of("Asia/Shanghai")
        val west = ZoneId.of("America/New_York")
        val morning = java.time.LocalDate.of(2026, 12, 14).atTime(8, 0)
        val first = morning.atZone(east).toInstant().toEpochMilli()
        val rule = Timing(minute = 480, weekdays = (1..7).toSet())
        val pending = draft.copy(timing = rule, next = first)
        val claimed = requireNotNull(pending.claim(first, east))
        val restored = Json.decodeFromString<TimeEntry>(Json.encodeToString(claimed))
        val expected = morning.plusDays(1).atZone(west).toInstant().toEpochMilli()
        assertEquals(expected, restored.resync(first, west, true).next)
        assertEquals(expected, restored.nextAfter(first - 1, west))
        val duplicate = requireNotNull(restored.copy(next = first).claim(first, east))
        assertEquals(restored.history, duplicate.history)
        assertTrue(requireNotNull(duplicate.next) > first)
    }

    @Test fun delayedSnoozeAndScheduledRunStayDistinctAndASimultaneousAlarmRunsOnlyOnce() {
        val pending = draft.copy(agent = true, approved = true, snoozeAt = 39_000L, snoozeSource = "old")
        val snooze = requireNotNull(pending.claim(40_000L))
        assertTrue(snooze.history.first().snoozed)
        assertEquals(40_000L, snooze.next)
        val regular = requireNotNull(snooze.updateRun(snooze.history.first().id) { it.copy(running = false) }.claim(40_001L))
        assertFalse(regular.history.first().snoozed)
        assertNull(regular.claim(40_002L))
        val same = requireNotNull(pending.copy(snoozeAt = 40_000L).claim(40_000L))
        assertFalse(same.history.single().snoozed)
        assertNull(same.snoozeAt)
    }

    @Test fun exactReceiptAndScopeNeverFallThroughToAnotherResultOrGrant() {
        val ref = TimeReference("paper", 4L)
        val run = TimeRecord(due = 1, started = 1, running = false, saved = true, digest = "result", grantId = "grant",
            references = listOf(ref))
        val task = draft.copy(history = listOf(run), grantId = "grant", onlyChanges = true)
        assertEquals(run, task.receipt(null))
        assertNull(task.receipt("expired"))
        assertEquals(run, TimeMaterial.previous(task, listOf(ref)))
        assertNull(TimeMaterial.previous(task.copy(grantId = "revoked"), listOf(ref)))
        assertNull(TimeMaterial.previous(task, emptyList()))
        assertNull(TimeMaterial.previous(task, listOf(ref.copy(revision = 5))))
    }

    @Test fun weeklyResearchExcludesOtherBranchesAndLaterChapters() {
        val paper = Paper(text = "本章", book = draft.book, chapter = 2, updatedAt = 1000L, branch = "雪")
        val task = draft.copy(source = TimeSource.WEEK, chapter = 2, branch = "雪")
        val rows = listOf(paper, paper.copy(id = "later", chapter = 3), paper.copy(id = "main", branch = ""))
        val selected = TimeMaterial.selected(task, rows, 2000L, ZoneId.of("UTC"))
        assertEquals(listOf(paper), selected)
        assertEquals(listOf(TimeReference(paper.id, paper.revision)), TimeMaterial.references(task, selected, null))
    }

    @Test fun overviewSeparatesApprovalFailuresPausedAndHistoryWhileSortingUpcomingTimes() {
        val rows = listOf(draft.copy(id = "paused", paused = true), draft.copy(id = "history", next = null),
            draft.copy(id = "failed", failures = 1), draft.copy(id = "review", agent = true),
            draft.copy(id = "later"), draft.copy(id = "first", next = 2))
        val groups = taskGroups(rows, java.time.LocalDate.ofEpochDay(0), ZoneId.of("UTC"))
        assertEquals(listOf("今天", "待授权", "执行失败", "已暂停", "历史"), groups.keys.toList())
        assertEquals(listOf("first", "later"), groups.getValue("今天").map { it.id })
    }

    @Test fun cancellingStopsCurrentAndFutureWorkWithoutWipingTheReceipt() {
        val active = requireNotNull(draft.copy(agent = true, approved = true, approvalKey = "key", grantId = "grant",
            snoozeAt = 90_000L).claim(40_000L))
        val stopped = active.cancel()
        assertEquals(stopped, stopped.cancel())
        assertEquals(active.history.single().id, stopped.history.single().id)
        assertFalse(stopped.running || stopped.approved)
        assertTrue(stopped.cancelled && stopped.approvalKey.isEmpty())
        assertNull(stopped.claim(90_000L))
    }

    @Test fun duplicateOrOlderNotificationActionsCannotReplaceThePendingSnooze() {
        val first = TimeRecord(due = 1, started = 1, running = false, saved = true)
        val second = TimeRecord(due = 2, started = 2, running = false, saved = true)
        val task = draft.copy(history = listOf(second, first))
        val delayed = requireNotNull(task.respond(second.id, true, 2L))
        assertEquals(600_002L, delayed.snoozeAt)
        assertNull(delayed.respond(first.id, true, 3L))
        assertNull(delayed.respond(second.id, true, 4L))
        assertNull(delayed.respond(second.id, false, 4L))
        assertEquals(second.id, delayed.respond(first.id, false, 5L)?.snoozeSource)
    }
}

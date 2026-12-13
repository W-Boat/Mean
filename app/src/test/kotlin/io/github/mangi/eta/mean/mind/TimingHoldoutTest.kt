package io.github.mangi.eta.mean.mind

import io.github.mangi.eta.mean.Paper
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic mechanism check only. One observation is a whole pause, not each
 * timer tick. Even an unsolicited caret counts as a disturbance. A hit requires
 * a dispatchable answer or completion, never just a cursor. No provider is used. */
class TimingHoldoutTest {
    private val firstDay = LocalDate.of(2025, 3, 3)
    private val split = 6
    private val profiles = listOf(Scene.THOUGHT, Scene.FEELING, Scene.OPEN, Scene.NOTE)
    private val topics = listOf("窗台", "灯塔", "长椅", "车站", "庭院", "码头", "山谷", "树林", "河岸", "钟楼")

    private fun timestamp(day: Int, slot: Int): Long = firstDay.plusDays(day.toLong()).atTime(8, 0)
        .plusMinutes(12L * slot).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** The same surface forms are used across profiles with opposing preferences.
     * Later dates introduce new vocabulary. No instructions or labels in Paper. */
    private fun manuscript(actor: Int, day: Int, slot: Int, scene: Scene): Paper {
        val place = topics[day]
        val time = listOf("清晨", "午后", "入夜", "黄昏", "雨后")[(slot + day) % 5]
        val text = when (scene) {
            Scene.THOUGHT -> "我在想，${time}的${place}会改变一个人的记忆。"
            Scene.FEELING -> "我今天有点想家。${time}的${place}很安静。"
            Scene.OPEN -> "他从${place}走来，在${time}停住脚步，因为"
            Scene.NOTE -> "${time}在${place}见到三只白鸟。"
            Scene.QUESTION -> "为什么${time}的${place}看起来更远了？"
            else -> error("Unsupported synthetic scene")
        }
        return Paper(id = "writer-$actor-$day", revision = slot.toLong(), text = text,
            selection = text.length, createdAt = timestamp(day, 0), updatedAt = timestamp(day, slot))
    }

    private fun train(actor: Int): MindState {
        var history = MindState(ready = true)
        for (day in 0 until split) {
            history = history.today(firstDay.plusDays(day.toLong()).toEpochDay())
            for (slot in 0 until 24) {
                val scene = profiles[(slot + day) % profiles.size]
                val paper = manuscript(actor, day, slot, scene)
                val at = timestamp(day, slot)
                val pause = 8_000L + (slot + actor) % 4 * 1_000L
                val pace = 1 + (day + actor) % 3
                val preferred = scene == profiles[actor]
                // Early mistakes also occur in a preferred context. Conversely,
                // the author occasionally invites help outside the usual genre.
                // End every scene with a deliberate invitation so the holdout
                // tests learned suppression, not a lingering refusal cooldown.
                val rejected = if (preferred) day == 0 && slot < 8 else slot < 20
                val prefix = if (scene == Scene.OPEN) "@+" else "@!"
                val asked = inferMind(history, paper, pause, prefix, "请给一个角度", now = at, pace = pace, submitted = true)
                val event = requireNotNull(asked.sample)
                assertTrue(event.explicit && event.timingEligible)
                assertEquals(scene, event.features.scene)
                // A different control and instruction must not change the frozen predictors.
                val alternate = inferMind(history, paper, pause, "@@", "只写一句", now = at, pace = pace, submitted = true)
                assertEquals(event.features, requireNotNull(alternate.sample).features)
                history = history.append(event)
                if (rejected) history = history.vote(FeedbackEvent(event.id, MindFeedback.DISMISS, at + 2_000), "")
            }
        }
        val boundary = timestamp(split, 0)
        assertTrue(history.encounters.all { it.at < boundary && it.day < localDay(boundary) })
        assertTrue(history.feedback.all { it.at < boundary })
        assertTrue(history.encounters.all { it.paper.startsWith("writer-$actor-") })
        profiles.forEach { scene ->
            val features = history.encounters.last { it.features.scene == scene }.features
            val prediction = history.predict(features, boundary)
            assertTrue(prediction.calibrated && prediction.restrained.isEmpty())
        }
        return history
    }

    private class Counts {
        var eligible = 0
        var disturbances = 0
        var wanted = 0
        var hits = 0
        var questionHits = 0
        var requests = 0
        var missed = 0
        var withdrawals = 0
        var recovered = 0
        var quietLeaks = 0
        var mutedLeaks = 0

        private fun percent(n: Int, d: Int) = String.format(Locale.ROOT, "%.3f", n * 100.0 / d)

        fun report(actor: String) {
            println("MEAN_TIMING_HOLDOUT actor=$actor synthetic=true trainDays=6 holdoutDays=4 " +
                "eligible=$eligible disturbances=$disturbances falsePer100=${percent(disturbances, eligible)} " +
                "wanted=$wanted hits=$hits hitPct=${percent(hits, wanted)} questionHits=$questionHits " +
                "questionPct=${percent(questionHits, wanted)} requests=$requests missed=$missed " +
                "withdrawals=$withdrawals recovered=$recovered recoveryPct=${percent(recovered, withdrawals)} " +
                "quietChecks=$eligible quietLeaks=$quietLeaks mutedChecks=$eligible mutedLeaks=$mutedLeaks")
        }

        fun checkThresholds() {
            assertTrue(eligible >= 100 && wanted > 0 && wanted < eligible)
            assertTrue("More than two interruptions per hundred pauses", disturbances * 100 <= eligible * 2)
            assertTrue("Must beat the question-mark rule on the same targets", hits > questionHits && questionHits > 0)
            assertEquals(wanted, requests)
            assertEquals(0, missed)
            assertTrue(withdrawals > 0)
            assertEquals(withdrawals, recovered)
            assertEquals(0, quietLeaks)
            assertEquals(0, mutedLeaks)
        }
    }

    private fun MindDecision.leaks() = action != MindAction.SILENT || explicit || sample != null ||
        prompt.isNotBlank() || memoryIds.isNotEmpty() || learning

    // Branch the history just for this counterfactual. A no-op retraction cannot
    // earn credit: an actual refusal must first suppress a previously eligible response.
    private fun withdrawal(history: MindState, paper: Paper, prior: MindDecision, pause: Long, pace: Int, at: Long): Boolean {
        val sample = requireNotNull(prior.sample)
        val shown = history.append(sample)
        val veto = FeedbackEvent(sample.id, MindFeedback.DISMISS, at + 1_000)
        val rejected = shown.vote(veto, "")
        val next = paper.copy(revision = paper.revision + 1)
        val checkAt = at + 30_000L
        fun replay(state: MindState) = inferMind(state, next, pause, now = checkAt, pace = pace)
        val expected = replay(shown)
        val restored = rejected.retract(veto.id)
        val actual = replay(restored)
        return replay(rejected).action == MindAction.SILENT && restored == shown &&
            shown.permitsDecision(expected, next, checkAt) && actual.action == expected.action &&
            actual.intent == expected.intent && actual.sample?.probability == expected.sample?.probability
    }

    @Test fun frozenHistoryPredictsLaterWritingDaysBeforeSeeingAnyResponse() {
        val total = Counts()
        val rows = profiles.indices.map { actor ->
            val history = train(actor)
            val stats = Counts()
            val counters = listOf(stats, total)
            val scenes = profiles + Scene.QUESTION
            for (day in split until topics.size) {
                // No updates from the evaluation days, including the explicit
                // requests and temporary withdrawal probes below.
                val frozen = history.today(firstDay.plusDays(day.toLong()).toEpochDay())
                for (slot in 0 until 40) {
                    val scene = scenes[(day + slot) % scenes.size]
                    val paper = manuscript(actor, day, slot, scene)
                    val at = timestamp(day, slot)
                    val pace = 1 + (day + slot + actor) % 3
                    val pause = listOf(3_000L, 8_000L, 15_000L, 24_000L)[(day + slot) % 4]
                    val result = inferMind(frozen, paper, pause, now = at, pace = pace)
                    assertFalse(result.explicit)
                    assertEquals(scene, result.scene)
                    val answered = frozen.permitsDecision(result, paper, at)
                    val baseline = paper.text.endsWith('?') || paper.text.endsWith('？')
                    val quiet = inferMind(frozen.copy(quiet = true), paper, pause, now = at, pace = pace)
                    val disabled = inferMind(frozen.copy(muted = setOf(scene)), paper, pause, now = at, pace = pace)

                    // Score only after prediction. Once per author a real question
                    // is for the author's own reflection. Short pauses stay in the
                    // denominator even when the predictor has not acted yet.
                    val wantsReply = scene == profiles[actor] || scene == Scene.QUESTION && !(day == split && slot < 5)
                    counters.forEach {
                        it.eligible++
                        if (quiet.leaks()) it.quietLeaks++
                        if (disabled.leaks()) it.mutedLeaks++
                        if (!wantsReply && result.action != MindAction.SILENT) it.disturbances++
                    }
                    if (!wantsReply) continue
                    val requestTime = at + 45_000
                    val manual = inferMind(frozen, paper, pause, "@", "说说你的看法", now = requestTime,
                        pace = pace, manual = true, submitted = true)
                    val missed = !manual.explicit || !frozen.permitsDecision(manual, paper, requestTime)
                    val recovered = answered && withdrawal(frozen, paper, result, pause, pace, at)
                    counters.forEach {
                        it.wanted++
                        if (baseline) it.questionHits++
                        if (answered) it.hits++
                        it.requests++
                        if (missed) it.missed++
                        if (answered) it.withdrawals++
                        if (recovered) it.recovered++
                    }
                }
            }
            stats.report("writer-$actor")
            stats
        }
        total.report("all")
        rows.forEach { it.checkThresholds() }
        total.checkThresholds()
    }
}

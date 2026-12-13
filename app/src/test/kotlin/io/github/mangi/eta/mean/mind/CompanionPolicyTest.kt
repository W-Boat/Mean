package io.github.mangi.eta.mean.mind

import io.github.mangi.eta.mean.Origin
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionPolicyTest {
    private val now = 1_765_000_000_000L
    private val doc = page("她没吭声。", book = "合成车窗").copy(chapter = 3, branch = "支线")
    private val example = requireNotNull(inferMind(available, doc, 8000, "@+", "接一句短的", now = now).sample)

    @Test fun mappedSuffixIsConsumedOnceAndCannotGrantCapabilities() {
        val state = available.copy(alias = "◇", bindings = mapOf("@!" to MindIntent.CONTINUE, "@+" to MindIntent.EXECUTE))
        assertEquals(MindIntent.MIRROR, wakeAt("◇◇", 2, state)?.intent)
        assertEquals(Wake(0, 2, "@!", MindIntent.CONTINUE), wakeAt("◇！", 2, state))
        assertEquals(MindIntent.CONTINUE, wakeAt("△！", 2, state.copy(alias = "△"))?.intent)
        assertFalse(validWakeAlias("++"))
        assertFalse(validWakeAlias("#"))
        assertEquals(MindIntent.CONTINUE, inferMind(state, doc, symbol = "@!", instruction = "再写几字").intent)
        assertEquals(MindAction.CURSOR, inferMind(state, doc, symbol = "@+", instruction = "打开", submitted = false).action)
        assertEquals(MindIntent.DISCUSS, inferMind(state, doc, symbol = "@+", instruction = "打开").intent)
        assertEquals(MindIntent.EXECUTE, inferMind(state, doc, symbol = "@+", instruction = "打开", allowCommands = true).intent)
        listOf("\\◇", "她说：\n◇", "“还没说完\n◇", "https://example.test/@", "邮箱a@", "    @+", "```\n◇！").forEach {
            assertNull(it, wakeAt(it, it.length, state))
        }
        assertTrue(runCatching { state.copy(bindings = mapOf("@" to MindIntent.SCHEDULE)).validated() }.isFailure)
    }

    @Test fun singleTurnNarrowingDoesNotPersistOrLeakIntoTheNextRequest() {
        val policy = available.add(memoryFrom(doc, "偏好短句", Kind.PREFERENCE, Reach.PAGE, today))
        fun submit(text: String) = inferMind(policy, doc, symbol = "@", instruction = text, allowCommands = true)
        val noMemory = submit("这次不要引用记忆，接一句。")
        assertTrue(noMemory.memoryIds.isEmpty())
        assertFalse(noMemory.prompt.contains("偏好短句"))
        assertNull(submit("这次不要学习，接一句。").sample)
        val next = submit("接一句。")
        assertEquals(1, next.memoryIds.size)
        assertTrue(next.sample != null)
    }

    @Test fun onlySafeTextMayContributeToThePersonalVoice() {
        val mine = "我在风里等了很久。我开始数灯塔发出的每一束光。今天是第七天，海边还是没有人。"
        val mixed = page("$mine\n今天不下雨。")
        assertNull(voiceOf(mixed.copy(origins = listOf(Origin(0, mine.length, "clipboard")))))
        assertNull(voiceOf(page("『$mine』")))
        assertNull(voiceOf(page("翻译$mine")))
        val privateState = available.copy(quiet = true)
        assertEquals(privateState, privateState.append(example))
        assertEquals(MindAction.SILENT, inferMind(privateState, doc, 90_000).action)
        val once = inferMind(privateState, doc, symbol = "@", instruction = "这次只说一句")
        assertNull(once.sample)
        assertTrue(once.memoryIds.isEmpty())
        assertFalse(once.prompt.contains(privateState.name))
        assertEquals(MindAction.SILENT, inferMind(available, doc.copy(privateEdits = true), 90_000).action)
    }

    @Test fun coldStartRequiresTwentyAcrossThreeDaysAndBothLabels() {
        val history = (0..29).map { i ->
            val at = now - (30 - i) * 14_400_000L
            example.copy(id = "r$i", at = at, day = localDay(at))
        }
        val trained = available.copy(encounters = history).vote(FeedbackEvent("r0", MindFeedback.DISMISS, history.first().at), "")
        val f = example.features
        assertFalse(trained.copy(encounters = history.take(19)).predict(f, now).calibrated)
        assertFalse(trained.copy(encounters = history.map { it.copy(day = today) }).predict(f, now).calibrated)
        assertFalse(trained.copy(feedback = emptyList()).predict(f, now).calibrated)
        assertTrue(trained.predict(f, now).calibrated)
        assertFalse(trained.predict(f.copy(chapter = 2), now).calibrated)
        assertFalse(trained.predict(f.copy(branch = "主线"), now).calibrated)
        assertEquals(setOf(Scene.PROSE), trained.copy(muted = setOf(Scene.PROSE)).resetLearning().muted)
        assertEquals(MindAction.CURSOR, inferMind(trained, doc, 8000, now = now).action)
        val offer = inferMind(trained, doc, 15_000, now = now)
        assertEquals(MindAction.SUGGEST, offer.action)
        assertEquals(MindAction.SILENT, inferMind(trained, doc, 30_000, shownStamp = offer.stamp, now = now).action)
        assertEquals(MindAction.SUGGEST, inferMind(trained, doc.copy(revision = 1), 30_000, shownStamp = offer.stamp, now = now).action)
        val untrained = page("她一直等在窗口的另一边")
        for (pause in Rhythm.NATURAL.checkpoints()) {
            assertEquals(inferMind(available.copy(presence = Presence.PARTNER), untrained, pause).action,
                inferMind(available.copy(presence = Presence.ACTIVE), untrained, pause).action)
        }
    }

    @Test fun guidanceIsScopedRevocableAndNeverEnablesTools() {
        val state = available.describe(doc, Reach.PERSONAL, "尽量用短句")
            .describe(doc, Reach.BOOK, "保留人物口吻").describe(doc, Reach.PAGE, "只写景物")
        val decision = inferMind(state, doc, symbol = "@+", instruction = "接一句", now = now)
        assertEquals(3, decision.descriptionIds.size)
        assertTrue(decision.prompt.indexOf("只写景物") < decision.prompt.indexOf("尽量用短句"))
        assertEquals(listOf("尽量用短句"), state.descriptions(doc.copy(branch = "另一条线")).map { it.text })
        assertEquals(listOf("尽量用短句"), state.descriptions(doc.copy(chapter = 1)).map { it.text })
        assertTrue(state.permitsDecision(decision, doc, now))
        assertFalse(state.describe(doc, Reach.PAGE, "").permitsDecision(decision, doc, now))
        assertFalse(state.permitsDecision(decision, doc.copy(branch = "另一条线"), now))
        assertTrue(state.forgetPage(doc.id).guidance.isEmpty())
        val sensitive = inferMind(state, doc, symbol = "@", instruction = "记住我的验证码为合成数据", allowCommands = true)
        assertTrue(applyLocalCommand(state, sensitive).first.memories.isEmpty())
    }

    @Test fun moodNeedsConsistentSignalsAndDecaysWithoutMidnightRotation() {
        val events = (1..3).map { example.copy(id = "vote$it", at = now - it * 1000, intent = MindIntent.COMPANION) }
        val initial = available.append(events.first()).withMood(doc.id, now)
        assertEquals("平静", initial.mood)
        val warm = available.copy(encounters = events).withMood(doc.id, now)
        assertEquals("温柔", warm.mood)
        assertEquals("温柔", warm.today(today + 1).mood)
        assertEquals("平静", warm.withMood("其他文稿", now).mood)
        assertEquals("平静", warm.withMood(doc.id, now + 90 * 60_000L).mood)
        assertEquals("平静", warm.resetLearning().mood)
    }

    @Test fun purposeAndFactCorrectionsRoundTripWithoutWritingNewEnumsToV1() {
        val history = available.append(example.copy(explicit = false))
        val corrected = history.vote(FeedbackEvent(example.id, MindFeedback.WRONG_INTENT, now), "")
            .vote(FeedbackEvent(example.id, MindFeedback.WRONG_FACT, now), "")
        assertEquals(0, corrected.predict(example.features, now).examples)
        val encoded = mindJson.encodeToString(corrected)
        assertFalse(encoded.contains("WRONG_INTENT"))
        assertFalse(encoded.contains("WRONG_FACT"))
        val loaded = mindJson.decodeFromString<MindState>(encoded).validated()
        assertEquals(listOf(MindFeedback.WRONG_INTENT, MindFeedback.WRONG_FACT), loaded.feedback.map { it.meaning })
        assertEquals(1, loaded.retract(loaded.feedback.last().id).feedback.size)
    }
}

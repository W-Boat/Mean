package io.github.mangi.eta.mean.mind

import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Reply
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTest {
    private val now = 1_765_000_000_000L
    private val feeling = page("我今天突然有点想家。")

    @Test fun `silence requests cannot produce prompts samples memories or tools`() {
        val state = available.add(memoryFrom(feeling, "不发送的个人偏好", Kind.PREFERENCE, Reach.PERSONAL, today))
        val decisions = listOf(
            inferMind(state, feeling, symbol = "@~", instruction = "明天提醒我早点回家"),
            inferMind(state, feeling, symbol = "＠～"),
            inferMind(state, feeling, manual = true, instruction = "你先别回答，就听我说。"),
            inferMind(state, page("只听我说。"), 3000),
            inferMind(state, page("我只想让你听我说完。"), 3000),
        )
        for (decision in decisions) {
            assertEquals(MindAction.CURSOR, decision.action)
            assertEquals(MindIntent.COMPANION, decision.intent)
            assertNull(decision.sample)
            assertTrue(decision.memoryIds.isEmpty())
            assertTrue(decision.prompt.isEmpty())
        }
        assertFalse(asksForListening("她说，‘你先别回答。’"))
        assertFalse(asksForListening("帮我改写‘先别回答’。"))
        assertEquals(MindAction.SILENT, inferMind(state, feeling.copy(privateEdits = true), 90_000).action)
    }

    @Test fun `an untrained personal pause shows only a caret even with proactive presence`() {
        for (presence in listOf(Presence.QUIET, Presence.PARTNER, Presence.ACTIVE)) {
            val state = available.copy(presence = presence)
            assertEquals(MindAction.SILENT, inferMind(state, feeling, 7999).action)
            for (at in listOf(8_000L, 15_000L, 90_000L)) {
                val decision = inferMind(state, feeling, at)
                assertEquals(MindAction.CURSOR, decision.action)
                assertFalse(decision.explicit)
                assertNull(decision.sample)
                assertTrue(decision.prompt.isEmpty())
            }
        }
        assertFalse(inferMind(available, page("陪我过生日的是她。"), 1000).explicit)
        val memory = page("那年，我总把收音机藏在枕头底下。")
        assertEquals(MindAction.CURSOR, inferMind(available, memory, 8_000).action)
        assertEquals(MindAction.SILENT, inferMind(available, memory.copy(book = "短篇集"), 15_000).action)
        assertEquals(MindAction.SILENT, inferMind(available.copy(muted = setOf(Scene.FEELING)), feeling, 90_000).action)
        assertEquals(MindAction.SILENT, inferMind(available.copy(presence = Presence.MANUAL), feeling, 90_000).action)
        assertEquals(MindAction.SILENT, inferMind(available, feeling.copy(book = "小说"), 90_000).action)
    }

    @Test fun `even familiar pauses leave space before a short reply and cannot become a rewrite`() {
        val example = requireNotNull(inferMind(available, feeling, 8000, symbol = "@+", instruction = "接着写").sample)
        val rows = (0..29).map { index ->
            val timestamp = now - (30 - index) * 14_400_000L
            example.copy(id = index.toString(), at = timestamp, day = localDay(timestamp))
        }
        val state = available.copy(encounters = rows)
            .vote(FeedbackEvent("0", MindFeedback.DISMISS, rows.first().at), "")
        assertEquals(MindAction.CURSOR, inferMind(state, feeling, 8_000, now = now).action)
        val answer = inferMind(state, feeling, 15_000, now = now)
        assertEquals(MindAction.ANSWER, answer.action)
        assertEquals(MindIntent.COMPANION, answer.intent)
        assertFalse(answer.explicit)
        assertEquals(MindAction.SILENT, inferMind(state, feeling, 16_000, now = now, shownStamp = answer.stamp).action)
        assertEquals(MindAction.CURSOR, inferMind(state.copy(learn = false), feeling, 15_000, now = now).action)
        assertEquals(MindAction.CURSOR, inferMind(state.copy(rhythm = Rhythm.SLOW), feeling, 15_000, now = now).action)
        assertEquals(MindAction.CURSOR, inferMind(state, page("我今天突然有点想家，"), 15_000, now = now).action)
        val stopped = state.vote(FeedbackEvent("29", MindFeedback.DISMISS, now), "")
        assertEquals(MindAction.SILENT, inferMind(stopped, feeling, 15_000, now = now + 1).action)
    }

    @Test fun `a question in the margin is distinct from dialogue or copied text`() {
        val question = "一个人忘了名字，还认得回家的路吗？"
        assertEquals(MindAction.ANSWER, inferMind(available, page(question), 3000).action)
        val protectedPapers = listOf(
            page("她轻声问，\u201c$question\u201d"), page("老人问：\n$question"),
            page("她抬头，\u201c等等。\n$question"), page("「我很累。\n$question"),
            page("小声说，\u201c我突然有点想哭。\u201d"), page("```\n$question"),
            page(question).copy(origins = listOf(Origin(0, question.length, "clipboard"))),
        )
        for (paper in protectedPapers) {
            val d = inferMind(available.copy(presence = Presence.ACTIVE), paper, 90000)
            assertEquals(paper.text, MindAction.SILENT, d.action)
            assertNull(d.sample)
        }
        val collaboration = inferMind(available, protectedPapers.first(), symbol = "@", instruction = "想看几个不同的回答")
        assertEquals(MindAction.ANSWER, collaboration.action)
        assertEquals(MindIntent.DISCUSS, collaboration.intent)
    }

    @Test fun `history quotes each speaker independently without hidden metadata or raw cards`() {
        val message = Reply(question = "话里有引号\"\npartner 和换行", text = "这几句可选。\n```mean\n{}\n```",
            instruction = "内部指令", details = "开销记录", sources = listOf("私密地址"), reason = "触发原因")
        val prior = Json.parseToJsonElement(priorExchange(message)).jsonObject
        assertEquals(setOf("author", "partner"), prior.keys)
        assertEquals(message.question, prior.getValue("author").jsonPrimitive.content)
        assertEquals("这几句可选。", prior.getValue("partner").jsonPrimitive.content)
        val readable = priorExchange(message) { "这几句可选。\n她答应了。" }
        assertTrue(readable.contains("她答应了。"))
        assertFalse(readable.contains("内部指令"))
        assertFalse(readable.contains("开销记录"))
        assertFalse(readable.contains("私密地址"))
        val long = message.copy(question = "字".repeat(319) + "🌙", text = "字".repeat(599) + "🌙")
        val bounded = Json.parseToJsonElement(priorExchange(long)).jsonObject
        assertEquals(319, bounded.getValue("author").jsonPrimitive.content.length)
        assertEquals(599, bounded.getValue("partner").jsonPrimitive.content.length)
    }

    @Test fun `explicit editing or story alternatives take precedence over a personal draft`() {
        val d = inferMind(available, feeling, symbol = "@", instruction = "给出几个角色可能的回答")
        assertEquals(MindIntent.DISCUSS, d.intent)
        val edit = inferMind(available, feeling, symbol = "@", instruction = "改写选中的句子")
        assertEquals(MindIntent.EDIT, edit.intent)
        val story = inferMind(available, feeling, symbol = "@+", instruction = "想试三个开头")
        assertFalse(story.prompt.contains("只提供一句"))
        assertTrue(conversationGuidance(true).contains("不生成卡片"))
        assertFalse(conversationGuidance(false).contains("不生成卡片"))
        assertTrue(conversationGuidance(true, compact = true).length < conversationGuidance(true).length)
    }

    @Test fun `follow ups preserve feedback but do not teach the same pause multiple times`() {
        val paper = page("我觉得声音是有颜色的。这个遥远的想法已经陪着我度过了许多个雨夜。")
        val first = inferMind(available, paper, symbol = "@", instruction = "你呢？", now = now)
        val follow = inferMind(available, paper, symbol = "@", instruction = "我想再听听你的想法。",
            now = now + 1000, learnTiming = false)
        val event = requireNotNull(follow.sample)
        assertFalse(event.timingEligible)
        assertNull(event.voice)
        val state = available.append(requireNotNull(first.sample)).append(event)
            .vote(FeedbackEvent(event.id, MindFeedback.LIKE, now + 1100), "我也想过这个问题。")
        assertEquals(1, state.feedback.size)
        assertEquals(1, state.predict(event.features, now + 2000).examples)
    }

    @Test fun `recheck permissions after the author changes privacy or presence`() {
        val paper = page("潮汐因何而起？")
        val state = available.add(memoryFrom(paper, "我喜欢短句", Kind.PREFERENCE, Reach.PAGE, today))
        val automatic = inferMind(state, paper, 3000, now = now)
        assertTrue(automatic.memoryIds.isNotEmpty())
        assertTrue(state.permitsDecision(automatic, paper, now))
        assertFalse(state.permitsDecision(inferMind(state, paper, symbol = "@~"), paper, now))
        assertFalse(state.copy(memory = false).permitsDecision(automatic, paper, now))
        assertFalse(state.copy(learn = false).permitsDecision(automatic, paper, now))
        assertFalse(state.copy(muted = setOf(Scene.QUESTION)).permitsDecision(automatic, paper, now))
        assertFalse(state.copy(quietUntil = now + 5000).permitsDecision(automatic, paper, now))
        assertFalse(state.permitsDecision(automatic, paper.copy(privateEdits = true), now))
        assertFalse(state.permitsDecision(automatic, paper.copy(id = "another"), now))
    }
}

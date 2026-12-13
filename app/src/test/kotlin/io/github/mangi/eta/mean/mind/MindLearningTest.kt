package io.github.mangi.eta.mean.mind

import io.github.mangi.eta.mean.Origin
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MindLearningTest {
    private val now = 1_765_000_000_000L
    private val sample = page("我一直在想，时间能留下什么。", book = "潮汐")
    private fun runAt(index: Int, manual: Boolean = true): Encounter {
        val timestamp = now - 6L * 86400000 + 14_400_000L * index
        val basis = inferMind(available, sample, 8000, "@!", "反驳我", now = timestamp)
        return requireNotNull(basis.sample).copy(id = "run$index", explicit = manual)
    }

    @Test fun `features independent of suffix and private instructions`() {
        val a = inferMind(available, sample, symbol = "@!", instruction = "极长的私人指令", now = now)
        val b = inferMind(available, sample, symbol = "@+", instruction = "继续写", now = now)
        assertEquals(a.sample?.features, b.sample?.features)
        assertFalse(mindJson.encodeToString(Encounter.serializer(), requireNotNull(a.sample)).contains("私人指令"))
        assertFalse(mindJson.encodeToString(Encounter.serializer(), requireNotNull(a.sample)).contains("时间能留下什么"))
        assertNull(inferMind(available, sample.copy(learning = false), symbol = "@!", instruction = "反驳").sample)
        assertNull(inferMind(available.copy(learn = false), sample, symbol = "@+", instruction = "续写").sample)
        val nextLine = sample.copy(text = sample.text + "\n", selection = sample.selection + 1)
        assertEquals(a.sample?.features, inferMind(available, nextLine, symbol = "@!", instruction = "我不同意").sample?.features)
    }

    @Test fun `private paper never auto replies or trains even when a one-shot answer is permitted`() {
        val confidential = page("为什么这里是私密内容？").copy(privateEdits = true)
        val policy = available.copy(character = "人格设定也不要发送").add(memoryFrom(confidential, "很重要的偏好", Kind.PREFERENCE, Reach.PERSONAL, today))
        assertEquals(MindAction.SILENT, inferMind(policy, confidential, 15000).action)
        val once = inferMind(policy, confidential, symbol = "@", instruction = "只回答这次问题", manual = true)
        assertTrue(once.explicit)
        assertEquals(MindAction.ANSWER, once.action)
        assertFalse(once.learning)
        assertNull(once.sample)
        assertTrue(once.memoryIds.isEmpty())
        assertFalse(once.prompt.contains("人格设定"))
    }

    @Test fun `personalized writing requires both kinds of evidence and stays within its book`() {
        val runs = (0..29).map { runAt(it) }
        val oneSided = available.copy(encounters = runs)
        assertFalse(oneSided.predict(runs.last().features, now).calibrated)
        val learned = oneSided.vote(FeedbackEvent("run0", MindFeedback.DISMISS, runs.first().at), "")
        val auto = inferMind(learned, sample, 8000, now = now)
        assertEquals(MindAction.ANSWER, auto.action)
        assertEquals(MindIntent.CHALLENGE, auto.intent)
        assertFalse(auto.explicit)
        assertEquals(MindAction.SILENT, inferMind(learned, sample.copy(book = "异乡"), 8000, now = now).action)
        assertEquals(MindAction.SILENT, inferMind(learned, sample.copy(branch = "B"), 8000, now = now).action)
        val malicious = learned.copy(encounters = runs.map { it.copy(intent = MindIntent.EXECUTE) })
        assertEquals(MindIntent.DISCUSS, inferMind(malicious, sample, 8000, now = now).intent)
        assertEquals(MindAction.SILENT, inferMind(learned.resetLearning(), sample, 8000, now = now).action)
        assertEquals(MindAction.SILENT, inferMind(learned.forgetPage(sample.id), sample, 8000, now = now).action)
    }

    @Test fun `held-out paper replay improves on a question-only policy without sending prohibited prose`() {
        val runs = (0..29).map { runAt(it) }
        val trained = available.copy(encounters = runs).vote(FeedbackEvent("run0", MindFeedback.DISMISS, runs.first().at), "")
        var unsolicited = 0
        var protectedFires = 0
        var wanted = 0
        var questionOnly = 0
        for (i in 1..100) {
            val newId = "held-$i"
            val statement = page("我一直在想，第 $i 天还有什么值得留下。", newId, "潮汐")
            val result = inferMind(trained, statement, 8000, now = now + i)
            if (result.action == MindAction.ANSWER) wanted++
            if (statement.text.endsWith('？')) questionOnly++
            val control = page("今天记录了第 $i 盏灯。", newId, "潮汐")
            if (inferMind(trained, control, 15000, now = now + i).action != MindAction.SILENT) unsolicited++
            val dialogue = page("“第 $i 次了吗？”她问。", newId, "潮汐")
            if (inferMind(trained, dialogue, 15000, now = now + i).action != MindAction.SILENT) protectedFires++
            if (inferMind(trained, statement.copy(privateEdits = true), 15000, now = now + i).action != MindAction.SILENT) protectedFires++
        }
        assertTrue(unsolicited <= 2)
        assertEquals(0, protectedFires)
        assertTrue(wanted > questionOnly)
    }

    @Test fun `changing the latest feedback updates voice yet cannot trigger an action`() {
        val runs = (0..5).map { runAt(it) }
        val state = available.copy(encounters = runs)
        val edited = runs.take(3).fold(state) { s, run ->
            s.vote(FeedbackEvent(run.id, MindFeedback.REWRITE, now, change = "shorter"), "")
        }
        assertTrue(edited.preferences(sample).any { "重点" in it })
        val next = runs.takeLast(3).fold(edited) { s, run ->
            s.vote(FeedbackEvent(run.id, MindFeedback.REWRITE, now, change = "longer"), "")
        }
        assertFalse(next.preferences(sample).any { "重点" in it })
        assertTrue(next.preferences(sample).any { "展开" in it })
        assertFalse(inferMind(next, sample, 8000, now = now).explicit)
        assertTrue(next.preferences(sample.copy(book = "另一本书")).isEmpty())
    }

    @Test fun `ordinary deletion and tone feedback never count as timing rejection`() {
        val runs = listOf(runAt(1, false), runAt(2, false))
        val features = runs.last().features
        val original = available.copy(encounters = runs)
        val untouched = original.vote(FeedbackEvent("run1", MindFeedback.DELETE, now), "")
            .vote(FeedbackEvent("run2", MindFeedback.TOO_LONG, now), "")
        assertEquals(0, untouched.predict(features, now).examples)
        val rejected = untouched.vote(FeedbackEvent("run1", MindFeedback.DISMISS, now), "")
        assertTrue(rejected.predict(features, now + 89000).restrained.isNotBlank())
        assertTrue(rejected.predict(features, now + 91000).restrained.isBlank())
        val twice = rejected.vote(FeedbackEvent("run2", MindFeedback.DISMISS, now + 1), "")
        assertTrue(twice.predict(features, now + 600000).restrained.isNotBlank())
        assertTrue(twice.retract(twice.feedback.last().id).predict(features, now + 600000).restrained.isBlank())
        assertTrue(twice.append(runAt(3).copy(at = now + 30)).predict(features, now + 31).restrained.isBlank())
    }

    @Test fun `sample origin and user prose are distinct`() {
        val text = "我在风里等了很久。我开始数灯塔发出的每一束光。今天是第七天，海边还是没有人。"
        val paper = page(text)
        assertNotNull(voiceOf(paper))
        assertNull(voiceOf(paper.copy(origins = listOf(Origin(0, text.length, "AI")))))
        assertNull(voiceOf(page("“$text”")))
        val event = FeedbackEvent("run1", MindFeedback.SAMPLE, now)
        val revised = available.append(runAt(1)).vote(event, text)
        assertEquals(Kind.SAMPLE, revised.memories.single().kind)
        assertTrue(revised.retract(event.id).memories.isEmpty())
        assertTrue(revised.cancelRun("run1").memories.isEmpty())
    }

    @Test fun `memory commands enforce scope and recall only authorized material`() {
        val doc = page("记住我喜欢安静的文风。", book = "潮汐").copy(chapter = 5)
        val decision = inferMind(available, doc, symbol = "@", instruction = doc.text, allowCommands = true)
        val saved = applyLocalCommand(available, decision).first
        val fact = saved.memories.single()
        assertEquals(Reach.BOOK, fact.reach)
        assertTrue(fact.visible(doc))
        assertFalse(fact.visible(doc.copy(chapter = 4)))
        assertFalse(fact.visible(doc.copy(branch = "另一条线")))
        assertFalse(fact.visible(doc.copy(book = "另一本书")))
        assertTrue(saved.copy(memory = false).relevant(doc, "文风", MindIntent.EDIT).isEmpty())
        assertTrue(saved.relevant(doc.copy(learning = false), "文风", MindIntent.EDIT).isEmpty())
        val changed = saved.add(fact.copy(id = "new", replaces = fact.id, text = "我现在喜欢活跃的表达"))
        assertEquals("new", changed.inScope(doc, today).single().id)
        assertTrue(changed.forget(setOf("new")).memories.isEmpty())
        val paused = applyLocalCommand(saved, inferMind(saved, doc, symbol = "@", instruction = "这段话不要记。", allowCommands = true)).first
        assertTrue(paused.inScope(doc, today).isEmpty())
        assertEquals(1, paused.memories.size)
    }

    @Test fun `mood and optional local reflection persist and respect deletion`() {
        val first = available.copy(echo = true).add(Memory("想见一见没有月亮的海。", sample.id, Kind.FACT,
            Reach.PAGE, today - 1, from = "明确的记忆指令"))
        val once = first.echoFor(sample.id)
        assertEquals(2, once.memories.size)
        assertEquals(once, once.echoFor(sample.id))
        assertEquals(once.mood, once.today(today).mood)
        assertEquals(once.mood, once.copy(fixed = true).today(today + 1).mood)
        assertTrue(once.forget(setOf(once.memories.first().id)).memories.isEmpty())
        assertTrue(once.forgetPage(sample.id).memories.isEmpty())
    }

    @Test fun `encrypted backup authenticates all fields and hides the private copy`() {
        val phrase = "some-test-password".toCharArray()
        val s = available.add(memoryFrom(sample, "仅供合成样本使用的私密记录", Kind.FACT, Reach.PAGE, today))
        val out = ByteArrayOutputStream()
        MindBackup.write(s, phrase, out)
        val bytes = out.toByteArray()
        assertFalse(bytes.decodeToString().contains("私密记录"))
        assertEquals(s, MindBackup.read(phrase, bytes.inputStream()))
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertTrue(runCatching { MindBackup.read(phrase, bytes.inputStream()) }.isFailure)
        assertTrue(runCatching { MindBackup.read(phrase, ByteArray(12).inputStream()) }.isFailure)
    }
}

package io.github.mangi.eta.mean.mind

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MindRecoveryTest {
    private val day = localDay(System.currentTimeMillis())
    private val paper = page("车窗上有两个圆。", "synthetic-window")
    private val entry = memoryFrom(paper, "车窗是故事的起点。", Kind.FACT, Reach.PAGE, day)
    private val original = mindJson.encodeToString(MindState(day = day, memories = listOf(entry)))

    private suspend fun MeanMind.awaitState(predicate: (MindState) -> Boolean) =
        withTimeout(5000L) { state.first(predicate) }

    @Test fun unreadableRecordIsNeverReplacedAndCanBeRetriedMoreThanOnce() = runBlocking {
        val reads = AtomicInteger()
        val writes = AtomicInteger()
        val mind = MeanMind(read = {
            if (reads.incrementAndGet() <= 2) throw IOException("synthetic read failure")
            original
        }, write = { writes.incrementAndGet() })
        val failed = mind.awaitState { !it.ready && it.error.isNotBlank() }
        assertFalse(failed.enabled(paper))
        mind.update { it.copy(name = "不应覆盖原文件") }
        mind.retry()
        mind.awaitState { !it.saving && it.error.isNotBlank() && reads.get() >= 2 }
        assertEquals(0, writes.get())
        mind.retry()
        val opened = mind.awaitState { it.ready && !it.saving }
        assertEquals(entry, opened.memories.single())
        assertTrue(opened.error.isBlank())
        assertEquals("未央", opened.name)
    }

    @Test fun failedWriteKeepsOriginalUntilNewestSnapshotIsDurable() = runBlocking {
        val failWrites = AtomicBoolean(true)
        val record = AtomicReference(original)
        val mind = MeanMind(read = { record.get() }, write = {
            if (failWrites.get()) throw IOException("synthetic low storage")
            record.set(it)
        })
        mind.awaitState { it.ready && !it.saving }
        val correction = entry.copy(id = "corrected", text = "车窗上留下了两道水痕。", replaces = entry.id)
        mind.update { it.add(correction) }
        val failed = mind.awaitState { it.ready && !it.saving && it.error.isNotBlank() }
        assertEquals(original, record.get())
        assertEquals(correction, failed.inScope(paper, day).single())
        mind.update { it.copy(name = "合成伙伴") }
        mind.awaitState { !it.saving && it.error.isNotBlank() }
        failWrites.set(false)
        mind.retry()
        mind.awaitState { it.ready && !it.saving && it.error.isBlank() }
        val loaded = mindJson.decodeFromString<MindState>(record.get()).validated().copy(ready = true)
        assertEquals("合成伙伴", loaded.name)
        assertEquals(correction, loaded.inScope(paper, day).single())
        assertFalse(record.get().contains("synthetic low storage"))
    }

    @Test fun invalidVaultDoesNotLosePendingErasureOrPrivacyWhenReadingResumes() = runBlocking {
        val record = AtomicReference("{\"schema\":200}")
        val mind = MeanMind({ record.get() }, { record.set(it) })
        mind.awaitState { it.error.isNotBlank() }
        mind.switchPaper(paper.id, quiet = true)
        mind.forgetPaper(paper.id)
        record.set(original)
        mind.retry()
        val restored = mind.awaitState { it.ready && !it.saving }
        assertTrue(restored.quiet)
        assertTrue(restored.memories.isEmpty())
        assertTrue(mindJson.decodeFromString<MindState>(record.get()).memories.isEmpty())
        assertFalse(record.get().contains("\"quiet\":"))
    }

    @Test fun cleanupUndoIsScopedAndCannotReviveForgottenData() = runBlocking {
        val mind = MeanMind({ original }, {})
        mind.awaitState { it.ready }
        mind.switchPaper(paper.id, quiet = false)
        val answer = mind.decide(paper, symbol = "@+", instruction = "接一句", submitted = true)
        mind.started(answer)
        mind.feedback(answer.id, MindFeedback.REMEMBER, "合成回答")
        val undo = mind.clearContributions(paper.id, setOf(answer.id))
        assertEquals(listOf(entry), mind.state.value.memories)
        assertTrue(mind.state.value.encounters.isEmpty())
        assertTrue(mind.state.value.feedback.isEmpty())
        val separate = entry.copy(id = "other", source = "other", text = "另一篇的记忆")
        mind.update { it.add(separate) }
        undo()
        undo()
        assertEquals(3, mind.state.value.memories.size)
        assertEquals(answer.id, mind.state.value.encounters.single().id)
        val stale = mind.clearContributions(paper.id, setOf(answer.id))
        mind.forgetPaper(paper.id)
        stale()
        assertEquals(listOf(separate), mind.state.value.memories)
        assertTrue(mind.state.value.encounters.isEmpty())
    }

    @Test fun verifiedRestorePausesAllReuseAndUndoDoesNotOverwriteLaterChanges() = runBlocking {
        val record = AtomicReference(original)
        val mind = MeanMind({ record.get() }, { record.set(it) })
        mind.awaitState { it.ready && !it.saving }
        val backup = MindState(ready = true, name = "旧伙伴", day = day, presence = Presence.ACTIVE, echo = true)
        val undo = requireNotNull(mind.restoreBackup(backup))
        val imported = mind.awaitState { !it.saving }
        assertEquals(Presence.MANUAL, imported.presence)
        assertFalse(imported.memory || imported.learn || imported.expressive || imported.echo)
        assertTrue(undo())
        assertEquals(entry, mind.awaitState { !it.saving }.memories.single())
        val stale = requireNotNull(mind.restoreBackup(backup))
        mind.update { it.copy(name = "作者修改后的名字") }
        assertFalse(stale())
        assertEquals("作者修改后的名字", mind.awaitState { !it.saving }.name)
    }
}

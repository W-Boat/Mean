package io.github.mangi.eta.mean.shell

import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import io.github.mangi.eta.mean.editor.EditorEdit
import io.github.mangi.eta.mean.editor.Caret
import io.github.mangi.eta.mean.editor.Splice
import io.github.mangi.eta.mean.library.PaperJournal
import io.github.mangi.eta.mean.library.authorText
import io.github.mangi.eta.mean.library.libraryJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CleanupTest {
    private val reply = Reply(id = "response", text = "相同", decisionId = "decision")

    private fun Paper.clean(): CleanupEdit = cleanupPlan().let { requireNotNull(it.applyTo(this, it.defaults)) }

    @Test fun sameWordsInAuthorTextAndTwoAdoptionsAreDistinctAfterReload() {
        val draft = Paper(text = "相同相同").indexed()
        val one = draft.adopt(2, 2, "相同", reply)
        val two = one.adopt(6, 6, "相同", reply).insert(0, 0, "🌱")
        val loaded = libraryJson.decodeFromString<Paper>(libraryJson.encodeToString(two))
        assertEquals(2, loaded.origins.distinctBy { it.adoptionId }.size)
        assertEquals("🌱相同相同", loaded.authorText())
        val plan = loaded.cleanupPlan()
        assertEquals(2, plan.defaults.size)
        val partial = requireNotNull(plan.applyTo(loaded, setOf(plan.items.first().key)))
        assertEquals("🌱相同相同相同", partial.after.text)
        assertEquals(6, partial.after.origins.single().start)
        assertEquals("🌱相同相同", partial.after.clean().after.text)
        assertEquals("🌱相同相同", loaded.clean().after.text)
    }

    @Test fun replacementRestoresOnlyOriginalSentenceAndUndoRestoresAllMarks() {
        val initial = Paper(text = "第一行\n原句\n尾行", replies = listOf(reply.copy(anchor = 6, start = 4, end = 6))).indexed()
        val adopted = initial.adopt(4, 6, "替换\n之后", reply).insert(0, 0, "序\n")
        val before = adopted.copy(selection = adopted.text.length)
        val edit = before.clean()
        assertEquals("序\n第一行\n原句\n尾行", edit.after.text)
        assertEquals(edit.after.text.length, edit.after.selection)
        assertEquals(before.blocks.last().id, edit.after.blocks.last().id)
        assertEquals(edit.after.text, edit.after.blocks.joinToString("\n") { edit.after.text.substring(it.start, it.end) })
        assertTrue(edit.after.replies.isEmpty() && edit.after.origins.isEmpty())
        val restored = requireNotNull(edit.undo(edit.after))
        assertEquals(before, restored.copy(updatedAt = before.updatedAt, revision = before.revision))
        assertTrue(restored.revision > edit.after.revision)
        assertNull(edit.undo(edit.after.insert(0, 0, "继续")))
        assertNull(edit.undo(edit.after.copy(id = "different")))
        val journal = PaperJournal(before).append(edit.after, edit.after.updatedAt)
        val reloaded = libraryJson.decodeFromString<PaperJournal>(libraryJson.encodeToString(journal))
        reloaded.validate()
        assertEquals(before, reloaded.version(1))
    }

    @Test fun mixedFragmentsNeedIndividualConfirmationAndNeverContainLaterAuthorWords() {
        val adopted = Paper(text = "原句", replies = listOf(reply)).adopt(0, 2, "他来了", reply)
        val mixed = adopted.insert(1, 2, "又走")
        val plan = mixed.cleanupPlan()
        assertEquals("又走", mixed.authorText())
        assertEquals(listOf("他", "了"), plan.items.map { it.current })
        assertTrue(plan.defaults.isEmpty())
        assertEquals(mixed.text, mixed.clean().after.text)
        assertEquals("又走了", plan.applyTo(mixed, setOf(plan.items.first().key))?.after?.text)
        assertEquals("又走", plan.applyTo(mixed, plan.items.map { it.key }.toSet())?.after?.text)
        val retyped = adopted.insert(1, 2, "又").insert(1, 2, "来")
        assertEquals(adopted.text, retyped.text)
        assertTrue(retyped.cleanupPlan().defaults.isEmpty())
        assertEquals("来", retyped.authorText())
        assertTrue(adopted.insert(0, 3, "全改了").origins.isEmpty())
    }

    @Test fun replacingExternalMaterialCanOnlyRestoreItWithItsOriginalAttribution() {
        val source = Paper(text = "甲").insert(1, 1, "摘录", "clipboard").insert(3, 3, "乙")
        val adopted = source.adopt(0, 3, "改写", reply)
        val plan = adopted.cleanupPlan()
        assertTrue(plan.defaults.isEmpty())
        assertEquals("甲摘录", plan.items.single().restore)
        val recovered = requireNotNull(plan.applyTo(adopted, setOf(plan.items.single().key))).after
        assertEquals(source.text, recovered.text)
        assertEquals(source.origins, recovered.origins)
        assertEquals("甲乙", recovered.authorText())
        assertTrue(recovered.cleanupPlan().items.isEmpty())
    }

    @Test fun legacyOriginsAreNeverSilentlyRemovedAndClipboardIsNeverOffered() {
        assertEquals("", Json.decodeFromString<Reply>("""{"text":"较早的回答"}""").quickAnswer)
        val old = Json.decodeFromString<Paper>("""{"text":"旧稿素材","origins":[{"start":0,"end":2,"source":"old"},{"start":2,"end":4,"source":"attachment"}]}""")
        val plan = old.cleanupPlan()
        assertTrue(plan.defaults.isEmpty())
        assertEquals("旧稿", plan.items.single().current)
        assertNull(plan.applyTo(old, emptySet()))
        assertNull(plan.applyTo(old, setOf("not-a-mark")))
        assertEquals("素材", plan.applyTo(old, setOf(plan.items.single().key))?.after?.text)
        val orphan = Paper(text = "相同", replies = listOf(reply.copy(accepted = true)))
        assertEquals(orphan.text, orphan.clean().after.text)
    }

    @Test fun invalidOffsetsOverlapsOrStalePreviewsCannotAuthorizeDeletion() {
        val adopted = Paper(text = "🌱甲").adopt(2, 3, "乙", reply)
        val plan = adopted.cleanupPlan()
        assertNull(plan.applyTo(adopted.copy(text = "🌱丙"), plan.defaults))
        assertNull(plan.applyTo(adopted.copy(revision = 9), plan.defaults))
        assertNull(plan.applyTo(adopted.copy(id = "other"), plan.defaults))
        assertTrue(adopted.copy(text = "🌱丙").cleanupPlan().defaults.isEmpty())
        assertSame(adopted, adopted.adopt(1, 2, "断开", reply))
        assertSame(adopted, adopted.adopt(0, 0, "不再写入", reply.copy(stale = true)))
        val broken = adopted.copy(origins = adopted.origins + Origin(1, 3, "unknown") + Origin(4, 7, "old"))
        val blocked = broken.cleanupPlan()
        assertTrue(blocked.items.none { it.selectable })
        assertNull(blocked.applyTo(broken, setOf(blocked.items.first().key)))
    }

    @Test fun streamIdentityAndCancellationSurviveCleanupUndoAndOutsideEdits() {
        val source = Paper(text = "甲乙丙").indexed()
        val frame = reply.copy(anchor = 3, start = 1, end = 3, blockId = source.blocks.single().id, quickAnswer = "初答",
            baseRevision = 17, streaming = true, sequence = 2)
        val paper = source.copy(replies = listOf(frame)).insert(1, 1, "序")
        assertEquals(2, paper.replies.single().start)
        assertSame(paper, paper.receive(paper.id, reply.id, "other", 17, 3) { error("wrong block") })
        assertSame(paper, paper.receive(paper.id, reply.id, frame.blockId, 18, 3) { error("wrong base") })
        assertSame(paper, paper.receive(paper.id, reply.id, frame.blockId, 17, 2) { error("duplicate") })
        val streamed = paper.receive(paper.id, reply.id, frame.blockId, 17, 3) { it.copy(text = "新片段") }
        assertEquals("新片段", streamed.replies.single().text)
        val changed = streamed.insert(3, 4, "后写")
        assertTrue(changed.replies.single().stale)
        assertSame(changed, changed.receive(changed.id, reply.id, 4) { error("changed") })
        val transaction = streamed.clean()
        val restored = requireNotNull(transaction.undo(transaction.after))
        assertFalse(restored.replies.single().streaming)
        assertEquals("初答", restored.replies.single().quickAnswer)
        assertSame(restored, restored.receive(restored.id, reply.id, 4) { error("cancelled") })
    }

    @Test fun editingTheInputParagraphFreezesThatStreamWithoutStoppingAnAdjacentOne() {
        val draft = Paper(text = "春日\n长街").indexed()
        val a = Reply(anchor = 2, streaming = true, blockId = draft.blocks.first().id, text = "快答")
        val b = Reply(anchor = 5, streaming = true, blockId = draft.blocks.last().id, question = "延续上一段的写法")
        val changed = draft.copy(replies = listOf(a, b)).insert(1, 2, "风")
        assertEquals("快答", changed.replies.first().text)
        assertTrue(changed.replies.first().stale)
        assertFalse(changed.replies.first().streaming)
        assertTrue(changed.replies.last().streaming)
        assertSame(changed, changed.receive(draft.id, a.id, 5) { error("late") })
    }

    private fun historyEvent(from: Paper, to: Paper, redo: Boolean = false): EditorEdit {
        val op = Splice.between(from.text, to.text, Caret(from.selection), Caret(to.selection))
        return EditorEdit(to.text, to.selection, op.start, op.removed.length, op.inserted.length,
            composing = false, pasted = false, history = true, redo = redo)
    }

    @Test fun nativeUndoRedoReplaysOnlyMatchingMetadataAndScopedLearning() {
        val history = ProvenanceHistory()
        val before = Paper(text = "甲甲", replies = listOf(reply)).adopt(1, 1, "甲", reply)
        val after = before.clean().after
        var balance = 0
        history.record(before, after, onUndo = { balance++ }, onRedo = { balance-- })
        val unrelated = history.edit(after.copy(id = "other"), historyEvent(after, before))
        assertTrue(unrelated.cleanupPlan().defaults.isEmpty())
        assertEquals(after.text, unrelated.authorText())
        assertEquals(0, balance)
        val undo = history.edit(after, historyEvent(after, before))
        assertEquals(before.origins, undo.origins)
        assertEquals(before.replies, undo.replies)
        assertEquals(1, balance)
        val redo = history.edit(undo, historyEvent(undo, after, redo = true))
        assertEquals(after.origins, redo.origins)
        assertTrue(redo.replies.isEmpty())
        assertEquals(0, balance)
        history.clear()
        val noMetadata = history.edit(after, historyEvent(after, before))
        assertTrue(noMetadata.cleanupPlan().defaults.isEmpty())
        assertEquals(after.text, noMetadata.authorText())
    }

    @Test fun committingCompositionAndUndoRestoresTheVerifiedRun() {
        val history = ProvenanceHistory()
        val original = Paper().adopt(0, 0, "甲乙", reply)
        val provisional = history.edit(original, EditorEdit("甲p乙", 2, 1, 0, 1, composing = true, pasted = false))
        val committed = history.edit(provisional, EditorEdit("甲苹乙", 2, 1, 1, 1, composing = false, pasted = false))
        assertTrue(committed.cleanupPlan().defaults.isEmpty())
        val undo = history.edit(committed, historyEvent(committed, original))
        assertEquals(original.origins, undo.origins)
        assertEquals("", undo.clean().after.text)
    }

    @Test fun cancelledCompositionDoesNotDirtyTheAdoption() {
        val history = ProvenanceHistory()
        val original = Paper().adopt(0, 0, "甲乙", reply)
        val provisional = history.edit(original, EditorEdit("甲p乙", 2, 1, 0, 1, composing = true, pasted = false))
        val cancelled = history.edit(provisional, EditorEdit("甲乙", 1, 1, 1, 0, composing = false, pasted = false))
        assertEquals(original.origins, cancelled.origins)
        assertEquals(original.blocks, cancelled.blocks)
    }

    @Test fun authorRepetitionDoesNotConsumeAnOlderAdoptionUndo() {
        val history = ProvenanceHistory()
        val original = Paper(text = "甲甲")
        val adopted = original.adopt(1, 1, "甲", reply)
        var calls = 0
        history.record(original, adopted, onUndo = { calls++ })
        val shorter = history.edit(adopted, EditorEdit("甲甲", 0, 0, 1, 0, composing = false, pasted = false))
        val repeated = history.edit(shorter, EditorEdit("甲甲甲", 1, 0, 0, 1, composing = false, pasted = false))
        assertEquals(adopted.origins, repeated.origins)
        val reverted = history.edit(repeated, EditorEdit("甲甲", 0, 0, 1, 0, composing = false, pasted = false, history = true))
        assertEquals(shorter.origins, reverted.origins)
        assertEquals(0, calls)
    }
}

package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Origin
import io.github.mangi.eta.mean.Reply
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryPersistenceTest {
    private class Records : LibraryStorage {
        private val files = mutableMapOf<String, ByteArray>()
        var failWrite = ""
        override fun keys(prefix: String) = files.keys.filter { it.startsWith(prefix) }
        override fun read(key: String) = files[key]?.decodeToString()
        override fun write(key: String, value: String) = writeStream(key, value.byteInputStream())
        override fun remove(key: String) { files.remove(key) }
        override fun openStream(key: String) = files.getValue(key).inputStream()
        override fun writeStream(key: String, input: InputStream) {
            if (key == failWrite) throw IOException("Disk full")
            files[key] = input.readBytes()
        }
    }

    @Test fun blankPaperIsTransientUntilItGetsAnAttachmentOrUserContent() {
        val shelf = PaperLibrary(Records())
        val blank = Paper()
        shelf.save(blank)
        assertTrue(shelf.all().isEmpty())
        shelf.save(blank, force = true)
        assertEquals(blank, shelf.load(blank.id))
        shelf.save(blank.copy(text = "新稿"))
        shelf.save(blank.copy(text = "修改", replies = listOf(Reply(streaming = true))))
        val resumed = requireNotNull(shelf.load(blank.id))
        assertFalse(resumed.replies.single().streaming)
        assertTrue(resumed.replies.single().stale)
        assertEquals("新稿", shelf.history(blank.id).version(1).text)
        shelf.trash(blank.id, true)
        assertTrue(shelf.all().isEmpty())
        assertNull(shelf.load(blank.id))
        assertEquals(resumed, shelf.list(true).single())
        shelf.trash(blank.id, false)
        assertEquals(resumed, shelf.load(blank.id))
        assertThrows(IllegalArgumentException::class.java) { shelf.purge(blank.id) }
        shelf.trash(blank.id, true)
        shelf.purge(blank.id)
        assertTrue(shelf.list(true).isEmpty())
    }

    @Test fun duplicateChapterRequestAndOutdatedMergeCannotMutateOtherVersions() {
        val library = PaperLibrary(Records())
        val paper = library.save(Paper(book = "书", chapter = 1, text = "卷首"))
        val chapter = library.nextChapter(paper)
        assertEquals(chapter, library.nextChapter(paper))
        val fork = library.fork(chapter, "雨")
        val edited = library.save(fork.copy(text = "分支下雨"))
        val changed = library.save(chapter.copy(text = "主线晴天"))
        assertThrows(IllegalArgumentException::class.java) { library.merge(edited, chapter) }
        assertEquals(changed, library.load(changed.id))
        val merged = library.merge(edited, changed)
        assertEquals(edited.text, merged.text)
        assertEquals(changed, library.history(merged.id).version(1))
        assertEquals(edited, library.load(edited.id))
    }

    @Test fun restoringAsACopyKeepsTheOriginalAndRespectsNewPrivacyLimits() {
        val library = PaperLibrary(Records())
        val old = library.saveNew(Paper(text = "旧稿", learning = true))
        val head = library.saveIfCurrent(old, old.copy(text = "新稿", privateEdits = true, learning = false))
        val copy = library.versionCopy(head, library.history(old.id).version(1))
        assertTrue(copy.id != head.id)
        assertEquals(old.text, copy.text)
        assertFalse(copy.learning)
        assertTrue(copy.privateEdits)
        assertEquals(head, library.load(old.id))
        assertThrows(IllegalArgumentException::class.java) { library.saveNew(old) }
        assertThrows(IllegalArgumentException::class.java) { library.versionCopy(old, old) }
    }

    @Test fun bookRailFiltersBeforeMatchingAndDoesNotRequireASelectedTitle() {
        val shelf = PaperLibrary(Records())
        val chapter = shelf.save(Paper(book = "书", text = "清晨"))
        shelf.save(Paper(text = "清晨随笔"))
        shelf.save(Paper(book = "另一本", text = "傍晚"))
        val matches = shelf.lookup(shelf.all(), LibraryFilter(query = "清晨", inBook = true))
        assertEquals(listOf(chapter), matches.map { it.paper })
    }

    @Test fun encryptedPreviewIsReversibleAndCredentialsAreExcluded() {
        val source = Records()
        val library = PaperLibrary(source)
        val paper = library.save(Paper(id = "a", text = "正文"))
        library.save(Paper(id = "b", text = "备份内容"))
        source.write("engine-options", "must never export")
        source.write("files/a/x/meta", """{"name":"sample","id":"x","paperId":"a","selected":true}""")
        source.write("files/a/x/raw", "sample")
        val output = ByteArrayOutputStream()
        val pass = "safe-test-phrase".toCharArray()
        library.backup(output, pass)
        val storage = Records()
        val target = PaperLibrary(storage)
        val existing = target.save(Paper(id = "b", text = "不能被覆盖"))
        fun preview() = ImportPreview(storage).prepare(output.toByteArray().inputStream(), ImportType.MEAN, pass)
        val staging = preview()
        assertEquals(1, staging.conflicts)
        assertEquals(1, staging.attachments)
        assertNull(target.load("a"))
        storage.failWrite = PAPER_PREFIX + "a"
        assertThrows(IOException::class.java) { staging.commit() }
        assertTrue(storage.keys("files/").isEmpty())
        assertTrue(storage.keys("library/staged/").isEmpty())
        assertEquals(existing, target.load("b"))
        storage.failWrite = ""
        assertEquals(1, preview().commit())
        assertEquals(paper, target.load("a"))
        assertTrue(requireNotNull(storage.read("files/a/x/meta")).contains("\"selected\":false"))
        assertNull(storage.read("engine-options"))
        assertEquals(0, preview().commit())
    }

    @Test fun unfinishedTransactionRollsBackBeforeTheFirstRead() {
        val storage = Records()
        val library = PaperLibrary(storage)
        val old = library.save(Paper(id = "current", text = "原有"))
        storage.write(IMPORT_LOG, libraryJson.encodeToString(listOf("files/incoming/abc/raw", PAPER_PREFIX + "incoming")))
        storage.write("files/incoming/abc/raw", "partial")
        storage.write(PAPER_PREFIX + "incoming", "partial")
        assertEquals(listOf(old), library.all())
        assertTrue(storage.keys("files/").isEmpty())
        assertNull(storage.read(IMPORT_LOG))
    }

    @Test fun archiveIsReversibleAndSurvivesSavingTrashRecoveryAndAnOlderJournal() {
        val storage = Records()
        val library = PaperLibrary(storage)
        val paper = Paper(id = "older", text = "旧稿", selection = 1, revision = 8, book = "雪", chapter = 3)
        storage.write(PAPER_PREFIX + paper.id, """{"head":${libraryJson.encodeToString(paper)},"trashedAt":0}""")
        assertEquals(listOf(paper), library.index(false).visible(false))
        library.archive(paper.id, true)
        library.archive(paper.id, true)
        assertTrue(library.index(false).visible(false).isEmpty())
        assertEquals(listOf(paper), library.index(false).visible(true))
        assertEquals(paper, library.load(paper.id))
        val edited = library.saveIfCurrent(paper, paper.copy(text = "改稿"))
        assertThrows(IllegalArgumentException::class.java) { library.saveIfCurrent(paper, paper.copy(text = "过期覆盖")) }
        assertEquals(paper, library.history(paper.id).atRevision(8))
        assertNull(library.history(paper.id).atRevision(5))
        library.trash(paper.id, true)
        assertNull(library.history(paper.id).atRevision(8))
        assertEquals(listOf(edited), library.index(true).visible(false))
        library.trash(paper.id, false)
        val reopened = PaperLibrary(storage)
        assertEquals(listOf(edited), reopened.index(false).visible(true))
        reopened.archive(paper.id, false)
        assertEquals(listOf(edited), reopened.index(false).visible(false))
        assertEquals(1, reopened.history(paper.id).undo.size)
    }

    @Test fun preloadedShelfShowsRealSortedResultsWithoutWaitingForAnEffect() {
        val older = Paper(id = "old", text = "昨天的雪", updatedAt = 1)
        val newer = Paper(id = "new", title = "长".repeat(71) + "📗", text = "雪落在末班车。", updatedAt = 2)
        val state = ShelfState(listOf(older, newer))
        assertFalse(state.needsLookup(0))
        assertEquals(listOf(newer, older), state.matches.orEmpty().map { it.paper })
        assertFalse(newer.label().last().isHighSurrogate())
        state.filter = LibraryFilter(query = "末班车")
        assertTrue(state.needsLookup(0))
        assertEquals(newer, findPapers(requireNotNull(state.index).visible(false), state.filter).single().paper)
        assertTrue(findPapers(listOf(newer), LibraryFilter(query = "沙漠")).isEmpty())
        assertFalse(ShelfState(emptyList()).needsLookup(0))
        assertTrue(ShelfState(null).needsLookup(0))
    }

    @Test fun authorViewKeepsInterleavedAuthorWordsAndBudgetsRestorableContent() {
        val mark = Origin(0, 2, "ai", originalText = "原句".repeat(1000), mixed = true, adoptionId = "a")
        val paper = Paper(text = "雪落在雪落", origins = listOf(mark, mark.copy(start = 3, end = 5, originalText = "")))
        assertEquals("在", paper.authorText())
        val next = paper.copy(text = "在", origins = emptyList())
        assertEquals(listOf("在"), historyExcerpt(paper, next, authorOnly = true, compare = false))
        assertEquals(listOf("两版正文相同。"), historyExcerpt(paper, next, authorOnly = true, compare = true))
        val change = PreviousPaper.between(paper, next)
        assertTrue(change.cost() > mark.originalText.length)
        assertEquals(paper, change.applyTo(next))
    }
}

package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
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
}

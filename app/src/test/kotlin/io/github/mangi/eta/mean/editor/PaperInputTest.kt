package io.github.mangi.eta.mean.editor

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.icu.text.BreakIterator
import android.text.style.ReplacementSpan
import android.view.View.MeasureSpec
import android.view.inputmethod.EditorInfo
import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PaperInputTest {
    @Test fun wakeOverSelectionDoesNotReplaceProseOrAddToUndoHistory() {
        val source = Paper(text = "我想写完。", selection = 5)
        val events = mutableListOf<EditorEdit>()
        val view = editor(source, events)
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        val calls = mutableListOf<Triple<String, Int, Int>>()
        view.askListener = { name, a, b -> calls += Triple(name, a, b) }
        view.place(Caret(1, 4))
        input.commitText("@", 1)
        input.commitText("＠", 1, null)
        assertEquals(List(2) { Triple("询问", 1, 4) }, calls)
        view.playHistory(false)
        assertTrue(events.isEmpty())
        assertEquals(source.text, view.text.toString())
        input.commitText("@example", 1)
        assertEquals("我@example。", view.text.toString())
        assertEquals(2, calls.size)
        view.release()
    }

    @Test fun selectingACommandKeepsTheOriginalOffsetsAndNeverEditsOrSendsWhileComposing() {
        val paper = Paper(text = "我突然有点想哭。", selection = 8)
        val events = mutableListOf<EditorEdit>()
        val view = editor(paper, events)
        val calls = mutableListOf<Triple<String, Int, Int>>()
        view.askListener = { name, a, b -> calls += Triple(name, a, b) }
        view.place(Caret(1, 7))
        val primary = listOf("询问", "润色", "改写", "翻译")
        for (name in primary) view.command(name)
        assertEquals(primary.map { Triple(it, 1, 7) }, calls)
        assertEquals(paper.text, view.text.toString())
        assertTrue(events.isEmpty())
        requireNotNull(view.onCreateInputConnection(EditorInfo())).setComposingText("xiang", 1)
        view.command("询问")
        assertEquals(4, calls.size)
        view.release()
    }

    @Test fun onlyCompleteSafeCandidatesAreOfferedAndCardsNeverLeakToInkOrAccessibility() {
        val candidate = Reply(start = 0, end = 2, question = "原句", text = "说明\n[替换原句]\n替换的文字")
        assertTrue(candidate.canReplace())
        assertEquals("替换的文字", candidate.inkPreview())
        for (unsafe in listOf(candidate.copy(stale = true), candidate.copy(streaming = true),
            candidate.copy(error = "已停止"), candidate.copy(accepted = true), candidate.copy(text = "只有说明"))) {
            assertFalse(unsafe.canReplace())
        }
        val card = Reply(text = "我更喜欢这一句。\n```mean\n{\"v\":1,\"rows\":[", streaming = true)
        assertEquals("我更喜欢这一句。", card.inkPreview())
        assertEquals("", card.copy(text = "```mean\n{\"v\":1").inkPreview())
    }

    @Test fun listeningAndFoldingDoNotMoveTheNativeCaretOrWriteAPlaceholder() {
        val events = mutableListOf<EditorEdit>()
        val source = Paper(text = "停笔。", selection = 3)
        val view = editor(source, events)
        val pen = Reply(waiting = true, anchor = 3)
        val appearance = PaperStyle(reduceMotion = true, hideShortcuts = true)
        view.bind(source.copy(replies = listOf(pen)), appearance)
        assertEquals(pen.id, view.replies.nearest(3)?.id)
        view.bind(source.copy(replies = listOf(pen.copy(folded = true))), appearance)
        assertTrue(view.replies.nearest(3) == null)
        assertEquals(source.text, view.text.toString())
        assertEquals(3, view.selectionEnd)
        assertTrue(events.isEmpty())
        view.release()
    }

    private fun editor(paper: Paper, changes: MutableList<EditorEdit> = mutableListOf()): PaperInput {
        val view = PaperInput(RuntimeEnvironment.getApplication())
        android.widget.FrameLayout(view.context).addView(view, 1080, 1800)
        view.editListener = { changes += it }
        view.bind(paper, PaperStyle(reduceMotion = true))
        view.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(1800, MeasureSpec.EXACTLY))
        view.layout(0, 0, 1080, 1800)
        return view
    }

    @Test fun nativeGraphemeBoundariesKeepEmojiAndCombiningMarksIntact() {
        val clusters = listOf("甲", "👩🏽‍💻", "e\u0301", "🇨🇳", "乙")
        val label = clusters.joinToString("")
        val stops = BreakIterator.getCharacterInstance().boundaries(label)
        assertEquals(clusters.runningFold(0) { n, part -> n + part.length }, stops.toList())
        val reveal = InkReveal()
        reveal.update(label, stops, 2, true)
        reveal.finish()
        assertEquals(1, reveal.offset)
    }

    @Test fun surfaceKeepsOneNativeTextTargetDuringCompositionAndReplyChanges() {
        val surface = PaperSurface(RuntimeEnvironment.getApplication())
        val view = surface.input
        val paper = Paper()
        val style = PaperStyle(reduceMotion = true)
        view.bind(paper, style)
        surface.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(1800, MeasureSpec.EXACTLY))
        surface.layout(0, 0, 1080, 1800)
        val connection = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        connection.setComposingText("shu", 1)
        val reply = Reply(anchor = 3, text = "一段文字", streaming = true)
        view.bind(paper.copy(text = "shu", selection = 3, replies = listOf(reply)), style)
        surface.draw(Canvas(Bitmap.createBitmap(1080, 1800, Bitmap.Config.ARGB_8888)))
        assertFalse(surface.getChildAt(1).isFocusable)
        assertFalse(surface.getChildAt(1).isClickable)
        connection.commitText("书", 1)
        assertEquals("书", view.text.toString())
        assertEquals(1, view.selectionEnd)
        view.release()
    }

    @Test fun literalShortcutsSkipWakeAndUsageWhileNormalPunctuationCountsOnce() {
        val events = mutableListOf<EditorEdit>()
        val paper = Paper()
        val view = editor(paper, events)
        val tools = mutableListOf<Tool>()
        view.toolListener = { tool, _ -> tools += tool }
        view.askListener = { _, _, _ -> error("Unexpected wake") }
        view.useShortcut(Shortcut(label = "字面", left = "@"))
        assertEquals("@", events.single().text)
        assertTrue(events.single().pasted)
        view.useShortcut(Shortcut(label = "片段", left = "，", right = "。"))
        assertTrue(events.last().pasted)
        assertEquals(2, view.selectionEnd)
        assertTrue(tools.isEmpty())
        view.useShortcut(Shortcut(Tool.PAUSE))
        view.put("！")
        assertEquals(listOf(Tool.PAUSE, Tool.EXCLAIM), tools)
        view.bind(paper.copy(text = view.text.toString(), selection = view.selectionEnd), PaperStyle(privateTyping = true))
        view.put("！")
        view.useShortcut(Shortcut(Tool.BOLD))
        assertEquals(listOf(Tool.PAUSE, Tool.EXCLAIM), tools)
        view.release()
    }

    @Test fun imageAndLinkActionsOnlyOpenPickersAndProtectComposition() {
        val events = mutableListOf<EditorEdit>()
        val view = editor(Paper(text = "旧稿", selection = 2), events)
        var picks = 0
        var links = 0
        view.pickImage = { picks++ }
        view.insertLink = { links++ }
        view.place(Caret(0, 2))
        view.useShortcut(Shortcut(Tool.IMAGE))
        view.useShortcut(Shortcut(Tool.LINK))
        assertEquals(1, picks)
        assertEquals(1, links)
        assertEquals(0, view.selectionStart)
        assertEquals(2, view.selectionEnd)
        assertTrue(events.isEmpty())
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        input.setComposingText("shu", 1)
        view.useShortcut(Shortcut(Tool.IMAGE))
        view.useShortcut(Shortcut(Tool.LINK))
        view.useShortcut(Shortcut(label = "自定", left = "@"))
        assertEquals(1, picks)
        assertEquals(1, links)
        assertEquals("shu", view.text.toString())
        input.commitText("书", 1)
        assertEquals("书", view.text.toString())
        view.release()
    }

    @Test fun optionalNavigationKeysRouteWithoutEditingOrInterruptingComposition() {
        val events = mutableListOf<EditorEdit>()
        val view = editor(Paper(text = "正文", selection = 2), events)
        val routes = listOf(Tool.CHAT, Tool.WRITE, Tool.TASKS)
        val opened = mutableListOf<Tool>()
        view.openChat = { opened += Tool.CHAT }
        view.openWrite = { opened += Tool.WRITE }
        view.openTasks = { opened += Tool.TASKS }
        view.askListener = { _, _, _ -> error("Navigation must not start a request") }
        routes.forEach { view.useShortcut(Shortcut(it)) }
        assertEquals(routes, opened)
        assertTrue(events.isEmpty())
        assertEquals(2, view.selectionEnd)
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        input.setComposingText("shu", 1)
        routes.forEach { view.useShortcut(Shortcut(it)) }
        assertEquals(routes, opened)
        input.commitText("书", 1)
        assertEquals("正文书", view.text.toString())
        view.release()
    }

    @Test fun nativeCompositionFinishesEvenWithUnchangedCharacters() {
        val events = mutableListOf<EditorEdit>()
        val view = editor(Paper(), events)
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        input.setComposingText("问题？", 1)
        assertTrue(events.last().composing)
        input.finishComposingText()
        assertFalse(events.last().composing)
        assertEquals("问题？", events.last().text)
        assertEquals(0, events.last().count)
        view.playHistory(false)
        assertEquals("", view.text.toString())
        assertTrue(events.last().history)
        view.release()
    }

    @Test fun pasteAndUndoCannotBeMistakenForLiveWakeCommands() {
        val events = mutableListOf<EditorEdit>()
        val view = editor(Paper(), events)
        val clipboard = requireNotNull(view.context.getSystemService(ClipboardManager::class.java))
        clipboard.setPrimaryClip(ClipData.newPlainText("symbol", "@"))
        view.onTextContextMenuItem(android.R.id.paste)
        assertTrue(events.last().pasted)
        assertEquals("@", events.last().text)
        view.playHistory(false)
        view.playHistory(true)
        assertTrue(events.last().history)
        assertEquals("@", view.text.toString())
        view.release()
    }

    @Test fun answerStreamNeverWritesTheBufferOrMovesTheSelection() {
        val paper = Paper(text = "问题？\n继续写", selection = 4)
        val events = mutableListOf<EditorEdit>()
        val view = editor(paper, events)
        view.place(Caret(4, 7))
        val reply = Reply(anchor = 3, text = "可以", streaming = true)
        val frame = Bitmap.createBitmap(1080, 1800, Bitmap.Config.ARGB_8888)
        for (part in listOf(reply, reply.copy(text = "可以这样理解。", streaming = false), reply.copy(accepted = true))) {
            view.bind(paper.copy(selection = 7, replies = listOf(part)), PaperStyle(reduceMotion = true))
            view.draw(Canvas(frame))
            assertEquals(4, view.selectionStart)
            assertEquals(7, view.selectionEnd)
            assertEquals(paper.text, view.text.toString())
        }
        assertTrue(events.isEmpty())
        view.release()
    }

    @Test fun markdownProjectionPreservesTheSourceAndDoesNotCallEditListener() {
        val paper = Paper(text = "# 问题\n- [x] 完成\n**重点** 与 [原文](https://example.org)\n结尾", selection = 0)
        val events = mutableListOf<EditorEdit>()
        val view = editor(paper, events)
        val markup = PaperMarkdown(view)
        assertNotNull(view.layout)
        markup.decorate(view.editableText, view.layout, Caret(0))
        val spans = view.editableText.getSpans(0, view.length(), ReplacementSpan::class.java)
        assertTrue(spans.isNotEmpty())
        assertEquals(paper.text, view.editableText.toString())
        assertTrue(events.isEmpty())
        markup.dispose()
        view.release()
    }

    @Test fun pairedPunctuationAndExternalRemovalAreReversible() {
        val events = mutableListOf<EditorEdit>()
        val first = Paper()
        val view = editor(first, events)
        view.put("《")
        assertEquals("《》", view.text.toString())
        assertEquals(1, view.selectionEnd)
        view.playHistory(false)
        view.put("@")
        view.dissolveSymbol(0, 1)
        view.bind(first, PaperStyle(reduceMotion = true))
        assertEquals("", view.text.toString())
        view.playHistory(false)
        assertEquals("@", events.last().text)
        assertTrue(events.last().history)
        view.release()
    }

    @Test fun immediateBackspaceRestoresWakeSymbolOnce() {
        val events = mutableListOf<EditorEdit>()
        val paper = Paper(text = "测试@", selection = 3)
        val view = editor(paper, events)
        view.dissolveSymbol(2, 3)
        view.bind(paper.copy(text = "测试", selection = 2), PaperStyle(reduceMotion = true))
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        input.deleteSurroundingText(1, 0)
        assertTrue(events.last().history)
        assertEquals("测试@", events.last().text)
        input.deleteSurroundingText(1, 0)
        assertEquals("测试", view.text.toString())
        assertFalse(events.last().history)
        view.release()
    }

    @Test fun imeBatchIsOneDocumentOperation() {
        val events = mutableListOf<EditorEdit>()
        val view = editor(Paper(), events)
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        assertTrue(input.beginBatchEdit())
        input.setComposingText("sh", 1)
        input.commitText("书", 1)
        input.endBatchEdit()
        assertEquals(1, events.size)
        assertEquals("书", events.single().text)
        assertFalse(events.single().composing)
        view.release()
    }

    @Test fun repeatedMarkdownKeysExpandSkipAndUndoWithoutPhantomEdits() {
        val events = mutableListOf<EditorEdit>()
        val view = editor(Paper(), events)
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        input.commitText("*", 1)
        assertEquals("**", view.text.toString())
        assertEquals(1, view.selectionEnd)
        input.commitText("*", 1, null)
        assertEquals("****", view.text.toString())
        assertEquals(2, view.selectionEnd)
        input.commitText("重要", 1)
        input.commitText("*", 1)
        input.commitText("*", 1)
        assertEquals("**重要**", view.text.toString())
        assertEquals(6, view.selectionEnd)
        assertEquals(3, events.size)
        view.playHistory(false)
        assertEquals("****", view.text.toString())
        view.playHistory(false)
        assertEquals("**", view.text.toString())
        view.playHistory(false)
        assertEquals("", view.text.toString())
        view.release()
    }

    @Test fun listAndCodeFenceStillWorkOneKeyAtATime() {
        val view = editor(Paper())
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        for (key in listOf("*", " ", "候选", "\n")) input.commitText(key, 1)
        assertEquals("* 候选\n* ", view.text.toString())
        view.bind(Paper(), PaperStyle())
        repeat(3) { view.put("`") }
        assertEquals("``````", view.text.toString())
        assertEquals(3, view.selectionEnd)
        view.put("\n")
        assertEquals("```\n\n```", view.text.toString())
        assertEquals(4, view.selectionEnd)
        view.release()
    }

    @Test fun selectionSurvivesBothCommitOverloadsWrapCommandsAndUndo() {
        val view = editor(Paper(text = "甲乙丙"))
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        view.place(Caret(2, 0))
        input.commitText("=", 1, null)
        input.commitText("=", 1)
        assertEquals("==甲乙==丙", view.text.toString())
        assertEquals(4, view.selectionStart)
        assertEquals(2, view.selectionEnd)
        repeat(2) { view.playHistory(false) }
        assertEquals("甲乙丙", view.text.toString())
        for (tool in listOf(Tool.BOLD, Tool.ITALIC, Tool.QUOTE, Tool.BOOK, Tool.ROUND)) {
            view.useShortcut(Shortcut(tool))
            assertEquals(2, view.selectionStart - view.selectionEnd)
            assertEquals("甲乙", view.text.toString().substring(view.selectionEnd, view.selectionStart))
            view.playHistory(false)
            assertEquals(2, view.selectionStart)
            assertEquals(0, view.selectionEnd)
        }
        view.release()
    }

    @Test fun onlyFreshDialoguePairsConsumeFirstReturnAndKeepTheCompositionInOneUndo() {
        val events = mutableListOf<EditorEdit>()
        val view = editor(Paper(), events)
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        view.useShortcut(Shortcut(Tool.QUOTE))
        input.setComposingText("wo", 1)
        input.commitText("我", 1)
        val count = events.size
        input.commitText("\n", 1, null)
        assertEquals("「我」", view.text.toString())
        assertEquals(3, view.selectionEnd)
        assertEquals(count, events.size)
        view.useShortcut(Shortcut(Tool.BREAK))
        assertEquals("「我」\n", view.text.toString())
        repeat(2) { view.playHistory(false) }
        assertEquals("「」", view.text.toString())
        view.bind(Paper(text = "「我」", selection = 2), PaperStyle())
        view.put("\n")
        assertEquals("「我」\n", view.text.toString())
        view.release()
    }

    @Test fun shortcutBackspaceAndImeDeleteRemoveOneEmptyPairOrGrapheme() {
        val view = editor(Paper())
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        view.useShortcut(Shortcut(Tool.BOLD))
        view.deleteBackward()
        assertEquals("", view.text.toString())
        view.useShortcut(Shortcut(Tool.ROUND))
        input.deleteSurroundingTextInCodePoints(1, 0)
        assertEquals("", view.text.toString())
        input.commitText("「", 1)
        input.deleteSurroundingText(1, 0)
        assertEquals("", view.text.toString())
        view.put("甲👩🏽‍💻")
        view.deleteBackward()
        assertEquals("甲", view.text.toString())
        view.place(Caret(1, 0))
        view.deleteBackward()
        assertEquals("", view.text.toString())
        view.release()
    }

    @Test fun literalPasteCandidateBatchAndCustomKeysNeverTriggerAnotherPair() {
        val view = editor(Paper())
        val input = requireNotNull(view.onCreateInputConnection(EditorInfo()))
        input.beginBatchEdit()
        input.setComposingText("xing", 1)
        input.commitText("*", 1)
        input.endBatchEdit()
        assertEquals("*", view.text.toString())
        view.playHistory(false)
        view.useShortcut(Shortcut(label = "字面", left = "["))
        assertEquals("[", view.text.toString())
        val clipboard = requireNotNull(view.context.getSystemService(ClipboardManager::class.java))
        clipboard.setPrimaryClip(ClipData.newPlainText("quote", "“"))
        view.place(Caret(0, 1))
        view.onTextContextMenuItem(android.R.id.paste)
        assertEquals("“", view.text.toString())
        view.release()
    }
}

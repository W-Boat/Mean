package io.github.mangi.eta.mean.editor

import android.app.Application
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.View.MeasureSpec
import android.view.ViewGroup
import io.github.mangi.eta.mean.Paper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PaperMarkdownTest {
    private fun project(source: String, check: (PaperInput, PaperMarkdown) -> Unit) {
        val view = PaperInput(RuntimeEnvironment.getApplication())
        // TextView remeasures against its parent constraints as metric spans are applied.
        view.layoutParams = ViewGroup.LayoutParams(1080, 1800)
        val changes = mutableListOf<EditorEdit>()
        view.editListener = { changes.add(it) }
        view.bind(Paper(text = source, selection = 0), PaperStyle(reduceMotion = true))
        view.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(1800, MeasureSpec.EXACTLY))
        view.layout(0, 0, 1080, 1800)
        val markup = PaperMarkdown(view)
        try {
            markup.decorate(view.editableText, view.layout, Caret(0))
            check(view, markup)
            assertEquals(source, view.editableText.toString())
            assertTrue(changes.isEmpty())
        } finally {
            markup.dispose()
            view.release()
        }
    }

    @Test fun allSourceMarkersStayReachableAcrossTheActiveParagraph() {
        val first = "**甲** 和 ==乙== [丙](https://example.org)"
        project("$first\n> 远山\n# 标题") { view, markup ->
            val text = view.editableText
            assertEquals(0, text.getSpans(0, first.length, ReplacementSpan::class.java).size)
            assertTrue(text.getSpans(0, first.length, StyleSpan::class.java).isNotEmpty())
            assertTrue(text.getSpans(0, text.length, QuoteSpan::class.java).isNotEmpty())
            assertTrue(text.getSpans(0, text.length, RelativeSizeSpan::class.java).any { it.sizeChange == 1.75f })
            val end = text.length
            view.place(Caret(end))
            markup.decorate(text, view.layout, Caret(end))
            assertTrue(text.getSpans(0, first.length, ReplacementSpan::class.java).isNotEmpty())
            assertEquals(end, view.selectionStart)
            assertEquals(end, view.selectionEnd)
        }
    }

    @Test fun aShorterBacktickRunDoesNotCloseAnOuterFence() {
        val source = "序\n````kotlin\n```\n**纯文字**\n````\n**强调**"
        project(source) { view, _ ->
            val text = view.editableText
            val literal = source.indexOf('纯')
            val bold = source.indexOf('强')
            assertTrue(text.getSpans(literal, literal + 1, TypefaceSpan::class.java).isNotEmpty())
            assertTrue(text.getSpans(literal, literal + 1, StyleSpan::class.java).isEmpty())
            assertTrue(text.getSpans(bold, bold + 1, StyleSpan::class.java).isNotEmpty())
        }
    }
}

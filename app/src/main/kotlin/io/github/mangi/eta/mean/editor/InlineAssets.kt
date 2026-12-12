package io.github.mangi.eta.mean.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.NoCopySpan
import android.text.style.ReplacementSpan
import androidx.compose.ui.graphics.Color
import io.github.mangi.eta.mean.files.AttachmentStore
import io.github.mangi.eta.ui.markdown.RaTeXFontRegistry
import io.github.mangi.eta.ui.markdown.bindDefaultColor
import io.github.mangi.eta.ui.markdown.markdownMathLayoutCache
import io.ratex.DisplayList
import io.ratex.RaTeXRenderer
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Private to one paper view. Never follow network URLs or document-supplied filesystem paths. */
internal class InlineAssets(private val view: PaperInput) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var store: AttachmentStore? = null
    private var observer: Job? = null
    private var allowed = emptySet<String>()
    private val images = mutableMapOf<String, Bitmap?>()
    private val visibleImages = mutableSetOf<String>()
    private val visibleMath = mutableSetOf<String>()
    private val math = object : LinkedHashMap<String, DisplayList?>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DisplayList?>?) = size > 128
    }
    var version = 0L
        private set

    private fun refresh() { version++; view.queueStyle() }

    fun beginWindow() {
        visibleImages.clear()
        visibleMath.clear()
    }

    fun endWindow() {
        images.keys.retainAll(visibleImages)
        math.keys.retainAll(visibleMath)
    }

    fun connect(next: AttachmentStore?) {
        if (next === store) return
        observer?.cancel()
        images.clear()
        allowed = emptySet()
        store = next
        refresh()
        if (next == null) return
        observer = scope.launch {
            next.items.collect { entries ->
                val ids = entries.filter { it.paperId == view.idOfPaper && !it.busy }.mapTo(mutableSetOf()) { it.id }
                if (ids != allowed) {
                    allowed = ids
                    images.keys.retainAll(allowed)
                    refresh()
                }
            }
        }
    }

    fun image(uri: String): Bitmap? {
        val files = store ?: return null
        val paper = view.idOfPaper ?: return null
        if (!uri.startsWith("mean://")) return null
        val key = uri.removePrefix("mean://")
        if (key !in allowed) return null
        if (key !in visibleImages && visibleImages.size >= 6) return null
        visibleImages += key
        if (key in images) return images[key]
        images[key] = null
        scope.launch {
            val image = try {
                files.inlineImage(paper, key)
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            if (key in allowed && key in visibleImages && files === store && image != null) {
                images[key] = image
                refresh()
            }
        }
        return null
    }

    fun math(value: String): DisplayList? {
        if (value.isBlank() || value.length > 1024) return null
        if (value !in visibleMath && visibleMath.size >= 96) return null
        visibleMath += value
        if (value in math) return math[value]
        math[value] = null
        scope.launch {
            val display = withContext(Dispatchers.Default) {
                try {
                    RaTeXFontRegistry.ensureLoadedBlocking(view.context.applicationContext)
                    markdownMathLayoutCache.layout(value, false)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: LinkageError) { null }
                catch (_: Exception) { null }
            }
            if (display != null && value in math) { math[value] = display; refresh() }
        }
        return null
    }

    fun release() {
        scope.cancel()
        store = null
        visibleImages.clear()
        visibleMath.clear()
        images.clear()
        math.clear()
    }
}

internal class InlineImage(private val image: Bitmap, bound: Int) : ReplacementSpan(), NoCopySpan {
    private val ratio = min(1f, min(bound * .97f / image.width, bound * .82f / image.height))
    private val width = (image.width * ratio).roundToInt().coerceAtLeast(1)
    private val height = (image.height * ratio).roundToInt().coerceAtLeast(1)
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.let { it.ascent = -height; it.top = -height; it.bottom = 0; it.descent = 0 }
        return width
    }
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        if (!image.isRecycled) canvas.drawBitmap(image, null, RectF(x, (y - height).toFloat(), x + width, y.toFloat()), null)
    }
}

internal class FormulaSpan(display: DisplayList, size: Float, ink: Int, bound: Int) : ReplacementSpan(), NoCopySpan {
    private val scale = min(size, ((bound - 1).coerceAtLeast(1) / display.width.coerceAtLeast(.1)).toFloat())
    private val width = ceil(display.width * scale).toInt().coerceAtLeast(1)
    private val up = ceil(display.height * scale).toInt()
    private val down = ceil(display.depth * scale).toInt()
    private val renderer = RaTeXRenderer(display.bindDefaultColor(Color(ink)), scale, RaTeXFontRegistry::resolveTypeface)
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.let {
            it.ascent = minOf(it.ascent, -up); it.top = minOf(it.top, -up)
            it.descent = maxOf(it.descent, down); it.bottom = maxOf(it.bottom, down)
        }
        return width
    }
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val layer = canvas.save()
        canvas.translate(x, (y - up).toFloat())
        renderer.draw(canvas)
        canvas.restoreToCount(layer)
    }
}

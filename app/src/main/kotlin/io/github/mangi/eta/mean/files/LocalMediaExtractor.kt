package io.github.mangi.eta.mean.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max

/** Executed on the store's bounded I/O worker. No remote OCR or remote media provider. */
internal class LocalMediaExtractor(private val context: Context) {
    fun preview(file: Attachment, input: InputStream, page: Int?): Bitmap? {
        val ext = file.name.substringAfterLast('.').lowercase(Locale.ROOT)
        if (page == null && !file.mime.startsWith("image/") && ext !in setOf("png", "jpg", "jpeg", "webp", "gif", "heic", "heif", "bmp", "avif")) return null
        return withDescriptor(input) { fd ->
            if (page == null) decodeImage(fd) else PdfRenderer(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { pdf ->
                if (page !in 1..pdf.pageCount) return@use null
                pdf.openPage(page - 1).use { sheet ->
                    val scale = 1500f / max(sheet.width, sheet.height).coerceAtLeast(1)
                    Bitmap.createBitmap(max(1, (sheet.width * scale).toInt()), max(1, (sheet.height * scale).toInt()),
                        Bitmap.Config.ARGB_8888).also { bitmap ->
                        bitmap.eraseColor(Color.WHITE)
                        sheet.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }

    fun extract(
        file: Attachment,
        input: InputStream,
        expanded: Boolean,
        progress: (String) -> Unit,
    ): Extraction {
        val stream = input.buffered()
        stream.mark(32)
        val head = stream.readNBytes(24).toString(Charsets.ISO_8859_1)
        stream.reset()
        val type = file.mime.lowercase(Locale.ROOT)
        val ext = file.name.substringAfterLast('.').lowercase(Locale.ROOT)
        return when {
            head.startsWith("%PDF-") -> withDescriptor(stream) { fd -> pdf(fd, expanded, progress) }
            head.startsWith("PK") -> DocumentExtractor.extract(stream, file.name, type)
            head.startsWith("\u0089PNG") || head.startsWith("\u00ff\u00d8") || head.startsWith("GIF8") ||
                head.startsWith("RIFF") && "WEBP" in head || type.startsWith("image/") ||
                ext in setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "avif") ->
                withDescriptor(stream) { fd -> image(fd) }
            type.startsWith("audio/") || type.startsWith("video/") ||
                ext in setOf("mp4", "mp3", "wav", "ogg", "m4a", "aac", "flac", "mkv", "mov", "webm") ->
                withDescriptor(stream) { fd -> media(fd, expanded, progress) }
            head.startsWith("\u00d0\u00cf\u0011\u00e0") -> Extraction(emptyList(), false, "旧版 Office 文件请另存为新版格式或 PDF")
            else -> DocumentExtractor.extract(stream, file.name, type)
        }
    }

    // PDF and media APIs need random access. Unlink before writing any decrypted content.
    private inline fun <T> withDescriptor(input: InputStream, body: (ParcelFileDescriptor) -> T) = descriptor(context, input, body)

    companion object {
        internal inline fun <T> descriptor(context: Context, input: InputStream, body: (ParcelFileDescriptor) -> T): T {
            val scratch = File.createTempFile("mean-", ".tmp", context.cacheDir)
            try {
                return ParcelFileDescriptor.open(scratch, ParcelFileDescriptor.MODE_READ_WRITE).use { fd ->
                    check(scratch.delete())
                    ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { out ->
                        input.copyTo(out, 64 * 1024)
                    }
                    Os.lseek(fd.fileDescriptor, 0L, OsConstants.SEEK_SET)
                    body(fd)
                }
            } finally {
                if (scratch.exists()) scratch.delete()
            }
        }
    }

    private fun pdf(fd: ParcelFileDescriptor, expanded: Boolean, progress: (String) -> Unit): Extraction {
        val out = PassageBuilder()
        var usedOcr = 0
        var missing = 0
        var partial = false
        PdfRenderer(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { renderer ->
            val pages = minOf(renderer.pageCount, if (expanded) 500 else 100)
            val ocrLimit = if (expanded) 100 else 12
            partial = pages < renderer.pageCount
            for (number in 0 until pages) {
                if (out.full) { partial = true; break }
                progress("正在读取第 ${number + 1} / ${renderer.pageCount} 页")
                renderer.openPage(number).use { page ->
                    val native = if (Build.VERSION.SDK_INT >= 35) {
                        runCatching { page.textContents.joinToString("\n") { it.text } }.getOrDefault("")
                    } else ""
                    val location = "第 ${number + 1} 页"
                    if (native.isNotBlank()) {
                        out.add(location, native)
                    } else if (usedOcr < ocrLimit) {
                        usedOcr++
                        val scale = 1664f / max(page.width, page.height).coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(max(1, (scale * page.width).toInt()),
                            max(1, (scale * page.height).toInt()), Bitmap.Config.ARGB_8888)
                        val text = try {
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            recognize(bitmap)
                        } finally { bitmap.recycle() }
                        if (text.isBlank()) missing++ else out.add("$location · OCR", text)
                    } else {
                        missing++
                    }
                }
                if (Build.VERSION.SDK_INT < 35 && usedOcr >= ocrLimit && number + 1 < pages) {
                    partial = true
                    break
                }
            }
        }
        val notes = buildList {
            if (usedOcr > 0) add("$usedOcr 页使用本地 OCR，请核对原文")
            if (missing > 0) add("$missing 页未提取到文字")
            if (partial) add("已到本次解析上限")
        }
        return out.finish(notes.joinToString(" · "), partial || missing > 0)
    }

    private fun decodeImage(fd: ParcelFileDescriptor): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        opts.inJustDecodeBounds = false
        while (max(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 2400) {
            opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
        }
        return BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, opts)
    }

    private fun image(fd: ParcelFileDescriptor): Extraction {
        val bitmap = decodeImage(fd)
            ?: return Extraction(emptyList(), false, "无法解码图像")
        val shape = when {
            bitmap.width == bitmap.height -> "方形图片"
            bitmap.width > bitmap.height -> "横向图片"
            else -> "竖向图片"
        }
        val text = try { recognize(bitmap) } catch (_: java.util.concurrent.ExecutionException) { "" }
            catch (_: java.util.concurrent.TimeoutException) { "" } finally { bitmap.recycle() }
        val out = PassageBuilder()
        if (text.isBlank()) out.add("图片 · 版式", "$shape，未识别到可读文字，未向模型提供图像内容。") else out.add("图片 · OCR", text)
        return out.finish(if (text.isBlank()) "未识别到文字，已保留图片" else "本地 OCR，请核对识别结果")
    }

    private fun media(fd: ParcelFileDescriptor, expanded: Boolean, progress: (String) -> Unit): Extraction {
        val out = PassageBuilder()
        MediaMetadataRetriever().use { reader ->
            reader.setDataSource(fd.fileDescriptor)
            val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val description = listOfNotNull(
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                if (duration > 0) "时长 ${time(duration)}" else null,
            ).joinToString(" · ")
            val width = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            if (width <= 0 || height <= 0) {
                return out.finish("$description  本地未转录音轨，可补充分享字幕或转写文本")
            }
            val count = minOf(if (expanded) 24L else 5L, maxOf(1L, duration / 4_000L)).toInt()
            val scale = minOf(1f, 1280f / max(width, height))
            val unique = mutableSetOf<String>()
            for (i in 0 until count) {
                val ms = duration / count * i
                progress("正在识别画面 ${i + 1} / $count")
                val frame = reader.getScaledFrameAtTime(ms * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    max(1, (width * scale).toInt()), max(1, (height * scale).toInt())) ?: continue
                val text = try { recognize(frame) } finally { frame.recycle() }
                if (text.isNotBlank() && unique.add(text)) out.add("约 ${time(ms)} · 画面 OCR", text)
            }
            return out.finish("$description  仅识别抽样画面中的文字，未转录声音", partial = true)
        }
    }

    private fun time(ms: Long) = String.format(Locale.ROOT, "%02d:%02d", ms / 60_000, ms / 1000 % 60)

    private fun recognize(bitmap: Bitmap): String {
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        return try {
            Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 25, TimeUnit.SECONDS).text
        } finally { recognizer.close() }
    }
}

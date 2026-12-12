package io.github.mangi.eta.mean.files

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun List<Attachment>.visionIds(paperId: String) = filter { it.paperId == paperId && it.selected && it.vision }.map { it.id }

/** Flatten transparency and remove metadata, including EXIF coordinates, before creating provider data. */
internal suspend fun AttachmentStore.visionInput(paperId: String, ids: List<String>): List<AgentModelClient.ModelImage> =
    withContext(Dispatchers.IO) {
        require(ids.size <= 4)
        ids.map { id ->
            check(items.value.visionIds(paperId) == ids)
            val original = checkNotNull(inlineImage(paperId, id))
            val data = ByteArrayOutputStream()
            val scale = minOf(1f, 1600f / maxOf(original.width, original.height))
            val w = maxOf(1, (original.width * scale).toInt())
            val h = maxOf(1, (original.height * scale).toInt())
            try {
                val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    Canvas(image).apply {
                        drawColor(Color.WHITE)
                        drawBitmap(original, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                    check(image.compress(Bitmap.CompressFormat.JPEG, 87, data))
                } finally { image.recycle() }
            } finally { original.recycle() }
            val body = Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP)
            AgentModelClient.ModelImage(reference = "data:image/jpeg;base64,$body", mimeType = "image/jpeg",
                bytes = data.size(), width = w, height = h, source = "mean-inline")
        }
    }

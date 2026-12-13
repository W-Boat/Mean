package io.github.mangi.eta.mean.library

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SHARE_FOLDER = "shared_images/mean-publications"
private const val MAX_SHARED_PAGES = 32
private const val CACHE_AGE = 6 * 60 * 60 * 1000L
private val shareCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

// A recipient may still be reading after the export screen closes. Keep only the directory path
// while the process lives. A later open of the library handles interrupted cleanup after restart.
internal fun expirePublication(directory: File) {
    shareCleanup.launch {
        delay(CACHE_AGE)
        runCatching { directory.deleteRecursively() }
    }
}

internal fun cleanPublicationCache(context: Context) {
    val cutoff = System.currentTimeMillis() - CACHE_AGE
    File(context.cacheDir, SHARE_FOLDER).listFiles()?.forEach { folder ->
        if (folder.isDirectory && folder.lastModified() < cutoff) folder.deleteRecursively()
    }
}

private fun Publication.pageName(page: Int) = "$fileStem-${page.toString().padStart(4, '0')}.png"

private fun Publication.imageFiles(split: Boolean, output: (String, Int, (java.io.OutputStream) -> Unit) -> Unit): Int {
    var count = 0
    val volumes = if (split) separate() else listOf(this)
    volumes.forEachIndexed { index, volume ->
        val prefix = if (split) "${(index + 1).toString().padStart(4, '0')}-" else ""
        volume.renderImages { page, encode -> output(prefix + volume.pageName(page), ++count, encode) }
    }
    return count
}

internal fun Publication.documentName(index: Int, format: PublicationFormat): String =
    "${(index + 1).toString().padStart(4, '0')}-$fileStem.${format.extension}"

/** Only newly created documents belong to the operation. Never delete a user-selected folder. */
internal fun Publication.saveTo(resolver: ContentResolver, target: Uri, format: PublicationFormat, onPage: (Int) -> Unit): Int =
    saveTo(resolver, target, format, false, onPage)

internal fun Publication.saveTo(resolver: ContentResolver, target: Uri, format: PublicationFormat, separate: Boolean, onPage: (Int) -> Unit): Int {
    require(target.scheme == ContentResolver.SCHEME_CONTENT)
    val created = mutableListOf<Uri>()
    var completed = false
    try {
        val count = if (format == PublicationFormat.IMAGE) {
            val folder = DocumentsContract.buildDocumentUriUsingTree(target, DocumentsContract.getTreeDocumentId(target))
            imageFiles(separate) { file, page, encode ->
                checkExportActive()
                val child = requireNotNull(DocumentsContract.createDocument(resolver, folder, format.mime, file))
                created.add(child)
                requireNotNull(resolver.openOutputStream(child, "wt")).buffered().use(encode)
                onPage(page)
            }
        } else if (separate) {
            val folder = DocumentsContract.buildDocumentUriUsingTree(target, DocumentsContract.getTreeDocumentId(target))
            this.separate().forEachIndexed { index, chapter ->
                checkExportActive()
                val child = requireNotNull(DocumentsContract.createDocument(resolver, folder, format.mime, chapter.documentName(index, format)))
                created.add(child)
                requireNotNull(resolver.openOutputStream(child, "wt")).use { chapter.write(format, it) }
                onPage(index + 1)
            }
            papers.size
        } else {
            // ACTION_CREATE_DOCUMENT always creates a distinct file, even if its name already exists.
            created.add(target)
            requireNotNull(resolver.openOutputStream(target, "wt")).use { write(format, it) }
            1
        }
        checkExportActive()
        completed = true
        return count
    } finally {
        if (!completed) created.forEach { uri -> runCatching { DocumentsContract.deleteDocument(resolver, uri) } }
    }
}

internal data class PublicationShare(val directory: File, val chooser: Intent, val packed: Boolean)

internal fun Publication.prepareShare(context: Context, format: PublicationFormat, onPage: (Int) -> Unit): PublicationShare =
    prepareShare(context, format, false, onPage)

internal fun Publication.prepareShare(context: Context, format: PublicationFormat, separate: Boolean, onPage: (Int) -> Unit): PublicationShare {
    val directory = File(context.cacheDir, "$SHARE_FOLDER/${UUID.randomUUID()}")
    check(directory.mkdirs())
    var prepared = false
    try {
        val files = arrayListOf<File>()
        if (format == PublicationFormat.IMAGE) {
            imageFiles(separate) { file, page, writePage ->
                val image = File(directory, file)
                image.outputStream().buffered().use(writePage)
                files.add(image)
                onPage(page)
            }
        } else if (separate) {
            this.separate().forEachIndexed { index, chapter ->
                checkExportActive()
                val document = File(directory, chapter.documentName(index, format))
                document.outputStream().use { chapter.write(format, it) }
                files.add(document)
                onPage(index + 1)
            }
        } else {
            val document = File(directory, "$fileStem.${format.extension}")
            document.outputStream().use { write(format, it) }
            files.add(document)
        }
        // Avoid oversized Binder intents and target apps that drop the end of a large gallery.
        val packed = files.size > MAX_SHARED_PAGES
        if (packed) {
            val bundle = File(directory, "$fileStem.zip")
            ZipOutputStream(bundle.outputStream().buffered()).use { zip ->
                zip.setLevel(0)
                for (file in files) {
                    checkExportActive()
                    zip.putNextEntry(ZipEntry(file.name))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    file.delete()
                }
            }
            files.clear()
            files.add(bundle)
        }
        val mime = if (packed) "application/zip" else format.mime
        val uris = files.mapTo(ArrayList<Uri>()) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it)
        }
        val grant = ClipData(name, arrayOf(mime), ClipData.Item(uris.first()))
        for (index in 1 until uris.size) grant.addItem(ClipData.Item(uris[index]))
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            clipData = grant
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "分享文稿").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        checkExportActive()
        prepared = true
        return PublicationShare(directory, chooser, packed)
    } finally {
        if (!prepared) directory.deleteRecursively()
    }
}

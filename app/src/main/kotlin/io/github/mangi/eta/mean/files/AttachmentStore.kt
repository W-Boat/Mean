package io.github.mangi.eta.mean.files

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import io.github.mangi.eta.mean.MeanVault
import io.github.mangi.eta.mean.engine.LinkPreview
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val MAX_BYTES = 96L * 1024 * 1024
private const val MAX_FILES = 32
private const val MAX_SELECTED = 8
private val safeId = Regex("[A-Za-z0-9_-]{1,128}")
private val hidden = Regex("[\\p{Cc}\\p{Cf}\\[\\]\\\\/]")

internal fun displayName(name: String): String = name.replace(hidden, " ").trim().prefixSafely(100).ifBlank { "附件" }

internal class FileTooLarge : IOException()

/** Enforces the limit even for a pipe with no known size or dishonest provider metadata. */
internal class BoundedInput(input: InputStream, private val limit: Long, private val checkActive: () -> Unit) :
    FilterInputStream(input) {
    private val hash = MessageDigest.getInstance("SHA-256")
    var count = 0L
        private set

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        checkActive()
        if (length == 0) return 0
        val n = super.read(bytes, offset, minOf(length.toLong(), limit - count + 1).toInt())
        if (n > 0) {
            count += n
            if (count > limit) throw FileTooLarge()
            hash.update(bytes, offset, n)
        }
        return n
    }

    override fun read(): Int {
        val buffer = ByteArray(1)
        return if (read(buffer, 0, 1) < 0) -1 else buffer[0].toInt() and 255
    }

    fun fingerprint(): String = hash.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

internal class AttachmentStore(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val vault = MeanVault(app)
    private val extractor = LocalMediaExtractor(app)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val jobs = ConcurrentHashMap<String, Job>()
    private val lock = Mutex()
    private val parseLock = Mutex()
    private val receiveLock = Mutex()
    private val files = MutableStateFlow<List<Attachment>>(emptyList())
    val items: StateFlow<List<Attachment>> = files.asStateFlow()
    private val pendingLoad = MutableStateFlow(true)
    private val messages = MutableStateFlow<Map<String, String>>(emptyMap())
    val notices: StateFlow<Map<String, String>> = messages.asStateFlow()
    private val open = MutableStateFlow<Pair<String, Int>?>(null)
    val requestedPreview: StateFlow<Pair<String, Int>?> = open.asStateFlow()

    fun openSource(paperId: String, source: String): Boolean {
        open.value = files.value.resolveSource(paperId, source, forSending = false) ?: return false
        return true
    }

    fun consumePreview(request: Pair<String, Int>) { open.compareAndSet(request, null) }

    init { refresh() }

    private fun notice(paperId: String, text: String) = messages.update { it + (paperId to text) }

    fun dismissNotice(paperId: String) = messages.update { it - paperId - "" }

    fun refresh() {
        pendingLoad.value = true
        scope.launch(Dispatchers.IO) {
            try {
                lock.withLock {
                    val loaded = vault.keys("files/").filter { it.endsWith("/meta") }.mapNotNull { key ->
                        try {
                            val item = json.decodeFromString<Attachment>(vault.read(key) ?: return@mapNotNull null)
                            require(item.id.matches(safeId) && item.paperId.matches(safeId) && item.root + "meta" == key)
                            if (jobs.containsKey(item.id)) return@mapNotNull null
                            if (item.busy) {
                                item.copy(state = AttachmentState.FAILED, selected = false,
                                    note = "上次解析中断，请重试或重新分享")
                            } else item.copy(name = displayName(item.name), selected = false)
                        } catch (_: Exception) { notice("", "部分附件记录无法读取"); null }
                    }
                    files.update { current ->
                        (current.filter { it.id in jobs.keys } + loaded).distinctBy { it.id }.sortedBy { it.createdAt }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice("", "附件库暂时无法读取，请重新打开") }
            finally { pendingLoad.value = false }
        }
    }

    fun importShared(paperId: String, uris: List<Uri>, text: String?, imageReady: ((String?) -> Unit)? = null) {
        require(paperId.matches(safeId))
        require(imageReady == null || uris.size == 1 && text == null)
        scope.launch(Dispatchers.IO) {
            pendingLoad.first { !it }
            lock.withLock {
                val distinct = uris.distinct()
                val capacity = MAX_FILES - files.value.count { it.paperId == paperId }
                if (capacity <= 0 && imageReady != null) scope.launch(Dispatchers.Main) { imageReady(null) }
                if (distinct.size + (if (text.isNullOrBlank()) 0 else 1) > capacity) notice(paperId, "每篇最多保存 $MAX_FILES 份附件，部分内容未导入")
                for (uri in distinct.take(capacity.coerceAtLeast(0))) {
                    // Never use Eta's ambient device permissions to read a third party's unsolicited Intent.
                    val granted = runCatching {
                        app.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
                    }.getOrDefault(false)
                    if (!granted || uri.scheme != "content" || uri.authority.isNullOrBlank() ||
                        uri.authority?.substringAfterLast('@')?.startsWith(app.packageName + ".") == true) {
                        notice(paperId, "此分享未提供有效读取授权，请从文件选择器添加")
                        if (imageReady != null) scope.launch(Dispatchers.Main) { imageReady(null) }
                        continue
                    }
                    schedule(newFile(paperId, "正在接收附件"), uri, null, imageReady = imageReady)
                }
                if (!text.isNullOrBlank() && distinct.size < capacity) {
                    schedule(newFile(paperId, "分享文字.txt").copy(mime = "text/plain"), null, text)
                }
            }
        }
    }

    private fun newFile(paperId: String, name: String) = Attachment(UUID.randomUUID().toString(), paperId, name)

    suspend fun addLink(paperId: String, preview: LinkPreview): String? = withContext(Dispatchers.IO) {
        require(paperId.matches(safeId) && preview.content.isNotBlank())
        pendingLoad.first { !it }
        lock.withLock {
            val bytes = preview.content.toByteArray()
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val known = files.value.filter { it.paperId == paperId }
            known.firstOrNull { it.fingerprint == hash && it.usable }?.let { return@withLock it.id }
            if (known.size >= MAX_FILES) return@withLock null
            val passages = PassageBuilder().apply { add("网页摘录", preview.content) }.finish("网页摘录").passages
            val source = newFile(paperId, displayName(preview.label) + ".txt").copy(mime = "text/plain", size = bytes.size.toLong(),
                fingerprint = hash, state = AttachmentState.READY, count = passages.size, note = "网页摘录 · 插入时的快照")
            try {
                vault.writeStream(source.root + "raw", bytes.inputStream())
                vault.write(source.root + "index", json.encodeToString(passages))
                ensureActive()
                vault.write(source.root + "meta", json.encodeToString(source))
                files.update { it + source }
                source.id
            } catch (error: Exception) {
                listOf("raw", "index", "meta").forEach { runCatching { vault.remove(source.root + it) } }
                throw error
            }
        }
    }

    private fun schedule(file: Attachment, uri: Uri?, sharedText: String?, expanded: Boolean = false,
                         imageReady: ((String?) -> Unit)? = null) {
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            var notified = false
            try {
                // Secure the temporary URI while Android still grants access. Slow OCR never blocks later copies.
                var duplicate: String? = null
                val stored = expanded || receiveLock.withLock {
                    update(file.id) { it.copy(queued = false) }
                    receive(file, uri, sharedText) { duplicate = it }
                }
                if (imageReady != null) {
                    val id = if (stored) file.id else duplicate
                    val preview = id?.let { imagePreview(it, null) }
                    val usable = preview != null && id != null && current(id)?.paperId == file.paperId
                    preview?.recycle()
                    withContext(Dispatchers.Main) { notified = true; imageReady(if (usable) id else null) }
                }
                if (!stored) return@launch
                parseLock.withLock {
                    currentCoroutineContext().ensureActive()
                    update(file.id) { it.copy(queued = false) }
                    val original = current(file.id) ?: return@withLock
                    val coroutine = currentCoroutineContext()
                    var parsed = vault.openStream(original.root + "raw").use { stream ->
                        extractor.extract(original, stream, expanded) { note ->
                            coroutine.ensureActive()
                            update(file.id) { it.copy(note = note) }
                        }
                    }
                    if (expanded && original.media) {
                        val speech = vault.read(original.root + "index")?.let { json.decodeFromString<List<Passage>>(it) }
                            .orEmpty().filter { it.location.endsWith(" · 本机听写") }
                        if (speech.isNotEmpty()) parsed = Extraction(parsed.passages + speech, true, "已保留本机听写节选，请核对原件")
                    }
                    coroutine.ensureActive()
                    lock.withLock publish@{
                        val latest = current(file.id) ?: return@publish
                        val result = when {
                            parsed.passages.isEmpty() -> AttachmentState.STORED
                            parsed.partial -> AttachmentState.PARTIAL
                            else -> AttachmentState.READY
                        }
                        vault.write(latest.root + "index", json.encodeToString(parsed.passages))
                        save(latest.copy(state = result, selected = latest.selected && parsed.passages.isNotEmpty(),
                            indexVersion = latest.indexVersion + (if (expanded) 1 else 0),
                            count = parsed.passages.size, note = parsed.note))
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (problem: Exception) {
                val message = when (problem) {
                    is FileTooLarge -> "超过 96 MiB，请分享节选或压缩后的副本"
                    is SecurityException -> "读取授权失效或文档受保护，请解锁后重新分享"
                    is java.util.zip.ZipException -> "压缩包损坏或格式不受支持"
                    is IOException -> "请检查剩余空间、文件完整性和解压大小限制"
                    else -> "本地解析未完成，可重试或换用其他格式"
                }
                lock.withLock {
                    val latest = current(file.id) ?: return@withLock
                    val failed = latest.copy(state = AttachmentState.FAILED, selected = false, note = message)
                    if (failed.fingerprint.isEmpty()) {
                        runCatching { vault.remove(failed.root + "raw") }
                        update(file.id) { failed }
                    } else runCatching { save(failed) }.onFailure { update(file.id) { failed } }
                }
            } finally {
                if (!notified && imageReady != null) scope.launch(Dispatchers.Main) { imageReady(null) }
            }
        }
        if (jobs.putIfAbsent(file.id, job) != null) { job.cancel(); return }
        job.invokeOnCompletion { jobs.remove(file.id, job) }
        files.update { all ->
            val queued = file.copy(queued = true)
            if (expanded) all.map { if (it.id == file.id) queued else it } else all + queued
        }
        job.start()
    }

    private suspend fun receive(file: Attachment, uri: Uri?, text: String?, onDuplicate: (String) -> Unit): Boolean {
        val context = currentCoroutineContext()
        val resolver = app.contentResolver
        if (uri != null) {
            var name = "附件"
            var bytes = -1L
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameColumn >= 0) name = displayName(cursor.getString(nameColumn).orEmpty())
                        if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) bytes = cursor.getLong(sizeColumn)
                    }
                }
            }
            val type = runCatching { resolver.getType(uri) }.getOrNull().orEmpty().take(120)
            update(file.id) { it.copy(name = name, mime = type, size = bytes.coerceAtLeast(0)) }
            if (bytes > MAX_BYTES) throw FileTooLarge()
            if (bytes >= 0 && app.noBackupFilesDir.usableSpace < bytes + 4_194_304L) throw IOException("Space")
        }
        context.ensureActive()
        val raw = if (uri != null) resolver.openInputStream(uri) ?: throw IOException("No input")
            else requireNotNull(text).byteInputStream()
        val input = BoundedInput(raw, MAX_BYTES) { context.ensureActive() }
        input.use { vault.writeStream(file.root + "raw", it) }
        val fingerprint = input.fingerprint()
        return lock.withLock {
            val latest = current(file.id) ?: return@withLock false
            if (files.value.alreadyPresent(file.paperId, file.id, fingerprint)) {
                files.value.firstOrNull { it.paperId == file.paperId && it.id != file.id && it.fingerprint == fingerprint }?.let { onDuplicate(it.id) }
                vault.remove(file.root + "raw")
                files.update { list -> list.filterNot { it.id == file.id } }
                notice(file.paperId, "这份资料已在文稿中")
                return@withLock false
            }
            save(latest.copy(state = AttachmentState.INDEXING, size = input.count, fingerprint = fingerprint, queued = true))
            true
        }
    }

    fun retry(id: String) {
        val item = current(id) ?: return
        if (item.busy || item.fingerprint.isEmpty()) return
        schedule(item.copy(state = AttachmentState.INDEXING, note = "", selected = false), null, null, expanded = true)
    }

    fun cancelParsing(id: String) {
        val file = current(id)?.takeIf { it.state == AttachmentState.INDEXING } ?: return
        val job = jobs[id] ?: return
        update(id) { it.copy(selected = false, note = "正在停止解析…") }
        job.cancel()
        scope.launch(Dispatchers.IO) {
            job.join()
            lock.withLock {
                val latest = current(id) ?: return@withLock
                if (!latest.busy || jobs[id]?.let { it !== job } == true) return@withLock
                val stopped = latest.afterCancellation()
                runCatching { save(stopped) }.onFailure {
                    update(id) { stopped }
                    notice(file.paperId, "已停止解析，未能保存状态。请检查剩余存储空间。")
                }
            }
        }
    }

    fun transcribe(id: String) {
        val original = current(id)?.takeIf { it.media && !it.busy && it.fingerprint.isNotEmpty() } ?: return
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                parseLock.withLock {
                    update(id) { it.copy(queued = false) }
                    val coroutine = currentCoroutineContext()
                    val pcm = vault.openStream(original.root + "raw").use { stream ->
                        LocalMediaExtractor.descriptor(app, stream) { fd ->
                            LocalAudio.decode(fd.fileDescriptor) { coroutine.ensureActive() }
                        }
                    }
                    val transcription = LocalAudio.transcribe(app, pcm) { progress -> update(id) { it.copy(note = progress) } }
                    check(transcription.isNotEmpty())
                    val existing = vault.read(original.root + "index")?.let { json.decodeFromString<List<Passage>>(it) }.orEmpty()
                    val passages = existing.filterNot { it.location.endsWith(" · 本机听写") } + transcription
                    coroutine.ensureActive()
                    lock.withLock publish@{
                        val latest = current(id) ?: return@publish
                        vault.write(latest.root + "index", json.encodeToString(passages))
                        save(latest.copy(state = AttachmentState.PARTIAL, selected = false, count = passages.size,
                            indexVersion = latest.indexVersion + 1,
                            note = "本机听写节选，最多前 90 秒，可能遗漏内容。请核对原音轨"))
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                update(id) { original.copy(selected = false, note = "未能转录，请确认系统支持本机文件听写，或分享字幕和转写稿") }
            }
        }
        if (jobs.putIfAbsent(id, job) != null) { job.cancel(); return }
        job.invokeOnCompletion { jobs.remove(id, job) }
        update(id) { it.copy(selected = false, state = AttachmentState.INDEXING, note = "准备音轨", queued = true) }
        job.start()
    }

    private fun current(id: String) = files.value.firstOrNull { it.id == id }

    private fun update(id: String, change: (Attachment) -> Attachment) {
        files.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    private fun save(item: Attachment) {
        // Consent lasts for this session. No backup or process restart can silently reactivate a grant.
        vault.write(item.root + "meta", json.encodeToString(item.copy(selected = false)))
        update(item.id) { active -> item.copy(selected = active.selected && (item.busy || item.usable)) }
    }

    fun select(id: String, selected: Boolean) {
        val item = current(id) ?: return
        if (!item.usable && !item.busy) return
        if (selected && files.value.count { it.paperId == item.paperId && it.selected } >= MAX_SELECTED) {
            notice(item.paperId, "最多同时使用 $MAX_SELECTED 份资料")
            return
        }
        // Revoke synchronously, including while a query is reading the encrypted index.
        update(id) { it.copy(selected = selected) }
    }

    fun setOcrOnly(id: String, enabled: Boolean) {
        val item = current(id) ?: return
        if (!item.picture || item.busy) return
        update(id) { it.copy(ocrOnly = enabled) }
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                val latest = current(id) ?: return@withLock
                runCatching { vault.write(latest.root + "meta", json.encodeToString(latest.copy(selected = false))) }
                    .onFailure { notice(item.paperId, "图片方式只在本次打开时生效") }
            }
        }
    }

    fun remove(id: String) {
        val item = current(id) ?: return
        files.update { all -> all.filterNot { it.id == id } }
        open.update { if (it?.first == id) null else it }
        val job = jobs[id]
        job?.cancel()
        scope.launch(Dispatchers.IO) {
            job?.join()
            lock.withLock {
                val failures = listOf("meta", "index", "raw").filter { key ->
                    runCatching { vault.remove(item.root + key) }.isFailure
                }
                if (failures.isNotEmpty()) notice(item.paperId, "部分本机副本未能清除，请重新打开检查")
            }
        }
    }

    fun removePaper(paperId: String) {
        scope.launch {
            pendingLoad.first { !it }
            files.value.filter { it.paperId == paperId }.forEach { remove(it.id) }
        }
    }

    suspend fun preview(id: String): List<Passage> = withContext(Dispatchers.IO) {
        val file = current(id)?.takeIf { it.usable } ?: return@withContext emptyList()
        val text = vault.read(file.root + "index") ?: return@withContext emptyList()
        json.decodeFromString<List<Passage>>(text)
    }

    /** Destination is returned only by the user-driven system create-document picker. */
    fun exportOriginal(paperId: String, id: String, destination: Uri) {
        val file = current(id)?.takeIf { it.paperId == paperId && !it.busy } ?: return
        if (destination.scheme != "content") return
        scope.launch(Dispatchers.IO) {
            try {
                vault.openStream(file.root + "raw").use { input ->
                    val output = app.contentResolver.openOutputStream(destination, "w") ?: throw IOException("No output")
                    output.use {
                        val buffer = ByteArray(65536)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            if (current(id)?.paperId != paperId) throw IOException("Removed")
                            val n = input.read(buffer)
                            if (n < 0) break
                            it.write(buffer, 0, n)
                        }
                    }
                }
                notice(paperId, "已将原件保存到所选位置")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice(paperId, "原件导出未完成，目标位置可能有不完整的副本") }
        }
    }

    suspend fun imagePreview(id: String, page: Int?): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        val file = current(id) ?: return@withContext null
        try {
            vault.openStream(file.root + "raw").use { stream -> extractor.preview(file, stream, page) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }

    suspend fun inlineImage(paperId: String, id: String): android.graphics.Bitmap? {
        val file = current(id)?.takeIf { it.paperId == paperId && !it.busy } ?: return null
        val bitmap = imagePreview(id, null) ?: return null
        if (current(id)?.root != file.root) { bitmap.recycle(); return null }
        return bitmap
    }

    fun blockingReason(paperId: String): String? {
        val all = files.value.filter { it.paperId == paperId }
        val selected = all.filter { it.selected }
        return when {
            pendingLoad.value -> "正在打开本机资料"
            all.isEmpty() -> null
            selected.isEmpty() -> "请在附件页选择允许引用的资料"
            selected.any { it.busy } -> "文稿中的资料还在解析，请稍后重试"
            selected.any { !it.usable } -> "部分资料未能解析，请重新选择"
            else -> null
        }
    }

    fun permits(paperId: String, sources: List<String>): Boolean {
        val known = files.value
        return sources.all { known.resolveSource(paperId, it, forSending = true) != null }
    }

    suspend fun prepare(paperId: String, question: String, maxChars: Int = 6000): SourceContext = withContext(Dispatchers.IO) {
        pendingLoad.first { !it }
        val selected = files.value.filter { it.paperId == paperId && it.selected }.map { it.id }
        if (selected.isEmpty()) return@withContext SourceContext()
        val ready = withTimeoutOrNull(60_000) {
            files.first { list ->
                val live = list.filter { it.id in selected && it.selected }
                live.size != selected.size || live.none { it.busy }
            }
        } ?: return@withContext SourceContext()
        val usable = ready.filter { it.id in selected && it.paperId == paperId && it.selected && it.usable }
        if (usable.size != selected.size) return@withContext SourceContext()
        val groups = usable.map { file ->
            currentCoroutineContext().ensureActive()
            val passages = try { preview(file.id) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { emptyList() }
            if (passages.isEmpty()) {
                notice(paperId, "索引不可用，请重新解析后再试")
                return@withContext SourceContext()
            }
            // Keep a small candidate set per source while ranking the other files.
            AttachmentIndex.rank(file, passages, question).take(maxOf(16, maxChars.coerceIn(0, 64_000) / 250))
        }
        val result = AttachmentIndex.compose(groups, maxChars)
        if (permits(paperId, result.sources)) result else SourceContext()
    }

    suspend fun contextFor(paperId: String, question: String, maxChars: Int = 6000): String =
        prepare(paperId, question, maxChars).content

    suspend fun sourcesFor(paperId: String, question: String, maxChars: Int = 6000): List<String> =
        prepare(paperId, question, maxChars).sources
}

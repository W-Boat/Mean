package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.Paper
import io.github.mangi.eta.mean.Reply
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

private const val MAGIC = 0x4D504101 // MPA v1
private const val BLOCK = 64 * 1024
private const val TEXT_LIMIT = 32 * 1024 * 1024
private val processStaging = "library/staged/${UUID.randomUUID()}/"
private var cleanedPreviousProcess = false
private val attachmentPath = Regex("files/[A-Za-z0-9_-]{1,128}/[A-Za-z0-9_-]{1,128}/(raw|meta|index)")

/** A fresh salt derives a fresh archive key. The sequence authenticates order, names, every
 * compressed block, record boundaries, and an explicit end marker, including an empty archive. */
private class ArchiveCipher(password: CharArray, salt: ByteArray) {
    private val key = PBEKeySpec(password, salt, 600_000, 256).let { spec ->
        try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
    private var sequence = 0L
    private fun cipher(mode: Int) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        val nonce = ByteBuffer.allocate(12).putInt(MAGIC).putLong(sequence++).array()
        init(mode, key, GCMParameterSpec(128, nonce))
    }

    fun send(target: DataOutputStream, bytes: ByteArray, size: Int = bytes.size) {
        val sealed = cipher(Cipher.ENCRYPT_MODE).doFinal(bytes, 0, size)
        target.writeInt(sealed.size)
        target.write(sealed)
    }

    fun receive(source: DataInputStream, max: Int): ByteArray {
        val length = source.readInt()
        require(length in 16..(max + 16))
        return cipher(Cipher.DECRYPT_MODE).doFinal(ByteArray(length).also { source.readFully(it) })
    }
}

private fun limitFor(key: String): Int = if (key.endsWith("/raw")) 96 * 1024 * 1024 else TEXT_LIMIT

internal fun packArchive(
    output: OutputStream,
    password: CharArray,
    keys: List<String>,
    open: (String) -> InputStream,
) {
    require(password.size >= 8 && keys.size <= 100_000)
    val manifest = keys.toSet()
    require(keys.size == manifest.size && keys.all { PAPER_PREFIX + ownerOf(it) in manifest })
    val out = DataOutputStream(output.buffered())
    val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
    out.writeInt(MAGIC)
    out.write(salt)
    val cipher = ArchiveCipher(password, salt)
    val plain = ByteArray(BLOCK)
    val packed = ByteArray(BLOCK + 1)
    val deflater = Deflater(Deflater.BEST_SPEED)
    try {
        for (key in keys) {
            ownerOf(key)
            cipher.send(out, key.toByteArray())
            open(key).use { input ->
                var remaining = limitFor(key)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val n = input.read(plain)
                    if (n < 0) break
                    if (n == 0) continue
                    remaining -= n
                    require(remaining >= 0)
                    deflater.reset()
                    deflater.setInput(plain, 0, n)
                    deflater.finish()
                    val size = deflater.deflate(packed, 1, n)
                    if (deflater.finished() && size < n) {
                        packed[0] = 1
                        cipher.send(out, packed, size + 1)
                    } else {
                        packed[0] = 0
                        plain.copyInto(packed, 1, 0, n)
                        cipher.send(out, packed, n + 1)
                    }
                }
            }
            cipher.send(out, byteArrayOf())
        }
        cipher.send(out, byteArrayOf())
        out.flush()
    } finally {
        deflater.end()
    }
}

private fun ownerOf(path: String): String = when {
    path.startsWith(PAPER_PREFIX) -> path.removePrefix(PAPER_PREFIX).also { require(it.matches(PAPER_ID)) }
    path.matches(attachmentPath) -> path.split('/')[1]
    else -> error("Unknown backup record")
}

private fun checkAttachment(meta: JsonObject, key: String) {
    require(meta.string("paperId") == ownerOf(key) && meta.string("id") == key.split('/')[2])
    require(meta.string("name").isNotBlank())
}

internal fun unpackArchive(input: InputStream, password: CharArray, consume: (String, InputStream) -> Unit) {
    val source = DataInputStream(input.buffered())
    require(source.readInt() == MAGIC)
    val cipher = ArchiveCipher(password, ByteArray(32).also { source.readFully(it) })
    val seen = mutableSetOf<String>()
    while (true) {
        val key = cipher.receive(source, 512).decodeToString(throwOnInvalidSequence = true)
        if (key.isEmpty()) break
        ownerOf(key)
        require(seen.add(key) && seen.size <= 100_000)
        val stream = object : InputStream() {
            private var part = ByteArrayInputStream(byteArrayOf())
            private var ended = false
            private var budget = limitFor(key)

            private fun ready(): Boolean {
                if (part.available() > 0) return true
                if (ended) return false
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val bytes = cipher.receive(source, BLOCK + 1)
                if (bytes.isEmpty()) {
                    ended = true
                    return false
                }
                part = when (bytes[0].toInt()) {
                    0 -> ByteArrayInputStream(bytes, 1, bytes.size - 1)
                    1 -> {
                        val inflate = Inflater()
                        try {
                            inflate.setInput(bytes, 1, bytes.size - 1)
                            val target = ByteArray(BLOCK + 1)
                            val size = inflate.inflate(target)
                            require(size in 1..BLOCK && inflate.finished() && inflate.remaining == 0)
                            ByteArrayInputStream(target, 0, size)
                        } finally { inflate.end() }
                    }
                    else -> error("Unsupported compression")
                }
                require(part.available() in 1..budget)
                budget -= part.available()
                return true
            }
            override fun read(): Int = if (ready()) part.read() else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int = when {
                len == 0 -> 0
                ready() -> part.read(b, off, len)
                else -> -1
            }
        }
        consume(key, stream)
        require(stream.read() == -1)
    }
    require(source.read() == -1)
    require(seen.all { PAPER_PREFIX + ownerOf(it) in seen })
}

internal fun PaperLibrary.backup(output: OutputStream, password: CharArray) = synchronized(libraryLock) {
    rollbackInterruptedImport(vault)
    val papers = vault.keys(PAPER_PREFIX).toSet()
    require(papers.isNotEmpty())
    val attachments = vault.keys("files/").filter { it.matches(attachmentPath) && PAPER_PREFIX + ownerOf(it) in papers }
    packArchive(output, password, papers.toList() + attachments, vault::openStream)
}

/** Import never overwrites an existing paper, including a trashed one. The intent log can only
 * contain new keys from the library or attachment namespaces. Readers recover interrupted writes. */
internal fun rollbackInterruptedImport(vault: LibraryStorage) {
    if (!cleanedPreviousProcess) {
        vault.keys("library/staged/").filterNot { it.startsWith(processStaging) }.forEach(vault::remove)
        cleanedPreviousProcess = true
    }
    val value = vault.read(IMPORT_LOG) ?: return
    val paths = libraryJson.decodeFromString<List<String>>(value)
    for (key in paths) {
        ownerOf(key)
        vault.remove(key)
    }
    vault.remove(IMPORT_LOG)
    libraryEpoch++
}

internal class ImportPreview(private val vault: LibraryStorage) {
    private val prefix = "$processStaging${UUID.randomUUID()}/"
    private val paths = mutableListOf<String>()
    var count = 0
        private set
    var conflicts = 0
        private set
    val attachments: Int get() = paths.count { it.endsWith("/meta") }

    fun prepare(input: InputStream, type: ImportType, password: CharArray): ImportPreview {
        try {
            when (type) {
                ImportType.MEAN -> unpackArchive(input, password) { key, stream ->
                    paths.add(key)
                    when {
                        key.startsWith(PAPER_PREFIX) -> {
                            val journal = libraryJson.decodeFromString<PaperJournal>(stream.reader().readText())
                            require(journal.head.id == ownerOf(key))
                            journal.validate()
                            vault.write(prefix + key, libraryJson.encodeToString(journal))
                        }
                        key.endsWith("/meta") -> {
                            val original = libraryJson.parseToJsonElement(stream.reader().readText()).jsonObject
                            checkAttachment(original, key)
                            val meta = JsonObject(original + ("selected" to JsonPrimitive(false)))
                            vault.write(prefix + key, meta.toString())
                        }
                        else -> vault.writeStream(prefix + key, stream)
                    }
                }
                ImportType.ETA -> legacyPapers(readDocument(input)).forEach(::stage)
                ImportType.MARKDOWN -> {
                    val text = readDocument(input).removePrefix("\uFEFF")
                    require(text.isNotBlank())
                    stage(Paper(id = UUID.nameUUIDFromBytes("markdown:$text".toByteArray()).toString(), text = text, learning = false))
                }
            }
            val current = synchronized(libraryLock) {
                rollbackInterruptedImport(vault)
                (vault.keys(PAPER_PREFIX) + vault.keys("files/").filter { it.matches(attachmentPath) }).map(::ownerOf).toSet()
            }
            count = paths.count { it.startsWith(PAPER_PREFIX) }
            require(count > 0)
            conflicts = paths.count { it.startsWith(PAPER_PREFIX) && ownerOf(it) in current }
            return this
        } catch (problem: Throwable) {
            discard()
            throw problem
        }
    }

    private fun stage(paper: Paper) {
        val key = PAPER_PREFIX + paper.id
        require(key !in paths)
        paths.add(key)
        vault.write(prefix + key, libraryJson.encodeToString(PaperJournal(paper)))
    }

    fun commit(): Int = synchronized(libraryLock) {
        rollbackInterruptedImport(vault)
        val existing = (vault.keys(PAPER_PREFIX) + vault.keys("files/").filter { it.matches(attachmentPath) }).map(::ownerOf).toSet()
        val fresh = paths.filter { ownerOf(it) !in existing }.sortedBy { it.startsWith(PAPER_PREFIX) }
        vault.write(IMPORT_LOG, libraryJson.encodeToString(fresh))
        try {
            for (key in fresh) vault.openStream(prefix + key).use { vault.writeStream(key, it) }
            vault.remove(IMPORT_LOG)
            libraryEpoch++
        } catch (problem: Throwable) {
            rollbackInterruptedImport(vault)
            throw problem
        } finally { discard() }
        fresh.count { it.startsWith(PAPER_PREFIX) }
    }

    fun discard() {
        for (key in paths) vault.remove(prefix + key)
        paths.clear()
    }
}

internal enum class ImportType { MEAN, ETA, MARKDOWN }

private fun readDocument(input: InputStream): String {
    val buffer = ByteArray(8192)
    val data = java.io.ByteArrayOutputStream()
    while (true) {
        val size = input.read(buffer)
        if (size == -1) break
        require(data.size() + size <= 12 * 1024 * 1024)
        data.write(buffer, 0, size)
    }
    return data.toByteArray().decodeToString(throwOnInvalidSequence = true)
}

internal fun legacyPapers(raw: String): List<Paper> {
    val doc = libraryJson.parseToJsonElement(raw).jsonObject
    val messages = doc.getValue("messages").jsonArray.map { it.jsonObject }.groupBy { it.string("conversationId") }
    return doc.getValue("conversations").jsonArray.map { row ->
        val old = row.jsonObject
        val id = old.string("id").also { require(it.isNotBlank()) }
        val text = StringBuilder()
        val replies = mutableListOf<Reply>()
        var question = ""
        for (message in messages[id].orEmpty().sortedBy { it["sortIndex"]?.jsonPrimitive?.longOrNull ?: 0L }) {
            when (message.string("type").lowercase()) {
                "user" -> {
                    if (text.isNotEmpty()) text.append("\n\n")
                    question = message.string("content")
                    text.append(question)
                }
                "assistant" -> replies += Reply(anchor = text.length, text = message.string("content"), question = question)
            }
        }
        Paper(id = UUID.nameUUIDFromBytes("eta:$id".toByteArray()).toString(), title = old.string("title"),
            text = text.toString(), replies = replies, tags = listOf("Eta"), learning = false,
            createdAt = old["createdAt"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis(),
            updatedAt = old["updatedAt"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis())
    }
}

package io.github.mangi.eta.mean

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Blocking. Each record has an independent content key wrapped by Android Keystore.
 * Authenticated chunks keep large attachments bounded even on providers that buffer GCM.
 */
internal class MeanVault(context: Context) {
    private val root = File(context.applicationContext.noBackupFilesDir, "mean-v1")

    private fun location(key: String): File {
        require(key.isNotBlank() && key.length <= 4096)
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(root, android.util.Base64.encodeToString(digest, 11) + ".vault")
    }

    fun read(key: String): String? = try {
        openStream(key).bufferedReader().use { it.readText() }
    } catch (e: java.io.FileNotFoundException) {
        if (location(key).exists()) throw e
        null
    }

    fun write(key: String, value: String) = writeStream(key, value.byteInputStream())

    fun remove(key: String) {
        val file = location(key)
        synchronized(lock(file)) {
            AtomicFile(file).delete()
            check(!file.exists())
            names.remove(file.path)
        }
    }

    fun keys(prefix: String): List<String> = root.listFiles().orEmpty().mapNotNull { file ->
        if (file.extension != "vault") return@mapNotNull null
        synchronized(lock(file)) {
            if (!file.exists()) return@synchronized null
            val name = names[file.path] ?: DataInputStream(file.inputStream()).use {
                readHeader(it, file).first.also { key -> names[file.path] = key }
            }
            name.takeIf { it.startsWith(prefix) }
        }
    }

    fun writeStream(key: String, input: InputStream) {
        val file = location(key)
        synchronized(lock(file)) {
            if (!root.isDirectory && !root.mkdirs() && !root.isDirectory) throw IOException("Vault directory")
            val record = AtomicFile(file)
            val raw = record.startWrite()
            try {
                val output = DataOutputStream(raw.buffered())
                val content = ByteArray(32).also(random::nextBytes)
                val cipher = Cipher.getInstance(TRANSFORM).apply {
                    init(Cipher.ENCRYPT_MODE, master)
                    updateAAD(file.name.toByteArray())
                }
                val header = cipher.doFinal(content + key.toByteArray())
                output.writeInt(MAGIC)
                check(cipher.iv.size == 12)
                output.write(cipher.iv)
                output.writeInt(header.size)
                output.write(header)
                val dataKey = SecretKeySpec(content, "AES")
                val buffer = ByteArray(CHUNK)
                var sequence = 0L
                while (true) {
                    val length = input.read(buffer).coerceAtLeast(0)
                    val bytes = chunk(dataKey, sequence++, Cipher.ENCRYPT_MODE).doFinal(buffer, 0, length)
                    output.writeInt(bytes.size)
                    output.write(bytes)
                    if (length == 0) break
                }
                output.flush()
                record.finishWrite(raw)
                names[file.path] = key
            } catch (problem: Throwable) {
                record.failWrite(raw)
                throw problem
            }
        }
    }

    private fun readHeader(input: DataInputStream, file: File): Pair<String, SecretKey> {
        if (input.readInt() != MAGIC) throw IOException("Vault version")
        val nonce = ByteArray(12).also { input.readFully(it) }
        val length = input.readInt()
        if (length !in 49..16432) throw IOException("Vault header")
        val decrypted = Cipher.getInstance(TRANSFORM).run {
            init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, nonce))
            updateAAD(file.name.toByteArray())
            doFinal(ByteArray(length).also { input.readFully(it) })
        }
        val name = decrypted.decodeToString(32)
        if (location(name) != file) throw IOException("Vault record mismatch")
        return name to SecretKeySpec(decrypted, 0, 32, "AES")
    }

    fun openStream(key: String): InputStream {
        val file = location(key)
        val input = synchronized(lock(file)) { DataInputStream(AtomicFile(file).openRead().buffered()) }
        val dataKey = try { readHeader(input, file).second } catch (failure: Throwable) {
            input.close()
            throw failure
        }
        return object : InputStream() {
            private var part = ByteArrayInputStream(byteArrayOf())
            private var sequence = 0L
            private var ended = false

            private fun ready(): Boolean {
                if (part.available() > 0) return true
                if (ended) return false
                val length = input.readInt()
                if (length !in 16..CHUNK + 16) throw IOException("Vault chunk")
                val bytes = chunk(dataKey, sequence++, Cipher.DECRYPT_MODE)
                    .doFinal(ByteArray(length).also { input.readFully(it) })
                ended = bytes.isEmpty()
                if (ended && input.read() != -1) throw IOException("Trailing vault data")
                part = ByteArrayInputStream(bytes)
                return !ended
            }

            override fun read(): Int = if (ready()) part.read() else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int = when {
                len == 0 -> 0
                !ready() -> -1
                else -> part.read(b, off, len)
            }
            override fun close() = input.close()
        }
    }

    private companion object {
        const val MAGIC = 0x4d454101
        const val CHUNK = 65536
        const val TRANSFORM = "AES/GCM/NoPadding"
        val names = ConcurrentHashMap<String, String>()
        val random = SecureRandom()
        val locks = Array(64) { Any() }
        fun lock(file: File) = locks[file.hashCode() and 63]
        val master: SecretKey by lazy {
            val alias = "mean.paper.v1"
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
                generateKey()
            }
        }
        fun chunk(key: SecretKey, sequence: Long, mode: Int): Cipher = Cipher.getInstance(TRANSFORM).apply {
            val nonce = java.nio.ByteBuffer.allocate(12).putInt(MAGIC).putLong(sequence).array()
            init(mode, key, GCMParameterSpec(128, nonce))
        }
    }
}

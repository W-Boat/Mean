package io.github.mangi.eta.mean.mind

import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.encodeToString

/** Portable, separately opt-in backup. No provider credentials or document bodies. */
internal object MindBackup {
    private val magic = "MEAN-MIND-1\n".toByteArray()
    private const val LIMIT = 32 * 1024 * 1024
    private const val ROUNDS = 600_000

    private fun cipher(passphrase: CharArray, salt: ByteArray, iv: ByteArray, mode: Int): Cipher {
        require(passphrase.size in 10..256)
        val spec = PBEKeySpec(passphrase, salt, ROUNDS, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                updateAAD(magic)
            }
        } finally { key.fill(0) }
    }

    fun write(state: MindState, passphrase: CharArray, output: OutputStream) {
        require(state.ready)
        val entropy = SecureRandom()
        val salt = ByteArray(24).also(entropy::nextBytes)
        val iv = ByteArray(12).also(entropy::nextBytes)
        val data = mindJson.encodeToString(state).toByteArray()
        try {
            require(data.size + 16 <= LIMIT)
            val encrypted = cipher(passphrase, salt, iv, Cipher.ENCRYPT_MODE).doFinal(data)
            output.write(magic)
            output.write(salt)
            output.write(iv)
            output.write(encrypted)
            output.flush()
        } finally { data.fill(0) }
    }

    fun read(passphrase: CharArray, input: InputStream): MindState {
        val header = java.io.DataInputStream(input)
        require(ByteArray(magic.size).also { header.readFully(it) }.contentEquals(magic))
        val salt = ByteArray(24).also { header.readFully(it) }
        val iv = ByteArray(12).also { header.readFully(it) }
        val data = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = header.read(buffer)
            if (count < 0) break
            require(count > 0 && data.size() + count <= LIMIT)
            data.write(buffer, 0, count)
        }
        val decoded = cipher(passphrase, salt, iv, Cipher.DECRYPT_MODE).doFinal(data.toByteArray())
        try {
            val state = mindJson.decodeFromString<MindState>(decoded.decodeToString(throwOnInvalidSequence = true))
            return state.validated().copy(ready = true)
        } finally { decoded.fill(0) }
    }
}

/** The same validation protects both the primary vault and portable backups. */
internal fun MindState.validated(): MindState {
    require(schema == 1 && memories.size <= 2000 && encounters.size <= 640 && feedback.size <= 1200)
    require(mood in hearts && name.length <= 32 && character.length <= 360 && validWakeAlias(alias))
    require(bindings.all { (key, intent) -> key != "@" && key in gestures && intent in gestures.values })
    require(guidance.size <= 2000 && guidance.all { it.text.length <= 360 && it.source.isNotBlank() && it.id.isNotBlank() })
    require(guidance.distinctBy { it.id }.size == guidance.size)
    require(memories.distinctBy { it.id }.size == memories.size)
    require(memories.all { it.id.isNotBlank() && it.day in 0..3_000_000 && it.text.length <= 2000 &&
        (it.expires == null || it.expires in 0..3_000_000) && it.id != it.replaces && it.id != it.derivedFrom })
    require(encounters.distinctBy { it.id }.size == encounters.size)
    require(encounters.all { it.day in 0..3_000_000 && it.id.isNotBlank() && it.probability in 0.0..1.0 })
    require(feedback.distinctBy { it.id }.size == feedback.size)
    return warm()
}

package io.github.mangi.eta.mean.library

import io.github.mangi.eta.mean.MeanVault
import java.io.InputStream

/** One small boundary for the encrypted store and the fault-injection tests used in CI. */
internal interface LibraryStorage {
    fun keys(prefix: String): List<String>
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
    fun openStream(key: String): InputStream
    fun writeStream(key: String, input: InputStream)
}

internal class EncryptedLibraryStorage(private val vault: MeanVault) : LibraryStorage {
    override fun keys(prefix: String) = vault.keys(prefix)
    override fun read(key: String) = vault.read(key)
    override fun write(key: String, value: String) { vault.write(key, value) }
    override fun remove(key: String) { vault.remove(key) }
    override fun openStream(key: String) = vault.openStream(key)
    override fun writeStream(key: String, input: InputStream) { vault.writeStream(key, input) }
}

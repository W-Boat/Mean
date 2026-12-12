package io.github.mangi.eta.mean.desktop

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.security.*
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.*
import javax.security.auth.x500.X500Principal

internal class LocalHttps private constructor(val listener: SSLServerSocket, val fingerprint: String, private val alias: String) {
    val host = "${listener.inetAddress.hostAddress}:${listener.localPort}"
    fun destroyKey() = store().deleteEntry(alias)

    companion object {
        private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        fun address(context: Context): Inet4Address? {
            val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
            val network = manager.activeNetwork ?: return null
            val caps = manager.getNetworkCapabilities(network) ?: return null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
            return manager.getLinkProperties(network)?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()
                ?.firstOrNull { it.isSiteLocalAddress }
        }

        // The web identity is independent of the vault, app signing keys and provider credentials.
        @Synchronized fun open(address: Inet4Address): LocalHttps {
            val prefix = "mean-desktop-"
            val keys = store()
            keys.aliases().toList().filter { it.startsWith(prefix) }.forEach(keys::deleteEntry)
            val alias = prefix + java.util.UUID.randomUUID()
            val now = System.currentTimeMillis()
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setCertificateSubject(X500Principal("CN=${address.hostAddress}"))
                .setCertificateSerialNumber(BigInteger(120, SecureRandom()).add(BigInteger.ONE))
                .setCertificateNotBefore(Date(now - 60000)).setCertificateNotAfter(Date(now + 3660000)).setKeySize(256).build()
            val pair = KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
            val cert = keys.getCertificate(alias) as X509Certificate
            val id = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02X".format(it) }
            val manager = object : X509ExtendedKeyManager() {
                override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = null
                override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = null
                override fun getServerAliases(type: String?, issuers: Array<out Principal>?) = if (type == "EC") arrayOf(alias) else null
                override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) = alias.takeIf { type == "EC" }
                override fun chooseEngineServerAlias(type: String?, issuers: Array<out Principal>?, engine: SSLEngine?) = alias.takeIf { type == "EC" }
                override fun getCertificateChain(name: String?) = arrayOf(cert).takeIf { name == alias }
                override fun getPrivateKey(name: String?) = pair.private.takeIf { name == alias }
            }
            val ssl = SSLContext.getInstance("TLS").apply { init(arrayOf(manager), null, SecureRandom()) }
            val server = ssl.serverSocketFactory.createServerSocket() as SSLServerSocket
            server.enabledProtocols = server.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
            server.bind(InetSocketAddress(address, 0), 8)
            return LocalHttps(server, id, alias)
        }
    }
}

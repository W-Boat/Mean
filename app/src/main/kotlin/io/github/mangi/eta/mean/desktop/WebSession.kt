package io.github.mangi.eta.mean.desktop

import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal class WebSession(private val clock: () -> Long) {
    private val random = SecureRandom()
    private val created = clock()
    private var last = created
    private var tries = 0
    private var token = ""
    private var locked = false
    private var timeoutAtClose = false
    val code = random.nextInt(100_000_000).toString().padStart(8, '0')
    val paired get() = synchronized(this) { token.isNotEmpty() && !expired() }
    private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    @Synchronized fun remainingMs(): Long {
        if (locked) return 0L
        val idleLimit = if (token.isEmpty()) 180_000L else 900_000L
        return (minOf(created + 3_600_000L, last + idleLimit) - clock()).coerceAtLeast(0L)
    }

    @Synchronized fun serviceRemainingMs(): Long = if (locked) 0L else (3_600_000L - (clock() - created)).coerceAtLeast(0L)

    // The UI samples the reason after the socket owner has already erased the token.
    @Synchronized fun timedOut(): Boolean = if (locked) timeoutAtClose else remainingMs() == 0L
    @Synchronized fun expired(): Boolean = locked || timedOut()

    @Synchronized fun pair(pin: String): String? {
        if (expired() || token.isNotEmpty()) return null
        if (!same(pin, code)) {
            if (++tries >= 5) locked = true
            return null
        }
        last = clock()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes)).also { token = it }
    }

    @Synchronized fun authorize(value: String?): Boolean {
        if (!paired || !same(value.orEmpty(), "Bearer $token")) return false
        last = clock()
        return true
    }
    @Synchronized fun revoke() {
        if (!locked) timeoutAtClose = timedOut()
        locked = true
        token = ""
    }
}

internal data class WebRequest(val method: String, val uri: URI, val headers: Map<String, String>, val body: String)

/** One bounded request per TLS connection. No proxies, forwarded hosts, chunking or CORS. */
internal fun readWebRequest(input: InputStream, host: String): WebRequest {
    var remaining = 16384
    fun line(): String = buildString {
        while (true) {
            require(--remaining > 0)
            val c = input.read()
            if (c == 13) { require(input.read() == 10); break }
            require(c in 32..126)
            append(c.toChar())
        }
    }
    val start = line().split(' ')
    require(start.size == 3 && start[2] == "HTTP/1.1" && start[0] in setOf("GET", "POST"))
    val uri = URI(start[1])
    require(uri.rawPath.startsWith('/') && uri.rawAuthority == null && !uri.isAbsolute && uri.rawFragment == null)
    val headers = mutableMapOf<String, String>()
    while (true) {
        val text = line()
        if (text.isEmpty()) break
        val key = text.substringBefore(':').lowercase()
        require(':' in text && key.isNotBlank() && key == key.trim() && key !in headers)
        headers[key] = text.substringAfter(':').trim()
    }
    require(headers["host"] == host && "transfer-encoding" !in headers)
    require(headers["origin"]?.let { it == "https://$host" } != false)
    if (uri.rawPath.startsWith("/api/")) require(headers["sec-fetch-site"]?.let { it == "same-origin" } != false)
    val size = (headers["content-length"] ?: "0").toInt()
    if (start[0] == "POST") {
        require(headers["origin"] == "https://$host" && headers["x-mean"] == "1" && size in 0..262144)
        require(headers["content-type"]?.substringBefore(';')?.trim() == "application/json")
    } else require(size == 0)
    val bytes = ByteArray(size)
    java.io.DataInputStream(input).readFully(bytes)
    return WebRequest(start[0], uri, headers, bytes.decodeToString(throwOnInvalidSequence = true))
}

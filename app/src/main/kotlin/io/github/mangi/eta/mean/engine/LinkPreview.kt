package io.github.mangi.eta.mean.engine

import io.github.mangi.eta.mean.files.prefixSafely
import kotlinx.coroutines.flow.first
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

internal fun inlineCaption(raw: String, default: String, length: Int = 42): String {
    val value = raw.replace(Regex("[\\p{Cc}\\p{Cf}\\[\\]\\\\`*_<>]+"), " ").replace(Regex("\\s+"), " ").trim().ifBlank { default }
    return if (value.length <= length) value else value.prefixSafely(length - 1).trimEnd() + "…"
}

internal data class LinkPreview(val url: String, val label: String, val content: String = "") {
    val destination get() = url.replace("(", "%28").replace(")", "%29")
    val markdown get() = "[${inlineCaption(label, "网页", 60)}]($destination)"
}

internal fun linkAddress(input: String): HttpUrl? {
    val value = input.trim()
    if (value.length !in 1..2048 || value.any { it.isWhitespace() || it == '\\' }) return null
    val url = (if ("://" !in value) "https://$value" else value).toHttpUrlOrNull() ?: return null
    return url.takeIf { it.username.isBlank() && it.password.isBlank() && it.toString().length <= 2000 }
}

internal fun previewAddressAllowed(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address.map { it.toInt() and 255 }
    if (bytes.size == 16) return bytes[0] in 0x20..0x3f && !(bytes[0] == 32 && bytes[1] in setOf(1, 2))
    val a = bytes[0]; val b = bytes[1]
    return a in 1..223 && !(a == 100 && b in 64..127 || a == 198 && b in 18..19 ||
        a == 192 && b == 0 || a == 203 && b == 0 && bytes[2] == 113 || a == 198 && b == 51 && bytes[2] == 100)
}

/** Only quick-bar insertions enter this client. Never resolve links found in pasted or model text. */
private object LinkReader {
    private val client by lazy {
        OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .callTimeout(10, TimeUnit.SECONDS).retryOnConnectionFailure(false).dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val records = Dns.SYSTEM.lookup(hostname)
                    if (records.isEmpty() || !records.all(::previewAddressAllowed)) throw UnknownHostException("非公开地址")
                    return records
                }
            }).build()
    }
    suspend fun read(engine: MeanEngine, url: HttpUrl): LinkPreview = withContext(Dispatchers.IO) {
        check(!engine.offline.value)
        require(url.isHttps && url.port == 443 && '.' in url.host && !url.host.endsWith(".local"))
        // Numeric hosts can bypass the DNS hook. Reject them before any connection.
        require(url.host.any { it in 'a'..'z' } && ':' !in url.host)
        val request = Request.Builder().url(url).header("Accept", "text/html, text/plain").build()
        val call = client.newCall(request)
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try { engine.offline.first { it } } finally { call.cancel() }
        }
        try {
            call.execute().use { response ->
                require(response.isSuccessful)
                val content = response.body
                val type = requireNotNull(content.contentType())
                require(type.type == "text" && type.subtype in setOf("html", "plain"))
                val bytes = content.byteStream().readNBytes(1_048_576)
                ensureActive()
                val doc = Jsoup.parse(bytes.inputStream(), type.charset()?.name(), url.toString())
                doc.select("script,style,template,form,iframe,nav,footer,aside,noscript,[hidden]").remove()
                val article = doc.selectFirst("article,main") ?: doc.body()
                val title = inlineCaption(doc.title().ifBlank { doc.selectFirst("h1")?.text().orEmpty() }, url.host, 28)
                val text = article.text().prefixSafely(60000)
                val lead = doc.selectFirst("meta[name=description],meta[property=og:description]")?.attr("content").orEmpty()
                    .ifBlank { article.selectFirst("p")?.text().orEmpty() }.ifBlank { text }
                val summary = inlineCaption(lead, "", 28)
                val label = if (summary.isBlank() || title == summary) title else "$title · $summary"
                LinkPreview(url.toString(), label, "$title\n${url.host}\n$summary\n$text")
            }
        } finally { watcher.cancel() }
    }
}

internal suspend fun MeanEngine.readInsertedLink(url: HttpUrl, confirmed: Boolean): LinkPreview {
    check(confirmed && !offline.value)
    return LinkReader.read(this, url)
}

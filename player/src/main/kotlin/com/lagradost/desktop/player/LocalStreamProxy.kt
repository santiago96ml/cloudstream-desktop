package com.lagradost.desktop.player

import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.ApplicationCall
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.ServerSocket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class ProxiedStreamSpec(
    val url: String,
    val referer: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val isM3u8Hint: Boolean = false,
)

/**
 * Localhost HTTP proxy on an ephemeral port that injects custom Referer/User-Agent/cookies
 * required by CloudStream extractors and rewrites `.m3u8` HLS playlists so `libmpv` and the
 * native downloader can fetch every variant, segment, and encryption key seamlessly.
 */
class LocalStreamProxy(
    private val clientProvider: (() -> OkHttpClient)? = null,
    private val maxSpecs: Int = 64,
) {
    private val specsLock = Any()
    private val specs = object : LinkedHashMap<String, ProxiedStreamSpec>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ProxiedStreamSpec>?): Boolean =
            size > maxSpecs
    }
    private val defaultClient: OkHttpClient by lazy { buildDefaultPermissiveClient() }

    @Volatile
    private var server: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>? = null

    @Volatile
    var port: Int = 0
        private set

    private fun httpClient(): OkHttpClient = clientProvider?.invoke() ?: defaultClient

    private fun buildDefaultPermissiveClient(): OkHttpClient {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        }
        val dispatcher = Dispatcher().apply {
            maxRequests = 128
            maxRequestsPerHost = 16
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .sslSocketFactory(sslContext.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    fun start(): Int {
        if (server != null) return port
        val freePort = ServerSocket(0).use { it.localPort }
        port = freePort
        val engine = embeddedServer(Netty, host = "127.0.0.1", port = freePort) {
            routing {
                get("/stream/{token}") { handleStreamRequest(call, isHead = false) }
                get("/stream/{token}/{hint}") { handleStreamRequest(call, isHead = false) }
                head("/stream/{token}") { handleStreamRequest(call, isHead = true) }
                head("/stream/{token}/{hint}") { handleStreamRequest(call, isHead = true) }
            }
        }
        engine.start(wait = false)
        server = engine
        return freePort
    }

    private fun decodeTargetUrl(call: ApplicationCall, spec: ProxiedStreamSpec): String? {
        val b64 = call.request.queryParameters["u"]
        if (!b64.isNullOrBlank()) {
            return runCatching {
                Base64.getUrlDecoder().decode(b64).toString(Charsets.UTF_8)
            }.getOrNull()
        }
        // Ktor queryParameters already URL-decodes values once; do NOT decode again.
        val rawUrl = call.request.queryParameters["url"]
        if (!rawUrl.isNullOrBlank()) {
            return rawUrl
        }
        return spec.url
    }

    private suspend fun handleStreamRequest(call: ApplicationCall, isHead: Boolean) {
        val token = call.parameters["token"]
        val spec = token?.let { synchronized(specsLock) { specs[it] } }
        if (token == null || spec == null) {
            call.respondText("Stream token not found", status = HttpStatusCode.NotFound)
            return
        }
        val targetUrl = decodeTargetUrl(call, spec)
        if (targetUrl.isNullOrBlank()) {
            call.respondText("Invalid stream target URL", status = HttpStatusCode.BadRequest)
            return
        }

        val rangeHeader = call.request.headers[HttpHeaders.Range]
        val hintParam = call.parameters["hint"].orEmpty()
        val targetPathLower = targetUrl.substringBefore('?').substringBefore('#').lowercase()
        val looksPlaylistRequest = spec.isM3u8Hint ||
            hintParam.endsWith(".m3u8", ignoreCase = true) ||
            targetPathLower.endsWith(".m3u8") ||
            targetPathLower.endsWith(".txt") ||
            targetUrl.contains(".m3u8", ignoreCase = true)

        val upstream: Response = try {
            val reqBuilder = Request.Builder().url(targetUrl)
            if (isHead) reqBuilder.head() else reqBuilder.get()
            spec.headers.forEach { (k, v) ->
                if (!k.equals("host", ignoreCase = true) && !k.equals("content-length", ignoreCase = true)) {
                    reqBuilder.header(k, v)
                }
            }
            if (!spec.referer.isNullOrBlank() && spec.headers.keys.none { it.equals("referer", ignoreCase = true) }) {
                reqBuilder.header("Referer", spec.referer)
            }
            if (spec.headers.keys.none { it.equals("user-agent", ignoreCase = true) }) {
                reqBuilder.header("User-Agent", DEFAULT_USER_AGENT)
            }
            // Omit Range on playlist fetches so OkHttp keeps transparent gzip enabled and
            // compressed CDN playlists don't reach libmpv as raw gzip bytes.
            if (!looksPlaylistRequest && !rangeHeader.isNullOrBlank()) {
                reqBuilder.header("Range", rangeHeader)
            }
            withContext(Dispatchers.IO) { httpClient().newCall(reqBuilder.build()).execute() }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            System.err.println("LocalStreamProxy error for $targetUrl: ${t.message}")
            call.respondText(
                text = "Upstream error: ${t.message ?: t::class.java.simpleName}",
                status = HttpStatusCode.BadGateway,
            )
            return
        }

        val status = HttpStatusCode.fromValue(upstream.code)
        val cType = upstream.header("Content-Type").orEmpty()
        val contentEncoding = upstream.header("Content-Encoding").orEmpty().lowercase()
        val isGzip = contentEncoding.contains("gzip")
        val isDeflate = !isGzip && contentEncoding.contains("deflate")
        val hasCompressedEncoding = isGzip || isDeflate

        val parsedContentType = cType.takeIf { it.isNotBlank() }?.let {
            runCatching { ContentType.parse(it) }.getOrNull()
        }
        val isChunked = upstream.header("Transfer-Encoding").orEmpty().contains("chunked", ignoreCase = true)
        val rawContentLength = if (isChunked || hasCompressedEncoding) {
            null
        } else {
            upstream.header("Content-Length")?.toLongOrNull()?.takeIf { it >= 0L }
        }
        val forwardHeaders = Headers.build {
            if (!hasCompressedEncoding) {
                upstream.header("Content-Range")?.let { append(HttpHeaders.ContentRange, it) }
            }
            upstream.header("Accept-Ranges")?.let { append(HttpHeaders.AcceptRanges, it) }
        }

        if (isHead || upstream.code == 204 || upstream.code == 304) {
            runCatching { upstream.close() }
            call.respond(object : OutgoingContent.NoContent() {
                override val status: HttpStatusCode = status
                override val contentType: ContentType? = parsedContentType
                override val contentLength: Long? = rawContentLength
                override val headers: Headers = forwardHeaders
            })
            return
        }

        val streamBody = upstream.body
        val finalUrl = upstream.request.url
        val clearlyBinaryMedia = (cType.startsWith("video/", ignoreCase = true) ||
            cType.startsWith("audio/", ignoreCase = true)) &&
            !finalUrl.encodedPath.endsWith(".m3u8", ignoreCase = true) &&
            !cType.contains("mpegurl", ignoreCase = true)

        val sniffPlaylist = !clearlyBinaryMedia && (
            looksPlaylistRequest ||
                cType.contains("mpegurl", ignoreCase = true) ||
                cType.startsWith("text/", ignoreCase = true) ||
                finalUrl.encodedPath.endsWith(".m3u8", ignoreCase = true) ||
                finalUrl.encodedPath.endsWith(".txt", ignoreCase = true)
            )

        var handedOffToStream = false
        var effectiveStream: InputStream? = null
        try {
            var inputStream: InputStream = when {
                isGzip -> GZIPInputStream(streamBody.byteStream())
                isDeflate -> InflaterInputStream(streamBody.byteStream())
                else -> streamBody.byteStream()
            }
            effectiveStream = inputStream

            var peekBuf = ByteArray(0)
            var peekLen = 0
            var eofDuringPeek = false

            if (sniffPlaylist) {
                peekBuf = ByteArray(512)
                withContext(Dispatchers.IO) {
                    while (peekLen < peekBuf.size) {
                        val n = inputStream.read(peekBuf, peekLen, peekBuf.size - peekLen)
                        if (n <= 0) {
                            eofDuringPeek = true
                            break
                        }
                        peekLen += n
                    }
                    if (!hasCompressedEncoding &&
                        peekLen >= 2 &&
                        peekBuf[0] == 0x1f.toByte() &&
                        peekBuf[1] == 0x8b.toByte()
                    ) {
                        val combined: InputStream = if (eofDuringPeek) {
                            ByteArrayInputStream(peekBuf, 0, peekLen)
                        } else {
                            SequenceInputStream(ByteArrayInputStream(peekBuf, 0, peekLen), inputStream)
                        }
                        inputStream = GZIPInputStream(combined)
                        effectiveStream = inputStream
                        peekLen = 0
                        eofDuringPeek = false
                        while (peekLen < peekBuf.size) {
                            val n = inputStream.read(peekBuf, peekLen, peekBuf.size - peekLen)
                            if (n <= 0) {
                                eofDuringPeek = true
                                break
                            }
                            peekLen += n
                        }
                    }
                }
                val peekText = String(peekBuf, 0, peekLen, Charsets.UTF_8)
                    .removePrefix("\uFEFF")
                    .trimStart()
                if (peekText.startsWith("#EXTM3U")) {
                    val fullBytes = withContext(Dispatchers.IO) {
                        val baos = ByteArrayOutputStream(peekLen + 4096)
                        baos.write(peekBuf, 0, peekLen)
                        if (!eofDuringPeek) {
                            val rest = ByteArray(16 * 1024)
                            while (true) {
                                val n = inputStream.read(rest)
                                if (n <= 0) break
                                baos.write(rest, 0, n)
                            }
                        }
                        baos.toByteArray()
                    }
                    runCatching { inputStream.close() }
                    runCatching { upstream.close() }
                    handedOffToStream = true

                    val text = fullBytes.toString(Charsets.UTF_8)
                    val rewritten = rewriteM3u8(text, finalUrl, token, port)
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    call.respondText(
                        text = rewritten,
                        contentType = ContentType.parse("application/vnd.apple.mpegurl"),
                        status = status,
                    )
                    return
                }
            }

            val responseContentType = parsedContentType ?: ContentType.Application.OctetStream
            val streamRef = inputStream
            handedOffToStream = true
            try {
                call.respond(object : OutgoingContent.WriteChannelContent() {
                    override val contentType: ContentType = responseContentType
                    override val status: HttpStatusCode = status
                    override val contentLength: Long? = rawContentLength
                    override val headers: Headers = forwardHeaders

                    override suspend fun writeTo(channel: ByteWriteChannel) {
                        try {
                            withContext(Dispatchers.IO) {
                                if (peekLen > 0) {
                                    channel.writeFully(peekBuf, 0, peekLen)
                                }
                                if (!eofDuringPeek) {
                                    val buf = ByteArray(32 * 1024)
                                    while (true) {
                                        val n = streamRef.read(buf)
                                        if (n <= 0) break
                                        channel.writeFully(buf, 0, n)
                                    }
                                }
                            }
                        } catch (_: Throwable) {
                            // Player may cancel range requests early while probing or seeking
                        } finally {
                            runCatching { streamRef.close() }
                            runCatching { upstream.close() }
                        }
                    }
                })
            } catch (t: Throwable) {
                runCatching { streamRef.close() }
                runCatching { upstream.close() }
                throw t
            }
        } catch (t: Throwable) {
            if (!handedOffToStream) {
                runCatching { effectiveStream?.close() }
                runCatching { upstream.close() }
                if (t is CancellationException) throw t
                System.err.println("LocalStreamProxy error for $targetUrl: ${t.message}")
                call.respondText(
                    text = "Upstream read error: ${t.message ?: t::class.java.simpleName}",
                    status = HttpStatusCode.BadGateway,
                )
            } else if (t is CancellationException) {
                throw t
            }
        }
    }

    fun register(spec: ProxiedStreamSpec): String {
        if (server == null) start()
        val token = UUID.randomUUID().toString().replace("-", "")
        synchronized(specsLock) {
            specs[token] = spec
        }
        val isM3u8 = spec.isM3u8Hint || spec.url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
        return if (isM3u8) {
            "http://127.0.0.1:$port/stream/$token/master.m3u8"
        } else {
            "http://127.0.0.1:$port/stream/$token/media"
        }
    }

    fun unregister(token: String) {
        synchronized(specsLock) {
            specs.remove(token)
        }
    }

    internal fun registeredSpecCount(): Int = synchronized(specsLock) { specs.size }

    fun stop() {
        runCatching { server?.stop(200, 500) }
        server = null
        synchronized(specsLock) {
            specs.clear()
        }
    }

    companion object {
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/149.0.0.0 Safari/537.36"
        private val URI_ATTR_REGEX = Regex("""URI="([^"]+)"""")

        fun rewriteM3u8(content: String, baseUrl: String, token: String, port: Int): String =
            rewriteM3u8(content, baseUrl.toHttpUrlOrNull(), token, port)

        fun rewriteM3u8(content: String, baseHttpUrl: HttpUrl?, token: String, port: Int): String {
            fun hintFor(resolvedUrl: String, forcePlaylist: Boolean): String {
                if (forcePlaylist) return "playlist.m3u8"
                val pathLower = resolvedUrl.substringBefore('?').substringBefore('#').lowercase()
                return if (
                    pathLower.contains(".m3u8") ||
                    pathLower.contains(".txt") ||
                    pathLower.contains("master") ||
                    pathLower.contains("index")
                ) {
                    "playlist.m3u8"
                } else {
                    "segment.ts"
                }
            }

            fun proxyFor(rawUri: String, forcePlaylist: Boolean = false): String {
                val trimmedUri = rawUri.trim()
                if (trimmedUri.startsWith("data:", ignoreCase = true) ||
                    trimmedUri.startsWith("skd:", ignoreCase = true)
                ) {
                    return trimmedUri
                }
                val resolved = if (trimmedUri.startsWith("http://", ignoreCase = true) ||
                    trimmedUri.startsWith("https://", ignoreCase = true)
                ) {
                    trimmedUri
                } else {
                    baseHttpUrl?.resolve(trimmedUri)?.toString() ?: trimmedUri
                }
                val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    resolved.toByteArray(Charsets.UTF_8)
                )
                val hint = hintFor(resolved, forcePlaylist)
                return "http://127.0.0.1:$port/stream/$token/$hint?u=$encoded"
            }

            val cleanContent = content.removePrefix("\uFEFF")
            var nextLineIsVariantPlaylist = false
            return cleanContent.lineSequence().joinToString("\n") { line ->
                val trimmed = line.trim()
                when {
                    trimmed.isEmpty() -> line
                    trimmed.startsWith("#") -> {
                        if (trimmed.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                            nextLineIsVariantPlaylist = true
                        }
                        URI_ATTR_REGEX.replace(line) { m ->
                            "URI=\"${proxyFor(m.groupValues[1])}\""
                        }
                    }
                    else -> {
                        val force = nextLineIsVariantPlaylist
                        nextLineIsVariantPlaylist = false
                        proxyFor(trimmed, forcePlaylist = force)
                    }
                }
            }
        }
    }
}

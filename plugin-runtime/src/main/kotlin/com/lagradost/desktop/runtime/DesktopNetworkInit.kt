@file:OptIn(com.lagradost.cloudstream3.UnsafeSSL::class)

package com.lagradost.desktop.runtime

import android.content.DesktopContext
import android.util.Log
import android.webkit.CookieManager
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.insecureApp
import com.lagradost.cloudstream3.network.DesktopWebViewBridge
import com.lagradost.desktop.storage.DesktopPaths
import com.lagradost.nicehttp.ignoreAllSSLErrors
import com.lagradost.nicehttp.requestCreator
import kotlinx.coroutines.delay
import okhttp3.Cache
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.conscrypt.Conscrypt
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.UnknownHostException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.nio.file.Files
import java.security.Security
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class DnsProvider(val label: String, val dohUrl: String?) {
    SYSTEM("DNS del sistema", null),
    CLOUDFLARE("Cloudflare (1.1.1.1)", "https://cloudflare-dns.com/dns-query"),
    GOOGLE("Google (8.8.8.8)", "https://dns.google/dns-query"),
    ADGUARD("AdGuard DNS", "https://dns.adguard-dns.com/dns-query"),
    QUAD9("Quad9 (9.9.9.9)", "https://dns.quad9.net/dns-query"),
}

private class InMemoryCookieJar : CookieJar {
    private val cookiesByHost = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val existing = cookiesByHost.computeIfAbsent(url.host) { mutableListOf() }
        synchronized(existing) {
            cookies.forEach { newCookie ->
                existing.removeAll { it.name == newCookie.name && it.domain == newCookie.domain && it.path == newCookie.path }
                existing.add(newCookie)
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        val matching = mutableListOf<Cookie>()
        cookiesByHost.forEach { (_, list) ->
            synchronized(list) {
                list.removeAll { it.expiresAt < now }
                list.filterTo(matching) { it.matches(url) }
            }
        }
        return matching
    }
}

private class FallbackDohDns(
    private val dohFallback: Dns?,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        return try {
            Dns.SYSTEM.lookup(hostname)
        } catch (uhe: UnknownHostException) {
            if (dohFallback != null) {
                try {
                    val resolved = dohFallback.lookup(hostname)
                    if (resolved.isNotEmpty()) {
                        Log.i("DesktopNetwork", "DNS fallback (Cloudflare DoH) resolved $hostname -> ${resolved.first().hostAddress}")
                        return resolved
                    }
                } catch (_: Throwable) {
                    // Fall through to rethrow original UnknownHostException
                }
            }
            throw uhe
        }
    }
}

/**
 * Initializes TLS providers (BouncyCastle/Conscrypt), OkHttp/NiceHttp clients,
 * and the Desktop WebViewResolver CDP/OkHttp bridge.
 */
object DesktopNetworkInit {
    private const val TAG = "DesktopNetwork"

    @Volatile
    private var initialized = false

    @Volatile
    private var activeDnsProvider: DnsProvider? = null

    fun initialize(dnsProvider: DnsProvider = DnsProvider.SYSTEM) {
        if (initialized && activeDnsProvider == dnsProvider) {
            return
        }
        RuntimeLogBuffer.install()
        if (!initialized) {
            runCatching { Security.addProvider(BouncyCastleProvider()) }
            runCatching { Security.insertProviderAt(Conscrypt.newProvider(), 1) }
            CloudStreamApp.context = DesktopContext()
            initialized = true
        }

        val cookieJar = InMemoryCookieJar()
        val cacheDir = File(DesktopPaths.cacheDir, "http_cache").also { it.mkdirs() }
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 128
            maxRequestsPerHost = 16
        }

        val normalBuilder = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .followRedirects(true)
            .followSslRedirects(true)
            .cookieJar(cookieJar)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(18, TimeUnit.SECONDS)
            .cache(Cache(cacheDir, 50L * 1024L * 1024L))

        applyDohIfConfigured(normalBuilder, dnsProvider)
        val normalClient = normalBuilder.build()
        app.baseClient = normalClient
        app.defaultHeaders = mapOf("user-agent" to USER_AGENT)

        val insecureClient = normalClient.newBuilder()
            .apply { ignoreAllSSLErrors() }
            .build()
        insecureApp.baseClient = insecureClient
        insecureApp.defaultHeaders = mapOf("user-agent" to USER_AGENT)

        registerWebViewBridge()
        activeDnsProvider = dnsProvider
        Log.i(TAG, "Initialized desktop networking (DNS=${dnsProvider.name})")
    }

    fun shutdown() {
        activeDnsProvider = null
        runCatching { app.baseClient.cache?.close() }
        runCatching { insecureApp.baseClient.cache?.close() }
        runCatching { app.baseClient.connectionPool.evictAll() }
        runCatching { insecureApp.baseClient.connectionPool.evictAll() }
    }

    private fun buildDohDns(dohUrl: String): Dns? = runCatching {
        val bootstrap = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .build()
        DnsOverHttps.Builder()
            .client(bootstrap)
            .url(dohUrl.toHttpUrl())
            .bootstrapDnsHosts(
                InetAddress.getByName("1.1.1.1"),
                InetAddress.getByName("8.8.8.8"),
            )
            .build()
    }.onFailure {
        Log.w(TAG, "Failed to setup DoH $dohUrl: ${it.message}")
    }.getOrNull()

    private fun applyDohIfConfigured(builder: OkHttpClient.Builder, dnsProvider: DnsProvider) {
        val dohUrl = dnsProvider.dohUrl
        if (dohUrl == null) {
            val cloudflareFallback = DnsProvider.CLOUDFLARE.dohUrl?.let(::buildDohDns)
            builder.dns(FallbackDohDns(cloudflareFallback))
            return
        }
        val dns = buildDohDns(dohUrl)
        if (dns != null) {
            builder.dns(dns)
        } else {
            Log.w(TAG, "Failed to setup DoH ${dnsProvider.name}, falling back to system DNS")
        }
    }

    private fun registerWebViewBridge() {
        DesktopWebViewBridge.handler = handler@{ request, interceptUrl, additionalUrls, userAgent, useOkhttp, script, scriptCallback, timeout, requestCallBack ->
            val targetUrl = request.url.toString()
            val reqHeaders = request.headers.toMap().toMutableMap()
            if (userAgent != null && reqHeaders.keys.none { it.equals("user-agent", ignoreCase = true) }) {
                reqHeaders["User-Agent"] = userAgent
            }

            // Try fast OkHttp resolution first when allowed
            val okResult = runCatching { resolveStaticViaOkHttp(targetUrl, reqHeaders, interceptUrl, additionalUrls, requestCallBack) }
                .getOrNull()
            if (okResult?.first != null || (okResult?.second?.isNotEmpty() == true && useOkhttp)) {
                return@handler okResult
            }

            // Fallback to ephemeral headless Windows Edge CDP for JS-evaluated media extractors
            // Strictly never circumvents CAPTCHA or anti-bot human challenges.
            val edgeExe = findWindowsEdgeBinary() ?: return@handler (okResult ?: (null to emptyList()))
            resolveViaHeadlessEdgeCdp(
                edgeExe = edgeExe,
                url = targetUrl,
                userAgent = userAgent ?: USER_AGENT,
                interceptUrl = interceptUrl,
                additionalUrls = additionalUrls,
                script = script,
                scriptCallback = scriptCallback,
                timeoutMs = timeout.coerceIn(4_000L, 25_000L),
                requestCallBack = requestCallBack,
            )
        }
    }

    private suspend fun resolveStaticViaOkHttp(
        url: String,
        headers: Map<String, String>,
        interceptUrl: Regex,
        additionalUrls: List<Regex>,
        requestCallBack: (Request) -> Boolean,
    ): Pair<Request?, List<Request>> {
        val resp = app.get(url, headers = headers)
        val finalUrl = resp.url
        val collected = mutableListOf<Request>()
        var matched: Request? = null

        val finalReq = requestCreator("GET", finalUrl, headers = headers)
        if (interceptUrl.containsMatchIn(finalUrl)) {
            matched = finalReq
            if (requestCallBack(finalReq)) return matched to collected
        } else if (additionalUrls.any { it.containsMatchIn(finalUrl) }) {
            collected.add(finalReq)
            if (requestCallBack(finalReq)) return matched to collected
        }

        val urlRegex = Regex("""https?://[^\s"'<>\\]+""")
        for (m in urlRegex.findAll(resp.text)) {
            val found = m.value
            val req = requestCreator("GET", found, referer = finalUrl, headers = headers)
            if (matched == null && interceptUrl.containsMatchIn(found)) {
                matched = req
                if (requestCallBack(req)) break
            } else if (additionalUrls.any { it.containsMatchIn(found) }) {
                collected.add(req)
                if (requestCallBack(req)) break
            }
        }
        return matched to collected
    }

    private fun findWindowsEdgeBinary(): File? {
        val candidates = listOf(
            "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
            "C:/Program Files/Microsoft/Edge/Application/msedge.exe",
            "${System.getenv("LOCALAPPDATA").orEmpty()}/Microsoft/Edge/Application/msedge.exe",
        )
        return candidates.map(::File).firstOrNull { it.isFile }
    }

    private suspend fun resolveViaHeadlessEdgeCdp(
        edgeExe: File,
        url: String,
        userAgent: String,
        interceptUrl: Regex,
        additionalUrls: List<Regex>,
        script: String?,
        scriptCallback: ((String) -> Unit)?,
        timeoutMs: Long,
        requestCallBack: (Request) -> Boolean,
    ): Pair<Request?, List<Request>> {
        val port = ServerSocket(0).use { it.localPort }
        val profileDir = Files.createTempDirectory("cs_edge_cdp_").toFile()
        var proc: Process? = null
        val collected = mutableListOf<Request>()
        var matched: Request? = null
        var ws: WebSocket? = null

        try {
            val cmd = listOf(
                edgeExe.absolutePath,
                "--headless=new",
                "--disable-gpu",
                "--no-first-run",
                "--no-default-browser-check",
                "--mute-audio",
                "--user-agent=$userAgent",
                "--remote-debugging-port=$port",
                "--user-data-dir=${profileDir.absolutePath}",
                "about:blank",
            )
            proc = ProcessBuilder(cmd).redirectErrorStream(true).start()

            val http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(3)).build()
            var wsDebuggerUrl: String? = null
            for (i in 0 until 25) {
                delay(150)
                val body = runCatching {
                    val req = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/json")).GET().build()
                    http.send(req, HttpResponse.BodyHandlers.ofString()).body()
                }.getOrNull()
                if (!body.isNullOrBlank()) {
                    val m = Regex(""""webSocketDebuggerUrl"\s*:\s*"([^"]+)"""").find(body)
                    if (m != null) {
                        wsDebuggerUrl = m.groupValues[1]
                        break
                    }
                }
            }
            val targetWs = wsDebuggerUrl ?: return null to emptyList()

            val cmdId = AtomicInteger(1)
            val challengeDetected = java.util.concurrent.atomic.AtomicBoolean(false)
            val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
            val openLatch = CompletableFuture<WebSocket>()

            val listener = object : WebSocket.Listener {
                private val sb = StringBuilder()
                override fun onOpen(webSocket: WebSocket) {
                    openLatch.complete(webSocket)
                    webSocket.request(1)
                }

                override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletableFuture<*>? {
                    sb.append(data)
                    if (last) {
                        val msg = sb.toString()
                        sb.setLength(0)
                        if (msg.contains("\"Network.requestWillBeSent\"")) {
                            val reqUrl = Regex(""""url"\s*:\s*"(https?:[^"]+)"""").find(msg)?.groupValues?.get(1)
                            if (reqUrl != null) {
                                if (reqUrl.contains("challenges.cloudflare.com", true) ||
                                    reqUrl.contains("recaptcha", true) ||
                                    reqUrl.contains("hcaptcha", true)
                                ) {
                                    challengeDetected.set(true)
                                    stopped.set(true)
                                } else {
                                    val candidate = runCatching {
                                        requestCreator("GET", reqUrl, referer = url, headers = mapOf("User-Agent" to userAgent))
                                    }.getOrNull()
                                    if (candidate != null) {
                                        if (matched == null && interceptUrl.containsMatchIn(reqUrl)) {
                                            matched = candidate
                                            if (requestCallBack(candidate)) stopped.set(true)
                                        } else if (additionalUrls.any { it.containsMatchIn(reqUrl) }) {
                                            collected.add(candidate)
                                            if (requestCallBack(candidate)) stopped.set(true)
                                        }
                                    }
                                }
                            }
                        }
                        if (!script.isNullOrBlank() && msg.contains("\"result\":{\"type\":\"string\"")) {
                            val valMatch = Regex(""""value"\s*:\s*"((?:\\.|[^"])*)"""").find(msg)
                            if (valMatch != null) {
                                val unescaped = valMatch.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
                                runCatching { scriptCallback?.invoke(unescaped) }
                            }
                        }
                    }
                    webSocket.request(1)
                    return null
                }
            }

            ws = http.newWebSocketBuilder().buildAsync(URI(targetWs), listener).get(4, TimeUnit.SECONDS)
            fun sendCdp(method: String, paramsJson: String = "{}") {
                val id = cmdId.getAndIncrement()
                ws?.sendText("""{"id":$id,"method":"$method","params":$paramsJson}""", true)
            }

            sendCdp("Network.enable")
            sendCdp("Page.enable")
            val escapedUrl = url.replace("\\", "\\\\").replace("\"", "\\\"")
            sendCdp("Page.navigate", """{"url":"$escapedUrl"}""")

            val deadline = System.currentTimeMillis() + timeoutMs
            var sentScript = false
            while (System.currentTimeMillis() < deadline && !stopped.get()) {
                delay(250)
                if (!sentScript && !script.isNullOrBlank() && System.currentTimeMillis() > deadline - (timeoutMs - 2000L)) {
                    sentScript = true
                    val escapedJs = script.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                    sendCdp("Runtime.evaluate", """{"expression":"$escapedJs"}""")
                }
            }

            if (challengeDetected.get()) {
                Log.w(TAG, "Anti-bot / CAPTCHA challenge detected for $url; stopping without bypass.")
            }
            CookieManager.getInstance().flush()
        } catch (t: Throwable) {
            Log.w(TAG, "Headless Edge CDP fallback failed for $url: ${t.message}")
        } finally {
            runCatching { ws?.abort() }
            runCatching { proc?.destroyForcibly() }
            runCatching { profileDir.deleteRecursively() }
        }
        return matched to collected
    }
}

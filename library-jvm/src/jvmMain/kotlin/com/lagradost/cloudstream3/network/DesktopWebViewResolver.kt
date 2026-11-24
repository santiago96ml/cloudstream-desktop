package com.lagradost.cloudstream3.network

import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mvvm.debugException
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.nicehttp.requestCreator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Desktop hookable engine for WebViewResolver.
 * Registered at startup by :plugin-runtime so headless DOM resolution runs cleanly
 * when Edge/Chromium is available, with an OkHttp fallback when headless browser is absent.
 */
object DesktopWebViewBridge {
    @Volatile
    var handler: (
        suspend (
            request: Request,
            interceptUrl: Regex,
            additionalUrls: List<Regex>,
            userAgent: String?,
            useOkhttp: Boolean,
            script: String?,
            scriptCallback: ((String) -> Unit)?,
            timeout: Long,
            requestCallBack: (Request) -> Boolean,
        ) -> Pair<Request?, List<Request>>
    )? = null
}

/**
 * Desktop JVM implementation of CloudStream's WebViewResolver.
 */
actual class WebViewResolver actual constructor(
    private val interceptUrl: Regex,
    private val additionalUrls: List<Regex>,
    private val userAgent: String?,
    private val useOkhttp: Boolean,
    private val script: String?,
    private val scriptCallback: ((String) -> Unit)?,
    private val timeout: Long
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return chain.proceed(request)
    }

    actual companion object {
        actual val DEFAULT_TIMEOUT = 60_000L
        actual var webViewUserAgent: String? = USER_AGENT
    }

    actual suspend fun resolveUsingWebView(
        url: String,
        referer: String?,
        method: String,
        requestCallBack: (Request) -> Boolean,
    ): Pair<Request?, List<Request>> =
        resolveUsingWebView(url, referer, emptyMap(), method, requestCallBack)

    actual suspend fun resolveUsingWebView(
        url: String,
        referer: String?,
        headers: Map<String, String>,
        method: String,
        requestCallBack: (Request) -> Boolean
    ): Pair<Request?, List<Request>> {
        return try {
            resolveUsingWebView(
                requestCreator(method, url, referer = referer, headers = headers), requestCallBack
            )
        } catch (e: IllegalArgumentException) {
            logError(e)
            debugException { "ILLEGAL URL IN resolveUsingWebView!" }
            null to emptyList()
        }
    }

    actual suspend fun resolveUsingWebView(
        request: Request,
        requestCallBack: (Request) -> Boolean
    ): Pair<Request?, List<Request>> {
        DesktopWebViewBridge.handler?.let { engine ->
            return try {
                engine(
                    request,
                    interceptUrl,
                    additionalUrls,
                    userAgent,
                    useOkhttp,
                    script,
                    scriptCallback,
                    timeout,
                    requestCallBack
                )
            } catch (t: Throwable) {
                logError(t)
                null to emptyList()
            }
        }

        // Lightweight fallback via NiceHttp/OkHttp when no headless browser bridge is attached
        return try {
            val reqHeaders = request.headers.toMap().toMutableMap()
            if (userAgent != null && reqHeaders.keys.none { it.equals("user-agent", ignoreCase = true) }) {
                reqHeaders["User-Agent"] = userAgent
            }
            val resp = app.get(request.url.toString(), headers = reqHeaders)
            val finalUrl = resp.url
            val collected = mutableListOf<Request>()
            var matched: Request? = null

            val finalReq = requestCreator("GET", finalUrl, headers = reqHeaders)
            if (interceptUrl.containsMatchIn(finalUrl)) {
                matched = finalReq
                requestCallBack(finalReq)
            } else if (additionalUrls.any { it.containsMatchIn(finalUrl) }) {
                collected.add(finalReq)
                requestCallBack(finalReq)
            }

            // Scan static HTML/script references for matching stream/embed URLs
            val bodyText = resp.text
            if (bodyText.isNotEmpty()) {
                val urlRegex = Regex("""https?://[^\s"'<>\\]+""")
                for (m in urlRegex.findAll(bodyText)) {
                    val foundUrl = m.value
                    val candidateReq = requestCreator("GET", foundUrl, referer = finalUrl, headers = reqHeaders)
                    if (matched == null && interceptUrl.containsMatchIn(foundUrl)) {
                        matched = candidateReq
                        if (requestCallBack(candidateReq)) break
                    } else if (additionalUrls.any { it.containsMatchIn(foundUrl) }) {
                        collected.add(candidateReq)
                        if (requestCallBack(candidateReq)) break
                    }
                }
            }
            matched to collected
        } catch (t: Throwable) {
            logError(t)
            null to emptyList()
        }
    }
}

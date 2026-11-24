@file:Suppress("unused")

package com.lagradost.cloudstream3.network

import android.webkit.CookieManager
import com.lagradost.cloudstream3.USER_AGENT
import okhttp3.Headers
import okhttp3.Headers.Companion.toHeaders
import okhttp3.Interceptor
import okhttp3.Response
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

private val DEFAULT_HEADERS = mapOf("user-agent" to USER_AGENT)

fun getHeaders(
    headers: Map<String, String>,
    cookie: Map<String, String>
): Headers {
    val cookieMap = if (cookie.isNotEmpty()) {
        mapOf("Cookie" to cookie.entries.joinToString(" ") { "${it.key}=${it.value};" })
    } else emptyMap()
    return (DEFAULT_HEADERS + headers + cookieMap).toHeaders()
}

/**
 * Standard desktop cookie-forwarding interceptor for plugins that instantiate CloudflareKiller.
 * Never bypasses CAPTCHAs or anti-bot challenges; attaches stored session cookies cleanly.
 */
class CloudflareKiller : Interceptor {
    val savedCookies: MutableMap<String, Map<String, String>> = ConcurrentHashMap()

    fun getCookieHeaders(url: String): Headers {
        val host = runCatching { URI(url).host }.getOrNull()
        val stored = host?.let { savedCookies[it] } ?: emptyMap()
        val cmCookie = CookieManager.getInstance().getCookie(url)?.let(::parseCookieMap) ?: emptyMap()
        return getHeaders(emptyMap(), stored + cmCookie)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val cookies = savedCookies[request.url.host].orEmpty()
        if (cookies.isEmpty()) return chain.proceed(request)
        val merged = getHeaders(request.headers.toMap(), cookies)
        return chain.proceed(request.newBuilder().headers(merged).build())
    }

    companion object {
        fun parseCookieMap(cookie: String): Map<String, String> =
            cookie.split(";").associate {
                val split = it.split("=", limit = 2)
                (split.getOrNull(0)?.trim() ?: "") to (split.getOrNull(1)?.trim() ?: "")
            }.filter { it.key.isNotBlank() && it.value.isNotBlank() }
    }
}

class DdosGuardKiller(private val alwaysBypass: Boolean = false) : Interceptor {
    val savedCookies: MutableMap<String, Map<String, String>> = ConcurrentHashMap()
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val cookies = savedCookies[request.url.host].orEmpty()
        if (cookies.isEmpty()) return chain.proceed(request)
        val merged = getHeaders(request.headers.toMap(), cookies)
        return chain.proceed(request.newBuilder().headers(merged).build())
    }
}

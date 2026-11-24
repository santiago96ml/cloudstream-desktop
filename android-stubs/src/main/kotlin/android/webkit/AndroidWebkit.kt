@file:Suppress("unused")

package android.webkit

import android.content.Context
import android.net.Uri
import android.util.AttributeSet
import android.view.View
import com.lagradost.cloudstream3.USER_AGENT
import java.io.InputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

fun interface ValueCallback<T> {
    fun onReceiveValue(value: T)
}

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class JavascriptInterface

open class MimeTypeMap private constructor() {
    fun getMimeTypeFromExtension(extension: String?): String? = when (extension?.lowercase()) {
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "m3u8" -> "application/vnd.apple.mpegurl"
        "mpd" -> "application/dash+xml"
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        "ass", "ssa" -> "text/x-ssa"
        "json" -> "application/json"
        else -> null
    }

    companion object {
        private val instance = MimeTypeMap()
        @JvmStatic fun getSingleton(): MimeTypeMap = instance
        @JvmStatic fun getFileExtensionFromUrl(url: String?): String =
            url.orEmpty().substringBefore('?').substringBefore('#').substringAfterLast('.', "")
    }
}

open class CookieManager {
    private val store = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()

    open fun setAcceptCookie(accept: Boolean) {}
    open fun setAcceptThirdPartyCookies(webview: WebView?, accept: Boolean) {}

    open fun setCookie(url: String?, value: String?) {
        if (url.isNullOrBlank() || value.isNullOrBlank()) return
        val host = hostKey(url) ?: return
        val pair = value.substringBefore(';').trim()
        val idx = pair.indexOf('=')
        if (idx <= 0) return
        val k = pair.substring(0, idx).trim()
        val v = pair.substring(idx + 1).trim()
        store.computeIfAbsent(host) { ConcurrentHashMap() }[k] = v
    }

    open fun getCookie(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val host = hostKey(url) ?: return null
        val exact = store[host]
        val merged = LinkedHashMap<String, String>()
        store.forEach { (domain, cookies) ->
            val d = domain.removePrefix(".")
            if (host == d || host.endsWith(".$d")) merged.putAll(cookies)
        }
        exact?.let { merged.putAll(it) }
        if (merged.isEmpty()) return null
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    open fun removeAllCookies(callback: ValueCallback<Boolean>?) {
        store.clear()
        callback?.onReceiveValue(true)
    }

    open fun flush() {}

    private fun hostKey(url: String): String? = runCatching {
        val u = if ("://" in url) url else "https://$url"
        URI(u).host?.lowercase()
    }.getOrNull()

    companion object {
        private val inst = CookieManager()
        @JvmStatic fun getInstance(): CookieManager = inst
    }
}

open class WebSettings {
    open var javaScriptEnabled: Boolean = true
    open var domStorageEnabled: Boolean = true
    open var userAgentString: String = USER_AGENT
    open var mediaPlaybackRequiresUserGesture: Boolean = false
    open var mixedContentMode: Int = 0
}

interface WebResourceRequest {
    fun getUrl(): Uri
    fun isForMainFrame(): Boolean = true
    fun getMethod(): String = "GET"
    fun getRequestHeaders(): Map<String, String> = emptyMap()
}

open class WebResourceResponse(
    val mimeType: String?,
    val encoding: String?,
    val data: InputStream?
) {
    constructor(
        mimeType: String?,
        encoding: String?,
        statusCode: Int,
        reasonPhrase: String,
        responseHeaders: Map<String, String>?,
        data: InputStream?
    ) : this(mimeType, encoding, data)
}

open class WebViewClient {
    open fun onPageFinished(view: WebView?, url: String?) {}
    open fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? = null
    open fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
}

open class WebChromeClient

open class WebView @JvmOverloads constructor(
    context: Context? = null,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    open val settings: WebSettings = WebSettings()
    open var webViewClient: WebViewClient = WebViewClient()
    open var webChromeClient: WebChromeClient? = WebChromeClient()

    open fun loadUrl(url: String) {}
    open fun loadUrl(url: String, additionalHttpHeaders: Map<String, String>) {}
    open fun loadData(data: String, mimeType: String?, encoding: String?) {}
    open fun loadDataWithBaseURL(baseUrl: String?, data: String, mimeType: String?, encoding: String?, historyUrl: String?) {}
    open fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
        resultCallback?.onReceiveValue("null")
    }
    open fun addJavascriptInterface(obj: Any, name: String) {}
    open fun stopLoading() {}
    open fun destroy() {}
}

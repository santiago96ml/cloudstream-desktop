@file:Suppress("unused")

package android.net

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

open class Uri private constructor(private val raw: String) {
    private val parsed: URI? = try {
        URI(raw)
    } catch (_: Throwable) {
        null
    }

    val scheme: String? get() = parsed?.scheme
    val schemeSpecificPart: String? get() = parsed?.schemeSpecificPart
    val encodedSchemeSpecificPart: String? get() = parsed?.rawSchemeSpecificPart
    val authority: String? get() = parsed?.authority
    val encodedAuthority: String? get() = parsed?.rawAuthority
    val userInfo: String? get() = parsed?.userInfo
    val encodedUserInfo: String? get() = parsed?.rawUserInfo
    val host: String? get() = parsed?.host
    val port: Int get() = parsed?.port ?: -1
    val path: String? get() = parsed?.path
    val encodedPath: String? get() = parsed?.rawPath
    val query: String? get() = parsed?.query
    val encodedQuery: String? get() = parsed?.rawQuery
    val fragment: String? get() = parsed?.fragment
    val encodedFragment: String? get() = parsed?.rawFragment

    val pathSegments: List<String>
        get() = path.orEmpty().split('/').filter { it.isNotEmpty() }

    val lastPathSegment: String?
        get() = pathSegments.lastOrNull()

    val isAbsolute: Boolean get() = parsed?.isAbsolute ?: false
    val isRelative: Boolean get() = !isAbsolute
    val isHierarchical: Boolean get() = !(parsed?.isOpaque ?: false)
    val isOpaque: Boolean get() = parsed?.isOpaque ?: false

    val queryParameterNames: Set<String>
        get() {
            val q = encodedQuery ?: return emptySet()
            return q.split('&').mapNotNull { pair ->
                val idx = pair.indexOf('=')
                val name = if (idx >= 0) pair.substring(0, idx) else pair
                if (name.isEmpty()) null else decode(name)
            }.toCollection(LinkedHashSet())
        }

    fun getQueryParameter(key: String): String? = getQueryParameters(key).firstOrNull()

    fun getQueryParameters(key: String): List<String> {
        val q = encodedQuery ?: return emptyList()
        val out = mutableListOf<String>()
        for (pair in q.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val k = decode(if (idx >= 0) pair.substring(0, idx) else pair)
            if (k == key) {
                val v = if (idx >= 0 && idx + 1 <= pair.length) decode(pair.substring(idx + 1)) else ""
                out.add(v)
            }
        }
        return out
    }

    fun getBooleanQueryParameter(key: String, defaultValue: Boolean): Boolean {
        val flag = getQueryParameter(key)?.lowercase() ?: return defaultValue
        return flag != "false" && flag != "0"
    }

    fun buildUpon(): Builder = Builder().also { b ->
        b.scheme(scheme)
        b.encodedAuthority(encodedAuthority)
        b.encodedPath(encodedPath)
        b.encodedQuery(encodedQuery)
        b.encodedFragment(encodedFragment)
    }

    override fun toString(): String = raw
    override fun equals(other: Any?): Boolean = other is Uri && other.raw == raw
    override fun hashCode(): Int = raw.hashCode()

    class Builder {
        private var scheme: String? = null
        private var authority: String? = null
        private var path: String = ""
        private var queryParts = mutableListOf<String>()
        private var fragment: String? = null

        fun scheme(scheme: String?) = apply { this.scheme = scheme }
        fun authority(authority: String?) = apply { this.authority = authority?.let { encode(it, "@:[]:") } }
        fun encodedAuthority(authority: String?) = apply { this.authority = authority }
        fun path(path: String?) = apply { this.path = path?.let { encode(it, "/") }.orEmpty() }
        fun encodedPath(path: String?) = apply { this.path = path.orEmpty() }

        fun appendPath(newSegment: String) = apply {
            val enc = encode(newSegment)
            path = if (path.isEmpty()) "/$enc" else path.trimEnd('/') + "/$enc"
        }

        fun appendEncodedPath(newSegment: String) = apply {
            path = if (path.isEmpty()) {
                if (newSegment.startsWith("/")) newSegment else "/$newSegment"
            } else {
                path.trimEnd('/') + "/" + newSegment.trimStart('/')
            }
        }

        fun query(query: String?) = apply {
            queryParts.clear()
            if (!query.isNullOrEmpty()) queryParts.add(encode(query, "&="))
        }

        fun encodedQuery(query: String?) = apply {
            queryParts.clear()
            if (!query.isNullOrEmpty()) queryParts.add(query)
        }

        fun appendQueryParameter(key: String, value: String?) = apply {
            val k = encode(key)
            val v = if (value == null) "" else encode(value)
            queryParts.add("$k=$v")
        }

        fun clearQuery() = apply { queryParts.clear() }
        fun fragment(fragment: String?) = apply { this.fragment = fragment?.let { encode(it) } }
        fun encodedFragment(fragment: String?) = apply { this.fragment = fragment }

        fun build(): Uri {
            val sb = StringBuilder()
            if (!scheme.isNullOrEmpty()) sb.append(scheme).append(':')
            if (!authority.isNullOrEmpty()) {
                sb.append("//").append(authority)
            }
            if (path.isNotEmpty()) {
                if (!authority.isNullOrEmpty() && !path.startsWith('/')) sb.append('/')
                sb.append(path)
            }
            if (queryParts.isNotEmpty()) {
                sb.append('?').append(queryParts.joinToString("&"))
            }
            if (!fragment.isNullOrEmpty()) {
                sb.append('#').append(fragment)
            }
            return Uri(sb.toString())
        }
    }

    companion object {
        @JvmField val EMPTY: Uri = Uri("")

        @JvmStatic
        fun parse(uriString: String?): Uri = Uri(uriString.orEmpty())

        @JvmStatic
        fun fromFile(file: File): Uri = Uri(file.toURI().toString())

        @JvmStatic
        @JvmOverloads
        fun encode(s: String?, allow: String? = null): String {
            if (s == null) return ""
            if (allow.isNullOrEmpty()) {
                return URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
            }
            val sb = StringBuilder(s.length)
            for (ch in s) {
                if (ch in allow || ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.' || ch == '*') {
                    sb.append(ch)
                } else {
                    sb.append(URLEncoder.encode(ch.toString(), Charsets.UTF_8).replace("+", "%20"))
                }
            }
            return sb.toString()
        }

        @JvmStatic
        fun decode(s: String?): String {
            if (s == null) return ""
            return try {
                URLDecoder.decode(s, Charsets.UTF_8)
            } catch (_: IllegalArgumentException) {
                s
            }
        }

        @JvmStatic
        fun withAppendedPath(baseUri: Uri, pathSegment: String): Uri =
            baseUri.buildUpon().appendEncodedPath(pathSegment).build()
    }
}

class NetworkCapabilities {
    fun hasTransport(transportType: Int): Boolean = transportType == TRANSPORT_WIFI || transportType == TRANSPORT_ETHERNET
    fun hasCapability(capability: Int): Boolean = true

    companion object {
        const val TRANSPORT_CELLULAR = 0
        const val TRANSPORT_WIFI = 1
        const val TRANSPORT_ETHERNET = 3
        const val NET_CAPABILITY_INTERNET = 12
    }
}

open class Network

@Suppress("DEPRECATION")
open class NetworkInfo {
    open fun isConnected(): Boolean = true
    open fun isAvailable(): Boolean = true
    open fun getType(): Int = ConnectivityManager.TYPE_WIFI
}

open class ConnectivityManager {
    @Suppress("DEPRECATION")
    open fun getActiveNetworkInfo(): NetworkInfo? = NetworkInfo()
    open fun getActiveNetwork(): Network? = Network()
    open fun getNetworkCapabilities(network: Network?): NetworkCapabilities? = NetworkCapabilities()

    companion object {
        const val TYPE_MOBILE = 0
        const val TYPE_WIFI = 1
        const val TYPE_ETHERNET = 9
    }
}

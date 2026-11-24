@file:Suppress("unused")

package android.util

import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.regex.Pattern

object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8
    const val NO_CLOSE = 16

    @JvmStatic
    fun encode(input: ByteArray, flags: Int): ByteArray {
        val urlSafe = (flags and URL_SAFE) != 0
        val noPad = (flags and NO_PADDING) != 0
        val noWrap = (flags and NO_WRAP) != 0
        var encoder = when {
            urlSafe -> java.util.Base64.getUrlEncoder()
            noWrap -> java.util.Base64.getEncoder()
            else -> java.util.Base64.getMimeEncoder(76, if ((flags and CRLF) != 0) "\r\n".toByteArray() else "\n".toByteArray())
        }
        if (noPad) encoder = encoder.withoutPadding()
        return encoder.encode(input)
    }

    @JvmStatic
    fun encodeToString(input: ByteArray, flags: Int): String =
        String(encode(input, flags), Charsets.US_ASCII)

    @JvmStatic
    fun encodeToString(input: ByteArray, offset: Int, len: Int, flags: Int): String =
        encodeToString(input.copyOfRange(offset, offset + len), flags)

    @JvmStatic
    fun decode(str: String, flags: Int): ByteArray {
        val clean = str.replace("\\s".toRegex(), "")
        val decoder = if ((flags and URL_SAFE) != 0 || ('-' in clean || '_' in clean)) {
            java.util.Base64.getUrlDecoder()
        } else {
            java.util.Base64.getMimeDecoder()
        }
        return try {
            decoder.decode(clean)
        } catch (_: IllegalArgumentException) {
            val padNeeded = (4 - (clean.length % 4)) % 4
            decoder.decode(clean + "=".repeat(padNeeded))
        }
    }

    @JvmStatic
    fun decode(input: ByteArray, flags: Int): ByteArray =
        decode(String(input, Charsets.US_ASCII), flags)

    @JvmStatic
    fun decode(input: ByteArray, offset: Int, len: Int, flags: Int): ByteArray =
        decode(input.copyOfRange(offset, offset + len), flags)
}

fun interface DesktopLogListener {
    fun onLog(level: String, tag: String, message: String)
}

object Log {
    const val VERBOSE = 2
    const val DEBUG = 3
    const val INFO = 4
    const val WARN = 5
    const val ERROR = 6
    const val ASSERT = 7

    private val listeners = CopyOnWriteArrayList<DesktopLogListener>()

    fun addListener(listener: DesktopLogListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: DesktopLogListener) {
        listeners.remove(listener)
    }

    private fun emit(level: String, tag: String?, msg: String?, tr: Throwable? = null): Int {
        val safeTag = tag ?: "CloudStream"
        val fullMsg = buildString {
            append(msg.orEmpty())
            if (tr != null) {
                if (isNotEmpty()) append('\n')
                append(getStackTraceString(tr))
            }
        }
        listeners.forEach { it.onLog(level, safeTag, fullMsg) }
        return 0
    }

    @JvmStatic fun v(tag: String?, msg: String?) = emit("V", tag, msg)
    @JvmStatic fun v(tag: String?, msg: String?, tr: Throwable?) = emit("V", tag, msg, tr)
    @JvmStatic fun d(tag: String?, msg: String?) = emit("D", tag, msg)
    @JvmStatic fun d(tag: String?, msg: String?, tr: Throwable?) = emit("D", tag, msg, tr)
    @JvmStatic fun i(tag: String?, msg: String?) = emit("I", tag, msg)
    @JvmStatic fun i(tag: String?, msg: String?, tr: Throwable?) = emit("I", tag, msg, tr)
    @JvmStatic fun w(tag: String?, msg: String?) = emit("W", tag, msg)
    @JvmStatic fun w(tag: String?, tr: Throwable?) = emit("W", tag, null, tr)
    @JvmStatic fun w(tag: String?, msg: String?, tr: Throwable?) = emit("W", tag, msg, tr)
    @JvmStatic fun e(tag: String?, msg: String?) = emit("E", tag, msg)
    @JvmStatic fun e(tag: String?, msg: String?, tr: Throwable?) = emit("E", tag, msg, tr)
    @JvmStatic fun wtf(tag: String?, msg: String?) = emit("WTF", tag, msg)
    @JvmStatic fun wtf(tag: String?, msg: String?, tr: Throwable?) = emit("WTF", tag, msg, tr)

    @JvmStatic
    fun getStackTraceString(tr: Throwable?): String {
        if (tr == null) return ""
        val sw = StringWriter()
        tr.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }
}

object Patterns {
    @JvmField
    val WEB_URL: Pattern = Pattern.compile(
        "https?://(?:[-a-zA-Z0-9@:%._+~#=]{1,256}\\.[a-zA-Z0-9()]{1,6}\\b)(?:[-a-zA-Z0-9()@:%_+.~#?&/=]*)"
    )

    @JvmField
    val EMAIL_ADDRESS: Pattern = Pattern.compile(
        "[a-zA-Z0-9+._%\\-]{1,256}@[a-zA-Z0-9][a-zA-Z0-9\\-]{0,64}(?:\\.[a-zA-Z0-9][a-zA-Z0-9\\-]{0,25})+"
    )

    @JvmField
    val IP_ADDRESS: Pattern = Pattern.compile(
        "(?:25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.(?:25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.(?:25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.(?:25[0-5]|2[0-4]\\d|[01]?\\d\\d?)"
    )

    @JvmField
    val DOMAIN_NAME: Pattern = Pattern.compile(
        "(?:[a-zA-Z0-9](?:[a-zA-Z0-9\\-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,}"
    )
}

open class LruCache<K : Any, V : Any>(private val maxSize: Int) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
            return size > maxSize
        }
    }

    @Synchronized
    fun get(key: K): V? {
        map[key]?.let { return it }
        val created = create(key) ?: return null
        map[key] = created
        return created
    }

    @Synchronized
    fun put(key: K, value: V): V? = map.put(key, value)

    @Synchronized
    fun remove(key: K): V? = map.remove(key)

    @Synchronized
    fun evictAll() = map.clear()

    @Synchronized
    fun snapshot(): Map<K, V> = LinkedHashMap(map)

    protected open fun create(key: K): V? = null
}

open class DisplayMetrics {
    @JvmField var widthPixels: Int = 1920
    @JvmField var heightPixels: Int = 1080
    @JvmField var density: Float = 1.0f
    @JvmField var densityDpi: Int = 160
    @JvmField var scaledDensity: Float = 1.0f
    @JvmField var xdpi: Float = 96f
    @JvmField var ydpi: Float = 96f

    companion object {
        const val DENSITY_DEFAULT = 160
    }
}

object TypedValue {
    const val COMPLEX_UNIT_PX = 0
    const val COMPLEX_UNIT_DIP = 1
    const val COMPLEX_UNIT_SP = 2
    @JvmField var resourceId: Int = 0
    @JvmField var data: Int = 0

    @JvmStatic
    fun applyDimension(unit: Int, value: Float, metrics: DisplayMetrics): Float = when (unit) {
        COMPLEX_UNIT_DIP -> value * metrics.density
        COMPLEX_UNIT_SP -> value * metrics.scaledDensity
        else -> value
    }
}

class SparseArray<E> @JvmOverloads constructor(initialCapacity: Int = 10) {
    private val map = LinkedHashMap<Int, E>(initialCapacity)

    fun put(key: Int, value: E) { map[key] = value }
    fun append(key: Int, value: E) { map[key] = value }
    fun get(key: Int): E? = map[key]
    fun get(key: Int, valueIfKeyNotFound: E): E = map[key] ?: valueIfKeyNotFound
    fun remove(key: Int) { map.remove(key) }
    fun delete(key: Int) { map.remove(key) }
    fun clear() = map.clear()
    fun size(): Int = map.size
    fun keyAt(index: Int): Int = map.keys.elementAt(index)
    fun valueAt(index: Int): E = map.values.elementAt(index)
}

interface AttributeSet

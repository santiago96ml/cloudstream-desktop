@file:Suppress("unused")

package android.text

import org.jsoup.Jsoup
import org.jsoup.nodes.Entities

interface Spanned : CharSequence {
    fun <T> getSpans(start: Int, end: Int, type: Class<T>?): Array<T>
    fun getSpanStart(tag: Any?): Int
    fun getSpanEnd(tag: Any?): Int
    fun getSpanFlags(tag: Any?): Int
    fun nextSpanTransition(start: Int, limit: Int, type: Class<*>?): Int
}

interface Spannable : Spanned {
    fun setSpan(what: Any?, start: Int, end: Int, flags: Int)
    fun removeSpan(what: Any?)
}

interface Editable : CharSequence, Appendable, Spannable {
    fun replace(st: Int, en: Int, text: CharSequence): Editable
    fun insert(where: Int, text: CharSequence): Editable
    fun delete(st: Int, en: Int): Editable
    fun clear()
}

interface TextWatcher {
    fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int)
    fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int)
    fun afterTextChanged(s: Editable?)
}

open class SpannedString(private val text: String) : Spanned, CharSequence by text {
    @Suppress("UNCHECKED_CAST")
    override fun <T> getSpans(start: Int, end: Int, type: Class<T>?): Array<T> = emptyArray<Any>() as Array<T>
    override fun getSpanStart(tag: Any?): Int = -1
    override fun getSpanEnd(tag: Any?): Int = -1
    override fun getSpanFlags(tag: Any?): Int = 0
    override fun nextSpanTransition(start: Int, limit: Int, type: Class<*>?): Int = limit
    override fun toString(): String = text
}

class SpannableString(text: CharSequence) : SpannedString(text.toString()), Spannable {
    override fun setSpan(what: Any?, start: Int, end: Int, flags: Int) {}
    override fun removeSpan(what: Any?) {}
}

class SpannableStringBuilder @JvmOverloads constructor(initial: CharSequence = "") : Editable {
    private val sb = StringBuilder(initial)

    override val length: Int get() = sb.length
    override fun get(index: Int): Char = sb[index]
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = sb.subSequence(startIndex, endIndex)
    override fun append(csq: CharSequence?): Editable = apply { sb.append(csq) }
    override fun append(csq: CharSequence?, start: Int, end: Int): Editable = apply { sb.append(csq, start, end) }
    override fun append(c: Char): Editable = apply { sb.append(c) }
    override fun replace(st: Int, en: Int, text: CharSequence): Editable = apply { sb.replace(st, en, text.toString()) }
    override fun insert(where: Int, text: CharSequence): Editable = apply { sb.insert(where, text) }
    override fun delete(st: Int, en: Int): Editable = apply { sb.delete(st, en) }
    override fun clear() { sb.setLength(0) }
    @Suppress("UNCHECKED_CAST")
    override fun <T> getSpans(start: Int, end: Int, type: Class<T>?): Array<T> = emptyArray<Any>() as Array<T>
    override fun getSpanStart(tag: Any?): Int = -1
    override fun getSpanEnd(tag: Any?): Int = -1
    override fun getSpanFlags(tag: Any?): Int = 0
    override fun nextSpanTransition(start: Int, limit: Int, type: Class<*>?): Int = limit
    override fun setSpan(what: Any?, start: Int, end: Int, flags: Int) {}
    override fun removeSpan(what: Any?) {}
    override fun toString(): String = sb.toString()
}

object Html {
    const val FROM_HTML_MODE_LEGACY = 0
    const val FROM_HTML_MODE_COMPACT = 63

    @JvmStatic
    @Deprecated("Use fromHtml(source, flags)")
    fun fromHtml(source: String?): Spanned = fromHtml(source, FROM_HTML_MODE_LEGACY)

    @JvmStatic
    fun fromHtml(source: String?, flags: Int): Spanned {
        if (source.isNullOrEmpty()) return SpannedString("")
        val parsed = Jsoup.parseBodyFragment(source).body().wholeText()
        return SpannedString(Entities.unescape(parsed).trim())
    }

    @JvmStatic
    fun escapeHtml(text: CharSequence?): String =
        Entities.escape(text?.toString().orEmpty())
}

object TextUtils {
    @JvmStatic
    fun isEmpty(str: CharSequence?): Boolean = str == null || str.isEmpty()

    @JvmStatic
    fun isDigitsOnly(str: CharSequence?): Boolean = !str.isNullOrEmpty() && str.all { it.isDigit() }

    @JvmStatic
    fun join(delimiter: CharSequence, tokens: Iterable<*>): String = tokens.joinToString(delimiter)

    @JvmStatic
    fun htmlEncode(s: String): String = Entities.escape(s)
}

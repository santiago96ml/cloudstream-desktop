@file:Suppress("unused")

package android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import java.util.concurrent.CopyOnWriteArrayList

fun interface DesktopToastSink {
    fun onToast(message: String, duration: Int)
}

object DesktopToastBus {
    private val sinks = CopyOnWriteArrayList<DesktopToastSink>()
    fun register(sink: DesktopToastSink) { sinks.addIfAbsent(sink) }
    fun unregister(sink: DesktopToastSink) { sinks.remove(sink) }
    fun emit(msg: String, duration: Int) {
        if (sinks.isEmpty()) println("[TOAST] $msg") else sinks.forEach { it.onToast(msg, duration) }
    }
}

open class Toast(private val context: Context?) {
    var text: CharSequence = ""
    var duration: Int = LENGTH_SHORT

    fun show() {
        DesktopToastBus.emit(text.toString(), duration)
    }

    fun cancel() {}

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1

        @JvmStatic
        fun makeText(context: Context?, text: CharSequence?, duration: Int): Toast =
            Toast(context).apply {
                this.text = text ?: ""
                this.duration = duration
            }

        @JvmStatic
        fun makeText(context: Context?, resId: Int, duration: Int): Toast =
            makeText(context, context?.getString(resId) ?: "string#$resId", duration)
    }
}

open class TextView @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : View(context, attrs) {
    open var text: CharSequence = ""
}
open class EditText @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : TextView(context, attrs)
open class Button @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : TextView(context, attrs)
open class CompoundButton @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : Button(context, attrs) {
    interface OnCheckedChangeListener { fun onCheckedChanged(buttonView: CompoundButton, isChecked: Boolean) }
    open var isChecked: Boolean = false
    open fun setOnCheckedChangeListener(listener: OnCheckedChangeListener?) {}
}
open class CheckBox @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : CompoundButton(context, attrs)
open class RadioButton @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : CompoundButton(context, attrs)
open class Switch @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : CompoundButton(context, attrs)
open class SwitchCompat @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : CompoundButton(context, attrs)
open class LinearLayout @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : ViewGroup(context, attrs) {
    open var orientation: Int = VERTICAL
    companion object { const val HORIZONTAL = 0; const val VERTICAL = 1 }
}
open class FrameLayout @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : ViewGroup(context, attrs)
open class ScrollView @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : FrameLayout(context, attrs)
open class ImageView @JvmOverloads constructor(context: Context? = null, attrs: AttributeSet? = null) : View(context, attrs)

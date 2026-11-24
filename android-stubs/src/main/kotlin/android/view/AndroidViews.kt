@file:Suppress("unused")

package android.view

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.DisplayMetrics

open class KeyEvent @JvmOverloads constructor(
    @JvmField val action: Int = ACTION_DOWN,
    @JvmField val keyCode: Int = 0,
) {
    companion object {
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val KEYCODE_BACK = 4
        const val KEYCODE_DPAD_CENTER = 23
        const val KEYCODE_SPACE = 62
        const val KEYCODE_ENTER = 66
    }
}

open class View @JvmOverloads constructor(
    open val context: Context? = null,
    attrs: AttributeSet? = null,
) {
    fun interface OnClickListener { fun onClick(v: View) }
    var id: Int = NO_ID
    var visibility: Int = VISIBLE
    var isEnabled: Boolean = true
    var isFocusable: Boolean = false
    var tag: Any? = null
    var background: Drawable? = null

    open fun setOnClickListener(l: OnClickListener?) {}
    open fun <T : View> findViewById(id: Int): T? = null
    open fun post(action: Runnable): Boolean { action.run(); return true }
    open fun postDelayed(action: Runnable, delayMillis: Long): Boolean = true

    companion object {
        const val NO_ID = -1
        const val VISIBLE = 0
        const val INVISIBLE = 4
        const val GONE = 8
    }
}

open class ViewGroup @JvmOverloads constructor(
    context: Context? = null,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val childrenList = mutableListOf<View>()
    open val childCount: Int get() = childrenList.size
    open fun getChildAt(index: Int): View? = childrenList.getOrNull(index)
    open fun addView(child: View) { childrenList.add(child) }
    open fun removeView(view: View) { childrenList.remove(view) }
    open fun removeAllViews() { childrenList.clear() }
}

open class Display {
    open fun getMetrics(outMetrics: DisplayMetrics) {}
    open fun getRealMetrics(outMetrics: DisplayMetrics) {}
}

open class Window {
    open val decorView: View = View()
    open fun addFlags(flags: Int) {}
    open fun clearFlags(flags: Int) {}
}

interface WindowManager {
    val defaultDisplay: Display
    open class LayoutParams {
        companion object {
            const val FLAG_KEEP_SCREEN_ON = 128
        }
    }
}

open class LayoutInflater(val context: Context? = null) {
    open fun inflate(resource: Int, root: ViewGroup?, attachToRoot: Boolean = root != null): View = View(context)
    companion object {
        @JvmStatic fun from(context: Context?): LayoutInflater = LayoutInflater(context)
    }
}

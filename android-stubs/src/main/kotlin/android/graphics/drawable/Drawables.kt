@file:Suppress("unused")

package android.graphics.drawable

import android.graphics.Canvas
import android.graphics.ColorFilter

abstract class Drawable {
    open fun draw(canvas: Canvas) {}
    open fun setAlpha(alpha: Int) {}
    open fun setColorFilter(colorFilter: ColorFilter?) {}
    open fun getOpacity(): Int = 0
}

open class ColorDrawable(open var color: Int = 0) : Drawable()
open class GradientDrawable : Drawable()

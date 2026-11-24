@file:Suppress("unused")

package android.graphics

object Color {
    const val BLACK = -0x1000000
    const val DKGRAY = -0xbbbbbc
    const val GRAY = -0x777778
    const val LTGRAY = -0x333334
    const val WHITE = -0x1
    const val RED = -0x10000
    const val GREEN = -0xff0100
    const val BLUE = -0xffff01
    const val YELLOW = -0x100
    const val CYAN = -0xff0001
    const val MAGENTA = -0xff01
    const val TRANSPARENT = 0

    @JvmStatic
    fun rgb(red: Int, green: Int, blue: Int): Int =
        (0xFF shl 24) or ((red and 0xFF) shl 16) or ((green and 0xFF) shl 8) or (blue and 0xFF)

    @JvmStatic
    fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int =
        ((alpha and 0xFF) shl 24) or ((red and 0xFF) shl 16) or ((green and 0xFF) shl 8) or (blue and 0xFF)

    @JvmStatic
    fun parseColor(colorString: String): Int {
        if (!colorString.startsWith("#")) throw IllegalArgumentException("Unknown color: $colorString")
        val hex = colorString.substring(1)
        val raw = hex.toLong(16)
        return when (hex.length) {
            6 -> (raw or 0x00000000FF000000L).toInt()
            8 -> raw.toInt()
            3 -> {
                val r = hex[0].digitToInt(16) * 17
                val g = hex[1].digitToInt(16) * 17
                val b = hex[2].digitToInt(16) * 17
                rgb(r, g, b)
            }
            else -> throw IllegalArgumentException("Unknown color: $colorString")
        }
    }
}

data class Point @JvmOverloads constructor(@JvmField var x: Int = 0, @JvmField var y: Int = 0)

open class Bitmap {
    enum class Config { ALPHA_8, RGB_565, ARGB_8888 }
    companion object {
        @JvmStatic fun createBitmap(width: Int, height: Int, config: Config): Bitmap = Bitmap()
    }
}

open class Paint
open class Canvas @JvmOverloads constructor(bitmap: Bitmap? = null)
open class ColorFilter
open class Typeface {
    companion object {
        @JvmField val DEFAULT = Typeface()
        @JvmField val DEFAULT_BOLD = Typeface()
    }
}

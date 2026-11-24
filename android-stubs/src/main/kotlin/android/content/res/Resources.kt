@file:Suppress("unused")

package android.content.res

import android.util.DisplayMetrics
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

open class Configuration {
    @JvmField var locale: Locale = Locale.getDefault()
    @JvmField var uiMode: Int = 0
}

open class AssetManager {
    private val assetPaths = mutableListOf<String>()

    open fun addAssetPath(path: String): Int {
        assetPaths.add(path)
        return assetPaths.size
    }

    open fun open(fileName: String): InputStream {
        for (p in assetPaths) {
            val f = File(p)
            if (f.isFile) {
                runCatching {
                    val zf = ZipFile(f)
                    val entry = zf.getEntry("assets/$fileName") ?: zf.getEntry(fileName)
                    if (entry != null) {
                        val bytes = zf.getInputStream(entry).use { it.readBytes() }
                        zf.close()
                        return ByteArrayInputStream(bytes)
                    }
                    zf.close()
                }
            } else if (f.isDirectory) {
                val target = File(f, fileName)
                if (target.isFile) return target.inputStream()
            }
        }
        throw java.io.FileNotFoundException("Asset not found: $fileName")
    }

    open fun close() {}
}

object DesktopResourceRegistry {
    private val strings = ConcurrentHashMap<Int, String>().apply {
        put(1001, "Extensiones")
        put(1002, "No se pudo cargar la extensión: %s")
        put(1003, "Aplicación no encontrada")
        put(1004, "Error de carga")
    }

    fun getString(id: Int): String = strings[id] ?: "string#$id"
    fun getIdentifier(name: String, defType: String?, defPackage: String?): Int = name.hashCode()
}

open class Resources @JvmOverloads constructor(
    open val assets: AssetManager = AssetManager(),
    open val displayMetrics: DisplayMetrics = DisplayMetrics(),
    open val configuration: Configuration = Configuration(),
) {
    open fun getString(id: Int): String = DesktopResourceRegistry.getString(id)
    open fun getString(id: Int, vararg formatArgs: Any?): String {
        val tmpl = getString(id)
        return runCatching { tmpl.format(*formatArgs) }.getOrDefault(tmpl)
    }

    open fun getIdentifier(name: String, defType: String?, defPackage: String?): Int =
        DesktopResourceRegistry.getIdentifier(name, defType, defPackage)

    open fun getBoolean(id: Int): Boolean = false
    open fun getInteger(id: Int): Int = 0
    open fun getColor(id: Int): Int = 0

    companion object {
        private val systemRes = Resources()
        @JvmStatic fun getSystem(): Resources = systemRes
    }
}

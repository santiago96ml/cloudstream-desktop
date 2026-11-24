@file:Suppress("unused")

package android.os

import com.lagradost.desktop.storage.DesktopPaths
import java.io.File
import java.io.Serializable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

object Build {
    const val MANUFACTURER = "Desktop"
    const val BRAND = "Windows"
    const val MODEL = "CloudStream-Desktop-x64"
    const val DEVICE = "pc"
    const val PRODUCT = "cloudstream_desktop"
    const val FINGERPRINT = "windows/desktop/pc:14/desktop"
    @JvmField val SUPPORTED_ABIS: Array<String> = arrayOf("x86_64", "arm64-v8a")

    object VERSION {
        const val SDK_INT = 34
        const val RELEASE = "14"
        const val CODENAME = "REL"
    }

    object VERSION_CODES {
        const val M = 23
        const val N = 24
        const val O = 26
        const val P = 28
        const val Q = 29
        const val R = 30
        const val S = 31
        const val TIRAMISU = 33
        const val UPSIDE_DOWN_CAKE = 34
        const val VANILLA_ICE_CREAM = 35
        const val BAKLAVA = 36
    }
}

interface Parcelable {
    fun describeContents(): Int = 0
    fun writeToParcel(dest: Parcel, flags: Int) {}
}

class Parcel {
    fun writeString(v: String?) {}
    fun readString(): String? = null
    fun writeInt(v: Int) {}
    fun readInt(): Int = 0
    fun writeLong(v: Long) {}
    fun readLong(): Long = 0L
}

class Bundle : Cloneable, Parcelable {
    private val data = ConcurrentHashMap<String, Any?>()

    fun containsKey(key: String?): Boolean = key != null && data.containsKey(key)
    fun putString(key: String?, value: String?) { if (key != null) data[key] = value }
    fun getString(key: String?): String? = data[key] as? String
    fun getString(key: String?, defaultValue: String?): String? = (data[key] as? String) ?: defaultValue
    fun putInt(key: String?, value: Int) { if (key != null) data[key] = value }
    fun getInt(key: String?, defaultValue: Int = 0): Int = (data[key] as? Number)?.toInt() ?: defaultValue
    fun putLong(key: String?, value: Long) { if (key != null) data[key] = value }
    fun getLong(key: String?, defaultValue: Long = 0L): Long = (data[key] as? Number)?.toLong() ?: defaultValue
    fun putBoolean(key: String?, value: Boolean) { if (key != null) data[key] = value }
    fun getBoolean(key: String?, defaultValue: Boolean = false): Boolean = (data[key] as? Boolean) ?: defaultValue
    fun putSerializable(key: String?, value: Serializable?) { if (key != null) data[key] = value }
    fun getSerializable(key: String?): Serializable? = data[key] as? Serializable
    @Suppress("DEPRECATION")
    fun get(key: String?): Any? = data[key]
    fun keySet(): Set<String> = data.keys.toSet()
    fun clear() = data.clear()
}

class Message {
    @JvmField var what: Int = 0
    @JvmField var arg1: Int = 0
    @JvmField var arg2: Int = 0
    @JvmField var obj: Any? = null

    companion object {
        @JvmStatic fun obtain(): Message = Message()
    }
}

class Looper private constructor(val isMain: Boolean) {
    companion object {
        private val main = Looper(true)
        @JvmStatic fun getMainLooper(): Looper = main
        @JvmStatic fun myLooper(): Looper? = if (SwingUtilities.isEventDispatchThread()) main else null
        @JvmStatic fun prepare() {}
        @JvmStatic fun loop() {}
    }
}

open class Handler @JvmOverloads constructor(val looper: Looper = Looper.getMainLooper()) {
    open fun handleMessage(msg: Message) {}

    fun post(r: Runnable): Boolean {
        if (looper.isMain) {
            SwingUtilities.invokeLater(r)
        } else {
            sharedScheduler.execute(r)
        }
        return true
    }

    fun postDelayed(r: Runnable, delayMillis: Long): Boolean {
        sharedScheduler.schedule({
            if (looper.isMain) SwingUtilities.invokeLater(r) else r.run()
        }, delayMillis.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        return true
    }

    fun removeCallbacks(r: Runnable) {}
    fun removeCallbacksAndMessages(token: Any?) {}
    fun sendEmptyMessage(what: Int): Boolean = post { handleMessage(Message().apply { this.what = what }) }

    companion object {
        private val sharedScheduler = Executors.newScheduledThreadPool(2) { r ->
            Thread(r, "AndroidStubHandler").apply { isDaemon = true }
        }
    }
}

object Environment {
    const val DIRECTORY_DOWNLOADS = "Downloads"
    const val DIRECTORY_MOVIES = "Movies"

    @JvmStatic
    fun getExternalStorageDirectory(): File = DesktopPaths.downloadsDir

    @JvmStatic
    fun getExternalStoragePublicDirectory(type: String?): File =
        File(DesktopPaths.downloadsDir, type.orEmpty()).also { it.mkdirs() }
}

object SystemClock {
    @JvmStatic fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000L
    @JvmStatic fun uptimeMillis(): Long = System.currentTimeMillis()
}

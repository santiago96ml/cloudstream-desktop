@file:Suppress("unused")

package com.lagradost.cloudstream3

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.DesktopContext
import android.util.DisplayMetrics
import android.widget.Toast
import com.lagradost.api.setContext
import com.lagradost.cloudstream3.utils.DataStore
import com.lagradost.cloudstream3.utils.DataStore.getKey
import com.lagradost.cloudstream3.utils.DataStore.getKeys
import com.lagradost.cloudstream3.utils.DataStore.removeKey
import com.lagradost.cloudstream3.utils.DataStore.removeKeys
import com.lagradost.cloudstream3.utils.DataStore.setKey
import java.awt.Desktop
import java.net.URI

object R {
    object string {
        const val extensions = 1001
        const val plugin_load_fail = 1002
        const val app_not_found_error = 1003
        const val error_loading = 1004
    }
}

object CommonActivity {
    @JvmStatic
    var activity: Activity? = null
    val displayMetrics = DisplayMetrics()
    val screenWidth: Int get() = displayMetrics.widthPixels
    val screenHeight: Int get() = displayMetrics.heightPixels

    @JvmStatic
    fun showToast(message: Int, duration: Int? = null) {
        val ctx = CloudStreamApp.context ?: DesktopContext()
        Toast.makeText(ctx, ctx.getString(message), duration ?: Toast.LENGTH_SHORT).show()
    }

    @JvmStatic
    fun showToast(message: String?, duration: Int? = null) {
        if (message == null) return
        Toast.makeText(CloudStreamApp.context, message, duration ?: Toast.LENGTH_SHORT).show()
    }

    @JvmStatic
    fun showToast(activity: Activity?, message: String?, duration: Int? = null) {
        showToast(message, duration)
    }
}

open class CloudStreamApp : Application() {
    companion object {
        @Volatile
        private var _context: Context = DesktopContext().also {
            setContext(it)
            if (CommonActivity.activity == null) {
                CommonActivity.activity = Activity(it)
            }
        }

        @JvmStatic
        var context: Context?
            get() = _context
            set(value) {
                if (value != null) {
                    _context = value
                    setContext(value)
                    CommonActivity.activity = Activity(value)
                }
            }

        @JvmStatic
        fun <T : Any> getKeyClass(path: String, valueType: Class<T>): T? =
            context?.let { DataStore.run { it.getKey(path, valueType) } }

        @JvmStatic
        fun <T : Any> setKeyClass(path: String, value: T) {
            context?.let { DataStore.run { it.setKey(path, value) } }
        }

        @JvmStatic
        fun removeKeys(folder: String): Int? =
            context?.let { DataStore.run { it.removeKeys(folder) } }

        @JvmStatic
        fun <T> setKey(path: String, value: T) {
            context?.let { DataStore.run { it.setKey(path, value) } }
        }

        @JvmStatic
        fun <T> setKey(folder: String, path: String, value: T) {
            context?.let { DataStore.run { it.setKey(folder, path, value) } }
        }

        inline fun <reified T : Any> getKey(path: String, defVal: T?): T? =
            context?.let { DataStore.run { it.getKey(path, defVal) } }

        inline fun <reified T : Any> getKey(path: String): T? =
            context?.let { DataStore.run { it.getKey(path) } }

        inline fun <reified T : Any> getKey(folder: String, path: String): T? =
            context?.let { DataStore.run { it.getKey(folder, path) } }

        inline fun <reified T : Any> getKey(folder: String, path: String, defVal: T?): T? =
            context?.let { DataStore.run { it.getKey(folder, path, defVal) } }

        @JvmStatic
        fun getKeys(folder: String): List<String>? =
            context?.let { DataStore.run { it.getKeys(folder) } }

        @JvmStatic
        fun removeKey(folder: String, path: String) {
            context?.let { DataStore.run { it.removeKey(folder, path) } }
        }

        @JvmStatic
        fun removeKey(path: String) {
            context?.let { DataStore.run { it.removeKey(path) } }
        }

        @JvmStatic
        @JvmOverloads
        fun openBrowser(url: String, fallbackWebView: Boolean = false, fragment: Any? = null) {
            runCatching {
                if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().browse(URI(url))
                }
            }
        }
    }
}

@Deprecated("Use CloudStreamApp instead")
open class AcraApplication : Application() {
    companion object {
        val context: Context? get() = CloudStreamApp.context
        fun removeKeys(folder: String): Int? = CloudStreamApp.removeKeys(folder)
        fun <T> setKey(path: String, value: T) = CloudStreamApp.setKey(path, value)
        fun <T> setKey(folder: String, path: String, value: T) = CloudStreamApp.setKey(folder, path, value)
        inline fun <reified T : Any> getKey(path: String, defVal: T?): T? = CloudStreamApp.getKey(path, defVal)
        inline fun <reified T : Any> getKey(path: String): T? = CloudStreamApp.getKey(path)
        inline fun <reified T : Any> getKey(folder: String, path: String): T? = CloudStreamApp.getKey(folder, path)
        inline fun <reified T : Any> getKey(folder: String, path: String, defVal: T?): T? = CloudStreamApp.getKey(folder, path, defVal)
    }
}

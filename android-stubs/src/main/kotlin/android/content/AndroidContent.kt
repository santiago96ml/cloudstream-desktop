@file:Suppress("unused")

package android.content

import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.DesktopResourceRegistry
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import com.lagradost.desktop.storage.DesktopPaths
import com.lagradost.desktop.storage.JsonPreferenceStore
import com.lagradost.desktop.storage.TypedPrefEntry
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class DesktopSharedPreferences(file: File) : SharedPreferences {
    private val store = JsonPreferenceStore(file)
    private val listeners = ConcurrentHashMap.newKeySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): Map<String, *> = store.getAll()
    override fun getString(key: String?, defValue: String?): String? =
        if (key == null) defValue else store.getString(key, defValue)
    override fun getStringSet(key: String?, defValues: Set<String>?): Set<String>? =
        if (key == null) defValues else store.getStringSet(key, defValues?.toMutableSet())
    override fun getInt(key: String?, defValue: Int): Int =
        if (key == null) defValue else store.getInt(key, defValue)
    override fun getLong(key: String?, defValue: Long): Long =
        if (key == null) defValue else store.getLong(key, defValue)
    override fun getFloat(key: String?, defValue: Float): Float =
        if (key == null) defValue else store.getFloat(key, defValue)
    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        if (key == null) defValue else store.getBoolean(key, defValue)
    override fun contains(key: String?): Boolean = key != null && store.contains(key)

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        listener?.let { listeners.add(it) }
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        listener?.let { listeners.remove(it) }
    }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, TypedPrefEntry?>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?) = apply {
            if (key != null) pending[key] = value?.let { TypedPrefEntry("S", value = it) }
        }
        override fun putStringSet(key: String?, values: Set<String>?) = apply {
            if (key != null) pending[key] = values?.let { TypedPrefEntry("SS", listValue = it.toList()) }
        }
        override fun putInt(key: String?, value: Int) = apply {
            if (key != null) pending[key] = TypedPrefEntry("I", value = value.toString())
        }
        override fun putLong(key: String?, value: Long) = apply {
            if (key != null) pending[key] = TypedPrefEntry("L", value = value.toString())
        }
        override fun putFloat(key: String?, value: Float) = apply {
            if (key != null) pending[key] = TypedPrefEntry("F", value = value.toString())
        }
        override fun putBoolean(key: String?, value: Boolean) = apply {
            if (key != null) pending[key] = TypedPrefEntry("B", value = value.toString())
        }
        override fun remove(key: String?) = apply {
            if (key != null) pending[key] = null
        }
        override fun clear() = apply { clearRequested = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            val snapshot = LinkedHashMap(pending)
            store.applyBatch(clearRequested, snapshot)
            snapshot.keys.forEach { k ->
                listeners.forEach { it.onSharedPreferenceChanged(this@DesktopSharedPreferences, k) }
            }
        }
    }
}

interface DialogInterface {
    interface OnClickListener {
        fun onClick(dialog: DialogInterface, which: Int)
    }

    interface OnDismissListener {
        fun onDismiss(dialog: DialogInterface)
    }

    interface OnCancelListener {
        fun onCancel(dialog: DialogInterface)
    }

    fun dismiss()
    fun cancel()

    companion object {
        const val BUTTON_POSITIVE = -1
        const val BUTTON_NEGATIVE = -2
        const val BUTTON_NEUTRAL = -3
    }
}

data class ComponentName(val packageName: String, val className: String)

open class Intent @JvmOverloads constructor(
    open var action: String? = null,
    open var data: Uri? = null,
) {
    private val extras = Bundle()
    private val flagsSet = mutableSetOf<Int>()

    constructor(packageContext: Context?, cls: Class<*>?) : this() {
        if (packageContext != null && cls != null) {
            component = ComponentName(packageContext.packageName, cls.name)
        }
    }

    var type: String? = null
    var component: ComponentName? = null
    var flags: Int = 0

    fun setDataAndType(data: Uri?, type: String?) = apply {
        this.data = data
        this.type = type
    }

    fun addFlags(flags: Int) = apply { this.flags = this.flags or flags }
    fun putExtra(name: String, value: String?) = apply { extras.putString(name, value) }
    fun putExtra(name: String, value: Int) = apply { extras.putInt(name, value) }
    fun putExtra(name: String, value: Boolean) = apply { extras.putBoolean(name, value) }
    fun getStringExtra(name: String): String? = extras.getString(name)
    fun getIntExtra(name: String, defaultValue: Int): Int = extras.getInt(name, defaultValue)
    fun getBooleanExtra(name: String, defaultValue: Boolean): Boolean = extras.getBoolean(name, defaultValue)

    companion object {
        const val ACTION_VIEW = "android.intent.action.VIEW"
        const val ACTION_SEND = "android.intent.action.SEND"
        const val ACTION_MAIN = "android.intent.action.MAIN"
        const val FLAG_ACTIVITY_NEW_TASK = 0x10000000
        const val EXTRA_TEXT = "android.intent.extra.TEXT"

        @JvmStatic
        fun createChooser(target: Intent?, title: CharSequence?): Intent = target ?: Intent()

        @JvmStatic
        fun makeRestartActivityTask(mainActivity: ComponentName?): Intent = Intent(ACTION_MAIN)
    }
}

data class ClipData(val label: CharSequence?, val text: CharSequence?) {
    companion object {
        @JvmStatic
        fun newPlainText(label: CharSequence?, text: CharSequence?): ClipData = ClipData(label, text)
    }
}

open class ClipboardManager {
    private var _primaryClip: ClipData? = null
    open fun getPrimaryClip(): ClipData? = _primaryClip
    open fun setPrimaryClip(clip: ClipData) {
        _primaryClip = clip
        runCatching {
            val sel = java.awt.datatransfer.StringSelection(clip.text?.toString().orEmpty())
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, null)
        }
    }
}

abstract class Context {
    abstract val filesDir: File
    abstract val cacheDir: File
    abstract val packageName: String
    abstract val resources: Resources
    abstract val assets: AssetManager
    abstract val classLoader: ClassLoader
    abstract val applicationContext: Context
    abstract val packageManager: PackageManager

    abstract fun getSharedPreferences(name: String, mode: Int): SharedPreferences
    open fun getExternalFilesDir(type: String?): File? = DesktopPaths.filesDir
    open fun getSystemService(name: String): Any? = when (name) {
        CLIPBOARD_SERVICE -> ClipboardManager()
        CONNECTIVITY_SERVICE -> android.net.ConnectivityManager()
        else -> null
    }

    open fun checkSelfPermission(permission: String): Int = PackageManager.PERMISSION_GRANTED
    open fun startActivity(intent: Intent?) {}
    open fun startActivity(intent: Intent?, options: Bundle?) {}

    fun getString(resId: Int): String = DesktopResourceRegistry.getString(resId)
    fun getString(resId: Int, vararg formatArgs: Any?): String {
        val tmpl = getString(resId)
        return runCatching { tmpl.format(*formatArgs) }.getOrDefault(tmpl)
    }

    fun getText(resId: Int): CharSequence = getString(resId)

    companion object {
        const val MODE_PRIVATE = 0
        const val CLIPBOARD_SERVICE = "clipboard"
        const val CONNECTIVITY_SERVICE = "connectivity"
        const val NOTIFICATION_SERVICE = "notification"
        const val WINDOW_SERVICE = "window"
    }
}

open class ContextWrapper(open val baseContext: Context) : Context() {
    override val filesDir: File get() = baseContext.filesDir
    override val cacheDir: File get() = baseContext.cacheDir
    override val packageName: String get() = baseContext.packageName
    override val resources: Resources get() = baseContext.resources
    override val assets: AssetManager get() = baseContext.assets
    override val classLoader: ClassLoader get() = baseContext.classLoader
    override val applicationContext: Context get() = baseContext.applicationContext
    override val packageManager: PackageManager get() = baseContext.packageManager
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        baseContext.getSharedPreferences(name, mode)
    override fun getSystemService(name: String): Any? = baseContext.getSystemService(name)
    override fun startActivity(intent: Intent?) = baseContext.startActivity(intent)
    override fun startActivity(intent: Intent?, options: Bundle?) = baseContext.startActivity(intent, options)
}

class DesktopContext(
    private val loader: ClassLoader = DesktopContext::class.java.classLoader,
) : Context() {
    private val prefStores = ConcurrentHashMap<String, SharedPreferences>()

    override val filesDir: File get() = DesktopPaths.filesDir
    override val cacheDir: File get() = DesktopPaths.cacheDir
    override val packageName: String = "com.lagradost.cloudstream3"
    override val assets: AssetManager = AssetManager()
    override val resources: Resources = Resources(assets, android.util.DisplayMetrics(), Configuration())
    override val classLoader: ClassLoader get() = loader
    override val applicationContext: Context get() = this
    override val packageManager: PackageManager = PackageManager()

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        prefStores.computeIfAbsent(name) { n ->
            val safe = n.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            DesktopSharedPreferences(File(DesktopPaths.prefsDir, "$safe.json"))
        }
}

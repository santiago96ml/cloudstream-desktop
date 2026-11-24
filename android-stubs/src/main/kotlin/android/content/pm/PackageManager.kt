@file:Suppress("unused")

package android.content.pm

import android.content.ComponentName
import android.content.Intent

open class ApplicationInfo {
    @JvmField var packageName: String = "com.lagradost.cloudstream3"
    @JvmField var flags: Int = 0
}

open class PackageInfo {
    @JvmField var packageName: String = "com.lagradost.cloudstream3"
    @JvmField var versionName: String? = "4.9.1"
    @JvmField var versionCode: Int = 68
    @JvmField var applicationInfo: ApplicationInfo? = ApplicationInfo()
}

open class PackageManager {
    open fun getPackageInfo(packageName: String, flags: Int): PackageInfo =
        PackageInfo().apply { this.packageName = packageName }

    open fun getLaunchIntentForPackage(packageName: String): Intent? =
        Intent(Intent.ACTION_MAIN).apply { component = ComponentName(packageName, "MainActivity") }

    companion object {
        const val PERMISSION_GRANTED = 0
        const val PERMISSION_DENIED = -1
    }
}

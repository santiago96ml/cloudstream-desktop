@file:Suppress("unused")

package androidx.fragment.app

import android.content.Context
import android.view.View

open class Fragment {
    open val context: Context? get() = null
    open val view: View? get() = null
}

open class FragmentManager {
    val fragments: List<Fragment> = emptyList()
}

open class FragmentActivity : androidx.appcompat.app.AppCompatActivity() {
    open val supportFragmentManager: FragmentManager = FragmentManager()
}

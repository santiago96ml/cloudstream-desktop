@file:Suppress("unused")

package androidx.appcompat.app

import android.content.Context

open class AlertDialog(context: Context) : android.app.AlertDialog(context) {
    open class Builder(context: Context) : android.app.AlertDialog.Builder(context)
}

open class AppCompatActivity : android.app.Activity()

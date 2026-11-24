@file:Suppress("unused")

package android.app

import android.content.Context
import android.content.ContextWrapper
import android.content.DesktopContext
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import android.view.Window
import javax.swing.SwingUtilities

open class Application : ContextWrapper(DesktopContext()) {
    open fun onCreate() {}
}

open class Activity(base: Context = DesktopContext()) : ContextWrapper(base) {
    open val window: Window = Window()
    open fun runOnUiThread(action: Runnable) {
        if (SwingUtilities.isEventDispatchThread()) action.run() else SwingUtilities.invokeLater(action)
    }
    open fun <T : View> findViewById(id: Int): T? = null
    open fun onCreate(savedInstanceState: Bundle?) {}
}

open class Dialog(val context: Context) : DialogInterface {
    override fun dismiss() {}
    override fun cancel() {}
    open fun show() {}
}

open class AlertDialog(context: Context) : Dialog(context) {
    open class Builder(private val context: Context) {
        private var title: CharSequence? = null
        private var message: CharSequence? = null
        open fun setTitle(title: CharSequence?) = apply { this.title = title }
        open fun setTitle(titleId: Int) = apply { this.title = context.getString(titleId) }
        open fun setMessage(message: CharSequence?) = apply { this.message = message }
        open fun setMessage(messageId: Int) = apply { this.message = context.getString(messageId) }
        open fun setView(view: View?) = apply { }
        open fun setPositiveButton(text: CharSequence?, listener: DialogInterface.OnClickListener?) = apply { }
        open fun setNegativeButton(text: CharSequence?, listener: DialogInterface.OnClickListener?) = apply { }
        open fun setNeutralButton(text: CharSequence?, listener: DialogInterface.OnClickListener?) = apply { }
        open fun setCancelable(cancelable: Boolean) = apply { }
        open fun create(): AlertDialog = AlertDialog(context)
        open fun show(): AlertDialog = create().also { it.show() }
    }
}

package com.lagradost.api

import java.lang.ref.WeakReference

@Volatile
private var desktopContextRef: WeakReference<Any>? = null

actual fun getContext(): Any? = desktopContextRef?.get()

actual fun setContext(context: Any?) {
    desktopContextRef = context?.let { WeakReference(it) }
}

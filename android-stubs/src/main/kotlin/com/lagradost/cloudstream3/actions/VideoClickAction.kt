@file:Suppress("unused")

package com.lagradost.cloudstream3.actions

import android.content.Context
import com.lagradost.cloudstream3.utils.Coroutines.atomicListOf

object VideoClickActionHolder {
    val allVideoClickActions = atomicListOf<VideoClickAction>()
}

abstract class VideoClickAction {
    abstract val name: String
    open val isPlayer: Boolean = false
    var sourcePlugin: String? = null
    abstract fun shouldShow(context: Context?, video: Any?): Boolean
}

package com.lagradost.desktop.player

import com.lagradost.desktop.storage.DesktopPaths
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

@Structure.FieldOrder("event_id", "error", "reply_userdata", "data")
open class MpvEvent : Structure() {
    @JvmField var event_id: Int = 0
    @JvmField var error: Int = 0
    @JvmField var reply_userdata: Long = 0L
    @JvmField var data: Pointer? = null
}

@Structure.FieldOrder("reason", "error")
open class MpvEventEndFile(p: Pointer?) : Structure(p) {
    constructor() : this(null)

    @JvmField var reason: Int = 0
    @JvmField var error: Int = 0

    init {
        if (p != null) read()
    }
}

@Structure.FieldOrder("prefix", "level", "text", "log_level")
open class MpvLogMessage(p: Pointer?) : Structure(p) {
    constructor() : this(null)

    @JvmField var prefix: String? = null
    @JvmField var level: String? = null
    @JvmField var text: String? = null
    @JvmField var log_level: Int = 0

    init {
        if (p != null) read()
    }
}

/**
 * Direct JNA binding to native `libmpv-2.dll`.
 */
interface MpvLibrary : Library {
    fun mpv_client_api_version(): Long
    fun mpv_error_string(error: Int): String
    fun mpv_create(): Pointer?
    fun mpv_initialize(handle: Pointer): Int
    fun mpv_terminate_destroy(handle: Pointer)
    fun mpv_free(data: Pointer?)
    fun mpv_request_log_messages(handle: Pointer, minLevel: String): Int
    fun mpv_set_option_string(handle: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(handle: Pointer, name: String, data: String): Int
    fun mpv_get_property_string(handle: Pointer, name: String): Pointer?
    fun mpv_command(handle: Pointer, args: Array<String?>): Int
    fun mpv_command_async(handle: Pointer, replyUserdata: Long, args: Array<String?>): Int
    fun mpv_wait_event(handle: Pointer, timeout: Double): MpvEvent?

    companion object {
        const val MPV_EVENT_NONE = 0
        const val MPV_EVENT_SHUTDOWN = 1
        const val MPV_EVENT_LOG_MESSAGE = 2
        const val MPV_EVENT_START_FILE = 6
        const val MPV_EVENT_END_FILE = 7
        const val MPV_EVENT_FILE_LOADED = 8
        const val MPV_EVENT_SEEK = 20
        const val MPV_EVENT_PLAYBACK_RESTART = 21

        const val MPV_END_FILE_REASON_EOF = 0
        const val MPV_END_FILE_REASON_STOP = 2
        const val MPV_END_FILE_REASON_QUIT = 3
        const val MPV_END_FILE_REASON_ERROR = 4
        const val MPV_END_FILE_REASON_REDIRECT = 5

        @Volatile
        private var cached: MpvLibrary? = null

        fun load(): MpvLibrary {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val dll = DesktopPaths.findRuntimeFile("libmpv-2.dll")
                val path = dll?.absolutePath ?: "libmpv-2"
                if (dll != null) {
                    dll.parentFile?.let { dir ->
                        val prev = System.getProperty("jna.library.path").orEmpty()
                        if (!prev.contains(dir.absolutePath)) {
                            System.setProperty(
                                "jna.library.path",
                                if (prev.isBlank()) dir.absolutePath else "${dir.absolutePath};$prev"
                            )
                        }
                    }
                }
                val loaded = Native.load(path, MpvLibrary::class.java)
                cached = loaded
                return loaded
            }
        }
    }
}

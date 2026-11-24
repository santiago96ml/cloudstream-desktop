package com.lagradost.desktop.runtime

import android.util.DesktopLogListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RuntimeLogEntry(
    val timestampMs: Long,
    val level: String,
    val tag: String,
    val message: String,
) {
    fun formatted(): String {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(timestampMs))
        return "[$time] $level/$tag: $message"
    }
}

/**
 * In-memory ring buffer capturing plugin & runtime logs for the F12 Diagnostics Console.
 */
object RuntimeLogBuffer {
    private const val MAX_ENTRIES = 1000
    private val lock = Any()
    private val buffer = ArrayDeque<RuntimeLogEntry>(MAX_ENTRIES)
    private val _entries = MutableStateFlow<List<RuntimeLogEntry>>(emptyList())
    val entries: StateFlow<List<RuntimeLogEntry>> = _entries.asStateFlow()

    @Volatile
    private var installed = false

    private val listener = DesktopLogListener { level, tag, message ->
        append(level, tag, message)
    }

    fun install() {
        if (installed) return
        installed = true
        Log.addListener(listener)
    }

    fun append(level: String, tag: String, message: String) {
        val entry = RuntimeLogEntry(System.currentTimeMillis(), level, tag, message)
        val snapshot = synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) buffer.removeFirst()
            buffer.addLast(entry)
            buffer.toList()
        }
        _entries.value = snapshot
    }

    fun clear() {
        synchronized(lock) { buffer.clear() }
        _entries.value = emptyList()
    }
}

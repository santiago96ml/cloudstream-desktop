package com.lagradost.desktop.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

@Serializable
data class TypedPrefEntry(
    val type: String, // "S", "B", "I", "F", "L", "SS"
    val value: String? = null,
    val listValue: List<String> = emptyList(),
)

/**
 * Thread-safe atomic JSON key-value store backing Android SharedPreferences stubs
 * and CloudStreamApp.getKey / setKey APIs on Windows desktop.
 */
class JsonPreferenceStore(private val file: File) {
    private val lock = ReentrantReadWriteLock()
    private val entries = ConcurrentHashMap<String, TypedPrefEntry>()
    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        lock.write {
            entries.clear()
            if (!file.isFile) return
            try {
                val text = file.readText(Charsets.UTF_8)
                if (text.isNotBlank()) {
                    val decoded = json.decodeFromString<Map<String, TypedPrefEntry>>(text)
                    entries.putAll(decoded)
                }
            } catch (_: Throwable) {
                // Keep empty map rather than crashing on a corrupt prefs file
            }
        }
    }

    fun getAll(): Map<String, Any?> = lock.read {
        entries.mapValues { (_, v) ->
            when (v.type) {
                "B" -> v.value?.toBooleanStrictOrNull() ?: false
                "I" -> v.value?.toIntOrNull() ?: 0
                "F" -> v.value?.toFloatOrNull() ?: 0f
                "L" -> v.value?.toLongOrNull() ?: 0L
                "SS" -> v.listValue.toSet()
                else -> v.value
            }
        }
    }

    fun contains(key: String): Boolean = lock.read { entries.containsKey(key) }

    fun getString(key: String, defValue: String?): String? = lock.read {
        entries[key]?.value ?: defValue
    }

    fun getInt(key: String, defValue: Int): Int = lock.read {
        entries[key]?.value?.toIntOrNull() ?: defValue
    }

    fun getLong(key: String, defValue: Long): Long = lock.read {
        entries[key]?.value?.toLongOrNull() ?: defValue
    }

    fun getFloat(key: String, defValue: Float): Float = lock.read {
        entries[key]?.value?.toFloatOrNull() ?: defValue
    }

    fun getBoolean(key: String, defValue: Boolean): Boolean = lock.read {
        entries[key]?.value?.toBooleanStrictOrNull() ?: defValue
    }

    fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = lock.read {
        entries[key]?.let { it.listValue.toMutableSet() } ?: defValues
    }

    fun applyBatch(clearAll: Boolean, ops: Map<String, TypedPrefEntry?>) {
        lock.write {
            if (clearAll) entries.clear()
            for ((k, v) in ops) {
                if (v == null) entries.remove(k) else entries[k] = v
            }
            flushToDisk()
        }
    }

    private fun flushToDisk() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        val payload = json.encodeToString(entries.toMap())
        tmp.writeText(payload, Charsets.UTF_8)
        try {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

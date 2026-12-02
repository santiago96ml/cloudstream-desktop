package com.lagradost.desktop.app.state

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.desktop.runtime.PluginCallResult
import com.lagradost.desktop.runtime.SafePluginInvoker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class PrefetchedEpisodeLinks(
    val links: List<ExtractorLink>,
    val subs: List<SubtitleFile>,
    val cachedAtMs: Long,
)

/**
 * Bounded LRU + TTL cache for pre-extracted episode stream links, deduplicating concurrent prefetches.
 */
class EpisodePrefetchCache(
    private val ttlMs: Long = 10 * 60_000L,
    private val maxEntries: Int = 8,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val cache = object : LinkedHashMap<String, PrefetchedEpisodeLinks>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PrefetchedEpisodeLinks>?): Boolean {
            return size > maxEntries
        }
    }
    private val inFlightKeys = ConcurrentHashMap.newKeySet<String>()

    private fun cacheKey(providerName: String, episodeDataUrl: String): String =
        "${providerName}::${episodeDataUrl}"

    fun prefetchIfNeeded(
        scope: CoroutineScope,
        invoker: SafePluginInvoker,
        api: MainAPI,
        episodeDataUrl: String,
    ) {
        if (episodeDataUrl.isBlank()) return
        if (!scope.isActive) return
        if (peek(api.name, episodeDataUrl) != null) return
        val key = cacheKey(api.name, episodeDataUrl)
        if (!inFlightKeys.add(key)) return

        scope.launch {
            try {
                val result = invoker.loadLinks(api, episodeDataUrl)
                if (result is PluginCallResult.Success && result.data.first.isNotEmpty()) {
                    val entry = PrefetchedEpisodeLinks(
                        links = result.data.first,
                        subs = result.data.second,
                        cachedAtMs = clockMs(),
                    )
                    synchronized(lock) {
                        cache[key] = entry
                    }
                }
            } finally {
                inFlightKeys.remove(key)
            }
        }
    }

    fun peek(providerName: String, episodeDataUrl: String): PrefetchedEpisodeLinks? {
        val key = cacheKey(providerName, episodeDataUrl)
        synchronized(lock) {
            val entry = cache[key] ?: return null
            if (clockMs() - entry.cachedAtMs > ttlMs) {
                cache.remove(key)
                return null
            }
            return entry
        }
    }

    fun consume(providerName: String, episodeDataUrl: String): PrefetchedEpisodeLinks? {
        val key = cacheKey(providerName, episodeDataUrl)
        synchronized(lock) {
            val entry = cache.remove(key) ?: return null
            if (clockMs() - entry.cachedAtMs > ttlMs) {
                return null
            }
            return entry
        }
    }

    fun putForTesting(
        providerName: String,
        episodeDataUrl: String,
        links: List<ExtractorLink>,
        subs: List<SubtitleFile> = emptyList(),
    ) {
        val key = cacheKey(providerName, episodeDataUrl)
        val entry = PrefetchedEpisodeLinks(
            links = links,
            subs = subs,
            cachedAtMs = clockMs(),
        )
        synchronized(lock) {
            cache[key] = entry
        }
    }

    fun clear() {
        synchronized(lock) {
            cache.clear()
        }
        inFlightKeys.clear()
    }
}

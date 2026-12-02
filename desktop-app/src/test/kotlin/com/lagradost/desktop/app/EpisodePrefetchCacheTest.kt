package com.lagradost.desktop.app

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.desktop.app.state.EpisodePrefetchCache
import com.lagradost.desktop.runtime.SafePluginInvoker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EpisodePrefetchCacheTest {

    @Test
    fun `peek and consume return stored links once`() = runBlocking {
        val now = AtomicLong(1_000L)
        val cache = EpisodePrefetchCache(ttlMs = 60_000L, maxEntries = 8, clockMs = { now.get() })
        val link = newExtractorLink("StreamWish", "StreamWish", "https://cdn.example/ep1.m3u8", ExtractorLinkType.M3U8)
        val sub = newSubtitleFile("Spanish", "https://cdn.example/ep1.vtt")

        cache.putForTesting("AnimeProvider", "https://provider.example/ep1", listOf(link), listOf(sub))

        val peeked = cache.peek("AnimeProvider", "https://provider.example/ep1")
        assertNotNull(peeked)
        assertEquals(listOf(link), peeked.links)
        assertEquals(listOf(sub), peeked.subs)
        assertEquals(1_000L, peeked.cachedAtMs)

        val consumed = cache.consume("AnimeProvider", "https://provider.example/ep1")
        assertNotNull(consumed)
        assertEquals(listOf(link), consumed.links)

        assertNull(cache.peek("AnimeProvider", "https://provider.example/ep1"))
        assertNull(cache.consume("AnimeProvider", "https://provider.example/ep1"))
    }

    @Test
    fun `ttl expiration evicts stale entries cleanly`() = runBlocking {
        val now = AtomicLong(10_000L)
        val cache = EpisodePrefetchCache(ttlMs = 5_000L, maxEntries = 8, clockMs = { now.get() })
        val link1 = newExtractorLink("Vidhide", "Vidhide", "https://cdn.example/ep1.m3u8", ExtractorLinkType.M3U8)
        val link2 = newExtractorLink("Vidhide", "Vidhide", "https://cdn.example/ep2.m3u8", ExtractorLinkType.M3U8)

        cache.putForTesting("Prov", "https://prov.example/ep1", listOf(link1))
        cache.putForTesting("Prov", "https://prov.example/ep2", listOf(link2))

        // At boundary (elapsed == ttlMs), entry is still fresh
        now.set(15_000L)
        assertNotNull(cache.peek("Prov", "https://prov.example/ep1"))

        // Past TTL (elapsed > ttlMs), both peek and consume evict and return null
        now.set(15_001L)
        assertNull(cache.peek("Prov", "https://prov.example/ep1"))
        assertNull(cache.consume("Prov", "https://prov.example/ep2"))
    }

    @Test
    fun `lru eviction keeps at most maxEntries entries`() = runBlocking {
        val now = AtomicLong(1_000L)
        val cache = EpisodePrefetchCache(ttlMs = 60_000L, maxEntries = 2, clockMs = { now.get() })
        val link1 = newExtractorLink("Host", "Host", "https://cdn.example/1.m3u8", ExtractorLinkType.M3U8)
        val link2 = newExtractorLink("Host", "Host", "https://cdn.example/2.m3u8", ExtractorLinkType.M3U8)
        val link3 = newExtractorLink("Host", "Host", "https://cdn.example/3.m3u8", ExtractorLinkType.M3U8)

        cache.putForTesting("Prov", "ep1", listOf(link1))
        cache.putForTesting("Prov", "ep2", listOf(link2))

        // Touch ep1 so ep2 becomes least recently used
        assertNotNull(cache.peek("Prov", "ep1"))

        cache.putForTesting("Prov", "ep3", listOf(link3))

        assertNotNull(cache.peek("Prov", "ep1"))
        assertNull(cache.peek("Prov", "ep2"))
        assertNotNull(cache.peek("Prov", "ep3"))
    }

    @Test
    fun `prefetchIfNeeded deduplicates concurrent calls for same episode URL`() = runBlocking {
        val now = AtomicLong(5_000L)
        val cache = EpisodePrefetchCache(ttlMs = 60_000L, maxEntries = 8, clockMs = { now.get() })
        val invoker = SafePluginInvoker()
        val loadLinksCalls = AtomicInteger(0)
        val started = CompletableDeferred<Unit>()
        val allowFinish = CompletableDeferred<Unit>()

        val stubApi = object : MainAPI() {
            override var name = "StubProvider"
            override var mainUrl = "https://stub.example"

            override suspend fun loadLinks(
                data: String,
                isCasting: Boolean,
                subtitleCallback: (SubtitleFile) -> Unit,
                callback: (ExtractorLink) -> Unit,
            ): Boolean {
                loadLinksCalls.incrementAndGet()
                started.complete(Unit)
                allowFinish.await()
                subtitleCallback(newSubtitleFile("Spanish", "https://cdn.example/ep1.vtt"))
                callback(
                    newExtractorLink("FastMirror", "FastMirror", "https://cdn.example/ep1.m3u8", ExtractorLinkType.M3U8)
                )
                return true
            }
        }

        val parentJob = SupervisorJob()
        val scope = CoroutineScope(parentJob + Dispatchers.IO)
        try {
            val episodeUrl = "https://stub.example/ep1"
            cache.prefetchIfNeeded(scope, invoker, stubApi, episodeUrl)
            cache.prefetchIfNeeded(scope, invoker, stubApi, episodeUrl)

            withTimeout(5_000L) { started.await() }
            // A third call while extraction is still in flight must also be deduplicated
            cache.prefetchIfNeeded(scope, invoker, stubApi, episodeUrl)

            allowFinish.complete(Unit)
            withTimeout(5_000L) {
                parentJob.children.forEach { it.join() }
            }

            assertEquals(1, loadLinksCalls.get())
            val prefetched = cache.consume("StubProvider", episodeUrl)
            assertNotNull(prefetched)
            assertEquals(1, prefetched.links.size)
            assertEquals("https://cdn.example/ep1.m3u8", prefetched.links.first().url)
            assertEquals(1, prefetched.subs.size)
            assertEquals("https://cdn.example/ep1.vtt", prefetched.subs.first().url)
            assertEquals(5_000L, prefetched.cachedAtMs)
        } finally {
            parentJob.cancel()
        }
    }
}

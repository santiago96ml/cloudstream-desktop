package com.lagradost.desktop.runtime

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import java.util.Collections
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SafePluginInvokerStreamingTest {
    @Test
    fun `loadLinksStreaming emits unique links and subtitles immediately and thread-safely`() = runBlocking {
        val invoker = SafePluginInvoker()
        val firstLinkArrived = CompletableDeferred<Unit>()
        val allowFinish = CompletableDeferred<Unit>()

        val stubApi = object : MainAPI() {
            override var name = "StreamingStub"
            override var mainUrl = "https://example.org"

            override suspend fun loadLinks(
                data: String,
                isCasting: Boolean,
                subtitleCallback: (SubtitleFile) -> Unit,
                callback: (ExtractorLink) -> Unit,
            ): Boolean {
                // Emit first unique link and subtitle before extractor finishes
                callback(
                    newExtractorLink("SrcA", "Server A 1080p", "https://cdn.example/video-a.m3u8", ExtractorLinkType.M3U8)
                )
                subtitleCallback(newSubtitleFile("es", "https://cdn.example/subs-es.vtt"))

                // Suspend until test confirms streaming callback already fired
                allowFinish.await()

                // Emit duplicates and new links concurrently across IO threads
                coroutineScope {
                    (1..8).map { idx ->
                        async(Dispatchers.IO) {
                            callback(
                                newExtractorLink(
                                    "SrcA",
                                    "Dup $idx",
                                    "https://cdn.example/video-a.m3u8",
                                    ExtractorLinkType.M3U8,
                                )
                            )
                            callback(
                                newExtractorLink(
                                    "SrcB",
                                    "Server B ${idx % 3}",
                                    "https://cdn.example/video-b-${idx % 3}.mp4",
                                    ExtractorLinkType.VIDEO,
                                )
                            )
                            subtitleCallback(newSubtitleFile("es", "https://cdn.example/subs-es.vtt"))
                            subtitleCallback(newSubtitleFile("en", "https://cdn.example/subs-en-${idx % 2}.vtt"))
                        }
                    }.awaitAll()
                }
                delay(20L)
                return true
            }
        }

        val streamedLinks = Collections.synchronizedList(mutableListOf<ExtractorLink>())
        val streamedSubs = Collections.synchronizedList(mutableListOf<SubtitleFile>())

        val result = coroutineScope {
            val job = async(Dispatchers.Default) {
                invoker.loadLinksStreaming(
                    api = stubApi,
                    data = "ep-1",
                    isCasting = false,
                    onLinkFound = { link ->
                        streamedLinks.add(link)
                        firstLinkArrived.complete(Unit)
                    },
                    onSubtitleFound = { sub ->
                        streamedSubs.add(sub)
                    },
                )
            }

            // Confirm callback fired BEFORE loadLinks finished
            withTimeout(3_000L) {
                firstLinkArrived.await()
            }
            assertEquals("https://cdn.example/video-a.m3u8", streamedLinks.first().url)
            allowFinish.complete(Unit)
            job.await()
        }

        assertTrue(result is PluginCallResult.Success)
        val (collectedLinks, collectedSubs) = result.data

        assertEquals(4, collectedLinks.size)
        assertEquals(4, streamedLinks.size)
        assertEquals(
            setOf(
                "https://cdn.example/video-a.m3u8",
                "https://cdn.example/video-b-0.mp4",
                "https://cdn.example/video-b-1.mp4",
                "https://cdn.example/video-b-2.mp4",
            ),
            collectedLinks.map { it.url }.toSet(),
        )

        assertEquals(3, collectedSubs.size)
        assertEquals(3, streamedSubs.size)
        assertEquals(
            setOf(
                "https://cdn.example/subs-es.vtt",
                "https://cdn.example/subs-en-0.vtt",
                "https://cdn.example/subs-en-1.vtt",
            ),
            collectedSubs.map { it.url }.toSet(),
        )
    }

    @Test
    fun `invoke catches TimeoutCancellationException as Failure instead of propagating CancellationException`() = runBlocking {
        val invoker = SafePluginInvoker()
        val res = invoker.invoke("SlowProv", "search", customTimeoutMs = 60L) {
            delay(500L)
            "never"
        }
        assertTrue(res is PluginCallResult.Failure, "Expected Failure, got $res")
        assertFalse(invoker.breaker.isOpen("SlowProv"))
        assertEquals(1, invoker.breaker.stateOf("SlowProv")?.consecutiveFailures)
    }

    @Test
    fun `loadLinks returns collected links cleanly when timeout occurs after partial extraction`() = runBlocking {
        val invoker = SafePluginInvoker(timeoutMs = 120L)
        val stubApi = object : MainAPI() {
            override var name = "PartialTimeoutStub"
            override var mainUrl = "https://partial.example"

            override suspend fun loadLinks(
                data: String,
                isCasting: Boolean,
                subtitleCallback: (SubtitleFile) -> Unit,
                callback: (ExtractorLink) -> Unit,
            ): Boolean {
                callback(
                    newExtractorLink("Fast", "Fast", "https://cdn.example/fast.m3u8", ExtractorLinkType.M3U8)
                )
                delay(1_000L)
                return true
            }
        }

        val res = invoker.loadLinks(stubApi, "ep-partial")
        assertTrue(res is PluginCallResult.Success, "Expected partial Success when at least one link arrived, got $res")
        assertEquals(listOf("https://cdn.example/fast.m3u8"), res.data.first.map { it.url })
    }
}

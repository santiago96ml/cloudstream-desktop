package com.lagradost.desktop.app

import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.ScreenRoute
import com.lagradost.desktop.app.state.canonicalizeEpisodes
import com.lagradost.desktop.app.state.computeRewindResumeMs
import com.lagradost.desktop.app.state.matchEpisodeIndex
import com.lagradost.desktop.app.state.sortExtractedLinks
import com.lagradost.desktop.storage.DatabaseManager
import com.lagradost.desktop.storage.DesktopPaths
import com.lagradost.desktop.storage.WatchHistoryRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase2AppStateTest {
    @Test
    fun `sortExtractedLinks deduplicates by URL and prioritizes preferredSourceName then quality`() {
        val links = runBlocking {
            listOf(
                newExtractorLink("StreamWish", "StreamWish", "https://cdn.example/sw-1080.m3u8", ExtractorLinkType.M3U8).apply { quality = 1080 },
                newExtractorLink("Vidhide", "Vidhide", "https://cdn.example/vh-720.m3u8", ExtractorLinkType.M3U8).apply { quality = 720 },
                newExtractorLink("Vidhide", "Vidhide", "https://cdn.example/vh-720.m3u8", ExtractorLinkType.M3U8).apply { quality = 1080 }, // duplicate URL
                newExtractorLink("Filemoon", "Filemoon", "https://cdn.example/fm-480.mp4", ExtractorLinkType.VIDEO).apply { quality = 480 },
            )
        }

        val sorted = sortExtractedLinks(links, preferredSourceName = "vidhide")
        assertEquals(3, sorted.size)
        assertEquals("Vidhide", sorted[0].name)
        assertEquals("StreamWish", sorted[1].name)
        assertEquals("Filemoon", sorted[2].name)

        val sortedNoPref = sortExtractedLinks(links, preferredSourceName = null)
        assertEquals(listOf("StreamWish", "Vidhide", "Filemoon"), sortedNoPref.map { it.name })
    }

    @Test
    fun `computeRewindResumeMs applies 10 second rewind buffer clamped at zero`() {
        assertEquals(0L, computeRewindResumeMs(0L))
        assertEquals(0L, computeRewindResumeMs(9_999L))
        assertEquals(0L, computeRewindResumeMs(10_000L))
        assertEquals(50_000L, computeRewindResumeMs(60_000L))
    }

    @Test
    fun `saveWatchProgress saves per-show watch history and episode progress even when duration is zero`(@TempDir tmp: File) = runBlocking(Dispatchers.Main) {
        DesktopPaths.overrideRootForTesting(tmp)
        val db = DatabaseManager(File(tmp, "phase2.db"))
        val state = DesktopAppState(qaMode = true, db = db)
        try {
            // Offline must be skipped
            state.saveWatchProgress(
                providerName = "Offline",
                title = "Local File",
                showUrl = "C:/video.mp4",
                posterUrl = null,
                episodeLabel = null,
                episodeNumber = null,
                season = null,
                positionMs = 15_000L,
                durationMs = 120_000L,
            )
            assertTrue(state.watchHistory.isEmpty())

            // Zero-duration stream that started playing must still save
            state.saveWatchProgress(
                providerName = "SoloLatino",
                title = "Andor",
                showUrl = "https://sololatino.example/andor",
                posterUrl = null,
                episodeLabel = "Episodio 3",
                episodeNumber = 3,
                season = 1,
                positionMs = 42_000L,
                durationMs = 0L,
                episodeDataUrl = "https://sololatino.example/andor/ep3",
                episodeIndex = 2,
                sourceName = "Vidhide",
            )
            assertEquals(1, state.watchHistory.size)
            val saved = state.watchHistory.first()
            assertEquals("SoloLatino::https://sololatino.example/andor", saved.id)
            assertEquals(42_000L, saved.positionMs)
            assertEquals(0L, saved.durationMs)
            assertEquals("Vidhide", saved.sourceName)
            assertEquals("https://sololatino.example/andor/ep3", saved.episodeDataUrl)

            // Same show updating to Ep 4 keeps ONE stable Continue Watching row while episode_progress stores both
            state.saveWatchProgress(
                providerName = "SoloLatino",
                title = "Andor",
                showUrl = "https://sololatino.example/andor",
                posterUrl = null,
                episodeLabel = "Episodio 4",
                episodeNumber = 4,
                season = 1,
                positionMs = 120_000L,
                durationMs = 2_400_000L,
                episodeDataUrl = "https://sololatino.example/andor/ep4",
                episodeIndex = 3,
                sourceName = "StreamWish",
            )
            assertEquals(1, state.watchHistory.size)
            assertEquals(4, state.watchHistory.first().episodeNumber)
            val epMap = db.getEpisodeProgressForShow("SoloLatino::https://sololatino.example/andor")
            assertEquals(2, epMap.size)
            assertEquals(42_000L, epMap["https://sololatino.example/andor/ep3"]?.positionMs)
            assertEquals(120_000L, epMap["https://sololatino.example/andor/ep4"]?.positionMs)
        } finally {
            state.shutdown()
            DesktopPaths.overrideRootForTesting(null)
        }
    }

    @Test
    fun `startStreamingPlayback skipLinkLoaderAndPlay continues streaming remaining mirrors into linksFlow`(@TempDir tmp: File) = runBlocking {
        DesktopPaths.overrideRootForTesting(tmp)
        val db = DatabaseManager(File(tmp, "stream.db"))
        val state = DesktopAppState(db = db)
        val firstArrived = CompletableDeferred<Unit>()
        val allowSecond = CompletableDeferred<Unit>()

        val stubApi = object : MainAPI() {
            override var name = "StubAnime"
            override var mainUrl = "https://stub.example"

            override suspend fun loadLinks(
                data: String,
                isCasting: Boolean,
                subtitleCallback: (SubtitleFile) -> Unit,
                callback: (ExtractorLink) -> Unit,
            ): Boolean {
                callback(
                    newExtractorLink("FastMirror", "FastMirror", "https://cdn.example/fast.m3u8", ExtractorLinkType.M3U8).apply {
                        quality = 720
                    }
                )
                firstArrived.complete(Unit)
                allowSecond.await()
                callback(
                    newExtractorLink("SlowHD", "SlowHD", "https://cdn.example/slow-1080.m3u8", ExtractorLinkType.M3U8).apply {
                        quality = 1080
                    }
                )
                return true
            }
        }

        try {
            val ep = stubApi.newEpisode(
                url = "https://stub.example/ep/1",
                initializer = {
                    name = "Ep 1"
                    episode = 1
                    season = 1
                },
                fix = false,
            )

            withContext(Dispatchers.Main) {
                state.startStreamingPlayback(
                    api = stubApi,
                    title = "Solo Leveling",
                    showUrl = "https://stub.example/solo",
                    posterUrl = null,
                    episode = ep,
                    episodes = listOf(ep),
                    startPositionMs = 0L,
                )
            }

            withTimeout(3_000L) { firstArrived.await() }
            // Wait briefly for Main dispatch to update session.links
            withTimeout(2_000L) {
                while (state.activeLinkLoader?.links?.isEmpty() != false) {
                    delay(20L)
                }
            }

            val loader = state.activeLinkLoader
            assertNotNull(loader)
            assertEquals(1, loader.links.size)

            withContext(Dispatchers.Main) {
                state.skipLinkLoaderAndPlay()
            }

            assertNull(state.activeLinkLoader)
            val playerRoute = state.currentRoute as? ScreenRoute.Player
            assertNotNull(playerRoute)
            assertEquals(1, playerRoute.linksFlow.value.size)
            assertTrue(playerRoute.isExtractingFlow.value)

            // Allow background extraction to emit second mirror
            allowSecond.complete(Unit)
            withTimeout(3_000L) {
                while (playerRoute.isExtractingFlow.value) {
                    delay(20L)
                }
            }

            assertEquals(2, playerRoute.linksFlow.value.size)
            assertEquals("SlowHD", playerRoute.linksFlow.value[0].name)
            assertEquals("FastMirror", playerRoute.linksFlow.value[1].name)
        } finally {
            state.shutdown()
            DesktopPaths.overrideRootForTesting(null)
        }
    }

    @Test
    fun `resumeFromWatchHistory loads canonical episodes applies 10s rewind and prefers saved source`(@TempDir tmp: File) = runBlocking {
        DesktopPaths.overrideRootForTesting(tmp)
        val db = DatabaseManager(File(tmp, "resume.db"))
        val state = DesktopAppState(db = db)

        val stubApi = object : MainAPI() {
            override var name = "CuevanaTest"
            override var mainUrl = "https://cuevana.test"
            override val supportedTypes = setOf(TvType.TvSeries)

            override suspend fun load(url: String): LoadResponse {
                val ep2 = newEpisode(
                    url = "https://cuevana.test/ep2",
                    initializer = {
                        name = "Capítulo 2"
                        episode = 2
                        season = 1
                    },
                    fix = false,
                )
                val ep1 = newEpisode(
                    url = "https://cuevana.test/ep1",
                    initializer = {
                        name = "Capítulo 1"
                        episode = 1
                        season = 1
                    },
                    fix = false,
                )
                return newTvSeriesLoadResponse("Andor", url, TvType.TvSeries, listOf(ep2, ep1))
            }

            override suspend fun loadLinks(
                data: String,
                isCasting: Boolean,
                subtitleCallback: (SubtitleFile) -> Unit,
                callback: (ExtractorLink) -> Unit,
            ): Boolean {
                callback(
                    newExtractorLink("OtherHost", "OtherHost", "https://cdn.test/other.m3u8", ExtractorLinkType.M3U8).apply {
                        quality = 1080
                    }
                )
                callback(
                    newExtractorLink("SavedHost", "SavedHost", "https://cdn.test/saved.m3u8", ExtractorLinkType.M3U8).apply {
                        quality = 720
                    }
                )
                return true
            }
        }

        try {
            state.registeredProviders = listOf(stubApi)
            val record = WatchHistoryRecord(
                id = "CuevanaTest::https://cuevana.test/andor",
                providerName = "CuevanaTest",
                title = "Andor",
                url = "https://cuevana.test/andor",
                episodeName = "Capítulo 2",
                episodeNumber = 2,
                season = 1,
                positionMs = 95_000L,
                durationMs = 2_400_000L,
                episodeDataUrl = "https://cuevana.test/ep2",
                episodeIndex = 1,
                sourceName = "SavedHost",
            )

            withContext(Dispatchers.Main) {
                state.resumeFromWatchHistory(record)
            }

            withTimeout(5_000L) {
                while (state.currentRoute !is ScreenRoute.Player) {
                    delay(25L)
                }
            }

            val player = state.currentRoute as ScreenRoute.Player
            assertEquals(85_000L, player.startPositionMs) // 95s - 10s
            assertEquals(1, player.currentEpisodeIndex) // canonical [ep1, ep2] -> ep2 at index 1
            assertEquals("https://cuevana.test/ep2", player.episodeDataUrl)
            assertEquals("SavedHost", player.preferredSourceName)
            assertEquals("SavedHost", player.linksFlow.value.first().name)
        } finally {
            state.shutdown()
            DesktopPaths.overrideRootForTesting(null)
        }
    }

    @Test
    fun `canonicalizeEpisodes and matchEpisodeIndex locate episodes deterministically`() {
        val api = object : MainAPI() {
            override var name = "CanonStub"
            override var mainUrl = "https://canon.test"
        }
        val s1e2 = api.newEpisode("https://canon.test/s1e2", initializer = { season = 1; episode = 2 }, fix = false)
        val s1e1 = api.newEpisode("https://canon.test/s1e1", initializer = { season = 1; episode = 1 }, fix = false)
        val s2e1 = api.newEpisode("https://canon.test/s2e1", initializer = { season = 2; episode = 1 }, fix = false)

        val canonical = canonicalizeEpisodes(listOf(s2e1, s1e2, s1e1))
        assertEquals(listOf(s1e1.data, s1e2.data, s2e1.data), canonical.map { it.data })

        @Suppress("UNCHECKED_CAST")
        val withNullSlot = java.util.Arrays.asList<Episode?>(s2e1, null, s1e1) as List<Episode>
        val filteredCanonical = canonicalizeEpisodes(withNullSlot)
        assertEquals(listOf(s1e1.data, s2e1.data), filteredCanonical.map { it.data })

        assertEquals(
            1,
            matchEpisodeIndex(
                canonical,
                WatchHistoryRecord(
                    id = "1",
                    providerName = "CanonStub",
                    title = "Show",
                    url = "https://canon.test/show",
                    episodeDataUrl = "https://canon.test/s1e2",
                ),
            ),
        )
        assertEquals(
            2,
            matchEpisodeIndex(
                canonical,
                WatchHistoryRecord(
                    id = "2",
                    providerName = "CanonStub",
                    title = "Show",
                    url = "https://canon.test/show",
                    season = 2,
                    episodeNumber = 1,
                ),
            ),
        )
    }
}

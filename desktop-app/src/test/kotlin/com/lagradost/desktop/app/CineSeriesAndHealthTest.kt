package com.lagradost.desktop.app

import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.desktop.app.catalog.CINEMETA_GENRE_OPTIONS
import com.lagradost.desktop.app.catalog.CinemetaCatalogFilter
import com.lagradost.desktop.app.catalog.CinemetaMediaType
import com.lagradost.desktop.app.catalog.CinemetaSort
import com.lagradost.desktop.app.catalog.LibraryEpisodeChecker
import com.lagradost.desktop.app.catalog.buildCinemetaUrl
import com.lagradost.desktop.app.catalog.computeNewEpisodeAlert
import com.lagradost.desktop.app.catalog.parseCinemetaResponse
import com.lagradost.desktop.runtime.PluginCallResult
import com.lagradost.desktop.runtime.PluginCircuitBreaker
import com.lagradost.desktop.runtime.ProviderHealthStats
import com.lagradost.desktop.runtime.SafePluginInvoker
import com.lagradost.desktop.storage.BookmarkRecord
import com.lagradost.desktop.storage.EpisodeProgressRecord
import com.lagradost.desktop.storage.WatchHistoryRecord
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CineSeriesAndHealthTest {

    @Test
    fun `buildCinemetaUrl constructs default, genre, search and skip URLs accurately`() {
        val defaultUrl = buildCinemetaUrl(CinemetaCatalogFilter(), skip = 0)
        assertEquals("https://v3-cinemeta.strem.io/catalog/movie/top.json", defaultUrl)

        val genreUrl = buildCinemetaUrl(
            CinemetaCatalogFilter(
                mediaType = CinemetaMediaType.SERIES,
                sort = CinemetaSort.IMDB_RATING,
                genre = "Sci-Fi",
            ),
            skip = 0,
        )
        assertEquals("https://v3-cinemeta.strem.io/catalog/series/imdbRating/genre=Sci-Fi.json", genreUrl)

        val searchUrl = buildCinemetaUrl(
            CinemetaCatalogFilter(
                mediaType = CinemetaMediaType.MOVIE,
                sort = CinemetaSort.TOP,
                genre = "Action",
                search = "the matrix",
            ),
            skip = 25,
        )
        assertEquals("https://v3-cinemeta.strem.io/catalog/movie/top/search=the%20matrix&skip=25.json", searchUrl)

        val skipOnlyUrl = buildCinemetaUrl(CinemetaCatalogFilter(), skip = 50)
        assertEquals("https://v3-cinemeta.strem.io/catalog/movie/top/skip=50.json", skipOnlyUrl)

        assertTrue(CINEMETA_GENRE_OPTIONS.any { it.value == "Action" && it.label == "Acción" })
    }

    @Test
    fun `parseCinemetaResponse parses metas items and pagination`() {
        val sampleJson = """
            {
              "metas": [
                {
                  "id": "tt0133093",
                  "type": "movie",
                  "name": "The Matrix",
                  "releaseInfo": "1999",
                  "imdbRating": "8.7",
                  "poster": "https://images.metahub.space/poster/small/tt0133093/img",
                  "genres": ["Action", "Sci-Fi"],
                  "description": "A computer hacker learns about the true nature of reality."
                },
                {
                  "id": "tt0903747",
                  "type": "series",
                  "name": "Breaking Bad",
                  "releaseInfo": "2008-2013",
                  "imdbRating": "9.5",
                  "poster": "https://images.metahub.space/poster/small/tt0903747/img",
                  "genres": ["Crime", "Drama"],
                  "description": "A chemistry teacher diagnosed with inoperable lung cancer."
                }
              ]
            }
        """.trimIndent()

        val page = parseCinemetaResponse(sampleJson, skip = 0)
        assertEquals(0, page.skip)
        assertFalse(page.hasNextPage)
        assertEquals(2, page.items.size)

        val movie = page.items[0]
        assertEquals("tt0133093", movie.id)
        assertEquals("The Matrix", movie.name)
        assertEquals("Película", movie.typeBadgeLabel)
        assertEquals(8.7, movie.scoreOutOf10)
        assertEquals(listOf("Action", "Sci-Fi"), movie.genres)

        val series = page.items[1]
        assertEquals("Serie", series.typeBadgeLabel)
        assertEquals(9.5, series.scoreOutOf10)

        val manyMetas = (1..25).joinToString(",") { idx ->
            """{"id":"tt000$idx","type":"movie","name":"Movie $idx"}"""
        }
        val fullPage = parseCinemetaResponse("""{"metas":[$manyMetas]}""", skip = 25)
        assertEquals(25, fullPage.skip)
        assertTrue(fullPage.hasNextPage)
        assertEquals(25, fullPage.items.size)
    }

    @Test
    fun `SafePluginInvoker healthSnapshot tracks OK, Lento, failure, Caido and resetHealth`() = runBlocking {
        val breaker = PluginCircuitBreaker(failureThreshold = 2, cooldownMs = 60_000L)
        val invoker = SafePluginInvoker(breaker = breaker)

        // 1. Successful fast call -> OK
        val okRes = invoker.invoke("FastProvider", "search") { "ok" }
        assertTrue(okRes is PluginCallResult.Success)
        val fastStats = invoker.healthSnapshot()["FastProvider"]
        assertNotNull(fastStats)
        assertEquals(1, fastStats.successCount)
        assertEquals(0, fastStats.failureCount)
        assertNull(fastStats.lastError)
        assertFalse(fastStats.circuitOpen)
        assertEquals("OK", fastStats.statusLabel)

        // 2. Lento threshold check
        val slowStats = ProviderHealthStats(
            providerName = "SlowProvider",
            successCount = 3,
            failureCount = 0,
            lastLatencyMs = 5_000L,
            avgLatencyMs = 4_600L,
        )
        assertEquals("Lento", slowStats.statusLabel)

        // 3. Failures opening circuit -> Caído
        val fail1 = invoker.invoke("FlakyProvider", "load") { error("HTTP 503") }
        assertTrue(fail1 is PluginCallResult.Failure)
        assertFalse(fail1.circuitOpen)

        val midStats = invoker.healthSnapshot()["FlakyProvider"]
        assertNotNull(midStats)
        assertEquals(1, midStats.failureCount)
        assertEquals("HTTP 503", midStats.lastError)
        assertEquals("Caído", midStats.statusLabel)

        val fail2 = invoker.invoke("FlakyProvider", "load") { error("Connection reset") }
        assertTrue(fail2 is PluginCallResult.Failure)
        assertTrue(fail2.circuitOpen)

        val openStats = invoker.healthSnapshot()["FlakyProvider"]
        assertNotNull(openStats)
        assertEquals(2, openStats.failureCount)
        assertEquals("Connection reset", openStats.lastError)
        assertTrue(openStats.circuitOpen)
        assertEquals("Caído", openStats.statusLabel)

        // 4. Reset health clears stats and circuit breaker
        invoker.resetHealth("FlakyProvider")
        assertFalse("FlakyProvider" in invoker.healthSnapshot())
        assertFalse(breaker.isOpen("FlakyProvider"))
    }

    @Test
    fun `computeNewEpisodeAlert and LibraryEpisodeChecker detect new episodes accurately`() = runBlocking {
        // Nothing watched yet -> null
        assertNull(computeNewEpisodeAlert("url-1", listOf(1, 2, 3), "Ep 3", watchedMaxEpisode = 0))
        // Caught up -> null
        assertNull(computeNewEpisodeAlert("url-1", listOf(1, 2, 3), "Ep 3", watchedMaxEpisode = 3))
        // Empty episodes -> null
        assertNull(computeNewEpisodeAlert("url-1", emptyList(), null, watchedMaxEpisode = 2))

        // New episodes available
        val alert = computeNewEpisodeAlert("url-1", listOf(1, 2, 3, 4, 5), "Finale", watchedMaxEpisode = 3)
        assertNotNull(alert)
        assertEquals("url-1", alert.bookmarkUrl)
        assertEquals(5, alert.latestEpisodeNumber)
        assertEquals(3, alert.watchedEpisodeNumber)
        assertEquals(2, alert.newEpisodesCount)
        assertEquals("Finale", alert.latestEpisodeName)

        // End-to-end checkWatchingBookmarks with TvSeriesLoadResponse and AnimeLoadResponse
        val stubProvider = object : MainAPI() {
            override var name = "TestSeriesProv"
            override var mainUrl = "https://test.example"

            override suspend fun load(url: String): LoadResponse? {
                return when (url) {
                    "https://test.example/series-a" -> newTvSeriesLoadResponse(
                        name = "Series A",
                        url = url,
                        type = TvType.TvSeries,
                        episodes = listOf(
                            newEpisode("ep1") { episode = 1; name = "Pilot" },
                            newEpisode("ep5") { episode = 5; name = "New Ep 5" },
                        ),
                    )
                    "https://test.example/anime-b" -> newAnimeLoadResponse(
                        name = "Anime B",
                        url = url,
                        type = TvType.Anime,
                    ) {
                        episodes[DubStatus.Subbed] = listOf(
                            newEpisode("a10") { episode = 10; name = "Sub 10" },
                            newEpisode("a12") { episode = 12; name = "Sub 12" },
                        )
                    }
                    else -> null
                }
            }
        }

        val bookmarks = listOf(
            BookmarkRecord(url = "https://test.example/series-a", providerName = "TestSeriesProv", title = "Series A", watchStatus = "WATCHING"),
            BookmarkRecord(url = "https://test.example/anime-b", providerName = "TestSeriesProv", title = "Anime B", watchStatus = "WATCHING"),
            BookmarkRecord(url = "https://test.example/completed-c", providerName = "TestSeriesProv", title = "Done C", watchStatus = "COMPLETED"),
        )
        val history = listOf(
            WatchHistoryRecord(id = "h1", providerName = "TestSeriesProv", title = "Series A", url = "https://test.example/series-a", episodeNumber = 3),
        )
        val progressLoader: (String) -> Map<String, EpisodeProgressRecord> = { key ->
            if (key == "TestSeriesProv::https://test.example/anime-b") {
                mapOf(
                    "a10" to EpisodeProgressRecord(showKey = key, episodeDataUrl = "a10", episodeNumber = 10),
                )
            } else {
                emptyMap()
            }
        }

        val alerts = LibraryEpisodeChecker.checkWatchingBookmarks(
            bookmarks = bookmarks,
            watchHistory = history,
            episodeProgressLoader = progressLoader,
            providers = listOf(stubProvider),
            invoker = SafePluginInvoker(),
        )

        assertEquals(2, alerts.size)
        val seriesAlert = alerts["https://test.example/series-a"]
        assertNotNull(seriesAlert)
        assertEquals(5, seriesAlert.latestEpisodeNumber)
        assertEquals(3, seriesAlert.watchedEpisodeNumber)
        assertEquals(2, seriesAlert.newEpisodesCount)
        assertEquals("New Ep 5", seriesAlert.latestEpisodeName)

        val animeAlert = alerts["https://test.example/anime-b"]
        assertNotNull(animeAlert)
        assertEquals(12, animeAlert.latestEpisodeNumber)
        assertEquals(10, animeAlert.watchedEpisodeNumber)
        assertEquals(2, animeAlert.newEpisodesCount)
        assertEquals("Sub 12", animeAlert.latestEpisodeName)
    }
}

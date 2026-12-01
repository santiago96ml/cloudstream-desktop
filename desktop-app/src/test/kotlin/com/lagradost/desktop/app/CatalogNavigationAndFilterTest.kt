package com.lagradost.desktop.app

import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newAnimeSearchResponse
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.desktop.app.state.CatalogAudioFilter
import com.lagradost.desktop.app.state.CatalogCategoryFilter
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.GENERAL_CATALOG_PROVIDER
import com.lagradost.desktop.app.state.GeneralCatalogSection
import com.lagradost.desktop.app.state.interleaveCatalogItems
import com.lagradost.desktop.app.state.itemMatchesAudioFilter
import com.lagradost.desktop.app.state.itemMatchesCategory
import com.lagradost.desktop.app.state.mergeHomePageResponses
import com.lagradost.desktop.app.state.pickBestSectionForProvider
import com.lagradost.desktop.app.state.providerMatchesCategory
import com.lagradost.desktop.storage.DatabaseManager
import com.lagradost.desktop.storage.DesktopPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.EnumSet
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CatalogNavigationAndFilterTest {

    @Test
    fun `itemMatchesAudioFilter separates dubbed Spanish and subbed anime accurately`() {
        val animeProv = object : MainAPI() {
            override var name = "AnimeJL"
            override var mainUrl = "https://animejl.test"
            override var lang = "mx"
            override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie)
        }
        val movieProv = object : MainAPI() {
            override var name = "Cuevana"
            override var mainUrl = "https://cuevana.test"
            override var lang = "es"
            override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)
        }

        val dubByStatus = animeProv.newAnimeSearchResponse("Dandadan", "/dandadan", fix = false) {
            dubStatus = EnumSet.of(DubStatus.Dubbed)
        }
        val subByStatus = animeProv.newAnimeSearchResponse("Frieren", "/frieren", fix = false) {
            dubStatus = EnumSet.of(DubStatus.Subbed)
        }
        val bothStatuses = animeProv.newAnimeSearchResponse("Solo Leveling", "/solo", fix = false) {
            dubStatus = EnumSet.of(DubStatus.Dubbed, DubStatus.Subbed)
        }
        val latinoByTitle = animeProv.newAnimeSearchResponse("Naruto Latino", "/naruto", fix = false)
        val castellanoByTitle = animeProv.newAnimeSearchResponse("One Piece Castellano", "/op", fix = false)
        val subByTitle = animeProv.newAnimeSearchResponse("Frieren Sub Español", "/frieren-sub", fix = false)
        val latinoByUrl = animeProv.newAnimeSearchResponse("Jujutsu Kaisen", "/jujutsu-latino", fix = false)
        val plainAnime = animeProv.newAnimeSearchResponse("Bleach", "/bleach", fix = false)
        val plainMovie = movieProv.newMovieSearchResponse("Inception", "/inception", fix = false)

        // SPANISH_DUB assertions
        assertTrue(itemMatchesAudioFilter(dubByStatus, "Animes", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertFalse(itemMatchesAudioFilter(subByStatus, "Animes", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertTrue(itemMatchesAudioFilter(bothStatuses, "Animes", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertTrue(itemMatchesAudioFilter(latinoByTitle, "Animes", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertTrue(itemMatchesAudioFilter(castellanoByTitle, "Animes", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertFalse(itemMatchesAudioFilter(subByTitle, "Animes", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertTrue(itemMatchesAudioFilter(latinoByUrl, "Animes", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertTrue(itemMatchesAudioFilter(plainAnime, "Latino", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertFalse(itemMatchesAudioFilter(plainAnime, "Animes", animeProv, CatalogAudioFilter.SPANISH_DUB))
        assertTrue(itemMatchesAudioFilter(plainMovie, "Estrenos", movieProv, CatalogAudioFilter.SPANISH_DUB))

        // SUBBED assertions
        assertFalse(itemMatchesAudioFilter(dubByStatus, "Animes", animeProv, CatalogAudioFilter.SUBBED))
        assertTrue(itemMatchesAudioFilter(subByStatus, "Animes", animeProv, CatalogAudioFilter.SUBBED))
        assertTrue(itemMatchesAudioFilter(bothStatuses, "Animes", animeProv, CatalogAudioFilter.SUBBED))
        assertTrue(itemMatchesAudioFilter(subByTitle, "Animes", animeProv, CatalogAudioFilter.SUBBED))
        assertFalse(itemMatchesAudioFilter(latinoByTitle, "Animes", animeProv, CatalogAudioFilter.SUBBED))
        assertTrue(itemMatchesAudioFilter(plainAnime, "Animes", animeProv, CatalogAudioFilter.SUBBED))
    }

    @Test
    fun `providerMatchesCategory and itemMatchesCategory route anime movies and series`() {
        val animeApi = object : MainAPI() {
            override var name = "JKAnime"
            override var mainUrl = "https://jkanime.test"
            override val hasMainPage = true
            override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
        }
        val movieApi = object : MainAPI() {
            override var name = "CineHD"
            override var mainUrl = "https://cinehd.test"
            override val hasMainPage = true
            override val supportedTypes = setOf(TvType.Movie)
        }
        val noHomeApi = object : MainAPI() {
            override var name = "SearchOnly"
            override var mainUrl = "https://search.test"
            override val hasMainPage = false
            override val supportedTypes = setOf(TvType.Anime)
        }
        val liveTvApi = object : MainAPI() {
            override var name = "AngulismoTV"
            override var mainUrl = "https://angulismo.test"
            override val hasMainPage = true
            override val supportedTypes = setOf(TvType.Live)
        }

        assertTrue(providerMatchesCategory(animeApi, CatalogCategoryFilter.ANIME))
        assertTrue(providerMatchesCategory(animeApi, CatalogCategoryFilter.MOVIES))
        assertFalse(providerMatchesCategory(animeApi, CatalogCategoryFilter.SERIES))
        assertTrue(providerMatchesCategory(movieApi, CatalogCategoryFilter.MOVIES))
        assertFalse(providerMatchesCategory(movieApi, CatalogCategoryFilter.ANIME))
        assertFalse(providerMatchesCategory(noHomeApi, CatalogCategoryFilter.ALL))
        assertFalse(providerMatchesCategory(liveTvApi, CatalogCategoryFilter.ALL))

        val animeItem = animeApi.newAnimeSearchResponse("Naruto", "/naruto", fix = false)
        val movieItem = movieApi.newMovieSearchResponse("Matrix", "/matrix", fix = false)
        val seriesItem = movieApi.newTvSeriesSearchResponse("Dark", "/dark", fix = false)
        val untypedMovie = movieApi.newMovieSearchResponse("Unknown", "/u", type = TvType.Movie, fix = false).apply { type = null }

        assertTrue(itemMatchesCategory(animeItem, "Catálogo", animeApi, CatalogCategoryFilter.ANIME))
        assertFalse(itemMatchesCategory(animeItem, "Catálogo", animeApi, CatalogCategoryFilter.SERIES))
        assertTrue(itemMatchesCategory(movieItem, "Catálogo", movieApi, CatalogCategoryFilter.MOVIES))
        assertTrue(itemMatchesCategory(seriesItem, "Catálogo", movieApi, CatalogCategoryFilter.SERIES))
        assertTrue(itemMatchesCategory(untypedMovie, "Películas recientes", movieApi, CatalogCategoryFilter.MOVIES))
        assertFalse(itemMatchesCategory(untypedMovie, "Películas recientes", movieApi, CatalogCategoryFilter.SERIES))
    }

    @Test
    fun `pickBestSectionForProvider chooses matching section for AnimeJL style mainPage`() {
        val animeJlLike = object : MainAPI() {
            override var name = "AnimeJL"
            override var mainUrl = "https://animejl.test"
            override val mainPage = mainPageOf(
                "animes?genre[]=46&order=updated" to "Latino",
                "animes?" to "Animes",
                "animes?tipo[]=7&order=updated" to "Donghuas",
                "animes?tipo[]=3&order=updated" to "Peliculas",
            )
        }

        assertEquals(
            "Latino",
            pickBestSectionForProvider(animeJlLike, CatalogCategoryFilter.ANIME, CatalogAudioFilter.SPANISH_DUB)?.name,
        )
        assertEquals(
            "Peliculas",
            pickBestSectionForProvider(animeJlLike, CatalogCategoryFilter.MOVIES, CatalogAudioFilter.ALL)?.name,
        )
        assertEquals(
            "Animes",
            pickBestSectionForProvider(animeJlLike, CatalogCategoryFilter.ANIME, CatalogAudioFilter.SUBBED)?.name,
        )
    }

    @Test
    fun `mergeHomePageResponses and interleaveCatalogItems deduplicate and interleave across providers`() {
        val p1 = object : MainAPI() { override var name = "Prov1"; override var mainUrl = "https://p1.test" }
        val p2 = object : MainAPI() { override var name = "Prov2"; override var mainUrl = "https://p2.test" }

        val s1 = GeneralCatalogSection(
            providerName = "Prov1",
            sectionName = "Animes",
            items = listOf(
                p1.newAnimeSearchResponse("A1", "/a1", fix = false),
                p1.newAnimeSearchResponse("A2", "/a2", fix = false),
            ),
        )
        val s2 = GeneralCatalogSection(
            providerName = "Prov2",
            sectionName = "Animes",
            items = listOf(
                p2.newAnimeSearchResponse("B1", "/b1", fix = false),
                p2.newAnimeSearchResponse("A1", "/a1-dup", fix = false),
                p2.newAnimeSearchResponse("B2", "/b2", fix = false),
            ),
        )
        val interleaved = interleaveCatalogItems(listOf(s1, s2))
        assertEquals(listOf("A1", "B1", "A2", "B2"), interleaved.map { it.name })

        val page1 = newHomePageResponse(
            listOf(HomePageList("Animes", listOf(p1.newAnimeSearchResponse("A1", "/a1", fix = false)))),
            hasNext = true,
        )
        val page2 = newHomePageResponse(
            listOf(
                HomePageList(
                    "Animes",
                    listOf(
                        p1.newAnimeSearchResponse("A1", "/a1", fix = false), // duplicate
                        p1.newAnimeSearchResponse("A2", "/a2", fix = false),
                    ),
                )
            ),
            hasNext = false,
        )
        val (merged, added) = mergeHomePageResponses(page1, page2)
        assertEquals(1, added)
        assertNotNull(merged)
        assertEquals(listOf("A1", "A2"), merged.items.first().list.map { it.name })
        assertFalse(merged.hasNext)
    }

    @Test
    fun `DesktopAppState loads General catalog aggregates providers caches and paginates`(@TempDir tmp: File) = runBlocking {
        DesktopPaths.overrideRootForTesting(tmp)
        val db = DatabaseManager(File(tmp, "catalog.db"))
        val state = DesktopAppState(db = db)

        var animeJlCalls = 0
        val animeJlStub = object : MainAPI() {
            override var name = "AnimeJLStub"
            override var mainUrl = "https://animejl.stub"
            override var lang = "mx"
            override val hasMainPage = true
            override val supportedTypes = setOf(TvType.Anime)
            override val mainPage = mainPageOf(
                "lat" to "Latino",
                "sub" to "Animes",
            )

            override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
                animeJlCalls++
                val items = if (page == 1) {
                    listOf(
                        newAnimeSearchResponse("Naruto Latino P1", "/naruto-$page", fix = false) {
                            dubStatus = EnumSet.of(DubStatus.Dubbed)
                        }
                    )
                } else {
                    listOf(
                        newAnimeSearchResponse("Bleach Sub P2", "/bleach-$page", fix = false) {
                            dubStatus = EnumSet.of(DubStatus.Subbed)
                        }
                    )
                }
                return newHomePageResponse(request.name.ifBlank { "Animes" }, items, hasNext = page == 1)
            }
        }

        val jkStub = object : MainAPI() {
            override var name = "JKAnimeStub"
            override var mainUrl = "https://jkanime.stub"
            override var lang = "es"
            override val hasMainPage = true
            override val supportedTypes = setOf(TvType.Anime)
            override val mainPage = mainPageOf("emision" to "En emisión")

            override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
                val items = listOf(
                    newAnimeSearchResponse("Frieren P$page", "/frieren-$page", fix = false) {
                        dubStatus = EnumSet.of(DubStatus.Subbed)
                    }
                )
                return newHomePageResponse("En emisión", items, hasNext = page == 1)
            }
        }

        try {
            state.registeredProviders = listOf(animeJlStub, jkStub)

            withContext(Dispatchers.Main) {
                state.selectGeneralCatalog()
            }

            withTimeout(4_000L) {
                while (state.generalLoading || state.generalSections.size < 2) {
                    delay(20L)
                }
            }

            assertEquals(GENERAL_CATALOG_PROVIDER, state.selectedProviderName)
            assertTrue(state.isGeneralCatalogSelected)
            assertEquals(2, state.generalSections.size)
            assertEquals(1, state.generalPageNumber)
            assertTrue(state.generalHasNext)
            val callsAfterFirstLoad = animeJlCalls

            // Switching to single provider and back to General reuses the cached General sections
            withContext(Dispatchers.Main) {
                state.selectProvider("AnimeJLStub")
            }
            withTimeout(4_000L) {
                while (state.homeLoading || state.homeResponse == null) {
                    delay(20L)
                }
            }
            assertEquals(1, state.homePageNumber)
            assertTrue(state.homeHasNext)

            // Paginate page 2 on single provider
            withContext(Dispatchers.Main) {
                state.loadMoreHomePage()
            }
            withTimeout(4_000L) {
                while (state.homeLoadingMore || state.homePageNumber < 2) {
                    delay(20L)
                }
            }
            assertEquals(2, state.homeResponse?.items?.firstOrNull()?.list?.size)

            // Back to General should restore cache without re-fetching page 1
            val callsBeforeGeneralRestore = animeJlCalls
            withContext(Dispatchers.Main) {
                state.selectGeneralCatalog()
            }
            assertEquals(callsBeforeGeneralRestore, animeJlCalls)
            assertEquals(2, state.generalSections.size)
            assertTrue(callsAfterFirstLoad >= 1)

            // Paginate page 2 in General mode
            withContext(Dispatchers.Main) {
                state.loadMoreHomePage()
            }
            withTimeout(4_000L) {
                while (state.generalLoadingMore || state.generalPageNumber < 2) {
                    delay(20L)
                }
            }
            assertEquals(2, state.generalPageNumber)
            val totalGeneralItems = state.generalSections.sumOf { it.items.size }
            assertEquals(4, totalGeneralItems)
        } finally {
            state.shutdown()
            DesktopPaths.overrideRootForTesting(null)
        }
    }
}

package com.lagradost.desktop.app.state

import android.content.Context
import android.content.DesktopContext
import android.widget.DesktopToastBus
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.svg.SvgDecoder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.insecureApp
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.desktop.app.theme.DesktopAccentColor
import com.lagradost.desktop.app.theme.DesktopThemeMode
import com.lagradost.desktop.player.LocalStreamProxy
import com.lagradost.desktop.player.NativeDownloadManager
import com.lagradost.desktop.player.ProxiedStreamSpec
import com.lagradost.desktop.player.VideoScaleMode
import com.lagradost.desktop.runtime.DesktopNetworkInit
import com.lagradost.desktop.runtime.DesktopPluginManager
import com.lagradost.desktop.runtime.DnsProvider
import com.lagradost.desktop.runtime.FetchedRepository
import com.lagradost.desktop.runtime.PluginCallResult
import com.lagradost.desktop.runtime.RepoSitePlugin
import com.lagradost.desktop.runtime.RepositoryService
import com.lagradost.desktop.runtime.RuntimeLogBuffer
import com.lagradost.desktop.runtime.SafePluginInvoker
import com.lagradost.desktop.storage.BookmarkRecord
import com.lagradost.desktop.storage.DatabaseManager
import com.lagradost.desktop.storage.DesktopPaths
import com.lagradost.desktop.storage.EpisodeProgressRecord
import com.lagradost.desktop.storage.InstalledPluginRecord
import com.lagradost.desktop.storage.StoredRepository
import com.lagradost.desktop.storage.WatchHistoryRecord
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

sealed class NavTab(val label: String) {
    data object Home : NavTab("Inicio")
    data object Search : NavTab("Buscar")
    data object Library : NavTab("Biblioteca")
    data object Downloads : NavTab("Descargas")
    data object Extensions : NavTab("Extensiones")
    data object Settings : NavTab("Ajustes")
}

sealed interface ScreenRoute {
    data class Tab(val tab: NavTab) : ScreenRoute
    data class Details(
        val providerName: String,
        val url: String,
        val fallbackTitle: String,
        val fallbackPoster: String?,
    ) : ScreenRoute

    data class Player(
        val title: String,
        val episodeLabel: String?,
        val providerName: String,
        val showUrl: String,
        val posterUrl: String?,
        val linksFlow: StateFlow<List<ExtractorLink>>,
        val subsFlow: StateFlow<List<SubtitleFile>>,
        val isExtractingFlow: StateFlow<Boolean>,
        val episodeDataUrl: String? = null,
        val preferredSourceName: String? = null,
        val episodeList: List<Episode> = emptyList(),
        val currentEpisodeIndex: Int = -1,
        val startPositionMs: Long = 0L,
        val localFilePath: String? = null,
    ) : ScreenRoute
}

class LinkLoaderSession(
    val title: String,
    initialEpisodeLabel: String?,
    val providerName: String,
    val showUrl: String,
    val posterUrl: String?,
    initialEpisodeDataUrl: String?,
    initialEpisodeList: List<Episode>,
    initialEpisodeIndex: Int,
    val resumePositionMs: Long,
    val preferredSourceName: String?,
    val linksFlow: MutableStateFlow<List<ExtractorLink>> = MutableStateFlow(emptyList()),
    val subsFlow: MutableStateFlow<List<SubtitleFile>> = MutableStateFlow(emptyList()),
    val isExtractingFlow: MutableStateFlow<Boolean> = MutableStateFlow(true),
    val replaceExistingPlayer: Boolean = false,
    initialStatusText: String = "Buscando enlaces de reproducción...",
) {
    var episodeLabel by mutableStateOf(initialEpisodeLabel)
    var episodeDataUrl by mutableStateOf(initialEpisodeDataUrl)
    var episodeList: List<Episode> = initialEpisodeList
    var currentEpisodeIndex: Int = initialEpisodeIndex

    var statusText by mutableStateOf(initialStatusText)
    var links by mutableStateOf<List<ExtractorLink>>(emptyList())
    var subs by mutableStateOf<List<SubtitleFile>>(emptyList())
    var isExtracting by mutableStateOf(true)
    var countdownSeconds by mutableStateOf<Int?>(null)
    var errorMessage by mutableStateOf<String?>(null)

    internal var job: Job? = null
    internal var countdownJob: Job? = null
    @Volatile internal var launchedPlayer: Boolean = false
    @Volatile internal var cancelled: Boolean = false
}

internal fun sortExtractedLinks(
    links: List<ExtractorLink>,
    preferredSourceName: String?,
): List<ExtractorLink> {
    val seenUrls = HashSet<String>()
    val unique = links.filter { it.url.isNotBlank() && seenUrls.add(it.url) }
    return unique.sortedWith(
        compareByDescending<ExtractorLink> {
            if (preferredSourceName != null && it.name.equals(preferredSourceName, ignoreCase = true)) 1 else 0
        }.thenByDescending { it.quality }
    )
}

internal fun computeRewindResumeMs(positionMs: Long): Long = (positionMs - 10_000L).coerceAtLeast(0L)

@Suppress("UNCHECKED_CAST")
internal fun canonicalizeEpisodes(raw: List<Episode>): List<Episode> =
    ((raw as? Iterable<Episode?>)?.filterNotNull() ?: emptyList())
        .withIndex()
        .sortedWith(compareBy({ it.value.season ?: 1 }, { it.value.episode ?: (it.index + 1) }))
        .map { it.value }

internal fun matchEpisodeIndex(episodes: List<Episode>, record: WatchHistoryRecord): Int {
    if (!record.episodeDataUrl.isNullOrBlank()) {
        val byUrl = episodes.indexOfFirst { it.data == record.episodeDataUrl }
        if (byUrl >= 0) return byUrl
    }
    if (record.episodeNumber != null) {
        val bySeasonEp = episodes.indexOfFirst {
            (it.season ?: 1) == (record.season ?: 1) && it.episode == record.episodeNumber
        }
        if (bySeasonEp >= 0) return bySeasonEp
        val byEpOnly = episodes.indexOfFirst { it.episode == record.episodeNumber }
        if (byEpOnly >= 0) return byEpOnly
    }
    val idx = record.episodeIndex
    if (idx != null && idx in episodes.indices) return idx
    if (episodes.size == 1) return 0
    return -1
}

enum class EpisodeSortOrder(val label: String) {
    ASCENDING("1 → Último (arriba a abajo)"),
    DESCENDING("Último → 1 (recientes arriba)"),
}

data class ProviderSearchGroup(
    val providerName: String,
    val loading: Boolean = false,
    val error: String? = null,
    val results: List<SearchResponse> = emptyList(),
    val completedOrder: Int = Int.MAX_VALUE,
)

data class ResolvedDetails(
    val response: LoadResponse,
    val episodes: List<Episode>,
    val provider: MainAPI,
)

class DesktopAppState(
    val qaMode: Boolean = false,
    val db: DatabaseManager = DatabaseManager(),
) {
    private val crashHandler = CoroutineExceptionHandler { _, throwable ->
        RuntimeLogBuffer.append("E", "AppScope", throwable.stackTraceToString())
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + crashHandler)

    val pluginManager = DesktopPluginManager(db)
    val invoker = SafePluginInvoker()
    @OptIn(com.lagradost.cloudstream3.UnsafeSSL::class)
    val streamProxy = LocalStreamProxy(clientProvider = { insecureApp.baseClient })
    val downloadManager = NativeDownloadManager(db)
    val snackbarHost = SnackbarHostState()

    val prefs by lazy {
        (CloudStreamApp.context ?: DesktopContext()).getSharedPreferences("desktop_ui_prefs", Context.MODE_PRIVATE)
    }

    var themeMode by mutableStateOf(DesktopThemeMode.Dark)
    var accentColor by mutableStateOf(DesktopAccentColor.NORMAL)
    var dnsProvider by mutableStateOf(DnsProvider.SYSTEM)
    var hwDecodeEnabled by mutableStateOf(true)
    var useJsDelivr by mutableStateOf(false)
    var skipSeconds by mutableStateOf(10)
    var videoScaleMode by mutableStateOf(VideoScaleMode.FILL)
    var defaultEpisodeSort by mutableStateOf(EpisodeSortOrder.ASCENDING)
    var searchTimeoutSec by mutableStateOf(8)
    var hideSearchErrors by mutableStateOf(true)
    var showDiagnostics by mutableStateOf(false)

    // Navigation backstack
    val backStack = mutableStateListOf<ScreenRoute>(ScreenRoute.Tab(NavTab.Home))
    val currentRoute: ScreenRoute get() = backStack.last()

    // Home state
    var selectedProviderName by mutableStateOf<String?>(null)
    var selectedMainPageIndex by mutableStateOf(0)
    var homeLoading by mutableStateOf(false)
    var homeError by mutableStateOf<String?>(null)
    var homeResponse by mutableStateOf<HomePageResponse?>(null)
    var watchHistory by mutableStateOf<List<WatchHistoryRecord>>(emptyList())
    var heroIndex by mutableStateOf(0)

    // Search state
    var searchQuery by mutableStateOf("")
    var searchTypeFilter by mutableStateOf<String>("ALL") // ALL, MOVIE, SERIES, ANIME
    var searchGroups by mutableStateOf<List<ProviderSearchGroup>>(emptyList())
    var searchBusy by mutableStateOf(false)
    var searchHistory by mutableStateOf<List<String>>(emptyList())
    private var searchJob: Job? = null

    // Details state
    var detailsLoading by mutableStateOf(false)
    var detailsError by mutableStateOf<String?>(null)
    var currentDetails by mutableStateOf<ResolvedDetails?>(null)
    var currentBookmark by mutableStateOf<BookmarkRecord?>(null)
    var episodeProgressByUrl by mutableStateOf<Map<String, EpisodeProgressRecord>>(emptyMap())
    var linkExtractionBusy by mutableStateOf(false)

    // Streaming Link Loader & Player state
    var activeLinkLoader by mutableStateOf<LinkLoaderSession?>(null)
    var activePlayerKeyHandler: ((Int) -> Boolean)? = null
    var isPlayerTextInputFocused by mutableStateOf(false)
    private var activeExtractionJob: Job? = null

    // Telemetry snapshot for --qa-mode
    var currentPlayerSidePanel by mutableStateOf("NONE")
    var qaMpvInitialized by mutableStateOf(false)
    var qaPaused by mutableStateOf(false)
    var qaPosMs by mutableStateOf(0L)
    var qaDurMs by mutableStateOf(0L)
    var qaActiveSource by mutableStateOf<String?>(null)
    var qaLinksCount by mutableStateOf(0)
    var qaLastError by mutableStateOf<String?>(null)
    val qaBounds = ConcurrentHashMap<String, FloatArray>()
    internal val qaBoundOwners = ConcurrentHashMap<String, Any>()

    // Library state
    var bookmarks by mutableStateOf<List<BookmarkRecord>>(emptyList())

    // Extensions / Repos state
    var storedRepos by mutableStateOf<List<StoredRepository>>(emptyList())
    val fetchedRepos = mutableStateMapOf<String, FetchedRepository>()
    var repoActionBusy by mutableStateOf(false)
    var batchInstallStatus by mutableStateOf<String?>(null)
    var installedPlugins by mutableStateOf<List<InstalledPluginRecord>>(emptyList())
    var registeredProviders by mutableStateOf<List<MainAPI>>(emptyList())

    lateinit var imageLoader: ImageLoader
        private set

    fun initialize(platformContext: PlatformContext) {
        loadUiPreferences()
        DesktopNetworkInit.initialize(dnsProvider)
        streamProxy.start()

        imageLoader = ImageLoader.Builder(platformContext)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { app.baseClient }))
                add(SvgDecoder.Factory())
            }
            .build()

        DesktopToastBus.register { msg, _ ->
            showToast(msg)
        }

        scope.launch {
            pluginManager.loadAllEnabledFromDb()
            syncStateFromDb()
            if (selectedProviderName == null && registeredProviders.isNotEmpty()) {
                selectedProviderName = registeredProviders.first().name
            }
            if (selectedProviderName != null) {
                loadHomeForSelectedProvider()
            }
            refreshAllRepos()
        }
    }

    private fun loadUiPreferences() {
        runCatching {
            DesktopThemeMode.entries.firstOrNull { it.name == prefs.getString("theme_mode", "Dark") }?.let { themeMode = it }
            DesktopAccentColor.entries.firstOrNull { it.name == prefs.getString("accent", "NORMAL") }?.let { accentColor = it }
            DnsProvider.entries.firstOrNull { it.name == prefs.getString("dns", "SYSTEM") }?.let { dnsProvider = it }
            hwDecodeEnabled = prefs.getBoolean("hwdec", true)
            useJsDelivr = prefs.getBoolean("jsdelivr", false)
            skipSeconds = prefs.getInt("skip_sec", 10).coerceIn(5, 30)
            VideoScaleMode.entries.firstOrNull { it.name == prefs.getString("video_scale_mode", "FILL") }
                ?.let { videoScaleMode = it }
            EpisodeSortOrder.entries.firstOrNull { it.name == prefs.getString("episode_sort_order", "ASCENDING") }
                ?.let { defaultEpisodeSort = it }
            searchTimeoutSec = prefs.getInt("search_timeout_sec", 8).coerceIn(4, 25)
            invoker.searchTimeoutMs = searchTimeoutSec * 1000L
            hideSearchErrors = prefs.getBoolean("hide_search_errors", true)
            selectedProviderName = prefs.getString("last_provider", null)
        }
    }

    fun updateTheme(mode: DesktopThemeMode, accent: DesktopAccentColor) {
        themeMode = mode
        accentColor = accent
        prefs.edit().putString("theme_mode", mode.name).putString("accent", accent.name).apply()
    }

    fun updatePlaybackAndSearchPrefs(episodeSort: EpisodeSortOrder, timeoutSec: Int, hideErrors: Boolean) {
        val clampedTimeout = timeoutSec.coerceIn(4, 25)
        defaultEpisodeSort = episodeSort
        searchTimeoutSec = clampedTimeout
        hideSearchErrors = hideErrors
        invoker.searchTimeoutMs = clampedTimeout * 1000L
        prefs.edit()
            .putString("episode_sort_order", episodeSort.name)
            .putInt("search_timeout_sec", clampedTimeout)
            .putBoolean("hide_search_errors", hideErrors)
            .apply()
        showToast("Preferencias actualizadas")
    }

    fun updateSettings(dns: DnsProvider, hwdec: Boolean, jsDelivr: Boolean, skipSec: Int) {
        dnsProvider = dns
        hwDecodeEnabled = hwdec
        useJsDelivr = jsDelivr
        skipSeconds = skipSec
        prefs.edit()
            .putString("dns", dns.name)
            .putBoolean("hwdec", hwdec)
            .putBoolean("jsdelivr", jsDelivr)
            .putInt("skip_sec", skipSec)
            .apply()
        DesktopNetworkInit.initialize(dns)
        showToast("Configuración guardada")
    }

    fun updateVideoScaleMode(mode: VideoScaleMode, showFeedback: Boolean = true) {
        videoScaleMode = mode
        prefs.edit().putString("video_scale_mode", mode.name).apply()
        if (showFeedback) {
            showToast("Escalado: ${mode.label}")
        }
    }

    fun showToast(message: String) {
        scope.launch {
            snackbarHost.showSnackbar(message)
        }
    }

    fun syncStateFromDb() {
        registeredProviders = pluginManager.providers.value
        installedPlugins = db.getInstalledPlugins()
        storedRepos = db.getRepositories()
        watchHistory = db.getWatchHistory(30)
        bookmarks = db.getBookmarks()
        searchHistory = db.getSearchHistory(25)
        downloadManager.refresh()
    }

    fun navigateToTab(tab: NavTab) {
        if (backStack.lastOrNull() is ScreenRoute.Player) {
            activeExtractionJob?.cancel()
            activeExtractionJob = null
        }
        backStack.clear()
        backStack.add(ScreenRoute.Tab(tab))
        when (tab) {
            NavTab.Library -> bookmarks = db.getBookmarks()
            NavTab.Downloads -> downloadManager.refresh()
            NavTab.Extensions -> syncStateFromDb()
            NavTab.Home -> watchHistory = db.getWatchHistory(30)
            NavTab.Search -> searchHistory = db.getSearchHistory(25)
            else -> {}
        }
    }

    fun navigateBack(): Boolean {
        if (backStack.size > 1) {
            val popped = backStack.removeAt(backStack.lastIndex)
            if (popped is ScreenRoute.Player) {
                activeExtractionJob?.cancel()
                activeExtractionJob = null
            }
            watchHistory = db.getWatchHistory(30)
            bookmarks = db.getBookmarks()
            val top = backStack.lastOrNull()
            if (top is ScreenRoute.Details) {
                episodeProgressByUrl = db.getEpisodeProgressForShow("${top.providerName}::${top.url}")
                val detUrl = currentDetails?.response?.url
                if (episodeProgressByUrl.isEmpty() && detUrl != null && detUrl != top.url) {
                    episodeProgressByUrl = db.getEpisodeProgressForShow("${top.providerName}::${detUrl}")
                }
            }
            return true
        }
        return false
    }

    fun openDetails(item: SearchResponse) {
        openDetails(item.apiName, item.url, item.name, item.posterUrl)
    }

    fun openDetails(providerName: String, url: String, fallbackTitle: String, fallbackPoster: String?) {
        val route = ScreenRoute.Details(providerName, url, fallbackTitle, fallbackPoster)
        backStack.add(route)
        loadDetails(providerName, url)
    }

    fun selectProvider(name: String) {
        selectedProviderName = name
        selectedMainPageIndex = 0
        prefs.edit().putString("last_provider", name).apply()
        heroIndex = 0
        loadHomeForSelectedProvider()
    }

    fun selectHomeSection(index: Int) {
        selectedMainPageIndex = index
        heroIndex = 0
        loadHomeForSelectedProvider(sectionIndex = index)
    }

    fun loadHomeForSelectedProvider(sectionIndex: Int? = null) {
        val prov = registeredProviders.firstOrNull { it.name == selectedProviderName }
            ?: registeredProviders.firstOrNull()?.also { selectedProviderName = it.name }
        if (prov == null) {
            homeResponse = null
            homeError = null
            return
        }
        val section = sectionIndex?.let { prov.mainPage.getOrNull(it) }
        scope.launch {
            homeLoading = true
            homeError = null
            val res = if (section != null) {
                invoker.getMainPage(prov, 1, section.name, section.data)
            } else {
                invoker.getMainPage(prov, 1)
            }
            when (res) {
                is PluginCallResult.Success -> {
                    homeResponse = res.data
                    heroIndex = 0
                }
                is PluginCallResult.Failure -> {
                    homeError = res.errorMessage
                }
            }
            homeLoading = false
        }
    }

    fun applySearchTypeFilter(filterKey: String) {
        if (searchTypeFilter == filterKey) return
        searchTypeFilter = filterKey
        if (searchQuery.isNotBlank()) {
            executeSearch(searchQuery)
        }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        searchJob = null
        searchBusy = false
        searchGroups = searchGroups.map { if (it.loading) it.copy(loading = false) else it }
    }

    fun deleteSearchHistory(query: String) {
        db.deleteSearchHistory(query)
        searchHistory = db.getSearchHistory(25)
    }

    fun clearSearchHistory() {
        db.clearSearchHistory()
        searchHistory = emptyList()
    }

    fun executeSearch(queryText: String) {
        val q = queryText.trim()
        searchQuery = q
        searchJob?.cancel()
        if (q.isBlank()) {
            searchGroups = emptyList()
            searchBusy = false
            return
        }
        db.upsertSearchHistory(q)
        searchHistory = db.getSearchHistory(25)
        val targets = registeredProviders.filter { api ->
            if (api.mainUrl.equals("NONE", ignoreCase = true) || invoker.isNonSearchable(api.name)) {
                return@filter false
            }
            val types = api.supportedTypes
            if (types.isEmpty()) return@filter true
            when (searchTypeFilter) {
                "ANIME" -> types.any { it == TvType.Anime || it == TvType.AnimeMovie || it == TvType.OVA }
                "MOVIE" -> types.any { it == TvType.Movie || it == TvType.AnimeMovie || it == TvType.Documentary }
                "SERIES" -> types.any { it == TvType.TvSeries || it == TvType.AsianDrama || it == TvType.Cartoon || it == TvType.Anime }
                else -> true
            }
        }
        if (targets.isEmpty()) {
            searchGroups = emptyList()
            searchBusy = false
            showToast(if (registeredProviders.isEmpty()) "Instalá al menos una extensión para buscar" else "Ningún proveedor activo coincide con ese filtro")
            return
        }
        searchJob = scope.launch {
            searchBusy = true
            searchGroups = targets.map { ProviderSearchGroup(providerName = it.name, loading = true) }
            val semaphore = Semaphore(10)
            val completionOrder = AtomicInteger(0)
            try {
                coroutineScope {
                    targets.forEach { api ->
                        launch {
                            val res = semaphore.withPermit { invoker.search(api, q) }
                            val order = completionOrder.incrementAndGet()
                            val updated = when (res) {
                                is PluginCallResult.Success -> ProviderSearchGroup(
                                    providerName = api.name,
                                    loading = false,
                                    results = res.data,
                                    completedOrder = order,
                                )
                                is PluginCallResult.Failure -> ProviderSearchGroup(
                                    providerName = api.name,
                                    loading = false,
                                    error = res.errorMessage,
                                    completedOrder = order,
                                )
                            }
                            searchGroups = searchGroups.map { if (it.providerName == api.name) updated else it }
                        }
                    }
                }
            } finally {
                searchBusy = false
            }
        }
    }

    fun loadDetails(providerName: String, url: String) {
        val api = registeredProviders.firstOrNull { it.name == providerName }
        currentDetails = null
        currentBookmark = db.getBookmarkByUrl(url)
        episodeProgressByUrl = db.getEpisodeProgressForShow("${providerName}::${url}")
        if (api == null) {
            detailsError = "Proveedor '$providerName' no está activo."
            return
        }
        scope.launch {
            detailsLoading = true
            detailsError = null
            when (val res = invoker.load(api, url)) {
                is PluginCallResult.Success -> {
                    val loaded = res.data
                    if (loaded == null) {
                        detailsError = "El proveedor no devolvió información para este título."
                    } else {
                        val eps = extractEpisodes(loaded)
                        currentDetails = ResolvedDetails(loaded, eps, api)
                        if (loaded.url != url && episodeProgressByUrl.isEmpty()) {
                            episodeProgressByUrl = db.getEpisodeProgressForShow("${providerName}::${loaded.url}")
                        }
                    }
                }
                is PluginCallResult.Failure -> detailsError = res.errorMessage
            }
            detailsLoading = false
        }
    }

    @Suppress("DEPRECATION_ERROR", "UNCHECKED_CAST")
    private fun extractEpisodes(resp: LoadResponse): List<Episode> = when (resp) {
        is TvSeriesLoadResponse -> ((resp.episodes as? Iterable<Episode?>)?.filterNotNull() ?: emptyList())
        is AnimeLoadResponse -> {
            val map = resp.episodes as? Map<DubStatus, List<Episode>?>
            val dub = (map?.get(DubStatus.Dubbed) as? Iterable<Episode?>)?.filterNotNull().orEmpty()
            val sub = (map?.get(DubStatus.Subbed) as? Iterable<Episode?>)?.filterNotNull().orEmpty()
            val any = map?.values?.firstNotNullOfOrNull { list ->
                (list as? Iterable<Episode?>)?.filterNotNull()?.takeIf { it.isNotEmpty() }
            }.orEmpty()
            dub.ifEmpty { sub }.ifEmpty { any }
        }
        is MovieLoadResponse -> listOf(
            Episode(data = resp.dataUrl, name = resp.name, episode = 1, season = 1, posterUrl = resp.posterUrl)
        )
        else -> emptyList()
    }

    fun setBookmarkStatus(resp: LoadResponse, status: String?) {
        if (status == null) {
            db.deleteBookmark(resp.url)
            currentBookmark = null
            showToast("Eliminado de la biblioteca")
        } else {
            val rec = BookmarkRecord(
                url = resp.url,
                providerName = resp.apiName,
                title = resp.name,
                posterUrl = resp.posterUrl,
                tvType = resp.type.name,
                watchStatus = status,
                year = resp.year,
                rating = resp.score?.toInt(100),
            )
            db.upsertBookmark(rec)
            currentBookmark = rec
            showToast("Guardado en Biblioteca")
        }
        bookmarks = db.getBookmarks()
    }

    fun startStreamingPlayback(
        api: MainAPI,
        title: String,
        showUrl: String,
        posterUrl: String?,
        episode: Episode,
        episodes: List<Episode>,
        startPositionMs: Long = 0L,
        preferredSourceName: String? = null,
        replacePlayer: Boolean = false,
    ) {
        cancelLinkLoader()
        activeExtractionJob?.cancel()
        activeExtractionJob = null

        val canonicalEps = if (episodes.isNotEmpty()) episodes else listOf(episode)
        val epIdx = canonicalEps.indexOfFirst { it.data == episode.data }.let { if (it >= 0) it else 0 }
        val epLabel = episode.name?.takeIf { it.isNotBlank() } ?: episode.episode?.let { "Episodio $it" }

        val session = LinkLoaderSession(
            title = title,
            initialEpisodeLabel = epLabel,
            providerName = api.name,
            showUrl = showUrl,
            posterUrl = posterUrl,
            initialEpisodeDataUrl = episode.data,
            initialEpisodeList = canonicalEps,
            initialEpisodeIndex = epIdx,
            resumePositionMs = startPositionMs.coerceAtLeast(0L),
            preferredSourceName = preferredSourceName,
            replaceExistingPlayer = replacePlayer,
            initialStatusText = "Buscando enlaces para ${epLabel ?: title}...",
        )
        activeLinkLoader = session
        linkExtractionBusy = true

        val job = scope.launch {
            try {
                streamLinksIntoSession(api, episode.data, session)
            } finally {
                if (activeExtractionJob === coroutineContext[Job]) {
                    activeExtractionJob = null
                }
                if (activeLinkLoader === session) {
                    linkExtractionBusy = false
                }
            }
        }
        session.job = job
        activeExtractionJob = job
    }

    fun skipLinkLoaderAndPlay() {
        val session = activeLinkLoader ?: return
        if (session.linksFlow.value.isNotEmpty()) {
            launchPlayerFromSession(session)
        }
    }

    fun cancelLinkLoader() {
        val session = activeLinkLoader ?: return
        session.cancelled = true
        session.countdownJob?.cancel()
        session.countdownJob = null
        val job = session.job
        job?.cancel()
        session.job = null
        if (activeExtractionJob === job) {
            activeExtractionJob = null
        }
        activeLinkLoader = null
        linkExtractionBusy = false
    }

    fun resumeFromWatchHistory(record: WatchHistoryRecord) {
        val api = registeredProviders.firstOrNull { it.name == record.providerName }
        if (api == null) {
            showToast("El proveedor '${record.providerName}' está desactivado o no instalado.")
            return
        }

        cancelLinkLoader()
        activeExtractionJob?.cancel()
        activeExtractionJob = null

        val resumeMs = computeRewindResumeMs(record.positionMs)
        val replacePlayer = backStack.lastOrNull() is ScreenRoute.Player
        val fallbackEp = record.episodeDataUrl?.takeIf { it.isNotBlank() }?.let { epUrl ->
            api.newEpisode(
                url = epUrl,
                initializer = {
                    name = record.episodeName
                    episode = record.episodeNumber
                    season = record.season
                    posterUrl = record.posterUrl
                },
                fix = false,
            )
        }

        val session = LinkLoaderSession(
            title = record.title,
            initialEpisodeLabel = record.episodeName ?: record.episodeNumber?.let { "Episodio $it" },
            providerName = record.providerName,
            showUrl = record.url,
            posterUrl = record.posterUrl,
            initialEpisodeDataUrl = record.episodeDataUrl,
            initialEpisodeList = fallbackEp?.let { listOf(it) } ?: emptyList(),
            initialEpisodeIndex = if (fallbackEp != null) 0 else -1,
            resumePositionMs = resumeMs,
            preferredSourceName = record.sourceName,
            replaceExistingPlayer = replacePlayer,
            initialStatusText = "Cargando '${record.title}'...",
        )
        activeLinkLoader = session
        linkExtractionBusy = true

        val job = scope.launch {
            try {
                var targetEpisode = fallbackEp
                var resolvedEpisodes = fallbackEp?.let { listOf(it) } ?: emptyList()
                var resolvedIdx = if (fallbackEp != null) 0 else -1
                var loadError: String? = null

                when (val loadRes = invoker.load(api, record.url)) {
                    is PluginCallResult.Success -> {
                        val loaded = loadRes.data
                        if (loaded != null) {
                            val canonical = canonicalizeEpisodes(extractEpisodes(loaded))
                            if (canonical.isNotEmpty()) {
                                val idx = matchEpisodeIndex(canonical, record)
                                if (idx in canonical.indices) {
                                    targetEpisode = canonical[idx]
                                    resolvedEpisodes = canonical
                                    resolvedIdx = idx
                                } else if (targetEpisode == null) {
                                    targetEpisode = canonical.first()
                                    resolvedEpisodes = canonical
                                    resolvedIdx = 0
                                }
                            }
                        }
                    }
                    is PluginCallResult.Failure -> {
                        loadError = loadRes.errorMessage
                    }
                }

                if (session.cancelled) return@launch

                val finalEp = targetEpisode
                if (finalEp == null || finalEp.data.isBlank()) {
                    session.isExtractingFlow.value = false
                    session.isExtracting = false
                    session.errorMessage = loadError ?: "No se encontró el episodio para reanudar '${record.title}'."
                    session.statusText = "Error al reanudar"
                    linkExtractionBusy = false
                    return@launch
                }

                session.episodeList = resolvedEpisodes
                session.currentEpisodeIndex = resolvedIdx
                session.episodeDataUrl = finalEp.data
                session.episodeLabel = finalEp.name?.takeIf { it.isNotBlank() }
                    ?: finalEp.episode?.let { "Episodio $it" }
                    ?: session.episodeLabel
                session.statusText = "Buscando enlaces para ${session.episodeLabel ?: record.title}..."

                streamLinksIntoSession(api, finalEp.data, session)
            } finally {
                if (activeExtractionJob === coroutineContext[Job]) {
                    activeExtractionJob = null
                }
                if (activeLinkLoader === session) {
                    linkExtractionBusy = false
                }
            }
        }
        session.job = job
        activeExtractionJob = job
    }

    private suspend fun streamLinksIntoSession(
        api: MainAPI,
        episodeData: String,
        session: LinkLoaderSession,
    ) {
        val linkMutex = Any()
        val rawLinks = mutableListOf<ExtractorLink>()
        val seenSubUrls = HashSet<String>()
        val collectedSubs = mutableListOf<SubtitleFile>()

        val res = invoker.loadLinksStreaming(
            api = api,
            data = episodeData,
            isCasting = false,
            onLinkFound = { link ->
                val sortedSnapshot = synchronized(linkMutex) {
                    rawLinks.add(link)
                    val sorted = sortExtractedLinks(rawLinks, session.preferredSourceName)
                    session.linksFlow.value = sorted
                    sorted
                }
                scope.launch {
                    if (session.cancelled) return@launch
                    val latest = session.linksFlow.value
                    session.links = latest
                    session.statusText = if (latest.size == 1) {
                        "1 fuente encontrada (${latest.first().name})..."
                    } else {
                        "${latest.size} fuentes encontradas..."
                    }
                    if (!session.launchedPlayer && session.countdownJob == null && sortedSnapshot.isNotEmpty()) {
                        session.countdownJob = scope.launch {
                            for (sec in 3 downTo 1) {
                                if (session.cancelled || session.launchedPlayer) return@launch
                                session.countdownSeconds = sec
                                delay(1000L)
                            }
                            if (!session.cancelled && !session.launchedPlayer && session.linksFlow.value.isNotEmpty()) {
                                session.countdownSeconds = 0
                                launchPlayerFromSession(session)
                            }
                        }
                    }
                }
            },
            onSubtitleFound = { sub ->
                synchronized(linkMutex) {
                    if (sub.url.isNotBlank() && seenSubUrls.add(sub.url)) {
                        collectedSubs.add(sub)
                        session.subsFlow.value = collectedSubs.toList()
                    }
                }
                scope.launch {
                    if (!session.cancelled) {
                        session.subs = session.subsFlow.value
                    }
                }
            },
        )

        session.isExtractingFlow.value = false
        session.isExtracting = false

        if (session.cancelled) return

        if (res is PluginCallResult.Success) {
            val (finalLinks, finalSubs) = res.data
            synchronized(linkMutex) {
                rawLinks.addAll(finalLinks)
                session.linksFlow.value = sortExtractedLinks(rawLinks, session.preferredSourceName)
                finalSubs.forEach { s ->
                    if (s.url.isNotBlank() && seenSubUrls.add(s.url)) {
                        collectedSubs.add(s)
                    }
                }
                session.subsFlow.value = collectedSubs.toList()
            }
            session.links = session.linksFlow.value
            session.subs = session.subsFlow.value
        }

        if (!session.launchedPlayer) {
            session.countdownJob?.cancel()
            session.countdownJob = null
            session.countdownSeconds = null

            if (session.linksFlow.value.isNotEmpty()) {
                launchPlayerFromSession(session)
            } else {
                val err = when (res) {
                    is PluginCallResult.Failure -> res.errorMessage
                    else -> "No se encontraron enlaces reproducibles para este episodio."
                }
                session.errorMessage = err
                session.statusText = "Sin enlaces disponibles"
                linkExtractionBusy = false
            }
        }
    }

    private fun launchPlayerFromSession(session: LinkLoaderSession) {
        if (session.cancelled || session.launchedPlayer) return
        if (session.linksFlow.value.isEmpty()) return
        session.launchedPlayer = true
        session.countdownJob?.cancel()
        session.countdownJob = null
        session.countdownSeconds = null
        if (activeLinkLoader === session) {
            activeLinkLoader = null
        }
        linkExtractionBusy = false

        val route = ScreenRoute.Player(
            title = session.title,
            episodeLabel = session.episodeLabel,
            providerName = session.providerName,
            showUrl = session.showUrl,
            posterUrl = session.posterUrl,
            linksFlow = session.linksFlow,
            subsFlow = session.subsFlow,
            isExtractingFlow = session.isExtractingFlow,
            episodeDataUrl = session.episodeDataUrl,
            preferredSourceName = session.preferredSourceName,
            episodeList = session.episodeList,
            currentEpisodeIndex = session.currentEpisodeIndex,
            startPositionMs = session.resumePositionMs,
        )
        val current = backStack.lastOrNull()
        if (session.replaceExistingPlayer && current is ScreenRoute.Player) {
            backStack[backStack.lastIndex] = route
        } else {
            backStack.add(route)
        }
    }

    fun playFromDetails(
        details: ResolvedDetails,
        episode: Episode,
        episodes: List<Episode>,
        startPositionMs: Long = 0L,
    ) {
        startStreamingPlayback(
            api = details.provider,
            title = details.response.name,
            showUrl = details.response.url,
            posterUrl = details.response.posterUrl,
            episode = episode,
            episodes = episodes,
            startPositionMs = startPositionMs,
            preferredSourceName = null,
            replacePlayer = false,
        )
    }

    fun playEpisodeDirect(
        api: MainAPI,
        showTitle: String,
        showUrl: String,
        posterUrl: String?,
        episode: Episode,
        episodes: List<Episode>,
        preferredSourceName: String? = null,
    ) {
        startStreamingPlayback(
            api = api,
            title = showTitle,
            showUrl = showUrl,
            posterUrl = posterUrl,
            episode = episode,
            episodes = episodes,
            startPositionMs = 0L,
            preferredSourceName = preferredSourceName,
            replacePlayer = backStack.lastOrNull() is ScreenRoute.Player,
        )
    }

    fun playLocalDownload(localPath: String, title: String, episodeLabel: String?) {
        val f = File(localPath)
        if (!f.isFile) {
            showToast("El archivo descargado ya no existe.")
            return
        }
        backStack.add(
            ScreenRoute.Player(
                title = title,
                episodeLabel = episodeLabel,
                providerName = "Offline",
                showUrl = localPath,
                posterUrl = null,
                linksFlow = MutableStateFlow(emptyList()),
                subsFlow = MutableStateFlow(emptyList()),
                isExtractingFlow = MutableStateFlow(false),
                localFilePath = localPath,
            )
        )
    }

    fun downloadEpisode(details: ResolvedDetails, episode: Episode) {
        scope.launch {
            showToast("Obteniendo enlace para descargar...")
            when (val res = invoker.loadLinks(details.provider, episode.data)) {
                is PluginCallResult.Success -> {
                    val best = res.data.first.maxByOrNull { it.quality }
                    if (best == null) {
                        showToast("No hay enlaces descargables.")
                    } else {
                        val epLabel = episode.name ?: episode.episode?.let { "Ep $it" }
                        downloadManager.enqueue(
                            title = details.response.name,
                            episodeName = epLabel,
                            providerName = details.provider.name,
                            sourceUrl = best.url,
                            headers = best.headers,
                            referer = best.referer,
                        )
                        showToast("Descarga iniciada en segundo plano")
                    }
                }
                is PluginCallResult.Failure -> showToast("Error: ${res.errorMessage}")
            }
        }
    }

    fun registerProxiedLink(link: ExtractorLink): String {
        return streamProxy.register(
            ProxiedStreamSpec(
                url = link.url,
                referer = link.referer.ifBlank { null },
                headers = link.headers,
                isM3u8Hint = (link.type == ExtractorLinkType.M3U8 || link.url.contains(".m3u8", ignoreCase = true)),
            )
        )
    }

    fun saveWatchProgress(
        providerName: String,
        title: String,
        showUrl: String,
        posterUrl: String?,
        episodeLabel: String?,
        episodeNumber: Int?,
        season: Int?,
        positionMs: Long,
        durationMs: Long,
        episodeDataUrl: String? = null,
        episodeIndex: Int? = null,
        sourceName: String? = null,
        updateContinueWatching: Boolean = true,
    ) {
        if (providerName == "Offline") return
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val id = "${providerName}::${showUrl}"
        if (updateContinueWatching) {
            db.upsertWatchHistory(
                WatchHistoryRecord(
                    id = id,
                    providerName = providerName,
                    title = title,
                    url = showUrl,
                    posterUrl = posterUrl,
                    episodeName = episodeLabel,
                    episodeNumber = episodeNumber,
                    season = season,
                    positionMs = safePos,
                    durationMs = safeDur,
                    episodeDataUrl = episodeDataUrl,
                    episodeIndex = episodeIndex,
                    sourceName = sourceName,
                )
            )
        }
        if (!episodeDataUrl.isNullOrBlank()) {
            db.upsertEpisodeProgress(
                EpisodeProgressRecord(
                    showKey = id,
                    episodeDataUrl = episodeDataUrl,
                    season = season,
                    episodeNumber = episodeNumber,
                    positionMs = safePos,
                    durationMs = safeDur,
                )
            )
        }
        scope.launch {
            watchHistory = db.getWatchHistory(30)
            val details = currentDetails
            if (details != null && details.provider.name == providerName &&
                (details.response.url == showUrl || (backStack.lastOrNull() as? ScreenRoute.Details)?.url == showUrl)
            ) {
                episodeProgressByUrl = db.getEpisodeProgressForShow(id)
            }
        }
    }

    // --- Repositories & Plugins ---
    fun addRepository(input: String) {
        scope.launch {
            repoActionBusy = true
            try {
                val fetched = RepositoryService.fetchRepository(input, useJsDelivr)
                if (fetched == null) {
                    showToast("No se pudo resolver o leer el repositorio '$input'")
                } else {
                    val repo = StoredRepository(
                        url = fetched.resolvedUrl,
                        name = fetched.manifest.name,
                        description = fetched.manifest.description,
                        iconUrl = fetched.manifest.iconUrl,
                    )
                    db.upsertRepository(repo)
                    fetchedRepos[fetched.resolvedUrl] = fetched
                    syncStateFromDb()
                    showToast("Repositorio '${repo.name}' agregado (${fetched.plugins.size} extensiones)")
                }
            } finally {
                repoActionBusy = false
            }
        }
    }

    fun removeRepository(url: String) {
        db.deleteRepository(url)
        fetchedRepos.remove(url)
        syncStateFromDb()
    }

    fun refreshAllRepos() {
        val repos = db.getRepositories()
        storedRepos = repos
        if (repos.isEmpty()) return
        scope.launch {
            repoActionBusy = true
            try {
                repos.forEach { r ->
                    RepositoryService.fetchRepository(r.url, useJsDelivr)?.let { f ->
                        fetchedRepos[r.url] = f
                    }
                }
            } finally {
                repoActionBusy = false
            }
        }
    }

    fun installPlugin(repoUrl: String, plugin: RepoSitePlugin) {
        scope.launch {
            repoActionBusy = true
            try {
                runCatching { pluginManager.installFromRepo(repoUrl, plugin, useJsDelivr, autoLoad = true) }
                    .onSuccess {
                        syncStateFromDb()
                        if (selectedProviderName == null && registeredProviders.isNotEmpty()) {
                            selectedProviderName = registeredProviders.first().name
                            loadHomeForSelectedProvider()
                        }
                        showToast("Extensión '${plugin.name}' instalada y lista")
                    }
                    .onFailure { showToast("Error instalando '${plugin.name}': ${it.message}") }
            } finally {
                repoActionBusy = false
            }
        }
    }

    fun installAllFromRepo(repoUrl: String) {
        val fetched = fetchedRepos[repoUrl] ?: return
        val targets = fetched.plugins.filter { it.status != 0 && it.url.endsWith(".cs3", ignoreCase = true) }
        if (targets.isEmpty()) {
            showToast("No hay plugins activos para instalar")
            return
        }
        scope.launch {
            repoActionBusy = true
            var ok = 0
            try {
                targets.forEachIndexed { idx, p ->
                    batchInstallStatus = "Instalando ${idx + 1}/${targets.size}: ${p.name}"
                    runCatching { pluginManager.installFromRepo(repoUrl, p, useJsDelivr, autoLoad = true) }
                        .onSuccess { ok++ }
                }
                syncStateFromDb()
                if (selectedProviderName == null && registeredProviders.isNotEmpty()) {
                    selectedProviderName = registeredProviders.first().name
                    loadHomeForSelectedProvider()
                }
                showToast("Instaladas $ok de ${targets.size} extensiones")
            } finally {
                batchInstallStatus = null
                repoActionBusy = false
            }
        }
    }

    fun togglePlugin(internalName: String, enabled: Boolean) {
        scope.launch {
            pluginManager.setPluginEnabled(internalName, enabled)
            syncStateFromDb()
        }
    }

    fun uninstallPlugin(internalName: String) {
        scope.launch {
            pluginManager.uninstallPlugin(internalName)
            syncStateFromDb()
            showToast("Extensión desinstalada")
        }
    }

    fun importLocalCs3(file: File) {
        scope.launch {
            runCatching { pluginManager.importLocalCs3(file) }
                .onSuccess {
                    syncStateFromDb()
                    showToast("Extensión '${it.name}' importada")
                }
                .onFailure { showToast("Error importando archivo .cs3: ${it.message}") }
        }
    }

    fun shutdown() {
        streamProxy.stop()
        scope.cancel()
        db.close()
        DesktopNetworkInit.shutdown()
    }
}

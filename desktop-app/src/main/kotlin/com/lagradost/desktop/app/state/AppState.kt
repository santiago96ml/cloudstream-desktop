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
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import okio.Path.Companion.toOkioPath
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.insecureApp
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.desktop.app.catalog.AniListAnimeItem
import com.lagradost.desktop.app.catalog.AniListCatalogClient
import com.lagradost.desktop.app.catalog.AniListCatalogFilter
import com.lagradost.desktop.app.catalog.CineSeriesCatalogClient
import com.lagradost.desktop.app.catalog.CinemetaCatalogFilter
import com.lagradost.desktop.app.catalog.CinemetaItem
import com.lagradost.desktop.app.catalog.CinemetaMediaType
import com.lagradost.desktop.app.catalog.JkAnimeDirectoryClient
import com.lagradost.desktop.app.catalog.JkDirectoryFilter
import com.lagradost.desktop.app.catalog.JkDirectoryItem
import com.lagradost.desktop.app.catalog.LibraryEpisodeChecker
import com.lagradost.desktop.app.catalog.NewEpisodeAlert
import com.lagradost.desktop.app.theme.DesktopAccentColor
import com.lagradost.desktop.app.theme.DesktopThemeMode
import com.lagradost.desktop.player.AudioIsolationMode
import com.lagradost.desktop.player.AudioSurroundMode
import com.lagradost.desktop.player.LocalStreamProxy
import com.lagradost.desktop.player.NativeDownloadManager
import com.lagradost.desktop.player.ProxiedStreamSpec
import com.lagradost.desktop.player.VideoScaleMode
import com.lagradost.desktop.player.WindowsAudioBridge
import com.lagradost.desktop.runtime.DesktopNetworkInit
import com.lagradost.desktop.runtime.DesktopPluginManager
import com.lagradost.desktop.runtime.DnsProvider
import com.lagradost.desktop.runtime.FetchedRepository
import com.lagradost.desktop.runtime.PluginCallResult
import com.lagradost.desktop.runtime.ProviderHealthStats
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
    var playerVolume by mutableStateOf(100)
    var playerSpeed by mutableStateOf(1.0)
    var playerSubScale by mutableStateOf(1.0)
    var videoScaleMode by mutableStateOf(VideoScaleMode.FILL)
    var audioSurroundMode by mutableStateOf(AudioSurroundMode.OFF)
    var audioIsolationMode by mutableStateOf(AudioIsolationMode.OFF)
    var autoHeadphoneImmersiveMode by mutableStateOf(true)
    var accessibleVolumeBarEnabled by mutableStateOf(true)
    var muteOtherAppsOnPlay by mutableStateOf(true)
    var detectedHeadphoneName by mutableStateOf<String?>(null)
    var defaultEpisodeSort by mutableStateOf(EpisodeSortOrder.ASCENDING)
    var searchTimeoutSec by mutableStateOf(8)
    var hideSearchErrors by mutableStateOf(true)
    var showDiagnostics by mutableStateOf(false)

    val episodePrefetchCache = EpisodePrefetchCache()

    // Navigation backstack
    val backStack = mutableStateListOf<ScreenRoute>(ScreenRoute.Tab(NavTab.Home))
    val currentRoute: ScreenRoute get() = backStack.last()

    // Home & Catalog state
    var selectedProviderName by mutableStateOf<String?>(null)
    var selectedMainPageIndex by mutableStateOf(0)
    var homeLoading by mutableStateOf(false)
    var homeError by mutableStateOf<String?>(null)
    var homeResponse by mutableStateOf<HomePageResponse?>(null)
    var homePageNumber by mutableStateOf(1)
    var homeHasNext by mutableStateOf(false)
    var homeLoadingMore by mutableStateOf(false)
    var watchHistory by mutableStateOf<List<WatchHistoryRecord>>(emptyList())
    var heroIndex by mutableStateOf(0)

    var catalogCategoryFilter by mutableStateOf(CatalogCategoryFilter.ALL)
    var catalogAudioFilter by mutableStateOf(CatalogAudioFilter.ALL)
    var catalogViewMode by mutableStateOf(CatalogViewMode.GRID)
    var catalogQuickFilter by mutableStateOf("")

    val isGeneralCatalogSelected: Boolean
        get() = selectedProviderName == GENERAL_CATALOG_PROVIDER

    val isAniListCatalogSelected: Boolean
        get() = selectedProviderName == ANILIST_CATALOG_PROVIDER

    val isJkDirectorySelected: Boolean
        get() = selectedProviderName == JKANIME_DIRECTORY_PROVIDER

    val isCinemetaCatalogSelected: Boolean
        get() = selectedProviderName == CINEMETA_CATALOG_PROVIDER

    var generalSections by mutableStateOf<List<GeneralCatalogSection>>(emptyList())
    var generalLoading by mutableStateOf(false)
    var generalLoadingMore by mutableStateOf(false)
    var generalCompletedCount by mutableStateOf(0)
    var generalTotalCount by mutableStateOf(0)
    var generalPageNumber by mutableStateOf(1)
    var generalHasNext by mutableStateOf(false)
    private var generalCatalogJob: Job? = null
    private var homeLoadJob: Job? = null
    private val generalCache = ConcurrentHashMap<String, Pair<Int, List<GeneralCatalogSection>>>()

    // AniList Anime Discovery state
    var aniListFilter by mutableStateOf(AniListCatalogFilter())
    var aniListItems by mutableStateOf<List<AniListAnimeItem>>(emptyList())
    var aniListPage by mutableStateOf(1)
    var aniListHasNext by mutableStateOf(false)
    var aniListTotal by mutableStateOf(0)
    var aniListLoading by mutableStateOf(false)
    var aniListLoadingMore by mutableStateOf(false)
    var aniListError by mutableStateOf<String?>(null)
    private var aniListJob: Job? = null

    // JKAnime Native Directory state
    var jkFilter by mutableStateOf(JkDirectoryFilter())
    var jkItems by mutableStateOf<List<JkDirectoryItem>>(emptyList())
    var jkPage by mutableStateOf(1)
    var jkLastPage by mutableStateOf(1)
    var jkTotal by mutableStateOf(0)
    var jkHasNext by mutableStateOf(false)
    var jkLoading by mutableStateOf(false)
    var jkLoadingMore by mutableStateOf(false)
    var jkError by mutableStateOf<String?>(null)
    private var jkJob: Job? = null

    // Cinemeta (Cine & Series) discovery state
    var cinemetaFilter by mutableStateOf(CinemetaCatalogFilter())
    var cinemetaItems by mutableStateOf<List<CinemetaItem>>(emptyList())
    var cinemetaSkip by mutableStateOf(0)
    var cinemetaHasNext by mutableStateOf(false)
    var cinemetaLoading by mutableStateOf(false)
    var cinemetaLoadingMore by mutableStateOf(false)
    var cinemetaError by mutableStateOf<String?>(null)
    private var cinemetaJob: Job? = null

    // Inline Source Resolver modal state
    var activeSourceResolver by mutableStateOf<SourceResolverSession?>(null)
    private var sourceResolverJob: Job? = null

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
    var newEpisodeAlerts by mutableStateOf<Map<String, NewEpisodeAlert>>(emptyMap())
    var checkingLibraryEpisodes by mutableStateOf(false)

    // Extensions / Repos state
    var storedRepos by mutableStateOf<List<StoredRepository>>(emptyList())
    val fetchedRepos = mutableStateMapOf<String, FetchedRepository>()
    var repoActionBusy by mutableStateOf(false)
    var batchInstallStatus by mutableStateOf<String?>(null)
    var installedPlugins by mutableStateOf<List<InstalledPluginRecord>>(emptyList())
    var registeredProviders by mutableStateOf<List<MainAPI>>(emptyList())
    var providerHealth by mutableStateOf<Map<String, ProviderHealthStats>>(emptyMap())

    lateinit var imageLoader: ImageLoader
        private set

    @OptIn(com.lagradost.cloudstream3.UnsafeSSL::class)
    fun initialize(platformContext: PlatformContext) {
        loadUiPreferences()
        refreshDetectedHeadphones()
        DesktopNetworkInit.initialize(dnsProvider)
        streamProxy.start()

        val coilOkHttpClient = insecureApp.baseClient.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val builder = req.newBuilder()
                if (req.header("User-Agent").isNullOrBlank()) {
                    builder.header("User-Agent", USER_AGENT)
                }
                if (req.header("Accept").isNullOrBlank()) {
                    builder.header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                }
                if (req.header("Referer").isNullOrBlank()) {
                    builder.header("Referer", "${req.url.scheme}://${req.url.host}/")
                }
                chain.proceed(builder.build())
            }
            .build()

        val imageCacheDir = File(DesktopPaths.cacheDir, "image_cache").also { it.mkdirs() }
        imageLoader = ImageLoader.Builder(platformContext)
            .crossfade(true)
            .diskCache {
                DiskCache.Builder()
                    .directory(imageCacheDir.toOkioPath())
                    .maxSizeBytes(200L * 1024L * 1024L)
                    .build()
            }
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { coilOkHttpClient }))
                add(SvgDecoder.Factory())
            }
            .build()

        DesktopToastBus.register { msg, _ ->
            showToast(msg)
        }

        scope.launch {
            pluginManager.loadAllEnabledFromDb()
            syncStateFromDb()
            val savedSpecial = selectedProviderName == GENERAL_CATALOG_PROVIDER ||
                selectedProviderName == ANILIST_CATALOG_PROVIDER ||
                selectedProviderName == JKANIME_DIRECTORY_PROVIDER ||
                selectedProviderName == CINEMETA_CATALOG_PROVIDER
            val savedValid = savedSpecial ||
                (selectedProviderName != null && registeredProviders.any { it.name == selectedProviderName })
            if (!savedValid && registeredProviders.isNotEmpty()) {
                selectedProviderName = GENERAL_CATALOG_PROVIDER
            }
            when {
                isAniListCatalogSelected -> loadAniListCatalog()
                isJkDirectorySelected -> loadJkDirectory()
                isCinemetaCatalogSelected -> loadCinemetaCatalog()
                isGeneralCatalogSelected && registeredProviders.isNotEmpty() -> loadGeneralCatalog()
                selectedProviderName != null -> loadHomeForSelectedProvider()
            }
            // Defer repo manifest check so initial catalog loads without competing for bandwidth
            launch {
                delay(2500L)
                refreshAllRepos()
            }
        }
    }

    private fun loadUiPreferences() {
        runCatching {
            DesktopThemeMode.entries.firstOrNull { it.name == prefs.getString("theme_mode", "Dark") }?.let { themeMode = it }
            DesktopAccentColor.entries.firstOrNull { it.name == prefs.getString("accent", "NORMAL") }?.let { accentColor = it }
            DnsProvider.entries.firstOrNull { it.name == prefs.getString("dns", "SYSTEM") }?.let { dnsProvider = it }
            hwDecodeEnabled = prefs.getBoolean("hwdec", true)
            useJsDelivr = prefs.getBoolean("jsdelivr", false)
            if (!prefs.getBoolean("skip_sec_v2_default_10", false)) {
                skipSeconds = 10
                prefs.edit().putInt("skip_sec", 10).putBoolean("skip_sec_v2_default_10", true).apply()
            } else {
                skipSeconds = prefs.getInt("skip_sec", 10).coerceIn(5, 30)
            }
            playerVolume = prefs.getInt("player_volume", 100).coerceIn(0, 200)
            playerSpeed = prefs.getString("player_speed", "1.0")?.toDoubleOrNull()?.coerceIn(0.25, 3.0) ?: 1.0
            playerSubScale = prefs.getString("player_sub_scale", "1.0")?.toDoubleOrNull()?.coerceIn(0.4, 2.5) ?: 1.0
            VideoScaleMode.entries.firstOrNull { it.name == prefs.getString("video_scale_mode", "FILL") }
                ?.let { videoScaleMode = it }
            AudioSurroundMode.entries.firstOrNull { it.name == prefs.getString("audio_surround_mode", AudioSurroundMode.OFF.name) }
                ?.let { audioSurroundMode = it }
            AudioIsolationMode.entries.firstOrNull { it.name == prefs.getString("audio_isolation_mode", AudioIsolationMode.OFF.name) }
                ?.let { audioIsolationMode = it }
            autoHeadphoneImmersiveMode = prefs.getBoolean("auto_headphone_immersive", true)
            accessibleVolumeBarEnabled = prefs.getBoolean("accessible_volume_bar", true)
            muteOtherAppsOnPlay = prefs.getBoolean("mute_other_apps_on_play", true)
            EpisodeSortOrder.entries.firstOrNull { it.name == prefs.getString("episode_sort_order", "ASCENDING") }
                ?.let { defaultEpisodeSort = it }
            CatalogViewMode.entries.firstOrNull { it.name == prefs.getString("catalog_view_mode", "GRID") }
                ?.let { catalogViewMode = it }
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

    fun updatePlayerPrefs(
        volume: Int = playerVolume,
        speed: Double = playerSpeed,
        subScale: Double = playerSubScale,
    ) {
        val clampedVol = volume.coerceIn(0, 200)
        val clampedSpeed = speed.coerceIn(0.25, 3.0)
        val clampedSub = subScale.coerceIn(0.4, 2.5)
        playerVolume = clampedVol
        playerSpeed = clampedSpeed
        playerSubScale = clampedSub
        runCatching {
            prefs.edit()
                .putInt("player_volume", clampedVol)
                .putString("player_speed", "%.2f".format(java.util.Locale.US, clampedSpeed))
                .putString("player_sub_scale", "%.2f".format(java.util.Locale.US, clampedSub))
                .apply()
        }
    }

    fun updateAudioAccessibilityPrefs(
        surroundMode: AudioSurroundMode = audioSurroundMode,
        isolationMode: AudioIsolationMode = audioIsolationMode,
        autoHeadphoneImmersive: Boolean = autoHeadphoneImmersiveMode,
        accessibleVolumeBar: Boolean = accessibleVolumeBarEnabled,
        muteOtherApps: Boolean = muteOtherAppsOnPlay,
        showFeedback: Boolean = false,
    ) {
        audioSurroundMode = surroundMode
        audioIsolationMode = isolationMode
        autoHeadphoneImmersiveMode = autoHeadphoneImmersive
        accessibleVolumeBarEnabled = accessibleVolumeBar
        muteOtherAppsOnPlay = muteOtherApps
        runCatching {
            prefs.edit()
                .putString("audio_surround_mode", surroundMode.name)
                .putString("audio_isolation_mode", isolationMode.name)
                .putBoolean("auto_headphone_immersive", autoHeadphoneImmersive)
                .putBoolean("accessible_volume_bar", accessibleVolumeBar)
                .putBoolean("mute_other_apps_on_play", muteOtherApps)
                .apply()
        }
        if (showFeedback) {
            showToast("Audio: ${surroundMode.shortLabel} · ${isolationMode.shortLabel}")
        }
    }

    fun refreshDetectedHeadphones(notifyIfChanged: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            val detected = runCatching { WindowsAudioBridge.detectActiveHeadphones() }.getOrNull()
            withContext(Dispatchers.Main) {
                val prev = detectedHeadphoneName
                detectedHeadphoneName = detected?.name
                if (notifyIfChanged && detected != null && detected.name != prev) {
                    showToast("Auriculares detectados: ${detected.name}")
                }
            }
        }
    }

    fun refreshProviderHealth() {
        providerHealth = invoker.healthSnapshot()
    }

    fun checkLibraryNewEpisodes() {
        if (checkingLibraryEpisodes) return
        val watching = bookmarks.filter { it.watchStatus == "WATCHING" }
        if (watching.isEmpty()) {
            showToast("No tenés títulos en 'Viendo' para revisar")
            return
        }
        scope.launch {
            checkingLibraryEpisodes = true
            try {
                val alerts = LibraryEpisodeChecker.checkWatchingBookmarks(
                    bookmarks = bookmarks,
                    watchHistory = watchHistory,
                    episodeProgressLoader = { showKey -> db.getEpisodeProgressForShow(showKey) },
                    providers = registeredProviders,
                    invoker = invoker,
                )
                newEpisodeAlerts = alerts
                if (alerts.isEmpty()) {
                    showToast("Estás al día con todos tus títulos en 'Viendo'")
                } else {
                    showToast("¡${alerts.size} título(s) con nuevos episodios disponibles!")
                }
            } finally {
                checkingLibraryEpisodes = false
            }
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
            NavTab.Extensions -> {
                syncStateFromDb()
                refreshProviderHealth()
            }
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

    fun selectGeneralCatalog() {
        homeLoadJob?.cancel()
        aniListJob?.cancel()
        jkJob?.cancel()
        cinemetaJob?.cancel()
        homeLoading = false
        homeLoadingMore = false
        aniListLoading = false
        jkLoading = false
        cinemetaLoading = false
        selectedProviderName = GENERAL_CATALOG_PROVIDER
        selectedMainPageIndex = 0
        heroIndex = 0
        runCatching { prefs.edit().putString("last_provider", GENERAL_CATALOG_PROVIDER).apply() }
        loadGeneralCatalog(forceRefresh = false)
    }

    fun selectAniListCatalog() {
        homeLoadJob?.cancel()
        generalCatalogJob?.cancel()
        jkJob?.cancel()
        cinemetaJob?.cancel()
        homeLoading = false
        generalLoading = false
        jkLoading = false
        cinemetaLoading = false
        selectedProviderName = ANILIST_CATALOG_PROVIDER
        selectedMainPageIndex = 0
        heroIndex = 0
        runCatching { prefs.edit().putString("last_provider", ANILIST_CATALOG_PROVIDER).apply() }
        if (aniListItems.isEmpty()) {
            loadAniListCatalog(appendNextPage = false)
        }
    }

    fun selectJkDirectoryCatalog() {
        homeLoadJob?.cancel()
        generalCatalogJob?.cancel()
        aniListJob?.cancel()
        cinemetaJob?.cancel()
        homeLoading = false
        generalLoading = false
        aniListLoading = false
        cinemetaLoading = false
        selectedProviderName = JKANIME_DIRECTORY_PROVIDER
        selectedMainPageIndex = 0
        heroIndex = 0
        runCatching { prefs.edit().putString("last_provider", JKANIME_DIRECTORY_PROVIDER).apply() }
        if (jkItems.isEmpty()) {
            loadJkDirectory(appendNextPage = false)
        }
    }

    fun selectCinemetaCatalog() {
        homeLoadJob?.cancel()
        generalCatalogJob?.cancel()
        aniListJob?.cancel()
        jkJob?.cancel()
        homeLoading = false
        generalLoading = false
        aniListLoading = false
        jkLoading = false
        selectedProviderName = CINEMETA_CATALOG_PROVIDER
        selectedMainPageIndex = 0
        heroIndex = 0
        runCatching { prefs.edit().putString("last_provider", CINEMETA_CATALOG_PROVIDER).apply() }
        if (cinemetaItems.isEmpty()) {
            loadCinemetaCatalog(appendNextPage = false)
        }
    }

    fun selectProvider(name: String) {
        generalCatalogJob?.cancel()
        aniListJob?.cancel()
        jkJob?.cancel()
        cinemetaJob?.cancel()
        generalLoading = false
        generalLoadingMore = false
        aniListLoading = false
        jkLoading = false
        cinemetaLoading = false
        selectedProviderName = name
        selectedMainPageIndex = 0
        homePageNumber = 1
        homeHasNext = false
        runCatching { prefs.edit().putString("last_provider", name).apply() }
        heroIndex = 0
        loadHomeForSelectedProvider()
    }

    fun updateCatalogCategoryFilter(category: CatalogCategoryFilter) {
        if (catalogCategoryFilter == category) return
        catalogCategoryFilter = category
        if (isGeneralCatalogSelected) {
            loadGeneralCatalog(forceRefresh = false)
        }
    }

    fun updateCatalogAudioFilter(audio: CatalogAudioFilter) {
        if (catalogAudioFilter == audio) return
        catalogAudioFilter = audio
    }

    fun updateCatalogViewMode(mode: CatalogViewMode) {
        if (catalogViewMode == mode) return
        catalogViewMode = mode
        runCatching { prefs.edit().putString("catalog_view_mode", mode.name).apply() }
    }

    fun cancelGeneralCatalogLoad() {
        generalCatalogJob?.cancel()
        generalCatalogJob = null
        generalLoading = false
        generalLoadingMore = false
    }

    fun updateAniListFilter(filter: AniListCatalogFilter) {
        if (aniListFilter == filter) return
        aniListFilter = filter
        loadAniListCatalog(appendNextPage = false)
    }

    fun loadAniListCatalog(appendNextPage: Boolean = false) {
        if (appendNextPage && (aniListLoading || aniListLoadingMore || !aniListHasNext)) return
        val filter = aniListFilter
        val targetPage = if (appendNextPage) aniListPage + 1 else 1
        aniListJob?.cancel()
        aniListJob = scope.launch {
            if (appendNextPage) {
                aniListLoadingMore = true
            } else {
                aniListLoading = true
                aniListError = null
                aniListPage = 1
            }
            runCatching {
                AniListCatalogClient.fetchPage(filter, page = targetPage, perPage = 30)
            }.onSuccess { res ->
                if (appendNextPage) {
                    val seen = aniListItems.mapTo(HashSet()) { it.id }
                    aniListItems = aniListItems + res.items.filter { seen.add(it.id) }
                } else {
                    aniListItems = res.items
                }
                aniListPage = res.currentPage
                aniListHasNext = res.hasNextPage
                aniListTotal = res.total
                aniListError = null
            }.onFailure { ex ->
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                val msg = ex.message?.takeIf { it.isNotBlank() } ?: "No se pudo consultar AniList"
                if (appendNextPage) {
                    showToast("Error cargando página $targetPage: $msg")
                } else {
                    aniListError = msg
                }
            }
            aniListLoading = false
            aniListLoadingMore = false
        }
    }

    fun pickRandomAniListAnime() {
        if (aniListLoading) return
        val filter = aniListFilter
        scope.launch {
            aniListLoading = true
            runCatching {
                AniListCatalogClient.fetchRandom(filter)
            }.onSuccess { item ->
                if (item != null) {
                    openSourceResolver(
                        title = item.displayTitle,
                        altTitle = item.titleEnglish?.takeIf { !it.equals(item.displayTitle, ignoreCase = true) },
                        coverUrl = item.coverUrl,
                        subtitle = listOfNotNull(
                            item.formatBadgeLabel,
                            item.statusBadgeLabel.takeIf { it.isNotBlank() },
                            item.scoreOutOf10?.let { "★ %.1f".format(it) },
                        ).joinToString(" · "),
                        synopsis = item.cleanDescription,
                    )
                } else {
                    showToast("No se encontraron animes aleatorios con esos filtros")
                }
            }.onFailure { ex ->
                showToast("Error al elegir anime aleatorio: ${ex.message}")
            }
            aniListLoading = false
        }
    }

    fun updateJkFilter(filter: JkDirectoryFilter) {
        if (jkFilter == filter) return
        jkFilter = filter
        loadJkDirectory(appendNextPage = false)
    }

    fun loadJkDirectory(appendNextPage: Boolean = false) {
        if (appendNextPage && (jkLoading || jkLoadingMore || !jkHasNext)) return
        val filter = jkFilter
        val targetPage = if (appendNextPage) jkPage + 1 else 1
        jkJob?.cancel()
        jkJob = scope.launch {
            if (appendNextPage) {
                jkLoadingMore = true
            } else {
                jkLoading = true
                jkError = null
                jkPage = 1
            }
            runCatching {
                JkAnimeDirectoryClient.fetchPage(filter, page = targetPage)
            }.onSuccess { res ->
                if (appendNextPage) {
                    val seen = jkItems.mapTo(HashSet()) { it.url }
                    jkItems = jkItems + res.items.filter { seen.add(it.url) }
                } else {
                    jkItems = res.items
                }
                jkPage = res.currentPage
                jkLastPage = res.lastPage
                jkTotal = res.total
                jkHasNext = res.hasNextPage
                jkError = null
            }.onFailure { ex ->
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                val msg = ex.message?.takeIf { it.isNotBlank() } ?: "No se pudo consultar el directorio de JKAnime"
                if (appendNextPage) {
                    showToast("Error cargando página $targetPage de JKAnime: $msg")
                } else {
                    jkError = msg
                }
            }
            jkLoading = false
            jkLoadingMore = false
        }
    }

    fun pickRandomJkAnime() {
        if (jkLoading) return
        val filter = jkFilter
        val knownLast = jkLastPage.takeIf { it > 0 }
        scope.launch {
            jkLoading = true
            runCatching {
                JkAnimeDirectoryClient.fetchRandom(filter, knownLastPage = knownLast)
            }.onSuccess { item ->
                if (item != null) {
                    openJkDirectoryItem(item)
                } else {
                    showToast("No se encontraron títulos aleatorios con esos filtros en JKAnime")
                }
            }.onFailure { ex ->
                showToast("Error al elegir anime aleatorio en JKAnime: ${ex.message}")
            }
            jkLoading = false
        }
    }

    fun openJkDirectoryItem(item: JkDirectoryItem) {
        val jkProv = registeredProviders.firstOrNull { it.name.equals("JKAnime", ignoreCase = true) }
        if (jkProv != null) {
            openDetails(jkProv.name, item.url, item.title, item.image)
        } else {
            openSourceResolver(
                title = item.title,
                altTitle = null,
                coverUrl = item.image,
                subtitle = listOfNotNull(item.tipo, item.estado).joinToString(" · "),
                synopsis = item.synopsis,
            )
        }
    }

    fun updateCinemetaFilter(filter: CinemetaCatalogFilter) {
        if (cinemetaFilter == filter) return
        cinemetaFilter = filter
        loadCinemetaCatalog(appendNextPage = false)
    }

    fun loadCinemetaCatalog(appendNextPage: Boolean = false) {
        if (appendNextPage && (cinemetaLoading || cinemetaLoadingMore || !cinemetaHasNext)) return
        val filter = cinemetaFilter
        val targetSkip = if (appendNextPage) cinemetaSkip + 50 else 0
        cinemetaJob?.cancel()
        cinemetaJob = scope.launch {
            if (appendNextPage) {
                cinemetaLoadingMore = true
            } else {
                cinemetaLoading = true
                cinemetaError = null
                cinemetaSkip = 0
            }
            runCatching {
                CineSeriesCatalogClient.fetchPage(filter, skip = targetSkip)
            }.onSuccess { res ->
                if (appendNextPage) {
                    val seen = cinemetaItems.mapTo(HashSet()) { it.id }
                    cinemetaItems = cinemetaItems + res.items.filter { seen.add(it.id) }
                } else {
                    cinemetaItems = res.items
                }
                cinemetaSkip = res.skip
                cinemetaHasNext = res.hasNextPage
                cinemetaError = null
            }.onFailure { ex ->
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                val msg = ex.message?.takeIf { it.isNotBlank() } ?: "No se pudo consultar Cine & Series"
                if (appendNextPage) {
                    showToast("Error cargando más títulos: $msg")
                } else {
                    cinemetaError = msg
                }
            }
            cinemetaLoading = false
            cinemetaLoadingMore = false
        }
    }

    fun pickRandomCinemetaItem() {
        if (cinemetaLoading) return
        val filter = cinemetaFilter
        scope.launch {
            cinemetaLoading = true
            runCatching {
                CineSeriesCatalogClient.fetchRandom(filter)
            }.onSuccess { item ->
                if (item != null) {
                    openCinemetaItem(item)
                } else {
                    showToast("No se encontraron títulos aleatorios con esos filtros")
                }
            }.onFailure { ex ->
                showToast("Error al elegir título aleatorio: ${ex.message}")
            }
            cinemetaLoading = false
        }
    }

    fun openCinemetaItem(item: CinemetaItem) {
        val cat = if (item.type.equals("series", ignoreCase = true)) {
            CatalogCategoryFilter.SERIES
        } else {
            CatalogCategoryFilter.MOVIES
        }
        openSourceResolver(
            title = item.name,
            altTitle = null,
            coverUrl = item.posterUrl,
            subtitle = listOfNotNull(
                item.typeBadgeLabel,
                item.releaseInfo?.takeIf { it.isNotBlank() },
                item.scoreOutOf10?.let { "★ %.1f".format(it) },
            ).joinToString(" · "),
            synopsis = item.description,
            mediaCategory = cat,
        )
    }

    fun openSourceResolver(
        title: String,
        altTitle: String? = null,
        coverUrl: String? = null,
        subtitle: String = "",
        synopsis: String? = null,
        mediaCategory: CatalogCategoryFilter = CatalogCategoryFilter.ANIME,
    ) {
        sourceResolverJob?.cancel()
        val cleanPrimary = title.trim()
        val cleanAlt = altTitle?.trim()?.takeIf { it.isNotBlank() && !it.equals(cleanPrimary, ignoreCase = true) }

        val targetProviders = registeredProviders.filter { api ->
            if (api.mainUrl.equals("NONE", ignoreCase = true) || invoker.isNonSearchable(api.name) || isLiveTvProvider(api)) {
                return@filter false
            }
            val types = api.supportedTypes
            val normName = normalizeCatalogText(api.name)
            when (mediaCategory) {
                CatalogCategoryFilter.MOVIES -> {
                    types.isEmpty() ||
                        types.any { it == TvType.Movie || it == TvType.AnimeMovie || it == TvType.Documentary } ||
                        normName.contains("cuevana") || normName.contains("cine") || normName.contains("pelis") || normName.contains("sololatino")
                }
                CatalogCategoryFilter.SERIES -> {
                    types.isEmpty() ||
                        types.any { it == TvType.TvSeries || it == TvType.AsianDrama || it == TvType.Cartoon } ||
                        normName.contains("cuevana") || normName.contains("series") || normName.contains("dorama") || normName.contains("sololatino")
                }
                else -> {
                    types.isEmpty() ||
                        types.any { it == TvType.Anime || it == TvType.AnimeMovie || it == TvType.OVA } ||
                        normName.contains("anime") || normName.contains("donghua") ||
                        normName.contains("cuevana") || normName.contains("sololatino")
                }
            }
        }.sortedByDescending { api ->
            val normName = normalizeCatalogText(api.name)
            when (mediaCategory) {
                CatalogCategoryFilter.MOVIES, CatalogCategoryFilter.SERIES -> when {
                    normName.contains("cuevana") || normName.contains("sololatino") ||
                        normName.contains("cinecalidad") || normName.contains("pelisplus") -> 10
                    normName.contains("seriesflix") || normName.contains("lamovie") || normName.contains("allcalidad") -> 6
                    else -> 0
                }
                else -> when {
                    normName.contains("animejl") || normName.contains("jkanime") ||
                        normName.contains("animeav1") || normName.contains("latanime") -> 10
                    normName.contains("tioanime") || normName.contains("monos") -> 5
                    else -> 0
                }
            }
        }

        if (targetProviders.isEmpty()) {
            activeSourceResolver = SourceResolverSession(
                title = cleanPrimary,
                altTitle = cleanAlt,
                coverUrl = coverUrl,
                subtitle = subtitle,
                synopsis = synopsis,
                searching = false,
                completedProviders = 0,
                totalProviders = 0,
                groups = emptyList(),
            )
            return
        }

        activeSourceResolver = SourceResolverSession(
            title = cleanPrimary,
            altTitle = cleanAlt,
            coverUrl = coverUrl,
            subtitle = subtitle,
            synopsis = synopsis,
            searching = true,
            completedProviders = 0,
            totalProviders = targetProviders.size,
            groups = emptyList(),
        )

        sourceResolverJob = scope.launch {
            val semaphore = Semaphore(8)
            val completionOrder = AtomicInteger(0)
            val collected = java.util.Collections.synchronizedList(mutableListOf<ProviderSearchGroup>())
            try {
                coroutineScope {
                    targetProviders.forEach { api ->
                        launch {
                            var res = semaphore.withPermit { invoker.search(api, cleanPrimary) }
                            val primaryEmpty = res !is PluginCallResult.Success || res.data.isEmpty()
                            if (primaryEmpty && cleanAlt != null) {
                                val altRes = semaphore.withPermit { invoker.search(api, cleanAlt) }
                                if (altRes is PluginCallResult.Success && altRes.data.isNotEmpty()) {
                                    res = altRes
                                }
                            }
                            val order = completionOrder.incrementAndGet()
                            val group = when (res) {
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
                            collected.add(group)
                            val snapshot = synchronized(collected) { collected.sortedBy { it.completedOrder } }
                            activeSourceResolver = activeSourceResolver?.copy(
                                completedProviders = order,
                                groups = snapshot,
                            )
                        }
                    }
                }
            } finally {
                activeSourceResolver = activeSourceResolver?.copy(searching = false)
            }
        }
    }

    fun closeSourceResolver() {
        sourceResolverJob?.cancel()
        sourceResolverJob = null
        activeSourceResolver = null
    }

    fun openInFullSearch(query: String) {
        closeSourceResolver()
        searchTypeFilter = "ANIME"
        navigateToTab(NavTab.Search)
        executeSearch(query)
    }

    fun loadGeneralCatalog(forceRefresh: Boolean = false, appendNextPage: Boolean = false) {
        val category = catalogCategoryFilter
        val cacheKey = category.name

        if (!forceRefresh && !appendNextPage) {
            val cached = generalCache[cacheKey]
            if (cached != null && cached.second.isNotEmpty()) {
                generalCatalogJob?.cancel()
                generalPageNumber = cached.first
                generalSections = cached.second
                generalLoading = false
                generalLoadingMore = false
                generalHasNext = cached.second.any { it.hasNext }
                return
            }
        }

        val candidates = registeredProviders
            .filter { providerMatchesCategory(it, category) && !invoker.breaker.isOpen(it.name) }
            .sortedByDescending { api ->
                val lang = normalizeCatalogText(api.lang)
                if (lang in setOf("es", "mx", "la", "ar")) 10 else 0
            }
            .take(16)

        generalCatalogJob?.cancel()
        if (candidates.isEmpty()) {
            if (!appendNextPage) {
                generalSections = emptyList()
                generalPageNumber = 1
            }
            generalLoading = false
            generalLoadingMore = false
            generalCompletedCount = 0
            generalTotalCount = 0
            generalHasNext = false
            return
        }

        val targetPage = if (appendNextPage) generalPageNumber + 1 else 1
        generalCatalogJob = scope.launch {
            if (appendNextPage) {
                generalLoadingMore = true
            } else {
                generalLoading = true
                generalSections = emptyList()
                generalPageNumber = 1
            }
            generalCompletedCount = 0
            generalTotalCount = candidates.size

            val accumulator = if (appendNextPage) {
                generalSections.associateBy { "${it.providerName}::${it.sectionName}" }.toMutableMap()
            } else {
                linkedMapOf()
            }
            val semaphore = Semaphore(6)
            var anyAdded = false

            try {
                coroutineScope {
                    candidates.forEach { api ->
                        launch {
                            val bestMp = pickBestSectionForProvider(api, category, CatalogAudioFilter.ALL)
                            val res = semaphore.withPermit {
                                invoker.invoke(api.name, "generalCatalog(p=$targetPage)", customTimeoutMs = 12_000L) {
                                    val req = if (bestMp != null) {
                                        MainPageRequest(bestMp.name, bestMp.data, bestMp.horizontalImages)
                                    } else {
                                        MainPageRequest("", api.mainUrl, false)
                                    }
                                    api.getMainPage(targetPage, req)
                                }
                            }
                            generalCompletedCount += 1
                            if (res is PluginCallResult.Success) {
                                val resp = res.data
                                val lists = resp?.items.orEmpty()
                                synchronized(accumulator) {
                                    for (list in lists) {
                                        if (list.list.isEmpty()) continue
                                        val secName = list.name.ifBlank { bestMp?.name ?: "Catálogo" }
                                        val key = "${api.name}::$secName"
                                        val existing = accumulator[key]
                                        if (existing != null) {
                                            val seen = existing.items.mapTo(HashSet()) { it.url }
                                            val fresh = list.list.filter { seen.add(it.url) }
                                            if (fresh.isNotEmpty()) anyAdded = true
                                            accumulator[key] = existing.copy(
                                                items = existing.items + fresh,
                                                hasNext = resp?.hasNext ?: (fresh.isNotEmpty()),
                                            )
                                        } else {
                                            val seen = HashSet<String>()
                                            val unique = list.list.filter { seen.add(it.url) }
                                            if (unique.isNotEmpty()) {
                                                anyAdded = true
                                                accumulator[key] = GeneralCatalogSection(
                                                    providerName = api.name,
                                                    sectionName = secName,
                                                    items = unique,
                                                    hasNext = resp?.hasNext ?: true,
                                                )
                                            }
                                        }
                                    }
                                    generalSections = accumulator.values.toList()
                                }
                            }
                        }
                    }
                }
                if (appendNextPage && anyAdded) {
                    generalPageNumber = targetPage
                } else if (!appendNextPage) {
                    generalPageNumber = 1
                }
                generalHasNext = if (appendNextPage) {
                    anyAdded && generalSections.any { it.hasNext }
                } else {
                    generalSections.any { it.hasNext }
                }
                if (generalSections.isNotEmpty()) {
                    generalCache[cacheKey] = generalPageNumber to generalSections
                }
            } finally {
                generalLoading = false
                generalLoadingMore = false
            }
        }
    }

    fun selectHomeSection(index: Int) {
        selectedMainPageIndex = index
        homePageNumber = 1
        homeHasNext = false
        heroIndex = 0
        loadHomeForSelectedProvider(sectionIndex = index)
    }

    fun loadHomeForSelectedProvider(sectionIndex: Int? = null) {
        if (isAniListCatalogSelected) {
            loadAniListCatalog(appendNextPage = false)
            return
        }
        if (isJkDirectorySelected) {
            loadJkDirectory(appendNextPage = false)
            return
        }
        if (isCinemetaCatalogSelected) {
            loadCinemetaCatalog(appendNextPage = false)
            return
        }
        if (isGeneralCatalogSelected) {
            loadGeneralCatalog(forceRefresh = true)
            return
        }
        val prov = registeredProviders.firstOrNull { it.name == selectedProviderName }
            ?: registeredProviders.firstOrNull()?.also { selectedProviderName = it.name }
        if (prov == null) {
            homeResponse = null
            homeError = null
            homePageNumber = 1
            homeHasNext = false
            return
        }
        val section = sectionIndex?.let { prov.mainPage.getOrNull(it) }
        homeLoadJob?.cancel()
        homeLoadJob = scope.launch {
            homeLoading = true
            homeLoadingMore = false
            homeError = null
            homePageNumber = 1
            val res = if (section != null) {
                invoker.getMainPage(prov, 1, section.name, section.data)
            } else {
                invoker.getMainPage(prov, 1)
            }
            when (res) {
                is PluginCallResult.Success -> {
                    homeResponse = res.data
                    homeHasNext = res.data?.hasNext == true ||
                        (res.data?.items?.any { it.list.isNotEmpty() } == true)
                    heroIndex = 0
                }
                is PluginCallResult.Failure -> {
                    homeError = res.errorMessage
                    homeHasNext = false
                }
            }
            homeLoading = false
        }
    }

    fun loadMoreHomePage() {
        if (isAniListCatalogSelected) {
            loadAniListCatalog(appendNextPage = true)
            return
        }
        if (isJkDirectorySelected) {
            loadJkDirectory(appendNextPage = true)
            return
        }
        if (isCinemetaCatalogSelected) {
            loadCinemetaCatalog(appendNextPage = true)
            return
        }
        if (isGeneralCatalogSelected) {
            if (!generalLoading && !generalLoadingMore && generalHasNext) {
                loadGeneralCatalog(forceRefresh = true, appendNextPage = true)
            }
            return
        }
        if (homeLoading || homeLoadingMore || !homeHasNext) return
        val prov = registeredProviders.firstOrNull { it.name == selectedProviderName } ?: return
        val section = prov.mainPage.getOrNull(selectedMainPageIndex) ?: prov.mainPage.firstOrNull()
        val nextPage = homePageNumber + 1
        scope.launch {
            homeLoadingMore = true
            val res = if (section != null) {
                invoker.getMainPage(prov, nextPage, section.name, section.data)
            } else {
                invoker.getMainPage(prov, nextPage)
            }
            when (res) {
                is PluginCallResult.Success -> {
                    val (merged, added) = mergeHomePageResponses(homeResponse, res.data)
                    if (added > 0) {
                        homeResponse = merged
                        homePageNumber = nextPage
                        homeHasNext = res.data?.hasNext != false
                    } else {
                        homeHasNext = false
                        showToast("No hay más títulos en esta sección")
                    }
                }
                is PluginCallResult.Failure -> {
                    showToast("No se pudo cargar la página $nextPage: ${res.errorMessage}")
                }
            }
            homeLoadingMore = false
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

    fun prefetchNextEpisode(api: MainAPI, episode: Episode) {
        if (episode.data.isBlank()) return
        episodePrefetchCache.prefetchIfNeeded(scope, invoker, api, episode.data)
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

        val prefetched = episodePrefetchCache.consume(api.name, episode.data)
        if (prefetched != null && prefetched.links.isNotEmpty()) {
            val sortedLinks = sortExtractedLinks(prefetched.links, preferredSourceName)
            val route = ScreenRoute.Player(
                title = title,
                episodeLabel = epLabel,
                providerName = api.name,
                showUrl = showUrl,
                posterUrl = posterUrl,
                linksFlow = MutableStateFlow(sortedLinks),
                subsFlow = MutableStateFlow(prefetched.subs),
                isExtractingFlow = MutableStateFlow(false),
                episodeDataUrl = episode.data,
                preferredSourceName = preferredSourceName,
                episodeList = canonicalEps,
                currentEpisodeIndex = epIdx,
                startPositionMs = startPositionMs.coerceAtLeast(0L),
            )
            val current = backStack.lastOrNull()
            if (replacePlayer && current is ScreenRoute.Player) {
                backStack[backStack.lastIndex] = route
            } else {
                backStack.add(route)
            }
            linkExtractionBusy = false
            return
        }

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
                        generalCache.clear()
                        syncStateFromDb()
                        if (selectedProviderName == null && registeredProviders.isNotEmpty()) {
                            selectedProviderName = GENERAL_CATALOG_PROVIDER
                            loadGeneralCatalog(forceRefresh = true)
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
                generalCache.clear()
                syncStateFromDb()
                if (selectedProviderName == null && registeredProviders.isNotEmpty()) {
                    selectedProviderName = GENERAL_CATALOG_PROVIDER
                    loadGeneralCatalog(forceRefresh = true)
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
            generalCache.clear()
            syncStateFromDb()
        }
    }

    fun uninstallPlugin(internalName: String) {
        scope.launch {
            pluginManager.uninstallPlugin(internalName)
            generalCache.clear()
            syncStateFromDb()
            showToast("Extensión desinstalada")
        }
    }

    fun importLocalCs3(file: File) {
        scope.launch {
            runCatching { pluginManager.importLocalCs3(file) }
                .onSuccess {
                    generalCache.clear()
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

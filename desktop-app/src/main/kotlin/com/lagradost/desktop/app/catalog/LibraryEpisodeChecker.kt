package com.lagradost.desktop.app.catalog

import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.desktop.runtime.PluginCallResult
import com.lagradost.desktop.runtime.SafePluginInvoker
import com.lagradost.desktop.storage.BookmarkRecord
import com.lagradost.desktop.storage.EpisodeProgressRecord
import com.lagradost.desktop.storage.WatchHistoryRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class NewEpisodeAlert(
    val bookmarkUrl: String,
    val latestEpisodeNumber: Int,
    val watchedEpisodeNumber: Int,
    val newEpisodesCount: Int,
    val latestEpisodeName: String?,
)

internal fun computeNewEpisodeAlert(
    bookmarkUrl: String,
    episodeNumbers: List<Int>,
    latestEpisodeName: String?,
    watchedMaxEpisode: Int,
): NewEpisodeAlert? {
    if (watchedMaxEpisode <= 0) return null
    val maxEp = episodeNumbers.maxOrNull() ?: return null
    if (maxEp <= watchedMaxEpisode) return null
    return NewEpisodeAlert(
        bookmarkUrl = bookmarkUrl,
        latestEpisodeNumber = maxEp,
        watchedEpisodeNumber = watchedMaxEpisode,
        newEpisodesCount = maxEp - watchedMaxEpisode,
        latestEpisodeName = latestEpisodeName,
    )
}

/**
 * Checks WATCHING library bookmarks against their providers for newly released episodes.
 */
object LibraryEpisodeChecker {
    suspend fun checkWatchingBookmarks(
        bookmarks: List<BookmarkRecord>,
        watchHistory: List<WatchHistoryRecord>,
        episodeProgressLoader: (String) -> Map<String, EpisodeProgressRecord>,
        providers: List<MainAPI>,
        invoker: SafePluginInvoker,
    ): Map<String, NewEpisodeAlert> = withContext(Dispatchers.IO) {
        val watching = bookmarks.filter { it.watchStatus == "WATCHING" }.take(20)
        if (watching.isEmpty()) return@withContext emptyMap()

        val semaphore = Semaphore(4)
        coroutineScope {
            watching.map { bm ->
                async {
                    semaphore.withPermit {
                        val api = providers.firstOrNull { it.name == bm.providerName }
                            ?: providers.firstOrNull { it.name.equals(bm.providerName, ignoreCase = true) }
                            ?: return@withPermit null

                        val historyEpisode = watchHistory
                            .firstOrNull { it.url == bm.url && it.providerName == bm.providerName }
                            ?.episodeNumber ?: 0
                        val progressEpisode = episodeProgressLoader("${bm.providerName}::${bm.url}")
                            .values
                            .mapNotNull { it.episodeNumber }
                            .maxOrNull() ?: 0
                        val watchedMaxEpisode = maxOf(historyEpisode, progressEpisode)
                        if (watchedMaxEpisode <= 0) return@withPermit null

                        val res = invoker.invoke(
                            providerName = api.name,
                            operation = "checkEpisodes",
                            customTimeoutMs = 10_000L,
                        ) {
                            api.load(bm.url)
                        }
                        if (res !is PluginCallResult.Success) return@withPermit null

                        val episodes: List<Episode> = when (val loadResp = res.data) {
                            is TvSeriesLoadResponse -> loadResp.episodes
                            is AnimeLoadResponse -> loadResp.episodes.values.flatten()
                            else -> emptyList()
                        }
                        val numbered = episodes.mapNotNull { ep -> ep.episode?.let { num -> num to ep.name } }
                        val episodeNumbers = numbered.map { it.first }
                        val maxEp = episodeNumbers.maxOrNull() ?: return@withPermit null
                        val latestName = numbered
                            .lastOrNull { it.first == maxEp && !it.second.isNullOrBlank() }?.second
                            ?: numbered.lastOrNull { it.first == maxEp }?.second

                        computeNewEpisodeAlert(
                            bookmarkUrl = bm.url,
                            episodeNumbers = episodeNumbers,
                            latestEpisodeName = latestName,
                            watchedMaxEpisode = watchedMaxEpisode,
                        )?.let { bm.url to it }
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
    }
}

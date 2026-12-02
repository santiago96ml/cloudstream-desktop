package com.lagradost.desktop.runtime

import android.util.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

sealed class PluginCallResult<out T> {
    data class Success<T>(val data: T, val elapsedMs: Long) : PluginCallResult<T>()
    data class Failure(val errorMessage: String, val circuitOpen: Boolean = false) : PluginCallResult<Nothing>()
}

data class ProviderHealthStats(
    val providerName: String,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastLatencyMs: Long? = null,
    val avgLatencyMs: Long? = null,
    val lastError: String? = null,
    val circuitOpen: Boolean = false,
) {
    val statusLabel: String
        get() = when {
            circuitOpen || (failureCount > 0 && successCount == 0) -> "Caído"
            (avgLatencyMs ?: 0L) >= 4_500L -> "Lento"
            else -> "OK"
        }
}

/**
 * Per-provider circuit breaker preventing misbehaving plugins from stalling or crashing the UI.
 */
class PluginCircuitBreaker(
    private val failureThreshold: Int = 5,
    private val cooldownMs: Long = 60_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    data class CircuitState(
        val consecutiveFailures: Int = 0,
        val openedAtMs: Long? = null,
        val lastError: String? = null,
    )

    private val states = ConcurrentHashMap<String, CircuitState>()

    fun isOpen(providerKey: String): Boolean {
        val s = states[providerKey] ?: return false
        val openedAt = s.openedAtMs ?: return false
        val elapsed = clockMs() - openedAt
        if (elapsed >= cooldownMs) {
            // Half-open recovery
            states[providerKey] = s.copy(openedAtMs = null, consecutiveFailures = (failureThreshold - 1).coerceAtLeast(0))
            return false
        }
        return true
    }

    fun recordSuccess(providerKey: String) {
        states.remove(providerKey)
    }

    fun recordFailure(providerKey: String, message: String) {
        states.compute(providerKey) { _, prev ->
            val nextCount = (prev?.consecutiveFailures ?: 0) + 1
            val openedAt = if (nextCount >= failureThreshold) clockMs() else prev?.openedAtMs
            CircuitState(
                consecutiveFailures = nextCount,
                openedAtMs = openedAt,
                lastError = message,
            )
        }
    }

    fun stateOf(providerKey: String): CircuitState? = states[providerKey]
    fun reset(providerKey: String) { states.remove(providerKey) }
}

/**
 * Executes provider calls with coroutine timeout, exception firewalling, and circuit breaker protection.
 */
class SafePluginInvoker(
    val breaker: PluginCircuitBreaker = PluginCircuitBreaker(),
    private val timeoutMs: Long = 20_000L,
) {
    companion object {
        private const val TAG = "SafePluginInvoker"
    }

    @Volatile
    var searchTimeoutMs: Long = 8_000L

    private val nonSearchableProviders = ConcurrentHashMap.newKeySet<String>()
    private val healthStats = ConcurrentHashMap<String, ProviderHealthStats>()

    fun isNonSearchable(providerName: String): Boolean = providerName in nonSearchableProviders

    fun healthSnapshot(): Map<String, ProviderHealthStats> =
        healthStats.entries.associate { (k, v) ->
            k to v.copy(circuitOpen = breaker.isOpen(k))
        }

    fun resetHealth(providerName: String) {
        healthStats.remove(providerName)
        breaker.reset(providerName)
    }

    private fun recordHealthSuccess(providerName: String, elapsedMs: Long) {
        healthStats.compute(providerName) { _, prev ->
            val nextSuccess = (prev?.successCount ?: 0) + 1
            val nextAvg = prev?.avgLatencyMs?.let { prevAvg ->
                (prevAvg * prev.successCount + elapsedMs) / nextSuccess
            } ?: elapsedMs
            ProviderHealthStats(
                providerName = providerName,
                successCount = nextSuccess,
                failureCount = prev?.failureCount ?: 0,
                lastLatencyMs = elapsedMs,
                avgLatencyMs = nextAvg,
                lastError = null,
                circuitOpen = false,
            )
        }
    }

    private fun recordHealthFailure(providerName: String, errorMessage: String, circuitOpen: Boolean) {
        healthStats.compute(providerName) { _, prev ->
            ProviderHealthStats(
                providerName = providerName,
                successCount = prev?.successCount ?: 0,
                failureCount = (prev?.failureCount ?: 0) + 1,
                lastLatencyMs = prev?.lastLatencyMs,
                avgLatencyMs = prev?.avgLatencyMs,
                lastError = errorMessage,
                circuitOpen = circuitOpen,
            )
        }
    }

    suspend fun <T> invoke(
        providerName: String,
        operation: String,
        customTimeoutMs: Long = timeoutMs,
        block: suspend () -> T,
    ): PluginCallResult<T> = executeGuarded(
        providerName = providerName,
        operation = operation,
        timeoutLabelMs = customTimeoutMs,
        applyTimeout = true,
        block = block,
    )

    private suspend fun <T> executeGuarded(
        providerName: String,
        operation: String,
        timeoutLabelMs: Long,
        applyTimeout: Boolean,
        block: suspend () -> T,
    ): PluginCallResult<T> {
        if (breaker.isOpen(providerName)) {
            return PluginCallResult.Failure(
                errorMessage = "Proveedor '$providerName' en pausa temporal tras múltiples errores consecutivos.",
                circuitOpen = true,
            )
        }
        val start = System.currentTimeMillis()
        return try {
            val value = if (applyTimeout) {
                withTimeout(timeoutLabelMs) {
                    withContext(Dispatchers.IO) { block() }
                }
            } else {
                withContext(Dispatchers.IO) { block() }
            }
            val elapsedMs = System.currentTimeMillis() - start
            breaker.recordSuccess(providerName)
            recordHealthSuccess(providerName, elapsedMs)
            PluginCallResult.Success(value, elapsedMs)
        } catch (_: TimeoutCancellationException) {
            val msg = "Tiempo de espera agotado (${timeoutLabelMs / 1000}s)"
            Log.w(TAG, "[$providerName::$operation] $msg")
            breaker.recordFailure(providerName, msg)
            val open = breaker.isOpen(providerName)
            recordHealthFailure(providerName, msg, open)
            PluginCallResult.Failure(errorMessage = msg, circuitOpen = open)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val msg = t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName
            if (t is ErrorLoadingException) {
                Log.w(TAG, "[$providerName::$operation] $msg")
            } else {
                Log.e(TAG, "[$providerName::$operation] $msg", t)
            }
            breaker.recordFailure(providerName, msg)
            val open = breaker.isOpen(providerName)
            recordHealthFailure(providerName, msg, open)
            PluginCallResult.Failure(errorMessage = msg, circuitOpen = open)
        }
    }

    suspend fun getMainPage(
        api: MainAPI,
        page: Int = 1,
        requestName: String? = null,
        requestData: String? = null,
    ): PluginCallResult<HomePageResponse?> = invoke(api.name, "getMainPage(p=$page)") {
        if (requestName != null && requestData != null) {
            api.getMainPage(page, MainPageRequest(requestName, requestData, false))
        } else {
            val pages = api.mainPage.take(4)
            if (pages.isEmpty()) {
                api.getMainPage(page, MainPageRequest("", api.mainUrl, false))
            } else {
                var lastResp: HomePageResponse? = null
                for (mp in pages) {
                    val candidate = runCatching {
                        api.getMainPage(page, MainPageRequest(mp.name, mp.data, false))
                    }.getOrNull()
                    if (candidate != null) {
                        lastResp = candidate
                        if (candidate.items.any { it.list.isNotEmpty() }) {
                            return@invoke candidate
                        }
                    }
                }
                lastResp ?: api.getMainPage(page, MainPageRequest(pages.first().name, pages.first().data, false))
            }
        }
    }

    suspend fun search(api: MainAPI, query: String): PluginCallResult<List<SearchResponse>> {
        if (api.mainUrl.equals("NONE", ignoreCase = true) || isNonSearchable(api.name)) {
            return PluginCallResult.Success(emptyList(), 0L)
        }
        return invoke(api.name, "search($query)", customTimeoutMs = searchTimeoutMs) {
            try {
                val listResp = api.search(query, 1)
                if (listResp != null && listResp.items.isNotEmpty()) {
                    listResp.items
                } else {
                    @Suppress("DEPRECATION")
                    api.search(query) ?: emptyList()
                }
            } catch (_: NotImplementedError) {
                nonSearchableProviders.add(api.name)
                emptyList()
            }
        }
    }

    suspend fun load(api: MainAPI, url: String): PluginCallResult<LoadResponse?> =
        invoke(api.name, "load") {
            api.load(url)
        }

    suspend fun loadLinks(
        api: MainAPI,
        data: String,
        isCasting: Boolean = false,
    ): PluginCallResult<Pair<List<ExtractorLink>, List<SubtitleFile>>> =
        collectLinks(
            api = api,
            data = data,
            isCasting = isCasting,
            operation = "loadLinks",
            customTimeoutMs = timeoutMs,
            deduplicateByUrl = false,
        )

    /**
     * Streams extracted links and subtitles immediately as each unique URL arrives
     * while collecting the complete deduplicated lists until extraction finishes.
     */
    suspend fun loadLinksStreaming(
        api: MainAPI,
        data: String,
        isCasting: Boolean = false,
        onLinkFound: (ExtractorLink) -> Unit,
        onSubtitleFound: (SubtitleFile) -> Unit,
    ): PluginCallResult<Pair<List<ExtractorLink>, List<SubtitleFile>>> =
        collectLinks(
            api = api,
            data = data,
            isCasting = isCasting,
            operation = "loadLinksStreaming",
            customTimeoutMs = 25_000L,
            deduplicateByUrl = true,
            onLinkFound = onLinkFound,
            onSubtitleFound = onSubtitleFound,
        )

    private suspend fun collectLinks(
        api: MainAPI,
        data: String,
        isCasting: Boolean,
        operation: String,
        customTimeoutMs: Long,
        deduplicateByUrl: Boolean,
        onLinkFound: ((ExtractorLink) -> Unit)? = null,
        onSubtitleFound: ((SubtitleFile) -> Unit)? = null,
    ): PluginCallResult<Pair<List<ExtractorLink>, List<SubtitleFile>>> =
        executeGuarded(
            providerName = api.name,
            operation = operation,
            timeoutLabelMs = customTimeoutMs,
            applyTimeout = false,
        ) {
            val linkLock = Any()
            val subLock = Any()
            val seenLinkUrls = HashSet<String>()
            val seenSubUrls = HashSet<String>()
            val links = mutableListOf<ExtractorLink>()
            val subs = mutableListOf<SubtitleFile>()
            try {
                withTimeout(customTimeoutMs) {
                    api.loadLinks(
                        data = data,
                        isCasting = isCasting,
                        subtitleCallback = { sub ->
                            val accepted = synchronized(subLock) {
                                val unique = !deduplicateByUrl || (sub.url.isNotBlank() && seenSubUrls.add(sub.url))
                                if (unique) subs.add(sub)
                                unique
                            }
                            if (accepted) onSubtitleFound?.invoke(sub)
                        },
                        callback = { link ->
                            val accepted = synchronized(linkLock) {
                                val unique = !deduplicateByUrl || (link.url.isNotBlank() && seenLinkUrls.add(link.url))
                                if (unique) links.add(link)
                                unique
                            }
                            if (accepted) onLinkFound?.invoke(link)
                        },
                    )
                }
            } catch (tce: TimeoutCancellationException) {
                val collectedCount = synchronized(linkLock) { links.size }
                if (collectedCount == 0) {
                    throw tce
                }
                Log.w(
                    TAG,
                    "[${api.name}::$operation] Tiempo parcial (${customTimeoutMs / 1000}s) con $collectedCount enlaces recolectados"
                )
            }
            val finalLinks = synchronized(linkLock) { links.toList() }
            val finalSubs = synchronized(subLock) { subs.toList() }
            finalLinks to finalSubs
        }
}

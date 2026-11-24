package com.lagradost.desktop.runtime

import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.desktop.storage.DatabaseManager
import com.lagradost.desktop.storage.DesktopPaths
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RealCs3CompatibilityTest {
    @Test
    fun `circuit breaker opens after threshold and recovers after cooldown`() {
        var now = 1_000L
        val breaker = PluginCircuitBreaker(failureThreshold = 3, cooldownMs = 5_000L) { now }
        assertFalse(breaker.isOpen("TestProvider"))
        breaker.recordFailure("TestProvider", "err1")
        breaker.recordFailure("TestProvider", "err2")
        assertFalse(breaker.isOpen("TestProvider"))
        breaker.recordFailure("TestProvider", "err3")
        assertTrue(breaker.isOpen("TestProvider"))

        now += 6_000L
        assertFalse(breaker.isOpen("TestProvider"))
        breaker.recordSuccess("TestProvider")
        assertEquals(null, breaker.stateOf("TestProvider"))
    }

    @Test
    fun `search handles NotImplementedError gracefully without tripping circuit breaker`() = runBlocking {
        val invoker = SafePluginInvoker()
        val catalogOnly = object : MainAPI() {
            override var name = "CatalogOnlyStub"
            override var mainUrl = "https://example.org"
        }

        val first = invoker.search(catalogOnly, "black clover")
        assertTrue(first is PluginCallResult.Success)
        assertTrue(first.data.isEmpty())
        assertTrue(invoker.isNonSearchable("CatalogOnlyStub"))
        assertEquals(null, invoker.breaker.stateOf("CatalogOnlyStub"))

        val second = invoker.search(catalogOnly, "black clover")
        assertTrue(second is PluginCallResult.Success)
        assertTrue(second.data.isEmpty())
        assertEquals(0L, second.elapsedMs)
    }

    @Test
    fun `live strr repo resolves converts real cs3 plugins and executes home and search`(@TempDir tmp: File) = runBlocking {
        DesktopPaths.overrideRootForTesting(tmp)
        RuntimeLogBuffer.clear()
        DesktopNetworkInit.initialize()
        val db = DatabaseManager(File(tmp, "test.db"))
        val manager = DesktopPluginManager(db)
        val invoker = SafePluginInvoker()

        try {
            val fetched = RepositoryService.fetchRepository("strr")
            assertNotNull(fetched, "Repository shortcode 'strr' must resolve")
            println("=== LIVE REPO: ${fetched.manifest.name} (${fetched.resolvedUrl}) plugins=${fetched.plugins.size} ===")
            assertTrue(fetched.plugins.isNotEmpty(), "Expected Latino plugins in 'strr' repository")

            val activePlugins = fetched.plugins.filter { it.status == 1 && it.url.endsWith(".cs3", ignoreCase = true) }
            // Pick diverse real Latino providers from the repo
            val preferredOrder = listOf("Cuevana", "SoloLatino", "AnimeAV1", "TioAnime", "JKAnime", "Pelispedia")
            val candidates = mutableListOf<RepoSitePlugin>()
            for (pref in preferredOrder) {
                activePlugins.firstOrNull { it.name.contains(pref, ignoreCase = true) }?.let {
                    if (candidates.none { c -> c.effectiveInternalName() == it.effectiveInternalName() }) {
                        candidates += it
                    }
                }
            }
            for (p in activePlugins) {
                if (candidates.size >= 4) break
                if (candidates.none { c -> c.effectiveInternalName() == p.effectiveInternalName() }) {
                    candidates += p
                }
            }

            assertTrue(candidates.isNotEmpty(), "Expected active .cs3 plugins")
            var loadedCount = 0
            var workingProviders = 0

            for (site in candidates.take(4)) {
                println("Installing & loading: ${site.name} (${site.language}) -> ${site.url}")
                val rec = manager.installFromRepo(fetched.resolvedUrl, site, autoLoad = true)
                assertTrue(File(rec.filePath).isFile)
                loadedCount++
            }
            assertTrue(loadedCount >= 2, "Expected at least 2 real .cs3 plugins loaded")

            val providers: List<MainAPI> = manager.providers.value
            println("=== REGISTERED PROVIDERS (${providers.size}): ${providers.map { it.name }} ===")
            assertTrue(providers.isNotEmpty(), "Expected registered MainAPI providers from .cs3 files")

            for (api in providers) {
                val homeRes = invoker.getMainPage(api, 1)
                val searchRes = invoker.search(api, "Batman")
                val homeCount = (homeRes as? PluginCallResult.Success)?.data?.items?.sumOf { it.list.size } ?: 0
                val searchItems = (searchRes as? PluginCallResult.Success<List<SearchResponse>>)?.data.orEmpty()
                val searchCount = searchItems.size
                println("Provider [${api.name}]: homeItems=$homeCount (${homeRes::class.simpleName}), search('Batman')=$searchCount (${searchRes::class.simpleName})")
                if (homeCount > 0 || searchCount > 0) {
                    workingProviders++
                }
                if (searchItems.isNotEmpty()) {
                    val sample = searchItems.first()
                    val loadRes = invoker.load(api, sample.url)
                    println("  sample load('${sample.name}'): ${loadRes::class.simpleName}")
                }
                if (homeRes is PluginCallResult.Failure) println("  home failure: ${homeRes.errorMessage}")
                if (searchRes is PluginCallResult.Failure) println("  search failure: ${searchRes.errorMessage}")
            }

            // Ensure no missing stub class or fatal linkage errors occurred during live plugin execution
            val stubErrors = RuntimeLogBuffer.entries.value.filter {
                it.message.contains("NoClassDefFoundError") || it.message.contains("NoSuchMethodError")
            }
            if (stubErrors.isNotEmpty()) {
                println("=== MISSING STUBS DETECTED ===")
                stubErrors.forEach { println(it.formatted()) }
            }
            assertTrue(stubErrors.isEmpty(), "Expected 0 NoClassDefFoundError/NoSuchMethodError in real plugins, saw: ${stubErrors.map { it.message }}")
            assertTrue(workingProviders >= 1, "Expected at least 1 real Latino provider returning live results/home items")
        } finally {
            manager.getLoadedHandles().forEach { manager.unloadPlugin(it.internalName) }
            db.close()
            DesktopNetworkInit.shutdown()
            DesktopPaths.overrideRootForTesting(null)
        }
    }
}

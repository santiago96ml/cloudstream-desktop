@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.lagradost.desktop.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import android.content.Context
import android.content.DesktopContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.utils.extractorApis
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.NavTab
import com.lagradost.desktop.app.state.ScreenRoute
import com.lagradost.desktop.app.theme.CloudStreamDesktopTheme
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.DiagnosticsConsoleDialog
import com.lagradost.desktop.app.ui.components.LinkLoaderOverlay
import com.lagradost.desktop.app.ui.screens.DetailsScreen
import com.lagradost.desktop.app.ui.screens.DownloadsScreen
import com.lagradost.desktop.app.ui.screens.ExtensionsScreen
import com.lagradost.desktop.app.ui.screens.HomeScreen
import com.lagradost.desktop.app.ui.screens.LibraryScreen
import com.lagradost.desktop.app.ui.screens.PlayerScreen
import com.lagradost.desktop.app.ui.screens.SearchScreen
import com.lagradost.desktop.app.ui.screens.SettingsScreen
import com.lagradost.desktop.player.LocalStreamProxy
import com.lagradost.desktop.player.MpvController
import com.lagradost.desktop.player.MpvLibrary
import com.lagradost.desktop.runtime.DesktopNetworkInit
import com.lagradost.desktop.runtime.DesktopPluginManager
import com.lagradost.desktop.runtime.PluginCallResult
import com.lagradost.desktop.runtime.RepositoryService
import com.lagradost.desktop.runtime.RuntimeLogBuffer
import com.lagradost.desktop.runtime.SafePluginInvoker
import com.lagradost.desktop.storage.DatabaseManager
import com.lagradost.desktop.storage.DesktopPaths
import com.lagradost.desktop.storage.StoredRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.awt.AWTEvent
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.imageio.ImageIO
import javax.swing.text.JTextComponent
import kotlin.system.exitProcess

@Serializable
private data class QaWindowBounds(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
)

@Serializable
private data class QaTelemetrySnapshot(
    val timestampMs: Long,
    val route: String,
    val isFullscreen: Boolean,
    val windowBounds: QaWindowBounds,
    val mpvInitialized: Boolean,
    val mpvPaused: Boolean,
    val mpvPosMs: Long,
    val mpvDurMs: Long,
    val activeSource: String?,
    val linksCount: Int,
    val sidePanel: String,
    val loaderVisible: Boolean,
    val loaderCountdown: Int?,
    val loaderLinksCount: Int,
    val watchHistoryCount: Int,
    val searchHistoryCount: Int,
    val lastError: String?,
)

private val qaJson = Json {
    prettyPrint = false
    encodeDefaults = true
}

fun main(args: Array<String>) {
    args.firstOrNull { it.startsWith("--data-dir=") }
        ?.removePrefix("--data-dir=")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { dirPath ->
            System.setProperty("cloudstream.data.dir", dirPath)
        }
    val qaMode = "--qa-mode" in args

    val seedRepos = args
        .filter { it.startsWith("--seed-repo=") }
        .map { it.removePrefix("--seed-repo=").trim() }
        .filter { it.isNotEmpty() }
    val includeDown = "--include-down" in args
    if (seedRepos.isNotEmpty()) {
        runSeedRepos(seedRepos, includeDown = includeDown)
        return
    }

    if ("--smoke-test" in args) {
        runHeadlessSmokeTest()
        return
    }

    installCrashHandler()

    application {
        val windowState = rememberWindowState(width = 1320.dp, height = 840.dp)
        val appState = remember { DesktopAppState(qaMode = qaMode) }
        val platformCtx = LocalPlatformContext.current
        val windowIcon = remember {
            runCatching {
                object {}.javaClass.getResourceAsStream("/icons/cloudstream.png")?.use { stream ->
                    ImageIO.read(stream)?.toComposeImageBitmap()?.let { BitmapPainter(it) }
                }
            }.getOrNull()
        }

        LaunchedEffect(Unit) {
            appState.initialize(platformCtx)
            SingletonImageLoader.setSafe { appState.imageLoader }
        }

        DisposableEffect(Unit) {
            onDispose { appState.shutdown() }
        }

        val route = appState.currentRoute
        val isPlayer = route is ScreenRoute.Player

        Window(
            onCloseRequest = ::exitApplication,
            title = "CloudStream Desktop",
            icon = windowIcon,
            state = windowState,
        ) {
            val awtWindow = this.window
            var isFullscreen by remember { mutableStateOf(false) }

            fun setFullscreen(enable: Boolean) {
                val handledWin32 = WindowsFullscreenHelper.toggleFullscreen(awtWindow, enable)
                if (handledWin32) {
                    isFullscreen = WindowsFullscreenHelper.isFullscreen(awtWindow)
                } else {
                    windowState.placement = if (enable) WindowPlacement.Fullscreen else WindowPlacement.Floating
                    isFullscreen = enable
                }
            }

            DisposableEffect(awtWindow) {
                val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
                val dispatcher = KeyEventDispatcher { e ->
                    if (e.id != KeyEvent.KEY_PRESSED) return@KeyEventDispatcher false
                    when (e.keyCode) {
                        KeyEvent.VK_F11 -> {
                            setFullscreen(!isFullscreen)
                            true
                        }
                        KeyEvent.VK_F12 -> {
                            appState.showDiagnostics = !appState.showDiagnostics
                            true
                        }
                        KeyEvent.VK_ESCAPE -> {
                            when {
                                appState.showDiagnostics -> {
                                    appState.showDiagnostics = false
                                    true
                                }
                                isFullscreen -> {
                                    setFullscreen(false)
                                    true
                                }
                                appState.activeLinkLoader != null -> {
                                    appState.cancelLinkLoader()
                                    true
                                }
                                appState.activeSourceResolver != null -> {
                                    appState.closeSourceResolver()
                                    true
                                }
                                appState.backStack.size > 1 -> {
                                    appState.navigateBack()
                                    true
                                }
                                else -> false
                            }
                        }
                        else -> {
                            val focusOwner = kfm.focusOwner
                            val typingInSwingText = focusOwner is JTextComponent
                            when {
                                !typingInSwingText &&
                                    e.isControlDown &&
                                    e.keyCode == KeyEvent.VK_K &&
                                    appState.currentRoute !is ScreenRoute.Player -> {
                                    appState.navigateToTab(NavTab.Search)
                                    true
                                }
                                !typingInSwingText && appState.currentRoute is ScreenRoute.Player -> {
                                    appState.activePlayerKeyHandler?.invoke(e.keyCode) == true
                                }
                                else -> false
                            }
                        }
                    }
                }
                val mouseListener = AWTEventListener { event ->
                    if (event is MouseEvent && event.id == MouseEvent.MOUSE_PRESSED && event.button == 4) {
                        val comp = event.source as? java.awt.Component
                        val inThisWindow = comp == null ||
                            comp == awtWindow ||
                            javax.swing.SwingUtilities.getWindowAncestor(comp) == awtWindow
                        if (inThisWindow &&
                            appState.activeLinkLoader == null &&
                            appState.activeSourceResolver == null &&
                            appState.backStack.size > 1
                        ) {
                            appState.navigateBack()
                        }
                    }
                }
                kfm.addKeyEventDispatcher(dispatcher)
                Toolkit.getDefaultToolkit().addAWTEventListener(mouseListener, AWTEvent.MOUSE_EVENT_MASK)
                onDispose {
                    kfm.removeKeyEventDispatcher(dispatcher)
                    Toolkit.getDefaultToolkit().removeAWTEventListener(mouseListener)
                }
            }

            if (qaMode) {
                LaunchedEffect(awtWindow) {
                    val target = File(DesktopPaths.logsDir, "qa_state.json")
                    val tmp = File(DesktopPaths.logsDir, "qa_state.json.tmp")
                    val boundsTarget = File(DesktopPaths.logsDir, "qa_bounds.json")
                    val boundsTmp = File(DesktopPaths.logsDir, "qa_bounds.json.tmp")
                    while (isActive) {
                        val b = awtWindow.bounds
                        val curRoute = appState.currentRoute
                        val routeStr = when (curRoute) {
                            is ScreenRoute.Tab -> "Tab:${curRoute.tab::class.simpleName}"
                            is ScreenRoute.Details -> "Details:${curRoute.providerName}:${curRoute.fallbackTitle}"
                            is ScreenRoute.Player -> "Player:${curRoute.title}:${curRoute.episodeLabel ?: ""}"
                        }
                        val loader = appState.activeLinkLoader
                        val snapshot = QaTelemetrySnapshot(
                            timestampMs = System.currentTimeMillis(),
                            route = routeStr,
                            isFullscreen = isFullscreen,
                            windowBounds = QaWindowBounds(b.x, b.y, b.width, b.height),
                            mpvInitialized = appState.qaMpvInitialized,
                            mpvPaused = appState.qaPaused,
                            mpvPosMs = appState.qaPosMs,
                            mpvDurMs = appState.qaDurMs,
                            activeSource = appState.qaActiveSource,
                            linksCount = appState.qaLinksCount,
                            sidePanel = appState.currentPlayerSidePanel,
                            loaderVisible = loader != null,
                            loaderCountdown = loader?.countdownSeconds,
                            loaderLinksCount = loader?.links?.size ?: 0,
                            watchHistoryCount = appState.watchHistory.size,
                            searchHistoryCount = appState.searchHistory.size,
                            lastError = appState.qaLastError ?: loader?.errorMessage,
                        )
                        val jsonText = qaJson.encodeToString(snapshot)
                        val boundsSnapshot = appState.qaBounds.entries.associate { (k, v) -> k to v.toList() }
                        val boundsJsonText = qaJson.encodeToString(boundsSnapshot)
                        withContext(Dispatchers.IO) {
                            writeQaJsonAtomic(tmp, target, jsonText)
                            writeQaJsonAtomic(boundsTmp, boundsTarget, boundsJsonText)
                        }
                        delay(250L)
                    }
                }
            }

            CloudStreamDesktopTheme(mode = appState.themeMode, accent = appState.accentColor) {
                val cs = LocalCloudStreamColors.current

                Box(modifier = Modifier.fillMaxSize()) {
                    Scaffold(
                        containerColor = cs.background,
                        snackbarHost = { SnackbarHost(appState.snackbarHost) },
                    ) { innerPadding ->
                        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                            if (!isPlayer) {
                                DesktopNavRail(
                                    state = appState,
                                    currentTab = (route as? ScreenRoute.Tab)?.tab,
                                    onSelectTab = { appState.navigateToTab(it) },
                                    onOpenDiagnostics = { appState.showDiagnostics = true },
                                )
                            }

                            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                when (route) {
                                    is ScreenRoute.Tab -> when (route.tab) {
                                        NavTab.Home -> HomeScreen(appState)
                                        NavTab.Search -> SearchScreen(appState)
                                        NavTab.Library -> LibraryScreen(appState)
                                        NavTab.Downloads -> DownloadsScreen(appState)
                                        NavTab.Extensions -> ExtensionsScreen(appState)
                                        NavTab.Settings -> SettingsScreen(appState)
                                    }
                                    is ScreenRoute.Details -> DetailsScreen(appState, route)
                                    is ScreenRoute.Player -> PlayerScreen(
                                        state = appState,
                                        route = route,
                                        isFullscreen = isFullscreen,
                                        onToggleFullscreen = { setFullscreen(!isFullscreen) },
                                    )
                                }
                            }
                        }
                    }

                    appState.activeLinkLoader?.let { session ->
                        LinkLoaderOverlay(
                            session = session,
                            onSkipAndPlay = { appState.skipLinkLoaderAndPlay() },
                            onCancel = { appState.cancelLinkLoader() },
                            state = appState,
                        )
                    }

                    if (appState.showDiagnostics) {
                        DiagnosticsConsoleDialog(onDismiss = { appState.showDiagnostics = false })
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun DesktopNavRail(
    state: DesktopAppState,
    currentTab: NavTab?,
    onSelectTab: (NavTab) -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    val navItems: List<Pair<NavTab, ImageVector>> = listOf(
        NavTab.Home to CloudStreamIcons.Home,
        NavTab.Search to CloudStreamIcons.Search,
        NavTab.Library to CloudStreamIcons.Bookmark,
        NavTab.Downloads to CloudStreamIcons.Download,
        NavTab.Extensions to CloudStreamIcons.Extension,
        NavTab.Settings to CloudStreamIcons.Settings,
    )

    NavigationRail(
        containerColor = cs.surfaceContainer,
        modifier = Modifier.width(78.dp).fillMaxHeight(),
    ) {
        Spacer(Modifier.size(12.dp))
        navItems.forEach { (tab, icon) ->
            val selected = currentTab == tab
            val itemModifier = when (tab) {
                NavTab.Home -> Modifier.qaTag(state, "nav_home")
                NavTab.Search -> Modifier.qaTag(state, "nav_search")
                else -> Modifier
            }
            NavigationRailItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = { Icon(icon, contentDescription = tab.label, modifier = Modifier.size(22.dp)) },
                label = { Text(tab.label, fontSize = 10.sp) },
                modifier = itemModifier,
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = Color.White,
                    selectedTextColor = Color.White,
                    indicatorColor = cs.primary,
                    unselectedIconColor = cs.icon,
                    unselectedTextColor = cs.onSurfaceVariant,
                ),
            )
        }
        Spacer(Modifier.weight(1f))
        NavigationRailItem(
            selected = false,
            onClick = onOpenDiagnostics,
            icon = { Icon(CloudStreamIcons.BugReport, contentDescription = "F12", modifier = Modifier.size(20.dp)) },
            label = { Text("Logs", fontSize = 10.sp) },
            colors = NavigationRailItemDefaults.colors(
                unselectedIconColor = cs.icon,
                unselectedTextColor = cs.onSurfaceVariant,
            ),
        )
        Spacer(Modifier.size(10.dp))
    }
}

private fun writeQaJsonAtomic(tmp: File, target: File, jsonText: String) {
    runCatching {
        tmp.parentFile?.mkdirs()
        tmp.writeText(jsonText, Charsets.UTF_8)
        try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Throwable) {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}

private fun installCrashHandler() {
    val prev = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val msg = "Uncaught exception on thread ${thread.name}:\n$sw"
        RuntimeLogBuffer.append("WTF", "CrashHandler", msg)
        runCatching {
            val logFile = File(DesktopPaths.logsDir, "crash.log")
            logFile.parentFile?.mkdirs()
            logFile.writeText(msg)
        }
        prev?.uncaughtException(thread, throwable)
    }
}

private fun runSeedRepos(repoInputs: List<String>, includeDown: Boolean = false) {
    DesktopNetworkInit.initialize()
    val db = DatabaseManager()
    val pm = DesktopPluginManager(db)
    val invoker = SafePluginInvoker()
    val logBuf = StringBuilder()
    fun emit(line: String) {
        println(line)
        logBuf.appendLine(line)
    }

    var exitCode = 0
    try {
        runBlocking {
            var installedOk = 0
            var skippedDown = 0
            var skippedOther = 0
            var failed = 0

            for (input in repoInputs) {
                val fetched = RepositoryService.fetchRepository(input, useJsDelivr = false)
                    ?: error("No se pudo resolver o descargar el repositorio '$input'")

                db.upsertRepository(
                    StoredRepository(
                        url = fetched.resolvedUrl,
                        name = fetched.manifest.name,
                        description = fetched.manifest.description,
                        iconUrl = fetched.manifest.iconUrl,
                    )
                )
                emit(
                    "SEED_REPO_FETCHED input=$input name=${fetched.manifest.name} url=${fetched.resolvedUrl} total=${fetched.plugins.size} includeDown=$includeDown"
                )

                for (plugin in fetched.plugins) {
                    val internal = plugin.effectiveInternalName()
                    if (plugin.status == 0 && !includeDown) {
                        skippedDown++
                        emit("SEED_PLUGIN SKIPPED_DOWN $internal status=0")
                        continue
                    }
                    if (!plugin.url.endsWith(".cs3", ignoreCase = true)) {
                        skippedOther++
                        emit("SEED_PLUGIN SKIPPED_NON_CS3 $internal url=${plugin.url}")
                        continue
                    }

                    val res = runCatching {
                        pm.installFromRepo(fetched.resolvedUrl, plugin, useJsDelivr = false, autoLoad = true)
                    }
                    res.onSuccess {
                        installedOk++
                        val handle = pm.getLoadedHandles().firstOrNull { it.internalName == internal }
                        emit(
                            "SEED_PLUGIN OK $internal status=${plugin.status} providers=${handle?.providerNames ?: emptyList<String>()} extractors=${handle?.extractorCount ?: 0}"
                        )
                    }.onFailure { ex ->
                        failed++
                        var root: Throwable = ex
                        while (root.cause != null && root.cause !== root) {
                            root = root.cause!!
                        }
                        emit(
                            "SEED_PLUGIN FAIL $internal status=${plugin.status} ${ex::class.java.name}: ${ex.message} | root=${root::class.java.name}: ${root.message}"
                        )
                        if (ex is LinkageError ||
                            ex is ClassNotFoundException ||
                            root is LinkageError ||
                            root is ClassNotFoundException
                        ) {
                            root.stackTrace.take(8).forEach { frame ->
                                emit("    at $frame")
                            }
                        }
                        runCatching { db.setPluginEnabled(internal, false) }
                    }
                }
            }

            pm.refreshSnapshots()
            val providers = pm.providers.value
            val defaultProv = providers.firstOrNull { it.name.contains("Cuevana", ignoreCase = true) }
                ?: providers.firstOrNull { it.name.contains("SoloLatino", ignoreCase = true) }
                ?: providers.firstOrNull { it.name.contains("AnimeAV1", ignoreCase = true) }
                ?: providers.firstOrNull()

            if (defaultProv != null) {
                val prefs = (CloudStreamApp.context ?: DesktopContext())
                    .getSharedPreferences("desktop_ui_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("last_provider", defaultProv.name).commit()

                when (val probe = invoker.getMainPage(defaultProv, 1)) {
                    is PluginCallResult.Success -> {
                        val lists = probe.data?.items?.size ?: 0
                        val items = probe.data?.items?.sumOf { it.list.size } ?: 0
                        emit("SEED_HOME_PROBE provider=${defaultProv.name} lists=$lists items=$items elapsedMs=${probe.elapsedMs}")
                    }
                    is PluginCallResult.Failure -> {
                        emit("SEED_HOME_PROBE provider=${defaultProv.name} FAILED=${probe.errorMessage}")
                    }
                }
            } else {
                emit("SEED_HOME_PROBE provider=NONE")
            }

            emit(
                "SEED_REPO_OK repos=${repoInputs.size} installed=$installedOk skippedDown=$skippedDown skippedOther=$skippedOther failed=$failed providers=${providers.size} totalExtractors=${extractorApis.size} defaultProvider=${defaultProv?.name} dataRoot=${DesktopPaths.activeRoot().absolutePath}"
            )
        }
    } catch (t: Throwable) {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        System.err.println("SEED_REPO_ERROR ${t::class.java.name}: ${t.message}")
        t.printStackTrace(System.err)
        logBuf.appendLine("SEED_REPO_ERROR ${t::class.java.name}: ${t.message}")
        logBuf.appendLine(sw.toString())
        exitCode = 1
    } finally {
        runCatching {
            val outFile = File(DesktopPaths.logsDir, "seed_repo_result.log")
            outFile.parentFile?.mkdirs()
            outFile.writeText(logBuf.toString(), Charsets.UTF_8)
        }
        db.close()
        DesktopNetworkInit.shutdown()
    }
    exitProcess(exitCode)
}

private fun runHeadlessSmokeTest() {
    val db = DatabaseManager()
    val proxy = LocalStreamProxy()
    val mpvCtrl = MpvController(hardwareDecode = true)
    val logBuf = StringBuilder()
    var exitCode = 0
    try {
        DesktopNetworkInit.initialize()
        val pm = DesktopPluginManager(db)
        val loaded = runBlocking { pm.loadAllEnabledFromDb() }
        pm.refreshSnapshots()

        val mpv = MpvLibrary.load()
        val apiVer = mpv.mpv_client_api_version()
        check(apiVer > 0L) { "libmpv API version must be positive" }

        mpvCtrl.initialize(videoSurface = null, headlessNullVo = true)
        check(mpvCtrl.state.value.isInitialized) { "MpvController failed to initialize" }

        val port = proxy.start()
        check(port > 0) { "LocalStreamProxy port must be positive" }

        val summary = "SMOKE_TEST_OK mpvApi=0x${apiVer.toString(16)} proxyPort=$port loadedPlugins=${loaded.size} providers=${pm.providers.value.size} dataRoot=${DesktopPaths.activeRoot().absolutePath}"
        println(summary)
        logBuf.appendLine(summary)
    } catch (t: Throwable) {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        System.err.println("SMOKE_TEST_FAIL ${t::class.java.name}: ${t.message}")
        t.printStackTrace(System.err)
        logBuf.appendLine("SMOKE_TEST_FAIL ${t::class.java.name}: ${t.message}")
        logBuf.appendLine(sw.toString())
        exitCode = 1
    } finally {
        runCatching {
            val outFile = File(DesktopPaths.logsDir, "smoke_test_result.log")
            outFile.parentFile?.mkdirs()
            outFile.writeText(logBuf.toString(), Charsets.UTF_8)
        }
        mpvCtrl.dispose()
        proxy.stop()
        db.close()
        DesktopNetworkInit.shutdown()
    }
    exitProcess(exitCode)
}

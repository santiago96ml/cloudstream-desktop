@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.lagradost.desktop.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.desktop.app.qaTag
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.ScreenRoute
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.AccessibleVolumeControlBar
import com.lagradost.desktop.app.ui.components.AccessibleVolumeHudOverlay
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.formatTimeMs
import com.lagradost.desktop.player.AudioIsolationMode
import com.lagradost.desktop.player.AudioSurroundMode
import com.lagradost.desktop.player.MpvController
import com.lagradost.desktop.player.PlayerUiState
import com.lagradost.desktop.player.VideoScaleMode
import com.lagradost.desktop.player.WindowsAudioBridge
import com.lagradost.desktop.runtime.RuntimeLogBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Canvas
import java.awt.Cursor
import java.awt.FileDialog
import java.awt.Frame
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.awt.event.MouseWheelListener
import java.awt.image.BufferedImage
import java.io.File
import javax.swing.SwingUtilities

enum class PlayerSidePanel {
    NONE,
    SOURCES,
    AUDIO_SUBS,
    EPISODES,
}

private val BLANK_CURSOR: Cursor by lazy {
    val img = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
    Toolkit.getDefaultToolkit().createCustomCursor(img, Point(0, 0), "blank_cursor")
}

@Composable
fun PlayerScreen(
    state: DesktopAppState,
    route: ScreenRoute.Player,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    val routeKey = Triple(
        route.episodeDataUrl ?: route.showUrl,
        route.episodeLabel,
        route.localFilePath,
    )

    key(routeKey) {
        PlayerSessionContent(
            state = state,
            route = route,
            isFullscreen = isFullscreen,
            onToggleFullscreen = onToggleFullscreen,
        )
    }
}

@Composable
private fun PlayerSessionContent(
    state: DesktopAppState,
    route: ScreenRoute.Player,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    val controller = remember {
        MpvController(
            hardwareDecode = state.hwDecodeEnabled,
            initialScaleMode = state.videoScaleMode,
            initialVolume = state.playerVolume,
            initialSpeed = state.playerSpeed,
            initialSubScale = state.playerSubScale,
            initialSurroundMode = state.audioSurroundMode,
            initialIsolationMode = state.audioIsolationMode,
        )
    }
    val mpvState by controller.state.collectAsState()
    val links by route.linksFlow.collectAsState()
    val subs by route.subsFlow.collectAsState()
    val isExtracting by route.isExtractingFlow.collectAsState()

    var showVolumeOsd by remember { mutableStateOf(false) }
    var volumeOsdTick by remember { mutableStateOf(0) }

    LaunchedEffect(volumeOsdTick) {
        if (volumeOsdTick > 0) {
            showVolumeOsd = true
            delay(1600L)
            showVolumeOsd = false
        }
    }

    fun triggerVolumeOsd() {
        volumeOsdTick += 1
    }

    fun applyVolume(targetVolume: Int) {
        val clamped = targetVolume.coerceIn(0, 200)
        controller.setVolume(clamped)
        state.updatePlayerPrefs(volume = clamped)
        triggerVolumeOsd()
    }

    LaunchedEffect(Unit) {
        val detected = withContext(Dispatchers.IO) {
            WindowsAudioBridge.detectActiveHeadphones()
        }
        state.detectedHeadphoneName = detected?.name
        if (detected != null && state.autoHeadphoneImmersiveMode) {
            var appliedAutoProfile = false
            if (controller.state.value.surroundMode == AudioSurroundMode.OFF) {
                controller.setSurroundMode(AudioSurroundMode.HEADPHONE_SURROUND)
                appliedAutoProfile = true
            }
            if (controller.state.value.isolationMode == AudioIsolationMode.OFF) {
                controller.setIsolationMode(AudioIsolationMode.VOICE_FOCUS)
                appliedAutoProfile = true
            }
            if (appliedAutoProfile) {
                triggerVolumeOsd()
                state.showToast("Modo Auriculares (${detected.name}): Envolvente 3D + Aislamiento vocal")
            }
        }
    }

    LaunchedEffect(mpvState.isolationMode, mpvState.isPaused, state.muteOtherAppsOnPlay) {
        val shouldIsolate = state.muteOtherAppsOnPlay &&
            mpvState.isolationMode != AudioIsolationMode.OFF &&
            !mpvState.isPaused
        val duckPercent = mpvState.isolationMode.duckOtherAppsPercent
        withContext(Dispatchers.IO) {
            WindowsAudioBridge.setOtherAppsIsolated(shouldIsolate, duckPercent)
        }
    }

    LaunchedEffect(state.videoScaleMode) {
        controller.setVideoScaleMode(state.videoScaleMode)
    }

    var sidePanel by remember { mutableStateOf(PlayerSidePanel.NONE) }
    var activeLinkUrl by remember { mutableStateOf(route.linksFlow.value.firstOrNull()?.url) }
    var autoNextCanceled by remember { mutableStateOf(false) }
    var autoNextSeconds by remember { mutableStateOf<Int?>(null) }
    var prefetchedNextUrl by remember { mutableStateOf<String?>(null) }
    val triedFailedUrls = remember { mutableSetOf<String>() }
    var lastActivityMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var lastHideAtMs by remember { mutableStateOf(0L) }
    var lastPointerScreenPt by remember { mutableStateOf<Point?>(null) }
    var showChrome by remember { mutableStateOf(true) }

    var isSeeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableStateOf(0f) }

    var initializedOnce by remember { mutableStateOf(false) }
    var initialMediaLoaded by remember { mutableStateOf(false) }
    var hasSavedInitial by remember { mutableStateOf(false) }
    val addedSubUrls = remember { mutableSetOf<String>() }

    val canvas = remember {
        Canvas().apply {
            background = java.awt.Color.BLACK
            isFocusable = true
        }
    }

    val currentEp = route.episodeList.getOrNull(route.currentEpisodeIndex)
    val activeLinkIndex = remember(links, activeLinkUrl) {
        links.indexOfFirst { it.url == activeLinkUrl }.let { if (it >= 0) it else 0 }
    }
    val activeLink = links.getOrNull(activeLinkIndex)
    val activeSourceName = activeLink?.name ?: route.preferredSourceName ?: route.providerName
    val hasPrevEp = route.currentEpisodeIndex > 0 && route.episodeList.isNotEmpty()
    val hasNextEp = route.currentEpisodeIndex in 0 until (route.episodeList.size - 1)

    fun pokeChrome(force: Boolean = true) {
        val now = System.currentTimeMillis()
        val loc = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
        if (!force) {
            if (!showChrome && (now - lastHideAtMs) < 500L) return
            val prev = lastPointerScreenPt
            if (loc != null && prev != null &&
                kotlin.math.abs(loc.x - prev.x) < 3 &&
                kotlin.math.abs(loc.y - prev.y) < 3
            ) {
                return
            }
        }
        if (loc != null) lastPointerScreenPt = loc
        lastActivityMs = now
        showChrome = true
    }

    fun persistProgress(
        overridePositionMs: Long? = null,
        sourceNameOverride: String? = null,
        updateContinueWatching: Boolean = true,
    ) {
        if (route.providerName == "Offline") return
        val s = controller.state.value
        val pos = (overridePositionMs ?: s.positionMs).coerceAtLeast(0L)
        val dur = s.durationMs.coerceAtLeast(0L)
        if (dur == 0L && pos == 0L && !s.isPlaying) return
        state.saveWatchProgress(
            providerName = route.providerName,
            title = route.title,
            showUrl = route.showUrl,
            posterUrl = route.posterUrl,
            episodeLabel = route.episodeLabel,
            episodeNumber = currentEp?.episode,
            season = currentEp?.season,
            positionMs = pos,
            durationMs = dur,
            episodeDataUrl = route.episodeDataUrl ?: currentEp?.data,
            episodeIndex = route.currentEpisodeIndex.takeIf { it >= 0 },
            sourceName = sourceNameOverride ?: activeLink?.name ?: route.preferredSourceName,
            updateContinueWatching = updateContinueWatching,
        )
    }

    fun playLink(link: ExtractorLink, startMs: Long = 0L) {
        activeLinkUrl = link.url
        addedSubUrls.clear()
        val target = if (link.url.startsWith("http", ignoreCase = true)) {
            state.registerProxiedLink(link)
        } else {
            link.url
        }
        controller.loadUrl(target, startMs)
    }

    fun switchToEpisode(ep: Episode) {
        val api = state.registeredProviders.firstOrNull { it.name == route.providerName } ?: return
        persistProgress()
        controller.setPaused(true)
        state.playEpisodeDirect(
            api = api,
            showTitle = route.title,
            showUrl = route.showUrl,
            posterUrl = route.posterUrl,
            episode = ep,
            episodes = route.episodeList,
            preferredSourceName = activeLink?.name ?: route.preferredSourceName,
        )
    }

    fun nextFallbackLink(): ExtractorLink? {
        if (links.size <= 1) return null
        return links.firstOrNull { it.url != activeLinkUrl && it.url !in triedFailedUrls }
            ?: links.getOrNull(activeLinkIndex + 1)
            ?: links.firstOrNull { it.url != activeLinkUrl }
    }

    // Hide heavyweight Canvas when modal Compose dialogs (LinkLoaderOverlay / F12 diagnostics) are open
    val modalOverlayOpen = state.showDiagnostics || state.activeLinkLoader != null
    LaunchedEffect(modalOverlayOpen, canvas) {
        SwingUtilities.invokeLater {
            canvas.isVisible = !modalOverlayOpen
        }
    }

    // Keep telemetry snapshot updated for --qa-mode
    LaunchedEffect(sidePanel) {
        state.currentPlayerSidePanel = sidePanel.name
    }
    LaunchedEffect(mpvState, activeSourceName, links.size) {
        state.qaMpvInitialized = mpvState.isInitialized
        state.qaPaused = mpvState.isPaused
        state.qaPosMs = mpvState.positionMs
        state.qaDurMs = mpvState.durationMs
        state.qaActiveSource = activeSourceName
        state.qaLinksCount = links.size
        state.qaLastError = mpvState.errorMessage
    }

    // Chrome & cursor visibility: YouTube-style auto-hide after 3s idle in BOTH windowed and fullscreen
    val blockAutoHide = mpvState.isPaused ||
        (mpvState.isBuffering && !mpvState.isPlaying) ||
        sidePanel != PlayerSidePanel.NONE ||
        mpvState.errorMessage != null ||
        isSeeking ||
        modalOverlayOpen

    LaunchedEffect(lastActivityMs, blockAutoHide) {
        if (blockAutoHide) {
            showChrome = true
        } else {
            delay(3000L)
            lastHideAtMs = System.currentTimeMillis()
            lastPointerScreenPt = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
            showChrome = false
        }
    }

    LaunchedEffect(showChrome, modalOverlayOpen, blockAutoHide, canvas) {
        val hideCursor = !showChrome && !modalOverlayOpen && !blockAutoHide
        SwingUtilities.invokeLater {
            val cur = if (hideCursor) BLANK_CURSOR else Cursor.getDefaultCursor()
            canvas.cursor = cur
            SwingUtilities.getWindowAncestor(canvas)?.cursor = cur
        }
    }

    // Late-arriving link fallback if Player opened before first link settled
    LaunchedEffect(links, initializedOnce) {
        if (initializedOnce && !initialMediaLoaded && route.localFilePath.isNullOrBlank()) {
            val first = links.firstOrNull()
            if (first != null) {
                initialMediaLoaded = true
                playLink(first, route.startPositionMs)
            }
        }
    }

    // Attach external subtitles once media file is loaded
    LaunchedEffect(subs, mpvState.isInitialized, mpvState.durationMs, mpvState.isBuffering) {
        if (mpvState.isInitialized && (mpvState.durationMs > 0L || !mpvState.isBuffering)) {
            subs.forEach { sub ->
                if (sub.url.isNotBlank() && addedSubUrls.add(sub.url)) {
                    runCatching { controller.addExternalSubtitle(sub.url) }
                }
            }
        }
    }

    // Auto-fallback across all available mirrors if playback fails before rendering frames
    LaunchedEffect(mpvState.errorMessage, mpvState.errorId, links.size) {
        if (mpvState.errorMessage == null) return@LaunchedEffect
        if (mpvState.durationMs == 0L || mpvState.positionMs < 2000L) {
            activeLinkUrl?.let { triedFailedUrls.add(it) }
            val fallback = links.firstOrNull { it.url !in triedFailedUrls }
            if (fallback != null) {
                val failedName = activeLink?.name ?: activeSourceName
                state.showToast("Fuente '$failedName' falló, probando '${fallback.name}'...")
                playLink(fallback, route.startPositionMs)
            }
        }
    }

    // Initial progress save once playback/duration becomes available
    LaunchedEffect(mpvState.durationMs > 0L, mpvState.isPlaying) {
        if (!hasSavedInitial && (mpvState.durationMs > 0L || mpvState.isPlaying)) {
            hasSavedInitial = true
            persistProgress()
        }
    }

    // Periodic progress persistence every 3 seconds
    LaunchedEffect(controller, route) {
        while (true) {
            delay(3000L)
            val s = controller.state.value
            if (s.durationMs > 0L || s.isPlaying || s.positionMs > 0L) {
                persistProgress()
            }
        }
    }

    // Background prefetch of next episode when reaching 82% of current episode
    val nextEp = if (hasNextEp) route.episodeList[route.currentEpisodeIndex + 1] else null
    LaunchedEffect(mpvState.positionMs, mpvState.durationMs, nextEp?.data) {
        val targetNext = nextEp ?: return@LaunchedEffect
        val dur = mpvState.durationMs
        if (dur > 60_000L && mpvState.positionMs >= (dur * 0.82).toLong() && prefetchedNextUrl != targetNext.data) {
            val api = state.registeredProviders.firstOrNull { it.name == route.providerName }
            if (api != null) {
                prefetchedNextUrl = targetNext.data
                state.prefetchNextEpisode(api, targetNext)
            }
        }
    }

    // Auto-next episode countdown on EOF when another episode exists
    LaunchedEffect(mpvState.eofReached, hasNextEp, autoNextCanceled, nextEp?.data) {
        val targetNext = nextEp
        if (!mpvState.eofReached || !hasNextEp || autoNextCanceled || targetNext == null) {
            autoNextSeconds = null
            return@LaunchedEffect
        }
        for (sec in 5 downTo 1) {
            autoNextSeconds = sec
            delay(1000L)
            if (autoNextCanceled || !controller.state.value.eofReached) {
                autoNextSeconds = null
                return@LaunchedEffect
            }
        }
        autoNextSeconds = null
        switchToEpisode(targetNext)
    }

    // Register global player keyboard handler (dispatched by Main.kt KeyEventDispatcher)
    DisposableEffect(controller, route, isFullscreen, hasPrevEp, hasNextEp) {
        state.activePlayerKeyHandler = { keyCode ->
            if (state.isPlayerTextInputFocused) {
                false
            } else {
                pokeChrome()
                when (keyCode) {
                    KeyEvent.VK_SPACE -> {
                        controller.togglePlayPause()
                        persistProgress()
                        true
                    }
                    KeyEvent.VK_LEFT -> {
                        controller.seekRelative(-state.skipSeconds)
                        true
                    }
                    KeyEvent.VK_RIGHT -> {
                        controller.seekRelative(state.skipSeconds)
                        true
                    }
                    KeyEvent.VK_S -> {
                        controller.seekRelative(85)
                        state.showToast("Intro saltada (+85s)")
                        true
                    }
                    KeyEvent.VK_Z -> {
                        controller.adjustSubDelay(-0.5)
                        state.showToast("Subtítulos: %.1fs".format(controller.state.value.subDelaySec))
                        true
                    }
                    KeyEvent.VK_X -> {
                        controller.adjustSubDelay(0.5)
                        state.showToast("Subtítulos: %.1fs".format(controller.state.value.subDelaySec))
                        true
                    }
                    KeyEvent.VK_UP -> {
                        applyVolume(controller.state.value.volume + 5)
                        true
                    }
                    KeyEvent.VK_DOWN -> {
                        applyVolume(controller.state.value.volume - 5)
                        true
                    }
                    KeyEvent.VK_M -> {
                        controller.toggleMute()
                        triggerVolumeOsd()
                        true
                    }
                    KeyEvent.VK_F -> {
                        onToggleFullscreen()
                        true
                    }
                    KeyEvent.VK_V -> {
                        val next = controller.cycleVideoScaleMode()
                        state.updateVideoScaleMode(next, showFeedback = true)
                        true
                    }
                    KeyEvent.VK_N -> {
                        if (hasNextEp) {
                            switchToEpisode(route.episodeList[route.currentEpisodeIndex + 1])
                            true
                        } else false
                    }
                    KeyEvent.VK_P -> {
                        if (hasPrevEp) {
                            switchToEpisode(route.episodeList[route.currentEpisodeIndex - 1])
                            true
                        } else false
                    }
                    else -> false
                }
            }
        }
        onDispose {
            state.activePlayerKeyHandler = null
            state.isPlayerTextInputFocused = false
        }
    }

    // Initialize MpvController once heavyweight Canvas has a real HWND and non-zero size
    DisposableEffect(canvas, controller) {
        controller.onLogMessage = { lvl, prefix, txt ->
            RuntimeLogBuffer.append(
                if (lvl.equals("error", true) || lvl.equals("fatal", true)) "E" else "W",
                "mpv/$prefix",
                txt.trim(),
            )
        }

        fun tryInitializeAndPlay() {
            if (initializedOnce) return
            if (!canvas.isDisplayable || canvas.width <= 0 || canvas.height <= 0) return
            initializedOnce = true
            controller.initialize(videoSurface = canvas, headlessNullVo = false)
            state.qaMpvInitialized = controller.state.value.isInitialized
            if (!route.localFilePath.isNullOrBlank()) {
                initialMediaLoaded = true
                controller.loadUrl(route.localFilePath, route.startPositionMs)
            } else {
                val first = route.linksFlow.value.firstOrNull()
                if (first != null) {
                    initialMediaLoaded = true
                    playLink(first, route.startPositionMs)
                }
            }
        }

        val compListener = object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent?) = tryInitializeAndPlay()
            override fun componentShown(e: ComponentEvent?) = tryInitializeAndPlay()
        }
        val hierarchyListener = HierarchyListener { e ->
            val mask = (HierarchyEvent.DISPLAYABILITY_CHANGED or HierarchyEvent.SHOWING_CHANGED).toLong()
            if ((e.changeFlags and mask) != 0L) {
                SwingUtilities.invokeLater { tryInitializeAndPlay() }
            }
        }
        val motionAdapter = object : MouseMotionAdapter() {
            override fun mouseMoved(e: MouseEvent?) = pokeChrome(force = false)
        }
        val wheelListener = MouseWheelListener { ev ->
            val step = if (ev.wheelRotation < 0) 5 else -5
            applyVolume(controller.state.value.volume + step)
        }
        val mouseAdapter = object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                if (e.clickCount == 2) {
                    // Undo click #1's pause/play toggle so double-click preserves playback state
                    controller.togglePlayPause()
                    pokeChrome(force = true)
                    onToggleFullscreen()
                } else if (e.clickCount == 1) {
                    controller.togglePlayPause()
                    pokeChrome(force = true)
                    persistProgress()
                }
            }
        }

        canvas.addComponentListener(compListener)
        canvas.addHierarchyListener(hierarchyListener)
        canvas.addMouseMotionListener(motionAdapter)
        canvas.addMouseWheelListener(wheelListener)
        canvas.addMouseListener(mouseAdapter)
        SwingUtilities.invokeLater { tryInitializeAndPlay() }

        onDispose {
            val s = controller.state.value
            if (route.providerName != "Offline" && (s.durationMs > 0L || s.positionMs > 0L || s.isPlaying)) {
                val updateCw = state.currentRoute !is ScreenRoute.Player || state.currentRoute == route
                persistProgress(overridePositionMs = s.positionMs, updateContinueWatching = updateCw)
            }
            SwingUtilities.invokeLater {
                canvas.cursor = Cursor.getDefaultCursor()
                SwingUtilities.getWindowAncestor(canvas)?.cursor = Cursor.getDefaultCursor()
            }
            canvas.removeComponentListener(compListener)
            canvas.removeHierarchyListener(hierarchyListener)
            canvas.removeMouseMotionListener(motionAdapter)
            canvas.removeMouseWheelListener(wheelListener)
            canvas.removeMouseListener(mouseAdapter)
            controller.onLogMessage = null
            controller.dispose()
            CoroutineScope(Dispatchers.IO).launch {
                WindowsAudioBridge.restoreAllApps()
            }

            state.currentPlayerSidePanel = "NONE"
            state.qaMpvInitialized = false
            state.qaPaused = false
            state.qaPosMs = 0L
            state.qaDurMs = 0L
            state.qaActiveSource = null
            state.qaLinksCount = 0
            state.qaLastError = null
        }
    }

    // Pure Compose outer Column around heavyweight SwingPanel (zero JWindow, zero overlapping HUD)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPointerEvent(PointerEventType.Move) { pokeChrome(force = false) }
            .onPointerEvent(PointerEventType.Scroll) { pokeChrome(force = true) }
    ) {
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(tween(150)) + expandVertically(tween(150)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(150)),
        ) {
            PlayerTopBar(
                state = state,
                route = route,
                currentEp = currentEp,
                activeSourceName = activeSourceName,
                linksCount = links.size,
                isExtracting = isExtracting,
                isBuffering = mpvState.isBuffering,
                surroundMode = mpvState.surroundMode,
                isolationMode = mpvState.isolationMode,
                sidePanel = sidePanel,
                isFullscreen = isFullscreen,
                onBack = {
                    persistProgress()
                    state.navigateBack()
                },
                onTogglePanel = { target ->
                    pokeChrome()
                    sidePanel = if (sidePanel == target) PlayerSidePanel.NONE else target
                },
                onToggleFullscreen = {
                    pokeChrome()
                    onToggleFullscreen()
                },
            )
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            // Video surface box: SwingPanel + lightweight AccessibleVolumeHudOverlay
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(Color.Black)
            ) {
                SwingPanel(
                    factory = { canvas },
                    modifier = Modifier.fillMaxSize(),
                )
                AccessibleVolumeHudOverlay(
                    visible = showVolumeOsd,
                    volumePercent = mpvState.volume,
                    isMuted = mpvState.isMuted,
                    surroundLabel = mpvState.surroundMode.takeIf { it != AudioSurroundMode.OFF }?.shortLabel,
                    isolationLabel = mpvState.isolationMode.takeIf { it != AudioIsolationMode.OFF }?.shortLabel,
                    headphoneName = state.detectedHeadphoneName,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = if (showChrome) 68.dp else 20.dp),
                )
            }

            AnimatedVisibility(visible = sidePanel != PlayerSidePanel.NONE) {
                PlayerSideDrawer(
                    state = state,
                    route = route,
                    sidePanel = sidePanel,
                    mpvState = mpvState,
                    links = links,
                    isExtracting = isExtracting,
                    activeLinkIndex = activeLinkIndex,
                    onSelectPanel = {
                        pokeChrome()
                        sidePanel = it
                    },
                    onClose = {
                        pokeChrome()
                        sidePanel = PlayerSidePanel.NONE
                    },
                    onSelectLink = { link ->
                        pokeChrome()
                        triedFailedUrls.remove(link.url)
                        playLink(link, mpvState.positionMs.coerceAtLeast(0L))
                        persistProgress(sourceNameOverride = link.name)
                    },
                    onSelectAudio = { id ->
                        pokeChrome()
                        controller.selectAudioTrack(id)
                    },
                    onSelectSurroundMode = { mode ->
                        pokeChrome()
                        controller.setSurroundMode(mode)
                        state.updateAudioAccessibilityPrefs(surroundMode = mode)
                        triggerVolumeOsd()
                    },
                    onSelectIsolationMode = { mode ->
                        pokeChrome()
                        controller.setIsolationMode(mode)
                        state.updateAudioAccessibilityPrefs(isolationMode = mode)
                        triggerVolumeOsd()
                    },
                    onToggleMuteOtherApps = { enabled ->
                        pokeChrome()
                        state.updateAudioAccessibilityPrefs(muteOtherApps = enabled)
                    },
                    onToggleAccessibleVolumeBar = { enabled ->
                        pokeChrome()
                        state.updateAudioAccessibilityPrefs(accessibleVolumeBar = enabled)
                    },
                    onSelectVolumePreset = { vol ->
                        pokeChrome()
                        applyVolume(vol)
                    },
                    onSelectSubtitle = { id ->
                        pokeChrome()
                        controller.selectSubtitleTrack(id)
                    },
                    onSubScaleChange = { scale ->
                        pokeChrome()
                        controller.setSubScale(scale)
                        state.updatePlayerPrefs(subScale = scale)
                    },
                    onSubDelayDelta = { delta ->
                        pokeChrome()
                        controller.adjustSubDelay(delta)
                    },
                    onSubDelayReset = {
                        pokeChrome()
                        controller.setSubDelay(0.0)
                    },
                    onLoadExternalSubtitle = {
                        pokeChrome()
                        val owner = SwingUtilities.getWindowAncestor(canvas) as? Frame
                        val fd = FileDialog(owner, "Cargar subtítulo", FileDialog.LOAD).apply {
                            setFilenameFilter { _, name ->
                                name.endsWith(".srt", true) ||
                                    name.endsWith(".ass", true) ||
                                    name.endsWith(".vtt", true)
                            }
                            isVisible = true
                        }
                        if (fd.directory != null && fd.file != null) {
                            controller.addExternalSubtitle(File(fd.directory, fd.file).absolutePath)
                        }
                    },
                    onSelectEpisode = { ep ->
                        pokeChrome()
                        sidePanel = PlayerSidePanel.NONE
                        switchToEpisode(ep)
                    },
                )
            }
        }

        // Error Banner cleanly above BottomDock (never overlapping Canvas), surfaced once all mirrors fail
        val hasUntriedFallback = (mpvState.durationMs == 0L || mpvState.positionMs < 2000L) &&
            links.any { it.url != activeLinkUrl && it.url !in triedFailedUrls }
        if (mpvState.errorMessage != null && !hasUntriedFallback) {
            val nextSource = nextFallbackLink()
            Surface(
                color = Color(0xFF241216),
                border = BorderStroke(1.dp, Color(0xFFFF6B6B).copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = mpvState.errorMessage.orEmpty(),
                        color = Color(0xFFFF8A8A),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (nextSource != null) {
                            Button(
                                onClick = {
                                    pokeChrome()
                                    triedFailedUrls.remove(nextSource.url)
                                    playLink(
                                        nextSource,
                                        if (mpvState.durationMs > 0L) mpvState.positionMs else route.startPositionMs,
                                    )
                                    persistProgress(sourceNameOverride = nextSource.name)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = Color.White),
                            ) {
                                Text("Probar siguiente fuente", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        OutlinedButton(onClick = {
                            pokeChrome()
                            val current = activeLink
                            if (!route.localFilePath.isNullOrBlank()) {
                                controller.loadUrl(route.localFilePath, mpvState.positionMs)
                            } else if (current != null) {
                                triedFailedUrls.remove(current.url)
                                playLink(current, if (mpvState.durationMs > 0L) mpvState.positionMs else route.startPositionMs)
                            }
                        }) {
                            Text("Reintentar", color = Color.White, fontSize = 12.sp)
                        }
                        if (links.isNotEmpty()) {
                            OutlinedButton(onClick = {
                                pokeChrome()
                                sidePanel = PlayerSidePanel.SOURCES
                            }) {
                                Text("Ver Fuentes", color = Color.White, fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(onClick = {
                            persistProgress()
                            state.navigateBack()
                        }) {
                            Text("Volver", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Auto-Next Episode Countdown Banner above BottomDock (never overlapping Canvas)
        val countdown = autoNextSeconds
        if (countdown != null && nextEp != null) {
            Surface(
                color = Color(0xFF151722),
                border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val nextLabel = nextEp.name?.takeIf { it.isNotBlank() }
                        ?: nextEp.episode?.let { "Episodio $it" }
                        ?: "Siguiente episodio"
                    Text(
                        text = "Siguiente: $nextLabel en ${countdown}s...",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { autoNextCanceled = true }) {
                            Text("Cancelar", color = Color.White, fontSize = 12.sp)
                        }
                        Button(
                            onClick = { switchToEpisode(nextEp) },
                            colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = Color.White),
                        ) {
                            Icon(CloudStreamIcons.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reproducir ahora", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(tween(150)) + expandVertically(tween(150)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(150)),
        ) {
            PlayerBottomDock(
                state = state,
                mpvState = mpvState,
                skipSeconds = state.skipSeconds,
                isSeeking = isSeeking,
                seekFraction = seekFraction,
                hasPrevEpisode = hasPrevEp,
                hasNextEpisode = hasNextEp,
                isFullscreen = isFullscreen,
                onSeekChanging = { frac ->
                    pokeChrome()
                    isSeeking = true
                    seekFraction = frac.coerceIn(0f, 1f)
                },
                onSeekFinished = {
                    pokeChrome()
                    val dur = mpvState.durationMs
                    if (dur > 0L) {
                        val targetMs = (seekFraction * dur).toLong().coerceIn(0L, dur)
                        controller.seekTo(targetMs)
                        persistProgress(overridePositionMs = targetMs)
                    }
                    isSeeking = false
                },
                onTogglePlayPause = {
                    pokeChrome()
                    controller.togglePlayPause()
                    persistProgress()
                },
                onSeekRelative = { delta ->
                    pokeChrome()
                    controller.seekRelative(delta)
                },
                onSkipIntro = {
                    pokeChrome()
                    controller.seekRelative(85)
                    state.showToast("Intro saltada (+85s)")
                },
                onPrevEpisode = {
                    if (hasPrevEp) {
                        pokeChrome()
                        switchToEpisode(route.episodeList[route.currentEpisodeIndex - 1])
                    }
                },
                onNextEpisode = {
                    if (hasNextEp) {
                        pokeChrome()
                        switchToEpisode(route.episodeList[route.currentEpisodeIndex + 1])
                    }
                },
                onToggleMute = {
                    pokeChrome()
                    controller.toggleMute()
                    triggerVolumeOsd()
                },
                onVolumeChange = { vol ->
                    pokeChrome()
                    applyVolume(vol)
                },
                onCycleSpeed = {
                    pokeChrome()
                    val speeds = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0)
                    val idx = speeds.indexOfFirst { kotlin.math.abs(it - mpvState.speed) < 0.05 }
                    val next = speeds[(idx + 1) % speeds.size]
                    controller.setSpeed(next)
                    state.updatePlayerPrefs(speed = next)
                },
                onCycleScaleMode = {
                    pokeChrome()
                    val next = controller.cycleVideoScaleMode()
                    state.updateVideoScaleMode(next, showFeedback = true)
                },
                onToggleFullscreen = {
                    pokeChrome()
                    onToggleFullscreen()
                },
            )
        }
    }
}

@Composable
private fun PlayerTopBar(
    state: DesktopAppState,
    route: ScreenRoute.Player,
    currentEp: Episode?,
    activeSourceName: String,
    linksCount: Int,
    isExtracting: Boolean,
    isBuffering: Boolean,
    surroundMode: AudioSurroundMode,
    isolationMode: AudioIsolationMode,
    sidePanel: PlayerSidePanel,
    isFullscreen: Boolean,
    onBack: () -> Unit,
    onTogglePanel: (PlayerSidePanel) -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    val epSubtext = remember(route.episodeLabel, currentEp) {
        buildString {
            if (currentEp?.episode != null) {
                append("T${currentEp.season ?: 1} · Ep. ${currentEp.episode}")
                val name = route.episodeLabel?.trim().orEmpty()
                if (name.isNotEmpty() && !name.equals("Episodio ${currentEp.episode}", ignoreCase = true)) {
                    append(" — $name")
                }
            } else if (!route.episodeLabel.isNullOrBlank()) {
                append(route.episodeLabel)
            }
        }
    }

    Surface(
        color = Color(0xFF101014),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp).qaTag(state, "player_back")) {
                    Icon(CloudStreamIcons.ArrowBack, contentDescription = "Volver", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = route.title,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            color = cs.primary.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.55f)),
                            modifier = Modifier.clickable(enabled = linksCount > 0) {
                                onTogglePanel(PlayerSidePanel.SOURCES)
                            },
                        ) {
                            Text(
                                text = "Fuente: $activeSourceName",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        if (isBuffering) {
                            Surface(
                                color = Color(0xFF1D1E26),
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    CircularProgressIndicator(
                                        color = cs.primary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(12.dp),
                                    )
                                    Text("Cargando...", color = Color(0xFFD0D4E0), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    if (epSubtext.isNotEmpty()) {
                        Text(
                            text = epSubtext,
                            color = Color(0xFFB8BCC8),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (route.episodeList.size > 1) {
                    TopActionPill(
                        label = "Episodios (${route.episodeList.size})",
                        active = sidePanel == PlayerSidePanel.EPISODES,
                        modifier = Modifier.qaTag(state, "player_episodes"),
                        onClick = { onTogglePanel(PlayerSidePanel.EPISODES) },
                    )
                }
                if (linksCount > 0 || isExtracting) {
                    TopActionPill(
                        label = "Fuentes ($linksCount)",
                        active = sidePanel == PlayerSidePanel.SOURCES,
                        icon = CloudStreamIcons.Layers,
                        showSpinner = isExtracting,
                        modifier = Modifier.qaTag(state, "player_sources"),
                        onClick = { onTogglePanel(PlayerSidePanel.SOURCES) },
                    )
                }
                val hasHeadphones = !state.detectedHeadphoneName.isNullOrBlank()
                val hasActiveAudioProfile = surroundMode != AudioSurroundMode.OFF || isolationMode != AudioIsolationMode.OFF
                TopActionPill(
                    label = "Audio / 3D",
                    active = sidePanel == PlayerSidePanel.AUDIO_SUBS || hasActiveAudioProfile,
                    icon = when {
                        hasHeadphones -> CloudStreamIcons.Headphones
                        surroundMode != AudioSurroundMode.OFF -> CloudStreamIcons.SurroundSound
                        else -> CloudStreamIcons.GraphicEq
                    },
                    onClick = { onTogglePanel(PlayerSidePanel.AUDIO_SUBS) },
                )
                TopActionPill(
                    label = "Audio/Sub",
                    active = sidePanel == PlayerSidePanel.AUDIO_SUBS,
                    icon = CloudStreamIcons.Subtitles,
                    modifier = Modifier.qaTag(state, "player_subs"),
                    onClick = { onTogglePanel(PlayerSidePanel.AUDIO_SUBS) },
                )
                IconButton(onClick = onToggleFullscreen, modifier = Modifier.size(36.dp).qaTag(state, "player_fullscreen")) {
                    Icon(
                        if (isFullscreen) CloudStreamIcons.FullscreenExit else CloudStreamIcons.Fullscreen,
                        contentDescription = if (isFullscreen) "Salir de pantalla completa (F11)" else "Pantalla completa (F11)",
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun TopActionPill(
    label: String,
    active: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    showSpinner: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    Surface(
        color = if (active) cs.primary.copy(alpha = 0.28f) else Color(0xFF1D1E25),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (active) cs.primary else Color.White.copy(alpha = 0.14f)),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
            }
            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            if (showSpinner) {
                CircularProgressIndicator(
                    color = cs.primary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerSideDrawer(
    state: DesktopAppState,
    route: ScreenRoute.Player,
    sidePanel: PlayerSidePanel,
    mpvState: PlayerUiState,
    links: List<ExtractorLink>,
    isExtracting: Boolean,
    activeLinkIndex: Int,
    onSelectPanel: (PlayerSidePanel) -> Unit,
    onClose: () -> Unit,
    onSelectLink: (ExtractorLink) -> Unit,
    onSelectAudio: (Int) -> Unit,
    onSelectSurroundMode: (AudioSurroundMode) -> Unit,
    onSelectIsolationMode: (AudioIsolationMode) -> Unit,
    onToggleMuteOtherApps: (Boolean) -> Unit,
    onToggleAccessibleVolumeBar: (Boolean) -> Unit,
    onSelectVolumePreset: (Int) -> Unit,
    onSelectSubtitle: (Int?) -> Unit,
    onSubScaleChange: (Double) -> Unit,
    onSubDelayDelta: (Double) -> Unit,
    onSubDelayReset: () -> Unit,
    onLoadExternalSubtitle: () -> Unit,
    onSelectEpisode: (Episode) -> Unit,
) {
    val cs = LocalCloudStreamColors.current

    Column(
        modifier = Modifier
            .width(350.dp)
            .fillMaxHeight()
            .background(Color(0xFF141419))
            .border(1.dp, Color.White.copy(alpha = 0.1f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Drawer header + Close
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (links.isNotEmpty() || isExtracting) {
                    DrawerTabChip(
                        label = "Fuentes",
                        selected = sidePanel == PlayerSidePanel.SOURCES,
                        onClick = { onSelectPanel(PlayerSidePanel.SOURCES) },
                    )
                }
                DrawerTabChip(
                    label = "Audio/Sub",
                    selected = sidePanel == PlayerSidePanel.AUDIO_SUBS,
                    onClick = { onSelectPanel(PlayerSidePanel.AUDIO_SUBS) },
                )
                if (route.episodeList.size > 1) {
                    DrawerTabChip(
                        label = "Episodios",
                        selected = sidePanel == PlayerSidePanel.EPISODES,
                        onClick = { onSelectPanel(PlayerSidePanel.EPISODES) },
                    )
                }
            }
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(CloudStreamIcons.Close, contentDescription = "Cerrar panel", tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }

        when (sidePanel) {
            PlayerSidePanel.SOURCES -> {
                if (isExtracting) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(cs.primary.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(color = cs.primary, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                        Text("Buscando más fuentes...", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (links.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No hay fuentes disponibles todavía.", color = cs.onSurfaceVariant, fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(links, key = { idx, item -> "${idx}_${item.url}" }) { idx, link ->
                            val selected = idx == activeLinkIndex
                            val sourceQaMod = when (idx) {
                                0 -> Modifier.qaTag(state, "player_source_0")
                                1 -> Modifier.qaTag(state, "player_source_1")
                                else -> Modifier
                            }
                            Surface(
                                color = if (selected) cs.primary.copy(alpha = 0.24f) else Color(0xFF1F2028),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (selected) cs.primary else Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier.fillMaxWidth().then(sourceQaMod).clickable { onSelectLink(link) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (link.source.isNotBlank() && !link.source.equals(link.name, true)) {
                                                "${link.name} (${link.source})"
                                            } else {
                                                link.name
                                            },
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${if (link.quality > 0) "${link.quality}p" else "Auto"} • ${link.type.name}",
                                            color = Color(0xFFB4B9C6),
                                            fontSize = 11.sp,
                                        )
                                    }
                                    if (selected) {
                                        Icon(CloudStreamIcons.Check, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            PlayerSidePanel.AUDIO_SUBS -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "audio_hdr") {
                        Text("Pistas de Audio", color = cs.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    if (mpvState.audioTracks.isEmpty()) {
                        item(key = "audio_empty") {
                            Text("Sin pistas de audio detectadas", color = cs.onSurfaceVariant, fontSize = 12.sp)
                        }
                    } else {
                        items(mpvState.audioTracks, key = { "aud_${it.id}" }) { track ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (track.selected) cs.primary.copy(alpha = 0.24f) else Color(0xFF1F2028))
                                    .clickable { onSelectAudio(track.id) }
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(track.displayLabel(), color = Color.White, fontSize = 13.sp)
                                if (track.selected) Icon(CloudStreamIcons.Check, contentDescription = null, tint = cs.primary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    item(key = "audio_surround") {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = buildString {
                                append("Sonido Envolvente (Auriculares)")
                                state.detectedHeadphoneName?.takeIf { it.isNotBlank() }?.let {
                                    append(" · $it")
                                }
                            },
                            color = cs.primary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AudioSurroundMode.entries.forEach { mode ->
                                DrawerTabChip(
                                    label = mode.shortLabel,
                                    selected = mpvState.surroundMode == mode,
                                    onClick = { onSelectSurroundMode(mode) },
                                )
                            }
                        }
                    }

                    item(key = "audio_isolation") {
                        Spacer(Modifier.height(4.dp))
                        Text("Aislamiento de Sonido", color = cs.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AudioIsolationMode.entries.forEach { mode ->
                                DrawerTabChip(
                                    label = mode.shortLabel,
                                    selected = mpvState.isolationMode == mode,
                                    onClick = { onSelectIsolationMode(mode) },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        DrawerToggleRow(
                            label = "Atenuar otras apps de Windows",
                            checked = state.muteOtherAppsOnPlay,
                            onCheckedChange = onToggleMuteOtherApps,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Optimizado para auriculares Bluetooth sin ANC físico (ej. Redmi Buds 6 Play): enfoca diálogos y atenúa otras apps.",
                            color = cs.onSurfaceVariant,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                        )
                    }

                    item(key = "audio_volume_mixer") {
                        Spacer(Modifier.height(4.dp))
                        Text("Volumen Accesible y Mezclador", color = cs.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        DrawerToggleRow(
                            label = "Barra accesible ±5% y boost",
                            checked = state.accessibleVolumeBarEnabled,
                            onCheckedChange = onToggleAccessibleVolumeBar,
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(50, 100, 135, 170, 200).forEach { preset ->
                                DrawerTabChip(
                                    label = "$preset%",
                                    selected = kotlin.math.abs(mpvState.volume - preset) <= 2,
                                    onClick = { onSelectVolumePreset(preset) },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = { WindowsAudioBridge.openWindowsVolumeMixer() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("Mezclador Windows", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = { WindowsAudioBridge.openWindowsSpatialSoundSettings() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("Windows Sonic", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    item(key = "subs_hdr") {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Subtítulos", color = cs.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            TextButton(onClick = onLoadExternalSubtitle) {
                                Text("+ Cargar .srt/.ass/.vtt", color = cs.primary, fontSize = 12.sp)
                            }
                        }
                    }
                    item(key = "subs_off") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (mpvState.activeSubtitleId == null) cs.primary.copy(alpha = 0.24f) else Color(0xFF1F2028))
                                .clickable { onSelectSubtitle(null) }
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Desactivados", color = Color.White, fontSize = 13.sp)
                            if (mpvState.activeSubtitleId == null) Icon(CloudStreamIcons.Check, contentDescription = null, tint = cs.primary, modifier = Modifier.size(16.dp))
                        }
                    }
                    items(mpvState.subtitleTracks, key = { "sub_${it.id}" }) { track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (track.selected) cs.primary.copy(alpha = 0.24f) else Color(0xFF1F2028))
                                .clickable { onSelectSubtitle(track.id) }
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(track.displayLabel(), color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (track.selected) Icon(CloudStreamIcons.Check, contentDescription = null, tint = cs.primary, modifier = Modifier.size(16.dp))
                        }
                    }

                    item(key = "subs_tuning") {
                        Spacer(Modifier.height(6.dp))
                        Text("Tamaño de subtítulos", color = cs.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0.7, 1.0, 1.3, 1.6).forEach { scale ->
                                val selected = kotlin.math.abs(mpvState.subScale - scale) < 0.08
                                DrawerTabChip(
                                    label = "${"%.1f".format(scale)}x",
                                    selected = selected,
                                    onClick = { onSubScaleChange(scale) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Desfase: ${"%.1f".format(mpvState.subDelaySec)}s (teclas Z / X)",
                            color = cs.primary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DrawerTabChip(label = "-0.5s", selected = false, onClick = { onSubDelayDelta(-0.5) })
                            DrawerTabChip(label = "0.0s", selected = kotlin.math.abs(mpvState.subDelaySec) < 0.05, onClick = onSubDelayReset)
                            DrawerTabChip(label = "+0.5s", selected = false, onClick = { onSubDelayDelta(0.5) })
                        }
                    }
                }
            }

            PlayerSidePanel.EPISODES -> {
                var epFilter by remember { mutableStateOf("") }
                var reversed by remember { mutableStateOf(false) }

                val filteredEpisodes = remember(route.episodeList, epFilter, reversed) {
                    val q = epFilter.trim()
                    val indexed = route.episodeList.withIndex().toList()
                    val matching = if (q.isEmpty()) {
                        indexed
                    } else {
                        indexed.filter { (_, ep) ->
                            ep.episode?.toString()?.contains(q, ignoreCase = true) == true ||
                                ep.name?.contains(q, ignoreCase = true) == true
                        }
                    }
                    if (reversed) matching.asReversed() else matching
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = epFilter,
                        onValueChange = { epFilter = it },
                        placeholder = { Text("Buscar ep...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { state.isPlayerTextInputFocused = it.isFocused },
                    )
                    FilterChip(
                        selected = reversed,
                        onClick = { reversed = !reversed },
                        label = { Text(if (reversed) "Últ → 1" else "1 → Últ", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = cs.primary,
                            selectedLabelColor = Color.White,
                        ),
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filteredEpisodes, key = { "ep_${it.index}_${it.value.data}" }) { (origIdx, ep) ->
                        val isCurrent = origIdx == route.currentEpisodeIndex
                        val epProg = state.episodeProgressByUrl[ep.data]
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isCurrent) cs.primary.copy(alpha = 0.24f) else Color(0xFF1F2028))
                                .border(
                                    width = 1.dp,
                                    color = if (isCurrent) cs.primary else Color.White.copy(alpha = 0.06f),
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable { onSelectEpisode(ep) }
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = buildString {
                                        if (ep.season != null && ep.episode != null) {
                                            append("T${ep.season} · Ep. ${ep.episode} · ")
                                        } else if (ep.episode != null) {
                                            append("Ep. ${ep.episode} · ")
                                        }
                                        append(ep.name ?: "Episodio ${ep.episode ?: origIdx + 1}")
                                    },
                                    color = Color.White,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isCurrent) {
                                    Icon(CloudStreamIcons.Play, contentDescription = null, tint = cs.primary, modifier = Modifier.size(16.dp))
                                }
                            }
                            if (epProg != null && epProg.durationMs > 0L) {
                                val frac = (epProg.positionMs.toFloat() / epProg.durationMs.toFloat()).coerceIn(0f, 1f)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        color = cs.primary,
                                        trackColor = Color.White.copy(alpha = 0.2f),
                                        modifier = Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)),
                                    )
                                    Text(
                                        "${formatTimeMs(epProg.positionMs)}/${formatTimeMs(epProg.durationMs)}",
                                        color = Color(0xFFB4B9C6),
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            PlayerSidePanel.NONE -> Unit
        }
    }
}

@Composable
private fun DrawerToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF1F2028))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun DrawerTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    Surface(
        color = if (selected) cs.primary else Color(0xFF23242D),
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun PlayerBottomDock(
    state: DesktopAppState,
    mpvState: PlayerUiState,
    skipSeconds: Int,
    isSeeking: Boolean,
    seekFraction: Float,
    hasPrevEpisode: Boolean,
    hasNextEpisode: Boolean,
    isFullscreen: Boolean,
    onSeekChanging: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekRelative: (Int) -> Unit,
    onSkipIntro: () -> Unit,
    onPrevEpisode: () -> Unit,
    onNextEpisode: () -> Unit,
    onToggleMute: () -> Unit,
    onVolumeChange: (Int) -> Unit,
    onCycleSpeed: () -> Unit,
    onCycleScaleMode: () -> Unit,
    onToggleFullscreen: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    val durMs = mpvState.durationMs.coerceAtLeast(0L)
    val sliderValue = if (isSeeking) {
        seekFraction.coerceIn(0f, 1f)
    } else if (durMs > 0L) {
        (mpvState.positionMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val displayPosMs = if (isSeeking && durMs > 0L) {
        (seekFraction * durMs).toLong().coerceIn(0L, durMs)
    } else {
        mpvState.positionMs.coerceAtLeast(0L)
    }

    Surface(
        color = Color(0xFF101014),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Slider(
                value = sliderValue,
                enabled = durMs > 0L,
                onValueChange = onSeekChanging,
                onValueChangeFinished = onSeekFinished,
                colors = SliderDefaults.colors(
                    thumbColor = cs.primary,
                    activeTrackColor = cs.primary,
                    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                ),
                modifier = Modifier.fillMaxWidth().height(24.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(36.dp).qaTag(state, "player_play_pause")) {
                        Icon(
                            if (mpvState.isPaused) CloudStreamIcons.Play else CloudStreamIcons.Pause,
                            contentDescription = if (mpvState.isPaused) "Reproducir" else "Pausar",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    IconButton(onClick = { onSeekRelative(-skipSeconds) }, modifier = Modifier.size(34.dp).qaTag(state, "player_back10")) {
                        Icon(CloudStreamIcons.Replay10, contentDescription = "-${skipSeconds}s", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = { onSeekRelative(skipSeconds) }, modifier = Modifier.size(34.dp).qaTag(state, "player_fwd10")) {
                        Icon(CloudStreamIcons.Forward10, contentDescription = "+${skipSeconds}s", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    Surface(
                        color = Color(0xFF1D1E25),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier.clickable(onClick = onSkipIntro),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(CloudStreamIcons.FastForward, contentDescription = "Saltar intro", tint = cs.primary, modifier = Modifier.size(15.dp))
                            Text("+85s", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (hasPrevEpisode) {
                        IconButton(onClick = onPrevEpisode, modifier = Modifier.size(34.dp).qaTag(state, "player_prev_ep")) {
                            Icon(CloudStreamIcons.SkipPrevious, contentDescription = "Episodio anterior", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                    if (hasNextEpisode) {
                        Surface(
                            color = Color(0xFF1D1E25),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                            modifier = Modifier.qaTag(state, "player_next_ep").clickable(onClick = onNextEpisode),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(CloudStreamIcons.SkipNext, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                Text("Sig. Ep.", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${formatTimeMs(displayPosMs)} / ${formatTimeMs(durMs)}",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AccessibleVolumeControlBar(
                        volumePercent = mpvState.volume,
                        isMuted = mpvState.isMuted,
                        accessibleMode = state.accessibleVolumeBarEnabled,
                        onToggleMute = onToggleMute,
                        onVolumeChange = onVolumeChange,
                    )
                    Surface(
                        color = Color(0xFF1D1E25),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier.qaTag(state, "player_scale").clickable(onClick = onCycleScaleMode),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(CloudStreamIcons.AspectRatio, contentDescription = "Reescalado", tint = Color.White, modifier = Modifier.size(15.dp))
                            Text(mpvState.scaleMode.shortLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Surface(
                        color = Color(0xFF1D1E25),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                        modifier = Modifier.clickable(onClick = onCycleSpeed),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(CloudStreamIcons.Speed, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                            Text("${"%.2g".format(mpvState.speed)}x", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = onToggleFullscreen, modifier = Modifier.size(34.dp)) {
                        Icon(
                            if (isFullscreen) CloudStreamIcons.FullscreenExit else CloudStreamIcons.Fullscreen,
                            contentDescription = if (isFullscreen) "Salir de pantalla completa" else "Pantalla completa",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

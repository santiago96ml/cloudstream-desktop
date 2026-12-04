package com.lagradost.desktop.player

import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.awt.Component
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class MpvTrackInfo(
    val id: Int,
    val type: String, // "audio" | "sub" | "video"
    val title: String?,
    val lang: String?,
    val selected: Boolean,
) {
    fun displayLabel(): String = buildString {
        if (!title.isNullOrBlank()) append(title) else append("Pista #$id")
        if (!lang.isNullOrBlank()) append(" (${lang.uppercase()})")
    }
}

enum class VideoScaleMode(
    val label: String,
    val shortLabel: String,
    val keepAspect: Boolean,
    val panscan: Double,
) {
    FILL(
        label = "Llenar pantalla (Estirar)",
        shortLabel = "Llenar",
        keepAspect = false,
        panscan = 0.0,
    ),
    ZOOM(
        label = "Zoom (Recortar)",
        shortLabel = "Zoom",
        keepAspect = true,
        panscan = 1.0,
    ),
    FIT(
        label = "Ajustar (Original)",
        shortLabel = "Ajustar",
        keepAspect = true,
        panscan = 0.0,
    ),
}

data class PlayerUiState(
    val isInitialized: Boolean = false,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val isBuffering: Boolean = false,
    val eofReached: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Int = 100,
    val isMuted: Boolean = false,
    val speed: Double = 1.0,
    val subScale: Double = 1.0,
    val subDelaySec: Double = 0.0,
    val scaleMode: VideoScaleMode = VideoScaleMode.FILL,
    val surroundMode: AudioSurroundMode = AudioSurroundMode.OFF,
    val isolationMode: AudioIsolationMode = AudioIsolationMode.OFF,
    val audioFilterChain: String = "",
    val audioTracks: List<MpvTrackInfo> = emptyList(),
    val subtitleTracks: List<MpvTrackInfo> = emptyList(),
    val activeAudioId: Int? = null,
    val activeSubtitleId: Int? = null,
    val errorMessage: String? = null,
    val errorId: Long = 0L,
)

/**
 * Hardware-accelerated Windows `libmpv` controller with idempotent disposal
 * and reactive state flow updates.
 */
class MpvController(
    private val hardwareDecode: Boolean = true,
    initialScaleMode: VideoScaleMode = VideoScaleMode.FILL,
    initialVolume: Int = 100,
    initialSpeed: Double = 1.0,
    initialSubScale: Double = 1.0,
    initialSurroundMode: AudioSurroundMode = AudioSurroundMode.OFF,
    initialIsolationMode: AudioIsolationMode = AudioIsolationMode.OFF,
) {
    private val mpvLock = Any()
    private var lib: MpvLibrary? = null
    private var handle: Pointer? = null
    private val disposed = AtomicBoolean(false)
    private var pollThread: Thread? = null

    @Volatile
    private var currentScaleMode: VideoScaleMode = initialScaleMode

    @Volatile
    private var currentVolume: Int = initialVolume.coerceIn(0, 200)

    @Volatile
    private var currentSpeed: Double = initialSpeed.coerceIn(0.25, 3.0)

    @Volatile
    private var currentSubScale: Double = initialSubScale.coerceIn(0.4, 2.5)

    @Volatile
    private var currentSurroundMode: AudioSurroundMode = initialSurroundMode

    @Volatile
    private var currentIsolationMode: AudioIsolationMode = initialIsolationMode

    @Volatile
    private var pendingResumeMs: Long = 0L

    @Volatile
    private var seekHoldTargetMs: Long = -1L

    @Volatile
    private var seekHoldUntilMs: Long = 0L

    @Volatile
    private var isLoadingFile: Boolean = false

    @Volatile
    private var eofNotified: Boolean = false

    var onPlaybackError: ((String) -> Unit)? = null
    var onEofReached: (() -> Unit)? = null
    var onLogMessage: ((level: String, prefix: String, text: String) -> Unit)? = null

    private val _state = MutableStateFlow(
        PlayerUiState(
            scaleMode = initialScaleMode,
            volume = currentVolume,
            speed = currentSpeed,
            subScale = currentSubScale,
            surroundMode = currentSurroundMode,
            isolationMode = currentIsolationMode,
            audioFilterChain = AudioProfileEngine.buildMpvAudioFilterChain(
                currentSurroundMode,
                currentIsolationMode,
                currentVolume,
            ),
        )
    )
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    @Synchronized
    fun initialize(videoSurface: Component? = null, headlessNullVo: Boolean = false) {
        if (handle != null || disposed.get()) return
        val mpv = MpvLibrary.load()
        val ptr = mpv.mpv_create() ?: error("mpv_create returned null")

        val wid = if (videoSurface != null && videoSurface.isDisplayable) {
            runCatching { Native.getComponentID(videoSurface) }.getOrDefault(0L)
        } else 0L

        if (wid != 0L) {
            mpv.mpv_set_option_string(ptr, "wid", wid.toString())
            mpv.mpv_set_option_string(ptr, "vo", "gpu")
            mpv.mpv_set_option_string(ptr, "gpu-api", "d3d11")
            mpv.mpv_set_option_string(ptr, "force-window", "immediate")
        } else if (headlessNullVo) {
            mpv.mpv_set_option_string(ptr, "vo", "null")
            mpv.mpv_set_option_string(ptr, "ao", "null")
        }

        mpv.mpv_set_option_string(ptr, "hwdec", if (hardwareDecode) "auto-safe" else "no")
        mpv.mpv_set_option_string(ptr, "keep-open", "yes")
        mpv.mpv_set_option_string(ptr, "video-unscaled", "no")
        mpv.mpv_set_option_string(ptr, "hidpi-window-scale", "no")
        mpv.mpv_set_option_string(ptr, "keepaspect", if (currentScaleMode.keepAspect) "yes" else "no")
        mpv.mpv_set_option_string(ptr, "panscan", "%.2f".format(Locale.US, currentScaleMode.panscan))
        mpv.mpv_set_option_string(ptr, "osc", "no")
        mpv.mpv_set_option_string(ptr, "osd-level", "0")
        mpv.mpv_set_option_string(ptr, "input-default-bindings", "no")
        mpv.mpv_set_option_string(ptr, "input-vo-keyboard", "no")
        mpv.mpv_set_option_string(ptr, "input-cursor", "no")
        mpv.mpv_set_option_string(ptr, "ytdl", "no")
        mpv.mpv_set_option_string(ptr, "cache", "yes")
        mpv.mpv_set_option_string(ptr, "demuxer-max-bytes", "150MiB")
        mpv.mpv_set_option_string(ptr, "sub-auto", "fuzzy")
        mpv.mpv_set_option_string(ptr, "hr-seek", "yes")
        mpv.mpv_set_option_string(ptr, "hr-seek-framedrop", "yes")
        mpv.mpv_set_option_string(ptr, "volume-max", "200")
        mpv.mpv_set_option_string(ptr, "volume", currentVolume.toString())
        val initialAf = AudioProfileEngine.buildMpvAudioFilterChain(
            currentSurroundMode,
            currentIsolationMode,
            currentVolume,
        )
        if (initialAf.isNotBlank()) {
            mpv.mpv_set_option_string(ptr, "af", initialAf)
        }
        mpv.mpv_set_option_string(ptr, "speed", "%.2f".format(Locale.US, currentSpeed))
        mpv.mpv_set_option_string(ptr, "sub-scale", "%.2f".format(Locale.US, currentSubScale))
        mpv.mpv_set_option_string(ptr, "demuxer-lavf-o", "allowed_extensions=ALL")
        mpv.mpv_set_option_string(ptr, "tls-verify", "no")
        mpv.mpv_set_option_string(ptr, "network-timeout", "25")
        mpv.mpv_set_option_string(ptr, "stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=4")

        val rc = mpv.mpv_initialize(ptr)
        if (rc < 0) {
            val err = mpv.mpv_error_string(rc)
            mpv.mpv_terminate_destroy(ptr)
            error("mpv_initialize failed ($rc): $err")
        }
        mpv.mpv_request_log_messages(ptr, "warn")

        synchronized(mpvLock) {
            lib = mpv
            handle = ptr
        }
        _state.update { it.copy(isInitialized = true, errorMessage = null, audioFilterChain = initialAf) }
        startEventLoop()
    }

    private inline fun withMpv(block: (MpvLibrary, Pointer) -> Unit) {
        synchronized(mpvLock) {
            val ptr = handle ?: return
            val mpv = lib ?: return
            block(mpv, ptr)
        }
    }

    fun loadUrl(url: String, startPositionMs: Long = 0L) {
        val resumeMs = startPositionMs.coerceAtLeast(0L)
        withMpv { mpv, ptr ->
            pendingResumeMs = resumeMs
            seekHoldTargetMs = -1L
            seekHoldUntilMs = 0L
            isLoadingFile = true
            eofNotified = false
            _state.update {
                it.copy(
                    isPaused = false,
                    isBuffering = true,
                    eofReached = false,
                    errorMessage = null,
                    positionMs = resumeMs,
                )
            }
            if (resumeMs > 1000L) {
                val sec = resumeMs / 1000.0
                mpv.mpv_set_property_string(ptr, "start", "%.2f".format(Locale.US, sec))
            } else {
                mpv.mpv_set_property_string(ptr, "start", "none")
            }
            mpv.mpv_set_property_string(ptr, "pause", "no")
            mpv.mpv_command_async(ptr, 1L, arrayOf("loadfile", url, "replace", null))
        }
    }

    fun togglePlayPause() {
        withMpv { mpv, ptr ->
            val nextPaused = !_state.value.isPaused
            mpv.mpv_set_property_string(ptr, "pause", if (nextPaused) "yes" else "no")
            _state.update { prev ->
                prev.copy(
                    isPaused = nextPaused,
                    isPlaying = if (nextPaused) false else prev.durationMs > 0L,
                )
            }
        }
    }

    fun setPaused(pause: Boolean) {
        withMpv { mpv, ptr ->
            mpv.mpv_set_property_string(ptr, "pause", if (pause) "yes" else "no")
            _state.update { prev ->
                prev.copy(
                    isPaused = pause,
                    isPlaying = if (pause) false else prev.durationMs > 0L,
                )
            }
        }
    }

    fun seekTo(ms: Long) {
        withMpv { mpv, ptr ->
            val dur = _state.value.durationMs
            val clampedMs = if (dur > 0L) ms.coerceIn(0L, dur) else ms.coerceAtLeast(0L)
            if (isLoadingFile) {
                pendingResumeMs = clampedMs
            }
            seekHoldTargetMs = clampedMs
            seekHoldUntilMs = System.currentTimeMillis() + 650L
            val sec = clampedMs / 1000.0
            mpv.mpv_command_async(ptr, 2L, arrayOf("seek", "%.2f".format(Locale.US, sec), "absolute+exact", null))
            _state.update { prev ->
                val target = if (prev.durationMs > 0L) clampedMs.coerceIn(0L, prev.durationMs) else clampedMs
                prev.copy(positionMs = target, eofReached = false)
            }
        }
    }

    fun seekRelative(deltaSeconds: Int) {
        withMpv { mpv, ptr ->
            val prevState = _state.value
            val raw = prevState.positionMs + deltaSeconds * 1000L
            val target = if (prevState.durationMs > 0L) raw.coerceIn(0L, prevState.durationMs) else raw.coerceAtLeast(0L)
            seekHoldTargetMs = target
            seekHoldUntilMs = System.currentTimeMillis() + 650L
            mpv.mpv_command_async(ptr, 3L, arrayOf("seek", deltaSeconds.toString(), "relative+exact", null))
            _state.update { prev ->
                prev.copy(positionMs = target)
            }
        }
    }

    fun setVolume(vol: Int) {
        val prev = currentVolume
        val clamped = vol.coerceIn(0, 200)
        currentVolume = clamped
        val crossedLimiterThreshold = (prev <= 100) != (clamped <= 100)
        val updatedChain = if (crossedLimiterThreshold) {
            AudioProfileEngine.buildMpvAudioFilterChain(
                currentSurroundMode,
                currentIsolationMode,
                clamped,
            )
        } else {
            null
        }
        withMpv { mpv, ptr ->
            mpv.mpv_set_property_string(ptr, "volume", clamped.toString())
            if (updatedChain != null) {
                applyAudioFilterChainLocked(mpv, ptr, updatedChain)
            }
        }
        _state.update {
            if (updatedChain != null) {
                it.copy(volume = clamped, audioFilterChain = updatedChain)
            } else {
                it.copy(volume = clamped)
            }
        }
    }

    fun setSurroundMode(mode: AudioSurroundMode) {
        currentSurroundMode = mode
        applyAudioFilterChain()
    }

    fun setIsolationMode(mode: AudioIsolationMode) {
        currentIsolationMode = mode
        applyAudioFilterChain()
    }

    private fun applyAudioFilterChain() {
        val surround = currentSurroundMode
        val isolation = currentIsolationMode
        val chain = AudioProfileEngine.buildMpvAudioFilterChain(surround, isolation, currentVolume)
        withMpv { mpv, ptr ->
            applyAudioFilterChainLocked(mpv, ptr, chain)
        }
        _state.update {
            it.copy(
                surroundMode = surround,
                isolationMode = isolation,
                audioFilterChain = chain,
            )
        }
    }

    private fun applyAudioFilterChainLocked(mpv: MpvLibrary, ptr: Pointer, chain: String) {
        mpv.mpv_set_property_string(ptr, "af", chain)
    }

    fun toggleMute() {
        withMpv { mpv, ptr ->
            val next = !_state.value.isMuted
            mpv.mpv_set_property_string(ptr, "mute", if (next) "yes" else "no")
            _state.update { it.copy(isMuted = next) }
        }
    }

    fun setSpeed(rate: Double) {
        val clamped = rate.coerceIn(0.25, 3.0)
        currentSpeed = clamped
        withMpv { mpv, ptr ->
            mpv.mpv_set_property_string(ptr, "speed", "%.2f".format(Locale.US, clamped))
            _state.update { it.copy(speed = clamped) }
        }
    }

    fun setSubScale(scale: Double) {
        val clamped = scale.coerceIn(0.4, 2.5)
        currentSubScale = clamped
        withMpv { mpv, ptr ->
            mpv.mpv_set_property_string(ptr, "sub-scale", "%.2f".format(Locale.US, clamped))
            _state.update { it.copy(subScale = clamped) }
        }
    }

    fun setSubDelay(delaySec: Double) {
        val clamped = delaySec.coerceIn(-10.0, 10.0)
        withMpv { mpv, ptr ->
            mpv.mpv_set_property_string(ptr, "sub-delay", "%.2f".format(Locale.US, clamped))
            _state.update { it.copy(subDelaySec = clamped) }
        }
    }

    fun adjustSubDelay(deltaSec: Double) {
        setSubDelay(_state.value.subDelaySec + deltaSec)
    }

    fun setVideoScaleMode(mode: VideoScaleMode) {
        currentScaleMode = mode
        withMpv { mpv, ptr ->
            mpv.mpv_set_property_string(ptr, "video-unscaled", "no")
            mpv.mpv_set_property_string(ptr, "keepaspect", if (mode.keepAspect) "yes" else "no")
            mpv.mpv_set_property_string(ptr, "panscan", "%.2f".format(Locale.US, mode.panscan))
        }
        _state.update { it.copy(scaleMode = mode) }
    }

    fun cycleVideoScaleMode(): VideoScaleMode {
        val entries = VideoScaleMode.entries
        val next = entries[(entries.indexOf(currentScaleMode) + 1) % entries.size]
        setVideoScaleMode(next)
        return next
    }

    fun selectAudioTrack(id: Int) {
        withMpv { mpv, ptr ->
            mpv.mpv_set_property_string(ptr, "aid", id.toString())
        }
    }

    fun selectSubtitleTrack(id: Int?) {
        withMpv { mpv, ptr ->
            mpv.mpv_set_property_string(ptr, "sid", id?.toString() ?: "no")
        }
    }

    fun addExternalSubtitle(pathOrUrl: String) {
        withMpv { mpv, ptr ->
            mpv.mpv_command_async(ptr, 4L, arrayOf("sub-add", pathOrUrl, "select", null))
        }
    }

    private fun startEventLoop() {
        pollThread = Thread({
            while (!disposed.get()) {
                val ptr = handle ?: break
                val mpv = lib ?: break
                try {
                    var shutdown = false
                    var ev = mpv.mpv_wait_event(ptr, 0.25)
                    while (ev != null && ev.event_id != MpvLibrary.MPV_EVENT_NONE) {
                        if (disposed.get()) {
                            shutdown = true
                            break
                        }
                        when (ev.event_id) {
                            MpvLibrary.MPV_EVENT_SHUTDOWN -> {
                                shutdown = true
                                break
                            }
                            MpvLibrary.MPV_EVENT_LOG_MESSAGE -> {
                                val dataPtr = ev.data
                                if (dataPtr != null) {
                                    val logMsg = MpvLogMessage(dataPtr)
                                    val lvl = logMsg.level?.trim().orEmpty()
                                    val pfx = logMsg.prefix?.trim().orEmpty()
                                    val txt = logMsg.text?.trim().orEmpty()
                                    if (txt.isNotEmpty()) {
                                        runCatching { onLogMessage?.invoke(lvl, pfx, txt) }
                                    }
                                }
                            }
                            MpvLibrary.MPV_EVENT_START_FILE -> {
                                isLoadingFile = true
                                eofNotified = false
                            }
                            MpvLibrary.MPV_EVENT_FILE_LOADED -> {
                                isLoadingFile = false
                                _state.update { it.copy(errorMessage = null) }
                                val resume = pendingResumeMs
                                if (resume > 1000L) {
                                    pendingResumeMs = 0L
                                    val sec = resume / 1000.0
                                    withMpv { m, p ->
                                        m.mpv_command_async(
                                            p,
                                            2L,
                                            arrayOf("seek", "%.2f".format(Locale.US, sec), "absolute", null),
                                        )
                                    }
                                }
                            }
                            MpvLibrary.MPV_EVENT_END_FILE -> {
                                isLoadingFile = false
                                val dataPtr = ev.data
                                if (dataPtr != null) {
                                    val endFile = MpvEventEndFile(dataPtr)
                                    if (endFile.reason == MpvLibrary.MPV_END_FILE_REASON_ERROR && endFile.error < 0) {
                                        val err = mpv.mpv_error_string(endFile.error)
                                        val msg = "Error de reproducción: $err"
                                        _state.update { it.copy(errorMessage = msg, isBuffering = false, errorId = it.errorId + 1L) }
                                        onPlaybackError?.invoke(msg)
                                    } else if (endFile.reason == MpvLibrary.MPV_END_FILE_REASON_EOF) {
                                        _state.update { it.copy(eofReached = true, isBuffering = false) }
                                        if (!eofNotified) {
                                            eofNotified = true
                                            onEofReached?.invoke()
                                        }
                                    }
                                }
                            }
                        }
                        ev = mpv.mpv_wait_event(ptr, 0.0)
                    }
                    if (shutdown || disposed.get()) break
                    syncProperties()
                } catch (_: Throwable) {
                    if (disposed.get()) break
                }
            }
        }, "MpvEventLoop").apply {
            isDaemon = true
            start()
        }
    }

    private fun syncProperties() {
        if (disposed.get()) return
        var notifyEof = false
        synchronized(mpvLock) {
            if (disposed.get()) return
            val ptr = handle ?: return
            val mpv = lib ?: return

            val posSec = getStringProp(mpv, ptr, "time-pos")?.toDoubleOrNull() ?: 0.0
            val durSec = getStringProp(mpv, ptr, "duration")?.toDoubleOrNull() ?: 0.0
            val paused = getStringProp(mpv, ptr, "pause") == "yes"
            val idle = getStringProp(mpv, ptr, "idle-active") == "yes"
            val caching = getStringProp(mpv, ptr, "paused-for-cache") == "yes"
            val seeking = getStringProp(mpv, ptr, "seeking") == "yes"
            val eof = getStringProp(mpv, ptr, "eof-reached") == "yes"
            val vol = getStringProp(mpv, ptr, "volume")?.toDoubleOrNull()?.toInt() ?: _state.value.volume
            val muted = getStringProp(mpv, ptr, "mute") == "yes"
            val spd = getStringProp(mpv, ptr, "speed")?.toDoubleOrNull() ?: _state.value.speed

            val trackCount = getStringProp(mpv, ptr, "track-list/count")?.toIntOrNull() ?: 0
            val audioList = mutableListOf<MpvTrackInfo>()
            val subList = mutableListOf<MpvTrackInfo>()
            var selAudio: Int? = null
            var selSub: Int? = null
            for (i in 0 until trackCount.coerceAtMost(40)) {
                val type = getStringProp(mpv, ptr, "track-list/$i/type") ?: continue
                val id = getStringProp(mpv, ptr, "track-list/$i/id")?.toIntOrNull() ?: continue
                val title = getStringProp(mpv, ptr, "track-list/$i/title")
                val lang = getStringProp(mpv, ptr, "track-list/$i/lang")
                val selected = getStringProp(mpv, ptr, "track-list/$i/selected") == "yes"
                val info = MpvTrackInfo(id = id, type = type, title = title, lang = lang, selected = selected)
                if (type == "audio") {
                    audioList += info
                    if (selected) selAudio = id
                } else if (type == "sub") {
                    subList += info
                    if (selected) selSub = id
                }
            }

            if (!idle && !isLoadingFile) {
                if (eof && !eofNotified) {
                    eofNotified = true
                    notifyEof = true
                } else if (!eof) {
                    eofNotified = false
                }
            }

            _state.update { prev ->
                val computedPosMs = (posSec * 1000.0).toLong().coerceAtLeast(0L)
                val holdTarget = seekHoldTargetMs
                val holdActive = holdTarget >= 0L && System.currentTimeMillis() < seekHoldUntilMs
                val finalPosMs = when {
                    holdTarget >= 0L && kotlin.math.abs(computedPosMs - holdTarget) <= 1_000L -> {
                        seekHoldTargetMs = -1L
                        computedPosMs
                    }
                    holdActive -> holdTarget
                    posSec == 0.0 && (pendingResumeMs > 1000L || seeking) -> prev.positionMs
                    else -> {
                        seekHoldTargetMs = -1L
                        computedPosMs
                    }
                }
                prev.copy(
                    isPlaying = !paused && !idle,
                    isPaused = paused,
                    isBuffering = isLoadingFile || caching,
                    eofReached = if (idle) prev.eofReached else eof,
                    positionMs = finalPosMs,
                    durationMs = (durSec * 1000.0).toLong().coerceAtLeast(0L),
                    volume = vol,
                    isMuted = muted,
                    speed = spd,
                    audioTracks = audioList,
                    subtitleTracks = subList,
                    activeAudioId = selAudio,
                    activeSubtitleId = selSub,
                )
            }
        }
        if (notifyEof) {
            onEofReached?.invoke()
        }
    }

    private fun getStringProp(mpv: MpvLibrary, ptr: Pointer, name: String): String? {
        val p = mpv.mpv_get_property_string(ptr, name) ?: return null
        return try {
            p.getString(0, "UTF-8")
        } finally {
            mpv.mpv_free(p)
        }
    }

    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        val t = pollThread
        pollThread = null
        runCatching { t?.join(600) }
        synchronized(this) {
            synchronized(mpvLock) {
                val ptr = handle
                handle = null
                if (ptr != null) {
                    runCatching { lib?.mpv_terminate_destroy(ptr) }
                }
            }
        }
    }
}

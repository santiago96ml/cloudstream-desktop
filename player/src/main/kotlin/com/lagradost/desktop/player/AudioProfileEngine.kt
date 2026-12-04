package com.lagradost.desktop.player

enum class AudioSurroundMode(
    val label: String,
    val shortLabel: String,
) {
    OFF("Estéreo original", "Estéreo"),
    HEADPHONE_SURROUND("Envolvente Auriculares (3D)", "3D Auric."),
    CINEMA_3D("Cine Envolvente (Sala)", "Cine 3D"),
}

enum class AudioIsolationMode(
    val label: String,
    val shortLabel: String,
    val duckOtherAppsPercent: Int,
) {
    OFF("Desactivado", "Normal", 100),
    VOICE_FOCUS("Enfoque de Voces + Atenuar apps", "Voces", 8),
    MAX_ISOLATION("Aislamiento Total + Boost seguro", "Aislado", 0),
}

/**
 * Builds libmpv FFmpeg `lavfi` audio filter chains for virtual surround,
 * dialogue clarity / isolation, and soft peak limiting during >100% volume boost.
 */
object AudioProfileEngine {
    private const val HEADPHONE_SURROUND_FILTER =
        "extrastereo=m=1.45,equalizer=f=65:t=q:w=1.2:g=2.5,equalizer=f=8500:t=q:w=1.4:g=2.0"

    private const val CINEMA_3D_FILTER =
        "extrastereo=m=1.75,aecho=0.85:0.88:22|35:0.18|0.10,equalizer=f=60:t=q:w=1.1:g=3.5,equalizer=f=3200:t=q:w=1.2:g=1.5"

    private const val VOICE_FOCUS_FILTER =
        "highpass=f=75,equalizer=f=2400:t=q:w=1.2:g=3.5,dynaudnorm=f=150:g=11:p=0.92:m=6"

    private const val MAX_ISOLATION_FILTER =
        "highpass=f=90,equalizer=f=2500:t=q:w=1.1:g=4.5,dynaudnorm=f=120:g=9:p=0.95:m=8"

    private const val SAFETY_LIMITER_FILTER =
        "alimiter=limit=0.95:attack=5:release=50"

    fun buildMpvAudioFilterChain(
        surround: AudioSurroundMode,
        isolation: AudioIsolationMode,
        volumePercent: Int,
    ): String {
        val filters = buildList {
            when (surround) {
                AudioSurroundMode.OFF -> Unit
                AudioSurroundMode.HEADPHONE_SURROUND -> add(HEADPHONE_SURROUND_FILTER)
                AudioSurroundMode.CINEMA_3D -> add(CINEMA_3D_FILTER)
            }
            when (isolation) {
                AudioIsolationMode.OFF -> Unit
                AudioIsolationMode.VOICE_FOCUS -> add(VOICE_FOCUS_FILTER)
                AudioIsolationMode.MAX_ISOLATION -> add(MAX_ISOLATION_FILTER)
            }
            if (volumePercent > 100 || isolation != AudioIsolationMode.OFF) {
                add(SAFETY_LIMITER_FILTER)
            }
        }
        return if (filters.isEmpty()) "" else "lavfi=[${filters.joinToString(",")}]"
    }
}

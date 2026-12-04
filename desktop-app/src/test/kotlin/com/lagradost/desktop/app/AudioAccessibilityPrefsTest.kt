package com.lagradost.desktop.app

import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.player.AudioIsolationMode
import com.lagradost.desktop.player.AudioSurroundMode
import com.lagradost.desktop.storage.DatabaseManager
import com.lagradost.desktop.storage.DesktopPaths
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioAccessibilityPrefsTest {
    @Test
    fun `audio accessibility preferences have expected defaults`(@TempDir tmp: File) {
        DesktopPaths.overrideRootForTesting(tmp)
        val db = DatabaseManager(File(tmp, "audio-defaults.db"))
        val state = DesktopAppState(qaMode = true, db = db)
        try {
            assertEquals(AudioSurroundMode.OFF, state.audioSurroundMode)
            assertEquals(AudioIsolationMode.OFF, state.audioIsolationMode)
            assertTrue(state.autoHeadphoneImmersiveMode)
            assertTrue(state.accessibleVolumeBarEnabled)
            assertTrue(state.muteOtherAppsOnPlay)
        } finally {
            state.shutdown()
            DesktopPaths.overrideRootForTesting(null)
        }
    }

    @Test
    fun `updatePlayerPrefs clamps volume between 0 and 200 and persists`(@TempDir tmp: File) {
        DesktopPaths.overrideRootForTesting(tmp)
        val db = DatabaseManager(File(tmp, "audio-volume.db"))
        val state = DesktopAppState(qaMode = true, db = db)
        try {
            state.updatePlayerPrefs(volume = 250)
            assertEquals(200, state.playerVolume)
            assertEquals(200, state.prefs.getInt("player_volume", -1))

            state.updatePlayerPrefs(volume = -10)
            assertEquals(0, state.playerVolume)
            assertEquals(0, state.prefs.getInt("player_volume", -1))

            state.updatePlayerPrefs(volume = 180)
            assertEquals(180, state.playerVolume)
            assertEquals(180, state.prefs.getInt("player_volume", -1))
        } finally {
            state.shutdown()
            DesktopPaths.overrideRootForTesting(null)
        }
    }

    @Test
    fun `updateAudioAccessibilityPrefs updates state and persists to prefs`(@TempDir tmp: File) {
        DesktopPaths.overrideRootForTesting(tmp)
        val db = DatabaseManager(File(tmp, "audio-prefs.db"))
        val state = DesktopAppState(qaMode = true, db = db)
        try {
            state.updateAudioAccessibilityPrefs(
                surroundMode = AudioSurroundMode.HEADPHONE_SURROUND,
                isolationMode = AudioIsolationMode.MAX_ISOLATION,
                autoHeadphoneImmersive = false,
                accessibleVolumeBar = false,
                muteOtherApps = false,
                showFeedback = false,
            )

            assertEquals(AudioSurroundMode.HEADPHONE_SURROUND, state.audioSurroundMode)
            assertEquals(AudioIsolationMode.MAX_ISOLATION, state.audioIsolationMode)
            assertFalse(state.autoHeadphoneImmersiveMode)
            assertFalse(state.accessibleVolumeBarEnabled)
            assertFalse(state.muteOtherAppsOnPlay)

            assertEquals(AudioSurroundMode.HEADPHONE_SURROUND.name, state.prefs.getString("audio_surround_mode", null))
            assertEquals(AudioIsolationMode.MAX_ISOLATION.name, state.prefs.getString("audio_isolation_mode", null))
            assertFalse(state.prefs.getBoolean("auto_headphone_immersive", true))
            assertFalse(state.prefs.getBoolean("accessible_volume_bar", true))
            assertFalse(state.prefs.getBoolean("mute_other_apps_on_play", true))
        } finally {
            state.shutdown()
            DesktopPaths.overrideRootForTesting(null)
        }
    }
}

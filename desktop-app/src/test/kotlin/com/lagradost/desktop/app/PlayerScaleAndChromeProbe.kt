package com.lagradost.desktop.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingPanel
import com.lagradost.desktop.player.MpvController
import com.lagradost.desktop.player.MpvLibrary
import com.lagradost.desktop.player.VideoScaleMode
import com.lagradost.desktop.storage.DesktopPaths
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.awt.Canvas
import java.awt.Color
import java.awt.GraphicsEnvironment
import javax.swing.SwingUtilities
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerScaleAndChromeProbe {
    @Test
    fun `MpvController VideoScaleMode FILL fills full SwingPanel Canvas pixels on 125 percent DPI without black bars`() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless())
        Assumptions.assumeFalse(System.getenv("CI").equals("true", ignoreCase = true))
        DesktopPaths.overrideRootForTesting(null)
        lateinit var cw: ComposeWindow
        val canvas = Canvas().apply { background = Color.BLACK }
        SwingUtilities.invokeAndWait {
            cw = ComposeWindow().apply {
                setSize(1320, 840)
                setContent {
                    Box(Modifier.fillMaxSize()) {
                        SwingPanel(
                            factory = { canvas },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                isVisible = true
            }
        }

        val controller = MpvController(hardwareDecode = true, initialScaleMode = VideoScaleMode.FILL)
        try {
            Thread.sleep(700)
            SwingUtilities.invokeAndWait {
                controller.initialize(videoSurface = canvas, headlessNullVo = false)
            }
            // Play a 4:3 synthetic video inside ~16:10 windowed and 16:9 fullscreen SwingPanel
            controller.loadUrl("av://lavfi:testsrc=size=640x480:rate=15:duration=6")

            val deadline = System.currentTimeMillis() + 6000L
            while (System.currentTimeMillis() < deadline && !controller.state.value.isPlaying) {
                Thread.sleep(100)
            }
            assertTrue(controller.state.value.isPlaying, "Expected synthetic 4:3 stream to start playing")

            val canClient = WinDef.RECT()
            SwingUtilities.invokeAndWait {
                val wid = Native.getComponentID(canvas)
                User32.INSTANCE.GetClientRect(WinDef.HWND(Pointer.createConstant(wid)), canClient)
            }

            // Use direct mpv_get_property_string via reflected handle or MpvLibrary? Wait: inspect margins via handle helper
            val handleField = MpvController::class.java.getDeclaredField("handle").apply { isAccessible = true }
            val mpv = MpvLibrary.load()
            val ptr = handleField.get(controller) as Pointer

            fun prop(name: String): String {
                val p = mpv.mpv_get_property_string(ptr, name)
                val v = p?.getString(0, "UTF-8").orEmpty()
                if (p != null) mpv.mpv_free(p)
                return v
            }

            fun margin(key: String, json: String): Int =
                Regex("\"$key\":(-?\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull() ?: -1

            Thread.sleep(300)
            val osdFill = prop("osd-dimensions")
            val osdW = prop("osd-width").toInt()
            val osdH = prop("osd-height").toInt()
            assertEquals(canClient.right, osdW, "osd-width must match physical Win32 client width: $osdFill")
            assertEquals(canClient.bottom, osdH, "osd-height must match physical Win32 client height: $osdFill")
            assertEquals(0, margin("ml", osdFill), "FILL must have 0 left margin: $osdFill")
            assertEquals(0, margin("mr", osdFill), "FILL must have 0 right margin: $osdFill")
            assertEquals(0, margin("mt", osdFill), "FILL must have 0 top margin: $osdFill")
            assertEquals(0, margin("mb", osdFill), "FILL must have 0 bottom margin: $osdFill")

            // Switching to FIT on 4:3 inside widescreen must introduce side margins (ml > 0)
            controller.setVideoScaleMode(VideoScaleMode.FIT)
            Thread.sleep(350)
            val osdFit = prop("osd-dimensions")
            assertTrue(margin("ml", osdFit) > 0, "FIT on 4:3 video must show pillarbox margins: $osdFit")

            // Switching back to FILL clears all margins across full screen
            controller.setVideoScaleMode(VideoScaleMode.FILL)
            Thread.sleep(350)
            val osdFill2 = prop("osd-dimensions")
            assertEquals(0, margin("ml", osdFill2), "Restoring FILL must eliminate left margin: $osdFill2")
            assertEquals(0, margin("mr", osdFill2), "Restoring FILL must eliminate right margin: $osdFill2")
        } finally {
            controller.dispose()
            SwingUtilities.invokeAndWait { cw.dispose() }
        }
    }
}

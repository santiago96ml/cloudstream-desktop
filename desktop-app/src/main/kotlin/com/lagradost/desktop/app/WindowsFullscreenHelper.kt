package com.lagradost.desktop.app

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.Frame
import java.awt.Rectangle
import java.awt.Window
import java.util.WeakHashMap

/**
 * Toggles true 100% borderless monitor fullscreen on Windows without calling Window.dispose()
 * or recreating the underlying HWND, keeping embedded libmpv video surfaces alive across F11 toggles.
 */
object WindowsFullscreenHelper {
    private const val WS_EX_DLGMODALFRAME = 0x00000001
    private const val WS_EX_WINDOWEDGE = 0x00000100
    private const val WS_EX_CLIENTEDGE = 0x00000200
    private const val WS_EX_STATICEDGE = 0x00020000

    private val HWND_TOP = WinDef.HWND(Pointer.createConstant(0L))

    private data class SavedWindowState(
        val style: Int,
        val exStyle: Int,
        val win32Rect: WinDef.RECT?,
        val awtBounds: Rectangle,
        val extendedState: Int,
    )

    private val savedStates = WeakHashMap<Window, SavedWindowState>()

    fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)

    fun isFullscreen(window: Window): Boolean = synchronized(savedStates) {
        savedStates.containsKey(window)
    }

    fun toggleFullscreen(window: Window, fullscreen: Boolean): Boolean {
        return if (fullscreen) enterFullscreen(window) else exitFullscreen(window)
    }

    fun enterFullscreen(window: Window): Boolean {
        if (!isWindows() || !window.isDisplayable) return false
        return runCatching {
            val ptr = Native.getWindowPointer(window) ?: return false
            val hwnd = WinDef.HWND(ptr)
            val user32 = User32.INSTANCE

            val monitor = user32.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST)
                ?: return false
            val monitorInfo = WinUser.MONITORINFO().apply { cbSize = size() }
            if (!user32.GetMonitorInfo(monitor, monitorInfo).booleanValue()) return false

            val rc = monitorInfo.rcMonitor
            val width = rc.right - rc.left
            val height = rc.bottom - rc.top
            if (width <= 0 || height <= 0) return false

            synchronized(savedStates) {
                if (!savedStates.containsKey(window)) {
                    val prevStyle = user32.GetWindowLong(hwnd, WinUser.GWL_STYLE)
                    val prevExStyle = user32.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
                    val rect = WinDef.RECT()
                    val hasRect = user32.GetWindowRect(hwnd, rect)
                    val extState = (window as? Frame)?.extendedState ?: Frame.NORMAL
                    savedStates[window] = SavedWindowState(
                        style = prevStyle,
                        exStyle = prevExStyle,
                        win32Rect = if (hasRect) rect else null,
                        awtBounds = Rectangle(window.bounds),
                        extendedState = extState,
                    )
                }
            }

            val baseStyle = synchronized(savedStates) { savedStates[window]?.style }
                ?: user32.GetWindowLong(hwnd, WinUser.GWL_STYLE)
            val baseExStyle = synchronized(savedStates) { savedStates[window]?.exStyle }
                ?: user32.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)

            val chromeMask = WinUser.WS_CAPTION or
                WinUser.WS_THICKFRAME or
                WinUser.WS_MINIMIZEBOX or
                WinUser.WS_MAXIMIZEBOX or
                WinUser.WS_SYSMENU or
                WinUser.WS_MAXIMIZE
            val exChromeMask = WS_EX_DLGMODALFRAME or
                WS_EX_WINDOWEDGE or
                WS_EX_CLIENTEDGE or
                WS_EX_STATICEDGE

            user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, baseStyle and chromeMask.inv())
            user32.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, baseExStyle and exChromeMask.inv())

            val flags = WinUser.SWP_FRAMECHANGED or
                WinUser.SWP_NOZORDER or
                WinUser.SWP_NOOWNERZORDER or
                WinUser.SWP_SHOWWINDOW
            val ok = user32.SetWindowPos(hwnd, HWND_TOP, rc.left, rc.top, width, height, flags)
            if (ok) {
                window.invalidate()
                window.validate()
            }
            ok
        }.getOrDefault(false)
    }

    fun exitFullscreen(window: Window): Boolean {
        if (!isWindows() || !window.isDisplayable) return false
        return runCatching {
            val saved = synchronized(savedStates) { savedStates.remove(window) } ?: return false
            val ptr = Native.getWindowPointer(window) ?: return false
            val hwnd = WinDef.HWND(ptr)
            val user32 = User32.INSTANCE

            user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, saved.style)
            user32.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, saved.exStyle)

            val r = saved.win32Rect
            val ok = if (r != null && (r.right - r.left) > 0 && (r.bottom - r.top) > 0) {
                user32.SetWindowPos(
                    hwnd,
                    HWND_TOP,
                    r.left,
                    r.top,
                    r.right - r.left,
                    r.bottom - r.top,
                    WinUser.SWP_FRAMECHANGED or
                        WinUser.SWP_NOZORDER or
                        WinUser.SWP_NOOWNERZORDER or
                        WinUser.SWP_SHOWWINDOW,
                )
            } else {
                val frameOk = user32.SetWindowPos(
                    hwnd,
                    HWND_TOP,
                    0,
                    0,
                    0,
                    0,
                    WinUser.SWP_FRAMECHANGED or
                        WinUser.SWP_NOMOVE or
                        WinUser.SWP_NOSIZE or
                        WinUser.SWP_NOZORDER or
                        WinUser.SWP_NOOWNERZORDER or
                        WinUser.SWP_SHOWWINDOW,
                )
                window.bounds = saved.awtBounds
                frameOk
            }
            if (window is Frame && saved.extendedState != Frame.NORMAL) {
                window.extendedState = saved.extendedState
            }
            window.invalidate()
            window.validate()
            ok
        }.getOrDefault(false)
    }
}

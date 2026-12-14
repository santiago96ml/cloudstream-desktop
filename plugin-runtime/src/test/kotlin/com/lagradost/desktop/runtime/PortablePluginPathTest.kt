package com.lagradost.desktop.runtime

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortablePluginPathTest {
    @Test
    fun `resolves portable relative path inside pluginsDir`(@TempDir tmp: File) {
        val pluginsDir = File(tmp, "data/plugins/cs3")
        val target = File(pluginsDir, "repoA.123/MyPlugin.456.cs3").apply {
            parentFile.mkdirs()
            writeText("cs3-bytes")
        }

        val resolved = resolvePluginFile("repoA.123/MyPlugin.456.cs3", pluginsDir)
        assertTrue(resolved.isFile)
        assertEquals(target.canonicalPath, resolved.canonicalPath)
    }

    @Test
    fun `relocates legacy Windows absolute path under new pluginsDir`(@TempDir tmp: File) {
        val pluginsDir = File(tmp, "portable/data/plugins/cs3")
        val target = File(pluginsDir, "repoB.999/Jkanime.777.cs3").apply {
            parentFile.mkdirs()
            writeText("cs3-bytes")
        }

        val legacyPath = """C:\Users\other\AppData\Local\CloudStreamDesktop\plugins\cs3\repoB.999\Jkanime.777.cs3"""
        val resolved = resolvePluginFile(legacyPath, pluginsDir)
        assertTrue(resolved.isFile)
        assertEquals(target.canonicalPath, resolved.canonicalPath)
    }

    @Test
    fun `returns non-existent file cleanly for blank or missing paths`(@TempDir tmp: File) {
        val pluginsDir = File(tmp, "data/plugins/cs3").apply { mkdirs() }

        val blankResolved = resolvePluginFile("   ", pluginsDir)
        assertFalse(blankResolved.isFile)
        assertEquals(File(pluginsDir, "__missing__").canonicalPath, blankResolved.canonicalPath)

        val missingRelative = resolvePluginFile("repoC/Missing.cs3", pluginsDir)
        assertFalse(missingRelative.isFile)
    }
}

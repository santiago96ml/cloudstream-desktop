package com.lagradost.desktop.storage

import java.io.File

/**
 * Resolves portable or per-user data directories on Windows desktop.
 * Uses `./data/` next to the application when writable (portable mode),
 * otherwise `%LOCALAPPDATA%/CloudStreamDesktop`.
 */
object DesktopPaths {
    @Volatile
    private var customRoot: File? = null

    fun overrideRootForTesting(dir: File?) {
        customRoot = dir
        dir?.mkdirs()
    }

    fun appInstallDir(): File? {
        return System.getProperty("jpackage.app-path")
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it).parentFile }
    }

    val rootDir: File by lazy { resolveRootDir() }

    private fun resolveRootDir(): File {
        customRoot?.let {
            it.mkdirs()
            return it
        }
        val overrideProp = System.getProperty("cloudstream.data.dir")?.takeIf { it.isNotBlank() }
        if (overrideProp != null) {
            return File(overrideProp).also { it.mkdirs() }
        }
        val localAppData = System.getenv("LOCALAPPDATA")
        val installDir = appInstallDir()
        val candidate = if (installDir != null) {
            if (File(installDir, "portable.txt").exists()) {
                File(installDir, "data")
            } else if (!localAppData.isNullOrBlank()) {
                File(localAppData, "CloudStreamDesktop")
            } else {
                File(System.getProperty("user.home"), ".cloudstream-desktop")
            }
        } else {
            val cwd = File(System.getProperty("user.dir"))
            val portableMarker = File(cwd, "portable.txt")
            if (portableMarker.exists() || isDirWritable(File(cwd, "data"))) {
                File(cwd, "data")
            } else if (!localAppData.isNullOrBlank()) {
                File(localAppData, "CloudStreamDesktop")
            } else {
                File(System.getProperty("user.home"), ".cloudstream-desktop")
            }
        }
        candidate.mkdirs()
        return candidate
    }

    fun activeRoot(): File {
        val dir = customRoot ?: rootDir
        dir.mkdirs()
        return dir
    }

    val dbFile: File get() = File(activeRoot(), "db/cloudstream.db").also { it.parentFile?.mkdirs() }
    val pluginsDir: File get() = File(activeRoot(), "plugins/cs3").also { it.mkdirs() }
    val dexCacheDir: File get() = File(activeRoot(), "plugins/dex-cache").also { it.mkdirs() }
    val downloadsDir: File get() = File(activeRoot(), "downloads").also { it.mkdirs() }
    val cacheDir: File get() = File(activeRoot(), "cache").also { it.mkdirs() }
    val filesDir: File get() = File(activeRoot(), "files").also { it.mkdirs() }
    val logsDir: File get() = File(activeRoot(), "logs").also { it.mkdirs() }
    val prefsDir: File get() = File(activeRoot(), "prefs").also { it.mkdirs() }

    /** Locates runtime DLLs (e.g. libmpv-2.dll) next to app, in packaged resources, or in ./runtime/. */
    fun findRuntimeFile(fileName: String): File? {
        val candidates = buildList {
            System.getProperty("compose.application.resources.dir")
                ?.takeIf { it.isNotBlank() }
                ?.let { File(it) }
                ?.let { res ->
                    add(File(res, fileName))
                    add(File(res, "native/$fileName"))
                    add(File(res, "runtime/$fileName"))
                }
            appInstallDir()?.let { install ->
                add(File(install, "app/resources/$fileName"))
                add(File(install, "app/native/$fileName"))
                add(File(install, "app/$fileName"))
                add(File(install, "native/$fileName"))
                add(File(install, "runtime/$fileName"))
                add(File(install, fileName))
            }
            val userDir = File(System.getProperty("user.dir"))
            add(File(userDir, "runtime/$fileName"))
            add(File(userDir, fileName))
            add(File(userDir, "../runtime/$fileName"))
            add(File(activeRoot(), "runtime/$fileName"))
        }
        return candidates.firstOrNull { it.isFile }
    }

    private fun isDirWritable(dir: File): Boolean {
        return try {
            dir.mkdirs()
            val probe = File.createTempFile(".write_test_", ".tmp", dir)
            probe.delete()
            true
        } catch (_: Throwable) {
            false
        }
    }
}

package com.lagradost.desktop.runtime

import android.content.DesktopContext
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.util.DisplayMetrics
import android.util.Log
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.extractorApis
import com.lagradost.desktop.storage.DatabaseManager
import com.lagradost.desktop.storage.DesktopPaths
import com.lagradost.desktop.storage.InstalledPluginRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLClassLoader
import java.util.concurrent.ConcurrentHashMap

@JsonIgnoreProperties(ignoreUnknown = true)
data class Cs3ManifestJson(
    val name: String? = null,
    val pluginClassName: String? = null,
    val requiresResources: Boolean = false,
    val version: Int? = null,
)

data class LoadedPluginHandle(
    val internalName: String,
    val cs3File: File,
    val jarFile: File,
    val classLoader: URLClassLoader,
    val instance: BasePlugin,
    val providerNames: List<String>,
    val extractorCount: Int,
)

/**
 * Manages installation, `.dex -> .jar` conversion, isolated `URLClassLoader` loading/unloading,
 * and active provider registration for CloudStream `.cs3` plugins on desktop.
 */
class DesktopPluginManager(
    private val db: DatabaseManager,
) {
    companion object {
        private const val TAG = "DesktopPluginManager"
    }

    private val lock = Any()
    private val loadedHandles = ConcurrentHashMap<String, LoadedPluginHandle>()
    private val manifestMapper = jacksonObjectMapper().apply {
        configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    }

    private val _providers = MutableStateFlow<List<MainAPI>>(emptyList())
    val providers: StateFlow<List<MainAPI>> = _providers.asStateFlow()

    private val _installedRecords = MutableStateFlow<List<InstalledPluginRecord>>(emptyList())
    val installedRecords: StateFlow<List<InstalledPluginRecord>> = _installedRecords.asStateFlow()

    fun refreshSnapshots() {
        val list = APIHolder.allProviders.toList().sortedBy { it.name.lowercase() }
        _providers.value = list
        _installedRecords.value = db.getInstalledPlugins()
    }

    suspend fun loadAllEnabledFromDb(): List<LoadedPluginHandle> = withContext(Dispatchers.IO) {
        val records = db.getInstalledPlugins()
        _installedRecords.value = records
        val semaphore = Semaphore(4)
        val loaded = coroutineScope {
            records
                .filter { it.enabled }
                .mapNotNull { rec ->
                    val f = resolvePluginFile(rec.filePath)
                    if (!f.isFile) {
                        Log.w(TAG, "Missing .cs3 file for ${rec.internalName}: ${rec.filePath}")
                        null
                    } else {
                        async {
                            semaphore.withPermit {
                                runCatching { loadCs3File(rec.internalName, f) }
                                    .onFailure {
                                        Log.e(TAG, "Failed loading plugin ${rec.internalName}: ${it.message}", it)
                                    }
                                    .getOrNull()
                            }
                        }
                    }
                }
                .awaitAll()
                .filterNotNull()
        }
        refreshSnapshots()
        loaded
    }

    suspend fun installFromRepo(
        repoUrl: String,
        plugin: RepoSitePlugin,
        useJsDelivr: Boolean = false,
        autoLoad: Boolean = true,
    ): InstalledPluginRecord = withContext(Dispatchers.IO) {
        val internal = plugin.effectiveInternalName()
        val repoFolder = sanitizeFilename(repoUrl) + "." + repoUrl.hashCode()
        val pluginFileName = sanitizeFilename(internal) + "." + internal.hashCode() + ".cs3"
        val destFile = File(DesktopPaths.pluginsDir, "$repoFolder/$pluginFileName")

        RepositoryService.downloadPluginToFile(
            pluginUrl = plugin.url,
            destFile = destFile,
            expectedFileHash = plugin.fileHash,
            useJsDelivr = useJsDelivr,
        )

        val record = InstalledPluginRecord(
            internalName = internal,
            repoUrl = repoUrl,
            name = plugin.name.ifBlank { internal },
            filePath = destFile.absolutePath,
            version = plugin.version,
            language = plugin.language,
            status = plugin.status,
            enabled = true,
            iconUrl = plugin.iconUrl,
            tvTypesJson = manifestMapper.writeValueAsString(plugin.tvTypes ?: emptyList<String>()),
            authorsJson = manifestMapper.writeValueAsString(plugin.authors),
        )
        db.upsertInstalledPlugin(record)
        if (autoLoad) {
            loadCs3File(internal, destFile)
        }
        refreshSnapshots()
        record
    }

    suspend fun importLocalCs3(sourceFile: File): InstalledPluginRecord = withContext(Dispatchers.IO) {
        require(sourceFile.isFile) { "No existe el archivo: ${sourceFile.absolutePath}" }
        val internal = sourceFile.nameWithoutExtension
        val destFile = File(DesktopPaths.pluginsDir, "local/${sourceFile.name}")
        destFile.parentFile?.mkdirs()
        sourceFile.copyTo(destFile, overwrite = true)

        val handle = loadCs3File(internal, destFile)
        val record = InstalledPluginRecord(
            internalName = internal,
            repoUrl = "local",
            name = handle.providerNames.firstOrNull() ?: internal,
            filePath = destFile.absolutePath,
            version = 1,
            language = null,
            status = 1,
            enabled = true,
        )
        db.upsertInstalledPlugin(record)
        refreshSnapshots()
        record
    }

    suspend fun setPluginEnabled(internalName: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        db.setPluginEnabled(internalName, enabled)
        val rec = db.getInstalledPlugins().firstOrNull { it.internalName == internalName }
        val pluginFile = rec?.let { resolvePluginFile(it.filePath) }
        if (enabled && pluginFile != null && pluginFile.isFile) {
            runCatching { loadCs3File(internalName, pluginFile) }
                .onFailure { Log.e(TAG, "Error enabling $internalName: ${it.message}", it) }
        } else {
            unloadPlugin(internalName)
        }
        refreshSnapshots()
    }

    suspend fun uninstallPlugin(internalName: String) = withContext(Dispatchers.IO) {
        val rec = db.getInstalledPlugins().firstOrNull { it.internalName == internalName }
        unloadPlugin(internalName)
        db.deleteInstalledPlugin(internalName)
        if (rec != null) {
            runCatching { resolvePluginFile(rec.filePath).delete() }
        }
        refreshSnapshots()
    }

    fun loadCs3File(internalName: String, cs3File: File): LoadedPluginHandle {
        val conversion = DexToJarConverter.convertOrCached(cs3File)
        return synchronized(lock) {
            // Ensure clean unload before reload so no stale classloader locks jar or duplicates providers
            unloadPlugin(internalName)

            val jarUrl = conversion.jarFile.toURI().toURL()
            val loader = URLClassLoader(arrayOf(jarUrl), DesktopPluginManager::class.java.classLoader)

            var success = false
            try {
                val manifestText = loader.getResourceAsStream("manifest.json")?.use {
                    it.readBytes().toString(Charsets.UTF_8)
                } ?: error("manifest.json missing in ${cs3File.name}")

                val manifest = manifestMapper.readValue<Cs3ManifestJson>(manifestText)
                val className = manifest.pluginClassName?.takeIf { it.isNotBlank() }
                    ?: error("pluginClassName missing in manifest.json of ${cs3File.name}")

                val pluginCls = loader.loadClass(className)
                val instance = pluginCls.getDeclaredConstructor().newInstance() as BasePlugin
                val pluginTagPath = "${cs3File.absolutePath}::${internalName}"
                instance.filename = pluginTagPath

                val context = DesktopContext(loader)
                if (manifest.requiresResources && instance is Plugin) {
                    val assets = AssetManager().apply { addAssetPath(cs3File.absolutePath) }
                    instance.resources = Resources(assets, DisplayMetrics(), Configuration())
                }

                val beforeProviders = APIHolder.allProviders.toSet()
                val beforeExtractors = extractorApis.toSet()

                if (instance is Plugin) {
                    instance.load(context)
                } else {
                    instance.load()
                }

                val addedProviders = APIHolder.allProviders.filter { it !in beforeProviders }
                val addedExtractors = extractorApis.filter { it !in beforeExtractors }
                addedProviders.forEach { it.sourcePlugin = pluginTagPath }
                addedExtractors.forEach { it.sourcePlugin = pluginTagPath }

                val handle = LoadedPluginHandle(
                    internalName = internalName,
                    cs3File = cs3File,
                    jarFile = conversion.jarFile,
                    classLoader = loader,
                    instance = instance,
                    providerNames = addedProviders.map { it.name },
                    extractorCount = addedExtractors.size,
                )
                loadedHandles[internalName] = handle
                success = true
                Log.i(TAG, "Loaded '$internalName' -> providers=${handle.providerNames}, extractors=${handle.extractorCount}")
                handle
            } finally {
                if (!success) {
                    runCatching { loader.close() }
                }
            }
        }
    }

    fun unloadPlugin(internalName: String) {
        synchronized(lock) {
            val handle = loadedHandles.remove(internalName) ?: return
            runCatching { handle.instance.beforeUnload() }
            val pluginPath = handle.instance.filename

            APIHolder.apis.filter { it.sourcePlugin == pluginPath }.forEach {
                APIHolder.removePluginMapping(it)
            }
            APIHolder.allProviders.withLock {
                APIHolder.allProviders.removeAll { it.sourcePlugin == pluginPath }
            }
            extractorApis.withLock {
                extractorApis.removeAll { it.sourcePlugin == pluginPath }
            }
            runCatching { handle.classLoader.close() }
            Log.i(TAG, "Unloaded '$internalName'")
        }
    }

    fun getLoadedHandles(): List<LoadedPluginHandle> = loadedHandles.values.toList()

    private fun sanitizeFilename(name: String): String =
        name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(64)
}

/**
 * Resolves a stored plugin file path across portable relative paths, relocated
 * `/plugins/cs3/` Windows/Unix absolute paths, and direct absolute paths.
 */
internal fun resolvePluginFile(storedPath: String, pluginsDir: File = DesktopPaths.pluginsDir): File {
    val raw = storedPath.trim()
    if (raw.isBlank()) return File(pluginsDir, "__missing__")

    val direct = File(raw)
    if (direct.isAbsolute && direct.isFile) return direct

    val norm = raw.replace('\\', '/')
    val marker = "/plugins/cs3/"
    val markerIdx = norm.indexOf(marker)
    if (markerIdx >= 0) {
        val suffix = norm.substring(markerIdx + marker.length).trimStart('/')
        if (suffix.isNotEmpty()) {
            val relocated = File(pluginsDir, suffix)
            if (relocated.isFile) return relocated
        }
    }

    val relative = File(pluginsDir, norm.trimStart('/'))
    if (relative.isFile) return relative

    return if (direct.isAbsolute) direct else relative
}

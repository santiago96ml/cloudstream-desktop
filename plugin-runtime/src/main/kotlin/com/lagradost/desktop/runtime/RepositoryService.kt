package com.lagradost.desktop.runtime

import android.util.Log
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

@Serializable
data class RepoManifest(
    val name: String = "Repositorio",
    val description: String? = null,
    val iconUrl: String? = null,
    val manifestVersion: Int = 1,
    val pluginLists: List<String> = emptyList(),
)

@Serializable
data class RepoSitePlugin(
    val url: String = "",
    val status: Int = 1,
    val version: Int = 1,
    val apiVersion: Int = 1,
    val name: String = "",
    val internalName: String = "",
    val authors: List<String> = emptyList(),
    val description: String? = null,
    val repositoryUrl: String? = null,
    val tvTypes: List<String>? = null,
    val language: String? = null,
    val iconUrl: String? = null,
    val fileSize: Long? = null,
    val fileHash: String? = null,
) {
    fun effectiveInternalName(): String = internalName.ifBlank { name }
}

data class FetchedRepository(
    val resolvedUrl: String,
    val manifest: RepoManifest,
    val plugins: List<RepoSitePlugin>,
)

/**
 * Resolves CloudStream repository URLs, shortcodes (e.g. `strr`, `cloudstreamrepo://`),
 * fetches plugin manifests, and atomically downloads `.cs3` archives.
 */
object RepositoryService {
    private const val TAG = "RepositoryService"
    private val GH_RAW_REGEX = Regex("""^https://raw\.githubusercontent\.com/([A-Za-z0-9-]+)/([A-Za-z0-9_.-]+)/(.*)$""")
    private val SHORTCODE_REGEX = Regex("""^[a-zA-Z0-9!_-]+$""")

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun convertRawGitUrl(url: String, useJsDelivr: Boolean): String {
        if (!useJsDelivr) return url
        val m = GH_RAW_REGEX.find(url) ?: return url
        val (user, repo, rest) = m.destructured
        return "https://cdn.jsdelivr.net/gh/$user/$repo@$rest"
    }

    suspend fun parseRepoUrl(rawInput: String): String? = withContext(Dispatchers.IO) {
        val fixed = rawInput.trim()
        if (fixed.isEmpty()) return@withContext null

        return@withContext when {
            fixed.startsWith("http://") || fixed.startsWith("https://") -> {
                if (fixed.startsWith("https://cs.repo/?")) {
                    val inner = fixed.removePrefix("https://cs.repo/?")
                    if (inner.startsWith("http://") || inner.startsWith("https://")) inner else "https://$inner"
                } else {
                    fixed
                }
            }
            fixed.startsWith("cloudstreamrepo://") -> {
                val inner = fixed.removePrefix("cloudstreamrepo://")
                if (inner.startsWith("http://") || inner.startsWith("https://")) inner else "https://$inner"
            }
            SHORTCODE_REGEX.matches(fixed) -> resolveShortcode(fixed)
            else -> null
        }
    }

    private fun resolveShortcode(code: String): String? {
        val targetUrl = if (code.startsWith("!")) {
            "https://py.md/${code.removePrefix("!")}"
        } else {
            "https://cutt.ly/$code"
        }
        val noRedirectClient = app.baseClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        return runCatching {
            val req = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            noRedirectClient.newCall(req).execute().use { resp ->
                val loc = resp.header("Location") ?: return null
                val clean = loc.trim()
                if (clean.endsWith("/404") ||
                    clean.removeSuffix("/") == "https://cutt.ly" ||
                    clean.removeSuffix("/") == "https://py.md"
                ) {
                    null
                } else {
                    clean
                }
            }
        }.onFailure {
            Log.w(TAG, "Shortcode resolution failed for '$code': ${it.message}")
        }.getOrNull()
    }

    suspend fun fetchRepository(
        inputUrl: String,
        useJsDelivr: Boolean = false,
    ): FetchedRepository? = withContext(Dispatchers.IO) {
        val resolved = parseRepoUrl(inputUrl) ?: return@withContext null
        val fetchUrl = convertRawGitUrl(resolved, useJsDelivr)
        val body = runCatching {
            app.get(fetchUrl, headers = mapOf("User-Agent" to USER_AGENT)).text
        }.onFailure {
            Log.e(TAG, "Failed fetching repo '$fetchUrl': ${it.message}")
        }.getOrNull() ?: return@withContext null

        val manifest = runCatching {
            json.decodeFromString<RepoManifest>(body)
        }.onFailure {
            Log.e(TAG, "Failed parsing RepoManifest from $fetchUrl: ${it.message}")
        }.getOrNull() ?: return@withContext null

        val plugins = coroutineScope {
            manifest.pluginLists.map { listUrl ->
                async {
                    val u = convertRawGitUrl(listUrl.trim(), useJsDelivr)
                    runCatching {
                        val listText = app.get(u, headers = mapOf("User-Agent" to USER_AGENT)).text
                        json.decodeFromString<List<RepoSitePlugin>>(listText)
                    }.onFailure {
                        Log.w(TAG, "Failed parsing pluginList $u: ${it.message}")
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }

        Log.i(TAG, "Fetched repo '${manifest.name}' ($resolved) with ${plugins.size} plugins")
        FetchedRepository(resolvedUrl = resolved, manifest = manifest, plugins = plugins)
    }

    suspend fun downloadPluginToFile(
        pluginUrl: String,
        destFile: File,
        expectedFileHash: String? = null,
        useJsDelivr: Boolean = false,
    ): File = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        val fetchUrl = convertRawGitUrl(pluginUrl, useJsDelivr)
        val tmp = File(destFile.parentFile, "${destFile.name}.${System.currentTimeMillis()}.tmp")
        try {
            val req = Request.Builder()
                .url(fetchUrl)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            app.baseClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code} downloading plugin from $fetchUrl")
                }
                val body = resp.body ?: error("Empty response body from $fetchUrl")
                body.byteStream().use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out) }
                }
            }

            if (!expectedFileHash.isNullOrBlank()) {
                val actual = sha256(tmp)
                val normalizedExpected = if (expectedFileHash.startsWith("sha256-")) {
                    expectedFileHash
                } else {
                    "sha256-$expectedFileHash"
                }
                if (!actual.equals(normalizedExpected, ignoreCase = true)) {
                    error("SHA-256 mismatch for ${destFile.name}: expected=$normalizedExpected actual=$actual")
                }
            }

            try {
                Files.move(tmp.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            destFile
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { fis ->
            val buf = ByteArray(8192)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return "sha256-" + digest.digest().joinToString("") { "%02x".format(it) }
    }
}

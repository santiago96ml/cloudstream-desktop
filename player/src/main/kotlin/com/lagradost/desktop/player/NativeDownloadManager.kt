package com.lagradost.desktop.player

import com.lagradost.desktop.storage.DatabaseManager
import com.lagradost.desktop.storage.DesktopPaths
import com.lagradost.desktop.storage.DownloadRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Native desktop video downloader supporting direct MP4/MKV streams (with Range resume)
 * and HLS `.m3u8` multi-segment downloads merged cleanly into local `.ts` files.
 */
class NativeDownloadManager(
    private val db: DatabaseManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val _downloads = MutableStateFlow(db.getDownloads())
    val downloads: StateFlow<List<DownloadRecord>> = _downloads.asStateFlow()

    fun refresh() {
        _downloads.value = db.getDownloads()
    }

    fun enqueue(
        title: String,
        episodeName: String?,
        providerName: String,
        sourceUrl: String,
        headers: Map<String, String> = emptyMap(),
        referer: String? = null,
    ): DownloadRecord {
        val id = UUID.randomUUID().toString()
        val isHls = sourceUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
        val ext = if (isHls) "ts" else {
            val guess = sourceUrl.substringBefore('?').substringAfterLast('.', "")
            if (guess.lowercase() in setOf("mp4", "mkv", "webm", "m4v")) guess.lowercase() else "mp4"
        }
        val cleanName = buildString {
            append(title)
            if (!episodeName.isNullOrBlank()) append(" - ").append(episodeName)
        }.replace(Regex("""[\\/:*?"<>|]"""), "_").take(110)
        val outFile = File(DesktopPaths.downloadsDir, "$cleanName.$ext")

        val initial = DownloadRecord(
            id = id,
            title = title,
            episodeName = episodeName,
            providerName = providerName,
            sourceUrl = sourceUrl,
            localPath = outFile.absolutePath,
            status = "QUEUED",
        )
        db.upsertDownload(initial)
        refresh()
        startJob(initial, headers, referer, isHls)
        return initial
    }

    private fun startJob(
        rec: DownloadRecord,
        headers: Map<String, String>,
        referer: String?,
        isHls: Boolean,
    ) {
        val job = scope.launch {
            var current = rec.copy(status = "DOWNLOADING", error = null)
            db.upsertDownload(current)
            refresh()
            try {
                if (isHls) {
                    downloadHls(current, headers, referer) { updated ->
                        current = updated
                        db.upsertDownload(updated)
                        refresh()
                    }
                } else {
                    downloadDirect(current, headers, referer) { updated ->
                        current = updated
                        db.upsertDownload(updated)
                        refresh()
                    }
                }
                db.upsertDownload(current.copy(status = "COMPLETED", progress = 1.0))
                refresh()
            } catch (ce: kotlinx.coroutines.CancellationException) {
                val latest = db.getDownloads().firstOrNull { it.id == rec.id } ?: current
                if (latest.status == "DOWNLOADING" || latest.status == "QUEUED") {
                    db.upsertDownload(latest.copy(status = "PAUSED"))
                    refresh()
                }
                throw ce
            } catch (t: Throwable) {
                db.upsertDownload(current.copy(status = "FAILED", error = t.message ?: t::class.java.simpleName))
                refresh()
            } finally {
                activeJobs.remove(rec.id)
            }
        }
        activeJobs[rec.id] = job
    }

    fun cancel(id: String) {
        activeJobs.remove(id)?.cancel()
        val rec = db.getDownloads().firstOrNull { it.id == id } ?: return
        db.upsertDownload(rec.copy(status = "CANCELED"))
        refresh()
    }

    fun delete(id: String) {
        activeJobs.remove(id)?.cancel()
        val rec = db.getDownloads().firstOrNull { it.id == id }
        if (rec != null) {
            runCatching { File(rec.localPath).delete() }
            db.deleteDownload(id)
            refresh()
        }
    }

    private fun buildRequest(url: String, headers: Map<String, String>, referer: String?, rangeStart: Long = 0L): Request {
        val b = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> if (!k.equals("host", true)) b.header(k, v) }
        if (!referer.isNullOrBlank() && headers.keys.none { it.equals("referer", true) }) {
            b.header("Referer", referer)
        }
        if (headers.keys.none { it.equals("user-agent", true) }) {
            b.header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/149.0.0.0 Safari/537.36")
        }
        if (rangeStart > 0L) {
            b.header("Range", "bytes=$rangeStart-")
        }
        return b.build()
    }

    private suspend fun downloadDirect(
        initial: DownloadRecord,
        headers: Map<String, String>,
        referer: String?,
        onProgress: (DownloadRecord) -> Unit,
    ) {
        val outFile = File(initial.localPath)
        outFile.parentFile?.mkdirs()
        val existingBytes = if (outFile.isFile) outFile.length() else 0L
        val req = buildRequest(initial.sourceUrl, headers, referer, existingBytes)
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val append = resp.code == 206 && existingBytes > 0L
            val contentLen = resp.header("Content-Length")?.toLongOrNull() ?: -1L
            val total = if (contentLen > 0L) (if (append) existingBytes + contentLen else contentLen) else 0L
            var downloaded = if (append) existingBytes else 0L
            val body = resp.body ?: error("Empty body")
            var lastEmit = System.currentTimeMillis()

            body.byteStream().use { input ->
                FileOutputStream(outFile, append).use { fos ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 400L) {
                            lastEmit = now
                            val prog = if (total > 0L) (downloaded.toDouble() / total.toDouble()).coerceIn(0.0, 1.0) else 0.0
                            onProgress(initial.copy(status = "DOWNLOADING", bytesDownloaded = downloaded, totalBytes = total, progress = prog))
                        }
                    }
                }
            }
            onProgress(initial.copy(status = "DOWNLOADING", bytesDownloaded = downloaded, totalBytes = total.coerceAtLeast(downloaded), progress = 1.0))
        }
    }

    private suspend fun downloadHls(
        initial: DownloadRecord,
        headers: Map<String, String>,
        referer: String?,
        onProgress: (DownloadRecord) -> Unit,
    ) {
        val playlistText = client.newCall(buildRequest(initial.sourceUrl, headers, referer)).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} playlist")
            resp.body?.string().orEmpty()
        }
        var activeUrl = initial.sourceUrl
        var lines = playlistText.lines()

        // If master playlist, pick highest bandwidth variant
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            val base = URI(activeUrl)
            var bestBw = -1
            var bestUri: String? = null
            for (i in lines.indices) {
                val l = lines[i].trim()
                if (l.startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("""BANDWIDTH=(\d+)""").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val nextUrl = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()
                    if (nextUrl != null && bw >= bestBw) {
                        bestBw = bw
                        bestUri = base.resolve(nextUrl).toString()
                    }
                }
            }
            if (bestUri != null) {
                activeUrl = bestUri
                lines = client.newCall(buildRequest(activeUrl, headers, referer)).execute().use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code} variant playlist")
                    r.body?.string().orEmpty()
                }.lines()
            }
        }

        val mediaBase = URI(activeUrl)
        val segments = lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { mediaBase.resolve(it).toString() }
        if (segments.isEmpty()) error("Playlist HLS sin segmentos")

        val outFile = File(initial.localPath)
        outFile.parentFile?.mkdirs()
        var totalBytes = 0L
        FileOutputStream(outFile, false).use { fos ->
            segments.forEachIndexed { idx, segUrl ->
                client.newCall(buildRequest(segUrl, headers, referer)).execute().use { segResp ->
                    if (!segResp.isSuccessful) error("HTTP ${segResp.code} segmento ${idx + 1}")
                    segResp.body?.byteStream()?.use { inp ->
                        val bytes = inp.readBytes()
                        fos.write(bytes)
                        totalBytes += bytes.size
                    }
                }
                val prog = (idx + 1).toDouble() / segments.size.toDouble()
                onProgress(
                    initial.copy(
                        status = "DOWNLOADING",
                        bytesDownloaded = totalBytes,
                        totalBytes = totalBytes,
                        progress = prog,
                    )
                )
            }
        }
    }
}

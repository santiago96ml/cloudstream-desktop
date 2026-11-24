package com.lagradost.desktop.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Serializable
data class StoredRepository(
    val url: String,
    val name: String,
    val description: String? = null,
    val iconUrl: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class InstalledPluginRecord(
    val internalName: String,
    val repoUrl: String,
    val name: String,
    val filePath: String,
    val version: Int = 1,
    val language: String? = null,
    val status: Int = 1,
    val enabled: Boolean = true,
    val iconUrl: String? = null,
    val tvTypesJson: String = "[]",
    val authorsJson: String = "[]",
    val installedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class WatchHistoryRecord(
    val id: String,
    val providerName: String,
    val title: String,
    val url: String,
    val posterUrl: String? = null,
    val episodeName: String? = null,
    val episodeNumber: Int? = null,
    val season: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
    val episodeDataUrl: String? = null,
    val episodeIndex: Int? = null,
    val sourceName: String? = null,
)

@Serializable
data class EpisodeProgressRecord(
    val showKey: String,
    val episodeDataUrl: String,
    val season: Int? = null,
    val episodeNumber: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class BookmarkRecord(
    val url: String,
    val providerName: String,
    val title: String,
    val posterUrl: String? = null,
    val tvType: String? = null,
    val watchStatus: String = "WATCHING", // WATCHING, PLAN_TO_WATCH, COMPLETED, ON_HOLD, DROPPED
    val year: Int? = null,
    val rating: Int? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class DownloadRecord(
    val id: String,
    val title: String,
    val episodeName: String? = null,
    val providerName: String,
    val sourceUrl: String,
    val localPath: String,
    val status: String = "QUEUED", // QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELED
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Double = 0.0,
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class DesktopBackupPayload(
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val repositories: List<StoredRepository> = emptyList(),
    val bookmarks: List<BookmarkRecord> = emptyList(),
    val watchHistory: List<WatchHistoryRecord> = emptyList(),
    val kvSettings: Map<String, String> = emptyMap(),
    val searchHistory: List<String> = emptyList(),
)

/**
 * Thread-safe SQLite WAL persistence engine for CloudStream Desktop.
 */
class DatabaseManager(private val dbFile: File = DesktopPaths.dbFile) {
    private val lock = ReentrantLock()
    private val conn: Connection
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private var lastSearchTs = 0L

    init {
        dbFile.parentFile?.mkdirs()
        conn = DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}")
        conn.createStatement().use { st ->
            st.execute("PRAGMA journal_mode=WAL;")
            st.execute("PRAGMA synchronous=NORMAL;")
            st.execute("PRAGMA busy_timeout=5000;")
            st.execute("PRAGMA foreign_keys=ON;")
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS repositories (
                    url TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    description TEXT,
                    icon_url TEXT,
                    added_at INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS installed_plugins (
                    internal_name TEXT PRIMARY KEY,
                    repo_url TEXT NOT NULL,
                    name TEXT NOT NULL,
                    file_path TEXT NOT NULL,
                    version INTEGER NOT NULL DEFAULT 1,
                    language TEXT,
                    status INTEGER NOT NULL DEFAULT 1,
                    enabled INTEGER NOT NULL DEFAULT 1,
                    icon_url TEXT,
                    tv_types_json TEXT NOT NULL DEFAULT '[]',
                    authors_json TEXT NOT NULL DEFAULT '[]',
                    installed_at INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS watch_history (
                    id TEXT PRIMARY KEY,
                    provider_name TEXT NOT NULL,
                    title TEXT NOT NULL,
                    url TEXT NOT NULL,
                    poster_url TEXT,
                    episode_name TEXT,
                    episode_number INTEGER,
                    season INTEGER,
                    position_ms INTEGER NOT NULL DEFAULT 0,
                    duration_ms INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL,
                    episode_data_url TEXT,
                    episode_index INTEGER,
                    source_name TEXT
                );
                """.trimIndent()
            )
            // Safe idempotent schema migration for pre-existing watch_history tables
            val watchHistoryCols = mutableSetOf<String>()
            st.executeQuery("PRAGMA table_info(watch_history);").use { rs ->
                while (rs.next()) {
                    watchHistoryCols += rs.getString("name").lowercase()
                }
            }
            val watchHistoryMigrations = listOf(
                "episode_data_url" to "TEXT",
                "episode_index" to "INTEGER",
                "source_name" to "TEXT",
            )
            for ((col, colType) in watchHistoryMigrations) {
                if (col !in watchHistoryCols) {
                    st.execute("ALTER TABLE watch_history ADD COLUMN $col $colType;")
                }
            }
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS episode_progress (
                    show_key TEXT NOT NULL,
                    episode_data_url TEXT NOT NULL,
                    season INTEGER,
                    episode_number INTEGER,
                    position_ms INTEGER NOT NULL DEFAULT 0,
                    duration_ms INTEGER NOT NULL DEFAULT 0,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY(show_key, episode_data_url)
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS search_history (
                    query TEXT PRIMARY KEY,
                    updated_at INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS bookmarks (
                    url TEXT PRIMARY KEY,
                    provider_name TEXT NOT NULL,
                    title TEXT NOT NULL,
                    poster_url TEXT,
                    tv_type TEXT,
                    watch_status TEXT NOT NULL,
                    year INTEGER,
                    rating INTEGER,
                    updated_at INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS downloads (
                    id TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    episode_name TEXT,
                    provider_name TEXT NOT NULL,
                    source_url TEXT NOT NULL,
                    local_path TEXT NOT NULL,
                    status TEXT NOT NULL,
                    bytes_downloaded INTEGER NOT NULL DEFAULT 0,
                    total_bytes INTEGER NOT NULL DEFAULT 0,
                    progress REAL NOT NULL DEFAULT 0.0,
                    error TEXT,
                    created_at INTEGER NOT NULL
                );
                """.trimIndent()
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS kv_store (
                    key TEXT PRIMARY KEY,
                    value_json TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                );
                """.trimIndent()
            )
        }
    }

    // --- Repositories ---
    fun upsertRepository(repo: StoredRepository) = lock.withLock {
        conn.prepareStatement(
            """
            INSERT INTO repositories(url, name, description, icon_url, added_at)
            VALUES(?, ?, ?, ?, ?)
            ON CONFLICT(url) DO UPDATE SET
                name=excluded.name,
                description=excluded.description,
                icon_url=excluded.icon_url
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, repo.url)
            ps.setString(2, repo.name)
            ps.setString(3, repo.description)
            ps.setString(4, repo.iconUrl)
            ps.setLong(5, repo.addedAt)
            ps.executeUpdate()
        }
    }

    fun getRepositories(): List<StoredRepository> = lock.withLock {
        val list = mutableListOf<StoredRepository>()
        conn.prepareStatement("SELECT url, name, description, icon_url, added_at FROM repositories ORDER BY added_at DESC")
            .use { ps ->
                ps.executeQuery().use { rs ->
                    while (rs.next()) {
                        list += StoredRepository(
                            url = rs.getString(1),
                            name = rs.getString(2),
                            description = rs.getString(3),
                            iconUrl = rs.getString(4),
                            addedAt = rs.getLong(5),
                        )
                    }
                }
            }
        list
    }

    fun deleteRepository(url: String) = lock.withLock {
        conn.prepareStatement("DELETE FROM repositories WHERE url = ?").use { ps ->
            ps.setString(1, url)
            ps.executeUpdate()
        }
    }

    // --- Installed Plugins ---
    fun upsertInstalledPlugin(plugin: InstalledPluginRecord) = lock.withLock {
        conn.prepareStatement(
            """
            INSERT INTO installed_plugins(
                internal_name, repo_url, name, file_path, version, language, status,
                enabled, icon_url, tv_types_json, authors_json, installed_at
            ) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(internal_name) DO UPDATE SET
                repo_url=excluded.repo_url,
                name=excluded.name,
                file_path=excluded.file_path,
                version=excluded.version,
                language=excluded.language,
                status=excluded.status,
                enabled=excluded.enabled,
                icon_url=excluded.icon_url,
                tv_types_json=excluded.tv_types_json,
                authors_json=excluded.authors_json,
                installed_at=excluded.installed_at
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, plugin.internalName)
            ps.setString(2, plugin.repoUrl)
            ps.setString(3, plugin.name)
            ps.setString(4, plugin.filePath)
            ps.setInt(5, plugin.version)
            ps.setString(6, plugin.language)
            ps.setInt(7, plugin.status)
            ps.setInt(8, if (plugin.enabled) 1 else 0)
            ps.setString(9, plugin.iconUrl)
            ps.setString(10, plugin.tvTypesJson)
            ps.setString(11, plugin.authorsJson)
            ps.setLong(12, plugin.installedAt)
            ps.executeUpdate()
        }
    }

    fun getInstalledPlugins(): List<InstalledPluginRecord> = lock.withLock {
        val list = mutableListOf<InstalledPluginRecord>()
        conn.prepareStatement(
            """
            SELECT internal_name, repo_url, name, file_path, version, language, status,
                   enabled, icon_url, tv_types_json, authors_json, installed_at
            FROM installed_plugins ORDER BY name COLLATE NOCASE ASC
            """.trimIndent()
        ).use { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    list += InstalledPluginRecord(
                        internalName = rs.getString(1),
                        repoUrl = rs.getString(2),
                        name = rs.getString(3),
                        filePath = rs.getString(4),
                        version = rs.getInt(5),
                        language = rs.getString(6),
                        status = rs.getInt(7),
                        enabled = rs.getInt(8) == 1,
                        iconUrl = rs.getString(9),
                        tvTypesJson = rs.getString(10),
                        authorsJson = rs.getString(11),
                        installedAt = rs.getLong(12),
                    )
                }
            }
        }
        list
    }

    fun setPluginEnabled(internalName: String, enabled: Boolean) = lock.withLock {
        conn.prepareStatement("UPDATE installed_plugins SET enabled = ? WHERE internal_name = ?").use { ps ->
            ps.setInt(1, if (enabled) 1 else 0)
            ps.setString(2, internalName)
            ps.executeUpdate()
        }
    }

    fun deleteInstalledPlugin(internalName: String) = lock.withLock {
        conn.prepareStatement("DELETE FROM installed_plugins WHERE internal_name = ?").use { ps ->
            ps.setString(1, internalName)
            ps.executeUpdate()
        }
    }

    // --- Watch History ---
    fun upsertWatchHistory(item: WatchHistoryRecord) = lock.withLock {
        conn.prepareStatement(
            """
            INSERT INTO watch_history(
                id, provider_name, title, url, poster_url, episode_name,
                episode_number, season, position_ms, duration_ms, updated_at,
                episode_data_url, episode_index, source_name
            ) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                provider_name=excluded.provider_name,
                title=excluded.title,
                url=excluded.url,
                poster_url=excluded.poster_url,
                episode_name=excluded.episode_name,
                episode_number=excluded.episode_number,
                season=excluded.season,
                position_ms=excluded.position_ms,
                duration_ms=excluded.duration_ms,
                updated_at=excluded.updated_at,
                episode_data_url=excluded.episode_data_url,
                episode_index=excluded.episode_index,
                source_name=excluded.source_name
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, item.id)
            ps.setString(2, item.providerName)
            ps.setString(3, item.title)
            ps.setString(4, item.url)
            ps.setString(5, item.posterUrl)
            ps.setString(6, item.episodeName)
            if (item.episodeNumber != null) ps.setInt(7, item.episodeNumber) else ps.setNull(7, java.sql.Types.INTEGER)
            if (item.season != null) ps.setInt(8, item.season) else ps.setNull(8, java.sql.Types.INTEGER)
            ps.setLong(9, item.positionMs)
            ps.setLong(10, item.durationMs)
            ps.setLong(11, item.updatedAt)
            ps.setString(12, item.episodeDataUrl)
            if (item.episodeIndex != null) ps.setInt(13, item.episodeIndex) else ps.setNull(13, java.sql.Types.INTEGER)
            ps.setString(14, item.sourceName)
            ps.executeUpdate()
        }
    }

    fun getWatchHistory(limit: Int = 50): List<WatchHistoryRecord> = lock.withLock {
        val list = mutableListOf<WatchHistoryRecord>()
        conn.prepareStatement(
            """
            SELECT id, provider_name, title, url, poster_url, episode_name,
                   episode_number, season, position_ms, duration_ms, updated_at,
                   episode_data_url, episode_index, source_name
            FROM watch_history ORDER BY updated_at DESC LIMIT ?
            """.trimIndent()
        ).use { ps ->
            ps.setInt(1, limit)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    list += WatchHistoryRecord(
                        id = rs.getString(1),
                        providerName = rs.getString(2),
                        title = rs.getString(3),
                        url = rs.getString(4),
                        posterUrl = rs.getString(5),
                        episodeName = rs.getString(6),
                        episodeNumber = rs.getObject(7)?.let { (it as Number).toInt() },
                        season = rs.getObject(8)?.let { (it as Number).toInt() },
                        positionMs = rs.getLong(9),
                        durationMs = rs.getLong(10),
                        updatedAt = rs.getLong(11),
                        episodeDataUrl = rs.getString(12),
                        episodeIndex = rs.getObject(13)?.let { (it as Number).toInt() },
                        sourceName = rs.getString(14),
                    )
                }
            }
        }
        list
    }

    fun deleteWatchHistory(id: String) = lock.withLock {
        conn.prepareStatement("DELETE FROM watch_history WHERE id = ?").use { ps ->
            ps.setString(1, id)
            ps.executeUpdate()
        }
    }

    // --- Episode Progress ---
    fun upsertEpisodeProgress(record: EpisodeProgressRecord) = lock.withLock {
        conn.prepareStatement(
            """
            INSERT INTO episode_progress(
                show_key, episode_data_url, season, episode_number, position_ms, duration_ms, updated_at
            ) VALUES(?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(show_key, episode_data_url) DO UPDATE SET
                season=excluded.season,
                episode_number=excluded.episode_number,
                position_ms=excluded.position_ms,
                duration_ms=excluded.duration_ms,
                updated_at=excluded.updated_at
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, record.showKey)
            ps.setString(2, record.episodeDataUrl)
            if (record.season != null) ps.setInt(3, record.season) else ps.setNull(3, java.sql.Types.INTEGER)
            if (record.episodeNumber != null) ps.setInt(4, record.episodeNumber) else ps.setNull(4, java.sql.Types.INTEGER)
            ps.setLong(5, record.positionMs)
            ps.setLong(6, record.durationMs)
            ps.setLong(7, record.updatedAt)
            ps.executeUpdate()
        }
    }

    fun getEpisodeProgressForShow(showKey: String): Map<String, EpisodeProgressRecord> = lock.withLock {
        val map = linkedMapOf<String, EpisodeProgressRecord>()
        conn.prepareStatement(
            """
            SELECT show_key, episode_data_url, season, episode_number, position_ms, duration_ms, updated_at
            FROM episode_progress
            WHERE show_key = ?
            ORDER BY updated_at DESC
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, showKey)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    val rec = EpisodeProgressRecord(
                        showKey = rs.getString(1),
                        episodeDataUrl = rs.getString(2),
                        season = rs.getObject(3)?.let { (it as Number).toInt() },
                        episodeNumber = rs.getObject(4)?.let { (it as Number).toInt() },
                        positionMs = rs.getLong(5),
                        durationMs = rs.getLong(6),
                        updatedAt = rs.getLong(7),
                    )
                    map[rec.episodeDataUrl] = rec
                }
            }
        }
        map
    }

    // --- Search History ---
    fun upsertSearchHistory(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        lock.withLock {
            val now = System.currentTimeMillis()
            val ts = if (now > lastSearchTs) now else lastSearchTs + 1
            lastSearchTs = ts
            conn.prepareStatement(
                """
                INSERT INTO search_history(query, updated_at) VALUES(?, ?)
                ON CONFLICT(query) DO UPDATE SET updated_at = excluded.updated_at
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, clean)
                ps.setLong(2, ts)
                ps.executeUpdate()
            }
        }
    }

    fun getSearchHistory(limit: Int = 25): List<String> = lock.withLock {
        val list = mutableListOf<String>()
        conn.prepareStatement(
            "SELECT query FROM search_history ORDER BY updated_at DESC LIMIT ?"
        ).use { ps ->
            ps.setInt(1, limit.coerceAtLeast(0))
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    list += rs.getString(1)
                }
            }
        }
        list
    }

    fun deleteSearchHistory(query: String) = lock.withLock {
        conn.prepareStatement("DELETE FROM search_history WHERE query = ?").use { ps ->
            ps.setString(1, query.trim())
            ps.executeUpdate()
        }
    }

    fun clearSearchHistory() = lock.withLock {
        conn.createStatement().use { st ->
            st.executeUpdate("DELETE FROM search_history")
        }
    }

    // --- Bookmarks ---
    fun upsertBookmark(bookmark: BookmarkRecord) = lock.withLock {
        conn.prepareStatement(
            """
            INSERT INTO bookmarks(url, provider_name, title, poster_url, tv_type, watch_status, year, rating, updated_at)
            VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(url) DO UPDATE SET
                provider_name=excluded.provider_name,
                title=excluded.title,
                poster_url=excluded.poster_url,
                tv_type=excluded.tv_type,
                watch_status=excluded.watch_status,
                year=excluded.year,
                rating=excluded.rating,
                updated_at=excluded.updated_at
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, bookmark.url)
            ps.setString(2, bookmark.providerName)
            ps.setString(3, bookmark.title)
            ps.setString(4, bookmark.posterUrl)
            ps.setString(5, bookmark.tvType)
            ps.setString(6, bookmark.watchStatus)
            if (bookmark.year != null) ps.setInt(7, bookmark.year) else ps.setNull(7, java.sql.Types.INTEGER)
            if (bookmark.rating != null) ps.setInt(8, bookmark.rating) else ps.setNull(8, java.sql.Types.INTEGER)
            ps.setLong(9, bookmark.updatedAt)
            ps.executeUpdate()
        }
    }

    fun getBookmarks(watchStatusFilter: String? = null): List<BookmarkRecord> = lock.withLock {
        val list = mutableListOf<BookmarkRecord>()
        val sql = if (watchStatusFilter == null || watchStatusFilter == "ALL") {
            "SELECT url, provider_name, title, poster_url, tv_type, watch_status, year, rating, updated_at FROM bookmarks ORDER BY updated_at DESC"
        } else {
            "SELECT url, provider_name, title, poster_url, tv_type, watch_status, year, rating, updated_at FROM bookmarks WHERE watch_status = ? ORDER BY updated_at DESC"
        }
        conn.prepareStatement(sql).use { ps ->
            if (watchStatusFilter != null && watchStatusFilter != "ALL") {
                ps.setString(1, watchStatusFilter)
            }
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    list += BookmarkRecord(
                        url = rs.getString(1),
                        providerName = rs.getString(2),
                        title = rs.getString(3),
                        posterUrl = rs.getString(4),
                        tvType = rs.getString(5),
                        watchStatus = rs.getString(6),
                        year = rs.getObject(7)?.let { (it as Number).toInt() },
                        rating = rs.getObject(8)?.let { (it as Number).toInt() },
                        updatedAt = rs.getLong(9),
                    )
                }
            }
        }
        list
    }

    fun getBookmarkByUrl(url: String): BookmarkRecord? = lock.withLock {
        conn.prepareStatement(
            "SELECT url, provider_name, title, poster_url, tv_type, watch_status, year, rating, updated_at FROM bookmarks WHERE url = ?"
        ).use { ps ->
            ps.setString(1, url)
            ps.executeQuery().use { rs ->
                if (rs.next()) {
                    BookmarkRecord(
                        url = rs.getString(1),
                        providerName = rs.getString(2),
                        title = rs.getString(3),
                        posterUrl = rs.getString(4),
                        tvType = rs.getString(5),
                        watchStatus = rs.getString(6),
                        year = rs.getObject(7)?.let { (it as Number).toInt() },
                        rating = rs.getObject(8)?.let { (it as Number).toInt() },
                        updatedAt = rs.getLong(9),
                    )
                } else null
            }
        }
    }

    fun deleteBookmark(url: String) = lock.withLock {
        conn.prepareStatement("DELETE FROM bookmarks WHERE url = ?").use { ps ->
            ps.setString(1, url)
            ps.executeUpdate()
        }
    }

    // --- Downloads ---
    fun upsertDownload(item: DownloadRecord) = lock.withLock {
        conn.prepareStatement(
            """
            INSERT INTO downloads(
                id, title, episode_name, provider_name, source_url, local_path,
                status, bytes_downloaded, total_bytes, progress, error, created_at
            ) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                title=excluded.title,
                episode_name=excluded.episode_name,
                provider_name=excluded.provider_name,
                source_url=excluded.source_url,
                local_path=excluded.local_path,
                status=excluded.status,
                bytes_downloaded=excluded.bytes_downloaded,
                total_bytes=excluded.total_bytes,
                progress=excluded.progress,
                error=excluded.error
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, item.id)
            ps.setString(2, item.title)
            ps.setString(3, item.episodeName)
            ps.setString(4, item.providerName)
            ps.setString(5, item.sourceUrl)
            ps.setString(6, item.localPath)
            ps.setString(7, item.status)
            ps.setLong(8, item.bytesDownloaded)
            ps.setLong(9, item.totalBytes)
            ps.setDouble(10, item.progress)
            ps.setString(11, item.error)
            ps.setLong(12, item.createdAt)
            ps.executeUpdate()
        }
    }

    fun getDownloads(): List<DownloadRecord> = lock.withLock {
        val list = mutableListOf<DownloadRecord>()
        conn.prepareStatement(
            """
            SELECT id, title, episode_name, provider_name, source_url, local_path,
                   status, bytes_downloaded, total_bytes, progress, error, created_at
            FROM downloads ORDER BY created_at DESC
            """.trimIndent()
        ).use { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    list += DownloadRecord(
                        id = rs.getString(1),
                        title = rs.getString(2),
                        episodeName = rs.getString(3),
                        providerName = rs.getString(4),
                        sourceUrl = rs.getString(5),
                        localPath = rs.getString(6),
                        status = rs.getString(7),
                        bytesDownloaded = rs.getLong(8),
                        totalBytes = rs.getLong(9),
                        progress = rs.getDouble(10),
                        error = rs.getString(11),
                        createdAt = rs.getLong(12),
                    )
                }
            }
        }
        list
    }

    fun deleteDownload(id: String) = lock.withLock {
        conn.prepareStatement("DELETE FROM downloads WHERE id = ?").use { ps ->
            ps.setString(1, id)
            ps.executeUpdate()
        }
    }

    // --- KV Store ---
    fun setKv(key: String, valueJson: String) = lock.withLock {
        conn.prepareStatement(
            """
            INSERT INTO kv_store(key, value_json, updated_at) VALUES(?, ?, ?)
            ON CONFLICT(key) DO UPDATE SET value_json=excluded.value_json, updated_at=excluded.updated_at
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, key)
            ps.setString(2, valueJson)
            ps.setLong(3, System.currentTimeMillis())
            ps.executeUpdate()
        }
    }

    fun getKv(key: String): String? = lock.withLock {
        conn.prepareStatement("SELECT value_json FROM kv_store WHERE key = ?").use { ps ->
            ps.setString(1, key)
            ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    fun getAllKv(): Map<String, String> = lock.withLock {
        val map = linkedMapOf<String, String>()
        conn.prepareStatement("SELECT key, value_json FROM kv_store").use { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) map[rs.getString(1)] = rs.getString(2)
            }
        }
        map
    }

    // --- Backup & Restore ---
    fun exportBackup(targetFile: File): DesktopBackupPayload {
        val payload = DesktopBackupPayload(
            repositories = getRepositories(),
            bookmarks = getBookmarks(),
            watchHistory = getWatchHistory(1000),
            kvSettings = getAllKv(),
            searchHistory = getSearchHistory(500),
        )
        targetFile.parentFile?.mkdirs()
        targetFile.writeText(json.encodeToString(payload), Charsets.UTF_8)
        return payload
    }

    fun importBackup(sourceFile: File): DesktopBackupPayload {
        val payload = json.decodeFromString<DesktopBackupPayload>(sourceFile.readText(Charsets.UTF_8))
        payload.repositories.forEach(::upsertRepository)
        payload.bookmarks.forEach(::upsertBookmark)
        payload.watchHistory.forEach(::upsertWatchHistory)
        payload.kvSettings.forEach { (k, v) -> setKv(k, v) }
        payload.searchHistory.asReversed().forEach(::upsertSearchHistory)
        return payload
    }

    fun close() = lock.withLock {
        if (!conn.isClosed) conn.close()
    }
}

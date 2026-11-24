package com.lagradost.desktop.storage

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DatabaseManagerTest {
    @Test
    fun `sqlite repositories plugins history bookmarks downloads and backup roundtrip`(@TempDir tmp: File) {
        val db = DatabaseManager(File(tmp, "test.db"))
        try {
            val repo = StoredRepository(url = "https://example.com/repo.json", name = "Latino Repo", description = "Test")
            db.upsertRepository(repo)
            assertEquals(1, db.getRepositories().size)

            db.upsertInstalledPlugin(
                InstalledPluginRecord(
                    internalName = "CuevanaProvider",
                    repoUrl = repo.url,
                    name = "Cuevana",
                    filePath = File(tmp, "cuevana.cs3").absolutePath,
                    version = 12,
                    language = "es",
                    status = 1,
                    enabled = true,
                )
            )
            assertTrue(db.getInstalledPlugins().first().enabled)
            db.setPluginEnabled("CuevanaProvider", false)
            assertEquals(false, db.getInstalledPlugins().first().enabled)

            db.upsertBookmark(
                BookmarkRecord(
                    url = "https://cuevana.example/movie/1",
                    providerName = "Cuevana",
                    title = "Batman",
                    watchStatus = "WATCHING",
                    year = 2022,
                )
            )
            assertNotNull(db.getBookmarkByUrl("https://cuevana.example/movie/1"))
            assertEquals(1, db.getBookmarks("WATCHING").size)
            assertEquals(0, db.getBookmarks("COMPLETED").size)

            db.upsertWatchHistory(
                WatchHistoryRecord(
                    id = "ep-1",
                    providerName = "Cuevana",
                    title = "Batman",
                    url = "https://cuevana.example/movie/1",
                    episodeName = "Movie",
                    positionMs = 120_000L,
                    durationMs = 3_600_000L,
                    episodeDataUrl = "https://cuevana.example/ep/1",
                    episodeIndex = 0,
                    sourceName = "Vidhide",
                )
            )
            val savedHistory = db.getWatchHistory().first()
            assertEquals(120_000L, savedHistory.positionMs)
            assertEquals("https://cuevana.example/ep/1", savedHistory.episodeDataUrl)
            assertEquals(0, savedHistory.episodeIndex)
            assertEquals("Vidhide", savedHistory.sourceName)

            db.upsertSearchHistory("Batman")
            db.upsertSearchHistory("Black Clover")
            assertEquals(listOf("Black Clover", "Batman"), db.getSearchHistory())

            db.setKv("theme", "\"Dark\"")
            val backupFile = File(tmp, "backup.json")
            val exported = db.exportBackup(backupFile)
            assertEquals(listOf("Black Clover", "Batman"), exported.searchHistory)

            db.deleteBookmark("https://cuevana.example/movie/1")
            db.deleteWatchHistory("ep-1")
            db.clearSearchHistory()
            assertNull(db.getBookmarkByUrl("https://cuevana.example/movie/1"))
            assertTrue(db.getWatchHistory().isEmpty())
            assertTrue(db.getSearchHistory().isEmpty())

            val imported = db.importBackup(backupFile)
            assertNotNull(db.getBookmarkByUrl("https://cuevana.example/movie/1"))
            val restoredHistory = db.getWatchHistory().first()
            assertEquals("https://cuevana.example/ep/1", restoredHistory.episodeDataUrl)
            assertEquals(0, restoredHistory.episodeIndex)
            assertEquals("Vidhide", restoredHistory.sourceName)
            assertEquals(listOf("Black Clover", "Batman"), imported.searchHistory)
            assertEquals(listOf("Black Clover", "Batman"), db.getSearchHistory())
        } finally {
            db.close()
        }
    }

    @Test
    fun `search history trims ignores blank deduplicates and respects limit`(@TempDir tmp: File) {
        val db = DatabaseManager(File(tmp, "search.db"))
        try {
            db.upsertSearchHistory("   ")
            db.upsertSearchHistory("")
            assertTrue(db.getSearchHistory().isEmpty())

            db.upsertSearchHistory("  Naruto  ")
            db.upsertSearchHistory("One Piece")
            db.upsertSearchHistory("Bleach")
            db.upsertSearchHistory("Naruto")

            assertEquals(listOf("Naruto", "Bleach", "One Piece"), db.getSearchHistory())
            assertEquals(listOf("Naruto", "Bleach"), db.getSearchHistory(limit = 2))

            db.deleteSearchHistory("  Bleach ")
            assertEquals(listOf("Naruto", "One Piece"), db.getSearchHistory())

            db.clearSearchHistory()
            assertTrue(db.getSearchHistory().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `episode progress persists and updates per show and episode`(@TempDir tmp: File) {
        val db = DatabaseManager(File(tmp, "episodes.db"))
        try {
            val showA = "Cuevana::https://example.org/show-a"
            val showB = "Cuevana::https://example.org/show-b"

            db.upsertEpisodeProgress(
                EpisodeProgressRecord(
                    showKey = showA,
                    episodeDataUrl = "https://example.org/show-a/ep-1",
                    season = 1,
                    episodeNumber = 1,
                    positionMs = 45_000L,
                    durationMs = 1_400_000L,
                    updatedAt = 1_000L,
                )
            )
            db.upsertEpisodeProgress(
                EpisodeProgressRecord(
                    showKey = showA,
                    episodeDataUrl = "https://example.org/show-a/ep-2",
                    season = 1,
                    episodeNumber = 2,
                    positionMs = 10_000L,
                    durationMs = 1_400_000L,
                    updatedAt = 2_000L,
                )
            )
            db.upsertEpisodeProgress(
                EpisodeProgressRecord(
                    showKey = showB,
                    episodeDataUrl = "https://example.org/show-b/ep-1",
                    season = 2,
                    episodeNumber = 1,
                    positionMs = 99_000L,
                    durationMs = 1_500_000L,
                    updatedAt = 3_000L,
                )
            )

            // Update existing ep-1 progress for showA
            db.upsertEpisodeProgress(
                EpisodeProgressRecord(
                    showKey = showA,
                    episodeDataUrl = "https://example.org/show-a/ep-1",
                    season = 1,
                    episodeNumber = 1,
                    positionMs = 750_000L,
                    durationMs = 1_400_000L,
                    updatedAt = 4_000L,
                )
            )

            val mapA = db.getEpisodeProgressForShow(showA)
            assertEquals(2, mapA.size)
            val ep1 = mapA["https://example.org/show-a/ep-1"]
            assertNotNull(ep1)
            assertEquals(750_000L, ep1.positionMs)
            assertEquals(1_400_000L, ep1.durationMs)
            assertEquals(1, ep1.season)
            assertEquals(1, ep1.episodeNumber)

            val mapB = db.getEpisodeProgressForShow(showB)
            assertEquals(1, mapB.size)
            assertEquals(99_000L, mapB["https://example.org/show-b/ep-1"]?.positionMs)
        } finally {
            db.close()
        }
    }

    @Test
    fun `migrates legacy watch_history table without dropping existing rows`(@TempDir tmp: File) {
        val dbFile = File(tmp, "legacy.db")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { rawConn ->
            rawConn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE watch_history (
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
                        updated_at INTEGER NOT NULL
                    );
                    """.trimIndent()
                )
                st.execute(
                    """
                    INSERT INTO watch_history(
                        id, provider_name, title, url, poster_url, episode_name,
                        episode_number, season, position_ms, duration_ms, updated_at
                    ) VALUES(
                        'legacy-1', 'SoloLatino', 'Dune', 'https://example.org/dune', NULL,
                        'Película', 1, 1, 300000, 7200000, 1700000000000
                    );
                    """.trimIndent()
                )
            }
        }

        val db = DatabaseManager(dbFile)
        try {
            val migrated = db.getWatchHistory()
            assertEquals(1, migrated.size)
            val legacyRow = migrated.first()
            assertEquals("legacy-1", legacyRow.id)
            assertEquals("SoloLatino", legacyRow.providerName)
            assertEquals("Dune", legacyRow.title)
            assertEquals(300_000L, legacyRow.positionMs)
            assertNull(legacyRow.episodeDataUrl)
            assertNull(legacyRow.episodeIndex)
            assertNull(legacyRow.sourceName)

            db.upsertWatchHistory(
                WatchHistoryRecord(
                    id = "modern-2",
                    providerName = "Cuevana",
                    title = "Andor",
                    url = "https://example.org/andor",
                    episodeName = "Ep 2",
                    episodeNumber = 2,
                    season = 1,
                    positionMs = 50_000L,
                    durationMs = 2_400_000L,
                    updatedAt = 1_800_000_000_000L,
                    episodeDataUrl = "https://example.org/andor/s1e2",
                    episodeIndex = 1,
                    sourceName = "StreamWish",
                )
            )

            val all = db.getWatchHistory()
            assertEquals(2, all.size)
            assertEquals("modern-2", all[0].id)
            assertEquals("https://example.org/andor/s1e2", all[0].episodeDataUrl)
            assertEquals(1, all[0].episodeIndex)
            assertEquals("StreamWish", all[0].sourceName)
            assertEquals("legacy-1", all[1].id)

            db.upsertSearchHistory("Andor")
            assertEquals(listOf("Andor"), db.getSearchHistory())
        } finally {
            db.close()
        }

        // Re-opening must be idempotent
        val reopened = DatabaseManager(dbFile)
        try {
            assertEquals(2, reopened.getWatchHistory().size)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun `json preference store persists types atomically`(@TempDir tmp: File) {
        val prefFile = File(tmp, "prefs.json")
        val store1 = JsonPreferenceStore(prefFile)
        store1.applyBatch(
            clearAll = false,
            ops = mapOf(
                "str" to TypedPrefEntry("S", "hola"),
                "flag" to TypedPrefEntry("B", "true"),
                "num" to TypedPrefEntry("I", "42"),
                "set" to TypedPrefEntry("SS", listValue = listOf("a", "b")),
            )
        )
        val store2 = JsonPreferenceStore(prefFile)
        assertEquals("hola", store2.getString("str", null))
        assertEquals(true, store2.getBoolean("flag", false))
        assertEquals(42, store2.getInt("num", 0))
        assertEquals(setOf("a", "b"), store2.getStringSet("set", null)?.toSet())
    }
}

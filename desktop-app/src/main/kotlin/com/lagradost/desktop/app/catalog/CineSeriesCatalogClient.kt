package com.lagradost.desktop.app.catalog

import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import java.net.URLEncoder
import kotlin.random.Random

enum class CinemetaMediaType(val apiValue: String, val label: String) {
    MOVIE("movie", "Películas"),
    SERIES("series", "Series"),
}

enum class CinemetaSort(val apiValue: String, val label: String) {
    TOP("top", "Populares"),
    IMDB_RATING("imdbRating", "Mejor valoradas"),
}

data class CinemetaGenreOption(
    val value: String,
    val label: String,
)

val CINEMETA_GENRE_OPTIONS: List<CinemetaGenreOption> = listOf(
    CinemetaGenreOption("", "Sin género"),
    CinemetaGenreOption("Action", "Acción"),
    CinemetaGenreOption("Adventure", "Aventura"),
    CinemetaGenreOption("Animation", "Animación"),
    CinemetaGenreOption("Comedy", "Comedia"),
    CinemetaGenreOption("Crime", "Crimen"),
    CinemetaGenreOption("Documentary", "Documental"),
    CinemetaGenreOption("Drama", "Drama"),
    CinemetaGenreOption("Family", "Familia"),
    CinemetaGenreOption("Fantasy", "Fantasía"),
    CinemetaGenreOption("History", "Historia"),
    CinemetaGenreOption("Horror", "Terror"),
    CinemetaGenreOption("Mystery", "Misterio"),
    CinemetaGenreOption("Romance", "Romance"),
    CinemetaGenreOption("Sci-Fi", "Sci-Fi"),
    CinemetaGenreOption("Thriller", "Thriller"),
    CinemetaGenreOption("War", "Bélica"),
    CinemetaGenreOption("Western", "Western"),
)

data class CinemetaCatalogFilter(
    val mediaType: CinemetaMediaType = CinemetaMediaType.MOVIE,
    val sort: CinemetaSort = CinemetaSort.TOP,
    val genre: String = "",
    val search: String = "",
)

data class CinemetaItem(
    val id: String,
    val type: String,
    val name: String,
    val releaseInfo: String?,
    val imdbRating: String?,
    val posterUrl: String?,
    val genres: List<String>,
    val description: String?,
) {
    val scoreOutOf10: Double?
        get() = imdbRating?.toDoubleOrNull()?.takeIf { it > 0.0 }

    val typeBadgeLabel: String
        get() = if (type.equals("series", ignoreCase = true)) "Serie" else "Película"
}

data class CinemetaPageResult(
    val items: List<CinemetaItem>,
    val skip: Int,
    val hasNextPage: Boolean,
)

private val cinemetaJson = Json { ignoreUnknownKeys = true; isLenient = true }

private fun encodeQueryComponent(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

internal fun buildCinemetaUrl(filter: CinemetaCatalogFilter, skip: Int): String {
    val base = "https://v3-cinemeta.strem.io/catalog/${filter.mediaType.apiValue}/${filter.sort.apiValue}"
    val extras = buildList {
        val trimmedSearch = filter.search.trim()
        if (trimmedSearch.isNotEmpty()) {
            add("search=${encodeQueryComponent(trimmedSearch)}")
        } else if (filter.genre.isNotBlank()) {
            add("genre=${encodeQueryComponent(filter.genre.trim())}")
        }
        if (skip > 0) {
            add("skip=$skip")
        }
    }
    return if (extras.isEmpty()) {
        "$base.json"
    } else {
        "$base/${extras.joinToString("&")}.json"
    }
}

private fun JsonElement?.asObjOrNull(): JsonObject? = this as? JsonObject
private fun JsonElement?.asArrOrNull(): JsonArray? = this as? JsonArray
private fun JsonElement?.asStrOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

internal fun parseCinemetaResponse(jsonBody: String, skip: Int): CinemetaPageResult {
    val root = cinemetaJson.parseToJsonElement(jsonBody).jsonObject
    val metas = root["metas"].asArrOrNull().orEmpty()
    val items = metas.mapNotNull { el ->
        val obj = el.asObjOrNull() ?: return@mapNotNull null
        val id = obj["id"].asStrOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val name = obj["name"].asStrOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val type = obj["type"].asStrOrNull()?.takeIf { it.isNotBlank() } ?: "movie"
        val genres = obj["genres"].asArrOrNull().orEmpty().mapNotNull { g ->
            g.asStrOrNull()?.takeIf { it.isNotBlank() }
        }
        CinemetaItem(
            id = id,
            type = type,
            name = name,
            releaseInfo = obj["releaseInfo"].asStrOrNull()?.takeIf { it.isNotBlank() },
            imdbRating = obj["imdbRating"].asStrOrNull()?.takeIf { it.isNotBlank() },
            posterUrl = obj["poster"].asStrOrNull()?.takeIf { it.isNotBlank() },
            genres = genres,
            description = obj["description"].asStrOrNull()?.takeIf { it.isNotBlank() },
        )
    }
    return CinemetaPageResult(
        items = items,
        skip = skip.coerceAtLeast(0),
        hasNextPage = items.size >= 25,
    )
}

/**
 * Public, key-free Cinemeta catalog client for Movies & Series discovery.
 */
object CineSeriesCatalogClient {
    suspend fun fetchPage(
        filter: CinemetaCatalogFilter,
        skip: Int = 0,
    ): CinemetaPageResult = withContext(Dispatchers.IO) {
        val url = buildCinemetaUrl(filter, skip)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        app.baseClient.newCall(req).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                error("Cinemeta HTTP ${resp.code}")
            }
            parseCinemetaResponse(body, skip)
        }
    }

    suspend fun fetchRandom(filter: CinemetaCatalogFilter): CinemetaItem? {
        val randomSkip = if (filter.search.isBlank()) Random.nextInt(0, 3) * 25 else 0
        val page = fetchPage(filter, skip = randomSkip)
        if (page.items.isNotEmpty()) {
            return page.items.random()
        }
        if (randomSkip > 0) {
            return fetchPage(filter, skip = 0).items.randomOrNull()
        }
        return null
    }
}

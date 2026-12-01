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
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.random.Random

enum class AniListSort(val apiValue: String, val label: String) {
    POPULARITY_DESC("POPULARITY_DESC", "Popularidad"),
    TRENDING_DESC("TRENDING_DESC", "Tendencia"),
    SCORE_DESC("SCORE_DESC", "Puntuación"),
    START_DATE_DESC("START_DATE_DESC", "Más recientes"),
    TITLE_ROMAJI("TITLE_ROMAJI", "Nombre (A–Z)"),
}

enum class AniListStatus(val apiValue: String, val label: String) {
    RELEASING("RELEASING", "En emisión"),
    FINISHED("FINISHED", "Finalizado"),
    NOT_YET_RELEASED("NOT_YET_RELEASED", "Por estrenar"),
}

enum class AniListFormat(val apiValue: String, val label: String) {
    TV("TV", "Animes / Serie"),
    MOVIE("MOVIE", "Películas"),
    OVA("OVA", "OVAs"),
    ONA("ONA", "ONAs"),
    SPECIAL("SPECIAL", "Especiales"),
}

data class AniListGenreOption(
    val label: String,
    val genreValue: String? = null,
    val tagValue: String? = null,
)

data class AniListDemographyOption(
    val label: String,
    val tagValue: String,
)

val ANILIST_GENRE_OPTIONS: List<AniListGenreOption> = listOf(
    AniListGenreOption("Acción", genreValue = "Action"),
    AniListGenreOption("Aventura", genreValue = "Adventure"),
    AniListGenreOption("Comedia", genreValue = "Comedy"),
    AniListGenreOption("Drama", genreValue = "Drama"),
    AniListGenreOption("Ecchi", genreValue = "Ecchi"),
    AniListGenreOption("Fantasía", genreValue = "Fantasy"),
    AniListGenreOption("Isekai", tagValue = "Isekai"),
    AniListGenreOption("Terror", genreValue = "Horror"),
    AniListGenreOption("Mahou Shoujo", genreValue = "Mahou Shoujo"),
    AniListGenreOption("Mecha", genreValue = "Mecha"),
    AniListGenreOption("Música", genreValue = "Music"),
    AniListGenreOption("Misterio", genreValue = "Mystery"),
    AniListGenreOption("Psicológico", genreValue = "Psychological"),
    AniListGenreOption("Romance", genreValue = "Romance"),
    AniListGenreOption("Sci-Fi", genreValue = "Sci-Fi"),
    AniListGenreOption("Cosas de la vida", genreValue = "Slice of Life"),
    AniListGenreOption("Deportes", genreValue = "Sports"),
    AniListGenreOption("Sobrenatural", genreValue = "Supernatural"),
    AniListGenreOption("Thriller", genreValue = "Thriller"),
)

val ANILIST_DEMOGRAPHY_OPTIONS: List<AniListDemographyOption> = listOf(
    AniListDemographyOption("Shounen", "Shounen"),
    AniListDemographyOption("Seinen", "Seinen"),
    AniListDemographyOption("Shoujo", "Shoujo"),
    AniListDemographyOption("Josei", "Josei"),
    AniListDemographyOption("Infantil", "Kids"),
)

data class AniListCatalogFilter(
    val sort: AniListSort = AniListSort.POPULARITY_DESC,
    val genre: AniListGenreOption? = null,
    val demography: AniListDemographyOption? = null,
    val status: AniListStatus? = null,
    val format: AniListFormat? = null,
    val search: String = "",
)

data class AniListAnimeItem(
    val id: Int,
    val titleRomaji: String,
    val titleEnglish: String?,
    val format: String?,
    val status: String?,
    val episodes: Int?,
    val averageScore: Int?,
    val genres: List<String>,
    val coverUrl: String?,
    val seasonYear: Int?,
    val description: String?,
) {
    val displayTitle: String
        get() = titleRomaji.ifBlank { titleEnglish.orEmpty() }

    val formatBadgeLabel: String
        get() = when (format) {
            "TV", "TV_SHORT" -> "Serie"
            "MOVIE" -> "Película"
            "OVA" -> "OVA"
            "ONA" -> "ONA"
            "SPECIAL" -> "Especial"
            else -> format ?: "Anime"
        }

    val statusBadgeLabel: String
        get() = when (status) {
            "RELEASING" -> "En emisión"
            "FINISHED" -> "Concluido"
            "NOT_YET_RELEASED" -> "Por estrenar"
            "CANCELLED" -> "Cancelado"
            "HIATUS" -> "En pausa"
            else -> status.orEmpty()
        }

    val scoreOutOf10: Double?
        get() = averageScore?.takeIf { it > 0 }?.let { it / 10.0 }

    val cleanDescription: String?
        get() = description
            ?.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            ?.replace(Regex("<[^>]+>"), "")
            ?.replace("&quot;", "\"")
            ?.replace("&amp;", "&")
            ?.replace("&#039;", "'")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
}

data class AniListPageResult(
    val items: List<AniListAnimeItem>,
    val currentPage: Int,
    val lastPage: Int,
    val hasNextPage: Boolean,
    val total: Int,
)

private const val ANILIST_ENDPOINT = "https://graphql.anilist.co"
private const val ANILIST_GRAPHQL_QUERY = """
query (
  ${'$'}page: Int,
  ${'$'}perPage: Int,
  ${'$'}sort: [MediaSort],
  ${'$'}genre: String,
  ${'$'}tag_in: [String],
  ${'$'}status: MediaStatus,
  ${'$'}format: MediaFormat,
  ${'$'}search: String
) {
  Page(page: ${'$'}page, perPage: ${'$'}perPage) {
    pageInfo {
      currentPage
      lastPage
      hasNextPage
      total
    }
    media(
      type: ANIME,
      isAdult: false,
      sort: ${'$'}sort,
      genre: ${'$'}genre,
      tag_in: ${'$'}tag_in,
      status: ${'$'}status,
      format: ${'$'}format,
      search: ${'$'}search
    ) {
      id
      title {
        romaji
        english
      }
      format
      status
      episodes
      averageScore
      genres
      seasonYear
      description(asHtml: false)
      coverImage {
        extraLarge
        large
      }
    }
  }
}
"""

private val aniListJson = Json { ignoreUnknownKeys = true; isLenient = true }

internal fun buildAniListRequestBody(
    filter: AniListCatalogFilter,
    page: Int,
    perPage: Int,
): String {
    val tags = buildList {
        filter.genre?.tagValue?.let { add(it) }
        filter.demography?.tagValue?.let { add(it) }
    }
    val variables = buildJsonObject {
        put("page", page.coerceAtLeast(1))
        put("perPage", perPage.coerceIn(1, 50))
        put("sort", buildJsonArray { add(JsonPrimitive(filter.sort.apiValue)) })
        filter.genre?.genreValue?.let { put("genre", it) }
        if (tags.isNotEmpty()) {
            put("tag_in", buildJsonArray { tags.forEach { add(JsonPrimitive(it)) } })
        }
        filter.status?.let { put("status", it.apiValue) }
        filter.format?.let { put("format", it.apiValue) }
        filter.search.trim().takeIf { it.isNotEmpty() }?.let { put("search", it) }
    }
    val payload = buildJsonObject {
        put("query", ANILIST_GRAPHQL_QUERY)
        put("variables", variables)
    }
    return payload.toString()
}

private fun JsonElement?.asObjOrNull(): JsonObject? = this as? JsonObject
private fun JsonElement?.asArrOrNull(): JsonArray? = this as? JsonArray
private fun JsonElement?.asStrOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

internal fun parseAniListResponse(jsonBody: String): AniListPageResult {
    val root = aniListJson.parseToJsonElement(jsonBody).jsonObject
    val errors = root["errors"].asArrOrNull()
    if (errors != null && errors.isNotEmpty()) {
        val msg = errors.first().asObjOrNull()?.get("message").asStrOrNull() ?: "Error en AniList API"
        error(msg)
    }
    val pageObj = root["data"]?.jsonObject?.get("Page")?.jsonObject
        ?: error("Respuesta inesperada de AniList")
    val info = pageObj["pageInfo"]?.jsonObject
    val currentPage = info?.get("currentPage")?.jsonPrimitive?.intOrNull ?: 1
    val lastPage = info?.get("lastPage")?.jsonPrimitive?.intOrNull ?: 1
    val hasNextPage = info?.get("hasNextPage")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
    val total = info?.get("total")?.jsonPrimitive?.intOrNull ?: 0

    val mediaList = pageObj["media"]?.jsonArray.orEmpty().mapNotNull { el ->
        val obj = el.asObjOrNull() ?: return@mapNotNull null
        val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
        val titleObj = obj["title"].asObjOrNull()
        val romaji = titleObj?.get("romaji").asStrOrNull().orEmpty()
        val english = titleObj?.get("english").asStrOrNull()
        val displayFallback = romaji.ifBlank { english.orEmpty() }
        if (displayFallback.isBlank()) return@mapNotNull null
        val coverObj = obj["coverImage"].asObjOrNull()
        val coverUrl = coverObj?.get("extraLarge").asStrOrNull() ?: coverObj?.get("large").asStrOrNull()
        val genres = obj["genres"].asArrOrNull().orEmpty().mapNotNull { it.asStrOrNull() }

        AniListAnimeItem(
            id = id,
            titleRomaji = romaji,
            titleEnglish = english,
            format = obj["format"].asStrOrNull(),
            status = obj["status"].asStrOrNull(),
            episodes = obj["episodes"]?.jsonPrimitive?.intOrNull,
            averageScore = obj["averageScore"]?.jsonPrimitive?.intOrNull,
            genres = genres,
            coverUrl = coverUrl,
            seasonYear = obj["seasonYear"]?.jsonPrimitive?.intOrNull,
            description = obj["description"].asStrOrNull(),
        )
    }

    return AniListPageResult(
        items = mediaList,
        currentPage = currentPage,
        lastPage = lastPage,
        hasNextPage = hasNextPage,
        total = total,
    )
}

object AniListCatalogClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun fetchPage(
        filter: AniListCatalogFilter,
        page: Int = 1,
        perPage: Int = 30,
    ): AniListPageResult = withContext(Dispatchers.IO) {
        val bodyStr = buildAniListRequestBody(filter, page, perPage)
        val req = Request.Builder()
            .url(ANILIST_ENDPOINT)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(bodyStr.toRequestBody(jsonMediaType))
            .build()
        app.baseClient.newCall(req).execute().use { resp ->
            val respBody = resp.body.string()
            if (!resp.isSuccessful) {
                error("AniList HTTP ${resp.code}")
            }
            parseAniListResponse(respBody)
        }
    }

    suspend fun fetchRandom(filter: AniListCatalogFilter): AniListAnimeItem? {
        val probe = fetchPage(filter, page = 1, perPage = 1)
        val cap = probe.total.coerceAtMost(500)
        if (cap <= 0) return null
        val randomPage = Random.nextInt(1, cap + 1)
        return fetchPage(filter, page = randomPage, perPage = 1).items.firstOrNull()
    }
}

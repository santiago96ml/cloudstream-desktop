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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import kotlin.random.Random

data class JkOption(val value: String, val label: String)

val JK_SORT_OPTIONS: List<JkOption> = listOf(
    JkOption("", "Por fecha"),
    JkOption("nombre", "Por nombre"),
    JkOption("popularidad", "Por popularidad"),
)

val JK_GENRE_OPTIONS: List<JkOption> = listOf(
    JkOption("", "Sin género"),
    JkOption("accion", "Acción"),
    JkOption("aventura", "Aventura"),
    JkOption("comedia", "Comedia"),
    JkOption("drama", "Drama"),
    JkOption("ecchi", "Ecchi"),
    JkOption("fantasia", "Fantasía"),
    JkOption("isekai", "Isekai"),
    JkOption("magia", "Magia"),
    JkOption("artes-marciales", "Artes Marciales"),
    JkOption("mecha", "Mecha"),
    JkOption("misterio", "Misterio"),
    JkOption("musica", "Música"),
    JkOption("psicologico", "Psicológico"),
    JkOption("romance", "Romance"),
    JkOption("sci-fi", "Sci-Fi"),
    JkOption("seinen", "Seinen"),
    JkOption("shounen", "Shounen"),
    JkOption("shoujo", "Shoujo"),
    JkOption("josei", "Josei"),
    JkOption("deportes", "Deportes"),
    JkOption("sobrenatural", "Sobrenatural"),
    JkOption("terror", "Terror"),
    JkOption("thriller", "Thriller"),
    JkOption("historico", "Histórico"),
    JkOption("colegial", "Colegial"),
    JkOption("demonios", "Demonios"),
    JkOption("super-poderes", "Super Poderes"),
    JkOption("vampiros", "Vampiros"),
    JkOption("harem", "Harem"),
    JkOption("cosas-de-la-vida", "Cosas de la vida"),
    JkOption("militar", "Militar"),
    JkOption("policial", "Policial"),
    JkOption("samurai", "Samurai"),
    JkOption("space", "Space"),
    JkOption("juegos", "Juegos"),
    JkOption("parodia", "Parodia"),
    JkOption("latino", "Español Latino"),
)

val JK_DEMOGRAPHY_OPTIONS: List<JkOption> = listOf(
    JkOption("", "Sin demografía"),
    JkOption("nios", "Niños"),
    JkOption("shoujo", "Shoujo"),
    JkOption("shounen", "Shounen"),
    JkOption("seinen", "Seinen"),
    JkOption("josei", "Josei"),
)

val JK_CATEGORY_OPTIONS: List<JkOption> = listOf(
    JkOption("", "Sin categoría"),
    JkOption("latino", "Latino"),
    JkOption("donghua", "Donghua"),
)

val JK_TYPE_OPTIONS: List<JkOption> = listOf(
    JkOption("", "Sin tipo"),
    JkOption("animes", "Animes"),
    JkOption("peliculas", "Películas"),
    JkOption("especiales", "Especiales"),
    JkOption("ovas", "OVAs"),
    JkOption("onas", "ONAs"),
)

val JK_STATUS_OPTIONS: List<JkOption> = listOf(
    JkOption("", "Ninguno"),
    JkOption("emision", "En emisión"),
    JkOption("finalizados", "Finalizado"),
    JkOption("estrenos", "Por Estrenar"),
)

val JK_ORDER_OPTIONS: List<JkOption> = listOf(
    JkOption("", "Descendente"),
    JkOption("asc", "Ascendente"),
)

data class JkDirectoryFilter(
    val sort: String = "popularidad",
    val genre: String = "",
    val demography: String = "",
    val category: String = "",
    val type: String = "",
    val status: String = "",
    val order: String = "",
)

data class JkDirectoryItem(
    val id: Int,
    val title: String,
    val synopsis: String?,
    val image: String?,
    val slug: String,
    val type: String?,
    val status: String?,
    val url: String,
    val estado: String?,
    val tipo: String?,
)

data class JkDirectoryPageResult(
    val items: List<JkDirectoryItem>,
    val currentPage: Int,
    val lastPage: Int,
    val total: Int,
    val hasNextPage: Boolean,
)

private val jkJson = Json { ignoreUnknownKeys = true; isLenient = true }

internal fun buildJkDirectoryUrl(filter: JkDirectoryFilter, page: Int): String {
    val builder = "https://jkanime.net/directorio".toHttpUrl().newBuilder()
    if (filter.sort.isNotBlank()) builder.addQueryParameter("filtro", filter.sort)
    if (filter.genre.isNotBlank()) builder.addQueryParameter("genero", filter.genre)
    if (filter.demography.isNotBlank()) builder.addQueryParameter("demografia", filter.demography)
    if (filter.category.isNotBlank()) builder.addQueryParameter("categoria", filter.category)
    if (filter.type.isNotBlank()) builder.addQueryParameter("tipo", filter.type)
    if (filter.status.isNotBlank()) builder.addQueryParameter("estado", filter.status)
    if (filter.order.isNotBlank()) builder.addQueryParameter("orden", filter.order)
    builder.addQueryParameter("p", page.coerceAtLeast(1).toString())
    return builder.build().toString()
}

/**
 * Extracts the balanced JSON object assigned to `var animes = { ... }` safely,
 * handling string literals and escaped quotes inside synopses.
 */
internal fun extractVarAnimesJson(html: String): String? {
    val markerMatch = Regex("""var\s+animes\s*=\s*\{""").find(html) ?: return null
    val startIdx = markerMatch.range.last
    var depth = 0
    var inString = false
    var escaped = false
    for (i in startIdx until html.length) {
        val ch = html[i]
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                inString = false
            }
        } else {
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return html.substring(startIdx, i + 1)
                    }
                }
            }
        }
    }
    return null
}

private fun JsonElement?.strOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull

internal fun parseJkDirectoryHtml(html: String): JkDirectoryPageResult {
    val rawJson = extractVarAnimesJson(html)
        ?: error("No se pudo extraer el catálogo de JKAnime (posible bloqueo o cambio de página)")
    val obj = jkJson.parseToJsonElement(rawJson).jsonObject
    val currentPage = obj["current_page"]?.jsonPrimitive?.intOrNull ?: 1
    val lastPage = obj["last_page"]?.jsonPrimitive?.intOrNull ?: 1
    val total = obj["total"]?.jsonPrimitive?.intOrNull ?: 0
    val nextPageUrl = obj["next_page_url"].strOrNull()

    val dataArr = obj["data"] as? JsonArray ?: JsonArray(emptyList())
    val items = dataArr.mapNotNull { el ->
        val itemObj = el as? JsonObject ?: return@mapNotNull null
        val id = itemObj["id"]?.jsonPrimitive?.intOrNull ?: 0
        val title = itemObj["title"].strOrNull()?.trim().orEmpty()
        val url = itemObj["url"].strOrNull()?.trim().orEmpty()
        if (title.isBlank() || url.isBlank()) return@mapNotNull null
        JkDirectoryItem(
            id = id,
            title = title,
            synopsis = itemObj["synopsis"].strOrNull()?.trim()?.takeIf { it.isNotBlank() },
            image = itemObj["image"].strOrNull()?.trim()?.takeIf { it.isNotBlank() },
            slug = itemObj["slug"].strOrNull()?.trim().orEmpty(),
            type = itemObj["type"].strOrNull()?.trim(),
            status = itemObj["status"].strOrNull()?.trim(),
            url = url,
            estado = itemObj["estado"].strOrNull()?.trim(),
            tipo = itemObj["tipo"].strOrNull()?.trim(),
        )
    }

    return JkDirectoryPageResult(
        items = items,
        currentPage = currentPage,
        lastPage = lastPage,
        total = total,
        hasNextPage = !nextPageUrl.isNullOrBlank() || currentPage < lastPage,
    )
}

object JkAnimeDirectoryClient {
    suspend fun fetchPage(
        filter: JkDirectoryFilter,
        page: Int = 1,
    ): JkDirectoryPageResult = withContext(Dispatchers.IO) {
        val url = buildJkDirectoryUrl(filter, page)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://jkanime.net/")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .get()
            .build()
        app.baseClient.newCall(req).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                error("JKAnime HTTP ${resp.code}")
            }
            parseJkDirectoryHtml(body)
        }
    }

    suspend fun fetchRandom(filter: JkDirectoryFilter, knownLastPage: Int? = null): JkDirectoryItem? {
        val last = knownLastPage?.takeIf { it > 0 } ?: fetchPage(filter, page = 1).lastPage
        if (last <= 0) return null
        val targetPage = Random.nextInt(1, last.coerceAtMost(50) + 1)
        val res = fetchPage(filter, page = targetPage)
        return res.items.randomOrNull()
    }
}

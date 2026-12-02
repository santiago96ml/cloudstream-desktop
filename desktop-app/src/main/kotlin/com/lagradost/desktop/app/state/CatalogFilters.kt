package com.lagradost.desktop.app.state

import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newHomePageResponse

const val GENERAL_CATALOG_PROVIDER = "__GENERAL__"
const val ANILIST_CATALOG_PROVIDER = "__ANILIST__"
const val JKANIME_DIRECTORY_PROVIDER = "__JKANIME_DIR__"
const val CINEMETA_CATALOG_PROVIDER = "__CINEMETA__"

enum class CatalogCategoryFilter(val label: String) {
    ALL("Todo"),
    ANIME("Anime"),
    MOVIES("Películas"),
    SERIES("Series"),
}

enum class CatalogAudioFilter(val label: String) {
    ALL("Todos"),
    SPANISH_DUB("Español / Latino"),
    SUBBED("Subtitulado (SUB)"),
}

enum class CatalogViewMode(val label: String) {
    GRID("Grilla"),
    CAROUSEL("Carrusel"),
}

data class GeneralCatalogSection(
    val providerName: String,
    val sectionName: String,
    val items: List<SearchResponse>,
    val hasNext: Boolean = true,
    val error: String? = null,
)

data class SourceResolverSession(
    val title: String,
    val altTitle: String?,
    val coverUrl: String?,
    val subtitle: String,
    val synopsis: String?,
    val searching: Boolean = true,
    val completedProviders: Int = 0,
    val totalProviders: Int = 0,
    val groups: List<ProviderSearchGroup> = emptyList(),
)

private val ACCENT_REGEX = Regex("\\p{Mn}+")
private val SUB_MARKERS = listOf(
    "subtitulad", "sub esp", "sub-esp", "sub espanol", "vose", "(sub)", "[sub]", "-sub", "subbed", "japones"
)
private val DUB_MARKERS = listOf(
    "latino", "castellano", "doblado", "doblaje", "audio latino", "audio espanol",
    "(dub)", "[dub]", "-dub", "dubbed", "-lat", "(lat)", "[lat]", "es-la", "es-es"
)

internal fun normalizeCatalogText(raw: String): String =
    java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
        .replace(ACCENT_REGEX, "")
        .lowercase()

private val LIVE_TV_NAME_HINTS = listOf(
    "angulismo", "cablevision", "izzigo", "ppv", "sportsbite", "iptv", "tv en vivo"
)

internal fun isLiveTvProvider(api: MainAPI): Boolean {
    val types = api.supportedTypes
    if (types.isNotEmpty() && types.all { it == TvType.Live }) return true
    if (TvType.Live in types && types.none {
            it == TvType.Anime || it == TvType.AnimeMovie || it == TvType.Movie || it == TvType.TvSeries
        }
    ) return true
    val normName = normalizeCatalogText(api.name)
    return LIVE_TV_NAME_HINTS.any { normName.contains(it) }
}

internal fun providerMatchesCategory(api: MainAPI, category: CatalogCategoryFilter): Boolean {
    if (api.mainUrl.equals("NONE", ignoreCase = true) || !api.hasMainPage) return false
    if (isLiveTvProvider(api)) return false
    if (category == CatalogCategoryFilter.ALL) return true
    val types = api.supportedTypes
    val normName = normalizeCatalogText(api.name)
    return when (category) {
        CatalogCategoryFilter.ALL -> true
        CatalogCategoryFilter.ANIME -> {
            types.any { it == TvType.Anime || it == TvType.AnimeMovie || it == TvType.OVA } ||
                normName.contains("anime") || normName.contains("donghua")
        }
        CatalogCategoryFilter.MOVIES -> {
            types.isEmpty() || types.any { it == TvType.Movie || it == TvType.AnimeMovie || it == TvType.Documentary }
        }
        CatalogCategoryFilter.SERIES -> {
            types.isEmpty() || types.any { it == TvType.TvSeries || it == TvType.AsianDrama || it == TvType.Cartoon }
        }
    }
}

internal fun itemMatchesCategory(
    item: SearchResponse,
    sectionName: String,
    provider: MainAPI?,
    category: CatalogCategoryFilter,
): Boolean {
    if (category == CatalogCategoryFilter.ALL) return true
    when (item.type) {
        TvType.Anime, TvType.OVA -> return category == CatalogCategoryFilter.ANIME
        TvType.AnimeMovie -> return category == CatalogCategoryFilter.ANIME || category == CatalogCategoryFilter.MOVIES
        TvType.Movie, TvType.Documentary -> return category == CatalogCategoryFilter.MOVIES
        TvType.TvSeries, TvType.AsianDrama, TvType.Cartoon -> return category == CatalogCategoryFilter.SERIES
        else -> {}
    }
    val normSec = normalizeCatalogText(sectionName)
    return when (category) {
        CatalogCategoryFilter.ALL -> true
        CatalogCategoryFilter.ANIME -> {
            normSec.contains("anime") || normSec.contains("ova") || normSec.contains("donghua") ||
                (provider != null && providerMatchesCategory(provider, CatalogCategoryFilter.ANIME))
        }
        CatalogCategoryFilter.MOVIES -> {
            normSec.contains("pelicula") || normSec.contains("movie") || normSec.contains("cine") ||
                (provider != null && providerMatchesCategory(provider, CatalogCategoryFilter.MOVIES))
        }
        CatalogCategoryFilter.SERIES -> {
            normSec.contains("serie") || normSec.contains("dorama") || normSec.contains("drama") ||
                (provider != null && providerMatchesCategory(provider, CatalogCategoryFilter.SERIES))
        }
    }
}

private fun containsDubMarker(normText: String): Boolean {
    if (DUB_MARKERS.any { normText.contains(it) }) return true
    return normText.contains("espanol") &&
        !normText.contains("sub") &&
        !normText.contains("vose")
}

internal fun itemMatchesAudioFilter(
    item: SearchResponse,
    sectionName: String,
    provider: MainAPI?,
    audio: CatalogAudioFilter,
): Boolean {
    if (audio == CatalogAudioFilter.ALL) return true
    val dubSet = (item as? AnimeSearchResponse)?.dubStatus.orEmpty()
    val normTitle = normalizeCatalogText(item.name)
    val normUrl = normalizeCatalogText(item.url)
    val normSec = normalizeCatalogText(sectionName)
    val normProv = normalizeCatalogText(provider?.name ?: item.apiName)

    val textHasSub = SUB_MARKERS.any { normTitle.contains(it) || normUrl.contains(it) || normSec.contains(it) }
    val textHasDub = containsDubMarker(normTitle) || containsDubMarker(normUrl) || containsDubMarker(normSec)

    val hasDub = DubStatus.Dubbed in dubSet || textHasDub
    val hasSub = DubStatus.Subbed in dubSet || textHasSub

    val provTypes = provider?.supportedTypes.orEmpty()
    val isAnime = item is AnimeSearchResponse ||
        item.type == TvType.Anime || item.type == TvType.AnimeMovie || item.type == TvType.OVA ||
        (provTypes.isNotEmpty() && provTypes.all { it == TvType.Anime || it == TvType.AnimeMovie || it == TvType.OVA })

    val provLang = normalizeCatalogText(provider?.lang.orEmpty())
    val isSpanishProvider = provLang in setOf("es", "mx", "la", "ar") ||
        normProv.contains("latino") || normProv.contains("espanol") || normProv.contains("castellano")

    return when (audio) {
        CatalogAudioFilter.ALL -> true
        CatalogAudioFilter.SPANISH_DUB -> hasDub || (!hasSub && !isAnime && isSpanishProvider)
        CatalogAudioFilter.SUBBED -> hasSub || (!hasDub && isAnime && !normProv.contains("sololatino"))
    }
}

internal fun pickBestSectionForProvider(
    api: MainAPI,
    category: CatalogCategoryFilter,
    audio: CatalogAudioFilter,
): MainPageData? {
    if (api.mainPage.isEmpty()) return null
    return api.mainPage
        .withIndex()
        .maxByOrNull { (idx, mp) ->
            val norm = normalizeCatalogText("${mp.name} ${mp.data}")
            var score = 0
            when (audio) {
                CatalogAudioFilter.SPANISH_DUB -> {
                    if (norm.contains("latino") || norm.contains("espanol") || norm.contains("castellano") ||
                        norm.contains("doblado") || norm.contains("dub")
                    ) {
                        score += 10
                    }
                    if (norm.contains("subtitulad") || norm.contains("vose")) {
                        score -= 6
                    }
                }
                CatalogAudioFilter.SUBBED -> {
                    if (norm.contains("sub") || norm.contains("vose")) {
                        score += 10
                    }
                    if (norm.contains("latino") || norm.contains("castellano") || norm.contains("doblado")) {
                        score -= 6
                    }
                }
                CatalogAudioFilter.ALL -> {}
            }
            when (category) {
                CatalogCategoryFilter.MOVIES -> {
                    if (norm.contains("pelicula") || norm.contains("movie") || norm.contains("cine")) score += 8
                }
                CatalogCategoryFilter.ANIME -> {
                    if (norm.contains("anime") || norm.contains("emision") || norm.contains("episodio")) score += 6
                    if (norm.contains("pelicula") || norm.contains("donghua")) score -= 2
                }
                CatalogCategoryFilter.SERIES -> {
                    if (norm.contains("serie") || norm.contains("dorama") || norm.contains("drama") || norm.contains("tv")) score += 8
                }
                CatalogCategoryFilter.ALL -> {}
            }
            // Prefer earlier sections on ties
            score * 100 - idx
        }?.value
}

internal fun mergeHomePageResponses(
    existing: HomePageResponse?,
    incoming: HomePageResponse?,
): Pair<HomePageResponse?, Int> {
    if (incoming == null) return existing to 0
    if (existing == null) {
        val count = incoming.items.sumOf { it.list.size }
        return incoming to count
    }
    var addedCount = 0
    val mergedLists = existing.items.toMutableList()
    for (incList in incoming.items) {
        val existingIdx = mergedLists.indexOfFirst { it.name.equals(incList.name, ignoreCase = true) }
        if (existingIdx >= 0) {
            val cur = mergedLists[existingIdx]
            val seen = cur.list.mapTo(HashSet()) { it.url }
            val fresh = incList.list.filter { seen.add(it.url) }
            addedCount += fresh.size
            if (fresh.isNotEmpty()) {
                mergedLists[existingIdx] = cur.copy(list = cur.list + fresh)
            }
        } else {
            val seen = HashSet<String>()
            val unique = incList.list.filter { seen.add(it.url) }
            addedCount += unique.size
            if (unique.isNotEmpty()) {
                mergedLists += incList.copy(list = unique)
            }
        }
    }
    return newHomePageResponse(mergedLists, hasNext = incoming.hasNext) to addedCount
}

internal fun interleaveCatalogItems(sections: List<GeneralCatalogSection>): List<SearchResponse> {
    if (sections.isEmpty()) return emptyList()
    val maxLen = sections.maxOfOrNull { it.items.size } ?: 0
    val seen = HashSet<String>()
    val out = ArrayList<SearchResponse>()
    for (i in 0 until maxLen) {
        for (sec in sections) {
            val item = sec.items.getOrNull(i) ?: continue
            val normTitle = normalizeCatalogText(item.name)
                .replace(Regex("[^a-z0-9]+"), " ")
                .trim()
            val key = normTitle.ifBlank { "${item.apiName}::${item.url}" }
            if (seen.add(key)) {
                out.add(item)
            }
        }
    }
    return out
}

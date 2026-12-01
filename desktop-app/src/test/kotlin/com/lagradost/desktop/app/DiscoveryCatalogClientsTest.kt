package com.lagradost.desktop.app

import com.lagradost.desktop.app.catalog.ANILIST_DEMOGRAPHY_OPTIONS
import com.lagradost.desktop.app.catalog.ANILIST_GENRE_OPTIONS
import com.lagradost.desktop.app.catalog.AniListCatalogFilter
import com.lagradost.desktop.app.catalog.AniListFormat
import com.lagradost.desktop.app.catalog.AniListSort
import com.lagradost.desktop.app.catalog.AniListStatus
import com.lagradost.desktop.app.catalog.JkDirectoryFilter
import com.lagradost.desktop.app.catalog.buildAniListRequestBody
import com.lagradost.desktop.app.catalog.buildJkDirectoryUrl
import com.lagradost.desktop.app.catalog.extractVarAnimesJson
import com.lagradost.desktop.app.catalog.parseAniListResponse
import com.lagradost.desktop.app.catalog.parseJkDirectoryHtml
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DiscoveryCatalogClientsTest {

    @Test
    fun `buildAniListRequestBody encodes genre tag_in status format sort and search safely`() {
        val isekai = ANILIST_GENRE_OPTIONS.first { it.label == "Isekai" }
        val shounen = ANILIST_DEMOGRAPHY_OPTIONS.first { it.label == "Shounen" }
        val filter = AniListCatalogFilter(
            sort = AniListSort.SCORE_DESC,
            genre = isekai,
            demography = shounen,
            status = AniListStatus.RELEASING,
            format = AniListFormat.TV,
            search = "One \"Piece\"",
        )

        val body = buildAniListRequestBody(filter, page = 2, perPage = 30)
        val json = Json.parseToJsonElement(body).jsonObject
        val vars = json["variables"]!!.jsonObject

        assertEquals(2, vars["page"]!!.jsonPrimitive.content.toInt())
        assertEquals(30, vars["perPage"]!!.jsonPrimitive.content.toInt())
        assertEquals("SCORE_DESC", vars["sort"]!!.jsonArray.first().jsonPrimitive.content)
        assertEquals(listOf("Isekai", "Shounen"), vars["tag_in"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("RELEASING", vars["status"]!!.jsonPrimitive.content)
        assertEquals("TV", vars["format"]!!.jsonPrimitive.content)
        assertEquals("One \"Piece\"", vars["search"]!!.jsonPrimitive.content)
    }

    @Test
    fun `parseAniListResponse parses media items pageInfo and strips HTML from descriptions`() {
        val sampleJson = """
            {
              "data": {
                "Page": {
                  "pageInfo": {
                    "currentPage": 1,
                    "lastPage": 100,
                    "hasNextPage": true,
                    "total": 3000
                  },
                  "media": [
                    {
                      "id": 21,
                      "title": { "romaji": "ONE PIECE", "english": "ONE PIECE" },
                      "format": "TV",
                      "status": "RELEASING",
                      "episodes": null,
                      "averageScore": 87,
                      "genres": ["Action", "Adventure"],
                      "seasonYear": 1999,
                      "description": "Gol D. Roger<br><i>Pirate King</i> &amp; crew.",
                      "coverImage": {
                        "extraLarge": "https://s4.anilist.co/onepiece-xl.jpg",
                        "large": "https://s4.anilist.co/onepiece-l.jpg"
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val parsed = parseAniListResponse(sampleJson)
        assertEquals(1, parsed.currentPage)
        assertEquals(100, parsed.lastPage)
        assertTrue(parsed.hasNextPage)
        assertEquals(3000, parsed.total)
        assertEquals(1, parsed.items.size)

        val item = parsed.items.first()
        assertEquals("ONE PIECE", item.displayTitle)
        assertEquals("Serie", item.formatBadgeLabel)
        assertEquals("En emisión", item.statusBadgeLabel)
        assertEquals(8.7, item.scoreOutOf10)
        assertEquals("https://s4.anilist.co/onepiece-xl.jpg", item.coverUrl)
        assertEquals("Gol D. Roger\nPirate King & crew.", item.cleanDescription)
    }

    @Test
    fun `buildJkDirectoryUrl encodes verified JKAnime query parameters`() {
        val url = buildJkDirectoryUrl(
            JkDirectoryFilter(
                sort = "popularidad",
                genre = "accion",
                demography = "shounen",
                category = "latino",
                type = "animes",
                status = "emision",
                order = "asc",
            ),
            page = 3,
        )
        assertTrue(url.startsWith("https://jkanime.net/directorio?"))
        assertTrue(url.contains("filtro=popularidad"))
        assertTrue(url.contains("genero=accion"))
        assertTrue(url.contains("demografia=shounen"))
        assertTrue(url.contains("categoria=latino"))
        assertTrue(url.contains("tipo=animes"))
        assertTrue(url.contains("estado=emision"))
        assertTrue(url.contains("orden=asc"))
        assertTrue(url.contains("p=3"))
    }

    @Test
    fun `extractVarAnimesJson and parseJkDirectoryHtml handle braces and quotes inside synopses`() {
        val html = """
            <html><head><title>Directorio</title></head><body>
            <script>
            var animes = {"current_page":1,"data":[{"id":251,"title":"Dragon Ball Z (Original)","synopsis":"Texto con }; y \"comillas\" y {llaves}.","image":"https://cdn.jkdesa.com/dbz.jpg","slug":"dragon-ball-z","type":"TV","status":"finished","url":"https://jkanime.net/dragon-ball-z/","estado":"Concluido","tipo":"Serie"}],"last_page":3,"next_page_url":"https://jkanime.net/directorio?p=2","total":61};
            var otro = 123;
            </script>
            </body></html>
        """.trimIndent()

        val extracted = extractVarAnimesJson(html)
        assertNotNull(extracted)
        assertTrue(extracted.endsWith("}"))

        val page = parseJkDirectoryHtml(html)
        assertEquals(1, page.currentPage)
        assertEquals(3, page.lastPage)
        assertEquals(61, page.total)
        assertTrue(page.hasNextPage)
        assertEquals(1, page.items.size)

        val item = page.items.first()
        assertEquals("Dragon Ball Z (Original)", item.title)
        assertEquals("Concluido", item.estado)
        assertEquals("Serie", item.tipo)
        assertEquals("https://jkanime.net/dragon-ball-z/", item.url)
        assertFalse(item.synopsis.isNullOrBlank())
    }
}

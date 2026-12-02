package com.lagradost.desktop.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.EpisodeResponse
import com.lagradost.desktop.app.qaTag
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.EpisodeSortOrder
import com.lagradost.desktop.app.state.ScreenRoute
import com.lagradost.desktop.app.state.canonicalizeEpisodes
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.DesktopHorizontalCarousel
import com.lagradost.desktop.app.ui.components.DesktopVerticalScrollbar
import com.lagradost.desktop.app.ui.components.PosterCard
import com.lagradost.desktop.app.ui.components.formatTimeMs
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailsScreen(
    state: DesktopAppState,
    route: ScreenRoute.Details,
) {
    val cs = LocalCloudStreamColors.current
    val details = state.currentDetails
    var bookmarkMenuOpen by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize().background(cs.background)) {
        if (state.detailsLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = cs.primary)
            }
        } else if (state.detailsError != null) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(state.detailsError ?: "Error", color = cs.ongoing)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { state.navigateBack() }) { Text("Volver", color = cs.onBackground) }
                    Button(onClick = { state.loadDetails(route.providerName, route.url) }) { Text("Reintentar") }
                }
            }
        } else if (details != null) {
            val resp = details.response
            val allEpisodes = details.episodes
            val canonicalAllAsc = remember(allEpisodes) {
                canonicalizeEpisodes(allEpisodes)
            }
            val seasons = remember(canonicalAllAsc) {
                canonicalAllAsc.map { it.season ?: 1 }.distinct().sorted()
            }
            var selectedSeason by remember(resp.url) { mutableStateOf(seasons.firstOrNull() ?: 1) }
            val seasonEpisodesAsc = remember(canonicalAllAsc, selectedSeason, seasons) {
                if (seasons.size <= 1) canonicalAllAsc else canonicalAllAsc.filter { (it.season ?: 1) == selectedSeason }
            }
            var episodeSort by remember(resp.url, state.defaultEpisodeSort) { mutableStateOf(state.defaultEpisodeSort) }
            var episodeFilterText by remember(resp.url, selectedSeason) { mutableStateOf("") }
            var selectedRangeIdx by remember(resp.url, selectedSeason) { mutableStateOf(-1) }
            val rangeChunks = remember(seasonEpisodesAsc) {
                if (seasonEpisodesAsc.size > 30) seasonEpisodesAsc.chunked(50) else emptyList()
            }
            val displayedEpisodes = remember(seasonEpisodesAsc, episodeSort, episodeFilterText, selectedRangeIdx, rangeChunks) {
                val trimmed = episodeFilterText.trim()
                val base = when {
                    trimmed.isNotEmpty() -> {
                        val matches = seasonEpisodesAsc.filter { ep ->
                            ep.episode?.toString()?.contains(trimmed, ignoreCase = true) == true ||
                                ep.name?.contains(trimmed, ignoreCase = true) == true
                        }
                        matches
                    }
                    selectedRangeIdx in rangeChunks.indices -> rangeChunks[selectedRangeIdx]
                    else -> seasonEpisodesAsc
                }
                val ordered = if (episodeSort == EpisodeSortOrder.DESCENDING) base.asReversed() else base
                if (trimmed.isNotEmpty()) {
                    ordered.sortedByDescending { it.episode?.toString() == trimmed }
                } else {
                    ordered
                }
            }

            val listState = rememberLazyListState()
            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                // Hero header with poster & metadata
                item(key = "header") {
                    Box(modifier = Modifier.fillMaxWidth().height(340.dp)) {
                        val bgUrl = resp.backgroundPosterUrl ?: resp.posterUrl
                        if (!bgUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = bgUrl,
                                contentDescription = resp.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            modifier = Modifier.fillMaxSize().background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.35f), cs.background.copy(alpha = 0.98f))
                                )
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            if (!resp.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = resp.posterUrl,
                                    contentDescription = resp.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .width(156.dp)
                                        .height(232.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(resp.name, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(resp.apiName, color = cs.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    resp.year?.let { Text(it.toString(), color = cs.onSurfaceVariant, fontSize = 13.sp) }
                                    (resp as? EpisodeResponse)?.showStatus?.let { Text(it.name, color = cs.ongoing, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                                    resp.score?.let { sc ->
                                        Text("★ ${"%.1f".format(sc.toDouble(10))}", color = Color(0xFFFFD54F), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                    resp.duration?.let { Text("${it}m", color = cs.onSurfaceVariant, fontSize = 13.sp) }
                                }
                                if (!resp.tags.isNullOrEmpty()) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        resp.tags!!.take(8).forEach { tag ->
                                            Surface(
                                                color = cs.surfaceVariant,
                                                shape = RoundedCornerShape(6.dp),
                                            ) {
                                                Text(tag, color = cs.onBackground, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                                            }
                                        }
                                    }
                                }
                                // Action buttons
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    val resumeRec = state.watchHistory.firstOrNull {
                                        it.providerName == details.provider.name &&
                                            (it.url == resp.url || it.url == route.url)
                                    }
                                    if (resumeRec != null) {
                                        Button(
                                            enabled = !state.linkExtractionBusy,
                                            onClick = { state.resumeFromWatchHistory(resumeRec) },
                                            colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = Color.White),
                                        ) {
                                            Icon(CloudStreamIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                "Continuar T${resumeRec.season ?: 1} · Ep. ${resumeRec.episodeNumber ?: 1}",
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }

                                    val firstEp = displayedEpisodes.firstOrNull() ?: seasonEpisodesAsc.firstOrNull() ?: canonicalAllAsc.firstOrNull()
                                    if (firstEp != null) {
                                        Button(
                                            enabled = !state.linkExtractionBusy,
                                            onClick = { state.playFromDetails(details, firstEp, canonicalAllAsc) },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                        ) {
                                            if (state.linkExtractionBusy) {
                                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                                            } else {
                                                Icon(CloudStreamIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                                            }
                                            Spacer(Modifier.width(6.dp))
                                            Text("Reproducir", fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    Box {
                                        val bm = state.currentBookmark
                                        OutlinedButton(onClick = { bookmarkMenuOpen = true }) {
                                            Icon(
                                                if (bm != null) CloudStreamIcons.Bookmark else CloudStreamIcons.BookmarkBorder,
                                                contentDescription = null,
                                                tint = if (bm != null) cs.primary else cs.onBackground,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(bm?.watchStatus ?: "Marcador", color = cs.onBackground)
                                        }
                                        DropdownMenu(expanded = bookmarkMenuOpen, onDismissRequest = { bookmarkMenuOpen = false }) {
                                            val options = listOf(
                                                "WATCHING" to "Viendo",
                                                "PLAN_TO_WATCH" to "Planeado",
                                                "COMPLETED" to "Completado",
                                                "ON_HOLD" to "En pausa",
                                                "DROPPED" to "Abandonado",
                                            )
                                            options.forEach { (code, label) ->
                                                DropdownMenuItem(
                                                    text = { Text(label) },
                                                    onClick = {
                                                        bookmarkMenuOpen = false
                                                        state.setBookmarkStatus(resp, code)
                                                    }
                                                )
                                            }
                                            if (bm != null) {
                                                DropdownMenuItem(
                                                    text = { Text("Quitar de Biblioteca", color = cs.ongoing) },
                                                    onClick = {
                                                        bookmarkMenuOpen = false
                                                        state.setBookmarkStatus(resp, null)
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    OutlinedButton(onClick = {
                                        runCatching {
                                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(resp.url), null)
                                            state.showToast("Enlace copiado al portapapeles")
                                        }
                                    }) { Text("Copiar enlace", color = cs.onBackground) }
                                }
                            }
                        }
                    }
                }

                // Synopsis
                if (!resp.plot.isNullOrBlank()) {
                    item(key = "plot") {
                        Text(
                            text = resp.plot.orEmpty(),
                            color = cs.onSurfaceVariant,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                }

                // Season selector
                if (seasons.size > 1) {
                    item(key = "seasons") {
                        DesktopHorizontalCarousel(
                            contentPadding = PaddingValues(horizontal = 24.dp),
                            horizontalSpacing = 8.dp,
                            showArrows = true,
                            showScrollbar = false,
                            scrollStepPx = 360f,
                        ) {
                            items(seasons) { s ->
                                FilterChip(
                                    selected = s == selectedSeason,
                                    onClick = { selectedSeason = s },
                                    label = { Text("Temporada $s") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = cs.primary,
                                        selectedLabelColor = Color.White,
                                    )
                                )
                            }
                        }
                    }
                }

                // Episodes section header + sort/filter controls
                item(key = "ep_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (displayedEpisodes.size == seasonEpisodesAsc.size) {
                                    "Episodios (${seasonEpisodesAsc.size})"
                                } else {
                                    "Episodios (${displayedEpisodes.size}/${seasonEpisodesAsc.size})"
                                },
                                color = cs.onBackground,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            if (seasonEpisodesAsc.size > 1) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterChip(
                                        selected = episodeSort == EpisodeSortOrder.ASCENDING,
                                        onClick = { episodeSort = EpisodeSortOrder.ASCENDING },
                                        label = { Text("1 → Último") },
                                        modifier = Modifier.qaTag(state, "ep_sort_asc"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = cs.primary,
                                            selectedLabelColor = Color.White,
                                        ),
                                    )
                                    FilterChip(
                                        selected = episodeSort == EpisodeSortOrder.DESCENDING,
                                        onClick = { episodeSort = EpisodeSortOrder.DESCENDING },
                                        label = { Text("Último → 1") },
                                        modifier = Modifier.qaTag(state, "ep_sort_desc"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = cs.primary,
                                            selectedLabelColor = Color.White,
                                        ),
                                    )
                                }
                            }
                        }

                        if (seasonEpisodesAsc.size > 5) {
                            OutlinedTextField(
                                value = episodeFilterText,
                                onValueChange = { episodeFilterText = it },
                                placeholder = { Text("Buscar o ir al capítulo (ej: 11)...") },
                                leadingIcon = { Icon(CloudStreamIcons.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (episodeFilterText.isNotEmpty()) {
                                        IconButton(onClick = { episodeFilterText = "" }) {
                                            Icon(CloudStreamIcons.Close, contentDescription = "Limpiar")
                                        }
                                    }
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).qaTag(state, "ep_search_input"),
                            )
                        }

                        if (rangeChunks.isNotEmpty() && episodeFilterText.isBlank()) {
                            DesktopHorizontalCarousel(
                                contentPadding = PaddingValues(horizontal = 24.dp),
                                horizontalSpacing = 8.dp,
                                showArrows = true,
                                showScrollbar = false,
                                scrollStepPx = 360f,
                            ) {
                                item(key = "range_all") {
                                    FilterChip(
                                        selected = selectedRangeIdx == -1,
                                        onClick = { selectedRangeIdx = -1 },
                                        label = { Text("Todos (${seasonEpisodesAsc.size})") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = cs.primary,
                                            selectedLabelColor = Color.White,
                                        ),
                                    )
                                }
                                itemsIndexed(rangeChunks, key = { idx, _ -> "range_$idx" }) { idx, chunk ->
                                    val startNum = chunk.firstOrNull()?.episode ?: (idx * 50 + 1)
                                    val endNum = chunk.lastOrNull()?.episode ?: (idx * 50 + chunk.size)
                                    FilterChip(
                                        selected = selectedRangeIdx == idx,
                                        onClick = { selectedRangeIdx = idx },
                                        label = { Text("$startNum–$endNum") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = cs.primary,
                                            selectedLabelColor = Color.White,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                itemsIndexed(
                    displayedEpisodes,
                    key = { idx, ep -> "ep_${ep.season ?: 1}_${ep.episode ?: idx}_${ep.data}_$idx" },
                ) { idx, ep ->
                    val epProg = state.episodeProgressByUrl[ep.data]
                    val epResumeMs = if (epProg != null && epProg.positionMs > 10_000L &&
                        (epProg.durationMs <= 0L || epProg.positionMs < epProg.durationMs - 15_000L)
                    ) {
                        (epProg.positionMs - 10_000L).coerceAtLeast(0L)
                    } else 0L

                    Surface(
                        color = cs.surfaceContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .then(if (idx == 0) Modifier.qaTag(state, "ep_row_0") else Modifier)
                            .clickable(enabled = !state.linkExtractionBusy) {
                                state.playFromDetails(details, ep, canonicalAllAsc, startPositionMs = epResumeMs)
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (!ep.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = ep.posterUrl,
                                    contentDescription = ep.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.width(120.dp).height(68.dp).clip(RoundedCornerShape(6.dp)),
                                )
                            } else {
                                Box(
                                    modifier = Modifier.width(52.dp).height(52.dp).clip(RoundedCornerShape(8.dp)).background(cs.surfaceVariant),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("${ep.episode ?: "?"}", color = cs.onBackground, fontWeight = FontWeight.Bold)
                                }
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = buildString {
                                        if (ep.episode != null) append("Ep. ${ep.episode} · ")
                                        append(ep.name ?: "Episodio ${ep.episode ?: ""}")
                                    },
                                    color = cs.onBackground,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!ep.description.isNullOrBlank()) {
                                    Text(
                                        ep.description.orEmpty(),
                                        color = cs.onSurfaceVariant,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (epProg != null && epProg.durationMs > 0L) {
                                    val frac = (epProg.positionMs.toFloat() / epProg.durationMs.toFloat()).coerceIn(0f, 1f)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        LinearProgressIndicator(
                                            progress = { frac },
                                            color = cs.primary,
                                            trackColor = Color.White.copy(alpha = 0.2f),
                                            modifier = Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)),
                                        )
                                        Text(
                                            text = "${formatTimeMs(epProg.positionMs)} / ${formatTimeMs(epProg.durationMs)}",
                                            color = cs.primary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = { state.downloadEpisode(details, ep) }) {
                                Icon(CloudStreamIcons.Download, contentDescription = "Descargar", tint = cs.onBackground)
                            }
                            IconButton(
                                enabled = !state.linkExtractionBusy,
                                onClick = { state.playFromDetails(details, ep, canonicalAllAsc, startPositionMs = epResumeMs) },
                            ) {
                                Icon(CloudStreamIcons.Play, contentDescription = "Reproducir", tint = cs.primary)
                            }
                        }
                    }
                }

                // Recommendations
                val recs = resp.recommendations.orEmpty()
                if (recs.isNotEmpty()) {
                    item(key = "recs") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Recomendados",
                                color = cs.onBackground,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 24.dp),
                            )
                            DesktopHorizontalCarousel(
                                contentPadding = PaddingValues(horizontal = 24.dp),
                                horizontalSpacing = 12.dp,
                            ) {
                                itemsIndexed(recs, key = { rIdx, r -> "rec_${rIdx}_${r.url}" }) { _, r ->
                                    PosterCard(item = r, onClick = { state.openDetails(r) })
                                }
                            }
                        }
                    }
                }
            }
                DesktopVerticalScrollbar(
                    listState = listState,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }

        // Back button overlay top-left
        IconButton(
            onClick = { state.navigateBack() },
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(16.dp)
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.65f)),
        ) {
            Icon(CloudStreamIcons.ArrowBack, contentDescription = "Volver", tint = Color.White)
        }
    }
}

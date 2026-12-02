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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.TvType
import com.lagradost.desktop.app.qaTag
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.DesktopHorizontalCarousel
import com.lagradost.desktop.app.ui.components.DesktopVerticalScrollbar
import com.lagradost.desktop.app.ui.components.PosterCard

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(state: DesktopAppState) {
    val cs = LocalCloudStreamColors.current
    var queryInput by remember { mutableStateOf(state.searchQuery) }

    Column(modifier = Modifier.fillMaxSize().background(cs.background).padding(top = 16.dp)) {
        // Top search bar
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = queryInput,
                onValueChange = { queryInput = it },
                placeholder = { Text("Buscar películas, series o anime en todos los proveedores...") },
                leadingIcon = { Icon(CloudStreamIcons.Search, contentDescription = null) },
                trailingIcon = {
                    if (queryInput.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                queryInput = ""
                                state.executeSearch("")
                            },
                            modifier = Modifier.qaTag(state, "search_clear"),
                        ) {
                            Icon(CloudStreamIcons.Close, contentDescription = "Limpiar")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { state.executeSearch(queryInput) }),
                modifier = Modifier.weight(1f).qaTag(state, "search_input"),
            )
            if (state.searchBusy) {
                CircularProgressIndicator(color = cs.primary, modifier = Modifier.size(28.dp))
            }
        }

        // Media type filter chips
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val filters = listOf("ALL" to "Todo", "MOVIE" to "Películas", "SERIES" to "Series", "ANIME" to "Anime")
            filters.forEach { (key, label) ->
                val selected = state.searchTypeFilter == key
                FilterChip(
                    selected = selected,
                    onClick = { state.applySearchTypeFilter(key) },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = cs.primary,
                        selectedLabelColor = Color.White,
                    )
                )
            }
        }

        val preparedGroups = remember(state.searchGroups, state.searchTypeFilter) {
            state.searchGroups.map { group ->
                val filtered = when (state.searchTypeFilter) {
                    "MOVIE" -> group.results.filter { it.type == TvType.Movie || it.type == TvType.AnimeMovie }
                    "SERIES" -> group.results.filter { it.type == TvType.TvSeries || it.type == TvType.AsianDrama || it.type == TvType.Cartoon }
                    "ANIME" -> group.results.filter { it.type == TvType.Anime || it.type == TvType.AnimeMovie || it.type == TvType.OVA }
                    else -> group.results
                }
                group to filtered
            }
        }
        val loadingCount = remember(preparedGroups) { preparedGroups.count { it.first.loading } }
        val matchedGroups = remember(preparedGroups) {
            preparedGroups
                .filter { !it.first.loading && it.second.isNotEmpty() }
                .sortedBy { it.first.completedOrder }
        }
        val errorGroups = remember(preparedGroups) {
            preparedGroups.filter { !it.first.loading && it.first.error != null }.map { it.first }
        }
        val totalItems = remember(matchedGroups) { matchedGroups.sumOf { it.second.size } }
        var showErrors by remember(state.searchQuery) { mutableStateOf(false) }

        if (state.searchGroups.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = buildString {
                        append("$totalItems resultados en ${matchedGroups.size} fuentes")
                        if (loadingCount > 0) append(" • buscando en $loadingCount restantes...")
                    },
                    color = cs.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                if (state.searchBusy || loadingCount > 0) {
                    OutlinedButton(onClick = { state.cancelSearch() }) {
                        Text("Detener", color = cs.onBackground, fontSize = 12.sp)
                    }
                }
            }
        }

        val showRecentSearches = state.searchHistory.isNotEmpty() &&
            ((state.searchGroups.isEmpty() && !state.searchBusy) || queryInput.isBlank())

        if (showRecentSearches) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            CloudStreamIcons.History,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Búsquedas recientes",
                            color = cs.onBackground,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    TextButton(onClick = { state.clearSearchHistory() }) {
                        Text("Limpiar historial", color = cs.ongoing, fontSize = 12.sp)
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.searchHistory.forEach { q ->
                        Surface(
                            color = cs.surfaceContainer,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                            modifier = Modifier.clickable {
                                queryInput = q
                                state.executeSearch(q)
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    CloudStreamIcons.History,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(q, color = cs.onBackground, fontSize = 13.sp)
                                IconButton(
                                    onClick = { state.deleteSearchHistory(q) },
                                    modifier = Modifier.size(20.dp),
                                ) {
                                    Icon(
                                        CloudStreamIcons.Close,
                                        contentDescription = "Quitar '$q'",
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.searchGroups.isEmpty() && !state.searchBusy) {
            if (!showRecentSearches) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Escribí un título y presioná Enter para buscar en tus ${state.registeredProviders.size} proveedores activos.",
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        } else if (state.searchBusy && matchedGroups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = cs.primary)
                    Text("Buscando en $loadingCount proveedores...", color = cs.onSurfaceVariant, fontSize = 14.sp)
                }
            }
        } else if (!state.searchBusy && matchedGroups.isEmpty() && errorGroups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No se encontraron resultados para '${state.searchQuery}'.", color = cs.onSurfaceVariant)
            }
        } else {
            val listState = rememberLazyListState()
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                if (matchedGroups.isEmpty() && !state.searchBusy) {
                    item(key = "no_matches") {
                        Text(
                            "No se encontraron resultados directos para '${state.searchQuery}'.",
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }

                itemsIndexed(matchedGroups, key = { _, it -> "res_${it.first.providerName}" }) { groupIdx, (group, filteredItems) ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = group.providerName,
                                color = cs.onBackground,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text("(${filteredItems.size})", color = cs.onSurfaceVariant, fontSize = 13.sp)
                        }
                        DesktopHorizontalCarousel(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalSpacing = 12.dp,
                        ) {
                            itemsIndexed(filteredItems, key = { itemIdx, it -> "r_${groupIdx}_${itemIdx}_${it.url}" }) { itemIdx, item ->
                                PosterCard(
                                    item = item,
                                    onClick = { state.openDetails(item) },
                                    modifier = if (groupIdx == 0 && itemIdx == 0) Modifier.qaTag(state, "search_card_0") else Modifier,
                                )
                            }
                        }
                    }
                }

                if (errorGroups.isNotEmpty()) {
                    if (state.hideSearchErrors) {
                        item(key = "toggle_errors") {
                            TextButton(
                                onClick = { showErrors = !showErrors },
                                modifier = Modifier.padding(horizontal = 16.dp),
                            ) {
                                Text(
                                    if (showErrors) {
                                        "Ocultar proveedores sin respuesta (${errorGroups.size})"
                                    } else {
                                        "Mostrar ${errorGroups.size} proveedores sin respuesta o que requieren cuenta"
                                    },
                                    color = cs.onSurfaceVariant,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                    if (!state.hideSearchErrors || showErrors) {
                        items(errorGroups, key = { "err_${it.providerName}" }) { group ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(group.providerName, color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(group.error.orEmpty(), color = cs.ongoing, fontSize = 12.sp, maxLines = 1)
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
    }
}

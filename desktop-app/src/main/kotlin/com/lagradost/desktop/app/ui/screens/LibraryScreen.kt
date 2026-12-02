package com.lagradost.desktop.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.DesktopGridVerticalScrollbar

@Composable
fun LibraryScreen(state: DesktopAppState) {
    val cs = LocalCloudStreamColors.current
    var selectedStatus by remember { mutableStateOf("ALL") }
    var filterText by remember { mutableStateOf("") }

    val tabs = listOf(
        "ALL" to "Todo",
        "WATCHING" to "Viendo",
        "PLAN_TO_WATCH" to "Planeado",
        "COMPLETED" to "Completado",
        "ON_HOLD" to "En pausa",
        "DROPPED" to "Abandonado",
    )

    val filtered = remember(state.bookmarks, selectedStatus, filterText) {
        state.bookmarks.filter { bm ->
            (selectedStatus == "ALL" || bm.watchStatus == selectedStatus) &&
                (filterText.isBlank() || bm.title.contains(filterText, ignoreCase = true))
        }
    }

    val gridState = rememberLazyGridState()

    Column(modifier = Modifier.fillMaxSize().background(cs.background).padding(20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Biblioteca", color = cs.onBackground, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            OutlinedButton(
                enabled = !state.checkingLibraryEpisodes,
                onClick = { state.checkLibraryNewEpisodes() },
            ) {
                if (state.checkingLibraryEpisodes) {
                    CircularProgressIndicator(
                        color = cs.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Revisando...", color = cs.onBackground, fontSize = 12.sp)
                } else {
                    Icon(
                        CloudStreamIcons.Notifications,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Revisar nuevos episodios", color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LazyRow(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tabs) { (code, label) ->
                    FilterChip(
                        selected = selectedStatus == code,
                        onClick = { selectedStatus = code },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = cs.primary,
                            selectedLabelColor = Color.White,
                        )
                    )
                }
            }
            OutlinedTextField(
                value = filterText,
                onValueChange = { filterText = it },
                placeholder = { Text("Filtrar...") },
                leadingIcon = { Icon(CloudStreamIcons.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(0.28f),
            )
        }

        Spacer(Modifier.height(14.dp))
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No hay títulos guardados en esta categoría.", color = cs.onSurfaceVariant)
            }
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 152.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(filtered, key = { it.url }) { bm ->
                        val alert = state.newEpisodeAlerts[bm.url]
                        Box(
                            modifier = Modifier
                                .height(226.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(cs.surfaceContainer)
                                .clickable { state.openDetails(bm.providerName, bm.url, bm.title, bm.posterUrl) }
                        ) {
                            if (!bm.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = bm.posterUrl,
                                    contentDescription = bm.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(84.dp)
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
                            )
                            if (alert != null) {
                                Surface(
                                    color = Color(0xFF2E7D32),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                                ) {
                                    Text(
                                        text = "+${alert.newEpisodesCount} nuevo(s) · Ep. ${alert.latestEpisodeNumber}",
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = bm.title,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                textAlign = TextAlign.Center,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                            )
                        }
                    }
                }
                DesktopGridVerticalScrollbar(
                    gridState = gridState,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }
    }
}

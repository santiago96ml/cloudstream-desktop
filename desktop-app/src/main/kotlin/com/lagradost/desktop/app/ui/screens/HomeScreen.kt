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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import com.lagradost.desktop.app.qaTag
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.NavTab
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.ContinueWatchingCard
import com.lagradost.desktop.app.ui.components.PosterCard
import com.lagradost.desktop.app.ui.components.ProviderPickerDialog

@Composable
fun HomeScreen(state: DesktopAppState) {
    val cs = LocalCloudStreamColors.current
    var showPicker by remember { mutableStateOf(false) }

    val home = state.homeResponse
    val allItems = remember(home) { home?.items?.flatMap { it.list } ?: emptyList() }
    val heroCandidates = remember(allItems) { allItems.take(8) }
    val currentHero = heroCandidates.getOrNull(state.heroIndex.coerceIn(0, (heroCandidates.size - 1).coerceAtLeast(0)))

    Box(modifier = Modifier.fillMaxSize().background(cs.background)) {
        if (state.registeredProviders.isEmpty()) {
            // Friendly onboarding when no extensions are installed yet
            Column(
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(CloudStreamIcons.Extension, contentDescription = null, tint = cs.primary, modifier = Modifier.size(56.dp))
                Text("Sin extensiones cargadas", color = cs.onBackground, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Agregá tu repositorio de extensiones (por ejemplo 'strr') o importá tus archivos .cs3 para ver todo tu catálogo.",
                    color = cs.onSurfaceVariant,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { state.navigateToTab(NavTab.Extensions) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                    ) {
                        Icon(CloudStreamIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ir a Extensiones", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = {
                        state.addRepository("strr")
                        state.navigateToTab(NavTab.Extensions)
                    }) {
                        Text("Cargar repo 'strr'", color = cs.primary)
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 90.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Hero Banner matching CloudStream TV / Desktop
                if (currentHero != null) {
                    item(key = "hero") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(390.dp)
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(cs.surfaceContainer)
                        ) {
                            if (!currentHero.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = currentHero.posterUrl,
                                    contentDescription = currentHero.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Box(
                                modifier = Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Black.copy(alpha = 0.15f),
                                            Color.Black.copy(alpha = 0.55f),
                                            cs.background.copy(alpha = 0.96f),
                                        )
                                    )
                                )
                            )
                            Box(
                                modifier = Modifier.fillMaxSize().background(
                                    Brush.horizontalGradient(
                                        listOf(cs.background.copy(alpha = 0.85f), Color.Transparent)
                                    )
                                )
                            )

                            // Top-right provider quick pill + reload inside hero
                            Row(
                                modifier = Modifier.align(Alignment.TopEnd).padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(20.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                                    modifier = Modifier.clickable { showPicker = true },
                                ) {
                                    Text(
                                        text = state.selectedProviderName ?: "Proveedor",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { state.loadHomeForSelectedProvider(state.selectedMainPageIndex.takeIf { it > 0 }) },
                                    modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).size(36.dp),
                                ) {
                                    Icon(CloudStreamIcons.Refresh, contentDescription = "Recargar", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                            }

                            // Hero text & action buttons
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(24.dp)
                                    .fillMaxWidth(0.75f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = currentHero.name,
                                    color = Color.White,
                                    fontSize = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(color = cs.primary, shape = RoundedCornerShape(4.dp)) {
                                        Text(
                                            currentHero.type?.name ?: "Contenido",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                    currentHero.score?.let { sc ->
                                        Text("★ ${"%.1f".format(sc.toDouble(10))}", color = Color(0xFFFFD54F), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    }
                                    Text(currentHero.apiName, color = cs.onSurfaceVariant, fontSize = 13.sp)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = { state.openDetails(currentHero) },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Icon(CloudStreamIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Reproducir", fontWeight = FontWeight.Bold)
                                    }
                                    Button(
                                        onClick = { state.openDetails(currentHero) },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.Black.copy(alpha = 0.72f), contentColor = Color.White),
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Icon(CloudStreamIcons.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Info")
                                    }
                                }
                            }

                            // Hero pager dots
                            if (heroCandidates.size > 1) {
                                Row(
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    heroCandidates.forEachIndexed { idx, _ ->
                                        Box(
                                            modifier = Modifier
                                                .size(if (idx == state.heroIndex) 10.dp else 7.dp)
                                                .clip(CircleShape)
                                                .background(if (idx == state.heroIndex) Color.White else Color.White.copy(alpha = 0.4f))
                                                .clickable { state.heroIndex = idx }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Continue Watching (prominently right below Hero, or at the top if Hero hasn't loaded yet)
                if (state.watchHistory.isNotEmpty()) {
                    item(key = "continue_watching") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Continuar viendo",
                                color = cs.onBackground,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 20.dp),
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(state.watchHistory, key = { _, it -> it.id }) { idx, rec ->
                                    ContinueWatchingCard(
                                        record = rec,
                                        onClick = { state.resumeFromWatchHistory(rec) },
                                        onOpenDetails = {
                                            state.openDetails(rec.providerName, rec.url, rec.title, rec.posterUrl)
                                        },
                                        onRemove = {
                                            state.db.deleteWatchHistory(rec.id)
                                            state.syncStateFromDb()
                                        },
                                        modifier = if (idx == 0) Modifier.qaTag(state, "continue_card_0") else Modifier,
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.homeLoading) {
                    item(key = "loading") {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = cs.primary)
                        }
                    }
                } else if (state.homeError != null) {
                    item(key = "err") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Error al cargar '${state.selectedProviderName}': ${state.homeError}", color = cs.ongoing)
                            Button(
                                onClick = { state.loadHomeForSelectedProvider(state.selectedMainPageIndex.takeIf { it > 0 }) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                            ) { Text("Reintentar", fontWeight = FontWeight.Bold) }
                        }
                    }
                }

                // Section switcher chips when provider defines multiple mainPage categories
                val activeProvider = state.registeredProviders.firstOrNull { it.name == state.selectedProviderName }
                if (activeProvider != null && activeProvider.mainPage.size > 1) {
                    item(key = "home_sections") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(activeProvider.mainPage.take(12), key = { idx, mp -> "sec_${idx}_${mp.name}" }) { idx, mp ->
                                FilterChip(
                                    selected = idx == state.selectedMainPageIndex,
                                    onClick = { state.selectHomeSection(idx) },
                                    label = { Text(mp.name) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = cs.primary,
                                        selectedLabelColor = Color.White,
                                    ),
                                )
                            }
                        }
                    }
                }

                // HomePageLists
                if (home != null) {
                    itemsIndexed(home.items, key = { sIdx, section -> "hsec_${sIdx}_${section.name}" }) { sIdx, section ->
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = section.name,
                                color = cs.onBackground,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 20.dp),
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(section.list, key = { iIdx, item -> "hcard_${sIdx}_${iIdx}_${item.url}" }) { _, item ->
                                    PosterCard(
                                        item = item,
                                        onClick = { state.openDetails(item) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Floating signature Provider Switcher FAB bottom-right
            ExtendedFloatingActionButton(
                onClick = { showPicker = true },
                containerColor = cs.surfaceVariant,
                contentColor = cs.onBackground,
                modifier = Modifier.align(Alignment.BottomEnd).padding(22.dp),
            ) {
                Icon(CloudStreamIcons.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(state.selectedProviderName ?: "Fuentes", fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (showPicker) {
        ProviderPickerDialog(
            providers = state.registeredProviders,
            selectedName = state.selectedProviderName,
            onSelect = { api -> state.selectProvider(api.name) },
            onGoToExtensions = { state.navigateToTab(NavTab.Extensions) },
            onDismiss = { showPicker = false },
        )
    }
}

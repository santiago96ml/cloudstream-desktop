package com.lagradost.desktop.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.desktop.app.catalog.ANILIST_DEMOGRAPHY_OPTIONS
import com.lagradost.desktop.app.catalog.ANILIST_GENRE_OPTIONS
import com.lagradost.desktop.app.catalog.AniListAnimeItem
import com.lagradost.desktop.app.catalog.AniListCatalogFilter
import com.lagradost.desktop.app.catalog.AniListDemographyOption
import com.lagradost.desktop.app.catalog.AniListFormat
import com.lagradost.desktop.app.catalog.AniListGenreOption
import com.lagradost.desktop.app.catalog.AniListSort
import com.lagradost.desktop.app.catalog.AniListStatus
import com.lagradost.desktop.app.catalog.CINEMETA_GENRE_OPTIONS
import com.lagradost.desktop.app.catalog.CinemetaCatalogFilter
import com.lagradost.desktop.app.catalog.CinemetaItem
import com.lagradost.desktop.app.catalog.CinemetaMediaType
import com.lagradost.desktop.app.catalog.CinemetaSort
import com.lagradost.desktop.app.catalog.JK_CATEGORY_OPTIONS
import com.lagradost.desktop.app.catalog.JK_DEMOGRAPHY_OPTIONS
import com.lagradost.desktop.app.catalog.JK_GENRE_OPTIONS
import com.lagradost.desktop.app.catalog.JK_ORDER_OPTIONS
import com.lagradost.desktop.app.catalog.JK_SORT_OPTIONS
import com.lagradost.desktop.app.catalog.JK_STATUS_OPTIONS
import com.lagradost.desktop.app.catalog.JK_TYPE_OPTIONS
import com.lagradost.desktop.app.catalog.JkDirectoryFilter
import com.lagradost.desktop.app.catalog.JkDirectoryItem
import com.lagradost.desktop.app.qaTag
import com.lagradost.desktop.app.state.CatalogCategoryFilter
import com.lagradost.desktop.app.state.CatalogViewMode
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.NavTab
import com.lagradost.desktop.app.state.interleaveCatalogItems
import com.lagradost.desktop.app.state.itemMatchesCategory
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.AnimeSourceResolverDialog
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.ContinueWatchingCard
import com.lagradost.desktop.app.ui.components.DesktopHorizontalCarousel
import com.lagradost.desktop.app.ui.components.DesktopVerticalScrollbar
import com.lagradost.desktop.app.ui.components.DiscoveryPosterCard
import com.lagradost.desktop.app.ui.components.FilterDropdownChip
import com.lagradost.desktop.app.ui.components.PosterCard
import com.lagradost.desktop.app.ui.components.ProviderPickerDialog
import com.lagradost.desktop.app.ui.components.ScrollToTopFab
import com.lagradost.desktop.app.ui.components.ShimmerPosterGrid

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(state: DesktopAppState) {
    val cs = LocalCloudStreamColors.current
    var showPicker by remember { mutableStateOf(false) }

    val providersByName = remember(state.registeredProviders) {
        state.registeredProviders.associateBy { it.name }
    }

    val home = state.homeResponse
    val quickFilter = state.catalogQuickFilter.trim()

    val filteredGeneralSections = remember(
        state.generalSections,
        state.catalogCategoryFilter,
        quickFilter,
        providersByName,
    ) {
        state.generalSections.mapNotNull { sec ->
            val prov = providersByName[sec.providerName]
            val items = sec.items.filter { item ->
                itemMatchesCategory(item, sec.sectionName, prov, state.catalogCategoryFilter) &&
                    (quickFilter.isEmpty() ||
                        item.name.contains(quickFilter, ignoreCase = true) ||
                        item.apiName.contains(quickFilter, ignoreCase = true))
            }
            if (items.isEmpty()) null else sec.copy(items = items)
        }
    }

    val filteredHomeSections = remember(
        home,
        state.selectedProviderName,
        state.catalogCategoryFilter,
        quickFilter,
        providersByName,
    ) {
        val prov = state.selectedProviderName?.let { providersByName[it] }
        home?.items.orEmpty().mapNotNull { sec ->
            val items = sec.list.filter { item ->
                itemMatchesCategory(item, sec.name, prov, state.catalogCategoryFilter) &&
                    (quickFilter.isEmpty() ||
                        item.name.contains(quickFilter, ignoreCase = true) ||
                        item.apiName.contains(quickFilter, ignoreCase = true))
            }
            if (items.isEmpty()) null else sec.copy(list = items)
        }
    }

    val filteredAniListItems = remember(state.aniListItems, quickFilter) {
        if (quickFilter.isEmpty()) state.aniListItems else {
            state.aniListItems.filter {
                it.displayTitle.contains(quickFilter, ignoreCase = true) ||
                    (it.titleEnglish?.contains(quickFilter, ignoreCase = true) == true)
            }
        }
    }

    val filteredJkItems = remember(state.jkItems, quickFilter) {
        if (quickFilter.isEmpty()) state.jkItems else {
            state.jkItems.filter { it.title.contains(quickFilter, ignoreCase = true) }
        }
    }

    val filteredCinemetaItems = remember(state.cinemetaItems, quickFilter) {
        if (quickFilter.isEmpty()) state.cinemetaItems else {
            state.cinemetaItems.filter { it.name.contains(quickFilter, ignoreCase = true) }
        }
    }

    val generalGridItems = remember(filteredGeneralSections) {
        interleaveCatalogItems(filteredGeneralSections)
    }
    val singleGridItems = remember(filteredHomeSections) {
        val seen = HashSet<String>()
        filteredHomeSections.flatMap { it.list }.filter { seen.add("${it.apiName}::${it.url}") }
    }

    val isSingleProviderMode = !state.isGeneralCatalogSelected &&
        !state.isAniListCatalogSelected &&
        !state.isJkDirectorySelected &&
        !state.isCinemetaCatalogSelected

    val heroSourceItems = if (state.isGeneralCatalogSelected) generalGridItems else singleGridItems
    val heroCandidates = remember(heroSourceItems) { heroSourceItems.take(8) }
    val currentHero = heroCandidates.getOrNull(state.heroIndex.coerceIn(0, (heroCandidates.size - 1).coerceAtLeast(0)))

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val showScrollTop by remember { derivedStateOf { listState.firstVisibleItemIndex >= 2 } }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(cs.background)) {
        val gridCols = ((maxWidth - 40.dp) / 162.dp).toInt().coerceIn(2, 10)

        val showOnboarding = state.registeredProviders.isEmpty() &&
            !state.isAniListCatalogSelected &&
            !state.isJkDirectorySelected &&
            !state.isCinemetaCatalogSelected

        if (showOnboarding) {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(CloudStreamIcons.Extension, contentDescription = null, tint = cs.primary, modifier = Modifier.size(56.dp))
                Text("Sin extensiones cargadas", color = cs.onBackground, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Agregá tu repositorio de extensiones (por ejemplo 'strr') o explorá el catálogo de AniList / JKAnime.",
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
                    OutlinedButton(onClick = { state.selectAniListCatalog() }) {
                        Text("Descubrir Anime (AniList)", color = cs.primary)
                    }
                    OutlinedButton(onClick = { state.selectJkDirectoryCatalog() }) {
                        Text("Directorio JKAnime", color = cs.primary)
                    }
                    OutlinedButton(onClick = { state.selectCinemetaCatalog() }) {
                        Text("Cine & Series", color = cs.primary)
                    }
                }
            }
        } else {
            LaunchedEffect(
                listState,
                state.selectedProviderName,
                state.aniListHasNext,
                state.aniListLoading,
                state.aniListLoadingMore,
                state.jkHasNext,
                state.jkLoading,
                state.jkLoadingMore,
                state.cinemetaHasNext,
                state.cinemetaLoading,
                state.cinemetaLoadingMore,
                state.generalHasNext,
                state.generalLoading,
                state.generalLoadingMore,
                state.homeHasNext,
                state.homeLoading,
                state.homeLoadingMore,
            ) {
                snapshotFlow {
                    val info = listState.layoutInfo
                    val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
                    lastVisible to info.totalItemsCount
                }.distinctUntilChanged().collect { (lastVisible, total) ->
                    if (total > 2 && lastVisible >= total - 3) {
                        val canLoadMore = when {
                            state.isAniListCatalogSelected -> state.aniListHasNext && !state.aniListLoading && !state.aniListLoadingMore
                            state.isJkDirectorySelected -> state.jkHasNext && !state.jkLoading && !state.jkLoadingMore
                            state.isCinemetaCatalogSelected -> state.cinemetaHasNext && !state.cinemetaLoading && !state.cinemetaLoadingMore
                            state.isGeneralCatalogSelected -> state.generalHasNext && !state.generalLoading && !state.generalLoadingMore
                            else -> state.homeHasNext && !state.homeLoading && !state.homeLoadingMore
                        }
                        if (canLoadMore) state.loadMoreHomePage()
                    }
                }
            }

            Column(modifier = Modifier.fillMaxSize()) {
                // Sticky Catalog Toolbar: Mode tabs + Quick filter + View toggle + Mode-specific filters
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.background)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = state.isGeneralCatalogSelected,
                            onClick = { state.selectGeneralCatalog() },
                            leadingIcon = {
                                Icon(CloudStreamIcons.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("General", fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                                selectedLeadingIconColor = Color.White,
                            ),
                        )

                        FilterChip(
                            selected = state.isAniListCatalogSelected,
                            onClick = { state.selectAniListCatalog() },
                            leadingIcon = {
                                Icon(CloudStreamIcons.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Descubrir Anime", fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                                selectedLeadingIconColor = Color.White,
                            ),
                        )

                        FilterChip(
                            selected = state.isJkDirectorySelected,
                            onClick = { state.selectJkDirectoryCatalog() },
                            leadingIcon = {
                                Icon(CloudStreamIcons.FilterList, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Directorio JKAnime", fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                                selectedLeadingIconColor = Color.White,
                            ),
                        )

                        FilterChip(
                            selected = state.isCinemetaCatalogSelected,
                            onClick = { state.selectCinemetaCatalog() },
                            leadingIcon = {
                                Icon(CloudStreamIcons.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Cine & Series", fontWeight = FontWeight.SemiBold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                                selectedLeadingIconColor = Color.White,
                            ),
                        )

                        Surface(
                            color = if (isSingleProviderMode) cs.primary.copy(alpha = 0.22f) else cs.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isSingleProviderMode) cs.primary else Color.White.copy(alpha = 0.14f),
                            ),
                            modifier = Modifier.clickable { showPicker = true },
                        ) {
                            Text(
                                text = if (isSingleProviderMode) {
                                    "${state.selectedProviderName ?: "Emisor"} ▾"
                                } else {
                                    "Emisor ▾"
                                },
                                color = cs.onBackground,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }

                        OutlinedTextField(
                            value = state.catalogQuickFilter,
                            onValueChange = { state.catalogQuickFilter = it },
                            placeholder = {
                                Text(
                                    when {
                                        state.isAniListCatalogSelected -> "Filtrar o buscar en AniList (Enter)..."
                                        state.isCinemetaCatalogSelected -> "Filtrar o buscar en Cine/Series (Enter)..."
                                        else -> "Filtrar títulos..."
                                    },
                                    fontSize = 13.sp,
                                )
                            },
                            leadingIcon = { Icon(CloudStreamIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (state.catalogQuickFilter.isNotEmpty()) {
                                    IconButton(onClick = {
                                        state.catalogQuickFilter = ""
                                        if (state.isAniListCatalogSelected && state.aniListFilter.search.isNotEmpty()) {
                                            state.updateAniListFilter(state.aniListFilter.copy(search = ""))
                                        } else if (state.isCinemetaCatalogSelected && state.cinemetaFilter.search.isNotEmpty()) {
                                            state.updateCinemetaFilter(state.cinemetaFilter.copy(search = ""))
                                        }
                                    }) {
                                        Icon(CloudStreamIcons.Close, contentDescription = "Limpiar filtro", modifier = Modifier.size(16.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                if (state.isAniListCatalogSelected) {
                                    state.updateAniListFilter(state.aniListFilter.copy(search = state.catalogQuickFilter.trim()))
                                } else if (state.isCinemetaCatalogSelected) {
                                    state.updateCinemetaFilter(state.cinemetaFilter.copy(search = state.catalogQuickFilter.trim()))
                                }
                            }),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        )

                        if (state.isGeneralCatalogSelected || isSingleProviderMode) {
                            FilterChip(
                                selected = state.catalogViewMode == CatalogViewMode.GRID,
                                onClick = { state.updateCatalogViewMode(CatalogViewMode.GRID) },
                                leadingIcon = {
                                    Icon(CloudStreamIcons.GridView, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Grilla") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = cs.primary,
                                    selectedLabelColor = Color.White,
                                    selectedLeadingIconColor = Color.White,
                                ),
                            )
                            FilterChip(
                                selected = state.catalogViewMode == CatalogViewMode.CAROUSEL,
                                onClick = { state.updateCatalogViewMode(CatalogViewMode.CAROUSEL) },
                                leadingIcon = {
                                    Icon(CloudStreamIcons.ViewCarousel, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Carrusel") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = cs.primary,
                                    selectedLabelColor = Color.White,
                                    selectedLeadingIconColor = Color.White,
                                ),
                            )
                        }

                        IconButton(
                            onClick = { state.loadHomeForSelectedProvider(state.selectedMainPageIndex.takeIf { it > 0 }) },
                            modifier = Modifier.clip(CircleShape).background(cs.surfaceVariant).size(38.dp),
                        ) {
                            Icon(CloudStreamIcons.Refresh, contentDescription = "Recargar catálogo", tint = cs.onBackground, modifier = Modifier.size(18.dp))
                        }
                    }

                        when {
                            state.isAniListCatalogSelected -> {
                                val f = state.aniListFilter
                                val genreOptions = remember {
                                    listOf<Pair<AniListGenreOption?, String>>(null to "Sin género") +
                                        ANILIST_GENRE_OPTIONS.map { it to it.label }
                                }
                                val demoOptions = remember {
                                    listOf<Pair<AniListDemographyOption?, String>>(null to "Sin demografía") +
                                        ANILIST_DEMOGRAPHY_OPTIONS.map { it to it.label }
                                }
                                val typeOptions = remember {
                                    listOf<Pair<AniListFormat?, String>>(null to "Sin tipo") +
                                        AniListFormat.entries.map { it to it.label }
                                }
                                val statusOptions = remember {
                                    listOf<Pair<AniListStatus?, String>>(null to "Ninguno") +
                                        AniListStatus.entries.map { it to it.label }
                                }
                                val sortOptions = remember { AniListSort.entries.map { it to it.label } }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterDropdownChip(
                                        label = "Ordenar",
                                        selectedText = f.sort.label,
                                        isActive = f.sort != AniListSort.POPULARITY_DESC,
                                        options = sortOptions,
                                        onSelect = { state.updateAniListFilter(f.copy(sort = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Género",
                                        selectedText = f.genre?.label ?: "Sin género",
                                        isActive = f.genre != null,
                                        options = genreOptions,
                                        onSelect = { state.updateAniListFilter(f.copy(genre = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Demografía",
                                        selectedText = f.demography?.label ?: "Sin demografía",
                                        isActive = f.demography != null,
                                        options = demoOptions,
                                        onSelect = { state.updateAniListFilter(f.copy(demography = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Tipo",
                                        selectedText = f.format?.label ?: "Sin tipo",
                                        isActive = f.format != null,
                                        options = typeOptions,
                                        onSelect = { state.updateAniListFilter(f.copy(format = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Estado",
                                        selectedText = f.status?.label ?: "Ninguno",
                                        isActive = f.status != null,
                                        options = statusOptions,
                                        onSelect = { state.updateAniListFilter(f.copy(status = it)) },
                                    )

                                    Button(
                                        onClick = { state.pickRandomAniListAnime() },
                                        enabled = !state.aniListLoading,
                                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = Color.White),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Icon(CloudStreamIcons.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Aleatorio", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }

                                    if (f != AniListCatalogFilter()) {
                                        OutlinedButton(
                                            onClick = {
                                                state.catalogQuickFilter = ""
                                                state.updateAniListFilter(AniListCatalogFilter())
                                            },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text("Limpiar", color = cs.onBackground, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }

                            state.isJkDirectorySelected -> {
                                val f = state.jkFilter
                                val sortOptions = remember { JK_SORT_OPTIONS.map { it.value to it.label } }
                                val genreOptions = remember { JK_GENRE_OPTIONS.map { it.value to it.label } }
                                val demoOptions = remember { JK_DEMOGRAPHY_OPTIONS.map { it.value to it.label } }
                                val catOptions = remember { JK_CATEGORY_OPTIONS.map { it.value to it.label } }
                                val typeOptions = remember { JK_TYPE_OPTIONS.map { it.value to it.label } }
                                val statusOptions = remember { JK_STATUS_OPTIONS.map { it.value to it.label } }
                                val orderOptions = remember { JK_ORDER_OPTIONS.map { it.value to it.label } }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterDropdownChip(
                                        label = "Ordenar",
                                        selectedText = JK_SORT_OPTIONS.firstOrNull { it.value == f.sort }?.label ?: "Por popularidad",
                                        isActive = f.sort != "popularidad",
                                        options = sortOptions,
                                        onSelect = { state.updateJkFilter(f.copy(sort = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Género",
                                        selectedText = JK_GENRE_OPTIONS.firstOrNull { it.value == f.genre }?.label ?: "Sin género",
                                        isActive = f.genre.isNotEmpty(),
                                        options = genreOptions,
                                        onSelect = { state.updateJkFilter(f.copy(genre = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Demografía",
                                        selectedText = JK_DEMOGRAPHY_OPTIONS.firstOrNull { it.value == f.demography }?.label ?: "Sin demografía",
                                        isActive = f.demography.isNotEmpty(),
                                        options = demoOptions,
                                        onSelect = { state.updateJkFilter(f.copy(demography = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Categoría",
                                        selectedText = JK_CATEGORY_OPTIONS.firstOrNull { it.value == f.category }?.label ?: "Sin categoría",
                                        isActive = f.category.isNotEmpty(),
                                        options = catOptions,
                                        onSelect = { state.updateJkFilter(f.copy(category = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Tipo",
                                        selectedText = JK_TYPE_OPTIONS.firstOrNull { it.value == f.type }?.label ?: "Sin tipo",
                                        isActive = f.type.isNotEmpty(),
                                        options = typeOptions,
                                        onSelect = { state.updateJkFilter(f.copy(type = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Estado",
                                        selectedText = JK_STATUS_OPTIONS.firstOrNull { it.value == f.status }?.label ?: "Ninguno",
                                        isActive = f.status.isNotEmpty(),
                                        options = statusOptions,
                                        onSelect = { state.updateJkFilter(f.copy(status = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Orden",
                                        selectedText = JK_ORDER_OPTIONS.firstOrNull { it.value == f.order }?.label ?: "Descendente",
                                        isActive = f.order.isNotEmpty(),
                                        options = orderOptions,
                                        onSelect = { state.updateJkFilter(f.copy(order = it)) },
                                    )

                                    FilterChip(
                                        selected = f.category == "latino",
                                        onClick = {
                                            val nextCat = if (f.category == "latino") "" else "latino"
                                            state.updateJkFilter(f.copy(category = nextCat))
                                        },
                                        label = { Text("Solo Latino", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = cs.dubBg,
                                            selectedLabelColor = cs.dubText,
                                        ),
                                    )

                                    Button(
                                        onClick = { state.pickRandomJkAnime() },
                                        enabled = !state.jkLoading,
                                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = Color.White),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Icon(CloudStreamIcons.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Aleatorio", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }

                                    if (f != JkDirectoryFilter()) {
                                        OutlinedButton(
                                            onClick = {
                                                state.catalogQuickFilter = ""
                                                state.updateJkFilter(JkDirectoryFilter())
                                            },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text("Limpiar", color = cs.onBackground, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }

                            state.isCinemetaCatalogSelected -> {
                                val f = state.cinemetaFilter
                                val typeOptions = remember { CinemetaMediaType.entries.map { it to it.label } }
                                val sortOptions = remember { CinemetaSort.entries.map { it to it.label } }
                                val genreOptions = remember {
                                    listOf("" to "Todos") + CINEMETA_GENRE_OPTIONS.map { it.value to it.label }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterDropdownChip(
                                        label = "Tipo",
                                        selectedText = f.mediaType.label,
                                        isActive = f.mediaType != CinemetaMediaType.MOVIE,
                                        options = typeOptions,
                                        onSelect = { state.updateCinemetaFilter(f.copy(mediaType = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Ordenar",
                                        selectedText = f.sort.label,
                                        isActive = f.sort != CinemetaSort.TOP,
                                        options = sortOptions,
                                        onSelect = { state.updateCinemetaFilter(f.copy(sort = it)) },
                                    )
                                    FilterDropdownChip(
                                        label = "Género",
                                        selectedText = CINEMETA_GENRE_OPTIONS.firstOrNull { it.value == f.genre }?.label ?: "Todos",
                                        isActive = f.genre.isNotEmpty(),
                                        options = genreOptions,
                                        onSelect = { state.updateCinemetaFilter(f.copy(genre = it)) },
                                    )
                                    Button(
                                        onClick = { state.pickRandomCinemetaItem() },
                                        enabled = !state.cinemetaLoading,
                                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = Color.White),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Icon(CloudStreamIcons.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Aleatorio", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                    if (f != CinemetaCatalogFilter() || state.catalogQuickFilter.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = {
                                                state.catalogQuickFilter = ""
                                                state.updateCinemetaFilter(CinemetaCatalogFilter())
                                            },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            shape = RoundedCornerShape(8.dp),
                                        ) {
                                            Text("Limpiar", color = cs.onBackground, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }

                            else -> {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    CatalogCategoryFilter.entries.forEach { cat ->
                                        FilterChip(
                                            selected = state.catalogCategoryFilter == cat,
                                            onClick = { state.updateCatalogCategoryFilter(cat) },
                                            label = { Text(cat.label) },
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
                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 14.dp, bottom = 96.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {

                // Hero Banner in Carousel mode when browsing General or Single Provider
                if ((state.isGeneralCatalogSelected || isSingleProviderMode) &&
                    state.catalogViewMode == CatalogViewMode.CAROUSEL &&
                    quickFilter.isEmpty() &&
                    currentHero != null
                ) {
                    item(key = "hero") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(320.dp)
                                .padding(horizontal = 20.dp)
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
                                    fontSize = 28.sp,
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

                // Continue Watching with desktop horizontal navigation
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
                            DesktopHorizontalCarousel(
                                contentPadding = PaddingValues(horizontal = 20.dp),
                                horizontalSpacing = 12.dp,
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

                when {
                    // MODE 1: Descubrir Anime (AniList GraphQL)
                    state.isAniListCatalogSelected -> {
                        item(key = "anilist_status") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = buildString {
                                        append("${filteredAniListItems.size} mostrados")
                                        if (state.aniListTotal > 0) append(" de ${state.aniListTotal} totales")
                                        append(" · Página ${state.aniListPage} (click para elegir emisor DUB / SUB)")
                                    },
                                    color = cs.onSurfaceVariant,
                                    fontSize = 13.sp,
                                )
                            }
                        }

                        if (state.aniListLoading) {
                            item(key = "anilist_loading") {
                                ShimmerPosterGrid(cols = gridCols, rows = 2)
                            }
                        } else if (state.aniListError != null && filteredAniListItems.isEmpty()) {
                            item(key = "anilist_err") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Error cargando AniList: ${state.aniListError}", color = cs.ongoing)
                                    Button(
                                        onClick = { state.loadAniListCatalog(appendNextPage = false) },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                    ) { Text("Reintentar", fontWeight = FontWeight.Bold) }
                                }
                            }
                        } else if (filteredAniListItems.isEmpty()) {
                            item(key = "anilist_empty") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("No se encontraron animes con esos filtros en AniList.", color = cs.onSurfaceVariant)
                                    OutlinedButton(onClick = {
                                        state.catalogQuickFilter = ""
                                        state.updateAniListFilter(AniListCatalogFilter())
                                    }) { Text("Limpiar filtros", color = cs.primary) }
                                }
                            }
                        } else {
                            val rows = filteredAniListItems.chunked(gridCols)
                            itemsIndexed(rows, key = { rIdx, row -> "algrid_${rIdx}_${row.firstOrNull()?.id ?: 0}" }) { _, rowItems ->
                                AniListGridRow(
                                    rowItems = rowItems,
                                    gridCols = gridCols,
                                    onOpenItem = { item ->
                                        state.openSourceResolver(
                                            title = item.displayTitle,
                                            altTitle = item.titleEnglish?.takeIf { !it.equals(item.displayTitle, ignoreCase = true) },
                                            coverUrl = item.coverUrl,
                                            subtitle = listOfNotNull(
                                                item.formatBadgeLabel,
                                                item.statusBadgeLabel.takeIf { it.isNotBlank() },
                                                item.scoreOutOf10?.let { "★ %.1f".format(it) },
                                            ).joinToString(" · "),
                                            synopsis = item.cleanDescription,
                                        )
                                    },
                                )
                            }

                            if (state.aniListHasNext || state.aniListLoadingMore) {
                                item(key = "anilist_more") {
                                    LoadMoreFooter(
                                        loadingMore = state.aniListLoadingMore,
                                        nextPage = state.aniListPage + 1,
                                        label = "Cargar más animes (Página ${state.aniListPage + 1})",
                                        onClick = { state.loadMoreHomePage() },
                                    )
                                }
                            }
                        }
                    }

                    // MODE 2: Directorio Nativo JKAnime
                    state.isJkDirectorySelected -> {
                        item(key = "jk_status") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = buildString {
                                        append("${filteredJkItems.size} mostrados")
                                        if (state.jkTotal > 0) append(" de ${state.jkTotal} en JKAnime")
                                        append(" · Página ${state.jkPage}/${state.jkLastPage.coerceAtLeast(1)}")
                                    },
                                    color = cs.onSurfaceVariant,
                                    fontSize = 13.sp,
                                )
                            }
                        }

                        if (state.jkLoading) {
                            item(key = "jk_loading") {
                                ShimmerPosterGrid(cols = gridCols, rows = 2)
                            }
                        } else if (state.jkError != null && filteredJkItems.isEmpty()) {
                            item(key = "jk_err") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Error cargando directorio de JKAnime: ${state.jkError}", color = cs.ongoing)
                                    Button(
                                        onClick = { state.loadJkDirectory(appendNextPage = false) },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                    ) { Text("Reintentar", fontWeight = FontWeight.Bold) }
                                }
                            }
                        } else if (filteredJkItems.isEmpty()) {
                            item(key = "jk_empty") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("No se encontraron títulos en JKAnime con esa combinación de filtros.", color = cs.onSurfaceVariant)
                                    OutlinedButton(onClick = {
                                        state.catalogQuickFilter = ""
                                        state.updateJkFilter(JkDirectoryFilter())
                                    }) { Text("Limpiar filtros", color = cs.primary) }
                                }
                            }
                        } else {
                            val rows = filteredJkItems.chunked(gridCols)
                            val isLatinoFiltered = state.jkFilter.category == "latino" || state.jkFilter.genre == "latino"
                            itemsIndexed(rows, key = { rIdx, row -> "jkgrid_${rIdx}_${row.firstOrNull()?.url ?: ""}" }) { _, rowItems ->
                                JkDirectoryGridRow(
                                    rowItems = rowItems,
                                    gridCols = gridCols,
                                    isLatinoFiltered = isLatinoFiltered,
                                    onOpenItem = { item -> state.openJkDirectoryItem(item) },
                                    onFindOtherSources = { item ->
                                        state.openSourceResolver(
                                            title = item.title,
                                            altTitle = null,
                                            coverUrl = item.image,
                                            subtitle = listOfNotNull(item.tipo, item.estado).joinToString(" · "),
                                            synopsis = item.synopsis,
                                        )
                                    },
                                )
                            }

                            if (state.jkHasNext || state.jkLoadingMore) {
                                item(key = "jk_more") {
                                    LoadMoreFooter(
                                        loadingMore = state.jkLoadingMore,
                                        nextPage = state.jkPage + 1,
                                        label = "Cargar más de JKAnime (Página ${state.jkPage + 1})",
                                        onClick = { state.loadMoreHomePage() },
                                    )
                                }
                            }
                        }
                    }

                    // MODE 2B: Cine & Series (Cinemeta API)
                    state.isCinemetaCatalogSelected -> {
                        item(key = "cinemeta_status") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${filteredCinemetaItems.size} títulos en Cinemeta (${state.cinemetaFilter.mediaType.label}) · click para elegir fuente",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 13.sp,
                                )
                            }
                        }

                        if (state.cinemetaLoading) {
                            item(key = "cinemeta_loading") {
                                ShimmerPosterGrid(cols = gridCols, rows = 2)
                            }
                        } else if (state.cinemetaError != null && filteredCinemetaItems.isEmpty()) {
                            item(key = "cinemeta_err") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("Error cargando Cinemeta: ${state.cinemetaError}", color = cs.ongoing)
                                    Button(
                                        onClick = { state.loadCinemetaCatalog(appendNextPage = false) },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                    ) { Text("Reintentar", fontWeight = FontWeight.Bold) }
                                }
                            }
                        } else if (filteredCinemetaItems.isEmpty()) {
                            item(key = "cinemeta_empty") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text("No se encontraron películas ni series con esos filtros.", color = cs.onSurfaceVariant)
                                    OutlinedButton(onClick = {
                                        state.catalogQuickFilter = ""
                                        state.updateCinemetaFilter(CinemetaCatalogFilter())
                                    }) { Text("Limpiar filtros", color = cs.primary) }
                                }
                            }
                        } else {
                            val rows = filteredCinemetaItems.chunked(gridCols)
                            itemsIndexed(rows, key = { rIdx, row -> "cmgrid_${rIdx}_${row.firstOrNull()?.id ?: ""}" }) { _, rowItems ->
                                CinemetaGridRow(
                                    rowItems = rowItems,
                                    gridCols = gridCols,
                                    onOpenItem = { item -> state.openCinemetaItem(item) },
                                )
                            }

                            if (state.cinemetaHasNext || state.cinemetaLoadingMore) {
                                item(key = "cinemeta_more") {
                                    LoadMoreFooter(
                                        loadingMore = state.cinemetaLoadingMore,
                                        nextPage = (state.cinemetaSkip / 50) + 1,
                                        label = "Cargar más de Cinemeta",
                                        onClick = { state.loadMoreHomePage() },
                                    )
                                }
                            }
                        }
                    }

                    // MODE 3: General Unified Catalog
                    state.isGeneralCatalogSelected -> {
                        item(key = "general_status") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (state.generalLoading) {
                                        CircularProgressIndicator(color = cs.primary, strokeWidth = 2.5.dp, modifier = Modifier.size(16.dp))
                                        Text(
                                            "Cargando emisores (${state.generalCompletedCount}/${state.generalTotalCount})...",
                                            color = cs.onSurfaceVariant,
                                            fontSize = 13.sp,
                                        )
                                    } else {
                                        val totalItems = if (state.catalogViewMode == CatalogViewMode.GRID) {
                                            generalGridItems.size
                                        } else {
                                            filteredGeneralSections.sumOf { it.items.size }
                                        }
                                        val providerCount = filteredGeneralSections.map { it.providerName }.distinct().size
                                        Text(
                                            "$totalItems títulos en $providerCount emisores · Página ${state.generalPageNumber}",
                                            color = cs.onSurfaceVariant,
                                            fontSize = 13.sp,
                                        )
                                    }
                                }
                                if (state.generalLoading || state.generalLoadingMore) {
                                    OutlinedButton(onClick = { state.cancelGeneralCatalogLoad() }) {
                                        Text("Detener", color = cs.onBackground, fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        if (state.generalLoading && filteredGeneralSections.isEmpty()) {
                            item(key = "general_loading_center") {
                                ShimmerPosterGrid(cols = gridCols, rows = 2)
                            }
                        } else if (!state.generalLoading && filteredGeneralSections.isEmpty()) {
                            item(key = "general_empty") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        "No hay títulos que coincidan con los filtros actuales.",
                                        color = cs.onSurfaceVariant,
                                        fontSize = 14.sp,
                                    )
                                    OutlinedButton(onClick = {
                                        state.catalogQuickFilter = ""
                                        state.updateCatalogCategoryFilter(CatalogCategoryFilter.ALL)
                                    }) {
                                        Text("Limpiar filtros", color = cs.primary)
                                    }
                                }
                            }
                        } else if (state.catalogViewMode == CatalogViewMode.GRID) {
                            val rows = generalGridItems.chunked(gridCols)
                            itemsIndexed(rows, key = { rIdx, row -> "ggrid_${rIdx}_${row.firstOrNull()?.url ?: ""}" }) { _, rowItems ->
                                CatalogGridRow(
                                    rowItems = rowItems,
                                    gridCols = gridCols,
                                    showProviderBadge = true,
                                    onOpenItem = { state.openDetails(it) },
                                )
                            }
                        } else {
                            itemsIndexed(
                                filteredGeneralSections,
                                key = { sIdx, sec -> "gsec_${sIdx}_${sec.providerName}_${sec.sectionName}" },
                            ) { _, section ->
                                CatalogCarouselSection(
                                    title = "${section.providerName} · ${section.sectionName} (${section.items.size})",
                                    items = section.items,
                                    onSwitchToGrid = { state.updateCatalogViewMode(CatalogViewMode.GRID) },
                                    onOpenItem = { state.openDetails(it) },
                                )
                            }
                        }

                        if (!state.generalLoading && (state.generalHasNext || state.generalLoadingMore)) {
                            item(key = "general_load_more") {
                                LoadMoreFooter(
                                    loadingMore = state.generalLoadingMore,
                                    nextPage = state.generalPageNumber + 1,
                                    label = "Cargar más títulos (Página ${state.generalPageNumber + 1})",
                                    onClick = { state.loadMoreHomePage() },
                                )
                            }
                        }
                    }

                    // MODE 4: Single Provider
                    else -> {
                        if (state.homeLoading) {
                            item(key = "loading") {
                                ShimmerPosterGrid(cols = gridCols, rows = 2)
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

                        val activeProvider = state.registeredProviders.firstOrNull { it.name == state.selectedProviderName }
                        if (activeProvider != null && activeProvider.mainPage.size > 1) {
                            item(key = "home_sections") {
                                DesktopHorizontalCarousel(
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalSpacing = 8.dp,
                                    showArrows = true,
                                    showScrollbar = false,
                                    scrollStepPx = 360f,
                                ) {
                                    itemsIndexed(activeProvider.mainPage.take(16), key = { idx, mp -> "sec_${idx}_${mp.name}" }) { idx, mp ->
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

                        if (!state.homeLoading && home != null) {
                            if (filteredHomeSections.isEmpty()) {
                                item(key = "single_empty") {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(36.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            "No hay títulos en '${state.selectedProviderName}' que coincidan con estos filtros.",
                                            color = cs.onSurfaceVariant,
                                            fontSize = 14.sp,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            OutlinedButton(onClick = {
                                                state.catalogQuickFilter = ""
                                                state.updateCatalogCategoryFilter(CatalogCategoryFilter.ALL)
                                            }) {
                                                Text("Limpiar filtros", color = cs.primary)
                                            }
                                            Button(
                                                onClick = { state.selectGeneralCatalog() },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                            ) {
                                                Text("Ver General (Todos)", fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            } else if (state.catalogViewMode == CatalogViewMode.GRID) {
                                val rows = singleGridItems.chunked(gridCols)
                                itemsIndexed(rows, key = { rIdx, row -> "sgrid_${rIdx}_${row.firstOrNull()?.url ?: ""}" }) { _, rowItems ->
                                    CatalogGridRow(
                                        rowItems = rowItems,
                                        gridCols = gridCols,
                                        showProviderBadge = false,
                                        onOpenItem = { state.openDetails(it) },
                                    )
                                }
                            } else {
                                itemsIndexed(
                                    filteredHomeSections,
                                    key = { sIdx, section -> "hsec_${sIdx}_${section.name}" },
                                ) { _, section ->
                                    CatalogCarouselSection(
                                        title = "${section.name} (${section.list.size})",
                                        items = section.list,
                                        onSwitchToGrid = { state.updateCatalogViewMode(CatalogViewMode.GRID) },
                                        onOpenItem = { state.openDetails(it) },
                                    )
                                }
                            }

                            if (state.homeHasNext || state.homeLoadingMore) {
                                item(key = "single_load_more") {
                                    LoadMoreFooter(
                                        loadingMore = state.homeLoadingMore,
                                        nextPage = state.homePageNumber + 1,
                                        label = "Cargar más (Página ${state.homePageNumber + 1})",
                                        onClick = { state.loadMoreHomePage() },
                                    )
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

            // Floating Scroll-to-Top + Provider Switcher FAB bottom-right
            Column(
                modifier = Modifier.align(Alignment.BottomEnd).padding(22.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ScrollToTopFab(
                    visible = showScrollTop,
                    onClick = { coroutineScope.launch { listState.animateScrollToItem(0) } },
                )
                ExtendedFloatingActionButton(
                    onClick = { showPicker = true },
                    containerColor = cs.surfaceVariant,
                    contentColor = cs.onBackground,
                ) {
                    Icon(
                        when {
                            state.isAniListCatalogSelected -> CloudStreamIcons.Explore
                            state.isJkDirectorySelected -> CloudStreamIcons.FilterList
                            state.isCinemetaCatalogSelected -> CloudStreamIcons.Movie
                            state.isGeneralCatalogSelected -> CloudStreamIcons.Public
                            else -> CloudStreamIcons.Tune
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            state.isAniListCatalogSelected -> "Descubrir Anime"
                            state.isJkDirectorySelected -> "Directorio JKAnime"
                            state.isCinemetaCatalogSelected -> "Cine & Series"
                            state.isGeneralCatalogSelected -> "General (Todos)"
                            else -> state.selectedProviderName ?: "Fuentes"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    state.activeSourceResolver?.let { session ->
        AnimeSourceResolverDialog(
            session = session,
            state = state,
            onDismiss = { state.closeSourceResolver() },
        )
    }

    if (showPicker) {
        ProviderPickerDialog(
            providers = state.registeredProviders,
            selectedName = state.selectedProviderName,
            onSelect = { api -> state.selectProvider(api.name) },
            onGoToExtensions = { state.navigateToTab(NavTab.Extensions) },
            onDismiss = { showPicker = false },
            isGeneralSelected = state.isGeneralCatalogSelected,
            onSelectGeneral = { state.selectGeneralCatalog() },
            isAniListSelected = state.isAniListCatalogSelected,
            onSelectAniList = { state.selectAniListCatalog() },
            isJkDirectorySelected = state.isJkDirectorySelected,
            onSelectJkDirectory = { state.selectJkDirectoryCatalog() },
            isCinemetaSelected = state.isCinemetaCatalogSelected,
            onSelectCinemeta = { state.selectCinemetaCatalog() },
        )
    }
}

@Composable
private fun CinemetaGridRow(
    rowItems: List<CinemetaItem>,
    gridCols: Int,
    onOpenItem: (CinemetaItem) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        rowItems.forEach { item ->
            DiscoveryPosterCard(
                title = item.name,
                posterUrl = item.posterUrl,
                typeLabel = item.typeBadgeLabel,
                statusLabel = item.releaseInfo,
                scoreOutOf10 = item.scoreOutOf10,
                onClick = { onOpenItem(item) },
                modifier = Modifier.weight(1f),
            )
        }
        repeat((gridCols - rowItems.size).coerceAtLeast(0)) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun AniListGridRow(
    rowItems: List<AniListAnimeItem>,
    gridCols: Int,
    onOpenItem: (AniListAnimeItem) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        rowItems.forEach { item ->
            DiscoveryPosterCard(
                title = item.displayTitle,
                posterUrl = item.coverUrl,
                typeLabel = item.formatBadgeLabel,
                statusLabel = item.statusBadgeLabel,
                scoreOutOf10 = item.scoreOutOf10,
                onClick = { onOpenItem(item) },
                modifier = Modifier.weight(1f),
            )
        }
        repeat((gridCols - rowItems.size).coerceAtLeast(0)) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun JkDirectoryGridRow(
    rowItems: List<JkDirectoryItem>,
    gridCols: Int,
    isLatinoFiltered: Boolean,
    onOpenItem: (JkDirectoryItem) -> Unit,
    onFindOtherSources: (JkDirectoryItem) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        rowItems.forEach { item ->
            DiscoveryPosterCard(
                title = item.title,
                posterUrl = item.image,
                typeLabel = item.tipo ?: item.type,
                statusLabel = item.estado ?: item.status,
                extraBadge = if (isLatinoFiltered) "LAT" else null,
                onClick = { onOpenItem(item) },
                onFindOtherSources = { onFindOtherSources(item) },
                modifier = Modifier.weight(1f),
            )
        }
        repeat((gridCols - rowItems.size).coerceAtLeast(0)) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun CatalogGridRow(
    rowItems: List<SearchResponse>,
    gridCols: Int,
    showProviderBadge: Boolean,
    onOpenItem: (SearchResponse) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        rowItems.forEach { item ->
            PosterCard(
                item = item,
                onClick = { onOpenItem(item) },
                widthDp = null,
                heightDp = 236,
                showProviderBadge = showProviderBadge,
                modifier = Modifier.weight(1f),
            )
        }
        repeat((gridCols - rowItems.size).coerceAtLeast(0)) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun CatalogCarouselSection(
    title: String,
    items: List<SearchResponse>,
    onSwitchToGrid: () -> Unit,
    onOpenItem: (SearchResponse) -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = cs.onBackground,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = onSwitchToGrid) {
                Text("Ver en grilla", color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        DesktopHorizontalCarousel(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalSpacing = 12.dp,
        ) {
            itemsIndexed(items, key = { iIdx, item -> "ccard_${iIdx}_${item.apiName}_${item.url}" }) { _, item ->
                PosterCard(
                    item = item,
                    onClick = { onOpenItem(item) },
                )
            }
        }
    }
}

@Composable
private fun LoadMoreFooter(
    loadingMore: Boolean,
    nextPage: Int,
    label: String,
    onClick: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loadingMore) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = cs.primary, strokeWidth = 2.5.dp, modifier = Modifier.size(20.dp))
                Text("Cargando página $nextPage...", color = cs.onSurfaceVariant, fontSize = 13.sp)
            }
        } else {
            OutlinedButton(onClick = onClick) {
                Text(label, color = cs.primary, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

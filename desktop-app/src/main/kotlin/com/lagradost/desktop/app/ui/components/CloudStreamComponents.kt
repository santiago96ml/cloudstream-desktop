package com.lagradost.desktop.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SearchQuality
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.desktop.app.qaTag
import com.lagradost.desktop.app.state.CatalogAudioFilter
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.LinkLoaderSession
import com.lagradost.desktop.app.state.SourceResolverSession
import com.lagradost.desktop.app.state.itemMatchesAudioFilter
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.runtime.RuntimeLogBuffer
import com.lagradost.desktop.storage.WatchHistoryRecord
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/**
 * Desktop-friendly horizontal carousel supporting left-click drag, Shift+mouse-wheel / horizontal
 * scroll wheel, clickable left/right arrow buttons, and an interactive scrollbar.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopHorizontalCarousel(
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
    horizontalSpacing: Dp = 12.dp,
    showArrows: Boolean = true,
    showScrollbar: Boolean = true,
    scrollStepPx: Float = 540f,
    content: LazyListScope.() -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    val scope = rememberCoroutineScope()
    val canScrollBack by remember(listState) { derivedStateOf { listState.canScrollBackward } }
    val canScrollForward by remember(listState) { derivedStateOf { listState.canScrollForward } }
    val draggableState = rememberDraggableState { delta ->
        scope.launch { listState.scrollBy(-delta) }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            LazyRow(
                state = listState,
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                modifier = Modifier
                    .fillMaxWidth()
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = draggableState,
                    )
                    .onPointerEvent(PointerEventType.Scroll) { event ->
                        val change = event.changes.firstOrNull()
                        val delta = change?.scrollDelta ?: Offset.Zero
                        val horizontalDelta = when {
                            delta.x != 0f -> delta.x
                            event.keyboardModifiers.isShiftPressed && delta.y != 0f -> delta.y
                            else -> 0f
                        }
                        if (horizontalDelta != 0f) {
                            scope.launch { listState.scrollBy(horizontalDelta * 90f) }
                            change?.consume()
                        }
                    },
                content = content,
            )

            if (showArrows && canScrollBack) {
                IconButton(
                    onClick = { scope.launch { listState.animateScrollBy(-scrollStepPx) } },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 6.dp)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.78f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                ) {
                    Icon(
                        CloudStreamIcons.ChevronLeft,
                        contentDescription = "Desplazar a la izquierda",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            if (showArrows && canScrollForward) {
                IconButton(
                    onClick = { scope.launch { listState.animateScrollBy(scrollStepPx) } },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 6.dp)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.78f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                ) {
                    Icon(
                        CloudStreamIcons.ChevronRight,
                        contentDescription = "Desplazar a la derecha",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        if (showScrollbar && (canScrollBack || canScrollForward)) {
            HorizontalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                style = defaultScrollbarStyle().copy(
                    thickness = 6.dp,
                    unhoverColor = Color.White.copy(alpha = 0.22f),
                    hoverColor = cs.primary.copy(alpha = 0.85f),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun rememberPosterModel(url: String?, headers: Map<String, String>?): Any? {
    val ctx = LocalPlatformContext.current
    return remember(ctx, url, headers) {
        if (url.isNullOrBlank()) {
            null
        } else {
            val builder = ImageRequest.Builder(ctx).data(url)
            if (!headers.isNullOrEmpty()) {
                val netHeaders = NetworkHeaders.Builder().apply {
                    headers.forEach { (k, v) -> set(k, v) }
                }.build()
                builder.httpHeaders(netHeaders)
            }
            builder.build()
        }
    }
}

@Composable
private fun PosterFallbackBox(title: String, modifier: Modifier = Modifier) {
    val cs = LocalCloudStreamColors.current
    val initials = remember(title) {
        title.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifBlank { "?" }
    }
    Box(
        modifier = modifier.background(
            Brush.verticalGradient(listOf(cs.surfaceVariant, cs.surfaceContainer))
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials,
            color = cs.onSurfaceVariant,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun PosterCard(
    item: SearchResponse,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    widthDp: Int? = 148,
    heightDp: Int = 224,
    showProviderBadge: Boolean = false,
) {
    val cs = LocalCloudStreamColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverScale by animateFloatAsState(
        targetValue = if (hovered) 1.03f else 1f,
        animationSpec = tween(durationMillis = 120),
    )

    val anime = item as? AnimeSearchResponse
    val isDub = anime?.dubStatus?.contains(DubStatus.Dubbed) == true
    val isSub = anime?.dubStatus?.contains(DubStatus.Subbed) == true
    val dubEp = anime?.episodes?.get(DubStatus.Dubbed)
    val subEp = anime?.episodes?.get(DubStatus.Subbed)
    val qualityText = item.quality?.name

    val posterModel = rememberPosterModel(item.posterUrl, item.posterHeaders)
    var imgFailed by remember(item.posterUrl) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .then(if (widthDp != null) Modifier.width(widthDp.dp) else Modifier)
            .height(heightDp.dp)
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
            }
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceContainer)
            .hoverable(interaction)
            .border(
                width = if (hovered) 2.dp else 1.dp,
                color = if (hovered) cs.primary else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
    ) {
        if (posterModel != null && !imgFailed) {
            AsyncImage(
                model = posterModel,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                onError = { imgFailed = true },
                onSuccess = { imgFailed = false },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            PosterFallbackBox(title = item.name, modifier = Modifier.fillMaxSize())
        }

        // Bottom dark scrim gradient matching CloudStream cards
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.88f))
                    )
                )
        )

        // Top-left quality & optional provider badges
        if (qualityText != null || (showProviderBadge && item.apiName.isNotBlank())) {
            Column(
                modifier = Modifier.padding(6.dp).align(Alignment.TopStart),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (qualityText != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(cs.qualityBg.copy(alpha = 0.92f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(qualityText, color = cs.qualityText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (showProviderBadge && item.apiName.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 100.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color.Black.copy(alpha = 0.78f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = item.apiName,
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Top-right DUB / SUB / Rating pills
        Column(
            modifier = Modifier.padding(6.dp).align(Alignment.TopEnd),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (isDub) {
                BadgePill(
                    text = if (dubEp != null) "DUB $dubEp" else "DUB",
                    bg = cs.dubBg,
                    fg = cs.dubText,
                )
            }
            if (isSub) {
                BadgePill(
                    text = if (subEp != null) "SUB $subEp" else "SUB",
                    bg = cs.subBg,
                    fg = cs.subText,
                )
            }
            item.score?.let { sc ->
                val rating = "%.1f".format(sc.toDouble(10))
                if (rating != "0.0") {
                    BadgePill(text = "★ $rating", bg = Color(0xCC111111), fg = Color(0xFFFFD54F))
                }
            }
        }

        // Centered bold title at bottom
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = item.name,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun BadgePill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(text = text, color = fg, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

@Composable
fun ContinueWatchingCard(
    record: WatchHistoryRecord,
    onClick: () -> Unit,
    onOpenDetails: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = LocalCloudStreamColors.current
    val frac = if (record.durationMs > 0L) {
        (record.positionMs.toFloat() / record.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val episodeLabel = remember(record.season, record.episodeNumber, record.episodeName) {
        buildString {
            if (record.episodeNumber != null) {
                append("T${record.season ?: 1} · Ep. ${record.episodeNumber}")
            } else if (!record.episodeName.isNullOrBlank()) {
                append(record.episodeName)
            }
        }
    }

    val sourceChipText = remember(record.providerName, record.sourceName) {
        if (!record.sourceName.isNullOrBlank()) {
            "${record.providerName} · ${record.sourceName}"
        } else {
            record.providerName
        }
    }

    val timeLabel = remember(record.positionMs, record.durationMs) {
        when {
            record.durationMs > 0L -> "${formatTimeMs(record.positionMs)} / ${formatTimeMs(record.durationMs)}"
            record.positionMs > 0L -> formatTimeMs(record.positionMs)
            else -> "Inicio"
        }
    }

    Box(
        modifier = modifier
            .width(210.dp)
            .height(180.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceContainer)
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        if (!record.posterUrl.isNullOrBlank()) {
            AsyncImage(
                model = record.posterUrl,
                contentDescription = record.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.45f),
                            Color.Black.copy(alpha = 0.2f),
                            Color.Black.copy(alpha = 0.94f),
                        )
                    )
                )
        )

        // Top row: provider + source chip & Info/Remove buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.weight(1f, fill = false).padding(end = 6.dp),
            ) {
                Text(
                    text = sourceChipText,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(
                    onClick = onOpenDetails,
                    modifier = Modifier.size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.72f))
                ) {
                    Icon(CloudStreamIcons.Info, contentDescription = "Detalles", tint = Color.White, modifier = Modifier.size(13.dp))
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.72f))
                ) {
                    Icon(CloudStreamIcons.Close, contentDescription = "Quitar", tint = Color.White, modifier = Modifier.size(13.dp))
                }
            }
        }

        // Center play button
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(CloudStreamIcons.Play, contentDescription = "Reanudar", tint = Color.White, modifier = Modifier.size(24.dp))
        }

        // Bottom info & progress
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 9.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (episodeLabel.isNotEmpty()) {
                Text(
                    text = episodeLabel,
                    color = cs.primary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = record.title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = timeLabel,
                    color = Color(0xFFD0D4E0),
                    fontSize = 10.sp,
                    maxLines = 1,
                )
                if (record.positionMs > 10_000L) {
                    Surface(
                        color = cs.primary.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = "-10s",
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            LinearProgressIndicator(
                progress = { frac },
                color = cs.primary,
                trackColor = Color.White.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            )
        }
    }
}

@Composable
fun LinkLoaderOverlay(
    session: LinkLoaderSession,
    onSkipAndPlay: () -> Unit,
    onCancel: () -> Unit,
    state: DesktopAppState? = null,
) {
    val cs = LocalCloudStreamColors.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.78f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = cs.surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier.widthIn(min = 430.dp, max = 520.dp).padding(20.dp),
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = session.title,
                        color = cs.onBackground,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(session.providerName)
                            if (!session.episodeLabel.isNullOrBlank()) append(" • ${session.episodeLabel}")
                        },
                        color = cs.onSurfaceVariant,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (session.resumePositionMs > 0L) {
                    Surface(
                        color = cs.primary.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            text = "Reanudando desde ${formatTimeMs(session.resumePositionMs)} (-10s)",
                            color = cs.onBackground,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (session.isExtracting && session.errorMessage == null) {
                            CircularProgressIndicator(
                                color = cs.primary,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = session.statusText,
                            color = cs.onBackground,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    val cd = session.countdownSeconds
                    if (cd != null && cd > 0) {
                        Surface(
                            color = cs.primary,
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Text(
                                text = "Iniciando en ${cd}s...",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                if (session.errorMessage != null) {
                    Surface(
                        color = Color(0x33FF5252),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFFF6B6B)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = session.errorMessage.orEmpty(),
                            color = Color(0xFFFF8A8A),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                if (session.links.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(cs.surfaceContainer)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(session.links, key = { idx, item -> "${idx}_${item.url}" }) { idx, link ->
                            val isPreferred = session.preferredSourceName != null &&
                                link.name.equals(session.preferredSourceName, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isPreferred) cs.primary.copy(alpha = 0.2f) else cs.surfaceVariant)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${idx + 1}. ${link.name}",
                                    color = cs.onBackground,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (isPreferred) {
                                        BadgePill(text = "Última", bg = cs.primary, fg = Color.White)
                                    }
                                    Text(
                                        text = "${if (link.quality > 0) "${link.quality}p" else "Auto"}",
                                        color = cs.onSurfaceVariant,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onCancel) {
                        Text("Cancelar", color = cs.onBackground)
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        enabled = session.links.isNotEmpty(),
                        onClick = onSkipAndPlay,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                        modifier = if (state != null) Modifier.qaTag(state, "btn_skip_loader") else Modifier,
                    ) {
                        Icon(CloudStreamIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Saltar y reproducir ahora", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun ProviderPickerDialog(
    providers: List<MainAPI>,
    selectedName: String?,
    onSelect: (MainAPI) -> Unit,
    onGoToExtensions: () -> Unit,
    onDismiss: () -> Unit,
    isGeneralSelected: Boolean = false,
    onSelectGeneral: (() -> Unit)? = null,
    isAniListSelected: Boolean = false,
    onSelectAniList: (() -> Unit)? = null,
    isJkDirectorySelected: Boolean = false,
    onSelectJkDirectory: (() -> Unit)? = null,
    isCinemetaSelected: Boolean = false,
    onSelectCinemeta: (() -> Unit)? = null,
) {
    val cs = LocalCloudStreamColors.current
    var filter by remember { mutableStateOf("") }
    val showGeneralOption = remember(filter, onSelectGeneral) {
        onSelectGeneral != null && (filter.isBlank() ||
            "general todos catalogo unificado emisores".contains(filter, ignoreCase = true))
    }
    val showAniListOption = remember(filter, onSelectAniList) {
        onSelectAniList != null && (filter.isBlank() ||
            "anilist descubrir anime filtros explorar".contains(filter, ignoreCase = true))
    }
    val showJkOption = remember(filter, onSelectJkDirectory) {
        onSelectJkDirectory != null && (filter.isBlank() ||
            "jkanime directorio latino filtros".contains(filter, ignoreCase = true))
    }
    val showCinemetaOption = remember(filter, onSelectCinemeta) {
        onSelectCinemeta != null && (filter.isBlank() ||
            "cine series peliculas cinemeta descubrir".contains(filter, ignoreCase = true))
    }
    val filtered = remember(providers, filter) {
        if (filter.isBlank()) providers else providers.filter { it.name.contains(filter, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cs.surface,
        title = { Text("Seleccionar Proveedor", color = cs.onBackground, fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.width(420.dp)) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = { Text("Filtrar proveedores...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                if (filtered.isEmpty() && !showGeneralOption && !showAniListOption && !showJkOption && !showCinemetaOption) {
                    Text(
                        "No hay proveedores activos. Instalá extensiones desde la pestaña Extensiones (ej. 'strr').",
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(modifier = Modifier.height(320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (showGeneralOption && onSelectGeneral != null) {
                            item(key = "prov_general") {
                                SpecialCatalogPickerRow(
                                    title = "General (Todos los emisores)",
                                    subtitle = "Catálogo unificado de tus extensiones",
                                    icon = CloudStreamIcons.Public,
                                    selected = isGeneralSelected,
                                    onClick = { onSelectGeneral(); onDismiss() },
                                )
                            }
                        }
                        if (showAniListOption && onSelectAniList != null) {
                            item(key = "prov_anilist") {
                                SpecialCatalogPickerRow(
                                    title = "Descubrir Anime (AniList)",
                                    subtitle = "Géneros, estado, tipo, puntuación y aleatorio",
                                    icon = CloudStreamIcons.Explore,
                                    selected = isAniListSelected,
                                    onClick = { onSelectAniList(); onDismiss() },
                                )
                            }
                        }
                        if (showCinemetaOption && onSelectCinemeta != null) {
                            item(key = "prov_cinemeta") {
                                SpecialCatalogPickerRow(
                                    title = "Cine & Series (Cinemeta)",
                                    subtitle = "Películas y series por género, valoración y aleatorio",
                                    icon = CloudStreamIcons.Movie,
                                    selected = isCinemetaSelected,
                                    onClick = { onSelectCinemeta(); onDismiss() },
                                )
                            }
                        }
                        if (showJkOption && onSelectJkDirectory != null) {
                            item(key = "prov_jkdir") {
                                SpecialCatalogPickerRow(
                                    title = "Directorio JKAnime",
                                    subtitle = "Filtros reales de JKAnime incluyendo Latino",
                                    icon = CloudStreamIcons.FilterList,
                                    selected = isJkDirectorySelected,
                                    onClick = { onSelectJkDirectory(); onDismiss() },
                                )
                            }
                        }
                        itemsIndexed(filtered, key = { idx, api -> "prov_${idx}_${api.name}" }) { _, api ->
                            val selected = !isGeneralSelected && !isAniListSelected && !isJkDirectorySelected && !isCinemetaSelected && api.name == selectedName
                            Surface(
                                color = if (selected) cs.primary.copy(alpha = 0.2f) else cs.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                border = if (selected) BorderStroke(1.dp, cs.primary) else null,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    onSelect(api)
                                    onDismiss()
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column {
                                        Text(api.name, color = cs.onBackground, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "${api.lang.uppercase()} • ${api.supportedTypes.joinToString { it.name }}",
                                            color = cs.onSurfaceVariant,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    if (selected) {
                                        Icon(CloudStreamIcons.Check, contentDescription = null, tint = cs.primary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onGoToExtensions()
            }) { Text("Extensiones", color = cs.primary) }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cerrar", color = cs.onBackground) }
        },
    )
}

@Composable
fun AddRepoDialog(
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    var input by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cs.surface,
        title = { Text("Agregar repositorio", color = cs.onBackground, fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Pegá una URL de repositorio JSON, un enlace cloudstreamrepo://... o un código corto (por ejemplo: strr).",
                    color = cs.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("URL o código corto") },
                    placeholder = { Text("Ej: strr") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { input = "strr" }) {
                        Text("Usar 'strr' (Latino)", color = cs.primary)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val v = input.trim()
                    if (v.isNotEmpty()) {
                        onAdd(v)
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
            ) {
                Text("Agregar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancelar", color = cs.onBackground) }
        },
    )
}

@Composable
fun DiagnosticsConsoleDialog(onDismiss: () -> Unit) {
    val cs = LocalCloudStreamColors.current
    val logs by RuntimeLogBuffer.entries.collectAsState()
    var filter by remember { mutableStateOf("") }
    val filtered = remember(logs, filter) {
        val base = if (filter.isBlank()) logs else logs.filter {
            it.message.contains(filter, true) || it.tag.contains(filter, true) || it.level.equals(filter, true)
        }
        base.asReversed()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cs.surface,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Consola de Diagnóstico (F12)", color = cs.onBackground, fontWeight = FontWeight.Bold)
                Text("${logs.size} eventos", color = cs.onSurfaceVariant, fontSize = 12.sp)
            }
        },
        text = {
            Column(modifier = Modifier.width(760.dp)) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = { Text("Filtrar por tag, nivel (E/W/I) o texto...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF0B0B0E))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(filtered) { entry ->
                        val color = when (entry.level) {
                            "E", "WTF" -> Color(0xFFFF6B6B)
                            "W" -> Color(0xFFFFD166)
                            else -> Color(0xFFD0D4E0)
                        }
                        Text(
                            text = entry.formatted(),
                            color = color,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val fullText = filtered.asReversed().joinToString("\n") { it.formatted() }
                    runCatching {
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(fullText), null)
                    }
                }) { Text("Copiar todo", color = cs.primary) }
                TextButton(onClick = { RuntimeLogBuffer.clear() }) { Text("Limpiar", color = cs.ongoing) }
                Button(onClick = onDismiss) { Text("Cerrar") }
            }
        },
    )
}

@Composable
private fun SpecialCatalogPickerRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    Surface(
        color = if (selected) cs.primary.copy(alpha = 0.22f) else cs.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        border = if (selected) BorderStroke(1.dp, cs.primary) else BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
                Column {
                    Text(title, color = cs.onBackground, fontWeight = FontWeight.Bold)
                    Text(subtitle, color = cs.onSurfaceVariant, fontSize = 11.sp)
                }
            }
            if (selected) {
                Icon(CloudStreamIcons.Check, contentDescription = null, tint = cs.primary)
            }
        }
    }
}

@Composable
fun <T> FilterDropdownChip(
    label: String,
    selectedText: String,
    isActive: Boolean,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = LocalCloudStreamColors.current
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Surface(
            color = if (isActive) cs.primary.copy(alpha = 0.22f) else cs.surfaceContainer,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(
                1.dp,
                if (isActive) cs.primary else Color.White.copy(alpha = 0.16f),
            ),
            modifier = Modifier.clickable { expanded = true },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "$label:",
                    color = cs.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                Text(
                    text = selectedText,
                    color = if (isActive) Color.White else cs.onBackground,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    CloudStreamIcons.ArrowDropDown,
                    contentDescription = null,
                    tint = if (isActive) Color.White else cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .background(cs.surface)
                .heightIn(max = 340.dp)
                .widthIn(min = 180.dp),
        ) {
            options.forEach { (value, optionLabel) ->
                val isCurrent = optionLabel == selectedText
                DropdownMenuItem(
                    text = {
                        Text(
                            text = optionLabel,
                            color = if (isCurrent) cs.primary else cs.onBackground,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 13.sp,
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

@Composable
fun DiscoveryPosterCard(
    title: String,
    posterUrl: String?,
    typeLabel: String?,
    statusLabel: String?,
    scoreOutOf10: Double? = null,
    extraBadge: String? = null,
    onClick: () -> Unit,
    onFindOtherSources: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    heightDp: Int = 248,
) {
    val cs = LocalCloudStreamColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverScale by animateFloatAsState(
        targetValue = if (hovered) 1.03f else 1f,
        animationSpec = tween(durationMillis = 120),
    )

    val posterModel = rememberPosterModel(posterUrl, null)
    var imgFailed by remember(posterUrl) { mutableStateOf(false) }

    val statusColor = remember(statusLabel) {
        val norm = statusLabel.orEmpty().lowercase()
        when {
            norm.contains("emisi") -> Color(0xFF2E7D32)
            norm.contains("estren") -> Color(0xFFEF6C00)
            norm.contains("conclu") || norm.contains("final") -> Color(0xFF1565C0)
            else -> Color(0xFF455A64)
        }
    }

    Box(
        modifier = modifier
            .height(heightDp.dp)
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
            }
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceContainer)
            .hoverable(interaction)
            .border(
                width = if (hovered) 2.dp else 1.dp,
                color = if (hovered) cs.primary else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
    ) {
        if (posterModel != null && !imgFailed) {
            AsyncImage(
                model = posterModel,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                onError = { imgFailed = true },
                onSuccess = { imgFailed = false },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            PosterFallbackBox(title = title, modifier = Modifier.fillMaxSize())
        }

        // Bottom dark scrim
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f)))
                )
        )

        // Top-left type & optional Latino/Extra badge
        Column(
            modifier = Modifier.padding(6.dp).align(Alignment.TopStart),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!typeLabel.isNullOrBlank()) {
                BadgePill(text = typeLabel, bg = Color(0xCC111111), fg = Color.White)
            }
            if (!extraBadge.isNullOrBlank()) {
                BadgePill(text = extraBadge, bg = cs.dubBg, fg = cs.dubText)
            }
        }

        // Top-right status + score pills
        Column(
            modifier = Modifier.padding(6.dp).align(Alignment.TopEnd),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (!statusLabel.isNullOrBlank()) {
                BadgePill(text = statusLabel, bg = statusColor.copy(alpha = 0.92f), fg = Color.White)
            }
            if (scoreOutOf10 != null && scoreOutOf10 > 0.0) {
                BadgePill(text = "★ %.1f".format(scoreOutOf10), bg = Color(0xCC111111), fg = Color(0xFFFFD54F))
            }
        }

        // Optional hover quick action button for searching across other providers
        if (onFindOtherSources != null && hovered) {
            Surface(
                color = Color.Black.copy(alpha = 0.85f),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.7f)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .clickable(onClick = onFindOtherSources),
            ) {
                Text(
                    text = "Otros emisores",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        // Bottom title
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun AnimeSourceResolverDialog(
    session: SourceResolverSession,
    state: DesktopAppState,
    onDismiss: () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    var audioFilter by remember(session.title) { mutableStateOf(CatalogAudioFilter.ALL) }
    val providersByName = remember(state.registeredProviders) {
        state.registeredProviders.associateBy { it.name }
    }
    val coverModel = rememberPosterModel(session.coverUrl, null)

    val filteredGroups = remember(session.groups, audioFilter, providersByName) {
        session.groups.mapNotNull { group ->
            if (group.results.isEmpty()) return@mapNotNull null
            val prov = providersByName[group.providerName]
            val items = group.results.filter { item ->
                itemMatchesAudioFilter(item, group.providerName, prov, audioFilter)
            }
            if (items.isEmpty()) null else group to items
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cs.surface,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                if (coverModel != null) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = session.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.width(64.dp).height(92.dp).clip(RoundedCornerShape(8.dp)),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = session.title,
                        color = cs.onBackground,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!session.altTitle.isNullOrBlank()) {
                        Text(
                            text = session.altTitle,
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (session.subtitle.isNotBlank()) {
                        Text(session.subtitle, color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (!session.synopsis.isNullOrBlank()) {
                        Text(
                            text = session.synopsis,
                            color = cs.onSurfaceVariant,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        text = {
            Column(modifier = Modifier.width(740.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CatalogAudioFilter.entries.forEach { f ->
                            FilterChip(
                                selected = audioFilter == f,
                                onClick = { audioFilter = f },
                                label = { Text(f.label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = cs.primary,
                                    selectedLabelColor = Color.White,
                                ),
                            )
                        }
                    }
                    if (session.searching) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(color = cs.primary, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            Text(
                                "${session.completedProviders}/${session.totalProviders} emisores",
                                color = cs.onSurfaceVariant,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }

                if (session.searching && filteredGroups.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = cs.primary)
                            Text(
                                "Buscando '${session.title}' en tus emisores instalados...",
                                color = cs.onSurfaceVariant,
                                fontSize = 13.sp,
                            )
                        }
                    }
                } else if (!session.searching && filteredGroups.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (audioFilter == CatalogAudioFilter.ALL) {
                                    "No se encontraron coincidencias directas en tus emisores."
                                } else {
                                    "No hay resultados con el filtro '${audioFilter.label}'. Probá con 'Todos'."
                                },
                                color = cs.onSurfaceVariant,
                                fontSize = 13.sp,
                            )
                            if (audioFilter != CatalogAudioFilter.ALL) {
                                OutlinedButton(onClick = { audioFilter = CatalogAudioFilter.ALL }) {
                                    Text("Ver todos", color = cs.primary)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        itemsIndexed(filteredGroups, key = { _, pair -> "res_${pair.first.providerName}" }) { _, (group, items) ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "${group.providerName} (${items.size})",
                                    color = cs.onBackground,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                DesktopHorizontalCarousel(
                                    contentPadding = PaddingValues(horizontal = 4.dp),
                                    horizontalSpacing = 10.dp,
                                    showScrollbar = false,
                                ) {
                                    itemsIndexed(items, key = { idx, item -> "${group.providerName}_${idx}_${item.url}" }) { _, item ->
                                        PosterCard(
                                            item = item,
                                            widthDp = 128,
                                            heightDp = 192,
                                            onClick = {
                                                onDismiss()
                                                state.openDetails(item)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { state.openInFullSearch(session.title) }) {
                    Text("Abrir en Buscar", color = cs.primary)
                }
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                ) {
                    Text("Cerrar", fontWeight = FontWeight.Bold)
                }
            }
        },
    )
}

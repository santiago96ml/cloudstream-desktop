package com.lagradost.desktop.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SearchQuality
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.desktop.app.qaTag
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.LinkLoaderSession
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.runtime.RuntimeLogBuffer
import com.lagradost.desktop.storage.WatchHistoryRecord
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

@Composable
fun PosterCard(
    item: SearchResponse,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    widthDp: Int = 148,
    heightDp: Int = 224,
) {
    val cs = LocalCloudStreamColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val anime = item as? AnimeSearchResponse
    val isDub = anime?.dubStatus?.contains(DubStatus.Dubbed) == true
    val isSub = anime?.dubStatus?.contains(DubStatus.Subbed) == true
    val dubEp = anime?.episodes?.get(DubStatus.Dubbed)
    val subEp = anime?.episodes?.get(DubStatus.Subbed)
    val qualityText = item.quality?.name

    Box(
        modifier = modifier
            .width(widthDp.dp)
            .height(heightDp.dp)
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
        if (!item.posterUrl.isNullOrBlank()) {
            AsyncImage(
                model = item.posterUrl,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize().background(cs.surfaceVariant), contentAlignment = Alignment.Center) {
                Text(
                    item.name.take(2).uppercase(),
                    color = cs.onSurfaceVariant,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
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

        // Top-left quality badge
        if (qualityText != null) {
            Box(
                modifier = Modifier
                    .padding(6.dp)
                    .align(Alignment.TopStart)
                    .clip(RoundedCornerShape(5.dp))
                    .background(cs.qualityBg.copy(alpha = 0.92f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(qualityText, color = cs.qualityText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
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
) {
    val cs = LocalCloudStreamColors.current
    var filter by remember { mutableStateOf("") }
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
                if (filtered.isEmpty()) {
                    Text(
                        "No hay proveedores activos. Instalá extensiones desde la pestaña Extensiones (ej. 'strr').",
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(modifier = Modifier.height(320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(filtered, key = { idx, api -> "prov_${idx}_${api.name}" }) { _, api ->
                            val selected = api.name == selectedName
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

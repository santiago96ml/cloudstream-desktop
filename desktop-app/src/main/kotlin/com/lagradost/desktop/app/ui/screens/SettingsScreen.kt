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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.state.EpisodeSortOrder
import com.lagradost.desktop.app.state.NavTab
import com.lagradost.desktop.app.theme.DesktopAccentColor
import com.lagradost.desktop.app.theme.DesktopThemeMode
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.DesktopVerticalScrollbar
import com.lagradost.desktop.player.AudioIsolationMode
import com.lagradost.desktop.player.AudioSurroundMode
import com.lagradost.desktop.player.VideoScaleMode
import com.lagradost.desktop.player.WindowsAudioBridge
import com.lagradost.desktop.runtime.DnsProvider
import com.lagradost.desktop.storage.DesktopPaths
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(state: DesktopAppState) {
    val cs = LocalCloudStreamColors.current
    val listState = rememberLazyListState()

    Box(modifier = Modifier.fillMaxSize().background(cs.background)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(20.dp),
            contentPadding = PaddingValues(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
        item(key = "title") {
            Text("Configuración", color = cs.onBackground, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }

        // Theme Mode
        item(key = "theme") {
            SettingsCard("Apariencia y Tema") {
                Text("Tema", color = cs.onSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DesktopThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.themeMode == mode,
                            onClick = { state.updateTheme(mode, state.accentColor) },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            )
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Color de acento (${state.accentColor.label})", color = cs.onSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopAccentColor.entries.forEach { acc ->
                        val selected = state.accentColor == acc
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(acc.color)
                                .clickable { state.updateTheme(state.themeMode, acc) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    CloudStreamIcons.Check,
                                    contentDescription = acc.label,
                                    tint = if (acc == DesktopAccentColor.WHITE || acc == DesktopAccentColor.BANANA) Color.Black else Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Player
        item(key = "player") {
            SettingsCard("Reproductor Nativo (libmpv GPU)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Decodificación por hardware (D3D11VA / NVDEC)", color = cs.onBackground, fontWeight = FontWeight.SemiBold)
                        Text("Usa la GPU dedicada para reproducir 1080p/4K HDR con mínimo uso de CPU", color = cs.onSurfaceVariant, fontSize = 12.sp)
                    }
                    Switch(
                        checked = state.hwDecodeEnabled,
                        onCheckedChange = { enabled ->
                            state.updateSettings(state.dnsProvider, enabled, state.useJsDelivr, state.skipSeconds)
                        },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text("Salto rápido de tiempo", color = cs.onSurfaceVariant, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 20, 30).forEach { sec ->
                        FilterChip(
                            selected = state.skipSeconds == sec,
                            onClick = { state.updateSettings(state.dnsProvider, state.hwDecodeEnabled, state.useJsDelivr, sec) },
                            label = { Text("${sec}s") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            )
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Tamaño de subtítulos predeterminado", color = cs.onSurfaceVariant, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.7, 1.0, 1.3, 1.6).forEach { scale ->
                        FilterChip(
                            selected = kotlin.math.abs(state.playerSubScale - scale) < 0.05,
                            onClick = { state.updatePlayerPrefs(subScale = scale) },
                            label = { Text("${scale}x") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            )
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Reescalado de imagen", color = cs.onSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VideoScaleMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.videoScaleMode == mode,
                            onClick = { state.updateVideoScaleMode(mode) },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            )
                        )
                    }
                }
            }
        }

        // Network
        item(key = "network") {
            SettingsCard("Red y Proveedores") {
                Text("DNS sobre HTTPS (DoH)", color = cs.onSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DnsProvider.entries.forEach { dns ->
                        FilterChip(
                            selected = state.dnsProvider == dns,
                            onClick = { state.updateSettings(dns, state.hwDecodeEnabled, state.useJsDelivr, state.skipSeconds) },
                            label = { Text(dns.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            )
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Usar proxy CDN jsDelivr para repos de GitHub", color = cs.onBackground, fontWeight = FontWeight.SemiBold)
                        Text("Útil si raw.githubusercontent.com está lento o limitado", color = cs.onSurfaceVariant, fontSize = 12.sp)
                    }
                    Switch(
                        checked = state.useJsDelivr,
                        onCheckedChange = { v ->
                            state.updateSettings(state.dnsProvider, state.hwDecodeEnabled, v, state.skipSeconds)
                        },
                    )
                }
            }
        }

        // Audio, Bluetooth Headphones & Accessibility
        item(key = "audio_accessibility") {
            SettingsCard("Audio, Auriculares Bluetooth y Accesibilidad") {
                val detectedHeadphones = state.detectedHeadphoneName
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            CloudStreamIcons.Headphones,
                            contentDescription = null,
                            tint = if (detectedHeadphones != null) cs.primary else cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (detectedHeadphones != null) {
                                "Conectados: $detectedHeadphones"
                            } else {
                                "Sin auriculares Bluetooth activos detectados"
                            },
                            color = if (detectedHeadphones != null) cs.primary else cs.onSurfaceVariant,
                            fontSize = 13.sp,
                            fontWeight = if (detectedHeadphones != null) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { state.refreshDetectedHeadphones() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            CloudStreamIcons.Refresh,
                            contentDescription = null,
                            tint = cs.onBackground,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Detectar", color = cs.onBackground, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(4.dp))
                SettingsSwitchRow(
                    title = "Modo inmersivo automático con auriculares",
                    subtitle = "Activa envolvente 3D y enfoque vocal automáticamente al detectar auriculares Bluetooth",
                    checked = state.autoHeadphoneImmersiveMode,
                    onCheckedChange = { checked ->
                        state.updateAudioAccessibilityPrefs(autoHeadphoneImmersive = checked)
                    },
                )
                SettingsSwitchRow(
                    title = "Barra de volumen accesible y amplificador (hasta 200%)",
                    subtitle = "Botones grandes ±5%, indicador visual y boost seguro con limitador",
                    checked = state.accessibleVolumeBarEnabled,
                    onCheckedChange = { checked ->
                        state.updateAudioAccessibilityPrefs(accessibleVolumeBar = checked)
                    },
                )
                SettingsSwitchRow(
                    title = "Aislar sonido (atenuar otras apps de Windows al reproducir)",
                    subtitle = "Baja o silencia el resto de aplicaciones en Windows mientras reproducís y las restaura al pausar/salir",
                    checked = state.muteOtherAppsOnPlay,
                    onCheckedChange = { checked ->
                        state.updateAudioAccessibilityPrefs(muteOtherApps = checked)
                    },
                )
                Spacer(Modifier.height(4.dp))
                Text("Sonido envolvente predeterminado", color = cs.onSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioSurroundMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.audioSurroundMode == mode,
                            onClick = { state.updateAudioAccessibilityPrefs(surroundMode = mode, showFeedback = true) },
                            label = { Text(mode.shortLabel) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("Aislamiento de sonido predeterminado", color = cs.onSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AudioIsolationMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.audioIsolationMode == mode,
                            onClick = { state.updateAudioAccessibilityPrefs(isolationMode = mode, showFeedback = true) },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { WindowsAudioBridge.openWindowsVolumeMixer() }) {
                        Icon(
                            CloudStreamIcons.VolumeUp,
                            contentDescription = null,
                            tint = cs.onBackground,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Mezclador por app (Windows)", color = cs.onBackground)
                    }
                    OutlinedButton(onClick = { WindowsAudioBridge.openWindowsSpatialSoundSettings() }) {
                        Icon(
                            CloudStreamIcons.SurroundSound,
                            contentDescription = null,
                            tint = cs.onBackground,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Sonido espacial (Windows Sonic)", color = cs.onBackground)
                    }
                }
            }
        }

        // Series, Anime & Search
        item(key = "series_search") {
            SettingsCard("Series, Anime y Búsqueda") {
                Text("Orden predeterminado de episodios", color = cs.onSurfaceVariant, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EpisodeSortOrder.entries.forEach { order ->
                        FilterChip(
                            selected = state.defaultEpisodeSort == order,
                            onClick = { state.updatePlaybackAndSearchPrefs(order, state.searchTimeoutSec, state.hideSearchErrors) },
                            label = { Text(order.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            )
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Tiempo máximo de búsqueda por proveedor", color = cs.onSurfaceVariant, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 8, 12, 18).forEach { sec ->
                        FilterChip(
                            selected = state.searchTimeoutSec == sec,
                            onClick = { state.updatePlaybackAndSearchPrefs(state.defaultEpisodeSort, sec, state.hideSearchErrors) },
                            label = { Text("${sec}s") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primary,
                                selectedLabelColor = Color.White,
                            )
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ocultar proveedores sin respuesta o con cuenta requerida", color = cs.onBackground, fontWeight = FontWeight.SemiBold)
                        Text("Mantiene los resultados reales primero y agrupa fallos al final de la búsqueda", color = cs.onSurfaceVariant, fontSize = 12.sp)
                    }
                    Switch(
                        checked = state.hideSearchErrors,
                        onCheckedChange = { checked ->
                            state.updatePlaybackAndSearchPrefs(state.defaultEpisodeSort, state.searchTimeoutSec, checked)
                        },
                    )
                }
            }
        }

        // Accounts & Sync
        item(key = "accounts_sync") {
            SettingsCard("Cuentas y Sincronización") {
                Text(
                    "Perfil local activo • ${state.bookmarks.size} títulos en Biblioteca • ${state.watchHistory.size} en Continuar viendo",
                    color = cs.primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "• Perfiles locales: guardan tu historial, marcadores y extensiones en este equipo (podés migrarlos con Exportar/Importar respaldo JSON).",
                    color = cs.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                Text(
                    "• Trackers (AniList / MyAnimeList / Simkl): en CloudStream de teléfono las cuentas sincronizan tu progreso entre dispositivos usando esos servicios externos.",
                    color = cs.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                Text(
                    "• Extensiones con suscripción (Disney+, Prime Video, izzi go): requieren tu sesión propia; si no las usás, podés desactivarlas en Extensiones para acelerar el buscador.",
                    color = cs.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = { state.navigateToTab(NavTab.Extensions) }) {
                    Icon(CloudStreamIcons.Extension, contentDescription = null, tint = cs.onBackground, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Administrar extensiones", color = cs.onBackground)
                }
            }
        }

        // Backup & Diagnostics
        item(key = "backup") {
            SettingsCard("Respaldo y Diagnóstico") {
                Text("Carpeta de datos: ${DesktopPaths.activeRoot().absolutePath}", color = cs.onSurfaceVariant, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val fd = FileDialog(null as Frame?, "Exportar respaldo JSON", FileDialog.SAVE).apply {
                            file = "cloudstream-desktop-backup.json"
                            isVisible = true
                        }
                        if (fd.directory != null && fd.file != null) {
                            runCatching { state.db.exportBackup(File(fd.directory, fd.file)) }
                                .onSuccess { state.showToast("Respaldo exportado con éxito") }
                                .onFailure { state.showToast("Error exportando: ${it.message}") }
                        }
                    }) { Text("Exportar respaldo", color = cs.onBackground) }

                    OutlinedButton(onClick = {
                        val fd = FileDialog(null as Frame?, "Importar respaldo JSON", FileDialog.LOAD).apply {
                            setFilenameFilter { _, name -> name.endsWith(".json", true) }
                            isVisible = true
                        }
                        if (fd.directory != null && fd.file != null) {
                            runCatching { state.db.importBackup(File(fd.directory, fd.file)) }
                                .onSuccess {
                                    state.syncStateFromDb()
                                    state.refreshAllRepos()
                                    state.showToast("Respaldo importado con éxito")
                                }
                                .onFailure { state.showToast("Error importando: ${it.message}") }
                        }
                    }) { Text("Importar respaldo", color = cs.onBackground) }

                    OutlinedButton(onClick = {
                        runCatching {
                            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(DesktopPaths.activeRoot())
                        }
                    }) {
                        Icon(CloudStreamIcons.FolderOpen, contentDescription = null, tint = cs.onBackground, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Abrir carpeta de datos", color = cs.onBackground)
                    }

                    OutlinedButton(onClick = { state.showDiagnostics = true }) {
                        Icon(CloudStreamIcons.BugReport, contentDescription = null, tint = cs.primary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Consola de diagnóstico (F12)", color = cs.primary)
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

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = cs.onBackground, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = cs.onSurfaceVariant, fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    val cs = LocalCloudStreamColors.current
    Surface(
        color = cs.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = cs.onBackground, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.AddRepoDialog
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.app.ui.components.DesktopVerticalScrollbar
import com.lagradost.desktop.app.ui.components.ProviderHealthBadge
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
fun ExtensionsScreen(state: DesktopAppState) {
    val cs = LocalCloudStreamColors.current
    var showAddRepo by remember { mutableStateOf(false) }
    var searchFilter by remember { mutableStateOf("") }
    var expandedRepoUrl by remember { mutableStateOf<String?>(state.storedRepos.firstOrNull()?.url) }
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) {
        state.refreshProviderHealth()
    }

    Column(modifier = Modifier.fillMaxSize().background(cs.background).padding(20.dp)) {
        // Header + Top Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Extensiones y Repositorios (.cs3)", color = cs.onBackground, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${state.installedPlugins.size} instaladas • ${state.registeredProviders.size} proveedores activos",
                    color = cs.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.repoActionBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = cs.primary)
                }
                OutlinedButton(onClick = { state.refreshAllRepos() }) {
                    Icon(CloudStreamIcons.Refresh, contentDescription = null, tint = cs.onBackground, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Actualizar", color = cs.onBackground)
                }
                OutlinedButton(onClick = {
                    val dialog = FileDialog(null as Frame?, "Importar archivo .cs3", FileDialog.LOAD).apply {
                        setFilenameFilter { _, name -> name.endsWith(".cs3", ignoreCase = true) || name.endsWith(".zip", ignoreCase = true) }
                        isVisible = true
                    }
                    val dir = dialog.directory
                    val file = dialog.file
                    if (dir != null && file != null) {
                        state.importLocalCs3(File(dir, file))
                    }
                }) {
                    Icon(CloudStreamIcons.FolderOpen, contentDescription = null, tint = cs.onBackground, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Importar .cs3", color = cs.onBackground)
                }
                Button(
                    onClick = { showAddRepo = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                ) {
                    Icon(CloudStreamIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Agregar repo", fontWeight = FontWeight.Bold)
                }
            }
        }

        state.batchInstallStatus?.let { status ->
            Spacer(Modifier.height(10.dp))
            Surface(
                color = cs.primary.copy(alpha = 0.16f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, cs.primary),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(status, color = cs.onBackground, modifier = Modifier.padding(12.dp), fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = searchFilter,
            onValueChange = { searchFilter = it },
            placeholder = { Text("Filtrar extensiones instaladas o disponibles (ej. Cuevana, Latino, Anime)...") },
            leadingIcon = { Icon(CloudStreamIcons.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(14.dp))

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            // Section 1: Stored Repositories & Catalog
            item(key = "repos_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Repositorios (${state.storedRepos.size})", color = cs.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (state.storedRepos.none { it.url.contains("storm-ext", true) }) {
                        OutlinedButton(onClick = { state.addRepository("strr") }) {
                            Text("+ Agregar 'strr' (39 providers Latino)", color = cs.primary)
                        }
                    }
                }
            }

            items(state.storedRepos, key = { it.url }) { repo ->
                val fetched = state.fetchedRepos[repo.url]
                val isExpanded = expandedRepoUrl == repo.url || state.storedRepos.size == 1
                val repoPlugins = remember(fetched, searchFilter) {
                    val all = fetched?.plugins.orEmpty()
                    if (searchFilter.isBlank()) all else all.filter {
                        it.name.contains(searchFilter, true) ||
                            (it.language?.contains(searchFilter, true) == true) ||
                            (it.description?.contains(searchFilter, true) == true)
                    }
                }

                Surface(
                    color = cs.surfaceContainer,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                expandedRepoUrl = if (isExpanded) null else repo.url
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(repo.name, color = cs.onBackground, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "${fetched?.plugins?.size ?: "..."} extensiones • ${repo.url}",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    enabled = !state.repoActionBusy && fetched != null,
                                    onClick = { state.installAllFromRepo(repo.url) },
                                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = Color.White),
                                ) {
                                    Icon(CloudStreamIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Descargar todos")
                                }
                                IconButton(onClick = { state.removeRepository(repo.url) }) {
                                    Icon(CloudStreamIcons.Delete, contentDescription = "Quitar repo", tint = cs.icon)
                                }
                            }
                        }

                        if (isExpanded && fetched != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                repoPlugins.forEach { plugin ->
                                    val installed = state.installedPlugins.firstOrNull {
                                        it.internalName == plugin.effectiveInternalName()
                                    }
                                    val dotColor = when (plugin.status) {
                                        1 -> Color(0xFF48E484)
                                        2 -> Color(0xFFFFB74D)
                                        else -> cs.ongoing
                                    }
                                    Surface(
                                        color = cs.surfaceVariant.copy(alpha = 0.6f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            if (!plugin.iconUrl.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = plugin.iconUrl,
                                                    contentDescription = plugin.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
                                                )
                                            } else {
                                                Box(
                                                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).background(cs.surface),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(CloudStreamIcons.Extension, contentDescription = null, tint = cs.icon, modifier = Modifier.size(20.dp))
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                                                    Text(plugin.name, color = cs.onBackground, fontWeight = FontWeight.SemiBold)
                                                    plugin.language?.let { lang ->
                                                        Surface(color = cs.surface, shape = RoundedCornerShape(4.dp)) {
                                                            Text(lang.uppercase(), color = cs.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp))
                                                        }
                                                    }
                                                    Text("v${plugin.version}", color = cs.onSurfaceVariant, fontSize = 11.sp)
                                                }
                                                if (!plugin.description.isNullOrBlank()) {
                                                    Text(plugin.description.orEmpty(), color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                            if (installed != null) {
                                                val outdated = plugin.version > installed.version
                                                if (outdated) {
                                                    Button(onClick = { state.installPlugin(repo.url, plugin) }) { Text("Actualizar") }
                                                } else {
                                                    OutlinedButton(onClick = { state.uninstallPlugin(installed.internalName) }) {
                                                        Text("Desinstalar", color = cs.ongoing)
                                                    }
                                                }
                                            } else {
                                                Button(
                                                    enabled = !state.repoActionBusy,
                                                    onClick = { state.installPlugin(repo.url, plugin) },
                                                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                                ) { Text("Instalar", fontWeight = FontWeight.Bold) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 2: Installed Extensions
            item(key = "installed_header") {
                Spacer(Modifier.height(6.dp))
                Text("Extensiones instaladas (${state.installedPlugins.size})", color = cs.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }

            val filteredInstalled = state.installedPlugins.filter {
                searchFilter.isBlank() || it.name.contains(searchFilter, true) || it.internalName.contains(searchFilter, true)
            }
            items(filteredInstalled, key = { "inst_${it.internalName}" }) { rec ->
                val health = state.providerHealth[rec.name] ?: state.providerHealth[rec.internalName]
                Surface(
                    color = cs.surfaceContainer,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(rec.name, color = cs.onBackground, fontWeight = FontWeight.SemiBold)
                                if (health != null) {
                                    ProviderHealthBadge(
                                        statusLabel = health.statusLabel,
                                        latencyMs = health.lastLatencyMs ?: health.avgLatencyMs,
                                    )
                                }
                            }
                            Text(
                                "${rec.internalName} • v${rec.version} • ${rec.language?.uppercase() ?: "MULTI"}",
                                color = cs.onSurfaceVariant,
                                fontSize = 12.sp,
                            )
                        }
                        Switch(
                            checked = rec.enabled,
                            onCheckedChange = { checked -> state.togglePlugin(rec.internalName, checked) },
                        )
                        IconButton(onClick = { state.uninstallPlugin(rec.internalName) }) {
                            Icon(CloudStreamIcons.Delete, contentDescription = "Desinstalar", tint = cs.ongoing)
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

    if (showAddRepo) {
        AddRepoDialog(
            onAdd = { input -> state.addRepository(input) },
            onDismiss = { showAddRepo = false },
        )
    }
}

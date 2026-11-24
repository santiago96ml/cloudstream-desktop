package com.lagradost.desktop.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.desktop.app.state.DesktopAppState
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import com.lagradost.desktop.app.ui.components.CloudStreamIcons
import com.lagradost.desktop.storage.DesktopPaths
import java.awt.Desktop

@Composable
fun DownloadsScreen(state: DesktopAppState) {
    val cs = LocalCloudStreamColors.current
    val downloads by state.downloadManager.downloads.collectAsState()

    Column(modifier = Modifier.fillMaxSize().background(cs.background).padding(20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Descargas", color = cs.onBackground, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = {
                runCatching {
                    if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(DesktopPaths.downloadsDir)
                }
            }) {
                Icon(CloudStreamIcons.FolderOpen, contentDescription = null, tint = cs.onBackground, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Abrir carpeta", color = cs.onBackground)
            }
        }
        Spacer(Modifier.height(14.dp))

        if (downloads.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No tenés descargas guardadas todavía.", color = cs.onSurfaceVariant)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(downloads, key = { it.id }) { item ->
                    Surface(
                        color = cs.surfaceContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        buildString {
                                            append(item.title)
                                            if (!item.episodeName.isNullOrBlank()) append(" — ${item.episodeName}")
                                        },
                                        color = cs.onBackground,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    val mb = item.bytesDownloaded / (1024.0 * 1024.0)
                                    Text(
                                        "${item.providerName} • ${item.status} • ${"%.1f".format(mb)} MB",
                                        color = if (item.status == "FAILED") cs.ongoing else cs.onSurfaceVariant,
                                        fontSize = 12.sp,
                                    )
                                    item.error?.takeIf { it.isNotBlank() }?.let { err ->
                                        Text(err, color = cs.ongoing, fontSize = 11.sp)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (item.status == "COMPLETED") {
                                        Button(
                                            onClick = { state.playLocalDownload(item.localPath, item.title, item.episodeName) },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                        ) {
                                            Icon(CloudStreamIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Ver", fontWeight = FontWeight.Bold)
                                        }
                                    } else if (item.status == "DOWNLOADING" || item.status == "QUEUED") {
                                        OutlinedButton(onClick = { state.downloadManager.cancel(item.id) }) {
                                            Text("Cancelar", color = cs.ongoing)
                                        }
                                    }
                                    IconButton(onClick = { state.downloadManager.delete(item.id) }) {
                                        Icon(CloudStreamIcons.Delete, contentDescription = "Borrar", tint = cs.icon)
                                    }
                                }
                            }
                            if (item.status == "DOWNLOADING" || item.status == "QUEUED") {
                                LinearProgressIndicator(
                                    progress = { item.progress.toFloat().coerceIn(0f, 1f) },
                                    color = cs.primary,
                                    modifier = Modifier.fillMaxWidth().height(4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

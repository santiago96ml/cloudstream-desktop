package com.lagradost.desktop.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.desktop.app.theme.LocalCloudStreamColors
import kotlin.math.roundToInt

private val VolumeBoostAmber = Color(0xFFFFB74D)
private val VolumeHudSurface = Color(0xE8101218)

private fun volumeIconFor(volumePercent: Int, isMuted: Boolean): ImageVector = when {
    isMuted || volumePercent <= 0 -> CloudStreamIcons.VolumeOff
    volumePercent <= 50 -> CloudStreamIcons.VolumeDown
    else -> CloudStreamIcons.VolumeUp
}

private fun String?.takeActiveAudioLabel(): String? {
    val trimmed = this?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val isInactiveDefault = trimmed.equals("Estéreo original", ignoreCase = true) ||
        trimmed.equals("Desactivado", ignoreCase = true) ||
        trimmed.equals("Normal", ignoreCase = true)
    return if (isInactiveDefault) null else trimmed
}

/**
 * Translucent high-contrast HUD overlay showing current volume (0..200%),
 * boost indicator, and active audio routing/processing badges.
 */
@Composable
fun AccessibleVolumeHudOverlay(
    visible: Boolean,
    volumePercent: Int,
    isMuted: Boolean,
    surroundLabel: String?,
    isolationLabel: String?,
    headphoneName: String?,
    modifier: Modifier = Modifier,
) {
    val cs = LocalCloudStreamColors.current
    val clampedVolume = volumePercent.coerceIn(0, 200)
    val isBoosted = !isMuted && clampedVolume > 100
    val activeHeadphone = headphoneName?.trim()?.takeIf { it.isNotEmpty() }
    val activeSurround = surroundLabel.takeActiveAudioLabel()
    val activeIsolation = isolationLabel.takeActiveAudioLabel()

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier,
    ) {
        Surface(
            color = VolumeHudSurface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
            shadowElevation = 10.dp,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 240.dp, max = 360.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = volumeIconFor(clampedVolume, isMuted),
                        contentDescription = null,
                        tint = when {
                            isMuted -> Color(0xFFFF8A80)
                            isBoosted -> VolumeBoostAmber
                            else -> Color.White
                        },
                        modifier = Modifier.size(24.dp),
                    )
                    Text(
                        text = if (isMuted) "SILENCIADO" else "$clampedVolume%",
                        color = when {
                            isMuted -> Color(0xFFFF8A80)
                            isBoosted -> VolumeBoostAmber
                            else -> Color.White
                        },
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    )
                    if (isBoosted) {
                        Surface(
                            color = VolumeBoostAmber.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, VolumeBoostAmber.copy(alpha = 0.65f)),
                        ) {
                            Text(
                                text = "BOOST",
                                color = VolumeBoostAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                VolumeBoostProgressBar(
                    volumePercent = clampedVolume,
                    isMuted = isMuted,
                    primaryColor = cs.primary,
                )

                if (activeHeadphone != null || activeSurround != null || activeIsolation != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (activeHeadphone != null) {
                            HudAudioChip(
                                icon = CloudStreamIcons.Headphones,
                                label = activeHeadphone,
                                modifier = Modifier.widthIn(max = 160.dp),
                            )
                        }
                        if (activeSurround != null) {
                            HudAudioChip(
                                icon = CloudStreamIcons.SurroundSound,
                                label = activeSurround,
                            )
                        }
                        if (activeIsolation != null) {
                            HudAudioChip(
                                icon = CloudStreamIcons.GraphicEq,
                                label = activeIsolation,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VolumeBoostProgressBar(
    volumePercent: Int,
    isMuted: Boolean,
    primaryColor: Color,
) {
    val animatedFraction by animateFloatAsState(
        targetValue = volumePercent / 200f,
        animationSpec = tween(durationMillis = 120),
    )
    val fillAlpha = if (isMuted) 0.35f else 1f

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp)),
    ) {
        drawRect(color = Color.White.copy(alpha = 0.14f))

        val normalFraction = animatedFraction.coerceIn(0f, 0.5f)
        if (normalFraction > 0f) {
            drawRect(
                color = primaryColor.copy(alpha = fillAlpha),
                topLeft = Offset.Zero,
                size = Size(width = size.width * normalFraction, height = size.height),
            )
        }

        if (animatedFraction > 0.5f) {
            val boostStart = size.width * 0.5f
            val boostWidth = size.width * (animatedFraction - 0.5f)
            drawRect(
                color = VolumeBoostAmber.copy(alpha = fillAlpha),
                topLeft = Offset(boostStart, 0f),
                size = Size(width = boostWidth, height = size.height),
            )
        }

        val tickWidth = 2.dp.toPx()
        val tickX = (size.width * 0.5f) - (tickWidth / 2f)
        drawRect(
            color = Color.White.copy(alpha = 0.72f),
            topLeft = Offset(tickX, 0f),
            size = Size(width = tickWidth, height = size.height),
        )
    }
}

@Composable
private fun HudAudioChip(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = Color.White.copy(alpha = 0.08f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.88f),
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Player volume control bar supporting 0..200% range and optional high-contrast
 * accessible step controls (`-5%` / `+5%`).
 */
@Composable
fun AccessibleVolumeControlBar(
    volumePercent: Int,
    isMuted: Boolean,
    accessibleMode: Boolean,
    onToggleMute: () -> Unit,
    onVolumeChange: (Int) -> Unit,
) {
    val clampedVolume = volumePercent.coerceIn(0, 200)
    val isBoosted = !isMuted && clampedVolume > 100
    val activeColor = if (clampedVolume > 100) VolumeBoostAmber else Color.White

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (accessibleMode) 6.dp else 8.dp),
    ) {
        IconButton(
            onClick = onToggleMute,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                imageVector = volumeIconFor(clampedVolume, isMuted),
                contentDescription = if (isMuted) "Activar sonido" else "Silenciar",
                tint = if (isBoosted) VolumeBoostAmber else Color.White,
                modifier = Modifier.size(20.dp),
            )
        }

        if (accessibleMode) {
            AccessibleStepButton(
                icon = CloudStreamIcons.Remove,
                contentDescription = "Bajar volumen 5%",
                enabled = clampedVolume > 0,
                onClick = { onVolumeChange((clampedVolume - 5).coerceIn(0, 200)) },
            )
        }

        Slider(
            value = clampedVolume / 100f,
            valueRange = 0f..2f,
            onValueChange = { onVolumeChange((it * 100f).roundToInt().coerceIn(0, 200)) },
            colors = SliderDefaults.colors(
                thumbColor = activeColor,
                activeTrackColor = activeColor,
                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
            ),
            modifier = Modifier
                .width(if (accessibleMode) 136.dp else 100.dp)
                .height(20.dp),
        )

        if (accessibleMode) {
            AccessibleStepButton(
                icon = CloudStreamIcons.Add,
                contentDescription = "Subir volumen 5%",
                enabled = clampedVolume < 200,
                onClick = { onVolumeChange((clampedVolume + 5).coerceIn(0, 200)) },
            )
            Surface(
                color = if (isBoosted) VolumeBoostAmber.copy(alpha = 0.18f) else Color(0xFF1D1E25),
                shape = RoundedCornerShape(7.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isBoosted) VolumeBoostAmber.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.22f),
                ),
                modifier = Modifier.widthIn(min = 44.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = if (isMuted) "MUTE" else "$clampedVolume%",
                        color = if (isBoosted) VolumeBoostAmber else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    )
                }
            }
        } else {
            Text(
                text = if (isMuted) "MUTE" else "$clampedVolume%",
                color = if (isBoosted) VolumeBoostAmber else Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun AccessibleStepButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        color = Color(0xFF1D1E25),
        shape = RoundedCornerShape(7.dp),
        border = BorderStroke(1.dp, Color.White.copy(alpha = if (enabled) 0.26f else 0.10f)),
        modifier = Modifier
            .size(28.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(7.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

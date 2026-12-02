package com.lagradost.desktop.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lagradost.desktop.app.theme.LocalCloudStreamColors

@Composable
private fun desktopScrollbarStyle(): ScrollbarStyle {
    val cs = LocalCloudStreamColors.current
    return defaultScrollbarStyle().copy(
        thickness = 7.dp,
        unhoverColor = Color.White.copy(alpha = 0.22f),
        hoverColor = cs.primary.copy(alpha = 0.85f),
    )
}

@Composable
fun DesktopVerticalScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val canScroll by remember(listState) {
        derivedStateOf { listState.canScrollForward || listState.canScrollBackward }
    }
    if (canScroll) {
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            style = desktopScrollbarStyle(),
            modifier = modifier.padding(vertical = 4.dp, horizontal = 2.dp),
        )
    }
}

@Composable
fun DesktopGridVerticalScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val canScroll by remember(gridState) {
        derivedStateOf { gridState.canScrollForward || gridState.canScrollBackward }
    }
    if (canScroll) {
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(gridState),
            style = desktopScrollbarStyle(),
            modifier = modifier.padding(vertical = 4.dp, horizontal = 2.dp),
        )
    }
}

@Composable
fun ShimmerPosterGrid(
    cols: Int,
    rows: Int = 2,
    heightDp: Int = 236,
) {
    if (cols <= 0 || rows <= 0) return
    val cs = LocalCloudStreamColors.current
    val transition = rememberInfiniteTransition(label = "shimmerPosterGrid")
    val alpha by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.62f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "shimmerPosterAlpha",
    )

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        repeat(rows) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                repeat(cols) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(heightDp.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(cs.surfaceVariant.copy(alpha = alpha)),
                    )
                }
            }
        }
    }
}

@Composable
fun ScrollToTopFab(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = LocalCloudStreamColors.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
        modifier = modifier,
    ) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(999.dp),
            color = cs.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shadowElevation = 6.dp,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Icon(
                    imageVector = CloudStreamIcons.ArrowUpward,
                    contentDescription = "Subir",
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Subir",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
fun ProviderHealthBadge(
    statusLabel: String,
    latencyMs: Long?,
    modifier: Modifier = Modifier,
) {
    val cs = LocalCloudStreamColors.current
    val latencySuffix = if (latencyMs != null) " · ${latencyMs}ms" else ""
    val (bgColor, fgColor, labelText) = when (statusLabel) {
        "OK" -> Triple(Color(0xFF1B5E20), Color(0xFFA5D6A7), "OK$latencySuffix")
        "Lento" -> Triple(Color(0xFFE65100), Color(0xFFFFE0B2), "Lento$latencySuffix")
        "Caído" -> Triple(Color(0xFFB71C1C), Color(0xFFFFCDD2), "Caído")
        else -> Triple(cs.surfaceVariant, cs.onSurfaceVariant, statusLabel)
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier,
    ) {
        Text(
            text = labelText,
            color = fgColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

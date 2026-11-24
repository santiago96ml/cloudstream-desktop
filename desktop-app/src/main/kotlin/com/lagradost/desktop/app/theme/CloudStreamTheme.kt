package com.lagradost.desktop.app.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class DesktopThemeMode(val label: String) {
    Dark("Oscuro"),
    Amoled("AMOLED"),
    Dracula("Dracula"),
    SilentBlue("Silent Blue"),
    Light("Claro"),
}

enum class DesktopAccentColor(val label: String, val color: Color) {
    NORMAL("CloudStream Azul", Color(0xFF3D50FA)),
    BLUE("Azul Cobalto", Color(0xFF5664B7)),
    PURPLE("Violeta", Color(0xFF6200EA)),
    GREEN("Verde Menta", Color(0xFF00BFA5)),
    GREEN_APPLE("Verde Manzana", Color(0xFF48E484)),
    RED("Rojo", Color(0xFFD50000)),
    BANANA("Amarillo", Color(0xFFE4D448)),
    PARTY("Coral", Color(0xFFEA596E)),
    PINK("Rosa", Color(0xFFFF1493)),
    CARNATION("Fucsia", Color(0xFFBD5DA5)),
    MAROON("Bordó", Color(0xFF8E2424)),
    DARK_GREEN("Verde Bosque", Color(0xFF1B6E1B)),
    NAVY("Azul Marino", Color(0xFF283593)),
    GREY("Gris", Color(0xFF757575)),
    WHITE("Blanco", Color(0xFFFFFFFF)),
    ORANGE("Naranja", Color(0xFFCE8500)),
    DANDELION("Dorado", Color(0xFFF5BB00)),
    COOL_BLUE("Celeste", Color(0xFF408CAC)),
    LAVENDER("Lavanda", Color(0xFF6F55AF)),
}

data class CloudStreamExtraColors(
    val background: Color,
    val surfaceVariant: Color,
    val surface: Color,
    val surfaceContainer: Color,
    val onBackground: Color,
    val onSurfaceVariant: Color,
    val icon: Color,
    val primary: Color,
    val ongoing: Color,
    val dubBg: Color,
    val dubText: Color,
    val subBg: Color,
    val subText: Color,
    val qualityBg: Color,
    val qualityText: Color,
    val isLight: Boolean,
)

val LocalCloudStreamColors = staticCompositionLocalOf {
    buildCloudStreamColors(DesktopThemeMode.Dark, DesktopAccentColor.NORMAL)
}

fun buildCloudStreamColors(mode: DesktopThemeMode, accent: DesktopAccentColor): CloudStreamExtraColors {
    val primary = accent.color
    return when (mode) {
        DesktopThemeMode.Dark -> CloudStreamExtraColors(
            background = Color(0xFF111111),
            surfaceVariant = Color(0xFF2B2C30),
            surface = Color(0xFF1C1C20),
            surfaceContainer = Color(0xFF161616),
            onBackground = Color(0xFFE9EAEE),
            onSurfaceVariant = Color(0xFF9BA0A4),
            icon = Color(0xFF9BA0A6),
            primary = primary,
            ongoing = Color(0xFFF53B66),
            dubBg = Color(0xFF3B65F5),
            dubText = Color(0xFFFFFFFF),
            subBg = Color(0xFFF53B66),
            subText = Color(0xFFFFFFFF),
            qualityBg = Color(0xFF3700B3),
            qualityText = Color(0xFFBEC8FF),
            isLight = false,
        )
        DesktopThemeMode.Amoled -> buildCloudStreamColors(DesktopThemeMode.Dark, accent).copy(
            background = Color(0xFF000000),
            surface = Color(0xFF0E0E10),
            surfaceContainer = Color(0xFF0A0A0C),
        )
        DesktopThemeMode.Dracula -> CloudStreamExtraColors(
            background = Color(0xFF282A36),
            surfaceVariant = Color(0xFF414450),
            surface = Color(0xFF44475A),
            surfaceContainer = Color(0xFF373844),
            onBackground = Color(0xFFF8F8F2),
            onSurfaceVariant = Color(0xFF8BE9FD),
            icon = Color(0xFF6272A4),
            primary = primary,
            ongoing = Color(0xFFFF79C6),
            dubBg = Color(0xFF6272A4),
            dubText = Color(0xFFF8F8F2),
            subBg = Color(0xFFFF5555),
            subText = Color(0xFFF8F8F2),
            qualityBg = Color(0xFFBD93F9),
            qualityText = Color(0xFF282A36),
            isLight = false,
        )
        DesktopThemeMode.SilentBlue -> CloudStreamExtraColors(
            background = Color(0xFF151A30),
            surfaceVariant = Color(0xFF282F49),
            surface = Color(0xFF222A45),
            surfaceContainer = Color(0xFF1B223B),
            onBackground = Color(0xFFE0E1F3),
            onSurfaceVariant = Color(0xFF7B83B0),
            icon = Color(0xFF7B83B0),
            primary = primary,
            ongoing = Color(0xFFF53B66),
            dubBg = Color(0xFF3B65F5),
            dubText = Color(0xFFFFFFFF),
            subBg = Color(0xFFF53B66),
            subText = Color(0xFFFFFFFF),
            qualityBg = Color(0xFF3700B3),
            qualityText = Color(0xFFBEC8FF),
            isLight = false,
        )
        DesktopThemeMode.Light -> CloudStreamExtraColors(
            background = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFE6E6E9),
            surface = Color(0xFFF1F1F4),
            surfaceContainer = Color(0xFFEEEEEE),
            onBackground = Color(0xFF202125),
            onSurfaceVariant = Color(0xFF5F6267),
            icon = Color(0xFF5F6267),
            primary = primary,
            ongoing = Color(0xFFF53B66),
            dubBg = Color(0xFF3B65F5),
            dubText = Color(0xFFFFFFFF),
            subBg = Color(0xFFF53B66),
            subText = Color(0xFFFFFFFF),
            qualityBg = Color(0xFF3700B3),
            qualityText = Color(0xFFFFFFFF),
            isLight = true,
        )
    }
}

@Composable
fun CloudStreamDesktopTheme(
    mode: DesktopThemeMode = DesktopThemeMode.Dark,
    accent: DesktopAccentColor = DesktopAccentColor.NORMAL,
    content: @Composable () -> Unit,
) {
    val cs = buildCloudStreamColors(mode, accent)
    val onPrim = if (accent == DesktopAccentColor.WHITE || accent == DesktopAccentColor.BANANA || accent == DesktopAccentColor.GREEN_APPLE) {
        Color.Black
    } else Color.White

    val m3Scheme = if (cs.isLight) {
        lightColorScheme(
            primary = cs.primary,
            onPrimary = onPrim,
            background = cs.background,
            surface = cs.surface,
            surfaceVariant = cs.surfaceVariant,
            surfaceContainer = cs.surfaceContainer,
            onBackground = cs.onBackground,
            onSurface = cs.onBackground,
            onSurfaceVariant = cs.onSurfaceVariant,
        )
    } else {
        darkColorScheme(
            primary = cs.primary,
            onPrimary = onPrim,
            background = cs.background,
            surface = cs.surface,
            surfaceVariant = cs.surfaceVariant,
            surfaceContainer = cs.surfaceContainer,
            onBackground = cs.onBackground,
            onSurface = cs.onBackground,
            onSurfaceVariant = cs.onSurfaceVariant,
        )
    }

    CompositionLocalProvider(LocalCloudStreamColors provides cs) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = Typography(),
            content = content,
        )
    }
}

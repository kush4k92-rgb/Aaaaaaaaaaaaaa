package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class VivaSemanticColors(
    val success: Color = VivaSuccess,
    val successContainer: Color = VivaSuccessContainer,
    val warning: Color = VivaWarning,
    val warningContainer: Color = VivaWarningContainer,
    val error: Color = VivaError,
    val errorContainer: Color = VivaErrorContainer,
    val neutral: Color = VivaNeutral,
    val neutralContainer: Color = VivaNeutralContainer,
    val textSecondary: Color = VivaTextSecondary,
    val textTertiary: Color = VivaTextTertiary,
    val borderSubtle: Color = VivaOutlineVariant,
    val borderStrong: Color = VivaOutline,
)

val LocalVivaColors = staticCompositionLocalOf { VivaSemanticColors() }

private val VivaDarkColorScheme = darkColorScheme(
    primary = VivaCyan,
    onPrimary = VivaOnCyan,
    primaryContainer = VivaCyanContainer,
    onPrimaryContainer = VivaOnCyanContainer,
    secondary = VivaTextSecondary,
    onSecondary = VivaBackground,
    secondaryContainer = VivaSurfaceHigh,
    onSecondaryContainer = VivaTextPrimary,
    tertiary = VivaWarning,
    onTertiary = VivaBackground,
    background = VivaBackground,
    onBackground = VivaTextPrimary,
    surface = VivaBackground,
    onSurface = VivaTextPrimary,
    surfaceVariant = VivaSurface,
    onSurfaceVariant = VivaTextSecondary,
    surfaceContainerLowest = VivaSurfaceLowest,
    surfaceContainerLow = VivaSurfaceLow,
    surfaceContainer = VivaSurface,
    surfaceContainerHigh = VivaSurfaceHigh,
    surfaceContainerHighest = VivaSurfaceHighest,
    outline = VivaOutline,
    outlineVariant = VivaOutlineVariant,
    error = VivaError,
    onError = Color.White,
    errorContainer = VivaErrorContainer,
    onErrorContainer = VivaError,
)

val VivaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun VivaTheme(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalVivaColors provides VivaSemanticColors()) {
        MaterialTheme(
            colorScheme = VivaDarkColorScheme,
            typography = VivaTypography,
            shapes = VivaShapes,
            content = content,
        )
    }
}

object VivaThemeDefaults {
    val semantic: VivaSemanticColors
        @Composable get() = LocalVivaColors.current
}

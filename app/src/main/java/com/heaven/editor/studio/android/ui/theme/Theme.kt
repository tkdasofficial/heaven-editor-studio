package com.heaven.editor.studio.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.DensityMode
import com.heaven.editor.studio.android.domain.model.ThemeMode

data class StudioMetrics(
    val density: DensityMode = DensityMode.COMFORTABLE,
    val largerTouchTargets: Boolean = false,
    val reducedMotion: Boolean = false,
    val highContrast: Boolean = false,
    val alwaysShowIconLabels: Boolean = false,
    val minTouchTarget: Dp = 48.dp,
    val panelPadding: Dp = 8.dp,
    val itemSpacing: Dp = 6.dp
)

@Immutable
data class StudioColors(
    val isDark: Boolean,
    val backdrop: Color,
    val viewportBg: Color,
    val panelBg: Color,
    val panelElevated: Color,
    val cardBg: Color,
    val hairlineBorder: Color,
    val strongBorder: Color,
    val buttonIdleFill: Color,
    val buttonIdleBorder: Color,
    val buttonIdleLabel: Color,
    val buttonHoverFill: Color,
    val buttonHoverBorder: Color,
    val activeFill: Color,
    val onActiveFill: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val textDisabled: Color,
    val selectionPrimary: Color,
    val selectionSecondary: Color,
    val selectionContrast: Color,
    val info: Color,
    val success: Color,
    val warning: Color,
    val danger: Color
)

private val DarkStudioColors = StudioColors(
    isDark = true,
    backdrop = StudioWorkspaceBackdrop,
    viewportBg = StudioViewportBg,
    panelBg = StudioSurfaceNearBlack,
    panelElevated = StudioPanelCharcoal,
    cardBg = StudioSecondaryPanelDark,
    hairlineBorder = StudioHairlineBorder,
    strongBorder = StudioBorderMediumDark,
    buttonIdleFill = StudioButtonIdleFill,
    buttonIdleBorder = StudioButtonIdleBorder,
    buttonIdleLabel = StudioButtonIdleLabel,
    buttonHoverFill = StudioButtonHoverFill,
    buttonHoverBorder = StudioButtonHoverBorder,
    activeFill = StudioPureWhite,
    onActiveFill = StudioSelectedOnWhite,
    textPrimary = StudioTextPrimary,
    textSecondary = StudioTextSecondaryBalanced,
    textMuted = StudioTextMutedDark,
    textDisabled = StudioDisabledBalanced,
    selectionPrimary = StudioSelectionPrimary,
    selectionSecondary = StudioSelectionSecondary,
    selectionContrast = StudioSelectionContrast,
    info = StudioInfo,
    success = StudioSuccess,
    warning = StudioWarning,
    danger = StudioDanger
)

private val HighContrastDarkStudioColors = DarkStudioColors.copy(
    backdrop = StudioPureBlack,
    panelBg = StudioPureBlack,
    panelElevated = StudioSurfaceNearBlack,
    cardBg = StudioSurfacePanelDark,
    hairlineBorder = Color(0xFF52525A),
    strongBorder = StudioPureWhite,
    buttonIdleBorder = Color(0xFF707078),
    buttonHoverBorder = StudioPureWhite,
    textPrimary = StudioPureWhite,
    textSecondary = Color(0xFFE0E0E6)
)

private val LightStudioColors = StudioColors(
    isDark = false,
    backdrop = StudioBgLight,
    viewportBg = Color(0xFFE2E4E9),
    panelBg = StudioSurfacePanelLight,
    panelElevated = StudioSurfaceLight,
    cardBg = StudioSecondaryPanelLight,
    hairlineBorder = StudioBorderLight,
    strongBorder = StudioBorderMediumLight,
    buttonIdleFill = StudioButtonIdleFillLight,
    buttonIdleBorder = StudioButtonIdleBorderLight,
    buttonIdleLabel = StudioButtonIdleLabelLight,
    buttonHoverFill = StudioButtonHoverFillLight,
    buttonHoverBorder = StudioButtonHoverBorderLight,
    activeFill = StudioTextPrimaryLight,
    onActiveFill = StudioSurfaceLight,
    textPrimary = StudioTextPrimaryLight,
    textSecondary = StudioTextSecondaryLight,
    textMuted = StudioTextMutedLight,
    textDisabled = StudioDisabledLight,
    selectionPrimary = Color(0xFFD97706),
    selectionSecondary = Color(0xFF0284C7),
    selectionContrast = StudioSurfaceLight,
    info = Color(0xFF2563EB),
    success = Color(0xFF16A34A),
    warning = Color(0xFFD97706),
    danger = Color(0xFFDC2626)
)

private val HighContrastLightStudioColors = LightStudioColors.copy(
    backdrop = Color.White,
    panelBg = Color.White,
    panelElevated = Color.White,
    hairlineBorder = Color(0xFF52525B),
    strongBorder = Color.Black,
    buttonIdleBorder = Color(0xFF3F3F46),
    buttonHoverBorder = Color.Black,
    textPrimary = Color.Black,
    textSecondary = Color(0xFF27272A)
)

val LocalStudioMetrics = staticCompositionLocalOf { StudioMetrics() }
val LocalStudioColors = staticCompositionLocalOf { DarkStudioColors }

private val StudioDarkColorScheme = darkColorScheme(
    primary = StudioPureWhite,
    onPrimary = StudioSelectedOnWhite,
    primaryContainer = StudioSelectedTintFill,
    onPrimaryContainer = StudioPureWhite,
    secondary = StudioButtonIdleLabel,
    onSecondary = StudioSelectedOnWhite,
    secondaryContainer = StudioSelectedTintFill,
    onSecondaryContainer = StudioTextPrimary,
    tertiary = StudioSelectionPrimary,
    onTertiary = StudioSelectedOnWhite,
    background = StudioWorkspaceBackdrop,
    onBackground = StudioTextPrimary,
    surface = StudioPanelCharcoal,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioButtonIdleFill,
    onSurfaceVariant = StudioTextSecondaryBalanced,
    surfaceContainerLowest = StudioViewportBg,
    surfaceContainerLow = StudioPanelCharcoal,
    surfaceContainer = StudioButtonIdleFill,
    surfaceContainerHigh = StudioButtonHoverFill,
    outline = StudioButtonHoverBorder,
    outlineVariant = StudioHairlineBorder,
    error = StudioDanger,
    onError = StudioPureWhite
)

private val StudioHighContrastDarkColorScheme = StudioDarkColorScheme.copy(
    background = StudioPureBlack,
    surface = StudioPureBlack,
    surfaceVariant = StudioSurfaceNearBlack,
    surfaceContainer = StudioSurfaceNearBlack,
    surfaceContainerHigh = StudioSurfacePanelDark,
    onBackground = StudioPureWhite,
    onSurface = StudioPureWhite,
    onSurfaceVariant = Color(0xFFE0E0E6),
    outline = StudioPureWhite,
    outlineVariant = Color(0xFF52525A),
    primary = StudioPureWhite,
    onPrimary = StudioPureBlack,
    primaryContainer = StudioButtonHoverFill,
    onPrimaryContainer = StudioPureWhite,
    secondaryContainer = StudioButtonHoverFill,
    onSecondaryContainer = StudioPureWhite
)

private val StudioLightColorScheme = lightColorScheme(
    primary = StudioTextPrimaryLight,
    onPrimary = StudioSurfaceLight,
    primaryContainer = StudioSurfaceHighLight,
    onPrimaryContainer = StudioTextPrimaryLight,
    secondary = StudioButtonIdleLabelLight,
    onSecondary = StudioSurfaceLight,
    secondaryContainer = StudioSurfaceHighLight,
    onSecondaryContainer = StudioTextPrimaryLight,
    tertiary = Color(0xFFD97706),
    onTertiary = StudioSurfaceLight,
    background = StudioBgLight,
    onBackground = StudioTextPrimaryLight,
    surface = StudioSurfaceLight,
    onSurface = StudioTextPrimaryLight,
    surfaceVariant = StudioSurfaceElevatedLight,
    onSurfaceVariant = StudioTextSecondaryLight,
    surfaceContainerLowest = StudioSurfaceLight,
    surfaceContainerLow = StudioSurfacePanelLight,
    surfaceContainer = StudioButtonIdleFillLight,
    surfaceContainerHigh = StudioButtonHoverFillLight,
    outline = StudioButtonHoverBorderLight,
    outlineVariant = StudioBorderLight,
    error = StudioDanger,
    onError = StudioPureWhite
)

private val StudioHighContrastLightColorScheme = StudioLightColorScheme.copy(
    background = Color.White,
    surface = Color.White,
    onBackground = Color.Black,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF27272A),
    outline = Color.Black,
    primaryContainer = StudioButtonHoverFillLight,
    onPrimaryContainer = Color.Black,
    secondaryContainer = StudioButtonHoverFillLight,
    onSecondaryContainer = Color.Black
)

private val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(14.dp)
)

@Composable
fun HeavenStudioTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    uiScale: Float = 1.0f,
    densityMode: DensityMode = DensityMode.COMFORTABLE,
    largerTouchTargets: Boolean = false,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
    alwaysShowIconLabels: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = when {
        isDark && highContrast -> StudioHighContrastDarkColorScheme
        isDark -> StudioDarkColorScheme
        highContrast -> StudioHighContrastLightColorScheme
        else -> StudioLightColorScheme
    }
    val studioColors = when {
        isDark && highContrast -> HighContrastDarkStudioColors
        isDark -> DarkStudioColors
        highContrast -> HighContrastLightStudioColors
        else -> LightStudioColors
    }
    val metrics = StudioMetrics(
        density = densityMode,
        largerTouchTargets = largerTouchTargets,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
        alwaysShowIconLabels = alwaysShowIconLabels,
        minTouchTarget = if (largerTouchTargets) 52.dp else 44.dp,
        panelPadding = if (densityMode == DensityMode.COMPACT) 6.dp else 8.dp,
        itemSpacing = if (densityMode == DensityMode.COMPACT) 4.dp else 6.dp
    )
    CompositionLocalProvider(
        LocalStudioMetrics provides metrics,
        LocalStudioColors provides studioColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = buildStudioTypography(uiScale),
            shapes = StudioShapes,
            content = content
        )
    }
}

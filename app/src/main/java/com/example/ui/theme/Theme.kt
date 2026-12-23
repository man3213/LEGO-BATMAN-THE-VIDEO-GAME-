package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val GothamColorScheme = darkColorScheme(
    primary = GothamGold,
    onPrimary = GothamOnGold,
    primaryContainer = GothamGoldContainer,
    onPrimaryContainer = GothamGold,
    secondary = StatusInfo,
    onSecondary = GothamMidnight,
    secondaryContainer = GothamSurfaceBright,
    onSecondaryContainer = GothamTextPrimary,
    tertiary = GothamGoldDeep,
    onTertiary = GothamOnGold,
    background = GothamMidnight,
    onBackground = GothamTextPrimary,
    surface = GothamSurface,
    onSurface = GothamTextPrimary,
    surfaceVariant = GothamSurfaceElevated,
    onSurfaceVariant = GothamTextSecondary,
    outline = GothamOutline,
    outlineVariant = GothamGoldBorder,
    error = StatusError,
    onError = GothamMidnight
)

@Composable
fun LegoBatmanPspTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = GothamColorScheme,
        typography = Typography,
        content = content
    )
}

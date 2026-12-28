package com.umv.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Night = darkColorScheme(
    primary = Color(0xFF9CE5C8),
    onPrimary = Color(0xFF06382A),
    primaryContainer = Color(0xFF174F40),
    onPrimaryContainer = Color(0xFFC0F7E2),
    background = Color(0xFF101819),
    onBackground = Color(0xFFE2EDEC),
    surface = Color(0xFF172021),
    surfaceVariant = Color(0xFF2B3B3A),
    onSurface = Color(0xFFE2EDEC),
    onSurfaceVariant = Color(0xFFBECFCD),
    outline = Color(0xFF7F9391),
)
private val Day = lightColorScheme(
    primary = Color(0xFF006B52),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC2F2DE),
    onPrimaryContainer = Color(0xFF00382A),
    background = Color(0xFFF5FAF8),
    onBackground = Color(0xFF172422),
    surface = Color(0xFFFCFFFD),
    onSurface = Color(0xFF172422),
    surfaceVariant = Color(0xFFE0EDE8),
    onSurfaceVariant = Color(0xFF3D504A),
    outline = Color(0xFF788983),
)

@Composable
fun VaultTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Night else Day, content = content)
}

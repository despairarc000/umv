package com.umv.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Ink, paper and lagoon. Semantic colors are paired for both themes, never used alone.
private val Night = darkColorScheme(
    primary = Color(0xFF89E9C9), onPrimary = Color(0xFF00382A),
    primaryContainer = Color(0xFF164E40), onPrimaryContainer = Color(0xFFC1FFE6),
    secondary = Color(0xFFA9C9EF), onSecondary = Color(0xFF102D46),
    secondaryContainer = Color(0xFF233F57), onSecondaryContainer = Color(0xFFD4E8FF),
    background = Color(0xFF101817), onBackground = Color(0xFFEDF5F1),
    surface = Color(0xFF141E1C), onSurface = Color(0xFFEDF5F1),
    surfaceVariant = Color(0xFF293A35), onSurfaceVariant = Color(0xFFC3D3CC),
    surfaceContainerLowest = Color(0xFF0C1412), surfaceContainerLow = Color(0xFF182420),
    surfaceContainer = Color(0xFF1D2A25), surfaceContainerHigh = Color(0xFF24322C),
    surfaceContainerHighest = Color(0xFF2D3C36),
    outline = Color(0xFF869990), outlineVariant = Color(0xFF3B4C45)
)
private val Day = lightColorScheme(
    primary = Color(0xFF006B50), onPrimary = Color.White,
    primaryContainer = Color(0xFFC1F5DC), onPrimaryContainer = Color(0xFF003A28),
    secondary = Color(0xFF315D83), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8E9FA), onSecondaryContainer = Color(0xFF142F47),
    background = Color(0xFFF4F8F5), onBackground = Color(0xFF15251E),
    surface = Color(0xFFFBFDFB), onSurface = Color(0xFF15251E),
    surfaceVariant = Color(0xFFE4EDE7), onSurfaceVariant = Color(0xFF405349),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF1F6F2),
    surfaceContainer = Color(0xFFEBF2EC), surfaceContainerHigh = Color(0xFFE4ECE6),
    surfaceContainerHighest = Color(0xFFDDE7DF),
    outline = Color(0xFF718379), outlineVariant = Color(0xFFC1CFC5)
)

private val VaultType = Typography(
    headlineMedium = TextStyle(fontSize = 31.sp, lineHeight = 38.sp, letterSpacing = (-0.7).sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, letterSpacing = (-0.3).sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.3.sp, fontWeight = FontWeight.Medium)
)
private val VaultShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)
)

internal fun vaultColorScheme(dark: Boolean): ColorScheme = if (dark) Night else Day

@Composable
fun VaultTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = vaultColorScheme(dark), typography = VaultType, shapes = VaultShapes, content = content)
}

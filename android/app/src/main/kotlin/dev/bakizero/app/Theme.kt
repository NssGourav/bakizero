package dev.bakizero.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// The red of a bahi-khata, the cloth-bound account book Indian shops keep. It marks the cover, the rules and money due.
private val Light = lightColorScheme(
    primary = Color(0xFFA3212B), onPrimary = Color.White,
    primaryContainer = Color(0xFFF8DEDF), onPrimaryContainer = Color(0xFF5E0C14),
    secondaryContainer = Color(0xFFF8DEDF), onSecondaryContainer = Color(0xFF5E0C14),
    background = Color.White, onBackground = Color(0xFF1D1718),
    surface = Color.White, onSurface = Color(0xFF1D1718), onSurfaceVariant = Color(0xFF685C5D),
    surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFF7F3F3), surfaceContainerHigh = Color(0xFFF1EBEB),
    outline = Color(0xFF8C7E7F), outlineVariant = Color(0xFFE6DCDC),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFFF9AA0), onPrimary = Color(0xFF4F0A11),
    primaryContainer = Color(0xFF6B1A22), onPrimaryContainer = Color(0xFFFFDADB),
    secondaryContainer = Color(0xFF6B1A22), onSecondaryContainer = Color(0xFFFFDADB),
    background = Color(0xFF161213), onBackground = Color(0xFFF0E6E6),
    surface = Color(0xFF161213), onSurface = Color(0xFFF0E6E6), onSurfaceVariant = Color(0xFFBDAFB0),
    surfaceContainerLow = Color(0xFF1E191A), surfaceContainer = Color(0xFF231D1E), surfaceContainerHigh = Color(0xFF2D2627),
    outline = Color(0xFF938586), outlineVariant = Color(0xFF3D3435),
)

/** Digits of equal width, so amounts line up down the page. */
private const val TABULAR = "tnum"
private val Type = Typography().let {
    it.copy(
        displayLarge = TextStyle(fontSize = 60.sp, lineHeight = 64.sp, fontWeight = FontWeight.Medium, letterSpacing = (-1.5).sp, fontFeatureSettings = TABULAR),
        headlineSmall = it.headlineSmall.copy(fontWeight = FontWeight.Medium),
        titleLarge = it.titleLarge.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = TABULAR),
        titleMedium = it.titleMedium.copy(fontSize = 17.sp, fontFeatureSettings = TABULAR),
        bodyLarge = it.bodyLarge.copy(letterSpacing = 0.sp),
    )
}

@Composable
fun BakiTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type, content = content)

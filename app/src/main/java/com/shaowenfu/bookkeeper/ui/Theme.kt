package com.shaowenfu.bookkeeper.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 品牌色：沉稳的绿（省下来的钱），警示用橙，不用大红 */
private val Light = lightColorScheme(
    primary = Color(0xFF1F8A5B), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6F0E2), onPrimaryContainer = Color(0xFF07301D),
    secondary = Color(0xFF4F6357), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2ECE5), onSecondaryContainer = Color(0xFF14201A),
    tertiary = Color(0xFFC8641B), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE4CF), onTertiaryContainer = Color(0xFF3D1C00),
    background = Color(0xFFF7F8F5), onBackground = Color(0xFF1B211D),
    surface = Color(0xFFF7F8F5), onSurface = Color(0xFF1B211D),
    surfaceVariant = Color(0xFFE6EAE4), onSurfaceVariant = Color(0xFF5A635C),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF0F2EE), surfaceContainerHigh = Color(0xFFEAEDE8), surfaceContainerHighest = Color(0xFFE4E8E2),
    outline = Color(0xFFA9B1AA), outlineVariant = Color(0xFFDCE1DB),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF5FCB9A), onPrimary = Color(0xFF00391F),
    primaryContainer = Color(0xFF0F5235), onPrimaryContainer = Color(0xFFBFEFD6),
    secondary = Color(0xFFB5CCBD), onSecondary = Color(0xFF21352A),
    secondaryContainer = Color(0xFF2B3A31), onSecondaryContainer = Color(0xFFD5E8DA),
    tertiary = Color(0xFFF2A65A), onTertiary = Color(0xFF4A2500),
    tertiaryContainer = Color(0xFF5E3410), onTertiaryContainer = Color(0xFFFFDCC0),
    background = Color(0xFF111512), onBackground = Color(0xFFE7E9E4),
    surface = Color(0xFF111512), onSurface = Color(0xFFE7E9E4),
    surfaceVariant = Color(0xFF2A302C), onSurfaceVariant = Color(0xFFA7B0A8),
    surfaceContainerLowest = Color(0xFF0C0F0D), surfaceContainerLow = Color(0xFF1A1F1B),
    surfaceContainer = Color(0xFF1D231F), surfaceContainerHigh = Color(0xFF252B27), surfaceContainerHighest = Color(0xFF2F3631),
    outline = Color(0xFF6E776F), outlineVariant = Color(0xFF333A35),
)

@Composable
fun BkTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

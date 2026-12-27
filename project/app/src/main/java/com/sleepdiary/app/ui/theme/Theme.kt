package com.sleepdiary.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF51499A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE7E4FF),
    onPrimaryContainer = Color(0xFF302866),
    secondary = Color(0xFF605F79),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8E8F7),
    onSecondaryContainer = Color(0xFF292746),
    background = Color(0xFFF6F6FC),
    onBackground = Color(0xFF20203B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF20203B),
    surfaceVariant = Color(0xFFEBEBF4),
    onSurfaceVariant = Color(0xFF585B73),
    outline = Color(0xFF73768E),
    outlineVariant = Color(0xFFD5D5E5),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFC4BCFF),
    onPrimary = Color(0xFF292358),
    primaryContainer = Color(0xFF403977),
    onPrimaryContainer = Color(0xFFE7E4FF),
    secondary = Color(0xFFC6C4E1),
    onSecondary = Color(0xFF29283B),
    secondaryContainer = Color(0xFF34344D),
    onSecondaryContainer = Color(0xFFE8E8F7),
    background = Color(0xFF12131F),
    onBackground = Color(0xFFECECFA),
    surface = Color(0xFF1D1F30),
    onSurface = Color(0xFFECECFA),
    surfaceVariant = Color(0xFF313347),
    onSurfaceVariant = Color(0xFFD5D5E5),
    outline = Color(0xFF9292A9),
    outlineVariant = Color(0xFF46485C),
)

@Composable
fun SleepDiaryTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}

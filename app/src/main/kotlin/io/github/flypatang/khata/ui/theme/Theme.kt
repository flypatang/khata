package io.github.flypatang.khata.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B5E4B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFBFEBDC),
    onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF4A6358),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCDE8DB),
    onSecondaryContainer = Color(0xFF06201A),
    tertiary = Color(0xFF3D6373),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC1E8FB),
    onTertiaryContainer = Color(0xFF001F2A),
    background = Color(0xFFFBF8F3),
    onBackground = Color(0xFF1C1B17),
    surface = Color(0xFFFBF8F3),
    onSurface = Color(0xFF1C1B17),
    surfaceVariant = Color(0xFFDDE5DF),
    onSurfaceVariant = Color(0xFF404943),
    surfaceContainer = Color(0xFFF2EFE9),
    surfaceContainerHigh = Color(0xFFECE9E3),
    outline = Color(0xFF707973),
    outlineVariant = Color(0xFFC0C9C2),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FD5BD),
    onPrimary = Color(0xFF003829),
    primaryContainer = Color(0xFF0B5140),
    onPrimaryContainer = Color(0xFFAEF1D8),
    secondary = Color(0xFFB1CCBF),
    onSecondary = Color(0xFF1C3529),
    secondaryContainer = Color(0xFF334B40),
    onSecondaryContainer = Color(0xFFCDE8DB),
    tertiary = Color(0xFFA5CCDF),
    onTertiary = Color(0xFF073544),
    tertiaryContainer = Color(0xFF244C5C),
    onTertiaryContainer = Color(0xFFC1E8FB),
    background = Color(0xFF101413),
    onBackground = Color(0xFFE0E3DF),
    surface = Color(0xFF101413),
    onSurface = Color(0xFFE0E3DF),
    surfaceVariant = Color(0xFF404943),
    onSurfaceVariant = Color(0xFFC0C9C2),
    surfaceContainer = Color(0xFF1C201E),
    surfaceContainerHigh = Color(0xFF262B29),
    outline = Color(0xFF8A938D),
    outlineVariant = Color(0xFF404943),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** Readable green on both the light and the dark background. */
val IncomeColor: Color = Color(0xFF2E7D4F)

/** Readable red on both the light and the dark background. */
val ExpenseColor: Color = Color(0xFFC62828)

@Composable
fun KhataTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}

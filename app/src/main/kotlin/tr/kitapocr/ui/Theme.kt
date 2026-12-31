package tr.kitapocr.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF85652F), onPrimary = Color.White, primaryContainer = Color(0xFFE9DDC6), onPrimaryContainer = Color(0xFF231E17),
    secondary = Color(0xFF6F675B), onSecondary = Color.White, secondaryContainer = Color(0xFFE9DDC6), onSecondaryContainer = Color(0xFF231E17),
    background = Color(0xFFFAF7F1), surface = Color(0xFFFAF7F1), surfaceVariant = Color(0xFFF1ECE2), surfaceContainer = Color(0xFFF1ECE2), surfaceContainerHigh = Color(0xFFF1ECE2), outlineVariant = Color(0xFFDDD3C1), error = Color(0xFFBA1A1A),
)

/** AMOLED uyumlu koyu tema: arka plan saf siyah. */
private val Dark = darkColorScheme(
    primary = Color(0xFFDDBB80), onPrimary = Color(0xFF2B1F08), primaryContainer = Color(0xFF3A3123), onPrimaryContainer = Color(0xFFEDE6DA),
    secondary = Color(0xFFDDBB80), onSecondary = Color(0xFF2B1F08), secondaryContainer = Color(0xFF3A3123), onSecondaryContainer = Color(0xFFEDE6DA),
    background = Color.Black, surface = Color.Black, surfaceVariant = Color(0xFF1B1B1D), surfaceContainer = Color(0xFF0F0F10),
    surfaceContainerHigh = Color(0xFF161618), error = Color(0xFFFFB4AB),
)

@Composable
fun KitapOcrTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

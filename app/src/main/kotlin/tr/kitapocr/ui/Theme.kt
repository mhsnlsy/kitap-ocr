package tr.kitapocr.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF8C4A2F), onPrimary = Color.White, primaryContainer = Color(0xFFFFDBCB), onPrimaryContainer = Color(0xFF331100),
    secondary = Color(0xFF1F2A44), onSecondary = Color.White, secondaryContainer = Color(0xFFDCE2F8), onSecondaryContainer = Color(0xFF0A1530),
    background = Color(0xFFFFF8F4), surface = Color(0xFFFFF8F4), surfaceVariant = Color(0xFFF2E4DC), error = Color(0xFFBA1A1A),
)

/** AMOLED uyumlu koyu tema: arka plan saf siyah. */
private val Dark = darkColorScheme(
    primary = Color(0xFFE8A885), onPrimary = Color(0xFF3B1A08), primaryContainer = Color(0xFF5C3320), onPrimaryContainer = Color(0xFFFFDBCB),
    secondary = Color(0xFFB4C3EE), onSecondary = Color(0xFF1B2A4F), secondaryContainer = Color(0xFF2C3A60), onSecondaryContainer = Color(0xFFDCE2F8),
    background = Color.Black, surface = Color.Black, surfaceVariant = Color(0xFF1B1B1D), surfaceContainer = Color(0xFF0F0F10),
    surfaceContainerHigh = Color(0xFF161618), error = Color(0xFFFFB4AB),
)

@Composable
fun KitapOcrTheme(mode: Int, content: @Composable () -> Unit) {
    val dark = when (mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

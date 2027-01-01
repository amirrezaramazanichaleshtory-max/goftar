package app.goftar.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import app.goftar.R
import app.goftar.data.ThemeMode

val Vazirmatn = FontFamily(
    Font(R.font.vazirmatn_regular, FontWeight.Normal),
    Font(R.font.vazirmatn_medium, FontWeight.Medium),
    Font(R.font.vazirmatn_bold, FontWeight.Bold),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF4FC7A6), onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF1F6F5C), onPrimaryContainer = Color(0xFFD6F5EA),
    secondary = Color(0xFFE8C77A), onSecondary = Color(0xFF3E2E00),
    background = Color(0xFF0F1A17), onBackground = Color(0xFFE3ECE8),
    surface = Color(0xFF0F1A17), onSurface = Color(0xFFE3ECE8),
    surfaceVariant = Color(0xFF1C2A26), onSurfaceVariant = Color(0xFFB9CAC3),
    surfaceContainer = Color(0xFF16231F), surfaceContainerHigh = Color(0xFF1D2C28),
    error = Color(0xFFFF8A80),
)

private val Light = lightColorScheme(
    primary = Color(0xFF1F6F5C), onPrimary = Color.White,
    primaryContainer = Color(0xFFBDEBDC), onPrimaryContainer = Color(0xFF002019),
    secondary = Color(0xFF8A6A12),
    background = Color(0xFFF7F4EC), onBackground = Color(0xFF17201D),
    surface = Color(0xFFF7F4EC), onSurface = Color(0xFF17201D),
    surfaceVariant = Color(0xFFE5E3D9), onSurfaceVariant = Color(0xFF45504B),
    surfaceContainer = Color(0xFFEFECE2), surfaceContainerHigh = Color(0xFFE8E5DA),
)

private fun t(size: Int, w: FontWeight = FontWeight.Normal, lh: Int = (size * 1.5).toInt()) =
    TextStyle(fontFamily = Vazirmatn, fontSize = size.sp, fontWeight = w, lineHeight = lh.sp)

private val Type = Typography(
    displaySmall = t(32, FontWeight.Bold), headlineMedium = t(26, FontWeight.Bold), headlineSmall = t(22, FontWeight.Bold),
    titleLarge = t(20, FontWeight.Bold), titleMedium = t(16, FontWeight.Medium), titleSmall = t(14, FontWeight.Medium),
    bodyLarge = t(16), bodyMedium = t(14), bodySmall = t(12),
    labelLarge = t(14, FontWeight.Medium), labelMedium = t(12, FontWeight.Medium), labelSmall = t(11, FontWeight.Medium),
)

@Composable
fun GoftarTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.DARK -> true; ThemeMode.LIGHT -> false; ThemeMode.SYSTEM -> isSystemInDarkTheme() }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
    }
}

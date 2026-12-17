package com.vals34.magic.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.vals34.magic.R

val Gold = Color(0xFFE6B450)
val Ok = Color(0xFF4CAF50)
val Warn = Color(0xFFFF9800)
val Bad = Color(0xFFE53935)

/** Caveat (Google Fonts, OFL-1.1) : aperçu des textes « écrits à la main ». */
val Handwriting = FontFamily(Font(R.font.caveat))

private val Magic = darkColorScheme(
    primary = Gold,
    onPrimary = Color(0xFF1A1300),
    secondary = Color(0xFF9FA8DA),
    background = Color(0xFF121212),
    surface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFF2A2A2D),
)

/** Thème émetteur « discret » : noir pur, contrastes réduits, pour un écran qui ne se remarque pas. */
private val Dim = darkColorScheme(
    primary = Color(0xFF8A7A55),
    onPrimary = Color.Black,
    secondary = Color(0xFF555A66),
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color(0xFF111111),
    onBackground = Color(0xFF8C8C8C),
    onSurface = Color(0xFF8C8C8C),
    onSurfaceVariant = Color(0xFF6E6E6E),
)

@Composable
fun MagicTheme(dim: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dim) Dim else Magic, content = content)
}

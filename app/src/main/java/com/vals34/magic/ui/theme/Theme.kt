package com.vals34.magic.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.vals34.magic.R

// Couleurs d'accent legacy, conservées pour la rétrocompatibilité :
// valeurs issues du registre Operator du nouveau système de design.
val Gold = Color(0xFF79D6CC) // Operator.primary
val Ok = Color(0xFF83D8A1) // Operator status ok
val Warn = Color(0xFFF1C477) // Operator status warning
val Bad = Color(0xFFFFB4AB) // Operator status danger

/** Caveat (Google Fonts, OFL-1.1) : aperçu des textes « écrits à la main ». Réservé au rendu vidéo. */
val Handwriting = FontFamily(Font(R.font.caveat))

/**
 * Registre par défaut des [LocalRegister] et [LocalStatusColors] : `Gallery` (comme spécifié dans
 * DESIGN.md §8). À noter : l'API historique [MagicTheme] sans argument applique, elle, le registre
 * `Operator` (`dim = false`). Les deux valeurs coexistent volontairement ; tout contenu Thème doit
 * passer par une overload de [MagicTheme] pour obtenir le registre voulu.
 */
val LocalRegister = staticCompositionLocalOf {
    Register.Gallery
}

val LocalStatusColors = staticCompositionLocalOf {
    MagicColors.galleryStatus
}

/**
 * Thème Compose selon le registre de design ([Register.Gallery], [Register.Operator], [Register.Dim]).
 *
 * L'argument [dim] conserve l'API historique : `dim = true` applique le registre [Register.Dim]
 * (émetteur « discret », noir pur, contrastes réduits), `dim = false` (défaut) le registre
 * [Register.Operator]. Préférer l'overload [MagicTheme] avec [Register] directement.
 */
@Composable
fun MagicTheme(dim: Boolean = false, content: @Composable () -> Unit) {
    MagicTheme(register = if (dim) Register.Dim else Register.Operator, content = content)
}

@Composable
fun MagicTheme(register: Register, content: @Composable () -> Unit) {
    val colors = when (register) {
        Register.Gallery -> GalleryColors
        Register.Operator -> OperatorColors
        Register.Dim -> DimColors
    }

    val status = when (register) {
        Register.Gallery -> MagicColors.galleryStatus
        Register.Operator -> MagicColors.operatorStatus
        Register.Dim -> MagicColors.dimStatus
    }

    CompositionLocalProvider(
        LocalRegister provides register,
        LocalStatusColors provides status
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = MagicTypography,
            shapes = MagicShapes,
            content = content
        )
    }
}
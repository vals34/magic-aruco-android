# Magic ArUco — Système de design

## 1. Direction artistique

- **Gallery** : une galerie Android ordinaire, familière, sans personnalité de marque.
- **Operator** : un outil de production audiovisuelle, précis, calme et structuré.
- **Dim** : une télécommande discrète, utilisable dans l'obscurité.
- La préparation privilégie la compréhension ; le spectacle privilégie la discrétion.
- Une seule couleur d'accent dominante par registre.
- Aucun dégradé décoratif, effet lumineux, texture ou animation ornementale.
- Les états sont exprimés par un libellé, une forme et une couleur.
- Les transitions confirment une action ; elles ne cherchent jamais à attirer le regard.

## 2. Attribution des registres

| Écran | Registre | Règle |
|---|---|---|
| Galerie d'accueil | `Gallery` | Titre « Galerie », grille de médias |
| Lecteur vidéo | `Gallery` | Contrôles Android ordinaires, fond noir |
| Préparation guidée | `Operator` | Navigation structurée par étapes |
| Marqueurs, import, analyse | `Operator` | Informations techniques explicites |
| Emplacements, appairage | `Operator` | Actions et validations visibles |
| Vérification, réglages | `Operator` | États détaillés et corrections |
| Émetteur | `Dim` | Commandes larges, luminance réduite |

Le registre est déterminé par la destination de navigation, jamais par le thème système.

Dans `Gallery`, aucun composant ne doit révéler le nom du produit, la liaison, les marqueurs ou la nature de la vidéo. Cela inclut les messages transitoires, descriptions d'accessibilité, dialogues et écrans vides.

Désactiver les couleurs dynamiques Material You dans les trois registres.

## 3. Couleurs

### 3.1 Principes

| Registre | Fond | Texte principal | Accent | Intention |
|---|---|---|---|---|
| `Gallery` | `#121212` | `#E6E6E6` | `#A8C7FA` | Android courant |
| `Operator` | `#101010` | `#F0F0F0` | `#79D6CC` | Turquoise technique |
| `Dim` | `#050505` | `#888888` | `#909090` | Gris à faible luminance |

Contrastes calculés selon WCAG, sur couleurs opaques sRGB, arrondis à deux décimales.

- **Gallery — contraste texte/fond = 15,01:1**
- **Operator — contraste texte/fond = 16,70:1**
- **Dim — contraste texte/fond = 5,75:1**

Dans `Dim`, la discrétion repose sur la luminance absolue, pas sur un texte illisible. Ne pas appliquer d'alpha supplémentaire aux textes essentiels.

### 3.2 Couleurs sémantiques

Ces couleurs servent aux textes d'état, icônes et indicateurs sur les surfaces du registre. Elles ne servent pas de grands aplats.

| Token | Gallery | Operator | Dim |
|---|---|---|---|
| `ok` | `#8FD69B` | `#83D8A1` | `#789A81` |
| `warning` | `#F5C36B` | `#F1C477` | `#A58D68` |
| `danger` | `#FFB4AB` | `#FFB4AB` | `#AA817D` |
| `info` | `#A8C7FA` | `#91C9F7` | `#8195A5` |
| `neutral` | `#C4C7C5` | `#B8C2C0` | `#828282` |

| État | Icône recommandée | Exemple |
|---|---|---|
| OK | Coche cerclée | « Analyse terminée » |
| Attention | Triangle | « Vérification nécessaire » |
| Danger | Point d'exclamation cerclé | « Vidéo inaccessible » |
| Information | i cerclé | « Analyse en cours » |
| Neutre | Cercle vide | « Non configuré » |

Utiliser des ressources vectorielles locales ou des icônes déjà disponibles dans le projet. Ne pas ajouter de bibliothèque d'icônes.

## 4. Implémentation Kotlin — couleurs

Fichier cible : `ui/theme/Color.kt`

Les fichiers Kotlin utilisent le même package `ui.theme`, à préfixer par le namespace existant du projet. Les rôles `surfaceContainer*` nécessitent une version de Material 3 qui les expose.

```kotlin
package ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

enum class Register {
    Gallery, Operator, Dim
}

@Immutable
data class StatusColors(
    val ok: Color,
    val warning: Color,
    val danger: Color,
    val info: Color,
    val neutral: Color
)

object MagicColors {
    val videoBlack = Color(0xFF000000)

    val galleryStatus = StatusColors(
        ok = Color(0xFF8FD69B),
        warning = Color(0xFFF5C36B),
        danger = Color(0xFFFFB4AB),
        info = Color(0xFFA8C7FA),
        neutral = Color(0xFFC4C7C5)
    )

    val operatorStatus = StatusColors(
        ok = Color(0xFF83D8A1),
        warning = Color(0xFFF1C477),
        danger = Color(0xFFFFB4AB),
        info = Color(0xFF91C9F7),
        neutral = Color(0xFFB8C2C0)
    )

    val dimStatus = StatusColors(
        ok = Color(0xFF789A81),
        warning = Color(0xFFA58D68),
        danger = Color(0xFFAA817D),
        info = Color(0xFF8195A5),
        neutral = Color(0xFF828282)
    )

    val dimRedSuit = Color(0xFFB18383)
    val dimBlackSuit = Color(0xFF969A9E)
}

val GalleryColors = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF084282),
    onPrimaryContainer = Color(0xFFD3E3FD),

    secondary = Color(0xFFC2C7CF),
    onSecondary = Color(0xFF2B3038),
    secondaryContainer = Color(0xFF414751),
    onSecondaryContainer = Color(0xFFDEE3EB),

    tertiary = Color(0xFFD6BDE4),
    onTertiary = Color(0xFF3B2948),
    tertiaryContainer = Color(0xFF523F60),
    onTertiaryContainer = Color(0xFFF2DAFF),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),

    background = Color(0xFF121212),
    onBackground = Color(0xFFE6E6E6),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFE6E6E6),
    surfaceVariant = Color(0xFF444746),
    onSurfaceVariant = Color(0xFFC4C7C5),

    surfaceDim = Color(0xFF121212),
    surfaceBright = Color(0xFF383838),
    surfaceContainerLowest = Color(0xFF0D0D0D),
    surfaceContainerLow = Color(0xFF1A1A1A),
    surfaceContainer = Color(0xFF202124),
    surfaceContainerHigh = Color(0xFF2B2C2F),
    surfaceContainerHighest = Color(0xFF35363A),

    outline = Color(0xFF919491),
    outlineVariant = Color(0xFF444746),
    scrim = Color(0xFF000000),
    surfaceTint = Color(0xFFA8C7FA),

    inverseSurface = Color(0xFFE6E6E6),
    inverseOnSurface = Color(0xFF303030),
    inversePrimary = Color(0xFF0B57D0)
)

val OperatorColors = darkColorScheme(
    primary = Color(0xFF79D6CC),
    onPrimary = Color(0xFF003732),
    primaryContainer = Color(0xFF124E49),
    onPrimaryContainer = Color(0xFFA2F2E8),

    secondary = Color(0xFFB2CCC8),
    onSecondary = Color(0xFF1D3532),
    secondaryContainer = Color(0xFF334B48),
    onSecondaryContainer = Color(0xFFCDE8E4),

    tertiary = Color(0xFFB6C9EE),
    onTertiary = Color(0xFF1E304D),
    tertiaryContainer = Color(0xFF354764),
    onTertiaryContainer = Color(0xFFD7E3FF),

    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF7D191B),
    onErrorContainer = Color(0xFFFFDAD6),

    background = Color(0xFF101010),
    onBackground = Color(0xFFF0F0F0),
    surface = Color(0xFF101010),
    onSurface = Color(0xFFF0F0F0),
    surfaceVariant = Color(0xFF34413F),
    onSurfaceVariant = Color(0xFFB8C2C0),

    surfaceDim = Color(0xFF101010),
    surfaceBright = Color(0xFF343A39),
    surfaceContainerLowest = Color(0xFF0B0C0C),
    surfaceContainerLow = Color(0xFF151817),
    surfaceContainer = Color(0xFF1B201F),
    surfaceContainerHigh = Color(0xFF232A29),
    surfaceContainerHighest = Color(0xFF2D3534),

    outline = Color(0xFF889390),
    outlineVariant = Color(0xFF3B4745),
    scrim = Color(0xFF000000),
    surfaceTint = Color(0xFF79D6CC),

    inverseSurface = Color(0xFFE0E3E1),
    inverseOnSurface = Color(0xFF202423),
    inversePrimary = Color(0xFF006B63)
)

val DimColors = darkColorScheme(
    primary = Color(0xFF909090),
    onPrimary = Color(0xFF080808),
    primaryContainer = Color(0xFF202020),
    onPrimaryContainer = Color(0xFF929292),

    secondary = Color(0xFF888888),
    onSecondary = Color(0xFF080808),
    secondaryContainer = Color(0xFF191919),
    onSecondaryContainer = Color(0xFF8D8D8D),

    tertiary = Color(0xFF8195A5),
    onTertiary = Color(0xFF080808),
    tertiaryContainer = Color(0xFF141C22),
    onTertiaryContainer = Color(0xFF91A3B1),

    error = Color(0xFFAA817D),
    onError = Color(0xFF100605),
    errorContainer = Color(0xFF241515),
    onErrorContainer = Color(0xFFB58C86),

    background = Color(0xFF050505),
    onBackground = Color(0xFF888888),
    surface = Color(0xFF050505),
    onSurface = Color(0xFF888888),
    surfaceVariant = Color(0xFF181818),
    onSurfaceVariant = Color(0xFF828282),

    surfaceDim = Color(0xFF050505),
    surfaceBright = Color(0xFF202020),
    surfaceContainerLowest = Color(0xFF030303),
    surfaceContainerLow = Color(0xFF090909),
    surfaceContainer = Color(0xFF101010),
    surfaceContainerHigh = Color(0xFF151515),
    surfaceContainerHighest = Color(0xFF181818),

    outline = Color(0xFF686868),
    outlineVariant = Color(0xFF303030),
    scrim = Color(0xFF000000),
    surfaceTint = Color(0xFF909090),

    inverseSurface = Color(0xFF202020),
    inverseOnSurface = Color(0xFF929292),
    inversePrimary = Color(0xFF9A9A9A)
)
```

### 4.1 Contrastes complémentaires — Dim

| Premier plan | Fond | Ratio |
|---|---|---:|
| `onSurface` | `surface` | 5,75:1 |
| `onSurfaceVariant` | `surface` | 5,30:1 |
| `onSurface` | `surfaceContainerHighest` | 5,01:1 |
| `onSurfaceVariant` | `surfaceContainerHighest` | 4,63:1 |
| `onPrimary` | `primary` | 6,27:1 |

Les ratios concernent le rendu numérique, indépendamment du réglage physique de luminosité. Les textes désactivés ne portent jamais seuls une information indispensable.

## 5. Typographie

Police : `FontFamily.SansSerif`, généralement Roboto sur Android. Chiffres techniques : `FontFamily.Monospace`.

Caveat est exclusivement réservée au moteur de rendu vidéo.

### 5.1 Échelle Material 3

Toutes les tailles, hauteurs de ligne et approches sont en `sp`.

| Style | Taille | Graisse | Ligne | Approche | Usage |
|---|---:|---:|---:|---:|---|
| `displayLarge` | 57 | 400 | 64 | −0,25 | Valeur exceptionnelle |
| `displayMedium` | 45 | 400 | 52 | 0 | Code agrandi |
| `displaySmall` | 36 | 400 | 44 | 0 | Valeur saisie |
| `headlineLarge` | 32 | 400 | 40 | 0 | Titre principal |
| `headlineMedium` | 28 | 400 | 36 | 0 | Titre d'étape |
| `headlineSmall` | 24 | 400 | 32 | 0 | Dialogue |
| `titleLarge` | 22 | 400 | 28 | 0 | Barre supérieure |
| `titleMedium` | 16 | 500 | 24 | 0,15 | Titre de carte |
| `titleSmall` | 14 | 500 | 20 | 0,1 | Sous-section |
| `bodyLarge` | 16 | 400 | 24 | 0,5 | Instructions |
| `bodyMedium` | 14 | 400 | 20 | 0,25 | Détails et aides |
| `bodySmall` | 12 | 400 | 16 | 0,4 | Métadonnées |
| `labelLarge` | 14 | 500 | 20 | 0,1 | Bouton standard |
| `labelMedium` | 12 | 500 | 16 | 0,5 | État compact |
| `labelSmall` | 11 | 500 | 16 | 0,5 | Légende secondaire |

### 5.2 Implémentation

Fichier cible : `ui/theme/Type.kt`

```kotlin
package ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun magicTextStyle(
    size: Int,
    lineHeight: Int,
    spacing: Float = 0f,
    weight: FontWeight = FontWeight.Normal
) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = spacing.sp
)

val MagicTypography = Typography(
    displayLarge = magicTextStyle(57, 64, -0.25f),
    displayMedium = magicTextStyle(45, 52),
    displaySmall = magicTextStyle(36, 44),

    headlineLarge = magicTextStyle(32, 40),
    headlineMedium = magicTextStyle(28, 36),
    headlineSmall = magicTextStyle(24, 32),

    titleLarge = magicTextStyle(22, 28),
    titleMedium = magicTextStyle(
        16, 24, 0.15f, FontWeight.Medium
    ),
    titleSmall = magicTextStyle(
        14, 20, 0.1f, FontWeight.Medium
    ),

    bodyLarge = magicTextStyle(16, 24, 0.5f),
    bodyMedium = magicTextStyle(14, 20, 0.25f),
    bodySmall = magicTextStyle(12, 16, 0.4f),

    labelLarge = magicTextStyle(
        14, 20, 0.1f, FontWeight.Medium
    ),
    labelMedium = magicTextStyle(
        12, 16, 0.5f, FontWeight.Medium
    ),
    labelSmall = magicTextStyle(
        11, 16, 0.5f, FontWeight.Medium
    )
)

object MagicTextStyles {
    val stateDigits = MagicTypography.headlineMedium.copy(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        letterSpacing = 1.sp
    )

    val button = MagicTypography.labelLarge.copy(
        fontWeight = FontWeight.SemiBold
    )

    val sendButton = MagicTypography.titleMedium.copy(
        fontWeight = FontWeight.SemiBold
    )

    val pairingCode = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 36.sp,
        lineHeight = 44.sp,
        letterSpacing = 4.sp
    )

    val keypadDigit = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = 0.sp
    )

    val cardRank = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp
    )
}
```

Ne pas forcer les majuscules. Respecter la taille de police système. À grande échelle typographique, agrandir les conteneurs et empiler les actions plutôt que tronquer les instructions.

## 6. Espacements et dimensions

Fichier cible : `ui/theme/Spacing.kt`

```kotlin
package ui.theme

import androidx.compose.ui.unit.dp

object MagicSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp
}

object MagicSize {
    val touchMin = 48.dp
    val keypadMin = 56.dp
    val sendMin = 72.dp
    val iconSmall = 16.dp
    val icon = 24.dp
    val iconLarge = 32.dp
    val border = 1.dp
    val selectedBorder = 2.dp
    val progress = 4.dp
    val galleryGap = 2.dp
}
```

| Espacement | Usage |
|---|---|
| 4 dp | Titre/détail, proximité immédiate |
| 8 dp | Icône/libellé, commandes voisines |
| 12 dp | Intérieur compact, grille de commandes |
| 16 dp | Marge standard et intérieur de carte |
| 24 dp | Séparation de sections |
| 32 dp | Début de groupe important |
| 48 dp | Respiration d'un écran vide |

### Règles de mise en page

- `Gallery` : grille bord à bord, gouttières de 2 dp, trois colonnes à 360 dp.
- `Operator` : marges horizontales de 16 dp, largeur de lecture maximale de 640 dp.
- `Dim` : marges de 12 dp, commandes espacées de 8 dp.
- Appliquer les insets système une seule fois par écran.
- Prévoir `imePadding()` sur les zones de saisie concernées.
- Utiliser `heightIn(min = …)` plutôt qu'une hauteur fixe pour les composants textuels.
- Ne jamais réduire une cible tactile sous 48 × 48 dp.

## 7. Formes et élévations

Fichier cible : `ui/theme/Shape.kt`

```kotlin
package ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val MagicShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

object MagicExtraShapes {
    val pill = RoundedCornerShape(50)
    val square = RoundedCornerShape(0.dp)
}
```

| Forme | Rayon | Application |
|---|---:|---|
| `extraSmall` | 4 dp | Indicateurs, petites vignettes |
| `small` | 8 dp | Touches, tuiles, progression |
| `medium` | 12 dp | Boutons Operator et Dim |
| `large` | 16 dp | Cartes et bannières |
| `extraLarge` | 24 dp | Dialogues et feuilles |
| `pill` | 50 % | Boutons Gallery, segmentation |
| `square` | 0 dp | Grille de médias et vidéo |

### Surfaces

| Niveau | Token | Usage |
|---|---|---|
| 0 | `surface` | Fond d'écran |
| 1 | `surfaceContainerLow` | Section secondaire |
| 2 | `surfaceContainer` | Carte, touche |
| 3 | `surfaceContainerHigh` | Commande active, feuille |
| 4 | `surfaceContainerHighest` | Sélection, zone focalisée |

- `shadowElevation = 0.dp` et `tonalElevation = 0.dp` par défaut.
- Utiliser les couleurs de surface explicites, sans accumulation de teinte.
- Bordure structurelle : 1 dp `outlineVariant`.
- Bordure interactive nécessaire à l'identification : 1 dp `outline`.
- Sélection : 2 dp `primary` et indicateur non chromatique.
- Incrustation vidéo : `MagicColors.videoBlack`, sans bord ni rayon.

## 8. Thème Compose

Fichier cible : `ui/theme/Theme.kt`

```kotlin
package ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalRegister = staticCompositionLocalOf {
    Register.Gallery
}

val LocalStatusColors = staticCompositionLocalOf {
    MagicColors.galleryStatus
}

@Composable
fun MagicTheme(
    register: Register,
    content: @Composable () -> Unit
) {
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
```

Utilisation dans les composants :

```kotlin
val colors = MaterialTheme.colorScheme
val status = LocalStatusColors.current
val register = LocalRegister.current
```

Les écrans ne contiennent aucun littéral `Color(...)`. Les couleurs supplémentaires passent par le package `ui.theme`.

## 9. Mouvement, haptique et discrétion

| Interaction | Gallery | Operator | Dim |
|---|---|---|---|
| Pression | Ripple M3 | Ripple M3 | Changement de surface local |
| Transition d'écran | 220 ms | 180 ms | 100 ms |
| Changement d'état | 150 ms | 150 ms | 80 ms |
| Succès | Aucun effet spécial | Coche | Coche et retour haptique |
| Erreur | Message standard | Message explicite | Message court et haptique |

Pour `Dim`, utiliser une couche de pression limitée à 8 % de `onSurface`, sans éclaircir l'écran entier. Aucun clignotement, aucune animation pulsée permanente.

### Retours haptiques de l'émetteur

| Événement | Motif indicatif |
|---|---|
| Sélection | 15 ms |
| Envoi accepté localement | 25 ms |
| Réception confirmée | 30 ms, pause 70 ms, 30 ms |
| Échec ou liaison perdue | 80 ms |

Utiliser les API Android disponibles à partir de l'API 26, respecter le réglage haptique de l'utilisateur et prévoir une désactivation dans les réglages. Les motifs personnalisés nécessitent la permission normale `VIBRATE`.

Ne jamais confirmer une réception distante à partir du seul départ d'un message.

Aucun son automatique. Ne pas modifier la luminosité globale du téléphone. Une éventuelle réduction de luminosité propre à la fenêtre de l'émetteur doit être facultative et restaurée en quittant l'écran.

## 10. Rédaction et contrôle avant livraison

| À éviter | À employer |
|---|---|
| « Prédiction magique prête ! » | « Vidéo prête » |
| « Oups ! » | « Échec de l'envoi » |
| « Tout est parfait » | « Vérifications terminées » |
| « GO » | « Envoyer » |
| « Refaire la magie » | « Réessayer » |

En `Gallery`, utiliser uniquement le vocabulaire d'une galerie : « Photos », « Vidéos », « Aujourd'hui », « Lecture », « Réessayer ».

### Critères de recette

- [ ] Aucun élément de marque en galerie ou dans le lecteur.
- [ ] Aucun écran blanc au lancement ou pendant une transition.
- [ ] Contraste AA vérifié sur les couples réellement utilisés.
- [ ] Aucune information d'état portée exclusivement par une couleur.
- [ ] Navigation testée à 360 dp et avec une taille de police à 200 %.
- [ ] Émetteur utilisable avec retours haptiques désactivés.
- [ ] Aucun son, vibration ou message technique sur le récepteur devant le public.
- [ ] Aucun téléchargement de police, ressource ou dépendance nouvelle.


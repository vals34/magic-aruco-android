# Magic ArUco — Bibliothèque de composants Compose

## 1. Contrats communs

Emplacement cible : `ui/components/`, un fichier Kotlin par composant.

Les signatures ci-dessous sont des contrats d'API, volontairement sans implémentation. Les composants sont sans état métier : l'écran fournit les valeurs et traite les événements.

### Types partagés

Fichier cible : `ui/components/ComponentTypes.kt`

```kotlin
package ui.components

enum class ActionState {
    Idle, Loading, Success, Error
}

enum class ButtonVariant {
    Primary, Secondary, Danger, Subtle
}

enum class ButtonSize {
    Standard, Send
}

enum class StatusKind {
    Info, Ok, Warning, Danger, Neutral
}

enum class LinkState {
    Connected, Searching, Lost, Sending, Ready, Error
}

enum class Suit {
    Hearts, Diamonds, Clubs, Spades
}

enum class CardRank(val label: String) {
    Ace("A"),
    Two("2"),
    Three("3"),
    Four("4"),
    Five("5"),
    Six("6"),
    Seven("7"),
    Eight("8"),
    Nine("9"),
    Ten("10"),
    Jack("V"),
    Queen("D"),
    King("R")
}

data class PlayingCard(
    val rank: CardRank,
    val suit: Suit
)

data class ModeOption(
    val id: String,
    val label: String
)
```

### Conventions de lecture

- `C` = `MaterialTheme.colorScheme`.
- `S` = `LocalStatusColors.current`.
- `T` = `MaterialTheme.typography`.
- `M` = `MagicTextStyles`.
- `S[kind]` désigne le token sémantique correspondant à `StatusKind`.
- Dimensions indiquées en dp, sauf typographie en sp.
- Largeur de référence : 360 dp, soit 328 dp utiles en `Operator` et 336 dp en `Dim`.

Imports communs des signatures :

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
```

### États d'interaction

| État | Comportement commun |
|---|---|
| Normal | Contenu et couleurs nominaux |
| Appuyé | Ripple M3 ou couche locale à 8 % en Dim |
| Désactivé | Pas de callback, sémantique `disabled`, contenu à 38 % |
| Chargement | Action bloquée, indicateur et libellé conservé |
| Erreur | Icône, message et `S.danger` |
| Succès | Coche, libellé et `S.ok` |

Les informations essentielles restent opaques, même lorsqu'une action est désactivée. Un composant purement informatif n'a pas d'état appuyé ou désactivé artificiel.

### Accessibilité

- Cible minimale de 48 × 48 dp.
- `contentDescription = null` pour une icône décorative accompagnant un texte équivalent.
- Utiliser `stateDescription` pour les états et `Role.Button` pour les actions personnalisées.
- Annoncer les changements importants avec `LiveRegionMode.Polite`, sans annoncer chaque variation de progression.
- Ne pas dupliquer les textes visibles dans les descriptions d'accessibilité.
- Les schémas ASCII décrivent les zones fonctionnelles, pas les glyphes à dessiner.

---

## 2. MagicButton

**Rôle :** déclencher une action unique, notamment l'envoi depuis l'émetteur.

```kotlin
@Composable
fun MagicButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.Primary,
    size: ButtonSize = ButtonSize.Standard,
    state: ActionState = ActionState.Idle,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null
)
```

```text
+--------------------------------------+
|          [>]  Continuer              | 48
+--------------------------------------+

+--------------------------------------+
|                                      |
|             Envoyer                  | 72
|                                      |
+--------------------------------------+
```

| Variante | Fond | Contenu | Bordure |
|---|---|---|---|
| Primaire | `C.primary` | `C.onPrimary` | Aucune |
| Secondaire | `C.secondaryContainer` | `C.onSecondaryContainer` | Aucune |
| Danger | `C.errorContainer` | `C.onErrorContainer` | Aucune |
| Discret | Transparent | `C.primary` | Aucune |

**Dimensions :** hauteur minimale 48 ou 72, padding horizontal 16, icône 20, espacement 8. Forme `medium`, sauf `Gallery` en `pill`. Texte `M.button` ou `M.sendButton`.

**Exception Dim :** bouton d'envoi sur `C.primaryContainer`, texte `C.onPrimaryContainer`, bordure 2 `C.primary`. Aucun grand aplat gris clair.

**États :** appui selon contrat commun ; chargement avec indicateur 20 dp ; erreur avec icône et libellé « Réessayer » ; succès avec coche et « Envoyé ». Les libellés métier sont fournis par l'appelant.

**Accessibilité :** « Envoyer », état « Envoi en cours ». Cible d'envoi pleine largeur, hauteur minimale 72.

**Usage :** une seule action primaire par zone. En `Dim`, conserver le bouton d'envoi à position fixe au-dessus de la navigation système. Bloquer les doubles envois pendant le traitement.

---

## 3. StatusBanner

**Rôle :** afficher une information contextuelle qui concerne l'écran entier.

```kotlin
@Composable
fun StatusBanner(
    message: String,
    kind: StatusKind,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    loading: Boolean = false,
    actionEnabled: Boolean = true
)
```

```text
+--------------------------------------+
| [!] Liaison interrompue.             |
|                         Reconnecter  |
+--------------------------------------+
```

**Variantes :** information, OK, attention, danger. Fond `C.surfaceContainerHigh`, icône `S[kind]`, texte `C.onSurface`, action `C.primary`.

**Dimensions :** largeur disponible, hauteur minimale 56, padding 12, icône 24, espace 12, rayon 16. Texte `T.bodyMedium`.

**États :** normal informatif ; chargement remplace l'icône par un indicateur ; danger et OK expriment erreur et succès. Seule l'action possède les états appuyé et désactivé.

**Accessibilité :** annonce « Liaison interrompue », action « Reconnecter », cible 48. Ne pas rendre toute la bannière cliquable.

**Usage :** placer sous la barre supérieure ou au-dessus du contenu concerné. Garder l'action sur une seconde ligne si le texte manque de place. Ne jamais afficher une bannière technique dans `Gallery`.

---

## 4. StateCard

**Rôle :** résumer l'état d'une ressource ou d'une configuration.

```kotlin
@Composable
fun StateCard(
    title: String,
    detail: String,
    kind: StatusKind,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionState: ActionState = ActionState.Idle,
    actionEnabled: Boolean = true
)
```

```text
+--------------------------------------+
| [v] Vidéo principale                 |
|     3 emplacements configurés        |
|                                      |
|                      Modifier  [>]   |
+--------------------------------------+
```

**Dimensions :** padding 16, rayon 16, indicateur 24, écart horizontal 12, écart titre/détail 4. Hauteur minimale 80, variable avec l'action.

**Couleurs :** fond `C.surfaceContainer`, bordure 1 `C.outlineVariant`, titre `C.onSurface`, détail `C.onSurfaceVariant`, indicateur `S[kind]`.

**Typographie :** `T.titleMedium`, `T.bodyMedium`, `T.labelLarge`.

**États :** état neutre par défaut ; avertissement, erreur et succès par `kind`. Chargement, appui et désactivation limités à l'action.

**Accessibilité :** groupe de lecture « Vidéo principale, 3 emplacements configurés ». Action distincte « Modifier la vidéo », cible 48.

**Usage :** employer pour les résumés de préparation et les réglages importants. Ne pas transformer toute la carte en bouton si une action interne existe déjà.

---

## 5. CheckRow

**Rôle :** présenter une vérification avant spectacle et sa correction éventuelle.

```kotlin
@Composable
fun CheckRow(
    title: String,
    detail: String,
    kind: StatusKind,
    modifier: Modifier = Modifier,
    onFix: (() -> Unit)? = null,
    checking: Boolean = false,
    fixEnabled: Boolean = true
)
```

```text
+--------------------------------------+
| [v] Vidéo disponible                 |
|     Fichier accessible               |
|--------------------------------------|
| [!] Liaison               Corriger   |
|     Aucun appareil connecté          |
+--------------------------------------+
```

**Dimensions :** hauteur minimale 72, padding horizontal 16 et vertical 12, icône 24, espacement 12, action minimale 48. Séparateur 1 `C.outlineVariant`.

**Couleurs :** fond `C.surface`, icône `S[kind]`, titre `C.onSurface`, détail `C.onSurfaceVariant`, action `C.primary`.

**États :** neutre « Non vérifié », chargement « Vérification… », succès « Disponible », attention ou danger avec « Corriger ». Appui et désactivation concernent uniquement la correction.

**Accessibilité :** « Liaison, erreur, aucun appareil connecté ». Action « Corriger la liaison », cible 48.

**Usage :** empiler sans espacement vertical dans une liste. Placer le premier problème bloquant en haut. Masquer « Corriger » lorsqu'aucune correction n'est disponible.

---

## 6. LinkIndicator

**Rôle :** rendre l'état de communication immédiatement identifiable, surtout sur l'émetteur.

```kotlin
@Composable
fun LinkIndicator(
    state: LinkState,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true
)
```

```text
+--------------------------------------+
| [o] Connecté                         |
+--------------------------------------+

+----------------+
| [v] Prêt       |
+----------------+
```

| État | Libellé | Indicateur | Token |
|---|---|---|---|
| `Connected` | Connecté | Deux maillons | `S.info` |
| `Searching` | Recherche… | Cercle ouvert | `S.neutral` |
| `Lost` | Liaison perdue | Maillons séparés | `S.warning` |
| `Sending` | Envoi… | Flèche | `S.info` |
| `Ready` | Prêt | Coche | `S.ok` |
| `Error` | Échec | Exclamation | `S.danger` |

**Dimensions :** hauteur visuelle 40, compacte 32, padding horizontal 12, icône 16, espace 8. Si interactif, cible minimale 48. Texte `T.labelLarge`.

**Couleurs :** fond `C.surfaceContainer`, libellé `C.onSurface`, icône selon état.

**États :** recherche et envoi représentent le chargement ; prêt représente le succès. Appui et désactivation uniquement si `onClick` est fourni. Aucun clignotement.

**Accessibilité :** `stateDescription = "Liaison prête"` ou « Liaison perdue ». Si interactif : « Afficher l'état de la liaison ».

**Usage :** conserver l'indicateur à un emplacement stable en haut de `Dim`. « Connecté » indique le transport disponible ; « Prêt » indique que le récepteur a confirmé sa disponibilité. Jamais visible en `Gallery`.

---

## 7. EmptyState

**Rôle :** expliquer pourquoi une liste ou une ressource est vide et proposer la suite.

```kotlin
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionState: ActionState = ActionState.Idle,
    actionEnabled: Boolean = true
)
```

```text
+--------------------------------------+
|                                      |
|                 [ ]                  |
|           Aucune vidéo               |
|     Ajoutez une vidéo à la liste     |
|             [ Ajouter ]              |
+--------------------------------------+
```

**Dimensions :** icône 24, titre `T.titleMedium`, description `T.bodyMedium`, espaces 8, marges verticales 32, action minimale 48 × 48.

**Couleurs :** fond `C.surface`, titre `C.onSurface`, description `C.onSurfaceVariant`, icône selon le contexte (`S.info` par défaut), action `C.primary`.

**États :** contenu purement informatif ; chargement, succès et erreur limités à l'action via `actionState` ; sans action disponible, masquer le bouton.

**Accessibilité :** groupe de lecture « Aucune vidéo, ajoutez une vidéo à la liste ». Action « Ajouter », cible 48. Ne pas dupliquer les textes visibles dans la description d'accessibilité.

**Usage :** employer pour toute ressource vide (`Operator` comme `Dim`). Proposer une seule action explicite. En cas d'erreur plutôt que de vide, préférer `StatusBanner` ou `CheckRow`.

---

## 8. StepHeader

**Rôle :** situer l'utilisateur dans la préparation guidée.

```kotlin
@Composable
fun StepHeader(
    step: Int,
    total: Int,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backEnabled: Boolean = true
)
```

```text
+--------------------------------------+
| [<]  Étape 3/6                       |
|      Choisir les emplacements        |
+--------------------------------------+
```

**Dimensions :** hauteur minimale 80 dp, marges 16 dp, retour 48 dp, icône 24 dp, espace vertical 4 dp. Compteur `T.labelLarge`, titre `T.headlineMedium`.

**Couleurs :** fond `C.surface`, compteur `C.primary`, titre et retour `C.onSurface`.

**États :** retour disponible ou désactivé. Titre multiligne sans troncature.

**Accessibilité :** `contentDescription = "Retour"`. Grouper compteur et titre : « Étape 3 sur 6, Choisir les emplacements ». Marquer le titre avec `heading()`.

**Usage :** placer en tête des écrans guidés `Operator`. Numéroter à partir de 1. Conserver le même total pendant le parcours.

---

## 9. PinKeypad

**Rôle :** saisir un code confidentiel de 4 à 8 chiffres.

```kotlin
@Composable
fun PinKeypad(
    length: Int,
    filled: Int,
    onDigit: (Int) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    retryAfterSeconds: Int = 0,
    enabled: Boolean = true
)
```

```text
+--------------------------------------+
|           ●  ●  ●  ○  ○  ○           |
|                                      |
|    [  1  ]   [  2  ]   [  3  ]       |
|    [  4  ]   [  5  ]   [  6  ]       |
|    [  7  ]   [  8  ]   [  9  ]       |
|              [  0  ]   [ <-  ]       |
|       Réessayer dans 30 s            |
+--------------------------------------+
```

**Dimensions :** touches ≥ 56 × 56 dp, espace 8 dp, rayon 8 dp, points 12 dp espacés de 8 dp. Chiffres `MagicTextStyles.keypadDigit`.

**Couleurs :** touches `C.surfaceContainer`, chiffres `C.onSurface`, points pleins `C.primary`, contours `C.outline`, erreur `S.danger`.

**États :** vide, saisie, complet, « Code incorrect », attente, désactivé. Bloquer les touches pendant l'attente. Effacement indisponible à vide.

**Accessibilité :** `contentDescription = "Chiffre 1"` ou « Effacer le dernier chiffre ». Annoncer « 3 chiffres saisis sur 6 », jamais la valeur complète. Annoncer le début et la fin de l'attente.

**Usage :** valider automatiquement au dernier chiffre. Confier la limitation des tentatives au gestionnaire d'authentification. Ne pas ouvrir le clavier système.

---

## 10. CodeDisplay

**Rôle :** présenter un code d'appairage lisible et copiable.

```kotlin
@Composable
fun CodeDisplay(
    code: String,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    copied: Boolean = false,
    expired: Boolean = false
)
```

```text
+--------------------------------------+
|         Code d'appairage             |
|                                      |
|       0 4 7   2 8 1       [C]        |
+--------------------------------------+
```

**Dimensions :** padding 16 dp, rayon 16 dp, séparation des groupes 12 dp, copie 48 dp. Code `MagicTextStyles.pairingCode`.

**Couleurs :** fond `C.surfaceContainer`, code `C.onSurface`, copie `C.primary`, confirmation `S.ok`.

**États :** disponible, « Code copié » avec coche, « Code expiré » en `S.warning` sans copie.

**Accessibilité :** `contentDescription = "Copier le code"`. Lire les six chiffres séparément.

**Usage :** réserver à l'appairage `Operator`. Conserver les zéros initiaux. Copier uniquement les six chiffres, sans espaces.

---

## 11. ProgressStrip

**Rôle :** signaler une opération en cours sans monopoliser l'écran.

```kotlin
@Composable
fun ProgressStrip(
    label: String,
    progress: Float?,
    modifier: Modifier = Modifier,
    showPercentage: Boolean = false
)
```

```text
+--------------------------------------+
| Préparation en cours                 |
| ================-------------------- |
+--------------------------------------+
```

**Dimensions :** barre 4 dp, espace 8 dp, libellé `T.bodySmall`.

**Couleurs :** piste `C.surfaceContainerHighest`, progression `C.primary`, libellé `C.onSurfaceVariant`.

**États :** déterminé de `0f` à `1f`, indéterminé si `null`. En `Dim`, préférer un indicateur statique si la durée est inconnue.

**Accessibilité :** `contentDescription = "Préparation en cours"`. Exposer `progressBarRangeInfo` lorsque la progression est connue.

**Usage :** autoriser le pourcentage uniquement pendant la préparation. En spectacle, imposer un libellé neutre sans pourcentage ni détail technique.

---

## 12. OperatorCardTile

**Rôle :** sélectionner une carte en un seul appui sur l'émetteur.

```kotlin
@Composable
fun OperatorCardTile(
    rank: CardRank,
    suit: Suit,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
)
```

```text
+--------------------------------------+
| [  A♥  ] [  A♦  ] [  A♣  ] [  A♠  ] |
| [  2♥  ] [v 2♦  ] [  2♣  ] [  2♠  ] |
| [  3♥  ] [  3♦  ] [  3♣  ] [  3♠  ] |
+--------------------------------------+
```

**Dimensions :** quatre colonnes, marges 12 dp, gouttières 8 dp, hauteur minimale 56 dp, rayon 8 dp. Rang `MagicTextStyles.cardRank`, enseigne 24 dp.

**Couleurs :** fond `C.surfaceContainer`. Cœur/carreau `MagicColors.dimRedSuit`, trèfle/pique `MagicColors.dimBlackSuit`.

**États :** disponible, appuyé, sélectionné, désactivé. Sélection : fond `C.surfaceContainerHighest`, bordure 2 dp `C.primary`, coche 16 dp.

**Accessibilité :** `contentDescription = "Deux de carreau"`. Exposer `selected` et `Role.RadioButton`.

**Usage :** conserver une colonne par enseigne dans `Dim`. Un appui remplace la sélection précédente. Distinguer sélection et envoi.

---

## 13. ModeSwitch

**Rôle :** choisir le type de valeur à saisir parmi les modes proposés (`ModeOption` : `id` et `label`).

```kotlin
@Composable
fun ModeSwitch(
    modes: List<ModeOption>,
    selected: ModeOption,
    onSelect: (ModeOption) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
)
```

```text
+--------------------------------------+
| (  Texte   |  v Carte  |  Nombre   ) |
+--------------------------------------+
```

**Dimensions :** deux ou trois segments égaux, hauteur minimale 48 dp, padding horizontal 12 dp, forme `pill`. Texte `T.labelLarge`.

**Couleurs :** fond `C.surfaceContainer`, texte `C.onSurface`, sélection `C.primaryContainer` et `C.onPrimaryContainer`.

**États :** actif avec coche et bordure 2 dp `C.primary`, inactif, désactivé.

**Accessibilité :** `contentDescription = "Mode carte"`. Utiliser `selectableGroup()` et `Role.RadioButton`.

**Usage :** afficher uniquement les modes disponibles. Conserver les saisies lors du changement de mode. Ne rien envoyer automatiquement.

---

## 14. GalleryVideoTile

**Rôle :** afficher une vidéo dans une galerie Android ordinaire.

```kotlin
@Composable
fun GalleryVideoTile(
    thumbnail: ImageBitmap?,
    duration: String,
    date: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null
)
```

```text
+--------------------------------------+
| [         ] [v        ] [         ]  |
| [    02:14] [    00:48] [    03:21]  |
|  12 juin     11 juin     10 juin     |
+--------------------------------------+
```

**Dimensions :** trois colonnes à 360 dp, gouttières 2 dp, miniature 16:9, rayon 0 dp, durée `T.labelSmall`, date `T.bodySmall`.

**Couleurs :** chargement `C.surfaceContainer`, date `C.onSurfaceVariant`, durée `C.onSurface` sur `MagicColors.videoBlack`.

**États :** chargement, disponible, miniature indisponible, sélection avec coche et bordure 2 dp `C.primary`.

**Accessibilité :** `contentDescription = "Vidéo du 12 juin, 2 minutes 14 secondes"`. Exposer `selected`.

**Usage :** ouvrir la vidéo par appui simple. Entrer en sélection par appui long. Ne montrer aucune métadonnée technique.

---

## 15. VideoPlayerControls

**Rôle :** piloter la lecture avec les commandes habituelles d'un lecteur vidéo.

```kotlin
@Composable
fun VideoPlayerControls(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    visible: Boolean,
    locked: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleVisibility: () -> Unit,
    onToggleLock: () -> Unit,
    onFormat: () -> Unit,
    modifier: Modifier = Modifier
)
```

```text
+--------------------------------------+
| [<]                        [Verrou]  |
|                                      |
|    [-10]       [ II ]       [+10]    |
|                                      |
| 01:24                        03:12   |
| ==============o--------------------- |
|                            [Format]  |
+--------------------------------------+
```

**Dimensions :** commandes 48 dp, lecture 64 dp, piste 4 dp, marges 16 dp. Temps `T.bodySmall`.

**Couleurs :** fond `MagicColors.videoBlack`, commandes `C.onSurface`, piste `C.outlineVariant`. Progression orange `MagicColors.galleryPlayback` (token à ajouter dans `ui.theme`, `#FF9800`).

**États :** lecture, pause, chargement, terminé, masqué, verrouillé. En verrouillage, seule la commande de déverrouillage reste accessible.

**Accessibilité :** `contentDescription = "Lecture"`, « Pause », « Reculer de 10 secondes », « Avancer de 10 secondes », « Verrouiller les commandes », « Format d'affichage ». Rendre la piste ajustable.

**Usage :** un appui affiche ou masque les commandes. Un double appui à gauche ou à droite déplace la lecture de ±10 s, dans les limites de la vidéo. Masquer automatiquement en lecture, sauf pendant une interaction ou un focus d'accessibilité.
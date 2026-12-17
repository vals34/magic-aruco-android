# Composants tiers

| Élément | Source | Licence | Usage |
|---|---|---|---|
| Icône « Galerie » (glyphe `photo_library`, Material Symbols Outlined, remplie) | [google/material-design-icons](https://github.com/google/material-design-icons/blob/master/symbols/android/photo_library/materialsymbolsoutlined/photo_library_fill1_24px.xml) | Apache-2.0 | `app/src/main/res/drawable/ic_launcher_foreground.xml` (seulement mis à l'échelle dans la zone sûre d'une icône adaptative, fond uni bleu) |
| Icône « Télécommande » (glyphe `settings_remote`, Material Symbols Outlined, remplie) | [google/material-design-icons](https://github.com/google/material-design-icons/blob/master/symbols/android/settings_remote/materialsymbolsoutlined/settings_remote_fill1_24px.xml) | Apache-2.0 | `app/src/main/res/drawable/ic_remote_foreground.xml` (même traitement, fond uni gris-bleu) |
| Icônes du lecteur et de la galerie (Material Icons : PlayArrow, Pause, FastForward, Lock, AspectRatio…) | `androidx.compose.material:material-icons-extended` | Apache-2.0 | lecteur façon VLC ; R8 ne garde que les icônes utilisées |
| Faces de cartes | [AustinGabriel/Public-Domain-and-CC0-Playing-Cards](https://github.com/AustinGabriel/Public-Domain-and-CC0-Playing-Cards) | CC0-1.0 | prédictions « carte » |
| Police Caveat | Google Fonts | OFL-1.1 | texte « manuscrit » |
| AndroidX Media3 (ExoPlayer, Transformer, effets GL), Compose, CameraX | Google / AOSP | Apache-2.0 | lecture, rendu, interface |
| OpenCV (objdetect ArUco, vidéo) | opencv.org | Apache-2.0 | détection et suivi des marqueurs |
| zxing-android-embedded | journeyapps | Apache-2.0 | QR d'appairage |
| Vidéos du kit de test | voir `testkit/README.md` et `testkit/licenses/` | BSD-2 / Apache-2.0 / GPL-3.0 | tests seulement (jamais dans l'APK) |

Le lecteur reprend l'ergonomie de VLC pour Android (gestes, disposition, orange) **sans** son code
(GPL), ses images, son nom ni son logo : il est construit sur Media3 ExoPlayer.

Le remplacement du marqueur utilise une interpolation de bord classique (« Coons patch »,
S. A. Coons, 1967 ; interpolation transfinie) écrite dans ce dépôt, en GLSL et en Kotlin.

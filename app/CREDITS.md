# :app — briques réutilisées

| Brique | Source | Licence | Usage |
|---|---|---|---|
| Jetpack Compose, Material 3, Navigation, Lifecycle | androidx | Apache-2.0 | toute l'UI |
| CameraX (core, camera2, lifecycle, view, video) | androidx ; structure reprise du sample android/camera-samples « CameraXVideo » | Apache-2.0 | tournage de la vidéo de base (RecordScreen.kt) |
| Media3 ExoPlayer + PlayerView | androidx/media | Apache-2.0 | lecture plein écran du résultat (ResultPlayer.kt) |
| zxing-android-embedded | journeyapps | Apache-2.0 | scan (ScanContract) et génération (BarcodeEncoder) du QR d'appairage |
| android.graphics.pdf.PdfDocument | plateforme Android | – | feuille de marqueurs A4 (MarkerSheetPdf.kt) |
| Faces de cartes (52) | github.com/AustinGabriel/Public-Domain-and-CC0-Playing-Cards | CC0-1.0 | assets/cards/*.webp (redimensionnées à 320 px) |
| Police Caveat | Google Fonts (github.com/google/fonts, ofl/caveat) | OFL-1.1 | res/font/caveat.ttf, texte « manuscrit » |
| Robolectric + Roborazzi | robolectric/robolectric, takahirom/roborazzi | MIT / Apache-2.0 | tests JVM et captures d'écran |

Textes de licence : app/src/main/assets/licenses/.

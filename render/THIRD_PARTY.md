# Modules vision et render : code et ressources réutilisés

| Élément | Source | Licence | Usage |
|---|---|---|---|
| Détection ArUco (`objdetect.ArucoDetector`, `cornerSubPix`, `generateImageMarker`) | OpenCV, github.com/opencv/opencv (AAR `org.opencv:opencv` sur Android, `org.openpnp:opencv` pour les tests JVM) | Apache-2.0 (openpnp : BSD-3) | `vision/OpenCvArucoDetector`, `vision/MarkerSheet` |
| Homographie carré unité → quad (Heckbert 1989) et filtre One Euro | ce dépôt, v0.5.1 (`app/overlay/QuadMath.kt`, `app/video/OneEuroFilter.kt`) | MIT (dépôt) | `vision/QuadMath`, `vision/OneEuroFilter` |
| Pipeline Media3 Transformer + effet GL (structure `BaseGlShaderProgram` + `GlProgram`, vertex shader de copie) | androidx/media, `demos/transformer/.../PeriodicVignetteShaderProgram.java`, `vertex_shader_copy_es2.glsl` | Apache-2.0 | `render/TrackOverlayEffect`, `render/Media3PredictionRenderer` |
| Police manuscrite Caveat | Google Fonts, github.com/googlefonts/caveat | SIL OFL-1.1 (`assets/fonts/OFL.txt`) | `render/AndroidOverlayFactory` |
| Faces des 52 cartes (réduites en 400x560 WebP) | github.com/AustinGabriel/Public-Domain-and-CC0-Playing-Cards | CC0-1.0 (`assets/cards/LICENSE-CC0.txt`) | `render/AndroidOverlayFactory` |
| Vidéo de test instrumenté `androidTest/assets/footage/nishant-aruco2.mp4` | github.com/nishant-1-5/aruco_detection, `sample_videos/aruco2.mp4` | BSD-2-Clause (licence jointe) | `RenderInstrumentedTest` |

Les autres vraies vidéos utilisées par les tests JVM (`RealFootageTest`) ne sont **pas** dans le dépôt :
elles sont lues depuis `testdata/footage` ou le kit de test de la box (sources et licences dans `Footage.kt`).
Aucune donnée de test n'est générée.

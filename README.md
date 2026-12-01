# Magic ArUco

Application Android (Kotlin) de mentalisme / magie proche : une **vidéo tournée à l'avance** semble déjà contenir la prédiction (texte manuscrit, carte révélée, nombre affiché). En réalité, des **marqueurs ArUco** placés dans le plan définissent jusqu'à **4 emplacements (slots)** où l'appli incruste la prédiction **après** l'avoir reçue.

**Statut 0.5.0** : pipeline offline complet et compilé (décodage MediaCodec → YUV correct → ArUco + lissage → warp + flou + blend prémultiplié → encodage H.264 → MP4 avec audio). Logique pure couverte par des tests JVM ; **à valider sur appareils réels** avant un show (voir « Limites »).

## Concept

Le magicien montre un téléphone ou une tablette. La vidéo a l'air d'un rush authentique : la caméra bouge, la lumière change, un carton ou un écran dans le décor affiche déjà le nom, la carte ou le chiffre que le spectateur vient de nommer.

Déroulement typique :

1. Une **vidéo de base** a été filmée avec un à quatre marqueurs ArUco visibles dans la scène (cadre, carnet, dos de carte, moniteur, etc.).
2. Pendant le tour, l'assistant (ou le magicien) envoie la prédiction à l'appareil, soit sur le **réseau local** (Wi-Fi / hotspot, sans Internet), soit par **SMS** en secours.
3. L'appli associe chaque prédiction à un **slot** (texte ou carte), après validation stricte du message.
4. Un **pré-rendu hors ligne** (service de premier plan + WorkManager, écran éteint possible) parcourt la vidéo : détection du marqueur sur une image réduite, raffinement sub-pixel, **homographie**, projection avec `warpPerspective`, lissage One Euro des coins, interpolation si le marqueur disparaît un instant, **flou de mouvement** calqué sur le plan, puis ré-encodage **MediaCodec / Media3 Transformer**.
5. La vidéo résultante est lue avec **ExoPlayer (Media3)**. Pour le spectateur, l'élément était « déjà » dans l'image.

Le pré-rendu offline est volontairement prioritaire sur un incruste temps réel : meilleure qualité, moins d'aléas pendant le show, bien moindre consommation batterie. Le compromis est un court délai entre la réception de la prédiction et le lancement de la lecture. Les choix techniques sont détaillés dans [ARCHITECTURE.md](ARCHITECTURE.md).

## Fonctionnalités

- **Tracking ArUco** (OpenCV, `ArucoDetector`, dictionnaire `DICT_6X6_250` par défaut), détection à résolution réduite, raffinement sub-pixel.
- **Pré-rendu offline** sur `Dispatchers.Default`, annulable, buffers `Mat` / tableaux réutilisés, encodage MediaCodec (H.264), audio recopié, rotation conservée.
- **Lecture** : Media3 ExoPlayer, relâché dans `onStop`.
- **Communication** : serveur TCP local (timeouts, taille max, relance) et réception SMS validée (liste blanche d'expéditeurs optionnelle).
- **4 slots maximum**, parseur strict, longueur de contenu limitée.
- **Flou et mouvement** : filtre One Euro sur les coins, hold 250 ms avec extrapolation bornée et fondu de sortie, flou de mouvement calé sur la vitesse du marqueur (obturateur 180°).
- **Incrustation** : homographie 4 points sur les coins ArUco, alpha prémultiplié, bords adoucis, texte auto-ajusté / face de carte.
- **Stabilité appareil** : service de premier plan avec notification de progression, WorkManager pour survivre à une éviction, StrictMode en debug.

## Structure du projet

```
magic-aruco-android/
├── README.md
├── ARCHITECTURE.md
├── settings.gradle.kts
├── build.gradle.kts
├── gradlew
├── gradle/wrapper/
├── gradle/libs.versions.toml
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/vals34/magic/
│       │   │   ├── communication/   # parseur, réseau local, SMS
│       │   │   ├── video/           # tracking, lissage, pré-rendu, lecture, service
│       │   │   ├── overlay/         # modèle Slot + rendu 2D à projeter
│       │   │   └── ui/              # MainActivity
│       │   ├── assets/markers/
│       │   ├── assets/videos/
│       │   └── res/
│       └── test/                    # tests JVM (slots, parseur, One Euro, YUV, blend, flou, timing)
└── tools/generate_markers.py
```

## Prérequis et compilation

- JDK **17**
- Android SDK **35** (platforms + build-tools)
- Android Gradle Plugin 8.8.2 (Kotlin 2.1.10) et Gradle **8.11.1** via le wrapper

```bash
./gradlew :app:assembleDebug :app:assembleRelease :app:bundleRelease test lint
```

Les APK sont splittés par ABI + un APK universel. Le build release est minifié et signé avec le keystore **debug** (remplacer avant un sideload de show).

## Compatibilité

| Élément | Choix |
|---|---|
| Android | **minSdk 26** / **targetSdk 35** |
| ABI | arm64-v8a, armeabi-v7a, x86_64, x86 + universel |
| Encodeur | H.264 Baseline, MediaCodec |

## Pipeline de pré-rendu (0.5.0)

```
MediaExtractor ─▶ décodeur MediaCodec (sortie Image YUV_420_888 / COLOR_FormatYUV420Flexible)
   ─▶ I420 compact : rowStride / pixelStride / crop gérés → NV12, NV21, I420     (YuvConverter)
   ─▶ plan Y = niveaux de gris ─▶ ArUco (résolution réduite) + sub-pixel + One Euro (MarkerTracker)
   ─▶ RGBA ─▶ resize vers la taille du plan (orientation respectée, dimensions paires)
   ─▶ par slot : getPerspectiveTransform → warpPerspective (ROI seule) → flou directionnel
      → blend prémultiplié avec opacité                                          (OverlayCompositor)
   ─▶ I420 ─▶ encodeur H.264 (Image d'entrée, sinon buffer NV12/I420 selon inputFormat)
   ─▶ MediaMuxer MP4 ◀─ piste audio AAC/Opus/AMR recopiée et entrelacée par PTS
```

- **Timestamps** : PTS source conservés (strictement croissants), décimation si le plan baisse la cadence ; EOS en mode buffer (`BUFFER_FLAG_END_OF_STREAM`).
- **Rotation** : indication de rotation du conteneur recopiée (`setOrientationHint`), pixels laissés dans l'orientation capteur.
- **Robustesse** : annulation à chaque itération, contre-pression encodeur, watchdog codec (10 s), sortie écrite en `.part` puis renommée, OOM et `CodecException` convertis en échec lisible, repli sur l'encodeur par défaut si celui du plan refuse la configuration.

## Statut

**0.5.0** : pipeline complet, build release + lint OK, 67 tests JVM (×2 variantes).

Prêt pour le show **après validation sur appareil** :
- conversion YUV et layouts (testés sur JVM avec strides, crop, NV12/NV21/I420) ;
- composition : warp, blend prémultiplié, bords adoucis, fondu sur perte ;
- muxage A/V, PTS, EOS.

## Limites / à tester sur appareils réels

- **Aucun test instrumenté** : chemins MediaCodec (couleurs, strides réels, encodeurs Qualcomm/MediaTek/Exynos) à vérifier sur au moins 2–3 téléphones (dont le Moto G Stylus 2022).
- **Performance** : conversions RGBA↔I420 sur CPU ; viser 720p sur entrée de gamme. Pas encore de chemin Surface/GPU.
- **HDR / 10 bits** (HEVC Main10) non géré : la source doit être en SDR 8 bits.
- **Audio** : recopié sans réencodage ; formats non muxables en MP4 (ex. Vorbis) sont ignorés.
- **Overlay** : couvre exactement le carré du marqueur (pas de marge/échelle par slot), pas d'éclairage/grain appliqué à l'incrustation.
- **Flou** : vitesse moyenne des coins (translation) ; rotation rapide du marqueur mal rendue.
- Release signée avec le keystore debug.

## Feuille de route

1. Validation terrain (rushs réels, plusieurs SoC) + test instrumenté encode/décode.
2. Entrée encodeur via Surface + GL pour les appareils lents.
3. Échelle/marge par slot, adaptation lumière/grain de l'overlay.
4. UI « show » : plein écran, bascule automatique vers la lecture.
5. Liste blanche SMS obligatoire en usage réel, jeton partagé sur le serveur local.

## Licence

Dépôt privé (`vals34/magic-aruco-android`). Usage personnel.

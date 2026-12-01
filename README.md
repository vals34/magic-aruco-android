# Magic ArUco

Application Android (Kotlin) de mentalisme / magie proche : une **vidéo tournée à l'avance** semble déjà contenir la prédiction (texte manuscrit, carte révélée, nombre affiché). En réalité, des **marqueurs ArUco** placés dans le plan définissent jusqu'à **4 emplacements (slots)** où l'appli incruste la prédiction **après** l'avoir reçue.

**Statut 0.5.1** : pipeline offline complet. Composition directement en YUV dans la seule zone de l'overlay (plus de conversion couleur plein cadre), couleurs BT.601/709/2020 limitées ou pleines, flou de mouvement correct en rotation, échelle et décalage par slot. Logique pure couverte par des tests JVM ; **à valider sur appareils réels** avant un show (voir « Limites »).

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
- **Flou et mouvement** : filtre One Euro sur les coins, hold 250 ms avec extrapolation bornée et fondu de sortie, flou de mouvement calé sur la vitesse de **chaque coin** (obturateur 180°) : noyau directionnel en translation, moyenne de poses sous-frame en rotation / zoom rapide.
- **Incrustation** : homographie 4 points sur les coins ArUco, alpha prémultiplié, bords adoucis, texte auto-ajusté / face de carte, **échelle et décalage par slot** dans le plan du marqueur (`scale=`, `dx=`, `dy=` dans le message).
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

## Protocole (rappel)

`slot=<0-3>;type=TEXT|CARD[;marker=<id>][;scale=<0.25-4>][;dx=<±3>][;dy=<±3>];content=...`

Exemple : `slot=0;type=CARD;scale=1.4;dy=-0.2;content=As de pique`. `scale`, `dx` et `dy` sont exprimés en côtés de marqueur, dans son plan (perspective respectée).

## Pipeline de pré-rendu (0.5.1)

```
MediaExtractor ─▶ décodeur MediaCodec (Image YUV_420_888 ; repli buffer NV12/I420 si refus du YUV flexible)
   ─▶ I420 compact : rowStride / pixelStride / crop validés → NV12, NV21, I420     (YuvConverter)
   ─▶ plan Y (vue, sans conversion) ─▶ ArUco réduit + sub-pixel + One Euro          (MarkerTracker)
   ─▶ frame de sortie I420 : copie brute, ou resize Y/U/V plan par plan si le plan réduit la taille
   ─▶ par slot, dans sa seule ROI (alignée sur 2 px) :
        quad du slot = homographie carré unité → coins (échelle / décalage)          (QuadMath)
        warp de l'overlay ; flou : noyau (translation) ou N poses sous-frame (rotation)
        ROI → RGBA avec la matrice de la vidéo (BT.601/709/2020, limitée/pleine)     (ColorConvert)
        blend prémultiplié, puis réécriture des seuls pixels couverts                (OverlayCompositor)
   ─▶ encodeur H.264 (Image d'entrée, sinon buffer NV12/I420), métadonnées couleur de la source recopiées
   ─▶ MediaMuxer MP4 ◀─ piste audio AAC/Opus/AMR recopiée et entrelacée par PTS
```

- **Performance** : aucune conversion couleur plein cadre. Une frame sans marqueur = une copie mémoire ; avec marqueur, le coût est proportionnel à la surface de l'overlay. Les pixels hors overlay sont bit à bit ceux du décodeur.
- **Timestamps** : PTS source conservés (strictement croissants), décimation si le plan baisse la cadence, EOS en mode buffer.
- **Rotation** : indication de rotation du conteneur recopiée (`setOrientationHint`).
- **Robustesse** :
  - stride, slice-height et crop incohérents bornés ;
  - repli de configuration du décodeur et de l'encodeur ;
  - annulation, contre-pression, watchdog codec (10 s) ;
  - sortie `.part` renommée seulement en cas de succès ; OOM et `CodecException` convertis en message lisible.

## Statut

**0.5.1** : pipeline complet, build release + lint OK, 87 tests JVM (×2 variantes).

## Limites / à tester sur appareils réels

- **Aucun test instrumenté.** Les chemins MediaCodec sont à vérifier sur au moins 2 ou 3 téléphones (Qualcomm, MediaTek, Exynos, dont le Moto G Stylus 2022) :
  - strides réels ;
  - repli buffer ;
  - métadonnées couleur acceptées par l'encodeur ;
  - synchro audio/vidéo.
- **Performance** à mesurer sur entrée de gamme (cible : 720p ≥ temps réel ×0,5). Pas de chemin Surface/GPU : écarté volontairement (gain résiduel faible, risque de divergence selon les GPU).
- **HDR / 10 bits** (HEVC Main10, HLG/PQ) non géré : la source doit être en SDR 8 bits.
- **Audio** recopié sans réencodage ; les formats non muxables en MP4 (Vorbis…) sont ignorés.
- **Flou** : poses interpolées linéairement sur la fenêtre d'obturation (approximation suffisante en dessous d'environ 45° par frame).
- Pas d'adaptation lumière / grain de l'overlay. Release signée avec le keystore debug.

## Feuille de route

1. Validation terrain (rushs réels, plusieurs SoC) + test instrumenté encode/décode.
2. Adaptation lumière / grain de l'overlay à la scène.
3. UI « show » : plein écran, bascule automatique vers la lecture, réglage visuel de `scale` / `dx` / `dy`.
4. Liste blanche SMS obligatoire en usage réel, jeton partagé sur le serveur local.

## Licence

Dépôt privé (`vals34/magic-aruco-android`). Usage personnel.

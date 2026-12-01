# Magic ArUco

Application Android (Kotlin) de mentalisme / magie proche : une **vidéo tournée à l'avance** semble déjà contenir la prédiction (texte manuscrit, carte révélée, nombre affiché). En réalité, des **marqueurs ArUco** placés dans le plan définissent jusqu'à **4 emplacements (slots)** où l'appli incruste la prédiction **après** l'avoir reçue.

**Statut 0.4.0** : le pipeline vidéo offline est branché (MediaCodec decode → OpenCV tracking + warp → encode H.264). Utilisable pour des tests et shows réels. Raffinements possibles (conversion YUV exacte, flou de mouvement, alpha blend).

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
- **Pré-rendu offline** sur `Dispatchers.Default`, annulable, buffers `Mat` réutilisés, encodage MediaCodec (H.264).
- **Lecture** : Media3 ExoPlayer, relâché dans `onStop`.
- **Communication** : serveur TCP local (timeouts, taille max, relance) et réception SMS validée (liste blanche d'expéditeurs optionnelle).
- **4 slots maximum**, parseur strict, longueur de contenu limitée.
- **Flou et mouvement** : filtre One Euro sur les coins, interpolation / hold sur perte courte.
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
├── .github/workflows/ci.yml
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
│       └── test/                    # tests JVM (slots, parseur, One Euro)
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

## Statut

**0.4.0** — Pipeline offline branché. Prêt pour tests sur matériel (Moto G Stylus 2022 recommandé comme référence).

## Feuille de route

1. Raffiner la conversion RGB→YUV dans l'encodeur pour une qualité pixel-perfect.
2. Mesurer le temps de pré-rendu et la qualité d'accroche sur des rushs réels.
3. UI « show » : plein écran, typographie / cartes, bascule automatique vers la lecture.
4. Liste blanche SMS obligatoire en usage réel, jeton partagé sur le serveur local.

## Licence

Dépôt privé (`vals34/magic-aruco-android`). Usage personnel.

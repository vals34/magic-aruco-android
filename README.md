# Magic ArUco

Application Android (Kotlin) de mentalisme / magie proche : une **vidéo tournée à l'avance** semble déjà contenir la prédiction (texte manuscrit, carte révélée, nombre affiché). En réalité, des **marqueurs ArUco** placés dans le plan définissent jusqu'à **4 emplacements (slots)** où l'appli incruste la prédiction **après** l'avoir reçue.

Ce dépôt est un **squelette** (structure, dépendances, pipeline prévu, tests). Le décodeur / encodeur vidéo n'est pas encore branché. Cible de référence : **Moto G Stylus 2022** (arm64, Android 11). `minSdk 26` reste volontairement plus bas pour d'éventuels appareils de secours.

## Concept

Le magicien montre un téléphone ou une tablette. La vidéo a l'air d'un rush authentique : la caméra bouge, la lumière change, un carton ou un écran dans le décor affiche déjà le nom, la carte ou le chiffre que le spectateur vient de nommer.

Déroulement typique :

1. Une **vidéo de base** a été filmée avec un à quatre marqueurs ArUco visibles dans la scène (cadre, carnet, dos de carte, moniteur, etc.).
2. Pendant le tour, l'assistant (ou le magicien) envoie la prédiction à l'appareil, soit sur le **réseau local** (Wi-Fi / hotspot, sans Internet), soit par **SMS** en secours.
3. L'appli associe chaque prédiction à un **slot** (texte ou carte), après validation stricte du message.
4. Un **pré-rendu hors ligne** (service de premier plan + WorkManager, écran éteint possible) parcourt la vidéo : détection du marqueur sur une image réduite, raffinement sub-pixel, **homographie**, projection avec `warpPerspective`, lissage One Euro des coins, interpolation si le marqueur disparaît un instant, **flou de mouvement** calqué sur le plan, puis ré-encodage **MediaCodec / Media3 Transformer**.
5. La vidéo résultante est lue avec **ExoPlayer (Media3)**. Pour le spectateur, l'élément était « déjà » dans l'image.

Le pré-rendu offline est volontairement prioritaire sur un incruste temps réel : meilleure qualité, moins d'aléas pendant le show, bien moindre consommation batterie. Le compromis est un court délai entre la réception de la prédiction et le lancement de la lecture. Les choix techniques sont détaillés dans [ARCHITECTURE.md](ARCHITECTURE.md).

## Fonctionnalités visées

- **Tracking ArUco** (OpenCV, `ArucoDetector`, dictionnaire `DICT_6X6_250` par défaut), détection à résolution réduite, raffinement sub-pixel.
- **Pré-rendu offline** sur `Dispatchers.Default`, annulable, buffers `Mat` réutilisés, encodage Media3 Transformer / MediaCodec (pas de FFmpegKit).
- **Lecture** : Media3 ExoPlayer, relâché dans `onStop`.
- **Communication** : serveur TCP local (timeouts, taille max, relance) et réception SMS validée (liste blanche d'expéditeurs optionnelle).
- **4 slots maximum**, parseur strict, longueur de contenu limitée.
- **Flou et mouvement** : filtre One Euro sur les coins, interpolation / hold sur perte courte, flou de mouvement sur l'overlay.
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
- Android Gradle Plugin 8.8.2 (Kotlin 2.1.10) et Gradle **8.11.1** via le wrapper — versions stables pinées dans `gradle/libs.versions.toml` et `gradle/wrapper/gradle-wrapper.properties`
- NDK **27.2.12479018** optionnel, pour le strip des `.so` (installé s'il est présent sous `$ANDROID_HOME/ndk`, pas exigé en CI)

```bash
./gradlew :app:assembleDebug :app:assembleRelease test
```

Les APK sont splittés par ABI : `*arm64-v8a*` (appareil cible) et `*armeabi-v7a*` (secours). Le build release est minifié (R8 + shrinkResources) et signé avec le keystore **debug** pour permettre `assembleRelease` sans clé de production — à remplacer avant un sideload de show.

Sous Android Studio : ouvrir le dossier et lancer un Run / Build habituel. Pointer `sdk.dir` dans un `local.properties` local (non versionné) si le SDK n'est pas détecté automatiquement.

La CI GitHub Actions (`.github/workflows/ci.yml`) exécute `assembleDebug` et `test` à chaque push / PR sur `main`.

Dépendances principales (Maven Central / Google, versions stables uniquement) :

| Lib | Rôle |
|---|---|
| `org.opencv:opencv:4.14.0` | Détection ArUco, homographie, warp, filtres (AAR officiel, ABI filtrés) |
| Media3 ExoPlayer + UI + Transformer `1.9.4` | Lecture et encodage / composition (dernier 1.x compatible compileSdk 35 ; 1.10+ exige API 36) |
| WorkManager 2.10.0, Lifecycle 2.8.7, coroutines 1.10.2 | Pré-rendu en arrière-plan et UI |
| AndroidX Core / AppCompat / Material | Socle UI |

**Pas de FFmpegKit.** L'upstream a été retiré en 2025 ; le fork communautaire alourdissait l'APK de dizaines de Mo et ajoutait un risque de maintenance. Media3 Transformer / MediaCodec sont le chemin d'encodage unique. Voir [ARCHITECTURE.md](ARCHITECTURE.md).

Génération des marqueurs (machine de dev, Python + OpenCV) :

```bash
python tools/generate_markers.py --out app/src/main/assets/markers
```

## Tests

```bash
./gradlew test
```

Couverture actuelle : validation des slots, parseur de prédiction, filtre One Euro et hold sur perte de marqueur. Tests JVM, sans émulateur.

## Statut

**Squelette 0.2.0** (novembre 2026), orienté stabilité et performance. Le pipeline d'architecture (détection, lissage, service, parseur, Gradle, CI) compile et est testé. Le décodeur / encodeur vidéo n'est pas encore branché : lancer un pré-rendu sans `files/base.mp4` ou avant l'implémentation MediaCodec se termine par un échec explicite, pas un crash non géré.

## Feuille de route

1. Brancher MediaExtractor / MediaCodec (ou Transformer) sur `OfflineRenderer` : decode → OpenCV → encode, audio remuxé.
2. Mesurer le temps de pré-rendu et la qualité d'accroche sur des rushs du Moto G Stylus 2022.
3. UI « show » : plein écran, typographie / cartes, bascule automatique vers la lecture.
4. Liste blanche SMS obligatoire en usage réel, jeton partagé sur le serveur local.
5. Si `libopencv_java4.so` reste trop lourd : envisager un build OpenCV custom (modules `core`, `imgproc`, `objdetect` uniquement).

## Licence

Dépôt privé (`vals34/magic-aruco-android`). Usage personnel. Les bibliothèques tierces conservent leurs licences (OpenCV Apache-2.0, Media3 Apache-2.0).

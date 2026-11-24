# Magic ArUco

Application Android (Kotlin) de mentalisme / magie proche : une **vidéo tournée à l'avance** semble déjà contenir la prédiction (texte manuscrit, carte révélée, nombre affiché). En réalité, des **marqueurs ArUco** placés dans le plan définissent jusqu'à **4 emplacements (slots)** où l'appli incruste la prédiction **après** l'avoir reçue.

Ce dépôt est un **squelette initial** (structure, dépendances, documentation). Le pipeline de rendu n'est pas encore implémenté.

## Concept

Le magicien montre un téléphone ou une tablette. La vidéo a l'air d'un rush authentique : la caméra bouge, la lumière change, un carton ou un écran dans le décor affiche déjà le nom, la carte ou le chiffre que le spectateur vient de nommer.

Déroulement typique :

1. Une **vidéo de base** a été filmée avec un à quatre marqueurs ArUco visibles dans la scène (cadre, carnet, dos de carte, moniteur, etc.).
2. Pendant le tour, l'assistant (ou le magicien) envoie la prédiction à l'appareil, soit sur le **réseau local** (Wi-Fi / hotspot, sans Internet), soit par **SMS** en secours.
3. L'appli associe chaque prédiction à un **slot** (texte ou carte).
4. Un **pré-rendu hors ligne** parcourt la vidéo frame à frame : détection du marqueur, **homographie**, projection de l'incrustation avec `warpPerspective`, lissage temporel des coins, interpolation si le marqueur disparaît un instant, **flou de mouvement** calqué sur le plan, puis ré-encodage.
5. La vidéo résultante est lue avec **ExoPlayer (Media3)**. Pour le spectateur, l'élément était « déjà » dans l'image.

Le pré-rendu offline est volontairement prioritaire sur un incruste temps réel : meilleure qualité, moins d'aléas pendant le show, bien moindre consommation batterie. Le compromis est un court délai entre la réception de la prédiction et le lancement de la lecture. Les choix techniques sont détaillés dans [ARCHITECTURE.md](ARCHITECTURE.md).

## Fonctionnalités visées

- **Tracking ArUco** (OpenCV, `ArucoDetector`, dictionnaire `DICT_6X6_250` par défaut).
- **Pré-rendu offline** : détection par frame, homographie + `warpPerspective`, mixage avec l'audio d'origine.
- **Lecture** : Media3 ExoPlayer, éventuellement contrôles masqués en mode show.
- **Communication** : serveur local (assistant sur le même réseau) et réception SMS.
- **4 slots maximum** : placeholders dynamiques texte et/ou carte, chacun ancré sur un id de marqueur.
- **Flou et mouvement** : lissage temporel des coins (EMA / Kalman), interpolation sur les frames où le marqueur est perdu, flou de mouvement appliqué à l'incrustation pour qu'elle ne « flotte » pas sur un plan bougé.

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
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/vals34/magic/
│       │   ├── communication/   # prédiction : réseau local + SMS
│       │   ├── video/           # tracking, pré-rendu, lecture
│       │   ├── overlay/         # modèle Slot + rendu 2D à projeter
│       │   └── ui/              # MainActivity
│       ├── assets/markers/      # PNG ArUco (non versionnés, script de génération)
│       ├── assets/videos/       # rushes de base (non versionnés)
│       └── res/
└── tools/generate_markers.py
```

## Prérequis et compilation

- JDK **17**
- Android SDK **35** (platforms + build-tools) — via Android Studio, ou les command-line tools
- Android Gradle Plugin 8.8.2 (Kotlin 2.1.10) et Gradle **8.11.1** via le wrapper — versions pinées dans `gradle/libs.versions.toml` et `gradle/wrapper/gradle-wrapper.properties`

Le wrapper Gradle est inclus (`./gradlew`). Depuis la racine du dépôt :

```bash
./gradlew :app:assembleDebug
```

Sous Android Studio : ouvrir le dossier et lancer un Run / Build habituel. Pointer `sdk.dir` dans un `local.properties` local (non versionné) si le SDK n'est pas détecté automatiquement.

Dépendances principales (Maven Central / Google) :

| Lib | Rôle |
|---|---|
| `org.opencv:opencv:4.14.0` | Détection ArUco, homographie, warp, filtres |
| Media3 ExoPlayer + UI + Transformer `1.9.4` (dernier 1.x compatible compileSdk 35 ; 1.10+ exige API 36) | Lecture et, à terme, encodage / composition |
| `dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.9` | Encodage FFmpeg (fork, voir ci-dessous) |
| Kotlin coroutines, AndroidX Core / AppCompat / Material | Socle UI et asynchrone |

**FFmpegKit** : l'upstream `com.arthenica:ffmpeg-kit-*` a été **retiré en janvier 2025** et ses binaires ont quitté Maven Central en **avril 2025**. La dépendance retenue est le **fork communautaire** `dev.ffmpegkit-maintained` (même API `com.arthenica.ffmpegkit`, SDK 35, pages 16 Ko). L'auteur d'origine poursuit aussi **FFmpegKitNext**, distribué en sources uniquement (build local). Alternative plus « Android natif » : **Media3 Transformer / MediaCodec**, déjà ajouté aux dépendances. Détails dans [ARCHITECTURE.md](ARCHITECTURE.md).

Génération des marqueurs (machine de dev, Python + OpenCV) :

```bash
python tools/generate_markers.py --out app/src/main/assets/markers
```

## Statut

**Squelette** (novembre 2026). Packages, manifest, Gradle wrapper et documentation sont en place. Les classes Kotlin sont des stubs commentés (TODO) : pas de détection réelle, pas de rendu, pas de lecture d'un fichier produit.

## Feuille de route

1. Intégrer OpenCV au démarrage (`OpenCVLoader` / init native) et valider `ArucoDetector` sur des images fixes.
2. Pipeline offline minimal : une vidéo courte, un slot texte, homographie + warp, encodage (Transformer ou FFmpegKit).
3. Lissage des coins, interpolation en cas de perte, flou de mouvement sur l'overlay.
4. Serveur local + parseur de prédiction, puis SMS (permissions runtime, liste blanche d'expéditeurs).
5. UI « show » : plein écran, progression du pré-rendu, bascule automatique vers la lecture.
6. Slots carte (visuels), jusqu'à 4 slots simultanés, cache de rendu.
7. Décider si FFmpegKit reste nécessaire ou si Transformer / MediaCodec suffit.

## Licence

Dépôt privé (`vals34/magic-aruco-android`). Usage personnel. Les bibliothèques tierces conservent leurs licences (OpenCV Apache-2.0, Media3 Apache-2.0, FFmpeg / FFmpegKit plutôt LGPL selon le artifact `full`).

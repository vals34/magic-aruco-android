# Architecture — Magic ArUco

Ce document fige les choix techniques du squelette. Ils pourront évoluer après les premiers essais de rendu.

## Pourquoi un pré-rendu offline (et pas du temps réel)

L'incrustation en direct dans le lecteur (overlay OpenGL par-dessus ExoPlayer) est tentante : zéro délai une fois la prédiction reçue. Elle est écartée en première intention, pour trois raisons.

1. **Qualité.** Un warp calculé frame à frame, avec lissage des coins, interpolation pendant les occultations et un flou de mouvement cohérent avec le plan, se rapproche d'une incrustation « déjà dans le rush ». En temps réel, le moindre jitter de coins, une frame perdue ou un flou mal estimé trahit l'effet.
2. **Fiabilité pendant le show.** Le travail lourd (détection, homographie, encodage) a lieu *avant* que le spectateur regarde. La lecture n'est plus qu'un fichier H.264, prévisible, que Media3 sait lire même si l'appareil thermalise.
3. **Batterie et thermique.** OpenCV + encodage sur 4K / 60 fps en parallèle de la lecture chauffe et peut throttler pile au moment du tour. Le pré-rendu peut tourner écran éteint, éventuellement à résolution maîtrisée.

Le coût est un **délai** (quelques secondes à quelques dizaines de secondes selon durée, résolution et encodeur). Le protocole de scène doit l'intégrer : recevoir la prédiction assez tôt, afficher une progression discrète, éventuellement pré-calculer tout ce qui ne dépend pas encore du texte (trajectoires de marqueurs).

Un mode temps réel pourra être réévalué plus tard comme filet de secours (plan B si le rendu n'a pas le temps de finir).

## Dictionnaire ArUco

**Choix par défaut : `DICT_6X6_250`.**

| | `DICT_6X6_250` (défaut) | `DICT_4X4_50` (alternative) |
|---|---|---|
| Bits utiles | 6×6, 250 identifiants | 4×4, 50 identifiants |
| Faux positifs | Plus rare (plus de bits de contrôle) | Plus exposé, surtout en désordre visuel |
| Taille / distance | Demande un peu plus de pixels nets sur le marqueur | Meilleure détection quand le tag est petit ou un peu flou |
| Usage ici | 4 slots + marge (calibration, repères de scène) | Plans très serrés, beaucoup de mouvement, tags minuscules |

Quatre slots n'ont besoin que de quatre ids : les 250 identifiants de `6x6` laissent de la marge (plusieurs jeux de marqueurs, id de calibration). La robustesse aux faux positifs prime sur la compacité : un id fantôme incrusterait un texte au mauvais endroit, ce qui est bien plus grave qu'une détection manquée (gérée par interpolation).

`DICT_4X4_50` reste l'alternative à activer si les essais sur rushs réels montrent trop de pertes dès que la caméra bouge. Le code passe le dictionnaire en paramètre de `MarkerTracker`.

Impressions : marge blanche d'au moins une cellule, support plat et rigide, éviter les reflets, taille dans l'image d'au moins ~40–60 px de côté autant que possible.

## Pipeline

```mermaid
flowchart TB
  subgraph Entrees
    Base[Vidéo de base<br/>assets/videos]
    Pred[Prédiction<br/>réseau local ou SMS]
    Marks[Marqueurs ArUco<br/>DICT_6X6_250]
  end

  Pred --> Recv[PredictionReceiver]
  Recv --> Slots[Slots 0..3<br/>TEXT ou CARD]
  Slots --> Overlay[SlotOverlay<br/>bitmap plan]
  Base --> Decode[Décodage frame à frame]
  Marks -.-> Detect
  Decode --> Detect[MarkerTracker<br/>ArucoDetector]
  Detect --> Smooth[Lissage coins<br/>EMA / Kalman]
  Smooth --> Interp[Interpolation si perte<br/>courte du marqueur]
  Interp --> Homo[findHomography]
  Overlay --> Warp[warpPerspective]
  Homo --> Warp
  Warp --> Motion[Flou de mouvement<br/>selon displacement]
  Decode --> Compose[Composition + audio d'origine]
  Motion --> Compose
  Compose --> Encode[Encodage H.264/AAC<br/>MediaCodec / Media3 Transformer]
  Encode --> Play[ExoPlayer Media3]
```

Flux de données résumé :

1. `LocalNetworkServer` ou `SmsReceiver` transmet un message normalisé à `PredictionReceiver`.
2. `PredictionReceiver` met à jour au plus 4 `Slot` (`index`, `markerId`, `type`, `content`).
3. `OfflineRenderer` ouvre la vidéo de base, instancie `MarkerTracker` et `SlotOverlay`.
4. Pour chaque frame : niveaux de gris → détection → lissage / interpolation → homographie du rectangle overlay vers les 4 coins → warp → flou éventuel → écriture dans l'encodeur. L'audio est copié ou remuxé.
5. `PlayerController` lit le fichier de sortie.

## Modules

| Package | Responsabilité |
|---|---|
| `communication` | Entrée de la prédiction (TCP/HTTP local, SMS), parseur, état des slots |
| `overlay` | Modèle `Slot` (max 4), rendu 2D texte/carte à projeter |
| `video` | Tracking ArUco, pré-rendu offline, lecture ExoPlayer |
| `ui` | `MainActivity`, permissions selon l'API et le matériel, SAF, edge-to-edge |
| `device` | `DeviceCapabilities` / `RenderPlanner`, CameraX, guidance batterie OEM |

## Modèle de slots

- Au plus **4** slots (`Slot.MAX_SLOTS`).
- Chaque slot a un `index` 0..3 et un `markerId` ArUco (par convention égaux au départ : slot 0 ↔ id 0).
- `SlotType.TEXT` ou `SlotType.CARD`.
- `content` est `null` tant que la prédiction n'est pas arrivée ; le rendu n'est lancé que sur les slots remplis (un show peut n'en utiliser qu'un).

Protocole texte provisoire :

```
slot=0;type=CARD;content=As de pique
```

À durcir : jeton partagé, accusé de réception, encodage SMS (longueur, charset).

## Encodage : Media3 Transformer / MediaCodec uniquement

FFmpegKit n'est **plus une dépendance** du projet.

- L'upstream `com.arthenica:ffmpeg-kit-*` a été retiré le 6 janvier 2025, binaires Maven retirés le 1er avril 2025.
- Le fork `dev.ffmpegkit-maintained` (évalué en 8.1.9) reste un drop-in possible, mais : APK très lourd (dizaines de Mo de `.so` FFmpeg, souvent × plusieurs ABI), licence LGPL à gérer, projet communautaire distinct de l'auteur d'origine, historique juridique évoqué lors du retrait. Sur le squelette initial, FFmpegKit + OpenCV toutes ABI produisaient ~218 Mo en debug.
- Le chemin retenu suffit au besoin réel : décoder une frame, composer en RGBA via OpenCV, **ré-encoder en H.264** et remuxer l'audio d'origine. C'est exactement le rôle de **MediaCodec** et de **Media3 Transformer**, déjà dépendances stables, sans binaire FFmpeg à embarquer, et mieux alignés Play (pages 16 Ko, taille, licences Apache).
- Un flavor Gradle « ffmpeg » pourrait être réintroduit plus tard *si* un filtregraph manquait vraiment. Ce n'est pas le cas aujourd'hui (le texte est rastérisé par `SlotOverlay`, pas par `drawtext`). On évite donc le poids et le risque d'une variante morte.

## Taille APK, ABI et OpenCV

Cible : Moto G Stylus 2022, **arm64-v8a**, Android 11. `minSdk 26` conservé.

- Splits ABI : `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`, **plus un APK universel** pour le sideload quand l'ABI n'est pas connue. L'AAB (`bundleRelease`) laisse Play livrer une seule ABI (l'universel n'est pas poussé sur Play).
- Release : R8 + `shrinkResources`, règles ProGuard pour OpenCV et Media3. Signature debug temporaire pour `assembleRelease`.
- `useLegacyPackaging = false` / `extractNativeLibs=false` : les `.so` restent non compressés dans l'APK et sont chargés plus efficacement (API 23+).
- Strip des symboles natifs via NDK 27.2.12479018 quand il est installé (optionnel en CI).
- OpenCV : AAR officiel `org.opencv:opencv:4.14.0` (ligne 4.x, déjà validée). Il n'existe pas d'artefact Maven « modules réduits ». Un rebuild custom (`core`, `imgproc`, `objdetect`) pourrait alléger `libopencv_java4.so` (~25 Mo arm64) ; c'est reporté, car plus fragile à maintenir qu'un filtrage d'ABI pour l'instant. Pas de saut vers OpenCV 5.x (stabilité).

## Versions

Catalogue `gradle/libs.versions.toml` uniquement, **pas d'alpha / beta / rc**. AGP 8.8.2 + Gradle 8.11.1 + compileSdk 35. Media3 reste en **1.9.4** : à partir de 1.10 le `minCompileSdk` passe à 36, ce qui forcerait un bump d'AGP. Travail conscient, pas un oubli.

## Gestion du flou et du mouvement

- **Lissage des coins.** Filtre **One Euro** (Casiez et al.) : peu de latence sur un mouvement franc, lissage au repos. Un Kalman reste une alternative si les essais terrain le justifient.
- **Perte de marqueur.** Hold / extrapolation linéaire via la dérivée One Euro pendant ~250 ms ; au-delà, le marqueur est considéré perdu (le rendu pourra fondre l'alpha plutôt que laisser un overlay collé).
- **Détection à résolution réduite.** ArUco tourne sur un niveau de gris ramené à 640 px de large, les coins sont reportés en pleine résolution puis raffinés par `cornerSubPix`. Moins de charge CPU sur un milieu de gamme, meilleure stabilité.
- **Buffers réutilisés.** Les `Mat` (niveaux de gris plein / réduit, ids, coins) sont alloués une fois par session, pas à chaque frame.
- **Flou de mouvement.** Déplacement des coins entre `t-1` et `t`, blur directionnel sur l'overlay avant `warpPerspective`.
- **Flou optique / profondeur de champ.** Hors v1, sauf si les rushs le rendent indispensable.

## Risques

- **Qualité d'accroche.** Marqueur trop petit, trop de motion blur dans le rush, occlusions longues : l'interpolation ne suffira pas. Prévoir des rushs de test et, au besoin, passer sur `DICT_4X4_50` ou agrandir les tags.
- **Délai de pré-rendu.** Inacceptable en scène s'il dépasse le rythme du tour. Mesurer tôt ; éventuellement pré-tracker les poses (la prédiction n'arrive qu'à la dernière étape, le warp du bitmap).
- **Permissions SMS.** `RECEIVE_SMS` / `READ_SMS` sont essentiellement incompatibles avec une publication Play. L'appli vise un usage privé / sideload. Le réseau local doit rester le canal principal.
- **Taille native OpenCV.** Après le retrait de FFmpegKit et le split ABI, `libopencv_java4.so` reste le principal poste. Un build custom n'est prévu que si les mesures sur appareil le demandent.
- **Secret de l'effet.** Ne pas versionner les rushs ni les captures de show. Les logs réseau / SMS n'écrivent pas le contenu de la prédiction.
- **Permissions SMS.** Toujours un risque Play ; le serveur local reste le canal principal, avec timeouts, taille max et parseur strict.
- **Service de premier plan.** Sur Android 14+ le type `dataSync` est imposé (le Moto G Stylus 2022 est en API 30, donc non concerné, mais le manifeste est déjà prêt). `POST_NOTIFICATIONS` est demandé à l'exécution sur API 33+.
- **OpenCV AAR.** ArUco est dans `objdetect` depuis 4.7 ; l'init se fait via `OpenCVLoader.initLocal()` au démarrage. Le NDK de strip n'est pas requis pour compiler.
- Le wrapper Gradle **8.11.1** est versionné ; AGP 8.8.2 est compatible avec cette version.

## Exécution, perf runtime et cycle de vie

- `OfflineRenderer.render` s'exécute dans une coroutine sur `Dispatchers.Default`, avec `ensureActive()` et un `Result` plutôt qu'une exception non gérée vers l'UI.
- Le pré-rendu est lancé via `RenderForegroundService` (notification de progression) et `RenderWorker` (travail unique WorkManager, politique `KEEP`) pour survivre à l'écran éteint ou à une éviction.
- ExoPlayer est créé dans `onStart` et **relâché dans `onStop`**, afin de libérer le décodeur matériel dès que l'activité n'est plus visible.
- StrictMode (`detectAll`, `penaltyLog`) est actif en debug uniquement.
- Serveur local : `SO_TIMEOUT` à l'acceptation (pour rester annulable), timeout client 5 s, ligne limitée à 512 octets, validation par `PredictionParser`, relance avec backoff si le bind échoue.
- Tests JVM (`./gradlew test`) sur le parseur, les slots et le filtre One Euro ; CI GitHub Actions sur `assembleDebug` + `test`.


## Compatibilité multi-appareils

L'appli ne cible plus un seul téléphone. Décisions :

- **minSdk 26 / targetSdk 35.** Media3 Transformer 1.9.4 est en min 23 ; on ne descend pas sous 26 (permissions runtime, notification channels, `isLowRamDevice` déjà stables).
- **Permissions.** SMS demandées seulement si `FEATURE_TELEPHONY`. `POST_NOTIFICATIONS` à partir d'API 33. Le type de service de premier plan est `dataSync` jusqu'à API 34 inclus, `mediaProcessing` à partir d'API 35 (les deux sont déclarés dans le manifeste). Pas d'accès stockage large : import SAF.
- **Matériel.** `DeviceCapabilities` interroge `MediaCodecList` (H.264 Baseline, capacités largeur/hauteur/FPS) et `ActivityManager` (RAM, low-RAM, cœurs). `RenderPlanner` (logique pure, testée) choisit la résolution, le nombre de threads et le mode logiciel. Caméra via CameraX uniquement, jamais requise à l'installation.
- **OEM.** Xiaomi, Samsung, Huawei (et voisins) : le pré-rendu peut être tué écran éteint malgré le FGS. L'UI propose d'ouvrir les réglages batterie ; le mode opératoire (autostart, verrouillage dans les récents) est décrit à l'utilisateur. WorkManager est en `setExpedited` avec `RUN_AS_NON_EXPEDITED_WORK_REQUEST` si le quota est épuisé.
- **Écrans.** Activité redimensionnable, layouts `layout-land` et `layout-sw600dp`, edge-to-edge + `windowLayoutInDisplayCutoutMode=shortEdges` (API 27+).

## Hors périmètre du squelette

Flashage d'appareils, publication, backend cloud, synchronisation multi-devices au-delà du LAN / SMS, et tout ce qui ferait sortir la prédiction d'un canal local contrôlé.

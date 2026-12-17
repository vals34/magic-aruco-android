# magic-aruco-android : plan v0.6.0 (phase 1)

Rédigé le 17 déc. 2026 (UTC+3). Branche du squelette : `plan/v0.6-skeleton`. Dépôt PUBLIC : aucun secret dans git.

## 1. Audit : pourquoi la 0.5.1 « ne marche pas »

Le dépôt compile (`./gradlew test lint assembleDebug assembleRelease` : BUILD SUCCESSFUL, tests JVM verts) ; les problèmes sont fonctionnels :

1. **Il n'y a pas d'émetteur.** Seul un serveur TCP brut (`communication/LocalNetworkServer.kt`, port 8742) attend une ligne texte `slot=0;type=TEXT;content=…`. Aucun écran pour envoyer, aucune IP ni code affichés, pas de découverte réseau, pas d'accusé de réception. En pratique on ne peut rien envoyer sans netcat.
2. **Pas de génération des marqueurs dans l'appli.** Seul `tools/generate_markers.py` (PC). Ni PDF, ni partage.
3. **Le marqueur reste visible dans la vidéo.** `overlay/SlotOverlay.kt` : en TEXT, fond transparent (texte blanc seul) → le carré noir/blanc ArUco reste dessous. En CARD, carte à marges de 4 %, coins arrondis et bord « adouci » (`featherFraction`) → les coins et le bord noir du marqueur dépassent. Le tour est grillé à chaque fois.
4. **Pas d'enchaînement automatique.** À la réception (`PredictionReceiver`), rien ne se passe : il faut appuyer sur « Rendu » puis « Lire » (`ui/MainActivity.kt`). `previewFile()` lit le fichier le plus récent (base ou résultat) : risque de jouer la vidéo de base sans prédiction.
5. **Détection refaite au moment du show.** `video/OfflineRenderer.kt` (707 lignes) détecte les marqueurs pendant le rendu : lent au pire moment, et un raté de détection = overlay absent. Aucune analyse préalable ni rapport de qualité (« marqueur 2 vu sur 40 % des images »).
6. **Pipeline YUV écrit à la main, fragile selon les téléphones.** Décodage/encodage MediaCodec avec gestion manuelle des formats couleur, strides, crop, `COLOR_QCOM_SEMIPLANAR`… (`OfflineRenderer.readFrame/fillEncoderInput`, `YuvConverter.kt`). Exception explicite sur format décodeur inconnu ; vidéos HDR/10 bits des téléphones récents non gérées. C'est exactement ce que Media3 Transformer gère déjà.
7. **Rendu lancé deux fois et état perdu.** `startRender()` démarre `RenderForegroundService` ET `RenderWorker` ; le worker relance le service depuis l'arrière-plan (interdit à partir d'Android 12 → `ForegroundServiceStartNotAllowedException`). Les slots ne vivent qu'en mémoire (`PredictionReceiver`) : si le process est tué, `START_REDELIVER_INTENT` relance un rendu… sans prédiction.
8. **Pas d'enregistrement vidéo dans l'appli** (CameraX déclaré mais `device/CameraAccess.kt` ne filme rien), pas de choix de rôle, pas de réglage des slots.
9. **Aucun test sur vraie vidéo ni sur appareil/émulateur** : les tests JVM ne couvrent que de la logique pure ; rien ne vérifie qu'un marqueur filmé est trouvé puis caché.
10. **Signature debug** : la 0.5.1 est signée avec la clé debug → la 0.6.0 (clé release) demandera de désinstaller l'ancienne.

Conclusion : on **réécrit** l'UI, le lien et le rendu ; on **garde** la géométrie/filtrage éprouvés (OneEuroFilter, QuadMath, MotionBlur en référence, PredictionParser pour le format SMS) et OpenCV pour la détection.

## 2. Briques existantes réutilisées (évaluation)

| Candidat | Dépôt / licence | Activité | Téléphones | Vidéo enregistrée ? | Effort | Verdict |
|---|---|---|---|---|---|---|
| OpenCV ArUco (`objdetect.ArucoDetector`) via AAR officiel `org.opencv:opencv:4.14.0` | github.com/opencv/opencv, Apache-2.0 | très actif (déc. 2026) | tous (CPU, arm64/armv7) | oui, image par image | faible (déjà intégré) | **Détection principale** |
| Media3 Transformer + effet GL perso (`BaseGlShaderProgram`, comme `AlphaScaleShaderProgram` ; démo `demos/transformer`) | github.com/androidx/media, Apache-2.0 | très actif | API 21+, GLES 2/3, codecs matériels, HDR→SDR | oui (c'est son rôle) | moyen (un shader + une homographie par frame) | **Rendu principal** |
| Rendu CPU actuel (OfflineRenderer + MediaCodec) | ce dépôt, MIT | – | dépend des codecs | oui | déjà écrit | **Secours de rendu** si le GL échoue |
| ARCore Augmented Images + SceneView | google-ar/arcore-android-sdk (licence Google), sceneview/sceneview Apache-2.0 | actifs | **seulement les appareils certifiés ARCore avec Play Services** (pas les Huawei sans GMS) | **non pour une vidéo importée** : le mode Playback ne relit que des sessions enregistrées par ARCore | élevé | Rejeté (appareils + vidéos importées) |
| CVGLBasedSimpleAndroidAR | forestsen/…, MIT | 2019, abandonné | caméra live | non | élevé (C++/OpenCV 4.1) | Rejeté, lecture seule pour le shader |
| RivoLink/Aruco-Android | sans licence | 2023 | caméra live | non | – | Rejeté (pas de licence) |
| openpnp/opencv (Java + natifs desktop) | github.com/openpnp/opencv, BSD/Apache | 2024 | – (JVM) | oui | faible | **Tests JVM du module vision** |
| zxing-android-embedded (QR) | journeyapps, Apache-2.0 | 2024, stable | tous, sans Google Play | – | faible | **QR d'appairage** |
| NsdManager (mDNS) + sockets | Android, plateforme | – | tous | – | faible | **Découverte réseau** (+ broadcast UDP de secours). Nearby Connections rejeté (exige Google Play Services). |
| Cartes CC0 | AustinGabriel/Public-Domain-and-CC0-Playing-Cards, CC0-1.0 (SVG+PNG, 2026) | 2026 | – | – | faible | **Faces de cartes** |
| Police manuscrite | Google Fonts « Caveat » / « Kalam », OFL-1.1 | – | – | – | faible | **Texte « écrit à la main »** |
| android-emulator-runner | ReactiveCircus, Apache-2.0 | très actif | – | – | faible | **Tests émulateur en CI** (KVM sur GitHub) |
| Enregistrement vidéo | CameraX `VideoCapture`/`Recorder` (androidx, Apache-2.0), d'après le sample camera-samples/CameraXVideo | actif | API 21+ | – | faible | **Tournage de la vidéo de base** |
| Lecture | Media3 ExoPlayer, Apache-2.0 | actif | tous | – | déjà là | **Lecture** |
| PDF des marqueurs | `android.graphics.pdf.PdfDocument` + bits du marqueur via `Objdetect.generateImageMarker` ; PNG release via `tools/generate_markers.py` (cv2.aruco) existant | – | tous | – | faible | **Feuille à imprimer** |

**Approche principale** : OpenCV ArUco pour l'analyse (une fois, avant le show) + Media3 Transformer avec effet GL d'homographie pour le rendu.
**Secours** : même analyse + rendu CPU (OfflineRenderer réduit : il lit TrackData au lieu de redétecter). Si ArUco accroche mal sur les vraies vidéos : dictionnaire `DICT_APRILTAG_36h11` (même API OpenCV, plus robuste au flou).

## 3. Architecture cible (4 modules Gradle, 3 développeurs)

```
:vision (JVM pur)  <──  :render (Android lib)  <──┐
                                                  ├── :app (UI, intégration)
:link (Android lib, cœur JVM-testable)  <─────────┘
```

Idée clé : **analyse avant le show** (base.mp4 → track.bin, avec rapport de qualité), **rendu pendant le show** sans détection (décodage → overlay → encodage), puis lecture.
L'overlay couvre toujours le marqueur **et sa marge blanche imprimée** (`MarkerSheet.QUIET_ZONE_RATIO`), opaque, papier teinté selon la luminosité mesurée autour du marqueur.

### :vision (W1) — `vision/` , paquet `com.vals34.magic.vision`
Responsabilités : détection ArUco, suivi offline (lissage aller-retour, trous ≤ 400 ms comblés par interpolation, fondu au-delà), homographies, géométrie des slots, données de la feuille de marqueurs, sérialisation de la piste, compositeur CPU de référence (pour les tests et le rendu de secours).
API (déjà dans le squelette) :
```kotlin
data class Pt(x: Float, y: Float); data class Quad(tl, tr, br, bl)
class GrayFrame(width: Int, height: Int, data: ByteArray, rowStride: Int)
object Homography { fun fromQuads(src: Quad, dst: Quad): FloatArray; fun apply(h, p): Pt; fun invert(h): FloatArray }
data class SlotPlacement(markerId: Int, scale = 1f, dx = 0f, dy = 0f, coverMargin = 0.25f)
object SlotGeometry { fun overlayQuad(marker: Quad, placement: SlotPlacement): Quad }
interface MarkerDetector { fun detect(frame: GrayFrame): List<RawDetection> }   // impl OpenCvArucoDetector
interface FrameSource : AutoCloseable { width; height; rotationDegrees; durationUs; fun nextGray(): Pair<Long, GrayFrame>? }
class TrackAnalyzer(detector, config) { fun analyze(source, onProgress, isCancelled): AnalysisReport }
data class TrackData(width, height, rotationDegrees, frames: List<FrameTrack>) { fun at(ptsUs): FrameTrack? }
object TrackCodec { fun write(track, out); fun read(input): TrackData }
object MarkerSheet { QUIET_ZONE_RATIO; DEFAULT_IDS; fun markerBits(id, dictionary): Array<BooleanArray> }
```
À garder : `OneEuroFilter`, `QuadMath`, `MotionBlur`, `AlphaBlend`, `FrameTiming` (+ leurs tests) déplacés ici. À jeter : détection dans le rendu, `MarkerTracker` (remplacé par TrackAnalyzer).
Tests : JVM (`./gradlew :vision:test`) avec openpnp OpenCV, **sur les vraies vidéos ArUco publiques** collectées par l'autre agent (`testdata/footage/`, non commitées, récupérées par script avec leurs licences) : taux de détection, gigue des coins, trous comblés, et après composition CPU, absence de marqueur (re-détection ArUco = 0 sur toutes les frames rendues). Images d'exemple écrites dans `build/test-results-media` et copiées vers /workspace/magic-aruco-results/.

### :render (W1) — `render/` , paquet `com.vals34.magic.render`
Responsabilités : `BaseVideoAnalyzer` Android (MediaExtractor/MediaCodec → plan Y seulement, ce qui évite tout le casse-tête des formats couleur → TrackAnalyzer), `Media3PredictionRenderer` (Transformer + `BaseGlShaderProgram` : pour chaque frame, homographie de chaque slot depuis `TrackData.at(pts)`, échantillonnage de la texture overlay, audio copié, HDR tone-mappé), `OverlayFactory` (texte en police manuscrite OFL, cartes CC0, nombres), rendu CPU de secours.
API : `PredictionRenderer.render(RenderRequest): Flow<RenderProgress>`, `BaseVideoAnalyzer.analyze(Uri): Flow<AnalysisProgress>`, `OverlayFactory.text/card` (dans le squelette).
Tests : instrumentés sur émulateur (`connectedDebugAndroidTest`) avec une vraie vidéo : rendu complet, durée < 1,5× la vidéo sur émulateur, re-détection ArUco = 0 dans la sortie, audio présent, rotation conservée.

### :link (W2) — `link/` , paquet `com.vals34.magic.link`
Responsabilités : appairage (QR `magic://host:port?c=123456&k=<secret>` ou code à 6 chiffres + découverte NSD `_magicaruco._tcp`, broadcast UDP de secours, IP manuelle en dernier recours), messages JSON ligne par ligne signés HMAC-SHA256 avec le secret d'appairage, accusé de réception, statut du récepteur renvoyé à l'émetteur (rendu x %, prêt), reconnexion automatique, SMS de secours (format compact `MA1 0:C:QH 1:T:Paris`, réutilise l'idée de `PredictionParser`).
API : `ReceiverEndpoint`, `EmitterEndpoint`, `Discovery`, `PairingInfo`, `PredictionCodec`, `Prediction`, `SlotContent`, `ReceiverStatus` (dans le squelette).
À garder : timeouts/taille max de `LocalNetworkServer`, liste blanche de `SmsReceiver`. À jeter : protocole texte non signé.
Tests : JVM (sockets en boucle locale : envoi → ack, mauvais secret rejeté, message trop long, coupure/reconnexion, codec SMS aller-retour) + instrumenté (NSD sur émulateur, émetteur et récepteur dans le même test).

### :app (W3) — `app/`
Responsabilités : UI française en Jetpack Compose (Material 3) : choix du rôle au démarrage ; **Récepteur** : 1) feuille de marqueurs (PDF via PdfDocument, partager/imprimer), 2) vidéo de base (filmer avec CameraX ou importer), 3) analyse avec rapport lisible et aperçu des marqueurs trouvés, 4) réglage des slots (type, taille, décalage, aperçu sur une image), 5) mode show (écran neutre, code + QR d'appairage, à la réception : rendu en service de premier plan type `mediaProcessing`, puis vidéo chargée en pause sur la 1re image, lecture d'un tap) ; **Émetteur** : scan QR/code, sélecteur discret (grille 52 cartes en 2 taps, texte, nombre), envoi, vibration quand le récepteur est prêt. Projet persistant (base.mp4, track.bin, slots.json, prédiction en attente) pour survivre à un kill.
À garder : `DeviceCapabilities`, `RenderPlanner`, `OemBackgroundHelper`, ExoPlayer. À jeter : MainActivity actuelle, double lancement service+worker (un seul service ; WorkManager supprimé).
Code contre des faux (`FakePredictionRenderer`, `FakeReceiverEndpoint`) tant que W1/W2 ne sont pas fusionnés.
Tests : Compose UI tests + test instrumenté bout en bout : importer une vraie vidéo → analyse → émetteur (en process) envoie « dame de cœur » → rendu → ExoPlayer joue la sortie ; captures d'écran sauvegardées.

## 4. Branches et intégration
- `plan/v0.6-skeleton` : squelette (modules, interfaces, catalogue de versions, CI). À fusionner dans `main` en premier par l'intégrateur.
- `feat/vision-render` (W1 : `vision/`, `render/` uniquement), `feat/link` (W2 : `link/`), `feat/app` (W3 : `app/`). Chacun ne touche **que son dossier**. Toute modif de `settings.gradle.kts`, `gradle/libs.versions.toml`, CI ou d'une interface publique passe par l'intégrateur (petite PR dédiée), pour éviter les conflits.
- Une PR par module ; l'intégrateur fusionne dans l'ordre vision/render → link → app (rebase de app à chaque fois).

## 5. Boucle test → correction → retest (obligatoire, à chaque PR et à chaque fusion)
1. Local (box) : `./gradlew test lint assembleDebug` doit passer avant tout push.
2. CI GitHub Actions (`ci/github-ci.yml`, à copier dans `.github/workflows/` avec un jeton qui a le droit « workflow », dépôt public = minutes gratuites) : job « tests » (JVM + lint + APK) puis job « emulator » (API 30 x86_64 avec KVM via android-emulator-runner) qui lance `connectedDebugAndroidTest`. Une PR rouge n'est jamais fusionnée ; on corrige puis on relance.
3. Après chaque fusion sur main : CI complète + rendu des vraies vidéos de test, captures et vidéos de sortie copiées dans /workspace/magic-aruco-results/<date>/ et vérifiées (aucun marqueur visible).
4. Avant release : test à deux émulateurs (émetteur → récepteur sur le réseau émulé) dans la CI, puis test sur un vrai téléphone par Val.
La box n'a pas KVM : l'émulateur y démarre en émulation logicielle (très lent, system_server instable) → on s'en sert seulement pour des vérifs ponctuelles ; la vraie boucle émulateur tourne en CI.

## 6. Release v0.6.0
- `versionName 0.6.0`, `versionCode 7` ; APK release : arm64-v8a, armeabi-v7a, universel (x86/x86_64 seulement en debug pour l'émulateur).
- Signature : nouvelle clé release créée sur la box dans `/home/box/secrets/magic-aruco/release.jks` (hors dépôt), lue via `keystore.properties` (gitignoré) ou variables d'environnement ; jamais dans git. `.gitignore` couvre déjà `*.jks`, `*.keystore`, `local.properties`, `keystore.properties`.
- Release GitHub `v0.6.0` : les 3 APK + `marqueurs-aruco-6x6-A4.pdf` + PNG ; README français avec un guide « comment faire le tour ». Prévenir : désinstaller la 0.5.1 (signée debug) avant d'installer.

## 7. Risques
- **Pas de KVM sur la box** : émulateur local quasi inutilisable → tests émulateur en CI GitHub.
- **OpenCV JVM (openpnp 4.9) ≠ AAR Android (4.14)** : on n'utilise que l'API stable (ArucoDetector, cornerSubPix, generateImageMarker) ; les tests instrumentés vérifient avec la vraie AAR.
- **Effet GL Media3** sur vieux GPU / pilotes : secours CPU prévu, choisi automatiquement si le rendu GL échoue.
- **Réalisme** : lumière, flou de mouvement et grain différents entre overlay et vidéo → teinte du papier mesurée, flou directionnel repris de MotionBlur, léger bruit ; à juger sur vraie vidéo.
- **Accroche** : marqueur trop petit (< ~40 px de côté) ou trop flou → le rapport d'analyse le dit avant le show ; conseil de taille d'impression dans le guide.
- **Réseau du lieu** : Wi-Fi qui isole les clients → partage de connexion d'un des deux téléphones, puis SMS.
- **Taille APK** : OpenCV ~25 Mo par ABI ; acceptable pour la 0.6.0.
- **Vidéos de test** : dépend de l'agent qui collecte des vidéos ArUco publiques (licences à noter).

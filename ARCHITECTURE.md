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
  Compose --> Encode[Encodage H.264/AAC<br/>FFmpegKit fork ou MediaCodec / Transformer]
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
| `ui` | `MainActivity`, permissions, déclenchement écoute / rendu / lecture |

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

## Encodage : FFmpegKit, fork, ou MediaCodec

Trois options coexistent dans le squelette.

### Statut FFmpegKit (vérifié en novembre 2026)

- **Upstream retiré.** Le 6 janvier 2025, Taner Sener a annoncé la fin de [arthenica/ffmpeg-kit](https://github.com/arthenica/ffmpeg-kit/). Les binaires Maven (Android, iOS, etc.) ont été retirés selon un calendrier achevé le **1er avril 2025**. La coordonnée `com.arthenica:ffmpeg-kit-*` ne se résout plus.
- **Fork communautaire (retenu pour le squelette).** [`dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.9`](https://github.com/ffmpegkit-maintained/ffmpeg) : drop-in (même package `com.arthenica.ffmpegkit`), SDK 35, alignement pages 16 Ko, publié sur Maven Central. Ce n'est **pas** le projet de l'auteur d'origine. Pinner la version exacte (plusieurs lignes 6.0 / 7.1 / 8.1 coexistent).
- **FFmpegKitNext.** Continuation officielle de l'auteur, **sources uniquement** : il faut construire l'AAR localement (Nix, etc.). Plus « canonique », moins pratique pour un squelette Gradle.
- **Media3 Transformer / MediaCodec.** Voie Android native, déjà en dépendance (`media3-transformer`). Moins souple qu'un filtregraph FFmpeg, mais pas de binaire natif FFmpeg à embarquer, meilleure intégration Play (pages 16 Ko, tailles d'APK, licenses). C'est l'alternative à privilégier si le pipeline se limite à « frames RGBA + piste audio d'origine → MP4 ».

Recommandation : prototyper l'encodage avec **Transformer / MediaCodec** ; ne garder FFmpegKit (fork) que si un filtre ou un cas d'encodage manque vraiment (drawtext côté FFmpeg n'est d'ailleurs pas l'approche retenue : le texte est rastérisé par `SlotOverlay` puis warpé dans OpenCV).

## Gestion du flou et du mouvement

- **Lissage des coins.** EMA dans un premier temps (simple, latence réglable), Kalman si l'EMA sous-lisse les accélérations de caméra.
- **Perte de marqueur.** Si le trou est court (quelques frames), interpoler / extrapoler la pose à partir de l'historique ; au-delà, fondre l'overlay (alpha) plutôt que de laisser un tag « collé » au dernier endroit.
- **Flou de mouvement.** Estimer le déplacement des coins entre frames `t-1` et `t`, appliquer un blur directionnel (ou un accumulateur de warps intermédiaires) sur l'overlay avant composition, pour qu'il aie la même traîne que le décor.
- **Flou optique / profondeur de champ.** Hors v1, sauf si les rushs le rendent indispensable (marqueurs volontairement un peu soft).

## Risques

- **Qualité d'accroche.** Marqueur trop petit, trop de motion blur dans le rush, occlusions longues : l'interpolation ne suffira pas. Prévoir des rushs de test et, au besoin, passer sur `DICT_4X4_50` ou agrandir les tags.
- **Délai de pré-rendu.** Inacceptable en scène s'il dépasse le rythme du tour. Mesurer tôt ; éventuellement pré-tracker les poses (la prédiction n'arrive qu'à la dernière étape, le warp du bitmap).
- **Permissions SMS.** `RECEIVE_SMS` / `READ_SMS` sont essentiellement incompatibles avec une publication Play. L'appli vise un usage privé / sideload. Le réseau local doit rester le canal principal.
- **FFmpegKit.** Dépendance native lourde, historique juridique / patents évoqué par l'auteur lors du retrait, forks communautaires à auditer (licence LGPL du `full`, mises à jour sécu, pages 16 Ko). Préférer Transformer dès que possible.
- **Secret de l'effet.** Ne pas versionner les rushs ni les captures de show. Attention aux logs qui reproduiraient le contenu de la prédiction.
- **OpenCV AAR.** `org.opencv:opencv` sur Maven Central fournit le module principal (ArUco est dans `objdetect` depuis OpenCV 4.7). Vérifier au premier sync que `ArucoDetector` est bien présent dans l'AAR 4.14.0 ; sinon basculer sur le SDK Android officiel ou un build avec contrib.
- **Pas de wrapper Gradle** dans ce dépôt : la première compilation devra le générer (Android Studio ou `gradle wrapper`).

## Hors périmètre du squelette

Flashage d'appareils, publication, backend cloud, synchronisation multi-devices au-delà du LAN / SMS, et tout ce qui ferait sortir la prédiction d'un canal local contrôlé.

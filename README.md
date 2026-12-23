# Magic ArUco

Application Android (Kotlin, Jetpack Compose) de magie / mentalisme. Une **vidéo tournée à l'avance** semble déjà contenir la prédiction : un texte manuscrit, une carte à jouer ou un nombre. En réalité, des **marqueurs ArUco** imprimés et posés dans la scène marquent jusqu'à **4 emplacements**. L'appli y incruste la prédiction **après** l'avoir reçue, puis joue la vidéo rendue.

> **Version 0.7.0 : préversion.** Tests automatiques (JVM sur vraies vidéos, émulateur Android en CI). Les 0.6.x ont été essayées sur de vrais téléphones ; la 0.7 doit l'être à son tour. Faites une répétition complète avant tout spectacle.

## Nouveau en 0.7 : « Galerie »

- **Deux icônes, un seul APK** (même `applicationId`, s'installe par-dessus la 0.6.1) :
  - **Galerie** (icône « photo_library ») : téléphone de show. Ouvre **directement** la galerie, sans menu ni choix de rôle.
  - **Télécommande** (icône « settings_remote ») : usage opérateur (émetteur, préparation de la vidéo, appairage, réglages).
  - Sur le téléphone de show, on peut **masquer l'icône Télécommande** : *Réglages → Galerie (mode spectacle) → Masquer l'icône « Télécommande »*. Pour la retrouver : Galerie → **appui long sur le titre « Vidéos »** (menu opérateur) → Réglages → décocher. (Ou, depuis un PC : `adb shell pm enable com.vals34.magic/.ui.MainActivity`.)
- **Galerie** : les vraies vidéos du téléphone (DCIM/Camera, Movies, etc., via MediaStore, permission « vidéos » demandée au premier lancement), avec miniatures, durées et dates. La **vidéo du tour est en 3e position**, datée entre la 2e et la 3e vidéo réelle et nommée comme ses voisines (ex. `VID_20261214_183012`). Sa miniature est une vraie image de la vidéo de base, marqueurs effacés. Elle n'est jamais ajoutée à la vraie galerie du téléphone (fichier privé de l'appli).
- **Code** : toucher la vidéo du tour demande un code (« Dossier sécurisé »). **Code par défaut : 1234**, modifiable (4 à 8 chiffres) dans les Réglages, stocké haché. Ensuite un écran **« Analyse de la médiathèque… »** (barre orange indéterminée, dossiers réels qui défilent, **aucun pourcentage**) cache le rendu jusqu'à ce que la vidéo soit prête, puis la lecture démarre. Appui long sur cet écran = mode show opérateur (appairage, état).
- **Lecteur façon VLC** (Media3 ExoPlayer, sans code ni logo VLC) : tap = contrôles, double tap gauche/droite = −10 s / +10 s, glissé vertical gauche = luminosité, droite = volume, glissé horizontal = avance/recul, barre orange, verrou, format d'image, lecture automatique.
- **Remplacement du marqueur** : le marqueur est effacé **image par image avec le papier filmé autour de lui** (interpolation de bord « Coons patch » sur un anneau dans la marge blanche, lumière et ombre suivies), puis la prédiction est **imprimée en mode produit** (l'encre prend l'éclairage, le blanc de la carte devient le papier réel). Les **marqueurs sans prédiction sont effacés** aussi. Homographie inverse par pixel (perspective exacte). Un emplacement ne peut plus partager son marqueur avec un autre (échange automatique dans le réglage, réattribution au rendu).
- **Diagnostic** : *Réglages → Diagnostic : dessiner les coins suivis* trace en vert le marqueur suivi et en rouge la zone remplacée dans la vidéo rendue.
- Plus aucun pourcentage de progression en mode show, sur l'émetteur ni dans la notification (« Analyse de la médiathèque… »).

Crédits des icônes : [THIRD_PARTY.md](THIRD_PARTY.md).

## Comment ça marche

1. **Avant le spectacle**, le téléphone qui jouera la vidéo (le *récepteur*) filme ou importe la vidéo de base, puis l'**analyse une seule fois** : il repère les marqueurs sur chaque image et enregistre leur trajectoire (`track.bin`) avec un rapport de qualité.
2. **Pendant le tour**, un second téléphone (l'*émetteur*) envoie la prédiction en deux gestes.
3. Le récepteur fait le **rendu hors ligne** : il pose sur chaque marqueur une image opaque (carte, texte ou nombre) qui couvre aussi sa marge blanche, en suivant la perspective. Il n'y a aucune détection pendant le show.
4. Quand la vidéo est **prête**, l'émetteur vibre. Un tap sur le récepteur lance la lecture. La vidéo de base n'est jamais affichée.

## Les deux rôles

- **Récepteur** (le téléphone montré au public) : feuille de marqueurs, tournage guidé ou import, analyse, réglage des emplacements, mode show (QR et code d'appairage, puis lecture du résultat).
- **Émetteur** (le téléphone discret) : appairage par QR ou par code à 6 chiffres, choix d'une carte, d'un texte ou d'un nombre par emplacement, envoi, suivi en direct (reçu → préparation x % → prêt → en lecture), « Rejouer » et « Nouveau tour ».

## Guide du tour, pas à pas

1. **Imprimer la feuille de marqueurs.** Côté récepteur : *Feuille de marqueurs* → PDF A4 (marqueurs ArUco `DICT_6X6_250`, numéros 0 à 3). La feuille est aussi jointe à chaque release (`marqueurs-aruco-6x6-0-3-A4.pdf` / `.png`). Imprimez à 100 %, sans « ajuster à la page ».
2. **Placer les marqueurs** dans le décor (carnet, cadre, dos de carte, écran…). Gardez la marge blanche autour de chaque marqueur.
3. **Filmer la vidéo de base** avec l'appli (point vert ou rouge par marqueur, alerte si un marqueur est trop petit) ou importer une vidéo existante.
4. **Lancer l'analyse** et lire le rapport : vert = bon, orange = utilisable avec des pertes, rouge = à refaire. Il indique pour chaque marqueur le pourcentage d'images détectées et la plus longue perte.
5. **Régler les emplacements** (jusqu'à 4) : marqueur associé, type (texte manuscrit, carte ou nombre), valeur par défaut, échelle et décalage.
6. **Appairer l'émetteur** : en mode show, le récepteur affiche un QR et un code à 6 chiffres. L'émetteur scanne le QR ou tape le code. Les deux téléphones doivent être sur le même Wi-Fi ou sur le partage de connexion de l'un d'eux (utile si le Wi-Fi de la salle isole les appareils). Aucun accès Internet n'est nécessaire.
7. **Envoyer la prédiction** depuis l'émetteur (par exemple « Dame de cœur »). Le rendu démarre aussitôt sur le récepteur, et l'émetteur vibre quand la vidéo est prête.
8. **Jouer** : un tap sur le récepteur lance la vidéo rendue. Un appui long revient à l'attente pour un nouveau tour.

Secours SMS : le récepteur accepte aussi une prédiction par SMS signé avec la clé d'appairage (anti-rejeu, fenêtre de 30 min, liste blanche d'expéditeurs dans les réglages).

## Conseils pour une bonne détection

- **Taille** : chaque marqueur doit mesurer **au moins 55 px de côté** dans la vidéo (équivalent 1080p). Plus il est grand, mieux c'est.
- **Lumière** : un éclairage franc et régulier, sans reflet sur le papier. Évitez le contre-jour et le flou de bougé.
- **À plat** : collez la feuille sur un support rigide. Un marqueur courbé ou plié est mal détecté.
- Gardez les marqueurs **entièrement dans le cadre** et évitez de les masquer longtemps : l'appli comble les courtes pertes, pas les longues.
- Vérifiez toujours le rapport d'analyse, puis faites un essai complet avant le show.

## Installation

Téléchargez l'APK depuis la [page des releases](https://github.com/vals34/magic-aruco-android/releases) :

- `magic-aruco-<version>-arm64-v8a.apk` : la plupart des téléphones récents (64 bits) ;
- `magic-aruco-<version>-armeabi-v7a.apk` : uniquement les anciens téléphones 32 bits.

Android 8.0 (API 26) minimum. L'appli fonctionne sans les services Google Play.

### Dépannage : « App not installed » / échec d'installation

- **Ancienne version ou build de développement déjà installé** : depuis la 0.6.0, les APK de release sont signés avec une clé de release (CN=vals34) ; la 0.5.1 (et tout build `assembleDebug`) est signée en debug avec une autre clé. Android refuse alors la mise à jour avec le code `INSTALL_FAILED_UPDATE_INCOMPATIBLE` (« signatures do not match previously installed version »). Il faut désinstaller l'ancienne application (les données locales sont perdues, l'appairage est à refaire), puis installer le nouvel APK :

  ```
  adb uninstall com.vals34.magic
  adb install magic-aruco-<version>-arm64-v8a.apk     # ex. 0.7.0
  ```

- **Téléphone 64 bits uniquement** (sans support 32 bits, par exemple Pixel 7 et suivants) : l'APK `armeabi-v7a` est refusé avec `INSTALL_FAILED_NO_MATCHING_ABIS` ; utilisez `arm64-v8a`.
- Le gestionnaire de fichiers d'Android n'affiche généralement qu'un message générique ; pour obtenir le code exact d'un échec, lancez `adb install -r magic-aruco-<version>-arm64-v8a.apk` (débogage USB activé).

## Développement

Modules : `:vision` (JVM pur : détection OpenCV ArUco, suivi par flux optique, `track.bin`), `:render` (Android : analyse MediaCodec, rendu Media3 Transformer + effet GL), `:link` (appairage, protocole JSON signé HMAC, accusés et statuts, découverte NSD + UDP, SMS) et `:app` (interface Compose en français, service de rendu unique). Voir [PLAN-v0.6.md](PLAN-v0.6.md) et [ARCHITECTURE.md](ARCHITECTURE.md).

```
./gradlew test lint assembleDebug      # tests JVM, lint, APK debug
./gradlew connectedDebugAndroidTest    # tests émulateur (lancés par la CI GitHub, avec KVM)
```

Le test `EndToEndTest` enchaîne, sur une vraie vidéo versionnée, import → analyse → prédiction → rendu → ré-détection, puis un échange émetteur ↔ récepteur en boucle locale jusqu'à « prêt ». Aucune vidéo de test n'est générée : seules de vraies vidéos publiques sont utilisées.

Pour signer une release, la clé et ses mots de passe restent **hors du dépôt** : `MAGIC_KEYSTORE_PROPERTIES=/chemin/keystore.properties ./gradlew :app:assembleRelease`.

## Projets réutilisés et licences

| Élément | Source | Licence |
|---|---|---|
| Détection ArUco, génération des marqueurs | [OpenCV](https://github.com/opencv/opencv) (AAR Android ; [openpnp/opencv](https://github.com/openpnp/opencv) pour les tests JVM) | Apache-2.0 / BSD-3 |
| Rendu vidéo, effet GL, lecture | [androidx/media](https://github.com/androidx/media) (Media3 Transformer, ExoPlayer) | Apache-2.0 |
| Caméra | [CameraX](https://developer.android.com/jetpack/androidx/releases/camera) (d'après android/camera-samples) | Apache-2.0 |
| Scan et affichage du QR | [journeyapps/zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded) | Apache-2.0 |
| Découverte locale | Android NsdManager (plateforme) | Apache-2.0 |
| Police manuscrite | [Caveat](https://github.com/googlefonts/caveat) (Google Fonts) | SIL OFL-1.1 |
| Faces des cartes | [AustinGabriel/Public-Domain-and-CC0-Playing-Cards](https://github.com/AustinGabriel/Public-Domain-and-CC0-Playing-Cards) | CC0-1.0 |
| Vidéos ArUco des tests | [nishant-1-5/aruco_detection](https://github.com/nishant-1-5/aruco_detection) (et, dans `testkit/`, d'autres vidéos publiques avec leur licence) | BSD-2-Clause, etc. |
| Émulateur de la CI | [ReactiveCircus/android-emulator-runner](https://github.com/ReactiveCircus/android-emulator-runner) | Apache-2.0 |

Détail par module : [render/THIRD_PARTY.md](render/THIRD_PARTY.md), `link/README.md`, `app/src/main/assets/licenses/`.

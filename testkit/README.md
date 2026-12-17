# Testkit : vidéos réelles + évaluateur

Jeu de test pour le pipeline magic-aruco (détection des marqueurs ArUco, suivi,
incrustation). Tout est dans ce dossier `testkit/`.

**Aucune vidéo synthétique.** Tous les clips sont des extraits de vidéos réelles
publiques (découpe temporelle, réencodage H.264, suppression de l'audio ; pour
trois variantes, ajout d'une métadonnée de rotation sur un extrait réel).
La vérité terrain est **dérivée du détecteur** OpenCV (`cv2.aruco`), pas annotée à
la main ; chaque fichier `gt/*.gt.json` porte `ground_truth_type: detector-derived`.

## Contenu

| Chemin | Rôle |
|---|---|
| `clips/` | 12 clips réels (le 13e est réutilisé depuis `render/`, voir plus bas) |
| `sources.json` | manifeste : scénario, dictionnaire, résolution, durée, rotation, source, licence, attribution, sha256 |
| `gt/` | vérité terrain par frame (coins des marqueurs), dérivée du détecteur |
| `scripts/prepare_clips.py` | retélécharge les sources, redécoupe les clips, réécrit `sources.json` et `gt/` |
| `scripts/make_ground_truth.py` | recalcule la vérité terrain |
| `scripts/make_marker_sheet.py` | planche A4 des marqueurs |
| `baseline.py` | baseline Python (détection OpenCV, suivi des trous, warp, rendu) |
| `evaluate.py` | évaluateur d'une vidéo incrustée |
| `markers/` | planche A4 PDF + PNG, DICT_6X6_250 ids 0–3 |
| `licenses/` | textes des licences des vidéos sources |
| `reports/` | résultats de la baseline (`baseline_results.md`, `summary.txt`, JSON par clip) |
| `requirements.txt` | dépendances Python |

## Installation

```bash
cd testkit
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt
# ffmpeg et ffprobe doivent être installés
```

## Clips

| Clip | Dictionnaire | Scénario | Source (licence) | Résolution | Durée | Rotation |
|---|---|---|---|---|---|---|
| 6x6_nishant1_handheld_turn | DICT_6X6_250 | feuille tenue à la main, marqueur coupé par le bord haut par moments | nishant-1-5/aruco_detection (BSD-2-Clause) | 848x382 | 7,0 s | 0 |
| 6x6_nishant2_handheld_fast | DICT_6X6_250 | feuille bougée à la main, mouvement rapide | nishant-1-5/aruco_detection (BSD-2-Clause) | 848x382 | 8,0 s | 0 |
| 6x6_nishant3_static_then_move | DICT_6X6_250 | caméra quasi fixe puis déplacement lent | nishant-1-5/aruco_detection (BSD-2-Clause) | 848x478 | 8,0 s | 0 |
| 6x6_nishant4_marker_cut_by_border | DICT_6X6_250 | gros marqueur coupé par le bord haut | nishant-1-5/aruco_detection (BSD-2-Clause) | 848x382 | 9,0 s | 0 |
| 6x6_mecaruco_pendulum_occlusion | DICT_6X6_250 | pendule qui passe devant le marqueur central (id 7) | lcharleux/mecaruco (GPL-3.0) | 1280x720 | 7,0 s | 0 |
| 6x6_mecaruco_board_rot180 | DICT_6X6_250 | damier d'environ 44 marqueurs | lcharleux/mecaruco (GPL-3.0) | 1920x1080 | 6,1 s | 180 (déjà dans la source) |
| 6x6_nishant3_rot90_meta | DICT_6X6_250 | nishant3 + métadonnée de rotation 90° | nishant-1-5/aruco_detection (BSD-2-Clause) | 848x478 | 8,0 s | 90 |
| 6x6_nishant3_rot180_meta | DICT_6X6_250 | nishant3 + métadonnée 180° | nishant-1-5/aruco_detection (BSD-2-Clause) | 848x478 | 8,0 s | 180 |
| 6x6_nishant3_rot270_meta | DICT_6X6_250 | nishant3 + métadonnée 270° | nishant-1-5/aruco_detection (BSD-2-Clause) | 848x478 | 8,0 s | 270 |
| 5x5_reedajohns_wall_4markers_approach | DICT_5X5_100 (secondaire) | approche à la main d'un mur avec 4 marqueurs | reedajohns/Video-Augmented-Reality-with-Aruco-Markers-OpenCV (GPL-3.0) | 1920x1080 | 8,0 s | 0 |
| 5x5_arturoemx_whiteboard_angles | DICT_5X5_100 (secondaire) | tableau blanc, angles, reflets, début flou | arturoemx/demoArucoTracking (GPL-3.0) | 800x600 | 9,0 s | 0 |
| 5x5_jshulgach_cube_handheld_occlusion | DICT_5X5_100 (secondaire) | cube à marqueurs tourné à la main, doigts devant | Jshulgach/aruco-pose (Apache-2.0) | 1280x720 | 9,0 s | 0 |
| 4x4_itassadar_table_leave_reenter | DICT_4X4_50 (secondaire) | petit marqueur qui sort du champ et revient | iTassadar/arucomarker_test (Apache-2.0) | 1280x720 | 9,0 s | 0 |

Les clips DICT_6X6_250 (dictionnaire de l'application) sont les scénarios
principaux ; les autres dictionnaires sont secondaires. L'évaluateur, la
baseline et la vérité terrain prennent le dictionnaire en paramètre
(`--dictionary`), ou le lisent dans `sources.json` / `gt`.

**Fichier partagé.** `6x6_nishant3_rot90_meta.mp4` est identique (même sha256) à
`render/src/androidTest/assets/footage/nishant3-rot90.mp4`, déjà versionné par la
PR #4. Il n'est pas dupliqué : `sources.json` indique son chemin dans le champ
`path` (`../render/src/androidTest/assets/footage/nishant3-rot90.mp4`).

### Licences et attribution

- nishant-1-5/aruco_detection — BSD-2-Clause — `licenses/LICENSE-nishant-1-5__aruco_detection.txt`
- lcharleux/mecaruco — GPL-3.0 — `licenses/LICENSE-lcharleux__mecaruco.txt`
- reedajohns/Video-Augmented-Reality-with-Aruco-Markers-OpenCV — GPL-3.0 — `licenses/LICENSE-reedajohns__Video-Augmented-Reality-with-Aruco-Markers-OpenCV.txt`
- arturoemx/demoArucoTracking — GPL-3.0 — `licenses/LICENSE-arturoemx__demoArucoTracking.txt`
- iTassadar/arucomarker_test — Apache-2.0 — `licenses/LICENSE-iTassadar__arucomarker_test.txt`
- Jshulgach/aruco-pose — Apache-2.0 — `licenses/LICENSE-Jshulgach__aruco-pose.txt`

Les clips issus de dépôts GPL-3.0 (mecaruco, reedajohns, arturoemx) sont
redistribués sous GPL-3.0 ; le texte de la licence est joint dans `licenses/`.
Les clips ont été modifiés (extrait, réencodage, audio supprimé), comme indiqué
dans `sources.json`.

## Refaire les clips et la vérité terrain

```bash
python scripts/prepare_clips.py            # télécharge les sources dans _sources/, découpe, écrit sources.json et gt/
python scripts/make_ground_truth.py --all  # vérité terrain seule
python scripts/make_ground_truth.py clips/6x6_nishant1_handheld_turn.mp4 --dictionary DICT_6X6_250
```

Vérité terrain (dérivée du détecteur) : détection `cv2.aruco` avec
`cornerSubPix`, sur l'image entourée d'une bordure blanche de 40 px pour voir
les marqueurs coupés par le bord ; dans les trous encadrés par deux détections,
suivi optique Lucas-Kanade + homographie dans les deux sens (frames marquées
`method: tracked`). Coordonnées : pixels de la frame codée, rotation
d'affichage non appliquée.

## Baseline

```bash
python baseline.py --all --outdir baseline_out
python baseline.py --input clips/6x6_nishant2_handheld_fast.mp4 --output out.mp4 --dictionary DICT_6X6_250
python baseline.py --all --smooth     # avec le lissage One Euro causal + maintien, comme l'appli
```

Détection `cv2.aruco` (bordure blanche pour les bords), suivi des trous
encadrés par deux détections (même méthode que la vérité terrain), puis
`warpPerspective` d'une plaque opaque magenta légèrement plus grande que le
marqueur (échelle 1,02). Le magenta diffère du noir et du blanc du marqueur,
donc l'évaluateur peut mesurer la zone incrustée. La rotation d'affichage de
l'entrée est recopiée.

## Évaluateur

```bash
python evaluate.py --base clips/6x6_nishant2_handheld_fast.mp4 --output baseline_out/6x6_nishant2_handheld_fast.mp4 \
    --gt gt/6x6_nishant2_handheld_fast.gt.json --dictionary DICT_6X6_250 --json rapport.json
python evaluate.py --all --outputs baseline_out --report-dir reports
```

`--dictionary` est facultatif : par défaut, celui de la vérité terrain.
Trois vérifications, frame par frame, dans l'orientation codée :

- **(a)** plus aucun marqueur ArUco détectable dans la sortie à l'emplacement
  d'un marqueur de la vérité terrain ;
- **(b)** l'incrustation couvre chaque marqueur visible : IoU ≥ 0,9 entre la
  zone modifiée (différence sortie − base, trous rebouchés) et le quadrilatère
  de vérité terrain, pour au moins 95 % des marqueurs visibles ;
- **(c)** stabilité : gigue médiane ≤ 2 px du contenu incrusté par rapport au
  marqueur (corrélation de phase dans le repère du marqueur).

La rotation d'affichage doit aussi être conservée. Sortie : JSON (`--json`) et
résumé lisible sur une ligne.

Limite : une incrustation de la même couleur que le marqueur à cet endroit
(carte blanche sur case blanche) n'est visible dans la différence que par ses
bords ; les trous fermés sont rebouchés, mais une incrustation blanche sans
contour net peut être sous-estimée.

## Planche de marqueurs

```bash
python scripts/make_marker_sheet.py
```

Produit `markers/markers_DICT_6X6_250_ids0-3_A4.pdf` et `.png` : page A4,
4 marqueurs DICT_6X6_250 ids 0–3 de 70 mm, marge blanche, traits de coupe en
pointillés, étiquette d'ID, nom du dictionnaire, trait d'échelle de 50 mm.
Les 4 marqueurs sont redétectés avec les bons ids dans le PNG généré.

## Résultats de la baseline

Voir `reports/baseline_results.md`. Résumé : 11 clips PASS sur 13.

- `6x6_mecaruco_board_rot180` : FAIL (a), une détection restante sur une frame
  (frame 136). L'incrustation couvre bien le marqueur ; c'est le texte `#23`
  écrit sur la plaque magenta qui est lui-même reconnu comme un marqueur
  (id 157) par le détecteur. À éviter dans l'appli : ne pas dessiner de motif
  qui ressemble à un marqueur.
- `5x5_jshulgach_cube_handheld_occlusion` (secondaire) : FAIL (b), 62,9 % des
  marqueurs visibles avec IoU ≥ 0,9. Les marqueurs sont petits et voisins sur le
  cube ; la plaque à l'échelle 1,02 et les plaques voisines débordent dans la
  zone d'intérêt, et les doigts cachent une partie des marqueurs.

## Limites connues

- Pas de clip portrait 1080x1920 (téléphone tenu verticalement). Les variantes
  à métadonnée de rotation testent la gestion de la rotation, pas le cadrage
  portrait réel.
- Pas de clip en faible lumière.
- Pas de vidéo filmée avec les marqueurs de la planche fournie ; les clips
  viennent de tiers.
- Vérité terrain dérivée du détecteur : un marqueur non détecté et non suivi
  n'apparaît pas, et l'évaluateur ne l'exige pas sur cette frame. Un marqueur
  suivi pendant qu'il est caché (pendule, doigts) reste marqué visible.
- DICT_6X6_250 : le damier mecaruco est filmé par une caméra qui bouge peu.

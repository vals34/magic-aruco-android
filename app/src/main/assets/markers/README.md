# Marqueurs ArUco

Placer ici les images PNG des marqueurs utilisés dans la vidéo de base.

- Dictionnaire par défaut : **DICT_6X6_250**.
- Convention proposée : `aruco_6x6_250_000.png` … `aruco_6x6_250_003.png` pour les 4 slots (`markerId` = index de slot).
- Imprimer en grand, avec une marge blanche d'au moins la largeur d'une cellule, support rigide, bien éclairé, sans reflet spéculaire.

Aucun binaire n'est versionné dans ce squelette. Pour les générer (OpenCV Python) :

```bash
python tools/generate_markers.py --out app/src/main/assets/markers
```

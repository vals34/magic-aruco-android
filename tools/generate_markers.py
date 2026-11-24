#!/usr/bin/env python3
"""Génère des images de marqueurs ArUco DICT_6X6_250 (slots 0–3 par défaut).

Dépendance : opencv-contrib-python (ou opencv-python assez récent avec le module aruco).

    python tools/generate_markers.py --out app/src/main/assets/markers
"""

from __future__ import annotations

import argparse
from pathlib import Path

import cv2


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ids", nargs="+", type=int, default=[0, 1, 2, 3], help="IDs ArUco à générer")
    parser.add_argument("--size", type=int, default=400, help="Taille du côté en pixels (sans bordure)")
    parser.add_argument("--border-bits", type=int, default=1, help="Largeur de bordure en bits")
    parser.add_argument(
        "--out",
        type=Path,
        default=Path("app/src/main/assets/markers"),
        help="Dossier de sortie",
    )
    args = parser.parse_args()

    dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_6X6_250)
    args.out.mkdir(parents=True, exist_ok=True)
    for marker_id in args.ids:
        if not 0 <= marker_id < 250:
            raise SystemExit(f"id {marker_id} hors plage DICT_6X6_250 (0..249)")
        image = cv2.aruco.generateImageMarker(dictionary, marker_id, args.size, borderBits=args.border_bits)
        path = args.out / f"aruco_6x6_250_{marker_id:03d}.png"
        if not cv2.imwrite(str(path), image):
            raise SystemExit(f"échec d'écriture : {path}")
        print(f"écrit {path}")


if __name__ == "__main__":
    main()

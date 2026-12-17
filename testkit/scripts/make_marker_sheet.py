#!/usr/bin/env python3
"""Planche A4 imprimable : 4 marqueurs ArUco DICT_6X6_250, ids 0 a 3.

Les motifs viennent de cv2.aruco.generateImageMarker (OpenCV). Mise en page :
page A4 portrait (210 x 297 mm), marge blanche, 2 x 2 marqueurs de 70 mm,
traits de coupe en pointilles autour de chaque marqueur (10 mm de marge de
decoupe, qui laisse la bordure blanche exigee par le detecteur), etiquette
"ID n" sous chaque marqueur, nom du dictionnaire et consigne d'impression.

Sorties : markers/markers_DICT_6X6_250_ids0-3_A4.pdf et .png (300 dpi).

Usage : python scripts/make_marker_sheet.py [--size-mm 70] [--dpi 300]
"""
from __future__ import annotations

import argparse
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
FONT_B = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
DICT = "DICT_6X6_250"


def dashed_rect(d: ImageDraw.ImageDraw, box, dash, gap, width):
    x0, y0, x1, y1 = box
    def line(ax, ay, bx, by):
        length = max(abs(bx - ax), abs(by - ay))
        n = int(length // (dash + gap)) + 1
        for k in range(n):
            s = k * (dash + gap)
            e = min(s + dash, length)
            if s >= length:
                break
            t0, t1 = s / length, e / length
            d.line([ax + (bx - ax) * t0, ay + (by - ay) * t0, ax + (bx - ax) * t1, ay + (by - ay) * t1],
                   fill=(120, 120, 120), width=width)
    line(x0, y0, x1, y0); line(x1, y0, x1, y1); line(x1, y1, x0, y1); line(x0, y1, x0, y0)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--size-mm", type=float, default=70.0, help="cote du marqueur (bordure noire comprise)")
    ap.add_argument("--cut-margin-mm", type=float, default=10.0)
    ap.add_argument("--dpi", type=int, default=300)
    ap.add_argument("--outdir", default=str(ROOT / "markers"))
    a = ap.parse_args()
    dpi = a.dpi
    mm = lambda v: v * dpi / 25.4
    W, H = int(round(mm(210))), int(round(mm(297)))
    page = Image.new("RGB", (W, H), "white")
    d = ImageDraw.Draw(page)
    title = ImageFont.truetype(FONT_B, int(mm(7)))
    sub = ImageFont.truetype(FONT, int(mm(4)))
    lab = ImageFont.truetype(FONT_B, int(mm(5)))

    d.text((W / 2, mm(14)), f"Marqueurs ArUco {DICT} - ids 0 a 3", font=title, fill="black", anchor="mm")
    d.text((W / 2, mm(22)), "Imprimer a 100 % (taille reelle), sans ajustement a la page. Decouper le long des pointilles.",
           font=sub, fill=(60, 60, 60), anchor="mm")

    dictionary = cv2.aruco.getPredefinedDictionary(getattr(cv2.aruco, DICT))
    side = int(round(mm(a.size_mm)))
    cut = mm(a.cut_margin_mm)
    cell_w = side + 2 * cut
    label_h = mm(9)
    cell_h = side + 2 * cut + label_h
    gap_x = (W - 2 * cell_w) / 3
    top = mm(32)
    gap_y = mm(8)
    px_per_module = side // 8  # 6x6 + bordure de 1 module de chaque cote
    for k, mid in enumerate([0, 1, 2, 3]):
        r, c = divmod(k, 2)
        cx0 = gap_x + c * (cell_w + gap_x)
        cy0 = top + r * (cell_h + gap_y)
        img = cv2.aruco.generateImageMarker(dictionary, mid, px_per_module * 8)
        marker = Image.fromarray(img).convert("RGB").resize((side, side), Image.NEAREST)
        mx, my = cx0 + cut, cy0 + cut
        page.paste(marker, (int(round(mx)), int(round(my))))
        dashed_rect(d, (cx0, cy0, cx0 + cell_w, cy0 + cell_h - label_h + mm(1)), mm(2.5), mm(1.5), max(1, int(mm(0.3))))
        d.text((cx0 + cell_w / 2, cy0 + cell_h - label_h / 2 + mm(1)), f"ID {mid}", font=lab, fill="black", anchor="mm")

    foot_y = top + 2 * (cell_h + gap_y) + mm(4)
    d.text((W / 2, min(foot_y, H - mm(14))), f"Dictionnaire : {DICT} (marqueurs 6x6 bits, bordure noire de 1 bit)",
           font=sub, fill="black", anchor="mm")
    d.text((W / 2, min(foot_y + mm(6), H - mm(8))),
           f"Cote du marqueur : {a.size_mm:g} mm. Garder la marge blanche autour de chaque marqueur.",
           font=sub, fill=(60, 60, 60), anchor="mm")
    # reperes d'echelle : trait de 50 mm
    y = H - mm(6)
    d.line([W / 2 - mm(25), y, W / 2 + mm(25), y], fill="black", width=max(1, int(mm(0.4))))
    for x in (W / 2 - mm(25), W / 2 + mm(25)):
        d.line([x, y - mm(1.5), x, y + mm(1.5)], fill="black", width=max(1, int(mm(0.4))))
    d.text((W / 2 + mm(28), y), "50 mm", font=sub, fill="black", anchor="lm")

    out = Path(a.outdir)
    out.mkdir(parents=True, exist_ok=True)
    stem = out / "markers_DICT_6X6_250_ids0-3_A4"
    page.save(str(stem) + ".png", dpi=(dpi, dpi))
    page.save(str(stem) + ".pdf", resolution=dpi)
    # verification : les 4 marqueurs sont detectes avec les bons ids
    det = cv2.aruco.ArucoDetector(dictionary)
    _, ids, _ = det.detectMarkers(np.array(page.convert("L")))
    print(stem, "ids detectes :", sorted(ids.flatten().tolist()) if ids is not None else None)


if __name__ == "__main__":
    main()

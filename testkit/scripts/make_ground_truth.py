#!/usr/bin/env python3
"""Verite terrain par frame pour les clips du testkit.

La verite terrain est DERIVEE DU DETECTEUR : elle vient de cv2.aruco (OpenCV),
pas d'une annotation manuelle. Elle sert a verifier que l'incrustation couvre
bien les marqueurs ; elle ne mesure pas la qualite absolue de la detection.

Methode, pour chaque frame lue dans l'orientation codee (sans appliquer la
rotation d'affichage) :
 1. detection cv2.aruco (parametres par defaut + cornerSubPix) sur l'image
    entouree d'une bordure blanche de 40 px. OpenCV rejette les contours qui
    touchent le bord de l'image ; la bordure blanche permet de voir un marqueur
    coupe par le bord, et ses coins hors champ gardent leur vraie position
    (coordonnees negatives ou au-dela de la largeur) au lieu d'etre ramenes
    sur le bord ;
 2. raffinement cornerSubPix des coins situes a l'interieur de l'image ;
 3. pour un marqueur vu avant ET apres un trou de detection (trou <= 150
    frames), suivi frame a frame : points Shi-Tomasi (goodFeaturesToTrack)
    dans le quadrilatere du marqueur, suivis par Lucas-Kanade pyramidal dans
    les deux sens (aller-retour < 1 px), homographie RANSAC. Le suivi part de
    la derniere frame vue vers l'avant et de la suivante vers l'arriere ; les
    deux estimations sont moyennees avec un poids proportionnel a la proximite
    de leur ancre. Ces frames sont marquees method="tracked".
 4. coins hors champ : si un coin detecte tombe dans la bordure ajoutee
    (donc hors de l'image reelle), il est marque hors champ ; le marqueur
    reste visible (visible=true) tant qu'une partie est dans l'image.

Chaque marqueur liste est visible (visible=true). Un marqueur absent d'une
frame est soit hors champ, soit cache, soit non reconnu et non suivi : on ne
sait pas, et l'evaluateur ne l'exige pas sur cette frame.

Usage :
    python scripts/make_ground_truth.py --all
    python scripts/make_ground_truth.py clips/xxx.mp4 --dictionary DICT_6X6_250
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

import cv2
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
PAD = 40
TRACK_MAX_GAP = 150



def clip_path(entry: dict) -> Path:
    """Chemin du fichier d'un clip : testkit/clips/<clip>, ou entry["path"] (relatif a testkit/)."""
    if entry.get("path"):
        return (ROOT / entry["path"]).resolve()
    return ROOT / "clips" / entry["clip"]

def open_coded(path: str | Path) -> cv2.VideoCapture:
    cap = cv2.VideoCapture(str(path))
    cap.set(cv2.CAP_PROP_ORIENTATION_AUTO, 0)  # pixels codes, sans rotation d'affichage
    return cap


def rotation_clockwise(path: str | Path) -> int:
    cap = cv2.VideoCapture(str(path))
    r = cap.get(cv2.CAP_PROP_ORIENTATION_META)
    cap.release()
    return int(round(r)) % 360


def make_detector(dictionary: str) -> cv2.aruco.ArucoDetector:
    d = cv2.aruco.getPredefinedDictionary(getattr(cv2.aruco, dictionary))
    p = cv2.aruco.DetectorParameters()
    p.cornerRefinementMethod = cv2.aruco.CORNER_REFINE_SUBPIX
    return cv2.aruco.ArucoDetector(d, p)


def detect(det: cv2.aruco.ArucoDetector, gray: np.ndarray) -> dict[int, tuple[np.ndarray, str]]:
    found: dict[int, tuple[np.ndarray, str]] = {}
    padded = cv2.copyMakeBorder(gray, PAD, PAD, PAD, PAD, cv2.BORDER_CONSTANT, value=255)
    cs, ids, _ = det.detectMarkers(padded)
    if ids is not None:
        for c, i in zip(cs, ids.flatten()):
            found[int(i)] = (c.reshape(4, 2).astype(np.float32) - PAD, "detect_padded")
    cs, ids, _ = det.detectMarkers(gray)
    plain = set()
    if ids is not None:
        for c, i in zip(cs, ids.flatten()):
            plain.add(int(i))
            if int(i) not in found:
                found[int(i)] = (c.reshape(4, 2).astype(np.float32), "detect")
    for k in plain:
        if k in found and found[k][1] == "detect_padded":
            found[k] = (found[k][0], "detect")
    h, w = gray.shape[:2]
    for key, (c, m) in list(found.items()):
        # cornerSubPix exige une fenetre entierement dans l'image.
        inside = np.all(c >= 6) and np.all(c[:, 0] < w - 7) and np.all(c[:, 1] < h - 7)
        if inside:
            pts = c.reshape(-1, 1, 2).astype(np.float32).copy()
            cv2.cornerSubPix(gray, pts, (5, 5), (-1, -1),
                             (cv2.TERM_CRITERIA_EPS + cv2.TERM_CRITERIA_COUNT, 30, 0.01))
            found[key] = (pts.reshape(4, 2), m)
    return found


def track_step(prev: np.ndarray, cur: np.ndarray, corners: np.ndarray) -> np.ndarray | None:
    """Propage le quadrilatere de prev vers cur par homographie sur points suivis."""
    mask = np.zeros(prev.shape, np.uint8)
    cv2.fillConvexPoly(mask, np.round(corners).astype(np.int32), 255)
    mask = cv2.erode(mask, np.ones((9, 9), np.uint8))
    if cv2.countNonZero(mask) < 100:
        return None
    p0 = cv2.goodFeaturesToTrack(prev, 300, 0.01, 5, mask=mask)
    if p0 is None or len(p0) < 6:
        return None
    lk = dict(winSize=(21, 21), maxLevel=4)
    p1, st, _ = cv2.calcOpticalFlowPyrLK(prev, cur, p0, None, **lk)
    p0r, st2, _ = cv2.calcOpticalFlowPyrLK(cur, prev, p1, None, **lk)
    fb = np.linalg.norm((p0r - p0).reshape(-1, 2), axis=1)
    ok = (st.ravel() == 1) & (st2.ravel() == 1) & (fb < 1.0)
    if ok.sum() < 6:
        return None
    H, _ = cv2.findHomography(p0[ok], p1[ok], cv2.RANSAC, 2.0)
    if H is None:
        return None
    return cv2.perspectiveTransform(corners.reshape(-1, 1, 2).astype(np.float32), H).reshape(4, 2)


def process(video: Path, dictionary: str, eval_ids: list[int] | None, out: Path) -> dict:
    det = make_detector(dictionary)
    cap = open_coded(video)
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    grays = []
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        grays.append(cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY))
    cap.release()
    n = len(grays)
    h, w = grays[0].shape[:2]
    per_frame: list[dict[int, tuple[np.ndarray, str]]] = []
    for g in grays:
        f = detect(det, g)
        if eval_ids is not None:
            f = {k: v for k, v in f.items() if k in eval_ids}
        per_frame.append(f)

    ids_all = sorted({k for f in per_frame for k in f})
    for mid in ids_all:
        seen = [i for i in range(n) if mid in per_frame[i]]
        for a, b in zip(seen, seen[1:]):
            if b - a <= 1 or b - a - 1 > TRACK_MAX_GAP:
                continue
            fwd = {}
            c = per_frame[a][mid][0]
            for i in range(a + 1, b):
                c = track_step(grays[i - 1], grays[i], c)
                if c is None:
                    break
                fwd[i] = c
            bwd = {}
            c = per_frame[b][mid][0]
            for i in range(b - 1, a, -1):
                c = track_step(grays[i + 1], grays[i], c)
                if c is None:
                    break
                bwd[i] = c
            for i in range(a + 1, b):
                if i in fwd and i in bwd:
                    wa = b - i  # poids de l'estimation venant de a
                    wb = i - a
                    est = (fwd[i] * wa + bwd[i] * wb) / (wa + wb)
                elif i in fwd:
                    est = fwd[i]
                elif i in bwd:
                    est = bwd[i]
                else:
                    continue
                per_frame[i][mid] = (est.astype(np.float32), "tracked")

    counts = {"detect": 0, "detect_padded": 0, "tracked": 0}
    frames = []
    for i in range(n):
        markers = []
        for mid in sorted(per_frame[i]):
            c, m = per_frame[i][mid]
            counts[m] += 1
            outside = bool(np.any(c < 0) or np.any(c[:, 0] > w - 1) or np.any(c[:, 1] > h - 1))
            markers.append({"id": int(mid),
                            "corners": [[round(float(x), 2), round(float(y), 2)] for x, y in c],
                            "visible": True, "partially_out_of_frame": outside, "method": m})
        frames.append({"frame": i, "markers": markers})
    gt = {
        "video": video.name,
        "dictionary": dictionary,
        "eval_ids": eval_ids,
        "width": w,
        "height": h,
        "fps": round(float(fps), 3),
        "frames_count": n,
        "rotation_clockwise": rotation_clockwise(video),
        "coordinate_space": "pixels de la frame codee (rotation d'affichage non appliquee), origine en haut a gauche ; un coin peut etre hors image",
        "corner_order": "ordre OpenCV ArUco : coin haut-gauche du marqueur dans son orientation propre, puis haut-droit, bas-droit, bas-gauche",
        "ground_truth_type": "detector-derived",
        "ground_truth_note": "Verite terrain derivee du detecteur OpenCV cv2.aruco (bordure blanche ajoutee pour les marqueurs coupes par le bord) et, dans les trous, d'un suivi optique Lucas-Kanade par homographie. Pas d'annotation manuelle.",
        "method_counts": counts,
        "frames": frames,
    }
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(gt, ensure_ascii=False, separators=(",", ":")) + "\n")
    vis = sum(len(f["markers"]) for f in frames)
    print(f"{video.name}: {n} frames, {vis} observations {counts}")
    return gt


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("video", nargs="?")
    ap.add_argument("--dictionary", default="DICT_6X6_250")
    ap.add_argument("--ids", nargs="*", type=int, default=None)
    ap.add_argument("--out")
    ap.add_argument("--all", action="store_true", help="tous les clips de sources.json")
    a = ap.parse_args()
    if a.all:
        manifest = json.loads((ROOT / "sources.json").read_text())
        for c in manifest["clips"]:
            v = clip_path(c)
            process(v, c["dictionary"], c.get("eval_ids"), ROOT / "gt" / (v.stem + ".gt.json"))
        return
    if not a.video:
        ap.error("video ou --all")
    v = Path(a.video)
    out = Path(a.out) if a.out else ROOT / "gt" / (v.stem + ".gt.json")
    process(v, a.dictionary, a.ids, out)


if __name__ == "__main__":
    main()

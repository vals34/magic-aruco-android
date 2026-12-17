#!/usr/bin/env python3
"""Evaluateur d'une video incrustee par le pipeline magic-aruco.

Entrees : la video de base (clip), la video rendue par l'application (ou la
baseline), et la verite terrain detector-derived du clip (gt/*.gt.json).
Toutes les lectures se font dans l'orientation codee (rotation d'affichage
non appliquee), comme la verite terrain.

Verifications, frame par frame :
 (a) plus aucun marqueur ArUco detectable dans la sortie : detection
     cv2.aruco dans le dictionnaire du clip (aussi avec bordure blanche pour
     les marqueurs coupes par le bord). On compte les detections dont le
     centre tombe dans un quadrilatere de la verite terrain elargi de 50 %,
     et toutes les detections du dictionnaire.
 (b) l'incrustation couvre chaque marqueur visible : masque de
     l'incrustation = pixels dont la couleur differe entre la base et la
     sortie. Difference = maximum sur les canaux BGR de |sortie - base|,
     apres un flou gaussien 3x3 (bruit de compression). Seuil adaptatif :
     max( --diff-thresh , 4 x l'ecart-type robuste (MAD) de la difference
     sur les pixels situes a plus de 1 cote de tout marqueur de la verite
     terrain ). Le masque est nettoye (ouverture 3x3) puis bouche
     (fermeture 5x5, puis remplissage des trous fermes). Pour chaque marqueur visible, IoU entre ce masque et
     le quadrilatere de verite terrain, tous deux limites a l'image et a une
     zone d'interet autour du marqueur (quadrilatere elargi de 60 %).
     Reussite si IoU >= 0.9. La couverture (part du quadrilatere couverte)
     est aussi donnee.
     Limite : une incrustation de la meme couleur que le marqueur a cet
     endroit (ex. carte blanche sur une case blanche) ne change pas le
     pixel ; l'IoU mesure donc la zone visiblement modifiee.
 (c) stabilite temporelle : pour chaque marqueur, on suit les coins de la
     verite terrain d'une frame a l'autre, et on mesure le deplacement du
     contenu incruste par rapport au marqueur, par correlation de phase
     entre les deux frames de sortie, dans une fenetre posee sur le
     marqueur. Le residu est ramene dans le repere du marqueur (pixels de
     l'image). La gigue est la difference de ce residu entre deux frames
     consecutives ou le marqueur est couvert. On donne la mediane et le
     p95, en pixels.

Verdict PASS si (a) aucune detection restante sur les marqueurs de la
verite terrain, (b) IoU >= 0.9 pour au moins 95 % des marqueurs visibles,
(c) gigue mediane <= 2 px. Les seuils sont reglables.

Usage :
    python evaluate.py --base clips/X.mp4 --output rendu/X.mp4 --gt gt/X.gt.json [--dictionary DICT_6X6_250] [--json rapport.json]
    python evaluate.py --all --outputs baseline_out --report-dir reports
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

import cv2
import numpy as np

ROOT = Path(__file__).resolve().parent
PAD = 40



def clip_path(entry: dict) -> Path:
    """Chemin du fichier d'un clip : testkit/clips/<clip>, ou entry["path"] (relatif a testkit/)."""
    if entry.get("path"):
        return (ROOT / entry["path"]).resolve()
    return ROOT / "clips" / entry["clip"]

def open_coded(path):
    cap = cv2.VideoCapture(str(path))
    cap.set(cv2.CAP_PROP_ORIENTATION_AUTO, 0)
    return cap


def rotation_clockwise(path) -> int:
    cap = cv2.VideoCapture(str(path))
    r = int(round(cap.get(cv2.CAP_PROP_ORIENTATION_META))) % 360
    cap.release()
    return r


def read_all(path):
    cap = open_coded(path)
    frames = []
    while True:
        ok, f = cap.read()
        if not ok:
            break
        frames.append(f)
    cap.release()
    return frames


def poly_mask(shape, corners) -> np.ndarray:
    m = np.zeros(shape[:2], np.uint8)
    cv2.fillPoly(m, [np.round(np.asarray(corners) * 16).astype(np.int32)], 1, lineType=cv2.LINE_8, shift=4)
    return m.astype(bool)


def scaled_quad(corners, scale) -> np.ndarray:
    c = np.asarray(corners, np.float32)
    unit = np.array([[0, 0], [1, 0], [1, 1], [0, 1]], np.float32)
    H = cv2.getPerspectiveTransform(unit, c)
    h = scale / 2.0
    src = np.array([[0.5 - h, 0.5 - h], [0.5 + h, 0.5 - h], [0.5 + h, 0.5 + h], [0.5 - h, 0.5 + h]], np.float32)
    return cv2.perspectiveTransform(src.reshape(-1, 1, 2), H).reshape(4, 2)


def detect_output(det, frame) -> list[tuple[int, np.ndarray]]:
    gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
    res = {}
    cs, ids, _ = det.detectMarkers(gray)
    if ids is not None:
        for c, i in zip(cs, ids.flatten()):
            res[int(i)] = c.reshape(4, 2)
    padded = cv2.copyMakeBorder(gray, PAD, PAD, PAD, PAD, cv2.BORDER_CONSTANT, value=255)
    cs, ids, _ = det.detectMarkers(padded)
    if ids is not None:
        for c, i in zip(cs, ids.flatten()):
            res.setdefault(int(i), c.reshape(4, 2) - PAD)
    return list(res.items())


def evaluate(base_path, out_path, gt_path, dictionary=None, diff_thresh=24.0, iou_thr=0.9,
             pass_ratio=0.95, jitter_thr=2.0, ids=None) -> dict:
    gt = json.loads(Path(gt_path).read_text())
    dictionary = dictionary or gt["dictionary"]
    ids = ids if ids is not None else gt.get("eval_ids")
    base = read_all(base_path)
    out = read_all(out_path)
    notes = []
    if not base or not out:
        return {"pass": False, "error": "video illisible", "base_frames": len(base), "output_frames": len(out)}
    if out[0].shape[:2] != base[0].shape[:2]:
        notes.append(f"taille differente : base {base[0].shape[1]}x{base[0].shape[0]}, sortie {out[0].shape[1]}x{out[0].shape[0]} ; sortie redimensionnee")
        out = [cv2.resize(f, (base[0].shape[1], base[0].shape[0])) for f in out]
    n = min(len(base), len(out), len(gt["frames"]))
    if len(out) != len(base):
        notes.append(f"nombre de frames different : base {len(base)}, sortie {len(out)} ; comparaison sur {n}")
    rot_b, rot_o = rotation_clockwise(base_path), rotation_clockwise(out_path)
    if rot_b != rot_o:
        notes.append(f"rotation d'affichage differente : base {rot_b}, sortie {rot_o}")

    d = cv2.aruco.getPredefinedDictionary(getattr(cv2.aruco, dictionary))
    det = cv2.aruco.ArucoDetector(d, cv2.aruco.DetectorParameters())
    shape = base[0].shape

    per_frame = []
    iou_all, cov_all = [], []
    remain_on_gt = 0
    remain_any = 0
    visible_total = 0
    iou_pass = 0
    prev = {}  # id -> (frame idx, patch sortie, centre, cote, residu cumule)
    jitters = []
    for i in range(n):
        b = cv2.GaussianBlur(base[i], (3, 3), 0).astype(np.int16)
        o = cv2.GaussianBlur(out[i], (3, 3), 0).astype(np.int16)
        diff = np.abs(o - b).max(axis=2).astype(np.float32)
        markers = [m for m in gt["frames"][i]["markers"] if m.get("visible", True) and (ids is None or m["id"] in ids)]
        all_gt = [m for m in gt["frames"][i]["markers"] if ids is None or m["id"] in ids]

        # zone loin des marqueurs pour estimer le bruit
        far = np.ones(shape[:2], bool)
        for m in gt["frames"][i]["markers"]:
            far &= ~poly_mask(shape, scaled_quad(m["corners"], 3.0))
        if far.sum() > 1000:
            v = diff[far]
            med = np.median(v)
            mad = np.median(np.abs(v - med)) * 1.4826
        else:
            mad = 0.0
        thr = max(diff_thresh, 4.0 * mad + 6.0)
        mask = (diff > thr).astype(np.uint8)
        mask = cv2.morphologyEx(mask, cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
        mask = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))
        # bouche les trous : une partie de l'incrustation de la meme couleur que
        # le fond (ex. texte blanc sur une case blanche) n'apparait pas dans la
        # difference, mais elle est entouree de pixels modifies.
        # bordure de fond ajoutee : le remplissage part toujours de l'exterieur,
        # meme si le coin (0, 0) appartient a l'incrustation (marqueur coupe par le bord)
        ff = cv2.copyMakeBorder(mask, 1, 1, 1, 1, cv2.BORDER_CONSTANT, value=0)
        h_, w_ = ff.shape
        cv2.floodFill(ff, np.zeros((h_ + 2, w_ + 2), np.uint8), (0, 0), 1)
        ff = ff[1:-1, 1:-1]
        mask = ((mask == 1) | (ff == 0)).astype(bool)

        # (a)
        dets = detect_output(det, out[i])
        if ids is not None:
            dets = [(k, c) for k, c in dets if k in ids]
        on_gt = 0
        for k, c in dets:
            center = c.mean(axis=0)
            for m in all_gt:
                q = scaled_quad(m["corners"], 1.5)
                if cv2.pointPolygonTest(q.astype(np.float32), (float(center[0]), float(center[1])), False) >= 0:
                    on_gt += 1
                    break
        remain_any += len(dets)
        remain_on_gt += on_gt

        # (b) + (c)
        fres = {"frame": i, "threshold": round(float(thr), 1), "detections_on_gt": on_gt,
                "detections_total": len(dets), "markers": []}
        for m in markers:
            visible_total += 1
            g = poly_mask(shape, m["corners"])
            roi = poly_mask(shape, scaled_quad(m["corners"], 1.6))
            om = mask & roi
            inter = np.logical_and(om, g).sum()
            union = np.logical_or(om, g).sum()
            iou = float(inter / union) if union else 0.0
            cov = float(inter / g.sum()) if g.sum() else 0.0
            iou_all.append(iou)
            cov_all.append(cov)
            ok = iou >= iou_thr
            iou_pass += ok
            fres["markers"].append({"id": m["id"], "iou": round(iou, 3), "coverage": round(cov, 3), "ok": bool(ok)})

            # stabilite
            c = np.asarray(m["corners"], np.float32)
            side = float(np.mean([np.linalg.norm(c[(k + 1) % 4] - c[k]) for k in range(4)]))
            ctr = c.mean(axis=0)
            if side >= 24 and cov >= 0.8:
                S = 64
                # redressement dans le repere du marqueur (suit aussi rotation et echelle)
                dst = np.array([[0, 0], [S, 0], [S, S], [0, S]], np.float32)
                A = cv2.getPerspectiveTransform(c.astype(np.float32), dst)
                patch = cv2.warpPerspective(cv2.cvtColor(out[i], cv2.COLOR_BGR2GRAY), A, (S, S)).astype(np.float32)
                p = prev.get(m["id"])
                if p is not None and p[0] == i - 1:
                    (dx, dy), resp = cv2.phaseCorrelate(p[1], patch, p[5])
                    # deplacement du contenu dans l'image
                    # Les fenetres sont deja dans le repere du marqueur : le decalage
                    # mesure est le deplacement de l'incrustation par rapport au
                    # marqueur. La gigue est sa variation d'une frame a l'autre.
                    rel = np.array([dx, dy]) * (p[2] / S)
                    if p[6] is not None:
                        jitters.append(float(np.linalg.norm(rel - p[6])))
                    resid = rel
                else:
                    resid = None
                win = cv2.createHanningWindow((S, S), cv2.CV_32F)
                prev[m["id"]] = (i, patch, side, None, ctr, win, resid)
        per_frame.append(fres)

    iou_arr = np.array(iou_all) if iou_all else np.array([0.0])
    jit = np.array(jitters) if jitters else np.array([0.0])
    ratio = iou_pass / visible_total if visible_total else 0.0
    checks = {
        "a_no_marker_left": remain_on_gt == 0,
        "b_coverage_iou": ratio >= pass_ratio,
        "c_stability": float(np.median(jit)) <= jitter_thr,
        "rotation_preserved": rot_b == rot_o,
    }
    res = {
        "base": str(base_path), "output": str(out_path), "gt": str(gt_path),
        "dictionary": dictionary, "frames_compared": n,
        "visible_marker_instances": visible_total,
        "a_remaining_detections_on_gt": remain_on_gt,
        "a_remaining_detections_total": remain_any,
        "b_iou_mean": round(float(iou_arr.mean()), 4),
        "b_iou_median": round(float(np.median(iou_arr)), 4),
        "b_iou_pass_ratio": round(ratio, 4),
        "b_coverage_mean": round(float(np.mean(cov_all)), 4) if cov_all else 0.0,
        "c_jitter_median_px": round(float(np.median(jit)), 3),
        "c_jitter_p95_px": round(float(np.percentile(jit, 95)), 3),
        "c_jitter_samples": len(jitters),
        "rotation_base": rot_b, "rotation_output": rot_o,
        "thresholds": {"iou": iou_thr, "iou_pass_ratio": pass_ratio, "jitter_median_px": jitter_thr, "diff": diff_thresh},
        "checks": checks,
        "pass": all(checks.values()),
        "notes": notes,
        "per_frame": per_frame,
    }
    return res


def summary(name, r) -> str:
    if "error" in r:
        return f"{name}: ERREUR {r['error']}"
    flag = "PASS" if r["pass"] else "FAIL"
    fails = [k for k, v in r["checks"].items() if not v]
    s = (f"{name}: {flag} | (a) marqueurs restants sur GT {r['a_remaining_detections_on_gt']} "
         f"(total {r['a_remaining_detections_total']}) | (b) IoU moyen {r['b_iou_mean']:.3f}, "
         f"part IoU>=0.9 {r['b_iou_pass_ratio']*100:.1f} % | (c) gigue mediane {r['c_jitter_median_px']:.2f} px, "
         f"p95 {r['c_jitter_p95_px']:.2f} px")
    if fails:
        s += " | echecs: " + ", ".join(fails)
    if r["notes"]:
        s += " | " + " ; ".join(r["notes"])
    return s


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--base")
    ap.add_argument("--output")
    ap.add_argument("--gt")
    ap.add_argument("--dictionary")
    ap.add_argument("--json")
    ap.add_argument("--diff-thresh", type=float, default=24.0)
    ap.add_argument("--iou", type=float, default=0.9)
    ap.add_argument("--all", action="store_true")
    ap.add_argument("--outputs", default=str(ROOT / "baseline_out"))
    ap.add_argument("--report-dir", default=str(ROOT / "reports"))
    a = ap.parse_args()
    if a.all:
        manifest = json.loads((ROOT / "sources.json").read_text())
        rd = Path(a.report_dir)
        rd.mkdir(parents=True, exist_ok=True)
        lines = []
        table = []
        for c in manifest["clips"]:
            stem = Path(c["clip"]).stem
            r = evaluate(clip_path(c), Path(a.outputs) / c["clip"], ROOT / "gt" / f"{stem}.gt.json",
                         c["dictionary"], a.diff_thresh, a.iou)
            (rd / f"{stem}.eval.json").write_text(json.dumps(r, ensure_ascii=False) + "\n")
            line = summary(stem, r)
            print(line)
            lines.append(line)
            table.append(r)
        (rd / "summary.txt").write_text("\n".join(lines) + "\n")
        return
    if not (a.base and a.output and a.gt):
        ap.error("--base, --output et --gt, ou --all")
    r = evaluate(a.base, a.output, a.gt, a.dictionary, a.diff_thresh, a.iou)
    print(summary(Path(a.output).name, r))
    if a.json:
        Path(a.json).write_text(json.dumps(r, ensure_ascii=False) + "\n")


if __name__ == "__main__":
    main()

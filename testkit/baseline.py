#!/usr/bin/env python3
"""Baseline Python du pipeline magic-aruco : detection, lissage, warp, rendu.

Sert de reference (oracle) pour l'implementation Kotlin. Etapes :
 1. detection cv2.aruco (OpenCV) dans le dictionnaire du clip, sur l'image
    entouree d'une bordure blanche de 40 px (pour les marqueurs coupes par le
    bord) ; coins remis dans les coordonnees de l'image ;
 2. lissage des coins par filtre One Euro (memes constantes que
    OneEuroFilter.kt : minCutoff=1.0, beta=0.007, dCutoff=1.0), un filtre par
    marqueur et par coordonnee ; si le marqueur saute de plus de 25 % de son
    cote entre deux vues (erreur d'appariement), le filtre est reinitialise ;
 3. perte courte : la derniere pose lissee est gardee pendant --hold frames
    (0.25 s comme CornerSmoother.kt) ; au-dela, plus d'incrustation ;
 4. prediction dessinee sur une carte opaque (carte a jouer blanche par
    defaut, ou plaque sombre avec texte), legerement plus grande que le
    marqueur (--scale 1.04) pour le couvrir entierement, y compris sa bordure
    noire et le flou de compression ;
 5. warpPerspective du quadrilatere source vers les coins lisses et fusion
    alpha dans la frame ;
 6. encodage H.264 par ffmpeg (images brutes en tuyau), avec la meme
    metadonnee de rotation que la video d'entree.

Usage :
    python baseline.py --input clips/xxx.mp4 --output out/xxx.mp4 --dictionary DICT_6X6_250
    python baseline.py --all --outdir baseline_out      # tous les clips de sources.json
"""
from __future__ import annotations

import argparse
import json
import math
import subprocess
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent
import sys
sys.path.insert(0, str(ROOT / "scripts"))
from make_ground_truth import track_step  # suivi optique OpenCV (Lucas-Kanade + homographie)

TRACK_MAX_GAP = 150
PAD = 40
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"


class OneEuro:
    """Portage direct de OneEuroFilter.kt."""

    def __init__(self, min_cutoff=1.0, beta=0.007, d_cutoff=1.0):
        self.min_cutoff, self.beta, self.d_cutoff = min_cutoff, beta, d_cutoff
        self.init = False

    @staticmethod
    def _alpha(cutoff, dt):
        tau = 1.0 / (2.0 * math.pi * max(cutoff, 1e-6))
        return 1.0 / (1.0 + tau / dt)

    def __call__(self, x, t):
        if not self.init:
            self.init = True
            self.hx, self.hdx, self.pt = x, 0.0, t
            return x
        dt = max(t - self.pt, 1e-6)
        dx = (x - self.hx) / dt
        a_d = self._alpha(self.d_cutoff, dt)
        hdx = a_d * dx + (1 - a_d) * self.hdx
        cutoff = self.min_cutoff + self.beta * abs(hdx)
        a = min(max(self._alpha(cutoff, dt), 0.0), 1.0)
        hx = a * x + (1 - a) * self.hx
        self.hx, self.hdx, self.pt = hx, hdx, t
        return hx



def clip_path(entry: dict) -> Path:
    """Chemin du fichier d'un clip : testkit/clips/<clip>, ou entry["path"] (relatif a testkit/)."""
    if entry.get("path"):
        return (ROOT / entry["path"]).resolve()
    return ROOT / "clips" / entry["clip"]

def make_card(style: str, text: str, size: int = 512) -> np.ndarray:
    """Carte opaque BGRA (alpha 255 partout, bord legerement adouci)."""
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    if style == "card":
        m = int(size * 0.02)
        d.rounded_rectangle([m, m, size - m, size - m], radius=int(size * 0.06),
                            fill=(255, 255, 255, 255), outline=(60, 60, 60, 255), width=max(2, size // 128))
        color = (200, 20, 30, 255) if any(s in text for s in "♥♦") else (20, 20, 20, 255)
    else:
        d.rectangle([0, 0, size, size], fill=(255, 0, 255, 255))  # magenta : differe du noir et du blanc du marqueur
        color = (255, 255, 255, 255)
    font_size = int(size * 0.30)
    while font_size > 12:
        font = ImageFont.truetype(FONT, font_size)
        box = d.textbbox((0, 0), text, font=font)
        if box[2] - box[0] <= size * 0.8 and box[3] - box[1] <= size * 0.8:
            break
        font_size = int(font_size * 0.9)
    d.text((size / 2, size / 2), text, font=font, fill=color, anchor="mm")
    rgba = np.array(img)
    # Alpha plein sur toute la carte, sauf un lisere de 1 % adouci au bord.
    alpha = np.zeros((size, size), np.uint8)
    b = max(2, size // 100)
    alpha[b:size - b, b:size - b] = 255
    alpha = cv2.GaussianBlur(alpha, (0, 0), b / 2.0)
    rgba[..., 3] = np.maximum(rgba[..., 3], 0)
    rgba[..., 3] = np.minimum(np.maximum(alpha, 0), np.where(rgba[..., 3] > 0, 255, 0) + alpha)
    bgra = cv2.cvtColor(rgba, cv2.COLOR_RGBA2BGRA)
    return bgra


def scale_quad(corners: np.ndarray, scale: float) -> np.ndarray:
    """Agrandit le quadrilatere autour de son centre, dans le plan du marqueur (homographie)."""
    if abs(scale - 1.0) < 1e-6:
        return corners
    unit = np.array([[0, 0], [1, 0], [1, 1], [0, 1]], np.float32)
    H = cv2.getPerspectiveTransform(unit, corners.astype(np.float32))
    h = scale / 2.0
    src = np.array([[0.5 - h, 0.5 - h], [0.5 + h, 0.5 - h], [0.5 + h, 0.5 + h], [0.5 - h, 0.5 + h]], np.float32)
    return cv2.perspectiveTransform(src.reshape(-1, 1, 2), H).reshape(4, 2)


def detect(det, gray):
    padded = cv2.copyMakeBorder(gray, PAD, PAD, PAD, PAD, cv2.BORDER_CONSTANT, value=255)
    cs, ids, _ = det.detectMarkers(padded)
    out = {}
    if ids is not None:
        h, w = gray.shape[:2]
        for c, i in zip(cs, ids.flatten()):
            cc = c.reshape(4, 2).astype(np.float32) - PAD
            inside = np.all(cc >= 6) and np.all(cc[:, 0] < w - 7) and np.all(cc[:, 1] < h - 7)
            if inside:
                pts = cc.reshape(-1, 1, 2).copy()
                cv2.cornerSubPix(gray, pts, (5, 5), (-1, -1),
                                 (cv2.TERM_CRITERIA_EPS + cv2.TERM_CRITERIA_COUNT, 30, 0.01))
                cc = pts.reshape(4, 2)
            out[int(i)] = cc
    return out


def rotation_clockwise(path: Path) -> int:
    cap = cv2.VideoCapture(str(path))
    r = cap.get(cv2.CAP_PROP_ORIENTATION_META)
    cap.release()
    return int(round(r)) % 360


def render(inp: Path, out: Path, dictionary: str, ids=None, style="card", text=None,
           scale=1.02, hold_s=0.25, crf=18, smooth=False, log_path: Path | None = None) -> dict:
    d = cv2.aruco.getPredefinedDictionary(getattr(cv2.aruco, dictionary))
    p = cv2.aruco.DetectorParameters()
    p.cornerRefinementMethod = cv2.aruco.CORNER_REFINE_SUBPIX
    det = cv2.aruco.ArucoDetector(d, p)

    cap = cv2.VideoCapture(str(inp))
    cap.set(cv2.CAP_PROP_ORIENTATION_AUTO, 0)
    fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
    w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
    h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    rot = rotation_clockwise(inp)
    hold_frames = int(round(hold_s * fps))

    texts = {0: "A♠", 1: "K♥", 2: "Q♣", 3: "7♦"}
    cards = {}

    out.parent.mkdir(parents=True, exist_ok=True)
    tmp = out.with_suffix(".tmp.mp4")
    ff = subprocess.Popen(["ffmpeg", "-v", "error", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{w}x{h}",
                           "-r", f"{fps:.6f}", "-i", "-", "-an", "-c:v", "libx264", "-preset", "medium",
                           "-crf", str(crf), "-pix_fmt", "yuv420p", str(tmp), "-y"], stdin=subprocess.PIPE)

    # Passe 1 : lecture et detection de toutes les frames (traitement hors ligne).
    frames = []
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        frames.append(frame)
    cap.release()
    grays = [cv2.cvtColor(f, cv2.COLOR_BGR2GRAY) for f in frames]
    n = len(frames)
    per_frame: list[dict[int, np.ndarray]] = []
    detected_frames = 0
    for g in grays:
        found = detect(det, g)
        if ids is not None:
            found = {k: v for k, v in found.items() if k in ids}
        if found:
            detected_frames += 1
        per_frame.append(found)
    # Trous de detection encadres par deux detections : suivi optique avant/arriere
    # (meme methode que la verite terrain), utile pour les marqueurs coupes par le
    # bord ou flous. Pas de maintien d'une pose perimee.
    tracked_count = 0
    for mid in sorted({k for f in per_frame for k in f}):
        seen = [i for i in range(n) if mid in per_frame[i]]
        for a, b in zip(seen, seen[1:]):
            if b - a <= 1 or b - a - 1 > TRACK_MAX_GAP:
                continue
            fwd = {}
            c = per_frame[a][mid]
            for i in range(a + 1, b):
                c = track_step(grays[i - 1], grays[i], c)
                if c is None:
                    break
                fwd[i] = c
            bwd = {}
            c = per_frame[b][mid]
            for i in range(b - 1, a, -1):
                c = track_step(grays[i + 1], grays[i], c)
                if c is None:
                    break
                bwd[i] = c
            for i in range(a + 1, b):
                if i in fwd and i in bwd:
                    est = (fwd[i] * (b - i) + bwd[i] * (i - a)) / (b - a)
                elif i in fwd:
                    est = fwd[i]
                elif i in bwd:
                    est = bwd[i]
                else:
                    continue
                per_frame[i][mid] = est.astype(np.float32)
                tracked_count += 1

    filters: dict[int, list[OneEuro]] = {}
    last: dict[int, tuple[np.ndarray, int]] = {}
    log = []
    S = 512
    src_quad = np.array([[0, 0], [S - 1, 0], [S - 1, S - 1], [0, S - 1]], np.float32)
    for idx in range(n):
        frame = frames[idx]
        found = per_frame[idx]
        t = idx / fps
        drawn = []
        pose: dict[int, np.ndarray] = {}
        for mid, c in found.items():
            if smooth:
                if mid in last and idx - last[mid][1] > 1:
                    filters[mid] = [OneEuro() for _ in range(8)]
                if mid not in filters:
                    filters[mid] = [OneEuro() for _ in range(8)]
                c = np.array([filters[mid][k](float(v), t) for k, v in enumerate(c.reshape(-1))]).reshape(4, 2)
            pose[mid] = c.astype(np.float32)
            last[mid] = (c.astype(np.float32), idx)
        if smooth:
            for mid, (sm, seen_i) in last.items():
                if mid not in pose and 0 < idx - seen_i <= hold_frames:
                    pose[mid] = sm
        for mid, sm in sorted(pose.items()):
            seen = idx
            if mid not in cards:
                label = text if text else texts.get(mid, f"#{mid}")
                cards[mid] = make_card(style, label, S)
            quad = scale_quad(sm, scale).astype(np.float32)
            Hm = cv2.getPerspectiveTransform(src_quad, quad)
            x0 = int(max(0, math.floor(quad[:, 0].min())))
            y0 = int(max(0, math.floor(quad[:, 1].min())))
            x1 = int(min(w, math.ceil(quad[:, 0].max()) + 1))
            y1 = int(min(h, math.ceil(quad[:, 1].max()) + 1))
            if x1 <= x0 or y1 <= y0:
                continue
            T = np.array([[1, 0, -x0], [0, 1, -y0], [0, 0, 1]], np.float64)
            warped = cv2.warpPerspective(cards[mid], T @ Hm, (x1 - x0, y1 - y0), flags=cv2.INTER_LINEAR,
                                         borderMode=cv2.BORDER_CONSTANT, borderValue=(0, 0, 0, 0))
            a = warped[..., 3:4].astype(np.float32) / 255.0
            roi = frame[y0:y1, x0:x1].astype(np.float32)
            frame[y0:y1, x0:x1] = (warped[..., :3].astype(np.float32) * a + roi * (1 - a)).astype(np.uint8)
            drawn.append({"id": int(mid), "corners": [[round(float(x), 2), round(float(y), 2)] for x, y in quad],
                          "held": idx - seen > 0})
        ff.stdin.write(frame.tobytes())
        log.append({"frame": idx, "detected": sorted(int(k) for k in found), "drawn": drawn})
        idx += 1
    cap.release()
    ff.stdin.close()
    ff.wait()
    if rot:
        subprocess.run(["ffmpeg", "-v", "error", "-display_rotation", str((360 - rot) % 360), "-i", str(tmp),
                        "-c", "copy", "-movflags", "+faststart", str(out), "-y"], check=True)
        tmp.unlink()
    else:
        tmp.replace(out)
    stats = {"input": inp.name, "output": out.name, "frames": n,
             "frames_with_detection": detected_frames,
             "detection_rate": round(detected_frames / max(n, 1), 4),
             "tracked_marker_instances": tracked_count}
    if log_path:
        log_path.write_text(json.dumps({"stats": stats, "frames": log}, separators=(",", ":")) + "\n")
    return stats


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--input")
    ap.add_argument("--output")
    ap.add_argument("--dictionary", default="DICT_6X6_250")
    ap.add_argument("--ids", nargs="*", type=int, default=None, help="ids a incruster (defaut : tous)")
    ap.add_argument("--style", choices=["card", "plate"], default="plate",
                    help="plate = plaque magenta opaque (couleur differente du noir et du blanc, mesurable par l evaluateur)")
    ap.add_argument("--text", default=None)
    ap.add_argument("--scale", type=float, default=1.02)
    ap.add_argument("--hold", type=float, default=0.25, help="avec --smooth : maintien apres perte, en secondes")
    ap.add_argument("--smooth", action="store_true", help="lissage One Euro causal + maintien (comme l appli) ; par defaut : coins detectes/suivis sans lissage")
    ap.add_argument("--crf", type=int, default=18)
    ap.add_argument("--all", action="store_true")
    ap.add_argument("--outdir", default=str(ROOT / "baseline_out"))
    a = ap.parse_args()
    if a.all:
        manifest = json.loads((ROOT / "sources.json").read_text())
        od = Path(a.outdir)
        for c in manifest["clips"]:
            inp = clip_path(c)
            st = render(inp, od / c["clip"], c["dictionary"], c.get("eval_ids"), a.style, a.text,
                        a.scale, a.hold, a.crf, a.smooth, od / (inp.stem + ".baseline.json"))
            print(json.dumps(st))
        return
    if not a.input or not a.output:
        ap.error("--input et --output, ou --all")
    st = render(Path(a.input), Path(a.output), a.dictionary, a.ids, a.style, a.text, a.scale, a.hold, a.crf, a.smooth,
                Path(a.output).with_suffix(".baseline.json"))
    print(json.dumps(st))


if __name__ == "__main__":
    main()

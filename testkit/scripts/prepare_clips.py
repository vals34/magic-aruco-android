#!/usr/bin/env python3
"""Construit le jeu de clips de test a partir de videos reelles publiques.

Aucune image n'est generee : chaque clip est un extrait (decoupe temporelle,
reencodage H.264, suppression de l'audio) d'une video reelle dont la source et
la licence sont notees dans sources.json. Les variantes de rotation ne font
qu'ecrire une matrice d'affichage (metadonnee) sur un extrait reel.

Usage :
    python scripts/prepare_clips.py            # telecharge si besoin, decoupe, ecrit sources.json + gt/
    python scripts/prepare_clips.py --skip-gt  # sans recalculer la verite terrain
"""
from __future__ import annotations

import argparse
import hashlib
import json
import subprocess
import sys
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "_sources"
CLIPS = ROOT / "clips"
SHARED_WITH_REPO = {"6x6_nishant3_rot90_meta.mp4": "../render/src/androidTest/assets/footage/nishant3-rot90.mp4"}

LICENSES = {
    "BSD-2-Clause": "https://opensource.org/license/bsd-2-clause",
    "GPL-3.0": "https://www.gnu.org/licenses/gpl-3.0.html",
    "Apache-2.0": "https://www.apache.org/licenses/LICENSE-2.0",
}

# Chaque source : depot, branche, chemin, licence.
SOURCES = {
    "nishant1": ("nishant-1-5/aruco_detection", "main", "sample_videos/aruco1.mp4", "BSD-2-Clause"),
    "nishant2": ("nishant-1-5/aruco_detection", "main", "sample_videos/aruco2.mp4", "BSD-2-Clause"),
    "nishant3": ("nishant-1-5/aruco_detection", "main", "sample_videos/aruco3.mp4", "BSD-2-Clause"),
    "nishant4": ("nishant-1-5/aruco_detection", "main", "sample_videos/aruco4.mp4", "BSD-2-Clause"),
    "pendul": ("lcharleux/mecaruco", "master", "doc/notebooks/_data/pendul.mp4", "GPL-3.0"),
    "board": ("lcharleux/mecaruco", "master", "doc/notebooks/data/VID_20180314_141424.mp4", "GPL-3.0"),
    "reed": ("reedajohns/Video-Augmented-Reality-with-Aruco-Markers-OpenCV", "main", "video/ar_test_video.MOV", "GPL-3.0"),
    "arturo": ("arturoemx/demoArucoTracking", "main", "Video1.mkv", "GPL-3.0"),
    "itas": ("iTassadar/arucomarker_test", "main", "srs/input.mp4", "Apache-2.0"),
    "jsh": ("Jshulgach/aruco-pose", "main", "assets/WIN_20250404_11_11_34_Pro.mp4", "Apache-2.0"),
}

# nom du clip, source, debut (s), fin (s), dictionnaire, scenario, ids evalues (None = tous),
# rotation ajoutee (deg horaire d'affichage, None = garder celle de la source), fps de sortie (None = source)
CLIPS_DEF = [
    ("6x6_nishant1_handheld_turn", "nishant1", 0.0, 7.0, "DICT_6X6_250",
     "feuille tenue a la main, rotations dans le plan et en perspective ; passages ou le detecteur decroche", None, None, None),
    ("6x6_nishant2_handheld_fast", "nishant2", 2.0, 10.0, "DICT_6X6_250",
     "feuille posee puis bougee a la main, mouvement rapide vers la fin", None, None, None),
    ("6x6_nishant3_static_then_move", "nishant3", 0.0, 8.0, "DICT_6X6_250",
     "camera quasi fixe (tremblement leger) puis deplacement lent", None, None, None),
    ("6x6_nishant4_marker_cut_by_border", "nishant4", 3.0, 12.0, "DICT_6X6_250",
     "gros marqueur coupe par le bord haut de l'image, rotations ; le detecteur par defaut decroche souvent", None, None, None),
    ("6x6_mecaruco_pendulum_occlusion", "pendul", 0.0, 7.0, "DICT_6X6_250",
     "camera fixe, 2 marqueurs au mur (ids 6 et 8), un pendule passe devant le marqueur central (id 7) et le cache par moments", None, None, None),
    ("6x6_mecaruco_board_rot180", "board", 0.0, 6.0, "DICT_6X6_250",
     "planche imprimee d'environ 40 marqueurs 6x6 filmee a la main ; la source porte une rotation de 180 deg (metadonnee reelle)", None, None, None),
    ("5x5_reedajohns_wall_4markers_approach", "reed", 0.0, 8.0, "DICT_5X5_100",
     "camera portee qui s'approche d'un tableau mural avec 4 marqueurs imprimes aux coins (loin -> pres)", None, None, None),
    ("5x5_arturoemx_whiteboard_angles", "arturo", 10.0, 19.0, "DICT_5X5_100",
     "marqueur imprime sur une feuille collee au tableau blanc, camera a la main, angles et reflets", None, None, None),
    ("4x4_itassadar_table_leave_reenter", "itas", 2.6, 11.6, "DICT_4X4_50",
     "petit marqueur (id 7) sur une table, camera qui bouge, le marqueur sort du champ et y revient ; horodatage source irregulier, remis a 30 i/s", None, None, 30),
    ("5x5_jshulgach_cube_handheld_occlusion", "jsh", 0.5, 9.5, "DICT_5X5_100",
     "cube de marqueurs tenu et tourne dans la main, doigts qui cachent une partie des marqueurs", None, None, 30),
    ("6x6_nishant3_rot90_meta", "nishant3", 0.0, 8.0, "DICT_6X6_250",
     "meme extrait que 6x6_nishant3_static_then_move, avec une metadonnee de rotation de 90 deg horaire", None, 90, None),
    ("6x6_nishant3_rot180_meta", "nishant3", 0.0, 8.0, "DICT_6X6_250",
     "meme extrait que 6x6_nishant3_static_then_move, avec une metadonnee de rotation de 180 deg", None, 180, None),
    ("6x6_nishant3_rot270_meta", "nishant3", 0.0, 8.0, "DICT_6X6_250",
     "meme extrait que 6x6_nishant3_static_then_move, avec une metadonnee de rotation de 270 deg horaire", None, 270, None),
]


def sha256(p: Path) -> str:
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def fetch(key: str) -> Path:
    repo, branch, path, _ = SOURCES[key]
    dst = SRC / f"{key}{Path(path).suffix}"
    if not dst.exists():
        SRC.mkdir(parents=True, exist_ok=True)
        url = f"https://github.com/{repo}/raw/{branch}/{urllib.parse.quote(path)}"
        print("telechargement", url)
        urllib.request.urlretrieve(url, dst)
    return dst


def probe(p: Path) -> dict:
    out = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-count_frames",
                          "-show_entries", "stream=width,height,avg_frame_rate,nb_read_frames:stream_side_data=rotation:format=duration",
                          "-of", "json", str(p)], capture_output=True, text=True, check=True).stdout
    j = json.loads(out)
    s = j["streams"][0]
    rot_ccw = 0
    for sd in s.get("side_data_list", []):
        if "rotation" in sd:
            rot_ccw = int(round(float(sd["rotation"])))
    num, den = (s.get("avg_frame_rate") or "0/1").split("/")
    fps = float(num) / float(den) if float(den) else 0.0
    return {"width": s["width"], "height": s["height"], "frames": int(s["nb_read_frames"]),
            "fps": round(fps, 3), "duration_s": round(float(j["format"]["duration"]), 3),
            "rotation_clockwise": (-rot_ccw) % 360}


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--skip-gt", action="store_true")
    ap.add_argument("--crf", type=int, default=23)
    args = ap.parse_args()
    CLIPS.mkdir(parents=True, exist_ok=True)

    manifest = {"description": "Clips reels de marqueurs ArUco imprimes, extraits de videos publiques. Aucune image synthetique.",
                "clips": []}
    for name, key, t0, t1, dic, scenario, ids, rot, fps in CLIPS_DEF:
        repo, branch, path, lic = SOURCES[key]
        src = fetch(key)
        dst = CLIPS / f"{name}.mp4"
        cmd = ["ffmpeg", "-v", "error", "-noautorotate", "-ss", str(t0), "-to", str(t1), "-i", str(src),
               "-map", "0:v:0", "-an", "-c:v", "libx264", "-preset", "slow", "-crf", str(args.crf),
               "-pix_fmt", "yuv420p"]
        if fps:
            cmd += ["-r", str(fps), "-fps_mode", "cfr"]
        cmd += ["-movflags", "+faststart", str(dst), "-y"]
        subprocess.run(cmd, check=True)
        if rot is not None:
            # -display_rotation attend l'angle anti-horaire applique a l'entree.
            tmp = dst.with_suffix(".rot.mp4")
            subprocess.run(["ffmpeg", "-v", "error", "-display_rotation", str((360 - rot) % 360), "-i", str(dst),
                            "-c", "copy", "-movflags", "+faststart", str(tmp), "-y"], check=True)
            tmp.replace(dst)
        info = probe(dst)
        entry = {
            "clip": dst.name,
            "scenario": scenario,
            "dictionary": dic,
            "eval_ids": ids,
            **info,
            "size_bytes": dst.stat().st_size,
            "sha256": sha256(dst),
            "source": {
                "repository": f"https://github.com/{repo}",
                "file_url": f"https://github.com/{repo}/blob/{branch}/{urllib.parse.quote(path)}",
                "path": path,
                "sha256": sha256(src),
                "segment_s": [t0, t1],
                "license": lic,
                "license_url": LICENSES[lic],
                "attribution": f"{repo} (GitHub), {lic}",
            },
            "modifications": "extrait temporel, reencodage H.264 (CRF %d), audio supprime" % args.crf
                             + (", cadence fixee a %d i/s" % fps if fps else "")
                             + (", metadonnee de rotation %d deg horaire ajoutee" % rot if rot is not None else ""),
        }
        if dst.name in SHARED_WITH_REPO:
            # fichier deja versionne ailleurs dans le depot (PR #4) : pas de doublon dans testkit/clips
            entry["path"] = SHARED_WITH_REPO[dst.name]
            entry["path_note"] = "Fichier identique deja versionne dans le depot ; non duplique dans testkit/clips."
            shared = (ROOT / entry["path"]).resolve()
            if shared.exists() and sha256(shared) == entry["sha256"]:
                dst.unlink(missing_ok=True)
            elif shared.exists():
                print("attention : le fichier partage differe du clip produit", shared)
        manifest["clips"].append(entry)
        print(f"{dst.name}: {info['width']}x{info['height']} {info['frames']} fr {info['duration_s']}s rot={info['rotation_clockwise']} {dst.stat().st_size/1e6:.2f} Mo")

    (ROOT / "sources.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n")
    if not args.skip_gt:
        subprocess.run([sys.executable, str(ROOT / "scripts" / "make_ground_truth.py"), "--all"], check=True)


if __name__ == "__main__":
    import urllib.parse
    main()

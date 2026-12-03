"""
Build Organa's 3D body from BodyParts3D (DBCLS, CC BY-SA 2.1 JP).

    python tools/build_meshes.py

Reads data/raw/bodyparts3d/bp3d_obj_99.zip (never extracts it), groups the element
meshes into organs by their English names, simplifies each group by vertex
clustering, and writes:

    web/assets/body/organs.bin    quantised positions (uint16 xyz) + uint32 indices
    web/assets/body/organs.json   manifest: per-organ offsets, counts, bounds

Coordinates: BodyParts3D x = patient's left, y = posterior, z = up (mm).
Output (metres, three.js): X = x, Y = z, Z = -y, so the anterior view (camera on +Z)
shows the patient's left on the viewer's right, like a clinical exam.
"""

import json
import pathlib
import re
import zipfile

import numpy as np

ROOT = pathlib.Path(__file__).resolve().parents[1]
ZIP = ROOT / "data" / "raw" / "bodyparts3d" / "bp3d_obj_99.zip"
OUT = ROOT / "web" / "assets" / "body"

# organ id -> (label, name regex, clustering cell in mm)
GROUPS = {
    "skin":      ("Body surface", r"^Skin$", 14.0),
    "brain":     ("Brain", r"cerebral hemisphere|gyrus|lobe$|occipital lobe|^Cerebellum$|^Pons$|^Midbrain$|^Medulla oblongata$", 3.0),
    "heart":     ("Heart", r"^Wall of ventricle$|^Wall of (left|right) atrium$", 2.5),
    "lungs":     ("Lungs (airways)", r"^Trachea$|main bronchus|bronchial tree", 2.0),
    "liver":     ("Liver", r"^Hepatovenous segment|^Caudate lobe of liver$", 3.0),
    "stomach":   ("Stomach", r"^Stomach$", 3.0),
    "spleen":    ("Spleen", r"^Spleen$", 3.0),
    "pancreas":  ("Pancreas", r"^Pancreas$", 2.0),
    "gallbladder": ("Gallbladder", r"^Gallbladder$", 2.0),
    "kidney_l":  ("Left kidney", r"^Left kidney$", 2.0),
    "kidney_r":  ("Right kidney", r"^Right kidney$", 2.0),
    "intestine": ("Intestines", r"jejunum|ileum|^Duodenum$|colon$|^Rectum$|^Cecum$", 4.0),
    "bladder":   ("Urinary bladder", r"^Urinary bladder$", 2.5),
    "aorta":     ("Aorta", r"^(Ascending aorta|Arch of aorta|Descending thoracic aorta|Abdominal aorta)$", 2.5),
}


def parse_obj(text):
    vs, fs = [], []
    for line in text.splitlines():
        if line.startswith("v "):
            _, x, y, z = line.split()[:4]
            vs.append((float(x), float(y), float(z)))
        elif line.startswith("f "):
            ids = [int(tok.split("/")[0]) - 1 for tok in line.split()[1:]]
            for k in range(1, len(ids) - 1):  # fan-triangulate
                fs.append((ids[0], ids[k], ids[k + 1]))
    return np.array(vs, np.float64), np.array(fs, np.int64)


def cluster(v, f, cell):
    """Vertex-clustering simplification: snap to a grid, average each cell, drop collapsed faces."""
    key = np.floor(v / cell).astype(np.int64)
    _, inv = np.unique(key, axis=0, return_inverse=True)
    inv = inv.ravel()
    n = inv.max() + 1
    nv = np.zeros((n, 3)); cnt = np.bincount(inv, minlength=n)[:, None]
    np.add.at(nv, inv, v)
    nv /= cnt
    nf = inv[f]
    ok = (nf[:, 0] != nf[:, 1]) & (nf[:, 1] != nf[:, 2]) & (nf[:, 0] != nf[:, 2])
    nf = nf[ok]
    nf = np.unique(np.sort(nf, axis=1), axis=0, return_index=True)[1]
    nf = inv[f][ok][np.sort(nf)]
    return nv, nf


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    zf = zipfile.ZipFile(ZIP)
    headers = {}
    for n in zf.namelist():
        if n.endswith(".obj"):
            h = zf.open(n).read(700).decode("utf-8", "replace")
            headers[n] = re.search(r"English name : (.*)", h).group(1).strip()

    meshes = {}
    for gid, (label, pat, cell) in GROUPS.items():
        files = [n for n, name in headers.items() if re.search(pat, name, re.I)]
        if gid == "brain":  # keep brain parts only (avoid e.g. 'lobe' of other organs)
            files = [n for n in files if re.search(r"cerebr|gyrus|occipital|frontal|temporal|parietal|Cerebellum|Pons|Midbrain|Medulla", headers[n], re.I)]
        seen, V, F, off = set(), [], [], 0
        for n in sorted(files):
            text = zf.open(n).read().decode("utf-8", "replace")
            sig = (headers[n], text.count("\nv "))  # skip duplicate copies of the same element
            if sig in seen:
                continue
            seen.add(sig)
            v, f = parse_obj(text)
            if len(f) == 0:
                continue
            V.append(v); F.append(f + off); off += len(v)
        v, f = np.vstack(V), np.vstack(F)
        nv, nf = cluster(v, f, cell)
        # to three.js axes, metres
        p = np.stack([nv[:, 0], nv[:, 2], -nv[:, 1]], axis=1) / 1000.0
        meshes[gid] = (label, p.astype(np.float32), nf.astype(np.uint32), len(seen), len(f))
        print(f"{gid:11s} {len(seen):3d} parts  {len(f):7d} -> {len(nf):6d} tris  ({label})")

    allp = np.vstack([m[1] for m in meshes.values()])
    lo, hi = allp.min(0), allp.max(0)
    scale = (hi - lo) / 65535.0
    manifest = {"source": "BodyParts3D 4.0 (DBCLS), CC BY-SA 2.1 JP, simplified", "min": lo.tolist(), "max": hi.tolist(), "organs": {}}
    blob, off = bytearray(), 0
    for gid, (label, p, f, nparts, nf0) in meshes.items():
        q = np.round((p - lo) / scale).astype(np.uint16)
        pb, fb = q.tobytes(), f.tobytes()
        manifest["organs"][gid] = {"label": label, "pos": [off, len(p)], "idx": [off + len(pb), len(f) * 3],
                                   "min": p.min(0).tolist(), "max": p.max(0).tolist(), "parts": nparts}
        blob += pb
        if len(blob) % 4:
            blob += b"\0" * (4 - len(blob) % 4)
        manifest["organs"][gid]["idx"][0] = len(blob)
        blob += fb
        off = len(blob)
    (OUT / "organs.bin").write_bytes(bytes(blob))
    (OUT / "organs.json").write_text(json.dumps(manifest, indent=1))
    print(f"organs.bin {len(blob) / 1e6:.2f} MB, {len(meshes)} organs; bounds {np.round(lo, 3)} .. {np.round(hi, 3)}")


if __name__ == "__main__":
    main()

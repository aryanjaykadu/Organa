"""
Build Organa's whole-body atlas from BodyParts3D 4.0 (DBCLS, CC BY-SA 2.1 JP).

    python tools/build_body.py

Every named structure in the archive becomes one pickable part (meshes that share a
name are merged; near-identical duplicate files are dropped). Each part is tagged
with a body system and simplified by vertex clustering with a cell size scaled to
the part, so small parts (a testis, the pituitary, an ear ossicle) keep their shape.

Writes:
    web/assets/body/parts.bin   per part: uint16 xyz (quantised to global bounds) + uint16 indices
    web/assets/body/parts.json  {min, max, parts: [{id, name, sys, pos, idx, c}]}

Coordinates: BodyParts3D x = patient's left, y = posterior, z = up (mm).
three.js (metres): X = x, Y = z, Z = -y.
"""

import json
import pathlib
import re
import sys
import zipfile
from collections import defaultdict

import numpy as np

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from build_meshes import cluster, parse_obj  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parents[1]
ZIP = ROOT / "data" / "raw" / "bodyparts3d" / "bp3d_obj_99.zip"
INDEX = ROOT / "data" / "raw" / "bodyparts3d" / "index.json"
OUT = ROOT / "web" / "assets" / "body"

SKIP = re.compile(r"^(Cavity of |Anterior chamber of)|^$|^(Hair of head|Pubic hair|Eyebrow|Parenchyma of pancreas)$")

# order matters: first match wins
SYSTEMS = [
    ("skin", r"^Skin$"),
    ("digestive", r"hepatovenous segment|caudate lobe of liver|biliary tree"),
    ("reproductive", r"testis|epididymis|seminal vesicle|deferent duct|prostate|penis|corpus cavernosum|corpus spongiosum|^Urethra$"),
    ("heart", r"^Wall of|valve|leaflet|cusp of|papillary muscle|chordae|^Coronary sinus$|^(Ascending aorta|Arch of aorta|Descending thoracic aorta|Abdominal aorta|Superior vena cava|Inferior vena cava|Pulmonary trunk)$"),  # great vessels shown with the heart
    ("vessels", r"artery|arteries|vein|aorta|vena cava|trunk$|arterial arch|venous arch|palmar arch|plantar arch|venous|sinus$"),
    ("urinary", r"kidney|ureter|urinary bladder"),
    ("endocrine", r"adrenal gland|pituitary|pineal|thymus"),
    ("nerves", r"nerve|ganglion|optic tract|optic chiasm|spinal cord|cauda equina"),
    ("brain", r"gyrus|lobe$|lobule|cerebell|^Pons$|midbrain|medulla oblongata|thalamus|hippocampus|amygdala|corpus callosum|nucleus|putamen|globus pallidus|ventricle$|colliculus|fornix|hypothalamus|habenula|insula|internal capsule|commissure|mammillary|choroid plexus|aqueduct|geniculate|stria|lamina terminalis|interpeduncular|central canal|white matter|septum of telencephalon|tuber cinereum|tentorium|interventricular foramen"),
    ("respiratory", r"trachea|bronch|epiglottis|cricoid|arytenoid|thyroid cartilage|corniculate|cuneiform cartilage|conus elasticus|vocalis|nasal cartilage|alar cartilage|nasal concha|^Diaphragm$|thyrohyoid membrane"),
    ("digestive", r"liver|hepatovenous|hepatic duct|cystic duct|bile|gallbladder|pancrea|stomach|esophagus|duodenum|jejunum|ileum|ileocecal|cecum|colon|rectum|appendix|mesentery|mesocolon|mesoappendix|taenia|^Spleen$|tongue|^Lip$|gingiva|tooth|incisor|canine|molar|salivary|sublingual|submandibular|parotid|anal sphincter|uvula"),
    ("senses", r"eyeball|cornea|lens$|iris$|retina$|sclera|choroid$|vitreous|lacrimal|eyelid|corona ciliaris|external ear|^Left ear|^Right ear|cochlea|ossicle|malleus|incus|stapes|tympanic"),
    ("skeleton", r"bone|vertebra|\brib$|femur|tibia|fibula|humerus|radius|ulna|phalanx|metacarpal|metatarsal|scaphoid|lunate|triquetral|pisiform|trapezium|trapezoid|capitate|hamate|talus|calcaneus|cuboid|navicular|patella|clavicle|scapula|sternum|manubrium|mandible|maxilla|sacrum|coccyx|^Atlas$|^Axis$|ethmoid|vomer|costal cartilage|intervertebral disk|xiphoid|sesamoid"),
    ("muscles", r"."),  # remaining: muscles, tendons, ligaments, fascia
]
SYS_RE = [(s, re.compile(p, re.I)) for s, p in SYSTEMS]


def system_of(name):
    for s, rx in SYS_RE:
        if rx.search(name):
            return s
    return "muscles"


def main():
    idx = json.load(open(INDEX, encoding="utf-8"))
    by = defaultdict(list)
    for path, meta in idx.items():
        name = meta["name"].strip()
        if SKIP.search(name):
            continue
        by[name].append((path, meta))

    zf = zipfile.ZipFile(ZIP)
    zip_names = {n.split("/")[-1]: n for n in zf.namelist()}
    parts = []
    for name in sorted(by):
        chosen = []
        for path, meta in sorted(by[name], key=lambda pm: -pm[1]["vol"]):
            bmin = np.array([float(t) for t in meta["bmin"].split(",")])
            dup = any(abs(meta["vol"] - c[1]["vol"]) <= 0.03 * max(c[1]["vol"], 1e-6) and
                      np.abs(bmin - c[2]).max() < 3.0 for c in chosen)
            if not dup:
                chosen.append((path, meta, bmin))
        vs, fs, off = [], [], 0
        for path, _, _ in chosen:
            zname = zip_names.get(path.split("/")[-1])
            if not zname:
                continue
            v, f = parse_obj(zf.read(zname).decode("utf-8", "ignore"))
            if len(f) == 0:
                continue
            vs.append(v); fs.append(f + off); off += len(v)
        if not vs:
            continue
        v, f = np.vstack(vs), np.vstack(fs)
        diag = float(np.linalg.norm(v.max(0) - v.min(0)))
        sys_ = system_of(name)
        div = {"muscles": 14.0, "vessels": 16.0, "skeleton": 18.0}.get(sys_, 24.0)
        cell = 14.0 if sys_ == "skin" else float(np.clip(diag / div, 0.7, 8.0))
        nv, nf = cluster(v, f, cell)
        if len(nf) < 4:  # too small to survive; fall back to a finer grid
            nv, nf = cluster(v, f, max(0.25, cell / 3))
        if len(nf) < 4:
            continue
        # BodyParts3D mm -> three.js metres
        out = np.stack([nv[:, 0], nv[:, 2], -nv[:, 1]], 1) / 1000.0
        parts.append({"name": name, "sys": sys_, "v": out.astype(np.float32), "f": nf.astype(np.uint32)})

    allv = np.vstack([p["v"] for p in parts])
    lo, hi = allv.min(0), allv.max(0)
    blob, man = bytearray(), []
    for i, p in enumerate(parts):
        q = np.round((p["v"] - lo) / (hi - lo) * 65535).astype(np.uint16)
        a = len(blob); blob += q.tobytes()
        while len(blob) % 4: blob += b"\0"
        b = len(blob); blob += p["f"].ravel().astype(np.uint16).tobytes()  # every part has < 65536 vertices
        assert len(p["v"]) < 65536, p["name"]
        man.append({"id": i, "name": p["name"], "sys": p["sys"], "pos": [a, len(p["v"])], "idx": [b, p["f"].size],
                    "c": [round(float(x), 4) for x in (p["v"].min(0) + p["v"].max(0)) / 2]})
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "parts.bin").write_bytes(bytes(blob))
    json.dump({"min": lo.round(5).tolist(), "max": hi.round(5).tolist(), "parts": man},
              open(OUT / "parts.json", "w", encoding="utf-8"), separators=(",", ":"))
    counts = defaultdict(int)
    for p in parts: counts[p["sys"]] += 1
    print(f"{len(parts)} parts, {len(blob)/1e6:.2f} MB bin; by system: {dict(counts)}")


if __name__ == "__main__":
    main()

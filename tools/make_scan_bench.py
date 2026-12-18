"""Generate photographed-lab-report test images with known values, to measure and tune the phone's
camera reader (ML Kit text recognition + Organa's row rebuilding and value picking).

Each image is a lab report page in one of several real-world layouts, then "photographed":
tilt, perspective, uneven light, blur, noise and JPEG compression. The truth for each image is
written next to it, so the app's bench mode (debug builds) can score every reading.

    python tools/make_scan_bench.py OUT_DIR [N] [SEED]   (tuning set: seed 2026; held-out test set: seed 7)
"""
import json, math, random, sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont, ImageEnhance
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from src.reader_data import ALIASES, SKIP  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
TESTS = {t["key"]: t for t in json.load(open(ROOT / "android/app/src/main/assets/tests.json", encoding="utf-8"))["tests"]}
FONTS = ["arial.ttf", "calibri.ttf", "times.ttf", "verdana.ttf", "tahoma.ttf", "consola.ttf", "cour.ttf", "georgia.ttf", "trebuc.ttf", "ARIALN.TTF"]
FONT_DIR = Path("C:/Windows/Fonts")

# plausible printed values per test (canonical unit), wider than normal so some are flagged
SPREAD = {"hb": (7, 18, 1), "wbc": (2.5, 18, 1), "plt": (60, 520, 0), "lymph": (12, 55, 0), "eos": (0, 14, 0), "rdw": (11, 19, 1), "mcv": (62, 108, 0),
          "fglu": (70, 320, 0), "hba1c": (4.6, 12.5, 1), "glu2h": (90, 360, 0), "tchol": (120, 320, 0), "ldl": (50, 220, 0), "hdl": (25, 80, 0),
          "tg": (50, 480, 0), "alt": (8, 160, 0), "ast": (10, 140, 0), "alp": (40, 300, 0), "ggt": (8, 200, 0), "tbil": (0.2, 3.5, 1), "dbil": (0.1, 1.5, 2),
          "alb": (2.6, 5.2, 1), "tp": (5.5, 8.6, 1), "creat": (0.5, 4.5, 2), "urea": (12, 120, 0), "uacr": (5, 600, 0), "uric": (2.5, 10.5, 1),
          "na": (128, 148, 0), "k": (3.0, 6.2, 1), "ca": (7.8, 11.2, 1), "phos": (2.0, 5.5, 1), "vitd": (6, 70, 1), "b12": (120, 1200, 0),
          "ferritin": (6, 600, 0), "crp": (0.3, 60, 1), "tsh": (0.1, 14, 2), "t3": (0.8, 3.2, 2), "t4": (50, 170, 0), "psa": (0.2, 9, 2)}
GROUPS = [["hb", "wbc", "plt", "lymph", "eos", "rdw", "mcv"], ["fglu", "hba1c", "glu2h"], ["tchol", "ldl", "hdl", "tg"],
          ["alt", "ast", "alp", "ggt", "tbil", "dbil", "alb", "tp"], ["creat", "urea", "uric", "na", "k", "uacr"],
          ["ca", "phos", "vitd", "b12", "ferritin", "crp"], ["tsh", "t3", "t4"]]
GROUP_TITLE = ["COMPLETE BLOOD COUNT", "DIABETES PROFILE", "LIPID PROFILE", "LIVER FUNCTION TEST", "KIDNEY FUNCTION TEST", "VITAMINS & MINERALS", "THYROID PROFILE"]


def font(name, size):
    return ImageFont.truetype(str(FONT_DIR / name), size)


def unit_of(k):
    t = TESTS[k]
    us = t.get("units") or [[t.get("unit", ""), 1]]
    return next((u for u, f in us if abs(f - 1) < 1e-9), us[0][0])  # the canonical unit the value is in


def rng_text(k, male):
    r = TESTS[k].get("r")
    if isinstance(r, dict):
        r = r.get("m" if male else "f") or r.get("m") or r.get("f")
    if not r:
        return "< 100" if k in ("ldl",) else ""
    lo, hi = r
    if lo is None: return f"> {hi}"
    if hi is None: return f"> {lo}"
    return f"{lo} - {hi}"


def fmt(v, d):
    return f"{v:.{d}f}"


def page(rnd, male, layout):
    """Draw one report page; returns image and truth {key: value}."""
    W, H = 1700, 2400
    img = Image.new("RGB", (W, H), (252, 252, 250))
    d = ImageDraw.Draw(img)
    fname = rnd.choice(FONTS)
    fs = rnd.randint(30, 40)
    F, FB, FT = font(fname, fs), font(fname.replace(".ttf", "bd.ttf") if (FONT_DIR / fname.replace(".ttf", "bd.ttf")).exists() else fname, fs), font(fname, fs + 14)
    y = 60
    d.text((80, y), rnd.choice(["CITY DIAGNOSTICS", "SRL LABS", "METRO PATHOLOGY", "SUNRISE DIAGNOSTIC CENTRE", "DR. LAL PATHLABS"]), font=FT, fill=(20, 40, 90)); y += fs + 40
    d.text((80, y), f"Ph: 0{rnd.randint(11,99)}-{rnd.randint(2000000,9999999)}   NABL Accredited   Reg. No. {rnd.randint(1000,99999)}", font=F, fill=(60, 60, 60)); y += fs + 18
    age = rnd.randint(22, 78)
    d.text((80, y), f"Patient : Mr. Test {rnd.randint(1,99)}    Age/Sex : {age} Y / {'M' if male else 'F'}    Lab No: {rnd.randint(100000,999999)}", font=F, fill=(0, 0, 0)); y += fs + 12
    d.text((80, y), f"Collected : {rnd.randint(1,28):02d}/{rnd.randint(1,12):02d}/2026 {rnd.randint(6,11):02d}:{rnd.randint(0,59):02d}    Ref. By : Self", font=F, fill=(0, 0, 0)); y += fs + 22
    d.line((70, y, W - 70, y), fill=(0, 0, 0), width=3); y += 16
    cols = {"A": ["Test", "Result", "Unit", "Reference Range"], "B": ["Investigation", "Ref. Interval", "Observed Value", "Units"],
            "C": ["Test Name", "Result", "Flag", "Units", "Bio. Ref. Interval"], "D": ["Parameter", "Value", "Normal Range"]}[layout]
    xs = {"A": [80, 820, 1060, 1300], "B": [80, 700, 1060, 1340], "C": [80, 760, 960, 1080, 1320], "D": [80, 860, 1180]}[layout]
    for c, x in zip(cols, xs): d.text((x, y), c, font=FB, fill=(0, 0, 0))
    y += fs + 14
    d.line((70, y, W - 70, y), fill=(120, 120, 120), width=2); y += 14
    truth = {}
    groups = rnd.sample(range(len(GROUPS)), rnd.randint(2, 4))
    for gi in sorted(groups):
        if y > H - 260: break
        d.text((80, y), GROUP_TITLE[gi], font=FB, fill=(20, 40, 90)); y += fs + 12
        for k in GROUPS[gi]:
            if y > H - 220: break
            if rnd.random() < 0.25: continue
            lo, hi, dec = SPREAD[k]
            v = round(rnd.uniform(lo, hi), dec)
            if dec == 0: v = int(v)
            name = rnd.choice(ALIASES[k]) if ALIASES.get(k) and rnd.random() < 0.7 else TESTS[k]["label"]
            name = name if rnd.random() < 0.5 else name.upper()
            vs = fmt(v, dec) if dec else str(v)
            shown = vs if k != "plt" or rnd.random() < 0.5 else (fmt(v / 100, 2) if True else vs)
            unit = "lakhs/cumm" if shown != vs else unit_of(k)
            truth[k] = v
            rt = rng_text(k, male)
            flag = ("H" if rt and "-" in rt and v > float(rt.split("-")[1]) else "L" if rt and "-" in rt and v < float(rt.split("-")[0]) else "") if layout == "C" else ""
            row = {"A": [name, shown, unit, rt], "B": [name, rt, shown, unit], "C": [name, shown, flag, unit, rt], "D": [name, f"{shown} {unit}", rt]}[layout]
            for c, x in zip(row, xs):
                bold = c == shown and rnd.random() < 0.4
                d.text((x, y), c, font=FB if bold else F, fill=(0, 0, 0))
            y += fs + rnd.randint(10, 22)
            if rnd.random() < 0.12:  # method notes and look-alike lines that must not be read as values
                d.text((110, y), rnd.choice(["Method: Photometry", "(Calculated)", "Method : Enzymatic, IFCC", "Sample: Serum"] + [s for s in SKIP[:30] if isinstance(s, str)][:6]), font=font(fname, fs - 8), fill=(90, 90, 90))
                y += fs
        y += 14
    d.text((80, H - 140), "*** End of Report ***     Page 1 of 1     Printed 2026-12-17 10:42", font=F, fill=(60, 60, 60))
    return img, truth, age


def photograph(img, rnd):
    W, H = img.size
    # perspective + tilt
    ang = rnd.uniform(-4.5, 4.5)
    img = img.rotate(ang, resample=Image.BICUBIC, expand=True, fillcolor=(rnd.randint(60, 140),) * 3)
    w, h = img.size
    m = 0.04
    src = [(rnd.uniform(0, m) * w, rnd.uniform(0, m) * h), (w - rnd.uniform(0, m) * w, rnd.uniform(0, m) * h),
           (w - rnd.uniform(0, m) * w, h - rnd.uniform(0, m) * h), (rnd.uniform(0, m) * w, h - rnd.uniform(0, m) * h)]
    dst = [(0, 0), (w, 0), (w, h), (0, h)]
    A = []; B = []
    for (x, y), (u, v) in zip(dst, src):
        A += [[x, y, 1, 0, 0, 0, -u * x, -u * y], [0, 0, 0, x, y, 1, -v * x, -v * y]]; B += [u, v]
    coeffs = np.linalg.solve(np.array(A), np.array(B))
    img = img.transform((w, h), Image.PERSPECTIVE, coeffs, Image.BICUBIC)
    # uneven light
    arr = np.asarray(img).astype(np.float32)
    gx, gy = np.meshgrid(np.linspace(0, 1, w), np.linspace(0, 1, h))
    shade = 1 - rnd.uniform(0, 0.35) * (gx * rnd.choice([1, -1]) % 1) - rnd.uniform(0, 0.25) * gy
    arr = arr * shade[..., None] + np.random.default_rng(rnd.randint(0, 9999)).normal(0, rnd.uniform(2, 9), arr.shape)
    img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8))
    img = img.filter(ImageFilter.GaussianBlur(rnd.uniform(0, 1.6)))
    img = ImageEnhance.Contrast(img).enhance(rnd.uniform(0.75, 1.1))
    scale = rnd.uniform(0.55, 0.85)
    return img.resize((int(w * scale), int(h * scale)), Image.BILINEAR)


def main():
    out = Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
    n = int(sys.argv[2]) if len(sys.argv) > 2 else 60
    rnd = random.Random(int(sys.argv[3]) if len(sys.argv) > 3 else 2026)
    truths = {}
    for i in range(n):
        layout = "ABCD"[i % 4]
        male = rnd.random() < 0.5
        img, truth, age = page(rnd, male, layout)
        photo = photograph(img, rnd)
        name = f"scan_{i:03d}_{layout}.jpg"
        photo.save(out / name, quality=rnd.randint(60, 88))
        truths[name] = {"layout": layout, "age": age, "sex": 1 if male else 0, "values": truth}
    json.dump(truths, open(out / "truth.json", "w"), indent=1)
    print(f"wrote {n} photos to {out}")


if __name__ == "__main__":
    main()

"""
The routine-lab panel used by the next-best-test model.

Every adult (18+) examined in NHANES 2007-2023 becomes one row, with the ~40 values a routine
Indian lab report carries, in the units Organa uses (web/labs.js). A panel NHANES did not run in a
cycle, or a test a person did not have, is left missing; the mixture model is fitted with EM so it
learns from every value that exists without filling anything in first.

Fasting glucose, fasting triglycerides and LDL come from the morning fasting subsample only, so
they mean what they mean on an Indian report.
"""

import pathlib

import numpy as np
import pandas as pd

NH = pathlib.Path(__file__).resolve().parents[1] / "data" / "raw" / "nhanes"
CYCLES = ["E", "F", "G", "H", "I", "J", "P", "L"]

# key -> (file, column, scale). First file present in a cycle wins.
SRC = {
    "age": [("DEMO", "RIDAGEYR", 1)],
    "male": [("DEMO", "RIAGENDR", None)],
    "bmi": [("BMX", "BMXBMI", 1)], "waist": [("BMX", "BMXWAIST", 1)],
    "sbp": [("BPX", "BPXSY1", 1), ("BPXO", "BPXOSY1", 1)], "dbp": [("BPX", "BPXDI1", 1), ("BPXO", "BPXODI1", 1)],
    "hb": [("CBC", "LBXHGB", 1)], "wbc": [("CBC", "LBXWBCSI", 1)], "plt": [("CBC", "LBXPLTSI", 1)],
    "lymph": [("CBC", "LBXLYPCT", 1)], "eos": [("CBC", "LBXEOPCT", 1)], "rdw": [("CBC", "LBXRDW", 1)], "mcv": [("CBC", "LBXMCVSI", 1)],
    "fglu": [("GLU", "LBXGLU", 1)], "hba1c": [("GHB", "LBXGH", 1)],
    "tchol": [("TCHOL", "LBXTC", 1)], "hdl": [("HDL", "LBDHDD", 1)], "ldl": [("TRIGLY", "LBDLDL", 1)], "tg": [("TRIGLY", "LBXTR", 1)],
    "alt": [("BIOPRO", "LBXSATSI", 1)], "ast": [("BIOPRO", "LBXSASSI", 1)], "alp": [("BIOPRO", "LBXSAPSI", 1)], "ggt": [("BIOPRO", "LBXSGTSI", 1)],
    "tbil": [("BIOPRO", "LBXSTB", 1)], "alb": [("BIOPRO", "LBXSAL", 1)], "tp": [("BIOPRO", "LBXSTP", 1)],
    "creat": [("BIOPRO", "LBXSCR", 1)], "urea": [("BIOPRO", "LBXSBU", 2.14)],  # BUN -> urea, as Indian labs report it
    "uric": [("BIOPRO", "LBXSUA", 1)], "na": [("BIOPRO", "LBXSNASI", 1)], "k": [("BIOPRO", "LBXSKSI", 1)],
    "ca": [("BIOPRO", "LBXSCA", 1)], "phos": [("BIOPRO", "LBXSPH", 1)],
    "crp": [("HSCRP", "LBXHSCRP", 1), ("CRP", "LBXCRP", 10)],  # mg/L
    "vitd": [("VID", "LBXVIDMS", 1 / 2.496)],  # nmol/L -> ng/mL
    "ferritin": [("FERTIN", "LBXFER", 1)], "uacr": [("ALB_CR", "URDACT", 1)],
    "tsh": [("THYROD", "LBXTSH1", 1)],  # free T4 left out: the NHANES assay reads ~0.3 ng/dL below Indian lab ranges
    "t3": [("THYROD", "LBXTT3", 0.01536)], "t4": [("THYROD", "LBXTT4", 12.87)],
}
# Values a report shows that are right-skewed get modelled on the log scale.
LOG = {"wbc", "plt", "fglu", "hba1c", "tg", "alt", "ast", "alp", "ggt", "tbil", "creat", "urea", "crp", "ferritin", "uacr", "tsh", "t3", "ldl", "hdl", "uric", "vitd"}
# A few can be exactly 0 on a report; they get log(x + shift) instead.
SHIFT = {"eos": 0.5, "tbil": 0.1, "crp": 0.1, "tsh": 0.05, "uacr": 1.0}
LOG |= set(SHIFT)
VARS = [k for k in SRC if k != "male"]

# What you can actually order at an Indian lab, and what it returns.
PANELS = {
    "cbc": ("Complete blood count (CBC)", ["hb", "wbc", "plt", "lymph", "eos", "rdw", "mcv"]),
    "fglu": ("Fasting blood sugar", ["fglu"]),
    "hba1c": ("HbA1c", ["hba1c"]),
    "lipid": ("Lipid profile", ["tchol", "hdl", "ldl", "tg"]),
    "lft": ("Liver function test (LFT)", ["alt", "ast", "alp", "ggt", "tbil", "alb", "tp"]),
    "kft": ("Kidney function test (KFT)", ["creat", "urea", "uric", "na", "k"]),
    "caphos": ("Calcium and phosphorus", ["ca", "phos"]),
    "crp": ("CRP", ["crp"]),
    "vitd": ("Vitamin D", ["vitd"]),
    "ferritin": ("Ferritin", ["ferritin"]),
    "uacr": ("Urine albumin (ACR)", ["uacr"]),
    "thyroid": ("Thyroid profile", ["tsh", "t3", "t4"]),
}
# Always known before any test: from the person, a tape and a BP cuff.
FREE = ["age", "bmi", "waist", "sbp", "dbp"]


def _read(name):
    p = NH / f"{name}.xpt"
    return pd.read_sas(p, format="xport").set_index("SEQN") if p.exists() else None


def load_panel():
    rows = []
    for c in CYCLES:
        files = {}
        for key, srcs in SRC.items():
            for f, *_ in srcs:
                if f not in files:
                    files[f] = _read(f"P_{f}" if c == "P" else f"{f}_{c}")
        demo = files["DEMO"]
        out = pd.DataFrame(index=demo.index)
        for key, srcs in SRC.items():
            col = pd.Series(np.nan, index=demo.index)
            for f, name, scale in srcs:
                d = files.get(f)
                if d is None or name not in d:
                    continue
                v = d[name].reindex(demo.index)
                v = (v == 1).astype(float) if scale is None else v * scale
                col = col.fillna(v)
            out[key] = col
        out["cycle"] = c
        rows.append(out)
    d = pd.concat(rows)
    d = d[d.age >= 18]
    # drop values NHANES codes below detection as tiny numbers, and physiologically impossible ones
    for k in VARS:
        if k in LOG:
            d.loc[d[k] + SHIFT.get(k, 0) <= 0, k] = np.nan
    d.loc[d.dbp < 30, "dbp"] = np.nan
    return d.reset_index()


def transform(X):
    """report units -> model scale (log for skewed values)."""
    Z = X.copy()
    for k in VARS:
        if k in LOG:
            Z[k] = np.log(Z[k] + SHIFT.get(k, 0))
    return Z

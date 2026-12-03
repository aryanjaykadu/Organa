"""
NHANES-based organ models (US CDC National Health and Nutrition Examination Survey, public domain).

Unlike the small single-hospital datasets, NHANES is a large general-population sample with
an objective reference test for each outcome:

    fattyliver  FibroScan CAP >= 274 dB/m (steatosis)            2017-Mar 2020 + 2021-23, adults
    fibrosis    FibroScan liver stiffness >= 8.0 kPa             2017-Mar 2020 + 2021-23, adults
    bones       DXA femoral-neck T-score <= -2.5 (osteoporosis)  2005-10, 2013-14, 2017-18, age 50+
    lungs       spirometry FEV1/FVC < 0.70 (airflow obstruction) 2007-2012, age 40-79
    hearing     audiometry, better-ear average >= 25 dB          2011-12 + 2015-16, age 20-69
    gums        full-mouth periodontal exam, CDC/AAP definition  2009-2014, age 30+

Every cycle in which NHANES ran the reference test is used (download: tools/fetch_data.py).

Each is compared with the published bedside score clinicians already use:
Fatty Liver Index, FIB-4, OST, and smoking history. Analyses are unweighted (no survey
weights), so prevalences describe the examined sample, not the US population.
"""

import pathlib

import numpy as np
import pandas as pd

NH = pathlib.Path(__file__).resolve().parents[1] / "data" / "raw" / "nhanes"


def _f(key, label, unit, kind="num", transform=None, lo=None, hi=None, normal=None):
    return dict(key=key, label=label, unit=unit, kind=kind, transform=transform, lo=lo, hi=hi, normal=normal)


def _read(name):
    return pd.read_sas(NH / f"{name}.xpt", format="xport").set_index("SEQN")


def _join(names):
    out = None
    for n in names:
        d = _read(n)
        out = d if out is None else out.join(d, how="left", rsuffix="_" + n)
    return out


def _smoke(d):
    ever = d["SMQ020"].map({1.0: 1.0, 2.0: 0.0})
    now = d["SMQ040"].map({1.0: 1.0, 2.0: 1.0, 3.0: 0.0})
    current = np.where(ever == 0, 0.0, now)
    former = np.where(ever == 0, 0.0, np.where(now == 0, 1.0, np.where(now == 1, 0.0, np.nan)))
    return pd.Series(current, index=d.index, dtype=float), pd.Series(former, index=d.index, dtype=float)


# ------------------------------------------------------------------ liver (FibroScan)
def _liver_frame():
    base = ["LUX", "DEMO", "BIOPRO", "CBC", "GHB", "HDL", "BMX", "DIQ"]
    d = pd.concat([_join([f"P_{n}" for n in base]), _join([f"{n}_L" for n in base])])
    d = d[(d.LUAXSTAT == 1) & (d.RIDAGEYR >= 18)]
    X = pd.DataFrame({
        "age": d.RIDAGEYR, "male": (d.RIAGENDR == 1).astype(float),
        "bmi": d.BMXBMI, "waist": d.BMXWAIST,
        "alt": d.LBXSATSI, "ast": d.LBXSASSI, "ggt": d.LBXSGTSI, "tg": d.LBXSTR, "hdl": d.LBDHDD,
        "hba1c": d.LBXGH, "plt": d.LBXPLTSI, "alb": d.LBXSAL,
        "dm": d.DIQ010.map({1.0: 1.0, 2.0: 0.0, 3.0: 0.0}),
    })
    return d, X


def load_fattyliver():
    d, X = _liver_frame()
    ok = d.LUXCAPM.notna()
    d, X = d[ok], X[ok]
    y = (d.LUXCAPM >= 274).astype(int).values
    # baseline: Fatty Liver Index (Bedogni 2006)
    yy = 0.953 * np.log(X.tg) + 0.139 * X.bmi + 0.718 * np.log(X.ggt) + 0.053 * X.waist - 15.745
    base = (np.exp(yy) / (1 + np.exp(yy))).values
    return X.reset_index(drop=True), y, base


def load_fibrosis():
    d, X = _liver_frame()
    ok = d.LUXSMED.notna() & (d.LUXSIQRM <= 30)  # reliable stiffness readings (IQR/median <= 30%)
    d, X = d[ok], X[ok]
    y = (d.LUXSMED >= 8.0).astype(int).values
    base = (X.age * X.ast / (X.plt * np.sqrt(X.alt))).values  # FIB-4 (Sterling 2006)
    return X.reset_index(drop=True), y, base


# ------------------------------------------------------------------ bones (DXA)
NECK_MEAN, NECK_SD = 0.858, 0.120  # NHANES III white women 20-29 (Looker 1998), the ISCD reference for both sexes


def load_bones():
    frames = []
    for c in ("D", "E", "F", "H", "J"):
        d = _join([f"DXXFEM_{c}", f"DEMO_{c}", f"BIOPRO_{c}", f"BMX_{c}", f"VID_{c}", f"SMQ_{c}", f"OSQ_{c}"])
        if "LBDVIDMS" in d:  # 2005-06 names the LC-MS/MS-equivalent vitamin D differently
            d = d.rename(columns={"LBDVIDMS": "LBXVIDMS"})
        frames.append(d)
    d = pd.concat(frames)
    d = d[(d.RIDAGEYR >= 50) & d.DXXNKBMD.notna()]
    cur, _ = _smoke(d)
    frac = (d[["OSQ010A", "OSQ010B", "OSQ010C"]] == 1).any(axis=1).astype(float)
    frac[(d[["OSQ010A", "OSQ010B", "OSQ010C"]].isna()).all(axis=1)] = np.nan
    X = pd.DataFrame({
        "age": d.RIDAGEYR, "male": (d.RIAGENDR == 1).astype(float), "weight": d.BMXWT, "height": d.BMXHT,
        "alp": d.LBXSAPSI, "ca": d.LBXSCA, "phos": d.LBXSPH, "creat": d.LBXSCR, "alb": d.LBXSAL,
        "vitd": d.LBXVIDMS / 2.496,  # nmol/L -> ng/mL
        "smoker": cur, "fracture": frac,
    })
    t = (d.DXXNKBMD - NECK_MEAN) / NECK_SD
    y = (t <= -2.5).astype(int).values
    base = (-(0.2 * (X.weight - X.age))).values  # OST (Koh 2001); lower OST = higher risk
    return X.reset_index(drop=True), y, base


# ------------------------------------------------------------------ lungs (spirometry)
def load_lungs():
    frames = []
    for c in ("E", "F", "G"):
        d = _join([f"SPX_{c}", f"DEMO_{c}", f"SMQ_{c}", f"CBC_{c}", f"BMX_{c}", f"MCQ_{c}"])
        frames.append(d)
    d = pd.concat(frames)
    good = lambda col: d[col].apply(lambda v: (v.decode() if isinstance(v, bytes) else str(v)).strip() in ("A", "B", "C"))
    d = d[(d.RIDAGEYR >= 40) & (d.RIDAGEYR <= 79) & d.SPXNFEV1.notna() & d.SPXNFVC.notna() & (d.SPXNFVC > 0)
          & good("SPXNQFVC") & good("SPXNQFV1")]
    cur, former = _smoke(d)
    X = pd.DataFrame({
        "age": d.RIDAGEYR, "male": (d.RIAGENDR == 1).astype(float), "bmi": d.BMXBMI, "height": d.BMXHT,
        "smoker": cur, "exsmoker": former, "asthma": d.MCQ010.map({1.0: 1.0, 2.0: 0.0}),
        "eos": d.LBXEOPCT, "wbc": d.LBXWBCSI, "hb": d.LBXHGB,
    })
    y = (d.SPXNFEV1 / d.SPXNFVC < 0.70).astype(int).values
    base = (cur.fillna(0) * 2 + former.fillna(0)).values  # smoking history: never < former < current
    return X.reset_index(drop=True), y, base


# ------------------------------------------------------------------ hearing (audiometry)
def load_hearing():
    frames = []
    for c in ("G", "I"):
        d = _join([f"AUX_{c}", f"AUQ_{c}", f"DEMO_{c}", f"SMQ_{c}", f"DIQ_{c}", f"GHB_{c}", f"BMX_{c}", f"BIOPRO_{c}", f"CBC_{c}"])
        if "AUQ331" in d:
            d = d.rename(columns={"AUQ331": "AUQ330"})
        frames.append(d)
    d = pd.concat(frames)
    fr = ["500", "1K1", "2K", "4K"]
    ok = lambda v: v.where((v >= -10) & (v <= 120))
    pta = lambda e: pd.concat([ok(d[f"AUXU{f}{e}"]) for f in fr], axis=1).mean(axis=1, skipna=False)
    better = pd.concat([pta("R"), pta("L")], axis=1).min(axis=1, skipna=False)
    d = d[(d.RIDAGEYR >= 20) & (d.RIDAGEYR <= 69) & better.notna()]
    better = better.loc[d.index]
    cur, former = _smoke(d)
    X = pd.DataFrame({
        "age": d.RIDAGEYR, "male": (d.RIAGENDR == 1).astype(float),
        "noisejob": d.AUQ330.map({1.0: 1.0, 2.0: 0.0, 3.0: 0.0}), "firearms": d.AUQ300.map({1.0: 1.0, 2.0: 0.0}),
        "smoker": cur, "exsmoker": former, "dm": d.DIQ010.map({1.0: 1.0, 2.0: 0.0, 3.0: 0.0}),
        "hba1c": d.LBXGH, "bmi": d.BMXBMI, "creat": d.LBXSCR, "hb": d.LBXHGB,
    })
    y = (better >= 25).astype(int).values
    base = X.age.values  # age alone: the dominant known risk factor
    return X.reset_index(drop=True), y, base


# ------------------------------------------------------------------ gums (periodontal exam)
def _periodontitis(px):
    """CDC/AAP moderate-or-severe periodontitis (Eke 2012) from full-mouth interproximal sites."""
    teeth = sorted({c[3:5] for c in px.columns if c.startswith("OHX") and c[3:5].isdigit()})
    sites = ("D", "S", "P", "A")  # distal, mesial (buccal); distal, mesial (lingual)
    cal4 = pd.DataFrame(index=px.index); pd5 = pd.DataFrame(index=px.index); seen = pd.DataFrame(index=px.index)
    for t in teeth:
        la = pd.concat([px.get(f"OHX{t}LA{s}") for s in sites], axis=1)
        pc = pd.concat([px.get(f"OHX{t}PC{s}") for s in sites], axis=1)
        la, pc = la.where(la <= 20), pc.where(pc <= 20)
        cal4[t] = (la >= 4).any(axis=1); pd5[t] = (pc >= 5).any(axis=1); seen[t] = la.notna().any(axis=1)
    y = ((cal4.sum(axis=1) >= 2) | (pd5.sum(axis=1) >= 2)).astype(int)
    return y, seen.sum(axis=1)


def load_gums():
    frames = []
    for c in ("F", "G", "H"):
        px = _read(f"OHXPER_{c}")
        px = px[px.OHDPDSTS == 1]
        yy, nteeth = _periodontitis(px)
        d = _join([f"DEMO_{c}", f"SMQ_{c}", f"DIQ_{c}", f"GHB_{c}", f"BMX_{c}", f"CBC_{c}"]).loc[lambda x: x.index.isin(px.index)]
        d = d.copy().assign(_y=yy.reindex(d.index), _n=nteeth.reindex(d.index))
        frames.append(d)
    d = pd.concat(frames)
    d = d[(d.RIDAGEYR >= 30) & (d._n >= 2)]
    cur, former = _smoke(d)
    X = pd.DataFrame({
        "age": d.RIDAGEYR, "male": (d.RIAGENDR == 1).astype(float),
        "smoker": cur, "exsmoker": former, "dm": d.DIQ010.map({1.0: 1.0, 2.0: 0.0, 3.0: 0.0}),
        "hba1c": d.LBXGH, "bmi": d.BMXBMI, "wbc": d.LBXWBCSI, "plt": d.LBXPLTSI,
    })
    y = d._y.astype(int).values
    base = (cur.fillna(0) * 2 + former.fillna(0)).values  # smoking history
    return X.reset_index(drop=True), y, base


SPECS = {
    "fattyliver": dict(
        name="Fatty liver", dataset="NHANES 2017–2023 (US CDC), FibroScan",
        population="Adults 18+ in a US national health survey with a liver FibroScan",
        outcome="Liver fat on FibroScan (CAP ≥ 274 dB/m)",
        features=[_f("age", "Age", "years", lo=18, hi=80), _f("male", "Male sex", "", kind="bin"),
                  _f("bmi", "BMI", "kg/m²", lo=14, hi=70), _f("waist", "Waist", "cm", lo=55, hi=180),
                  _f("alt", "ALT (SGPT)", "U/L", transform="log", lo=3, hi=500), _f("ast", "AST (SGOT)", "U/L", transform="log", lo=5, hi=500),
                  _f("ggt", "GGT", "U/L", transform="log", lo=3, hi=1000), _f("tg", "Triglycerides", "mg/dL", transform="log", lo=20, hi=2000),
                  _f("hdl", "HDL cholesterol", "mg/dL", lo=10, hi=150), _f("hba1c", "HbA1c", "%", lo=3.5, hi=15),
                  _f("plt", "Platelets", "×10³/µL", lo=20, hi=800), _f("alb", "Albumin", "g/dL", lo=2, hi=6),
                  _f("dm", "Diagnosed diabetes", "", kind="bin")],
        baseline=("Fatty Liver Index", "Published score from triglycerides, BMI, GGT and waist (Bedogni 2006)"),
        notes=["Outcome is liver fat measured by FibroScan, not biopsy; CAP ≥ 274 dB/m detects about 9 in 10 cases of any fatty liver (Eddowes 2019).",
               "US survey participants; no survey weights; fat thresholds may differ for South Asian adults."],
    ),
    "fibrosis": dict(
        name="Liver scarring", dataset="NHANES 2017–2023 (US CDC), FibroScan",
        population="Adults 18+ with a reliable liver-stiffness reading",
        outcome="Liver stiffness ≥ 8.0 kPa on FibroScan (likely significant scarring)",
        features=[_f("age", "Age", "years", lo=18, hi=80), _f("male", "Male sex", "", kind="bin"),
                  _f("bmi", "BMI", "kg/m²", lo=14, hi=70),
                  _f("alt", "ALT (SGPT)", "U/L", transform="log", lo=3, hi=500), _f("ast", "AST (SGOT)", "U/L", transform="log", lo=5, hi=500),
                  _f("ggt", "GGT", "U/L", transform="log", lo=3, hi=1000), _f("plt", "Platelets", "×10³/µL", lo=20, hi=800),
                  _f("alb", "Albumin", "g/dL", lo=2, hi=6), _f("hba1c", "HbA1c", "%", lo=3.5, hi=15),
                  _f("dm", "Diagnosed diabetes", "", kind="bin")],
        baseline=("FIB-4", "The standard first-line liver-scarring score (Sterling 2006)"),
        notes=["Stiffness ≥ 8 kPa is a FibroScan cut-off for likely significant fibrosis, not a biopsy diagnosis.",
               "Part of the gain over FIB-4 comes from BMI and HbA1c: obesity and diabetes raise both true scarring risk and the stiffness reading itself.",
               "Few people in a general survey have advanced scarring, so the flag line catches most cases at the cost of many referrals."],
    ),
    "bones": dict(
        name="Bones", dataset="NHANES 2005–10, 2013–14, 2017–18 (US CDC), DXA hip scan",
        population="Adults 50+ in a US national health survey with a hip DXA scan",
        outcome="Osteoporosis at the hip (femoral-neck T-score ≤ −2.5)",
        features=[_f("age", "Age", "years", lo=50, hi=80), _f("male", "Male sex", "", kind="bin"),
                  _f("weight", "Weight", "kg", lo=30, hi=200), _f("height", "Height", "cm", lo=130, hi=205),
                  _f("alp", "Alkaline phosphatase", "U/L", transform="log", lo=20, hi=500), _f("ca", "Calcium", "mg/dL", lo=7, hi=12),
                  _f("phos", "Phosphate", "mg/dL", lo=1.5, hi=7), _f("creat", "Creatinine", "mg/dL", transform="log", lo=0.3, hi=10),
                  _f("alb", "Albumin", "g/dL", lo=2, hi=6), _f("vitd", "Vitamin D (25-OH)", "ng/mL", lo=3, hi=150),
                  _f("smoker", "Current smoker", "", kind="bin"), _f("fracture", "Past hip, wrist or spine fracture", "", kind="bin")],
        baseline=("OST score", "Published osteoporosis self-assessment tool: 0.2 × (weight − age) (Koh 2001)"),
        notes=["T-scores use the NHANES III young white-women reference for everyone, as recommended by ISCD; spine scans are not included.",
               "Weight and age carry most of the signal; blood tests add little. That is a finding, not a bug."],
    ),
    "lungs": dict(
        name="Lungs", dataset="NHANES 2007–2012 (US CDC), spirometry",
        population="Adults 40–79 in a US national health survey with good-quality spirometry",
        outcome="Airflow obstruction (FEV1/FVC < 0.70, before bronchodilator)",
        features=[_f("age", "Age", "years", lo=40, hi=79), _f("male", "Male sex", "", kind="bin"),
                  _f("bmi", "BMI", "kg/m²", lo=14, hi=70), _f("height", "Height", "cm", lo=130, hi=205),
                  _f("smoker", "Current smoker", "", kind="bin"), _f("exsmoker", "Former smoker", "", kind="bin"),
                  _f("asthma", "Ever told you have asthma", "", kind="bin"),
                  _f("eos", "Eosinophils", "%", lo=0, hi=20), _f("wbc", "White cells", "×10³/µL", lo=2, hi=20),
                  _f("hb", "Haemoglobin", "g/dL", lo=7, hi=20)],
        baseline=("Smoking history", "Never, former or current smoker: the main known risk factor"),
        notes=["Pre-bronchodilator spirometry overestimates COPD compared with post-bronchodilator testing; a positive result means ‘get spirometry’, not ‘you have COPD’.",
               "Blood tests barely reflect the lungs; most of the signal is smoking, age and asthma history."],
    ),
    "hearing": dict(
        name="Hearing", dataset="NHANES 2011–12 + 2015–16 (US CDC), audiometry",
        population="Adults 20–69 in a US national health survey with a full hearing test",
        outcome="Hearing loss: better-ear average of 0.5–4 kHz ≥ 25 dB",
        features=[_f("age", "Age", "years", lo=20, hi=69), _f("male", "Male sex", "", kind="bin"),
                  _f("noisejob", "Loud noise at work (ever)", "", kind="bin"), _f("firearms", "Ever used firearms", "", kind="bin"),
                  _f("smoker", "Current smoker", "", kind="bin"), _f("exsmoker", "Former smoker", "", kind="bin"),
                  _f("dm", "Diagnosed diabetes", "", kind="bin"), _f("hba1c", "HbA1c", "%", lo=3.5, hi=15),
                  _f("bmi", "BMI", "kg/m²", lo=14, hi=70), _f("creat", "Creatinine", "mg/dL", transform="log", lo=0.3, hi=10),
                  _f("hb", "Haemoglobin", "g/dL", lo=7, hi=20)],
        baseline=("Age alone", "Age is the strongest known cause of hearing loss"),
        notes=["Outcome is a measured hearing test (pure-tone audiometry), not self-report.",
               "Most of the signal is age, sex and noise exposure; blood tests add little. A flag means ‘get a hearing test’."],
    ),
    "gums": dict(
        name="Gums", dataset="NHANES 2009–2014 (US CDC), full-mouth periodontal exam",
        population="Adults 30+ in a US national health survey with a dentist’s full-mouth gum exam",
        outcome="Moderate or severe gum disease (CDC/AAP periodontitis definition)",
        features=[_f("age", "Age", "years", lo=30, hi=80), _f("male", "Male sex", "", kind="bin"),
                  _f("smoker", "Current smoker", "", kind="bin"), _f("exsmoker", "Former smoker", "", kind="bin"),
                  _f("dm", "Diagnosed diabetes", "", kind="bin"), _f("hba1c", "HbA1c", "%", lo=3.5, hi=15),
                  _f("bmi", "BMI", "kg/m²", lo=14, hi=70), _f("wbc", "White cells", "×10³/µL", lo=2, hi=20),
                  _f("plt", "Platelets", "×10³/µL", lo=20, hi=800)],
        baseline=("Smoking history", "Never, former or current smoker: the main modifiable risk factor"),
        notes=["Outcome is a dentist’s full-mouth exam measuring gum pockets and attachment loss (CDC/AAP case definition).",
               "Income and dental care strongly affect gum disease but are not on a lab report, so they are not used."],
    ),
}
LOADERS = {"fattyliver": load_fattyliver, "fibrosis": load_fibrosis, "bones": load_bones, "lungs": load_lungs,
           "hearing": load_hearing, "gums": load_gums}

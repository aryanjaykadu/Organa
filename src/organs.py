"""
Organ datasets: loaders and the input specification each model exposes to the app.

Every organ = one public, labelled dataset. Inputs are values found on routine lab
reports (plus age/sex/BP). Skewed lab values are log-transformed; the transform is
part of the spec so the browser applies exactly the same maths.

    liver     ILPD (UCI #225)             583 patients, Andhra Pradesh, India
    kidney    Chronic Kidney Disease      400 patients, India (UCI #336)
    pancreas  Pima Indians Diabetes       768 women of Pima heritage (OpenML #37)
    thyroid   Thyroid Disease, 'allhypo'  3,772 referrals, Garvan Institute (UCI #102)
"""

import io
import pathlib
import re
import zipfile

import numpy as np
import pandas as pd

RAW = pathlib.Path(__file__).resolve().parents[1] / "data" / "raw"


def _f(key, label, unit, kind="num", transform=None, lo=None, hi=None, normal=None):
    return dict(key=key, label=label, unit=unit, kind=kind, transform=transform, lo=lo, hi=hi, normal=normal)


SPECS = {
    "liver": dict(
        name="Liver", dataset="Indian Liver Patient Dataset (ILPD), UCI #225",
        population="583 patients from north-east Andhra Pradesh, India; 71% had liver disease",
        outcome="Liver disease (as recorded by the source hospital)",
        features=[
            _f("age", "Age", "years", lo=4, hi=90),
            _f("male", "Male sex", "", kind="bin"),
            _f("tbil", "Total bilirubin", "mg/dL", transform="log", lo=0.1, hi=75, normal="0.1–1.2"),
            _f("dbil", "Direct bilirubin", "mg/dL", transform="log", lo=0.1, hi=20, normal="0–0.3"),
            _f("alp", "Alkaline phosphatase (ALP)", "IU/L", transform="log", lo=40, hi=2200, normal="44–147"),
            _f("alt", "ALT (SGPT)", "IU/L", transform="log", lo=5, hi=2000, normal="7–56"),
            _f("ast", "AST (SGOT)", "IU/L", transform="log", lo=5, hi=5000, normal="10–40"),
            _f("tp", "Total protein", "g/dL", lo=2.5, hi=10, normal="6.0–8.3"),
            _f("alb", "Albumin", "g/dL", lo=0.9, hi=5.5, normal="3.4–5.4"),
        ],
        baseline=("Count of abnormal liver tests", "Number of ALT, AST, ALP, total bilirubin above normal (the way a report flags them)"),
    ),
    "kidney": dict(
        name="Kidneys", dataset="Chronic Kidney Disease, UCI #336",
        population="400 patients from one hospital in Tamil Nadu, India; 62% with CKD",
        outcome="Chronic kidney disease (clinician label)",
        features=[
            _f("age", "Age", "years", lo=2, hi=90),
            _f("bp", "Blood pressure (as recorded)", "mmHg", lo=50, hi=180),
            _f("glu", "Random blood glucose", "mg/dL", transform="log", lo=22, hi=490),
            _f("urea", "Blood urea", "mg/dL", transform="log", lo=1.5, hi=391, normal="15–40"),
            _f("creat", "Serum creatinine", "mg/dL", transform="log", lo=0.4, hi=76, normal="0.6–1.3"),
            _f("na", "Sodium", "mEq/L", lo=104, hi=163, normal="135–145"),
            _f("k", "Potassium", "mEq/L", lo=2.5, hi=7.6, normal="3.5–5.0"),
            _f("hb", "Haemoglobin", "g/dL", lo=3.1, hi=17.8, normal="12–17"),
            _f("htn", "Hypertension", "", kind="bin"),
            _f("dm", "Diabetes", "", kind="bin"),
        ],
        baseline=("Serum creatinine alone", "The standard single kidney-function marker"),
    ),
    "pancreas": dict(
        name="Pancreas (diabetes)", dataset="Pima Indians Diabetes, NIDDK via OpenML #37",
        population="768 women of Pima Indian heritage, aged 21+, Arizona, USA; 35% developed diabetes",
        outcome="Diabetes (WHO criteria) at examination or within 5 years",
        features=[
            _f("glu2h", "2-hour glucose (oral glucose tolerance test)", "mg/dL", lo=44, hi=199, normal="< 140"),
            _f("bmi", "BMI", "kg/m²", lo=18, hi=67),
            _f("age", "Age", "years", lo=21, hi=81),
            _f("dbp", "Diastolic blood pressure", "mmHg", lo=24, hi=122),
            _f("preg", "Number of pregnancies", "", lo=0, hi=17),
        ],
        baseline=("2-hour glucose alone", "The glucose test a doctor would read first"),
    ),
    "thyroid": dict(
        name="Thyroid (hypothyroidism)", dataset="Thyroid Disease 'allhypo', UCI #102 (Garvan Institute)",
        population="3,772 thyroid referrals, Sydney, Australia, 1980s; 7.7% hypothyroid",
        outcome="Hypothyroidism (primary, compensated or secondary)",
        features=[
            _f("age", "Age", "years", lo=1, hi=94),
            _f("male", "Male sex", "", kind="bin"),
            _f("tsh", "TSH", "mIU/L", transform="log", lo=0.005, hi=530, normal="0.4–4.0"),
            _f("t3", "Total T3", "nmol/L", lo=0.05, hi=10.6, normal="1.2–2.8"),
            _f("tt4", "Total T4", "nmol/L", lo=2, hi=430, normal="60–150"),
            _f("on_thyroxine", "On thyroxine", "", kind="bin"),
        ],
        baseline=("TSH alone", "The standard thyroid screening test"),
    ),
}


def load_liver():
    zf = zipfile.ZipFile(RAW / "ilpd" / "ilpd.zip")
    df = pd.read_csv(zf.open("Indian Liver Patient Dataset (ILPD).csv"), header=None,
                     names=["age", "gender", "tbil", "dbil", "alp", "alt", "ast", "tp", "alb", "ag", "sel"])
    X = pd.DataFrame({"age": df.age, "male": (df.gender.str.strip() == "Male").astype(float),
                      **{k: df[k].astype(float) for k in ["tbil", "dbil", "alp", "alt", "ast", "tp", "alb"]}})
    y = (df.sel == 1).astype(int).values
    base = ((df.alt > 56).astype(int) + (df.ast > 40) + (df.alp > 147) + (df.tbil > 1.2)).astype(float).values
    return X, y, base


def _read_arff_rows(text):
    rows, data = [], False
    for line in text.splitlines():
        s = line.strip()
        if not s or s.startswith("%"):
            continue
        if s.lower().startswith("@data"):
            data = True; continue
        if data:
            parts = [p.strip().strip("'\"") for p in re.split(r",", s.replace("\t", "")) if p.strip() != ""]
            rows.append(parts)
    return rows


def load_kidney():
    text = (RAW / "ckd" / "Chronic_Kidney_Disease" / "chronic_kidney_disease_full.arff").read_text(errors="replace")
    cols = ["age", "bp", "sg", "al", "su", "rbc", "pc", "pcc", "ba", "bgr", "bu", "sc", "sod", "pot", "hemo",
            "pcv", "wbcc", "rbcc", "htn", "dm", "cad", "appet", "pe", "ane", "class"]
    rows = [r[:25] for r in _read_arff_rows(text) if len(r) >= 25]
    df = pd.DataFrame(rows, columns=cols).replace("?", np.nan)
    num = lambda c: pd.to_numeric(df[c], errors="coerce")
    yes = lambda c: df[c].map(lambda v: np.nan if pd.isna(v) else float(str(v).strip() == "yes"))
    X = pd.DataFrame({"age": num("age"), "bp": num("bp"), "glu": num("bgr"), "urea": num("bu"), "creat": num("sc"),
                      "na": num("sod"), "k": num("pot"), "hb": num("hemo"), "htn": yes("htn"), "dm": yes("dm")})
    y = (df["class"].str.strip() == "ckd").astype(int).values
    base = num("sc").values
    return X, y, base


def load_pancreas():
    text = (RAW / "pima" / "pima.arff").read_text()
    rows = _read_arff_rows(text)
    df = pd.DataFrame(rows, columns=["preg", "plas", "pres", "skin", "insu", "mass", "pedi", "age", "class"])
    num = lambda c: pd.to_numeric(df[c], errors="coerce")
    zero_na = lambda c: num(c).where(num(c) > 0)  # 0 is a missing-value code in this dataset
    X = pd.DataFrame({"glu2h": zero_na("plas"), "bmi": zero_na("mass"), "age": num("age"),
                      "dbp": zero_na("pres"), "preg": num("preg")})
    y = (df["class"].str.strip() == "tested_positive").astype(int).values
    base = zero_na("plas").values
    return X, y, base


def load_thyroid():
    zf = zipfile.ZipFile(RAW / "thyroid" / "thyroid.zip")
    cols = ["age", "sex", "on_thyroxine", "query_on_thyroxine", "on_antithyroid", "sick", "pregnant", "surgery",
            "i131", "q_hypo", "q_hyper", "lithium", "goitre", "tumor", "hypopit", "psych", "tsh_m", "tsh", "t3_m", "t3",
            "tt4_m", "tt4", "t4u_m", "t4u", "fti_m", "fti", "tbg_m", "tbg", "ref", "cls"]
    frames = []
    for fn in ("allhypo.data", "allhypo.test"):
        frames.append(pd.read_csv(zf.open(fn), header=None, names=cols, na_values="?"))
    df = pd.concat(frames, ignore_index=True)
    label = df.cls.astype(str).str.split(".").str[0].str.strip()
    X = pd.DataFrame({"age": pd.to_numeric(df.age, errors="coerce").where(lambda a: a < 110),
                      "male": (df.sex == "M").astype(float).where(df.sex.notna()),
                      "tsh": pd.to_numeric(df.tsh, errors="coerce"), "t3": pd.to_numeric(df.t3, errors="coerce"),
                      "tt4": pd.to_numeric(df.tt4, errors="coerce"),
                      "on_thyroxine": (df.on_thyroxine == "t").astype(float)})
    y = (label != "negative").astype(int).values
    base = X["tsh"].values
    return X, y, base


LOADERS = {"liver": load_liver, "kidney": load_kidney, "pancreas": load_pancreas, "thyroid": load_thyroid}


def design(X: pd.DataFrame, spec, medians: dict):
    """Raw inputs -> model matrix: impute with TRAINING medians, clip to the training range, transform.

    No missing-value flags: in some of these datasets missingness itself tracks the label
    (a dataset artefact), and in the app every value is entered by the user."""
    out = {}
    for f in spec["features"]:
        v = X[f["key"]].astype(float)
        v = v.fillna(medians[f["key"]])
        if f["kind"] == "num" and f["lo"] is not None:
            v = v.clip(f["lo"], f["hi"])
        if f["transform"] == "log":
            v = np.log(v.clip(lower=1e-3))
        out[f["key"]] = v
    return pd.DataFrame(out, index=X.index)[[f["key"] for f in spec["features"]]]

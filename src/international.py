"""
International datasets (UCI Machine Learning Repository, CC BY 4.0). Download: tools/fetch_data.py

    gallbladder  Gallstone dataset, UCI #1150   319 people, Ankara VM Medical Park Hospital, Turkey (2022)
                 routine bloods + body measures, gallstones confirmed by ultrasound
    HCV data     UCI #571                       615 people, Hannover Medical School, Germany
                 used as an EXTERNAL test of the Indian-trained liver model (not for training)
"""

import pathlib
import re
import zipfile

import numpy as np
import pandas as pd

RAW = pathlib.Path(__file__).resolve().parents[1] / "data" / "raw"


def _f(key, label, unit, kind="num", transform=None, lo=None, hi=None, normal=None):
    return dict(key=key, label=label, unit=unit, kind=kind, transform=transform, lo=lo, hi=hi, normal=normal)


def _read_xlsx(path):
    """Minimal .xlsx reader: the UCI gallstone file has a workbook header openpyxl rejects."""
    z = zipfile.ZipFile(path)
    strs = [re.sub("<[^>]+>", "", m) for m in re.findall(r"<si>(.*?)</si>", z.read("xl/sharedStrings.xml").decode(), re.S)]
    rows = []
    for r in re.findall(r"<row[^>]*>(.*?)</row>", z.read("xl/worksheets/sheet1.xml").decode(), re.S):
        row = {}
        for col, attr, inner in re.findall(r'<c r="([A-Z]+)\d+"([^>]*?)(?:/>|>(.*?)</c>)', r, re.S):
            v = re.search(r"<v>(.*?)</v>", inner or "")
            v = v.group(1) if v else None
            if v is not None and 't="s"' in attr:
                v = strs[int(v)]
            row[col] = v
        rows.append(row)
    df = pd.DataFrame(rows[1:])
    df.columns = [rows[0].get(c, c) for c in df.columns]
    return df.apply(lambda s: pd.to_numeric(s, errors="coerce"))


def load_gallbladder():
    d = _read_xlsx(RAW / "gallstone" / "dataset-uci.xlsx")
    X = pd.DataFrame({
        "age": d["Age"], "male": (d["Gender"] == 0).astype(float),  # 0 = male (mean height 174 vs 160 cm)
        "bmi": d["Body Mass Index (BMI)"], "dm": d["Diabetes Mellitus (DM)"].astype(float),
        "fglu": d["Glucose"], "tchol": d["Total Cholesterol (TC)"], "ldl": d["Low Density Lipoprotein (LDL)"],
        "hdl": d["High Density Lipoprotein (HDL)"], "tg": d["Triglyceride"],
        "ast": d["Aspartat Aminotransferaz (AST)"], "alt": d["Alanin Aminotransferaz (ALT)"], "alp": d["Alkaline Phosphatase (ALP)"],
        "creat": d["Creatinine"], "crp": d["C-Reactive Protein (CRP)"], "hb": d["Hemoglobin (HGB)"], "vitd": d["Vitamin D"],
    })
    X.loc[X.tg < 10, "tg"] = np.nan  # a few values were entered in mmol/L-like units
    y = d["Gallstone Status"].astype(int).values
    base = X.bmi.values  # BMI alone: obesity is the textbook gallstone risk factor
    return X.reset_index(drop=True), y, base


def load_hcv_external():
    """German HCV cohort mapped to the ILPD liver model's inputs (units converted to US)."""
    h = pd.read_csv(RAW / "hcv" / "hcvdat0.csv")
    h = h[~h.Category.str.startswith("0s")]  # 'suspect blood donor': no confirmed label
    X = pd.DataFrame({
        "age": h.Age, "male": (h.Sex == "m").astype(float),
        "tbil": h.BIL / 17.1, "dbil": np.nan,  # µmol/L -> mg/dL; direct bilirubin not measured (median-imputed)
        "alp": h.ALP, "alt": h.ALT, "ast": h.AST,
        "tp": h.PROT / 10, "alb": h.ALB / 10,  # g/L -> g/dL
    })
    y = (~h.Category.str.startswith("0")).astype(int).values  # hepatitis, fibrosis or cirrhosis vs blood donor
    base = ((X.alt > 56).astype(int) + (X.ast > 40) + (X.alp > 147) + (X.tbil > 1.2)).values
    return X.reset_index(drop=True), y, base


SPECS = {
    "gallbladder": dict(
        name="Gallbladder", dataset="Gallstone dataset, UCI #1150 (Turkey)",
        population="319 adults at a hospital in Ankara, Turkey (2022); half had gallstones on ultrasound",
        outcome="Gallstones on ultrasound",
        features=[_f("age", "Age", "years", lo=20, hi=96), _f("male", "Male sex", "", kind="bin"),
                  _f("bmi", "BMI", "kg/m²", lo=15, hi=55), _f("dm", "Diabetes", "", kind="bin"),
                  _f("fglu", "Fasting glucose", "mg/dL", transform="log", lo=60, hi=500),
                  _f("tchol", "Total cholesterol", "mg/dL", lo=60, hi=400), _f("ldl", "LDL cholesterol", "mg/dL", lo=10, hi=300),
                  _f("hdl", "HDL cholesterol", "mg/dL", lo=20, hi=150), _f("tg", "Triglycerides", "mg/dL", transform="log", lo=20, hi=1000),
                  _f("ast", "AST (SGOT)", "U/L", transform="log", lo=5, hi=300), _f("alt", "ALT (SGPT)", "U/L", transform="log", lo=3, hi=400),
                  _f("alp", "Alkaline phosphatase", "U/L", transform="log", lo=7, hi=300), _f("creat", "Creatinine", "mg/dL", lo=0.4, hi=2),
                  _f("crp", "CRP", "mg/L", transform="log", lo=0.1, hi=50), _f("hb", "Haemoglobin", "g/dL", lo=8, hi=19),
                  _f("vitd", "Vitamin D (25-OH)", "ng/mL", lo=3, hi=60)],
        baseline=("BMI alone", "Obesity is the classic gallstone risk factor"),
        notes=["Case-control sample (half with gallstones), so probabilities run high for a general population.",
               "Small single-hospital dataset from Turkey; treat as a pointer to get an ultrasound, not a finding.",
               "CRP (inflammation) carries the most weight, so the model partly picks up gallbladder inflammation that is already present."],
    ),
}
LOADERS = {"gallbladder": load_gallbladder}
EXTERNAL = {"liver": ("HCV data, Hannover, Germany (UCI #571)", load_hcv_external)}

"""
Check Organa's published-equation implementations before they go in the app.

    python tools/validate_scores.py

1. Pooled Cohort Equations (Goff et al., Circulation 2014; ACC/AHA 10-year ASCVD risk):
   reproduce the worked examples published with the guideline.
2. PhenoAge (Levine et al., Aging 2018; "biological age" from 9 blood tests + age):
   on NHANES 2017-Mar 2020 it should track chronological age closely (the original paper
   reports r ~ 0.94 in NHANES), with a mean difference near zero.

Writes reports/scores_validation.json. The browser (web/labs.js) uses the same formulas.
"""

import json
import math
import pathlib
import sys

import numpy as np
import pandas as pd

ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from src.nhanes import _join  # noqa: E402

PCE = {  # (sex, race): coefficients, baseline survival, mean of sum
    ("f", "white"): dict(ln_age=-29.799, ln_age2=4.884, ln_tc=13.540, ln_age_tc=-3.114, ln_hdl=-13.578, ln_age_hdl=3.149,
                         ln_tsbp=2.019, ln_age_tsbp=0, ln_usbp=1.957, ln_age_usbp=0, smoker=7.574, ln_age_smoker=-1.665, dm=0.661, s0=0.9665, mean=-29.18),
    ("f", "black"): dict(ln_age=17.114, ln_age2=0, ln_tc=0.940, ln_age_tc=0, ln_hdl=-18.920, ln_age_hdl=4.475,
                         ln_tsbp=29.291, ln_age_tsbp=-6.432, ln_usbp=27.820, ln_age_usbp=-6.087, smoker=0.691, ln_age_smoker=0, dm=0.874, s0=0.9533, mean=86.61),
    ("m", "white"): dict(ln_age=12.344, ln_age2=0, ln_tc=11.853, ln_age_tc=-2.664, ln_hdl=-7.990, ln_age_hdl=1.769,
                         ln_tsbp=1.797, ln_age_tsbp=0, ln_usbp=1.764, ln_age_usbp=0, smoker=7.837, ln_age_smoker=-1.795, dm=0.658, s0=0.9144, mean=61.18),
    ("m", "black"): dict(ln_age=2.469, ln_age2=0, ln_tc=0.302, ln_age_tc=0, ln_hdl=-0.307, ln_age_hdl=0,
                         ln_tsbp=1.916, ln_age_tsbp=0, ln_usbp=1.809, ln_age_usbp=0, smoker=0.549, ln_age_smoker=0, dm=0.645, s0=0.8954, mean=19.54),
}


def pce(sex, race, age, tc, hdl, sbp, treated, smoker, dm):
    c = PCE[(sex, race)]
    la, lt, lh, ls = math.log(age), math.log(tc), math.log(hdl), math.log(sbp)
    s = (c["ln_age"] * la + c["ln_age2"] * la * la + c["ln_tc"] * lt + c["ln_age_tc"] * la * lt + c["ln_hdl"] * lh + c["ln_age_hdl"] * la * lh
         + (c["ln_tsbp"] * ls + c["ln_age_tsbp"] * la * ls if treated else c["ln_usbp"] * ls + c["ln_age_usbp"] * la * ls)
         + c["smoker"] * smoker + c["ln_age_smoker"] * la * smoker + c["dm"] * dm)
    return 1 - c["s0"] ** math.exp(s - c["mean"])


def phenoage(age, alb_gdl, creat_mgdl, glu_mgdl, crp_mgl, lymph_pct, mcv, rdw, alp, wbc):
    xb = (-19.907 - 0.0336 * alb_gdl * 10 + 0.0095 * creat_mgdl * 88.42 + 0.1953 * glu_mgdl / 18.016
          + 0.0954 * np.log(np.maximum(crp_mgl, 0.01) / 10) - 0.0120 * lymph_pct + 0.0268 * mcv + 0.3306 * rdw
          + 0.00188 * alp + 0.0554 * wbc + 0.0804 * age)
    g = 0.0076927
    m = 1 - np.exp(-np.exp(xb) * (np.exp(120 * g) - 1) / g)
    return 141.50225 + np.log(-0.00553 * np.log(1 - m)) / 0.090165


def main():
    out = {}
    # Goff 2014 worked example: 55 y, TC 213, HDL 50, SBP 120 untreated, non-smoker, no diabetes
    ex = {("f", "white"): 2.1, ("f", "black"): 3.0, ("m", "white"): 5.3, ("m", "black"): 6.1}
    got = {f"{s}/{r}": round(100 * pce(s, r, 55, 213, 50, 120, False, 0, 0), 1) for (s, r) in ex}
    out["pce_examples"] = {"expected_pct": {f"{s}/{r}": v for (s, r), v in ex.items()}, "computed_pct": got}
    ok = all(abs(got[f"{s}/{r}"] - v) <= 0.15 for (s, r), v in ex.items())
    print("PCE worked examples:", got, "OK" if ok else "MISMATCH")
    assert ok, "PCE implementation does not reproduce the published examples"

    d = _join(["P_DEMO", "P_BIOPRO", "P_CBC", "P_HSCRP"])
    d = d[d.RIDAGEYR >= 20]
    pa = phenoage(d.RIDAGEYR, d.LBXSAL, d.LBXSCR, d.LBXSGL, d.LBXHSCRP, d.LBXLYPCT, d.LBXMCVSI, d.LBXRDW, d.LBXSAPSI, d.LBXWBCSI)
    v = pd.DataFrame({"age": d.RIDAGEYR, "pa": pa}).replace([np.inf, -np.inf], np.nan).dropna()
    r = float(np.corrcoef(v.age, v.pa)[0, 1]); diff = v.pa - v.age
    out["phenoage_nhanes"] = dict(n=int(len(v)), r_with_age=round(r, 3), mean_diff_years=round(float(diff.mean()), 2),
                                  sd_diff_years=round(float(diff.std()), 2), p10_p90_diff=[round(float(diff.quantile(.1)), 1), round(float(diff.quantile(.9)), 1)])
    print("PhenoAge on NHANES 2017-2020:", out["phenoage_nhanes"])
    assert r > 0.85, "PhenoAge does not track age: formula error?"
    (ROOT / "reports").mkdir(exist_ok=True)
    json.dump(out, open(ROOT / "reports" / "scores_validation.json", "w"), indent=1)


if __name__ == "__main__":
    main()

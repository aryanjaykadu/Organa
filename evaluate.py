"""
Organa evaluation + export.

    python evaluate.py          # all organs, 5 x 5-fold CV, ~1-2 min
    python evaluate.py --quick  # 1 repeat

For each organ: standardised L2 logistic regression (C tuned by inner CV), all
learned steps inside the training fold (imputation medians, scaling, C, and the
flag threshold). Compared with a one-marker clinical baseline. Patient-level
bootstrap CIs. Then the final model is fit on all data and exported for the
browser (coefficients + 200 bootstrap refits for uncertainty ranges).

Writes reports/results.json, reports/summary.md and web/data/organs/<organ>.json.
"""

import argparse
import json
import pathlib
import sys
import time

import numpy as np
import pandas as pd
from scipy.stats import rankdata
from sklearn.linear_model import LogisticRegression, LogisticRegressionCV
from sklearn.model_selection import StratifiedKFold

sys.path.insert(0, str(pathlib.Path(__file__).parent))
from src.organs import LOADERS, SPECS, design  # noqa: E402
from src import international, nhanes  # noqa: E402

SPECS.update(nhanes.SPECS); LOADERS.update(nhanes.LOADERS)
SPECS.update(international.SPECS); LOADERS.update(international.LOADERS)

ROOT = pathlib.Path(__file__).parent
CS = np.logspace(-3, 1, 9)
TARGET_SENS = 0.90  # "flag for follow-up" operating point: catch 9 in 10 cases


def auc(y, p):
    pos = y == 1; n1, n0 = pos.sum(), (~pos).sum()
    if n1 == 0 or n0 == 0:
        return np.nan
    r = rankdata(p)
    return float((r[pos].sum() - n1 * (n1 + 1) / 2) / (n1 * n0))


def ci(a):
    a = np.asarray(a); a = a[~np.isnan(a)]
    return [float(np.percentile(a, 2.5)), float(np.percentile(a, 97.5))]


class Model:
    """Median-impute -> design -> standardise -> tuned L2 logistic regression."""

    def __init__(self, spec, seed):
        self.spec, self.seed = spec, seed

    def fit(self, X, y):
        self.med = {k: float(X[k].median()) for k in X.columns}
        D = design(X, self.spec, self.med).values
        self.mu, self.sd = D.mean(0), D.std(0) + 1e-9
        Z = (D - self.mu) / self.sd
        self.lr = LogisticRegressionCV(Cs=CS, cv=StratifiedKFold(5, shuffle=True, random_state=self.seed),
                                       scoring="neg_log_loss", max_iter=5000, l1_ratios=(0.0,),
                                       use_legacy_attributes=False).fit(Z, y)
        self.C = float(np.atleast_1d(self.lr.C_)[0])
        return self

    def predict(self, X):
        Z = (design(X, self.spec, self.med).values - self.mu) / self.sd
        return self.lr.predict_proba(Z)[:, 1]


ALPHA = 0.10  # conformal: each answer is wrong at most 10% of the time, separately for people with and without the condition


def conformal_q(y, p, alpha=ALPHA):
    """Class-conditional (Mondrian) split-conformal thresholds from calibration predictions.
    Score for a person with the condition: 1 - p; without: p."""
    out = []
    for c, s in ((0, p[y == 0]), (1, 1 - p[y == 1])):
        n = len(s); lvl = min(1.0, np.ceil((n + 1) * (1 - alpha)) / n)
        out.append(float(np.quantile(s, lvl, method="higher")))
    return out  # [q0, q1]


def conformal_set(p, q):
    """'yes' (follow up), 'no' (clear) or 'unsure' (both answers still plausible at this confidence)."""
    yes, no = (1 - p) <= q[1], p <= q[0]
    return np.where(yes & ~no, "yes", np.where(no & ~yes, "no", "unsure"))


def threshold_for(y, p, sens):
    pos = np.sort(p[y == 1]); k = int(np.floor((1 - sens) * len(pos)))
    return float(pos[k])


def evaluate_organ(key, repeats, folds, seed, B):
    spec = SPECS[key]
    X, y, base = LOADERS[key]()
    n = len(y)
    P = np.zeros((repeats, n)); flag = np.zeros((repeats, n), int); Cs = []
    CS_ = np.empty((repeats, n), dtype=object)
    for r in range(repeats):
        for f, (tr, te) in enumerate(StratifiedKFold(folds, shuffle=True, random_state=seed + 1000 * r).split(X, y)):
            s = seed + 1000 * r + f
            m = Model(spec, s).fit(X.iloc[tr], y[tr]); Cs.append(m.C)
            P[r, te] = m.predict(X.iloc[te])
            inner = np.zeros(len(tr))
            for itr, ite in StratifiedKFold(3, shuffle=True, random_state=s).split(X.iloc[tr], y[tr]):
                inner[ite] = Model(spec, s).fit(X.iloc[tr].iloc[itr], y[tr][itr]).predict(X.iloc[tr].iloc[ite])
            thr = threshold_for(y[tr], inner, TARGET_SENS)
            flag[r, te] = (P[r, te] >= thr).astype(int)
            cs = conformal_set(P[r, te], conformal_q(y[tr], inner))
            CS_[r, te] = cs

    b = np.nan_to_num(base, nan=np.nanmedian(base))
    rng = np.random.default_rng(seed)
    boots = [rng.integers(0, n, n) for _ in range(B)]
    m_auc = lambda idx: np.mean([auc(y[idx], row[idx]) for row in P])
    b_auc = lambda idx: auc(y[idx], b[idx])
    auc_m, auc_b = m_auc(np.arange(n)), b_auc(np.arange(n))
    d_boot = [m_auc(i) - b_auc(i) for i in boots]

    def op(row):
        tp = int(((row == 1) & (y == 1)).sum()); fn = int(((row == 0) & (y == 1)).sum())
        tn = int(((row == 0) & (y == 0)).sum()); fp = int(((row == 1) & (y == 0)).sum())
        return dict(sensitivity=tp / max(1, tp + fn), specificity=tn / max(1, tn + fp),
                    ppv=tp / max(1, tp + fp), flagged_per_100=100 * (tp + fp) / n, missed_per_100=100 * fn / n)
    ops = [op(row) for row in flag]
    opm = {k: float(np.mean([o[k] for o in ops])) for k in ops[0]}

    pm = P.mean(0)
    lp = np.log(np.clip(pm, 1e-6, 1 - 1e-6) / np.clip(1 - pm, 1e-6, 1))
    slope = float(LogisticRegression(C=1e6, max_iter=1000).fit(lp.reshape(-1, 1), y).coef_[0, 0])
    res = dict(
        organ=key, name=spec["name"], dataset=spec["dataset"], population=spec["population"], outcome=spec["outcome"],
        n=int(n), prevalence=float(y.mean()),
        auroc=float(auc_m), auroc_ci=ci([m_auc(i) for i in boots]), auroc_per_repeat=[auc(y, row) for row in P],
        baseline=dict(name=spec["baseline"][0], why=spec["baseline"][1], auroc=float(auc_b), auroc_ci=ci([b_auc(i) for i in boots])),
        delta=dict(value=float(auc_m - auc_b), ci=ci(d_boot), p_le_0=float(np.mean(np.array(d_boot) <= 0))),
        brier=float(np.mean([np.mean((row - y) ** 2) for row in P])), calibration_slope=slope,
        calibration_in_large=float(pm.mean() - y.mean()),
        operating_point=dict(target_sensitivity=TARGET_SENS, **opm), C_median=float(np.median(Cs)),
    )
    # conformal answers, scored on people the calibration never saw
    hit = lambda cs, yy: (cs == "unsure") | ((cs == "yes") & (yy == 1)) | ((cs == "no") & (yy == 0))  # noqa: E731
    res["conformal"] = dict(
        alpha=ALPHA,
        coverage=float(np.mean([hit(row, y).mean() for row in CS_])),
        coverage_with=float(np.mean([hit(row[y == 1], y[y == 1]).mean() for row in CS_])),
        coverage_without=float(np.mean([hit(row[y == 0], y[y == 0]).mean() for row in CS_])),
        decided=float(np.mean([(row != "unsure").mean() for row in CS_])),
        yes=float(np.mean([(row == "yes").mean() for row in CS_])), no=float(np.mean([(row == "no").mean() for row in CS_])),
    )
    notes = []
    if res["auroc"] > 0.97:
        notes.append("Near-perfect separation in this dataset. Treat as an upper bound: real-world data will be messier.")
    if key == "thyroid":
        notes.append("The label was assigned largely from TSH and T4, so a high score is expected and mainly shows the model reproduces lab-based diagnosis.")
    if key == "pancreas":
        notes.append("Women of one heritage group only, and the glucose input is a 2-hour OGTT value, not a fasting glucose.")
    if key == "liver":
        notes.append("71% of this cohort had liver disease (a hospital sample), so probabilities run high for a general population.")
    if key == "kidney":
        notes.append("One hospital, many missing values, and clear-cut cases; the dataset is known to be easy to separate.")
    notes += spec.get("notes", [])
    res["notes"] = notes
    return res, X, y


def export_organ(key, X, y, seed, res):
    spec = SPECS[key]
    m = Model(spec, seed).fit(X, y)
    D = design(X, spec, m.med).values; Z = (D - m.mu) / m.sd
    rng, boot = np.random.default_rng(seed), []
    while len(boot) < 200:
        i = rng.integers(0, len(y), len(y))
        if len(np.unique(y[i])) < 2:
            continue
        lr = LogisticRegression(C=m.C, max_iter=5000).fit(Z[i], y[i])
        boot.append([round(float(lr.intercept_[0]), 4)] + [round(float(c), 4) for c in lr.coef_[0]])
    # threshold for "flag" on the full data: inner OOF at 90% sensitivity
    oof = np.zeros(len(y))
    for tr, te in StratifiedKFold(5, shuffle=True, random_state=seed).split(X, y):
        oof[te] = Model(spec, seed).fit(X.iloc[tr], y[tr]).predict(X.iloc[te])
    thr = threshold_for(y, oof, TARGET_SENS)
    conf = dict(alpha=ALPHA, q=conformal_q(y, oof))
    feats = []
    for f in spec["features"]:
        col = X[f["key"]].dropna()
        feats.append({**f, "median": m.med[f["key"]], "p01": float(col.quantile(0.01)), "p99": float(col.quantile(0.99))})
    out = dict(key=key, name=spec["name"], features=feats, intercept=float(m.lr.intercept_[0]),
               coef=[float(c) for c in m.lr.coef_[0]], mean=m.mu.tolist(), scale=m.sd.tolist(), C=m.C, boot=boot,
               threshold=thr, conformal=conf, evaluation=res)
    # sanity: the browser formula reproduces sklearn
    zz = m.lr.intercept_[0] + Z @ m.lr.coef_[0]
    assert np.allclose(1 / (1 + np.exp(-zz)), m.predict(X), atol=1e-9)
    if key in international.EXTERNAL:  # test the final model on a cohort from another country
        name, loader = international.EXTERNAL[key]
        Xe, ye, be = loader()
        pe = m.predict(Xe); rng2 = np.random.default_rng(seed)
        bs = [rng2.integers(0, len(ye), len(ye)) for _ in range(1000)]
        res["external"] = dict(dataset=name, n=int(len(ye)), prevalence=float(ye.mean()),
                               auroc=auc(ye, pe), auroc_ci=ci([auc(ye[i], pe[i]) for i in bs]),
                               baseline_auroc=auc(ye, be), baseline_ci=ci([auc(ye[i], be[i]) for i in bs]),
                               flag_sensitivity=float((pe[ye == 1] >= thr).mean()), flag_specificity=float((pe[ye == 0] < thr).mean()))
        out["evaluation"] = res
        print(f"  external {name}: n={len(ye)} AUROC {res['external']['auroc']:.3f} baseline {res['external']['baseline_auroc']:.3f}")
    path = ROOT / "web" / "data" / "organs" / f"{key}.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(out, separators=(",", ":")))
    return thr


def main():
    ap = argparse.ArgumentParser(); ap.add_argument("--quick", action="store_true")
    ap.add_argument("--seed", type=int, default=42); ap.add_argument("--repeats", type=int, default=5)
    ap.add_argument("--folds", type=int, default=5); ap.add_argument("--bootstrap", type=int, default=1000)
    ap.add_argument("--only", nargs="*", help="organ keys to run (default: all)")
    a = ap.parse_args()
    if a.quick:
        a.repeats, a.bootstrap = 1, 200
    t0, results = time.time(), []
    for key in (a.only or LOADERS):
        res, X, y = evaluate_organ(key, a.repeats, a.folds, a.seed, a.bootstrap)
        res["threshold_full"] = export_organ(key, X, y, a.seed, res)
        results.append(res)
        print(f"{key:9s} n={res['n']:4d} prev={res['prevalence']:.2f}  AUROC {res['auroc']:.3f} "
              f"({res['auroc_ci'][0]:.3f}-{res['auroc_ci'][1]:.3f})  baseline {res['baseline']['auroc']:.3f}  "
              f"delta {res['delta']['value']:+.3f} ({res['delta']['ci'][0]:+.3f},{res['delta']['ci'][1]:+.3f})  "
              f"sens {res['operating_point']['sensitivity']:.2f} spec {res['operating_point']['specificity']:.2f}  slope {res['calibration_slope']:.2f}  "
              f"conformal cover {res['conformal']['coverage']:.2f} (with {res['conformal']['coverage_with']:.2f}, without {res['conformal']['coverage_without']:.2f}) decided {res['conformal']['decided']:.2f}")
    prev_path = ROOT / "reports" / "results.json"
    if a.only and prev_path.exists():  # partial run: keep the other organs' results
        done = {r["organ"] for r in results}
        old = [r for r in json.load(open(prev_path))["organs"] if r["organ"] not in done]
        order = list(LOADERS)
        results = sorted(old + results, key=lambda r: order.index(r["organ"]) if r["organ"] in order else 99)
    cfg = dict(seed=a.seed, repeats=a.repeats, folds=a.folds, bootstrap=a.bootstrap, target_sensitivity=TARGET_SENS,
               runtime_s=round(time.time() - t0, 1), sklearn=__import__("sklearn").__version__, python=sys.version.split()[0])
    (ROOT / "reports").mkdir(exist_ok=True)
    json.dump(dict(config=cfg, organs=results), open(ROOT / "reports" / "results.json", "w"), indent=1)
    L = ["# Organa evaluation", "", f"{a.repeats}x{a.folds}-fold CV, seed {a.seed}, bootstrap B={a.bootstrap}. Flag threshold set inside training folds for {int(TARGET_SENS*100)}% sensitivity.", "",
         "| Organ | Dataset (n, prevalence) | AUROC (95% CI) | One-marker baseline | Δ vs baseline (95% CI) | Sens. | Spec. | Flagged /100 | Missed /100 | Cal. slope |",
         "|---|---|---|---|---|---|---|---|---|---|"]
    for r in results:
        o = r["operating_point"]
        L.append(f"| {r['name']} | {r['dataset']} ({r['n']}, {r['prevalence']:.0%}) | {r['auroc']:.3f} ({r['auroc_ci'][0]:.3f}-{r['auroc_ci'][1]:.3f}) | "
                 f"{r['baseline']['name']}: {r['baseline']['auroc']:.3f} | {r['delta']['value']:+.3f} ({r['delta']['ci'][0]:+.3f}, {r['delta']['ci'][1]:+.3f}) | "
                 f"{o['sensitivity']:.2f} | {o['specificity']:.2f} | {o['flagged_per_100']:.1f} | {o['missed_per_100']:.1f} | {r['calibration_slope']:.2f} |")
    ext = [r for r in results if "external" in r]
    if ext:
        L += ["", "## External test in another country", "", "The final model, trained on one country, scored without refitting on a cohort from another.", "",
              "| Organ | Trained on | Tested on (n, prevalence) | AUROC (95% CI) | Baseline AUROC | Sens. / Spec. at the app's flag line |", "|---|---|---|---|---|---|"]
        for r in ext:
            e = r["external"]
            L.append(f"| {r['name']} | {r['dataset']} | {e['dataset']} ({e['n']}, {e['prevalence']:.0%}) | {e['auroc']:.3f} ({e['auroc_ci'][0]:.3f}-{e['auroc_ci'][1]:.3f}) | "
                     f"{r['baseline']['name']}: {e['baseline_auroc']:.3f} | {e['flag_sensitivity']:.2f} / {e['flag_specificity']:.2f} |")
    L += ["", "## Caveats per organ", ""] + [f"- **{r['name']}:** " + " ".join(r["notes"]) for r in results]
    (ROOT / "reports" / "summary.md").write_text("\n".join(L) + "\n", encoding="utf-8")
    print(f"done in {time.time() - t0:.0f}s")


if __name__ == "__main__":
    main()

"""
Is logistic regression leaving accuracy on the table? Head-to-head on identical folds.

    python tools/benchmark.py            # ~10-20 min on CPU

For every organ model (except heart, which comes from CardioAI) four learners see exactly the
same 5-fold split (seed 42):

  logistic    what Organa ships: median impute, standardise, L2 logistic, C tuned by inner CV
  xgboost     gradient-boosted trees, native missing-value handling, early stopping on an inner split
  mlp         one small neural network per organ (64-32, ReLU, dropout), early stopping
  multitask   ONE network for the six NHANES outcomes (fatty liver, scarring, osteoporosis, airflow
              obstruction, hearing loss, gum disease): a shared trunk over the union of their inputs
              plus one head per outcome. Each exam trains the heads it has a label for, so ~51,000
              exams shape one shared picture of a person's health.

Reported: out-of-fold AUROC and Brier score, and the AUROC difference vs logistic with a paired
patient-level bootstrap 95% CI. Writes reports/benchmark.json and reports/benchmark.md.
"""

import json
import pathlib
import sys
import time

import numpy as np
import torch
import xgboost as xgb
from sklearn.model_selection import StratifiedKFold, train_test_split

ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from evaluate import Model, auc, ci, SPECS, LOADERS  # noqa: E402

SEED = 42
NHANES6 = ["fattyliver", "fibrosis", "bones", "lungs", "hearing", "gums"]
ORGANS = [k for k in LOADERS if k != "heart"]
torch.set_num_threads(8)


# ------------------------------------------------------------------ learners
def fit_xgb(X, y, seed):
    Xtr, Xva, ytr, yva = train_test_split(X, y, test_size=0.2, stratify=y, random_state=seed)
    m = xgb.XGBClassifier(n_estimators=600, max_depth=3, learning_rate=0.03, subsample=0.8, colsample_bytree=0.8,
                          min_child_weight=5, reg_lambda=1.0, eval_metric="logloss", early_stopping_rounds=40,
                          random_state=seed, n_jobs=8, verbosity=0)
    m.fit(Xtr, ytr, eval_set=[(Xva, yva)], verbose=False)
    return lambda Xt: m.predict_proba(Xt)[:, 1]


class Prep:
    """median impute + missing indicators + standardise (fitted on training rows only)."""

    def fit(self, X):
        self.cols = list(X.columns)
        self.med = X.median()
        self.miss = [c for c in self.cols if X[c].isna().any()]
        D = self._raw(X)
        self.mu, self.sd = D.mean(0), D.std(0) + 1e-6
        return self

    def _raw(self, X):
        X = X.reindex(columns=self.cols)
        D = X.fillna(self.med).values.astype(np.float32)
        I = X[self.miss].isna().values.astype(np.float32) if self.miss else np.zeros((len(X), 0), np.float32)
        return np.hstack([D, I])

    def __call__(self, X):
        return ((self._raw(X) - self.mu) / self.sd).astype(np.float32)


class Net(torch.nn.Module):
    def __init__(self, d, heads):
        super().__init__()
        self.trunk = torch.nn.Sequential(torch.nn.Linear(d, 64), torch.nn.ReLU(), torch.nn.Dropout(0.15),
                                         torch.nn.Linear(64, 32), torch.nn.ReLU(), torch.nn.Dropout(0.1))
        self.heads = torch.nn.Linear(32, heads)

    def forward(self, x):
        return self.heads(self.trunk(x))


def train_net(Z, Y, M, seed, epochs=120, patience=12):
    """Z: inputs, Y: labels (n, T), M: label mask (n, T). Early stopping on a 15% inner split."""
    g = torch.Generator().manual_seed(seed); torch.manual_seed(seed)
    n = len(Z); idx = torch.randperm(n, generator=g).numpy(); nv = int(0.15 * n)
    va, tr = idx[:nv], idx[nv:]
    Z, Y, M = map(torch.tensor, (Z, Y.astype(np.float32), M.astype(np.float32)))
    # weight each task's positives so rare outcomes still shape the trunk
    pos = (Y * M).sum(0) / M.sum(0).clamp(min=1)
    pw = ((1 - pos) / pos.clamp(min=1e-3)).sqrt()
    net = Net(Z.shape[1], Y.shape[1])
    opt = torch.optim.AdamW(net.parameters(), lr=2e-3, weight_decay=1e-3)
    bce = torch.nn.BCEWithLogitsLoss(reduction="none", pos_weight=pw)
    lossf = lambda logit, y, m: ((bce(logit, y) * m).sum(0) / m.sum(0).clamp(min=1)).sum()  # noqa: E731
    best, bad, state = np.inf, 0, None
    for ep in range(epochs):
        net.train()
        for b in torch.randperm(len(tr), generator=g).split(256):
            i = tr[b.numpy()]
            opt.zero_grad(); lossf(net(Z[i]), Y[i], M[i]).backward(); opt.step()
        net.eval()
        with torch.no_grad():
            v = lossf(net(Z[va]), Y[va], M[va]).item()
        if v < best - 1e-4:
            best, bad, state = v, 0, {k: t.clone() for k, t in net.state_dict().items()}
        else:
            bad += 1
            if bad >= patience:
                break
    net.load_state_dict(state); net.eval()
    return net


def logits_to_p(net, Z):
    with torch.no_grad():
        return torch.sigmoid(net(torch.tensor(Z))).numpy()


# pos_weight shifts the predicted base rate; recalibrate the intercept on the training rows so
# probabilities (and Brier scores) stay comparable with the other learners.
def recal(p_tr, y_tr):
    from sklearn.linear_model import LogisticRegression
    lg = np.log(np.clip(p_tr, 1e-6, 1 - 1e-6) / np.clip(1 - p_tr, 1e-6, 1))
    lr = LogisticRegression(C=1e6).fit(lg.reshape(-1, 1), y_tr)
    return lambda p: lr.predict_proba(np.log(np.clip(p, 1e-6, 1 - 1e-6) / np.clip(1 - p, 1e-6, 1)).reshape(-1, 1))[:, 1]


def main():
    t0 = time.time()
    data = {k: LOADERS[k]() for k in ORGANS}
    folds = {k: list(StratifiedKFold(5, shuffle=True, random_state=SEED).split(data[k][0], data[k][1])) for k in ORGANS}
    P = {k: {m: np.zeros(len(data[k][1])) for m in ("logistic", "xgboost", "mlp")} for k in ORGANS}
    for k in NHANES6:
        P[k]["multitask"] = np.zeros(len(data[k][1]))

    for k in ORGANS:
        X, y, _ = data[k]
        for f, (tr, te) in enumerate(folds[k]):
            s = SEED + f
            P[k]["logistic"][te] = Model(SPECS[k], s).fit(X.iloc[tr], y[tr]).predict(X.iloc[te])
            P[k]["xgboost"][te] = fit_xgb(X.iloc[tr], y[tr], s)(X.iloc[te])
            pr = Prep().fit(X.iloc[tr]); Ztr = pr(X.iloc[tr])
            net = train_net(Ztr, y[tr][:, None], np.ones((len(tr), 1)), s)
            cal = recal(logits_to_p(net, Ztr)[:, 0], y[tr])
            P[k]["mlp"][te] = cal(logits_to_p(net, pr(X.iloc[te]))[:, 0])
        print(f"{k:11s} " + "  ".join(f"{m} {auc(y, p):.3f}" for m, p in P[k].items() if m != "multitask"), f"{time.time() - t0:.0f}s", flush=True)

    # multi-task: fold f of every NHANES outcome trains together
    import pandas as pd
    cols = sorted(set().union(*[data[k][0].columns for k in NHANES6]))
    for f in range(5):
        s = SEED + f
        Xs, Ys, Ms = [], [], []
        for t, k in enumerate(NHANES6):
            X, y, _ = data[k]; tr = folds[k][f][0]
            Xs.append(X.iloc[tr].reindex(columns=cols)); Y = np.zeros((len(tr), 6)); Y[:, t] = y[tr]
            M = np.zeros((len(tr), 6)); M[:, t] = 1; Ys.append(Y); Ms.append(M)
        Xall = pd.concat(Xs, ignore_index=True)
        pr = Prep().fit(Xall)
        net = train_net(pr(Xall), np.vstack(Ys), np.vstack(Ms), s)
        for t, k in enumerate(NHANES6):
            X, y, _ = data[k]; tr, te = folds[k][f]
            cal = recal(logits_to_p(net, pr(X.iloc[tr].reindex(columns=cols)))[:, t], y[tr])
            P[k]["multitask"][te] = cal(logits_to_p(net, pr(X.iloc[te].reindex(columns=cols)))[:, t])
        print("multitask fold", f, f"{time.time() - t0:.0f}s", flush=True)

    # ------------------------------------------------------------------ summarise
    out = {}
    rng = np.random.default_rng(SEED)
    for k in ORGANS:
        y = data[k][1]; n = len(y)
        boots = [rng.integers(0, n, n) for _ in range(1000)]
        row = {}
        for m, p in P[k].items():
            r = dict(auroc=auc(y, p), brier=float(np.mean((p - y) ** 2)))
            if m != "logistic":
                d = [auc(y[i], p[i]) - auc(y[i], P[k]["logistic"][i]) for i in boots]
                r["delta"] = float(r["auroc"] - auc(y, P[k]["logistic"])); r["delta_ci"] = ci(d)
            row[m] = r
        out[k] = dict(name=SPECS[k]["name"], n=int(n), prevalence=float(y.mean()), learners=row)
        print(k, {m: (round(v["auroc"], 3), [round(c, 3) for c in v.get("delta_ci", [])]) for m, v in row.items()}, flush=True)
    (ROOT / "reports" / "benchmark.json").write_text(json.dumps(out, indent=1))
    (ROOT / "web" / "data" / "benchmark.json").write_text(json.dumps(out, separators=(",", ":")))
    L = ["# Learner benchmark (identical 5-fold split, seed 42)", "",
         "AUROC out of fold; Δ = difference from logistic regression with a paired bootstrap 95% CI.", "",
         "| Organ | n | Logistic | XGBoost (Δ) | Neural net (Δ) | Multi-task net (Δ) |", "|---|---|---|---|---|---|"]
    for k, o in out.items():
        lr = o["learners"]
        cell = lambda m: f"{lr[m]['auroc']:.3f} ({lr[m]['delta']:+.3f}, {lr[m]['delta_ci'][0]:+.3f} to {lr[m]['delta_ci'][1]:+.3f})" if m in lr else "–"  # noqa: E731
        L.append(f"| {o['name']} | {o['n']} | {lr['logistic']['auroc']:.3f} | {cell('xgboost')} | {cell('mlp')} | {cell('multitask')} |")
    (ROOT / "reports" / "benchmark.md").write_text("\n".join(L) + "\n", encoding="utf-8")
    print("done", f"{time.time() - t0:.0f}s")


if __name__ == "__main__":
    main()

"""
Train and evaluate the next-best-test model, then export it for the web app and the phone.

    python tools/train_nbt.py            # ~10-20 min on a laptop

1. Fit a missing-data Gaussian mixture per sex on 80% of NHANES 2007-2023 adults.
2. On the held-out 20%, hide each value in turn and predict it from everything else that person
   has: accuracy (R^2), 80%-interval coverage, and how well P(outside range) ranks real results (AUROC).
   Baselines: the same model told only age and sex, and one Gaussian instead of a mixture.
3. Sequential testing: held-out adults who had every panel start with only age, BMI, waist and BP.
   Each policy orders one panel at a time; after each, we check how many of the final answers
   (model flags + out-of-range results, from their real full workup) Organa already has right.
   Policies: next best test, the usual order doctors request panels in, and random.
Writes web/data/nbt.json, android/app/src/main/assets/nbt.json and reports/nbt.md.
"""

import json
import pathlib
import sys
import time

import numpy as np
from sklearn.metrics import roc_auc_score

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from src.panel import load_panel, transform, VARS, LOG, SHIFT, PANELS, FREE  # noqa: E402
from src.gmm import MissingGMM, _patterns  # noqa: E402
from src.nbt import NextTest, LAB_VARS, abnormal, load_ranges, from_model, model_vars  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parents[1]
K = int(sys.argv[1]) if len(sys.argv) > 1 else 8
N_SIM = int(sys.argv[2]) if len(sys.argv) > 2 else 200
USUAL = ["cbc", "fglu", "lipid", "lft", "kft", "hba1c", "thyroid", "uacr", "crp", "vitd", "ferritin", "caphos"]


def loo(g, Z, cols):
    """hide each observed value in cols, predict from the rest. Returns {var: (z_true, mean, sd)} on the standardised scale
    (sd from the mixture: sqrt of total variance)."""
    out = {VARS[j]: ([], [], [], []) for j in cols}
    M = ~np.isnan(Z)
    for o, idx in _patterns(M):
        for j in cols:
            if not o[j]:
                continue
            oo = o.copy(); oo[j] = False
            m = ~oo
            jj = list(np.where(m)[0]).index(j)
            zo = Z[np.ix_(idx, oo)]
            lw = np.zeros((len(idx), g.K)); mus = np.zeros((len(idx), g.K)); vs = np.zeros(g.K)
            for k in range(g.K):
                S = g.S[k]; mu = g.mu[k]
                Soo = S[np.ix_(oo, oo)] if oo.any() else None
                if oo.any():
                    a = np.linalg.solve(Soo, S[np.ix_(oo, [j])])[:, 0]
                    mus[:, k] = mu[j] + (zo - mu[oo]) @ a
                    vs[k] = S[j, j] - S[np.ix_([j], oo)][0] @ a
                    Lc = np.linalg.cholesky(Soo); d = np.linalg.solve(Lc, (zo - mu[oo]).T)
                    lw[:, k] = np.log(g.pi[k]) - 0.5 * (d ** 2).sum(0) - np.log(np.diag(Lc)).sum()
                else:
                    mus[:, k] = mu[j]; vs[k] = S[j, j]; lw[:, k] = np.log(g.pi[k])
            w = np.exp(lw - lw.max(1, keepdims=True)); w /= w.sum(1, keepdims=True)
            mean = (w * mus).sum(1)
            var = (w * (vs + mus ** 2)).sum(1) - mean ** 2
            t, mm, ss, ww = out[VARS[j]]
            t.append(Z[idx, j]); mm.append(mean); ss.append(np.sqrt(np.maximum(var, 1e-9)))
            ww.append((w, mus, np.sqrt(np.maximum(vs, 1e-12))))
    return out


def mixture_cdf(x, w, mus, sds):
    from scipy.stats import norm
    return (w * norm.cdf((x[:, None] - mus) / sds)).sum(1)


def main():
    t0 = time.time()
    d = load_panel()
    Zdf = transform(d)[VARS]
    mu, sd = Zdf.mean().values, Zdf.std().values
    Z = ((Zdf.values - mu) / sd)
    male = (d.male.values == 1)
    rng = np.random.default_rng(0)
    test = rng.random(len(Z)) < 0.2
    print(f"{len(Z)} adults, {test.sum()} held out", flush=True)

    G, G1, ll = {}, {}, {}
    for s in (1, 0):
        tr = (male == bool(s)) & ~test
        G[s] = MissingGMM(K, iters=150).fit(Z[tr])
        G1[s] = MissingGMM(1, iters=50).fit(Z[tr])
        ll[s] = (G[s].loglik(Z[(male == bool(s)) & test]), G1[s].loglik(Z[(male == bool(s)) & test]))
        print("sex", s, "fitted", G[s].iters_, "iters, held-out loglik", ll[s], f"{time.time() - t0:.0f}s", flush=True)

    # ---------------------------------------------------------------- 2. hide-one-value accuracy
    ranges = load_ranges()
    cols = [VARS.index(v) for v in LAB_VARS]
    age_i = VARS.index("age")
    rows = {v: dict(n=0) for v in LAB_VARS}
    acc = {v: {"mix": [], "one": [], "agesex": []} for v in LAB_VARS}
    for s in (1, 0):
        te = (male == bool(s)) & test
        Zt = Z[te]
        Za = np.full_like(Zt, np.nan); Za[:, age_i] = Zt[:, age_i]
        res_mix, res_one = loo(G[s], Zt, cols), loo(G1[s], Zt, cols)
        # age+sex only: put the target back, everything else hidden
        for j in cols:
            v = VARS[j]
            Zaj = Za.copy(); Zaj[:, j] = Zt[:, j]
            r_age = loo(G[s], Zaj, [j])[v]
            for name, r in (("mix", res_mix[v]), ("one", res_one[v]), ("agesex", r_age)):
                if not r[0]:
                    continue
                acc[v][name].append((np.concatenate(r[0]), np.concatenate(r[1]), np.concatenate(r[2]), r[3], s))
    table = []
    for v in LAB_VARS:
        i = VARS.index(v); row = dict(key=v)
        for name in ("mix", "one", "agesex"):
            parts = acc[v][name]
            if not parts:
                continue
            t = np.concatenate([p[0] for p in parts]); m = np.concatenate([p[1] for p in parts]); sdv = np.concatenate([p[2] for p in parts])
            r2 = 1 - np.mean((t - m) ** 2) / np.var(t)
            row[name + "_r2"] = float(r2)
            if name == "mix":
                # 80% interval coverage and P(abnormal) AUROC from the full mixture
                cov, ys, ps = [], [], []
                for (tt, mm, ss, wl, s) in parts:
                    W = np.concatenate([x[0] for x in wl]); MU = np.concatenate([x[1] for x in wl])
                    SD = np.concatenate([np.broadcast_to(x[2], x[1].shape) for x in wl])
                    c = mixture_cdf(tt, W, MU, SD)
                    cov.append((c > 0.1) & (c < 0.9))
                    t_raw = from_model(v, tt * sd[i] + mu[i])
                    a = abnormal(ranges[v], t_raw, bool(s)) if v in ranges else None
                    if a is not None:
                        # P(abnormal) by Monte Carlo from the predictive mixture
                        R = np.random.default_rng(1)
                        kk = np.array([R.choice(len(w_), 200, p=w_) for w_ in W])
                        dr = np.take_along_axis(MU, kk, 1) + np.take_along_axis(SD, kk, 1) * R.standard_normal(kk.shape)
                        ab = abnormal(ranges[v], from_model(v, dr * sd[i] + mu[i]), bool(s))
                        ys.append(a); ps.append(ab.mean(1))
                row["coverage80"] = float(np.concatenate(cov).mean()); row["n"] = int(len(t))
                if ys:
                    y = np.concatenate(ys); p = np.concatenate(ps)
                    row["prevalence"] = float(y.mean())
                    if 0 < y.mean() < 1:
                        row["auroc"] = float(roc_auc_score(y, p))
                        row["calib_in_large"] = float(p.mean() - y.mean())
        table.append(row)
        print(v, {k: round(x, 3) if isinstance(x, float) else x for k, x in row.items()}, flush=True)

    # ---------------------------------------------------------------- 3. sequential testing
    nt = NextTest(G, mu, sd)
    need = [VARS.index(v) for p, (_, ks) in PANELS.items() if p not in ("thyroid", "vitd", "ferritin") for v in ks]
    full = np.where(test & ~np.isnan(Z[:, need]).any(1) & ~np.isnan(Z[:, [VARS.index(f) for f in FREE]]).any(1))[0]
    pick = rng.choice(full, min(N_SIM, len(full)), replace=False)
    print("sequential sim on", len(pick), "people with every core panel", flush=True)
    steps = 6
    curves = {p: np.zeros(steps + 1) for p in ("nbt", "usual", "random")}
    counts = np.zeros(steps + 1)
    for n_i, r in enumerate(pick):
        s = int(male[r])
        x_true = {VARS[i]: float(from_model(VARS[i], Z[r, i] * sd[i] + mu[i])) for i in range(len(VARS)) if not np.isnan(Z[r, i])}
        prof = dict(male=float(s))
        avail = [p for p, (_, ks) in PANELS.items() if all(k in x_true for k in ks if k != "ldl") and any(k in x_true for k in ks)]
        Ztrue = Z[r].copy()
        Ztrue_f = np.nan_to_num(Ztrue)  # unmeasured (thyroid etc.) don't count below
        truth = nt._questions(Ztrue_f[None], prof, x_true["age"], s)
        known = {k: bool(v[0]) for k, v in truth.items()
                 if (k[4:] in x_true if k.startswith("lab:") else all(x in x_true for x in model_vars(nt.M[k[6:]])))}
        # model questions only count if every lab the model uses was measured
        for pol in curves:
            obs = {k: x_true[k] for k in FREE}
            order = list(USUAL) if pol == "usual" else list(np.random.default_rng(r).permutation(avail)) if pol == "random" else None
            for step in range(steps + 1):
                res = nt.run(obs, prof, n_out=24, n_in=32, seed=int(r) + step)
                Q = res["open"]
                right = 0; tot = 0
                for k, y in known.items():
                    if k.startswith("lab:") and k[4:] in obs:
                        q = float(abnormal(nt.T[k[4:]], np.array([obs[k[4:]]]), bool(s))[0])
                    else:
                        q = Q.get(k)
                        if q is None:
                            continue
                    right += (q >= 0.5) == y; tot += 1
                curves[pol][step] += right / tot
                if pol == "nbt":
                    counts[step] += 1
                if step == steps:
                    break
                cand = [x for x in res["ranked"] if x["panel"] in avail]
                if pol == "nbt":
                    nxt = cand[0]["panel"] if cand else None
                else:
                    nxt = next((p for p in order if p in avail and any(k not in obs for k in PANELS[p][1] if k in x_true)), None)
                if nxt is None:
                    continue
                for k in PANELS[nxt][1]:
                    if k in x_true:
                        obs[k] = x_true[k]
        if n_i % 20 == 0:
            print(n_i, {p: np.round(c / max(counts[0], 1), 3).tolist() for p, c in curves.items()}, f"{time.time() - t0:.0f}s", flush=True)
    seq = {p: (c / counts[0]).tolist() for p, c in curves.items()}
    print("sequential", seq, flush=True)

    # ---------------------------------------------------------------- export
    model = dict(
        vars=VARS, log=[v for v in VARS if v in LOG], shift=SHIFT, mu=mu.tolist(), sd=sd.tolist(), free=FREE,
        panels={k: dict(label=l, tests=t) for k, (l, t) in PANELS.items()},
        mix={("m" if s else "f"): dict(pi=G[s].pi.tolist(), mu=G[s].mu.round(6).tolist(), S=G[s].S.round(6).tolist()) for s in (1, 0)},
        evaluation=dict(n=int(len(Z)), held_out=int(test.sum()), K=K, loglik={("m" if s else "f"): ll[s] for s in ll},
                        tests=table, sequential=dict(n=int(counts[0]), steps=steps, curves=seq),
                        source="NHANES 2007-2023 adults (US CDC), unweighted"),
    )
    for p in (ROOT / "web" / "data" / "nbt.json", ROOT / "android" / "app" / "src" / "main" / "assets" / "nbt.json"):
        p.write_text(json.dumps(model, separators=(",", ":")))
    rep = ["# Next best test: evaluation", "", f"NHANES 2007-2023, {len(Z)} adults, {test.sum()} held out. Mixture of {K} Gaussians per sex, fitted with EM on incomplete rows.", "",
           "## Predicting a value that was hidden (held-out adults)", "", "| Test | R² from rest of report | R² single Gaussian | R² age+sex only | 80% interval coverage | AUROC for out of range | n |", "|---|---|---|---|---|---|---|"]
    for r in table:
        f = lambda k: f"{r[k]:.2f}" if k in r else "–"  # noqa: E731
        rep.append(f"| {r['key']} | {f('mix_r2')} | {f('one_r2')} | {f('agesex_r2')} | {f('coverage80')} | {f('auroc')} | {r.get('n', '')} |")
    rep += ["", "## Sequential testing (share of final answers already right)", "", "| Panels ordered | " + " | ".join(str(i) for i in range(steps + 1)) + " |", "|---" * (steps + 2) + "|"]
    for p, c in seq.items():
        rep.append(f"| {p} | " + " | ".join(f"{x:.3f}" for x in c) + " |")
    (ROOT / "reports" / "nbt.md").write_text("\n".join(rep), encoding="utf-8")
    print("done", f"{time.time() - t0:.0f}s")


if __name__ == "__main__":
    main()

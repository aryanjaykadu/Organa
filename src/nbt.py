"""
Next best test: which lab panel would settle the most open questions about this person?

An open question is a yes/no Organa will answer once the full workup is in:
  * would each organ model flag this person (its probability >= its flag line)?
  * is each routine lab value outside (or at the edge of) its reference range?
Given what the report already holds, the mixture model (src/gmm.py) gives a distribution for every
value not yet measured, so each question has a probability q of "yes". Its uncertainty is
min(q, 1 - q): 0 when settled, 0.5 when a coin toss. The total over all questions is U.

The value of a panel T is how much it is expected to lower U:  VOI(T) = U(now) - E_{x_T}[U(now + T)].
It is estimated by simulation: draw what T could come back as, update the mixture on each draw
(closed form inside each Gaussian component), and recount. The web app (web/nbt.js) and the phone
(NextTest.kt) run exactly this, with the parameters this module exports.
"""

import json
import pathlib

import numpy as np

from .panel import VARS, LOG, SHIFT, PANELS, FREE

ROOT = pathlib.Path(__file__).resolve().parents[1]
LAB_VARS = [v for v in VARS if v not in FREE]


# ------------------------------------------------------------------ the questions
def load_models():
    M = {}
    for p in sorted((ROOT / "web" / "data" / "organs").glob("*.json")):
        m = json.loads(p.read_text())
        if p.stem in ("heart", "pancreas"):
            continue  # heart needs chest-pain type; pancreas needs a 2-hour OGTT (not in the panel model)
        M[p.stem] = m
    return M


def load_ranges():
    tests = json.loads((ROOT / "android" / "app" / "src" / "main" / "assets" / "tests.json").read_text(encoding="utf-8"))["tests"]
    return {t["key"]: t for t in tests if t["key"] in LAB_VARS}


def abnormal(t, v, male):
    """vectorised port of classify(): True where the level is borderline or outside (mid/high)."""
    v = np.asarray(v, float)
    if t.get("bands"):
        out = np.zeros(v.shape, bool)
        for lo, hi, lvl, _ in t["bands"]:
            hi = np.inf if hi is None else hi
            if lvl != "low":
                out |= (v >= lo) & (v < hi)
        return out
    r = t.get("r")
    if r is None:
        return None
    if isinstance(r, dict):
        r = r["m"] if male else r["f"]
    lo, hi = r[0], (np.inf if r[1] is None else r[1])
    return (v < lo) | (v > hi)


def _inputs(organ, G, P):
    """model inputs from panel values G (arrays) and profile P (scalars or None)."""
    if organ == "liver":
        return dict(age=G["age"], male=P["male"], tbil=G["tbil"], dbil=P.get("dbil"), alp=G["alp"], alt=G["alt"], ast=G["ast"], tp=G["tp"], alb=G["alb"])
    if organ == "kidney":
        return dict(age=G["age"], bp=G["dbp"], glu=G["fglu"], urea=G["urea"], creat=G["creat"], na=G["na"], k=G["k"], hb=G["hb"], htn=P.get("htn"), dm=P.get("dm"))
    if organ == "thyroid":
        return dict(age=G["age"], male=P["male"], tsh=G["tsh"], t3=G["t3"], tt4=G["t4"], on_thyroxine=P.get("thx"))
    sm = P.get("smoke")
    g = dict(male=P["male"], weight=P.get("weight"), height=P.get("height"), dm=P.get("dm"), fracture=P.get("fracture"), asthma=P.get("asthma"),
             noisejob=P.get("noise"), firearms=P.get("guns"), smoker=None if sm is None else float(sm == 2), exsmoker=None if sm is None else float(sm == 1))
    g.update({k: G[k] for k in G})
    return g


def model_p(m, organ, G, P):
    x = _inputs(organ, G, P)
    n = len(G["age"])
    z = np.full(n, m["intercept"], float)
    for i, f in enumerate(m["features"]):
        a = x.get(f["key"])
        a = np.full(n, f["median"], float) if a is None else np.broadcast_to(np.asarray(a, float), (n,)).copy()
        if f.get("kind") == "num" and f.get("lo") is not None:
            a = np.clip(a, f["lo"], f["hi"])
        if f.get("transform") == "log":
            a = np.log(np.maximum(a, 1e-3))
        z += m["coef"][i] * (a - m["mean"][i]) / m["scale"][i]
    return 1 / (1 + np.exp(-z))


ALIAS = {"bp": "dbp", "glu": "fglu", "tt4": "t4"}


def model_vars(m):
    """panel values a model reads."""
    return [ALIAS.get(f["key"], f["key"]) for f in m["features"] if ALIAS.get(f["key"], f["key"]) in VARS]


def applicable(m, age):
    fa = next((f for f in m["features"] if f["key"] == "age"), None)
    return not (fa and fa.get("lo") is not None and (age < fa["lo"] or age > fa["hi"]))


# ------------------------------------------------------------------ scale conversions
def to_model(key, v):
    return np.log(v + SHIFT.get(key, 0)) if key in LOG else v


def from_model(key, z):
    return np.maximum(0, np.exp(z) - SHIFT.get(key, 0)) if key in LOG else z


class NextTest:
    def __init__(self, gmms, mu, sd, models=None, ranges=None):
        self.g, self.mu, self.sd = gmms, np.asarray(mu), np.asarray(sd)
        self.M = models if models is not None else load_models()
        self.T = ranges if ranges is not None else load_ranges()

    def _z(self, obs):
        z = np.full(len(VARS), np.nan)
        for i, k in enumerate(VARS):
            if obs.get(k) is not None:
                z[i] = (to_model(k, obs[k]) - self.mu[i]) / self.sd[i]
        return z

    def _questions(self, Zfull, P, age, male):
        """Zfull: (n, D) standardised. Returns {question: bool array}."""
        G = {k: from_model(k, Zfull[:, i] * self.sd[i] + self.mu[i]) for i, k in enumerate(VARS)}
        out = {}
        for o, m in self.M.items():
            if applicable(m, age):
                out["model:" + o] = model_p(m, o, G, P) >= m.get("threshold", 0.5)
        for k, t in self.T.items():
            a = abnormal(t, G[k], male)
            if a is not None:
                out["lab:" + k] = a
        return out

    def run(self, obs, profile, n_out=40, n_in=48, seed=0):
        rng = np.random.default_rng(seed)
        male = profile["male"]
        g = self.g[int(male)]
        z = self._z(obs); o = ~np.isnan(z); m = ~o
        age = obs["age"]
        midx = np.where(m)[0]
        w, means, covs = g.condition(z, o)
        K = g.K

        def fill(samples, cols):
            Zf = np.repeat(z[None], len(samples), 0)
            Zf[:, cols] = samples
            return Zf

        # where things stand now
        base = g.sample(z, o, n_out * n_in, rng)
        Zb = fill(base, midx)
        Q0 = {k: v.mean() for k, v in self._questions(Zb, profile, age, male).items()}
        # estimates of what is not measured yet
        est = {}
        for j, i in enumerate(midx):
            k = VARS[i]
            vals = from_model(k, base[:, j] * self.sd[i] + self.mu[i])
            est[k] = dict(median=float(np.median(vals)), lo=float(np.quantile(vals, 0.1)), hi=float(np.quantile(vals, 0.9)),
                          p_abnormal=Q0.get("lab:" + k))
        open_q = {k: q for k, q in Q0.items() if not (k.startswith("lab:") and o[VARS.index(k[4:])])}
        U0 = sum(min(q, 1 - q) for q in open_q.values())

        res = []
        for pk, (label, keys) in PANELS.items():
            tpos = [j for j, i in enumerate(midx) if VARS[i] in keys]  # positions inside the missing block
            if not tpos:
                continue
            rpos = [j for j in range(len(midx)) if j not in tpos]
            # within each component: x_R | x_T is Gaussian, mean linear in x_T, fixed spread
            comp = []
            for k in range(K):
                C = covs[k]; mT, mR = means[k][tpos], means[k][rpos]
                CTT = C[np.ix_(tpos, tpos)]; CRT = C[np.ix_(rpos, tpos)]
                B = np.linalg.solve(CTT, CRT.T).T if rpos else np.zeros((0, len(tpos)))
                CRR = C[np.ix_(rpos, rpos)] - B @ CRT.T if rpos else np.zeros((0, 0))
                LR = np.linalg.cholesky(CRR + 1e-9 * np.eye(len(rpos))) if rpos else None
                LT = np.linalg.cholesky(CTT + 1e-9 * np.eye(len(tpos)))
                comp.append((mT, mR, CTT, B, LR, LT))
            # draws of what the panel could show
            ks = rng.choice(K, n_out, p=w)
            xT = np.array([comp[k][0] + comp[k][5] @ rng.standard_normal(len(tpos)) for k in ks])
            lw = np.zeros((n_out, K))
            for k in range(K):
                mT, _, CTT, *_ = comp[k]
                d = xT - mT
                L = comp[k][5]
                sol = np.linalg.solve(L, d.T)
                lw[:, k] = np.log(w[k] + 1e-300) - 0.5 * (sol ** 2).sum(0) - np.log(np.diag(L)).sum()
            pw = np.exp(lw - lw.max(1, keepdims=True)); pw /= pw.sum(1, keepdims=True)
            U = 0.0
            for s in range(n_out):
                kk = rng.choice(K, n_in, p=pw[s])
                xR = np.empty((n_in, len(rpos)))
                for k in np.unique(kk):
                    sel = kk == k
                    mT, mR, _, B, LR, _ = comp[k]
                    if rpos:
                        xR[sel] = mR + B @ (xT[s] - mT) + rng.standard_normal((sel.sum(), len(rpos))) @ LR.T
                samp = np.empty((n_in, len(midx)))
                samp[:, tpos] = xT[s]; samp[:, rpos] = xR
                Q = self._questions(fill(samp, midx), profile, age, male)
                U += sum(min(v.mean(), 1 - v.mean()) for k2, v in Q.items() if k2 in open_q)
            U /= n_out
            settled = U0 - U
            res.append(dict(panel=pk, label=label, value=float(settled), tests=[VARS[midx[j]] for j in tpos]))
        res.sort(key=lambda r: -r["value"])
        return dict(uncertainty=float(U0), open=open_q, ranked=res, estimates=est)

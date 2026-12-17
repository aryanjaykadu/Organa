"""
Gaussian mixture over lab values, fitted with EM directly on incomplete rows.

Nothing is imputed before fitting: each EM step uses, for every person, only the values they have
and the expected value (and spread) of the ones they don't (Ghahramani & Jordan 1994). Rows are
grouped by which values are present so each group costs one small Cholesky per component.

The same algebra runs in the browser and on the phone: given whatever a report contains, the
other values are again a Gaussian mixture, with closed-form means, spreads and weights.
"""

import numpy as np

LOG2PI = np.log(2 * np.pi)


def _patterns(M):
    keys, inv = np.unique(M, axis=0, return_inverse=True)
    return [(keys[i], np.where(inv == i)[0]) for i in range(len(keys))]


class MissingGMM:
    def __init__(self, K, reg=1e-3, iters=200, tol=1e-4, seed=0):
        self.K, self.reg, self.iters, self.tol, self.seed = K, reg, iters, tol, seed

    # ------------------------------------------------------------ fitting
    def fit(self, Z):
        """Z: (n, D) standardised values, NaN = not measured."""
        n, D = Z.shape
        M = ~np.isnan(Z)
        rng = np.random.default_rng(self.seed)
        mu0 = np.nanmean(Z, 0)
        self.pi = np.full(self.K, 1 / self.K)
        full = np.where(M, Z, mu0)
        self.mu = full[rng.choice(n, self.K, replace=False)] * 0.5
        self.S = np.array([np.eye(D) for _ in range(self.K)])
        pats = _patterns(M)
        prev = -np.inf
        for it in range(self.iters):
            R, ll = self._resp(Z, pats)
            Nk = R.sum(0) + 1e-9
            self.pi = Nk / n
            sx = np.zeros((self.K, D)); sxx = np.zeros((self.K, D, D))
            for o, idx in pats:
                m = ~o
                zo = Z[np.ix_(idx, o)]
                for k in range(self.K):
                    r = R[idx, k]
                    if r.sum() < 1e-8:
                        continue
                    X = np.empty((len(idx), D)); X[:, o] = zo
                    C = np.zeros((D, D))
                    if m.any():
                        Soo = self.S[k][np.ix_(o, o)]; Smo = self.S[k][np.ix_(m, o)]
                        A = np.linalg.solve(Soo, Smo.T).T if o.any() else np.zeros((m.sum(), 0))
                        X[:, m] = self.mu[k, m] + (zo - self.mu[k, o]) @ A.T
                        C[np.ix_(m, m)] = self.S[k][np.ix_(m, m)] - A @ Smo.T
                    sx[k] += r @ X
                    sxx[k] += (X * r[:, None]).T @ X + r.sum() * C
            self.mu = sx / Nk[:, None]
            for k in range(self.K):
                S = sxx[k] / Nk[k] - np.outer(self.mu[k], self.mu[k])
                self.S[k] = (S + S.T) / 2 + self.reg * np.eye(D)
            self.ll_ = ll / n
            if ll - prev < self.tol * abs(ll):
                break
            prev = ll
        self.iters_ = it + 1
        return self

    def _resp(self, Z, pats):
        n = len(Z)
        L = np.zeros((n, self.K))
        for o, idx in pats:
            zo = Z[np.ix_(idx, o)]
            for k in range(self.K):
                L[idx, k] = np.log(self.pi[k]) + _logpdf(zo, self.mu[k, o], self.S[k][np.ix_(o, o)])
        mx = L.max(1, keepdims=True)
        lse = mx[:, 0] + np.log(np.exp(L - mx).sum(1))
        return np.exp(L - lse[:, None]), lse.sum()

    def loglik(self, Z):
        """mean log-likelihood of the observed values only."""
        M = ~np.isnan(Z)
        _, ll = self._resp(Z, _patterns(M))
        return ll / len(Z)

    # ------------------------------------------------------------ conditioning
    def condition(self, z, o):
        """z: (D,) with values where o is True. Returns weights (K,), means (K, m), covs (K, m, m)
        for the unmeasured values, in index order of ~o."""
        m = ~o
        lw = np.zeros(self.K); means = []; covs = []
        for k in range(self.K):
            mu, S = self.mu[k], self.S[k]
            if o.any():
                Soo = S[np.ix_(o, o)]; Smo = S[np.ix_(m, o)]
                A = np.linalg.solve(Soo, Smo.T).T
                d = z[o] - mu[o]
                means.append(mu[m] + A @ d)
                covs.append(S[np.ix_(m, m)] - A @ Smo.T)
                lw[k] = np.log(self.pi[k]) + _logpdf(z[o][None], mu[o], Soo)[0]
            else:
                means.append(mu[m]); covs.append(S[np.ix_(m, m)]); lw[k] = np.log(self.pi[k])
        w = np.exp(lw - lw.max()); w /= w.sum()
        return w, np.array(means), np.array(covs)

    def sample(self, z, o, n, rng):
        """n joint draws of the unmeasured values given the measured ones."""
        w, means, covs = self.condition(z, o)
        ks = rng.choice(self.K, n, p=w)
        out = np.empty((n, (~o).sum()))
        for k in np.unique(ks):
            sel = ks == k
            Lc = np.linalg.cholesky(covs[k] + 1e-9 * np.eye(len(covs[k])))
            out[sel] = means[k] + rng.standard_normal((sel.sum(), len(covs[k]))) @ Lc.T
        return out


def _logpdf(X, mu, S):
    d = X - mu
    Lc = np.linalg.cholesky(S)
    sol = np.linalg.solve(Lc, d.T)
    return -0.5 * (np.sum(sol ** 2, 0) + len(mu) * LOG2PI) - np.log(np.diag(Lc)).sum()

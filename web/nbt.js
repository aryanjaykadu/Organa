// Next best test, in the browser. Port of src/nbt.py (see there for the method).
// A Gaussian mixture over ~40 routine lab values (NHANES 2007-2023, per sex) gives, for whatever
// the report holds, a distribution for every value not yet measured. Each open question (would a
// model flag you? is this result out of range?) gets a probability; each panel is scored by how
// much it is expected to settle them.
import { classify } from './labs.js';

let NB = null;
export async function loadNextTest() {
  if (NB) return NB;
  NB = await fetch('data/nbt.json').then(r => r.json());
  NB.idx = Object.fromEntries(NB.vars.map((k, i) => [k, i]));
  NB.logs = new Set(NB.log);
  return NB;
}
export const nextTestEvidence = () => NB?.evaluation;

// ------------------------------------------------------------ small linear algebra
function chol(A) { // lower-triangular L with A = L L^T (jitter if needed)
  const n = A.length, L = A.map(() => new Float64Array(n));
  for (let i = 0; i < n; i++) for (let j = 0; j <= i; j++) {
    let s = A[i][j]; for (let k = 0; k < j; k++) s -= L[i][k] * L[j][k];
    L[i][j] = i === j ? Math.sqrt(Math.max(s, 1e-10)) : s / L[j][j];
  }
  return L;
}
function fwd(L, b) { const n = b.length, y = new Float64Array(n); for (let i = 0; i < n; i++) { let s = b[i]; for (let k = 0; k < i; k++) s -= L[i][k] * y[k]; y[i] = s / L[i][i]; } return y; }
function bwd(L, y) { const n = y.length, x = new Float64Array(n); for (let i = n - 1; i >= 0; i--) { let s = y[i]; for (let k = i + 1; k < n; k++) s -= L[k][i] * x[k]; x[i] = s / L[i][i]; } return x; }
const solve = (L, b) => bwd(L, fwd(L, b));
const sub = (S, r, c) => r.map(i => c.map(j => S[i][j]));
const logdet = L => L.reduce((s, row, i) => s + Math.log(row[i]), 0);

// seeded RNG so the ranking doesn't flicker between renders
function rng(seed) {
  let a = seed >>> 0;
  const u = () => { a = (a + 0x6D2B79F5) >>> 0; let t = a; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
  let spare = null;
  const n = () => { if (spare != null) { const s = spare; spare = null; return s; } let x, y, r; do { x = 2 * u() - 1; y = 2 * u() - 1; r = x * x + y * y; } while (!r || r >= 1); const f = Math.sqrt(-2 * Math.log(r) / r); spare = y * f; return x * f; };
  const pick = w => { let x = u(), i = 0; for (; i < w.length - 1; i++) { x -= w[i]; if (x < 0) break; } return i; };
  return { u, n, pick };
}

const toModel = (k, v) => NB.logs.has(k) ? Math.log(v + (NB.shift[k] || 0)) : v;
const fromModel = (k, z) => NB.logs.has(k) ? Math.max(0, Math.exp(z) - (NB.shift[k] || 0)) : z;

// ------------------------------------------------------------ conditioning
function condition(mix, z, o) {
  const m = z.map((_, i) => i).filter(i => !o.includes(i));
  const lw = [], means = [], covs = [];
  mix.pi.forEach((pi, k) => {
    const mu = mix.mu[k], S = mix.S[k];
    if (o.length) {
      const L = chol(sub(S, o, o)), d = o.map(i => z[i] - mu[i]);
      const a = solve(L, d), Smo = sub(S, m, o);
      means.push(m.map((i, r) => mu[i] + Smo[r].reduce((s, x, c) => s + x * a[c], 0)));
      const X = Smo.map(row => solve(L, row)); // S_oo^-1 S_om, row per missing var
      covs.push(m.map((i, r) => m.map((j, c) => S[i][j] - Smo[r].reduce((s, x, q) => s + x * X[c][q], 0))));
      const y = fwd(L, d);
      lw.push(Math.log(pi) - 0.5 * y.reduce((s, x) => s + x * x, 0) - logdet(L));
    } else { means.push(m.map(i => mu[i])); covs.push(sub(S, m, m)); lw.push(Math.log(pi)); }
  });
  const mx = Math.max(...lw), w = lw.map(x => Math.exp(x - mx)), sw = w.reduce((a, b) => a + b, 0);
  return { m, w: w.map(x => x / sw), means, covs };
}

// ------------------------------------------------------------ the questions
const ALIAS = { bp: 'dbp', glu: 'fglu', tt4: 't4' };
function inputs(organ, G, P) {
  if (organ === 'liver') return { age: G.age, male: P.male, tbil: G.tbil, dbil: P.dbil, alp: G.alp, alt: G.alt, ast: G.ast, tp: G.tp, alb: G.alb };
  if (organ === 'kidney') return { age: G.age, bp: G.dbp, glu: G.fglu, urea: G.urea, creat: G.creat, na: G.na, k: G.k, hb: G.hb, htn: P.htn, dm: P.dm };
  if (organ === 'thyroid') return { age: G.age, male: P.male, tsh: G.tsh, t3: G.t3, tt4: G.t4, on_thyroxine: P.thx };
  const sm = P.smoke;
  return { ...G, male: P.male, weight: P.weight, height: P.height, dm: P.dm, fracture: P.fracture, asthma: P.asthma, noisejob: P.noise, firearms: P.guns,
    smoker: sm == null ? null : +(sm === 2), exsmoker: sm == null ? null : +(sm === 1) };
}
function modelFlag(m, organ, G, P) {
  const x = inputs(organ, G, P);
  let z = m.intercept;
  m.features.forEach((f, i) => {
    let a = x[f.key]; if (a == null) a = f.median;
    if (f.kind === 'num' && f.lo != null) a = Math.min(f.hi, Math.max(f.lo, a));
    if (f.transform === 'log') a = Math.log(Math.max(a, 1e-3));
    z += m.coef[i] * (a - m.mean[i]) / m.scale[i];
  });
  return 1 / (1 + Math.exp(-z)) >= (m.threshold ?? 0.5);
}
const off = (t, v, male, age) => { if (!Number.isFinite(v)) { (off.bad ||= new Set()).add(t.key); return null; } const c = classify(t, Math.max(0, v), { male, age }); return c && c.level !== 'na' ? c.level !== 'low' : null; };

// ------------------------------------------------------------ main
// obs: {key: value in report units}; P: profile {male, dm, smoke, ...}; M: organ models; TESTS from labs.js
export function nextTest(obs, P, M, TESTS, { nOut = 40, nIn = 64, seed = 7 } = {}) {
  if (!NB || P.male == null || obs.age == null) return null;
  const mix = NB.mix[P.male ? 'm' : 'f'], V = NB.vars;
  const z = V.map((k, i) => obs[k] == null ? NaN : (toModel(k, obs[k]) - NB.mu[i]) / NB.sd[i]);
  const o = V.map((_, i) => i).filter(i => !Number.isNaN(z[i]));
  const { m, w, means, covs } = condition(mix, z, o);
  const R = rng(seed), K = w.length;
  const models = Object.entries(M).filter(([o2, mm]) => o2 !== 'heart' && o2 !== 'pancreas' && mm.features && (() => {
    const fa = mm.features.find(f => f.key === 'age'); return !(fa && fa.lo != null && (obs.age < fa.lo || obs.age > fa.hi)); })());
  const labT = TESTS.filter(t => V.includes(t.key) && !NB.free.includes(t.key));
  const age = obs.age, male = P.male;
  // answers for one complete draw (z-scale values for the missing block)
  const G0 = Object.fromEntries(V.map((k, i) => [k, obs[k]]));
  const answers = draw => {
    const G = { ...G0 }; m.forEach((i, j) => { G[V[i]] = fromModel(V[i], draw[j] * NB.sd[i] + NB.mu[i]); });
    const a = {};
    for (const [org, mm] of models) a['model:' + org] = modelFlag(mm, org, G, P);
    for (const t of labT) if (obs[t.key] == null) { const x = off(t, G[t.key], male, age); if (x != null) a['lab:' + t.key] = x; }
    return a;
  };
  const sampleComp = (k, n, means_, Lc) => { const e = Array.from({ length: means_.length }, () => R.n()); return means_.map((mu, r) => mu + Lc[r].reduce((s, x, c) => s + x * e[c], 0)); };
  // now
  const Lk = covs.map(C => chol(C.map((row, i) => row.map((x, j) => x + (i === j ? 1e-9 : 0)))));
  const N0 = nOut * nIn, base = [];
  for (let s = 0; s < N0; s++) { const k = R.pick(w); base.push(sampleComp(k, 1, means[k], Lk[k])); }
  const tally = {};
  for (const d of base) for (const [q, y] of Object.entries(answers(d))) (tally[q] ||= [0, 0])[0] += y, tally[q][1]++;
  const Q0 = Object.fromEntries(Object.entries(tally).map(([q, [y, n]]) => [q, y / n]));
  const unc = q => Math.min(q, 1 - q);
  const U0 = Object.values(Q0).reduce((s, q) => s + unc(q), 0);
  const estimates = {};
  m.forEach((i, j) => {
    const k = V[i]; if (NB.free.includes(k)) return;
    const vals = base.map(d => fromModel(k, d[j] * NB.sd[i] + NB.mu[i])).sort((a, b) => a - b);
    const qq = p => vals[Math.min(vals.length - 1, Math.floor(p * vals.length))];
    estimates[k] = { median: qq(0.5), lo: qq(0.1), hi: qq(0.9), pOff: Q0['lab:' + k] };
  });
  // each panel
  const ranked = [];
  for (const [pk, p] of Object.entries(NB.panels)) {
    const tpos = m.map((i, j) => p.tests.includes(V[i]) ? j : -1).filter(j => j >= 0);
    if (!tpos.length) continue;
    const rpos = m.map((_, j) => j).filter(j => !tpos.includes(j));
    const comp = covs.map((C, k) => {
      const mT = tpos.map(j => means[k][j]), mR = rpos.map(j => means[k][j]);
      const LT = chol(sub(C, tpos, tpos)), CRT = sub(C, rpos, tpos);
      const B = CRT.map(row => solve(LT, row)); // (C_TT^-1 C_TR)^T
      const CRR = rpos.map((a, r) => rpos.map((b, c) => C[a][b] - CRT[r].reduce((s, x, q) => s + x * B[c][q], 0) + (r === c ? 1e-9 : 0)));
      return { mT, mR, LT, B, LR: rpos.length ? chol(CRR) : [] };
    });
    const perQ = {}; let U = 0;
    for (let s = 0; s < nOut; s++) {
      const k0 = R.pick(w), xT = sampleComp(k0, 1, comp[k0].mT, comp[k0].LT);
      const lw = comp.map((c, k) => { const y = fwd(c.LT, xT.map((x, i) => x - c.mT[i])); return Math.log(w[k] + 1e-300) - 0.5 * y.reduce((a, b) => a + b * b, 0) - logdet(c.LT); });
      const mx = Math.max(...lw), pw = lw.map(x => Math.exp(x - mx)), sp = pw.reduce((a, b) => a + b, 0);
      const tl = {};
      for (let t = 0; t < nIn; t++) {
        const k = R.pick(pw.map(x => x / sp)), c = comp[k];
        const dT = xT.map((x, i) => x - c.mT[i]);
        const meanR = c.mR.map((mu, r) => mu + c.B[r].reduce((a, b, q) => a + b * dT[q], 0));
        const xR = rpos.length ? sampleComp(k, 1, meanR, c.LR) : [];
        const d = new Array(m.length); tpos.forEach((j, i) => { d[j] = xT[i]; }); rpos.forEach((j, i) => { d[j] = xR[i]; });
        for (const [q, y] of Object.entries(answers(d))) (tl[q] ||= [0, 0])[0] += y, tl[q][1]++;
      }
      for (const q of Object.keys(Q0)) { const v = tl[q] ? unc(tl[q][0] / tl[q][1]) : 0; U += v; perQ[q] = (perQ[q] || 0) + v; }
    }
    U /= nOut;
    const gains = Object.keys(Q0).map(q => [q, unc(Q0[q]) - perQ[q] / nOut]).filter(([, g]) => g > 0.05).sort((a, b) => b[1] - a[1]);
    ranked.push({ panel: pk, label: p.label, value: U0 - U, tests: tpos.map(j => V[m[j]]), partial: tpos.length < p.tests.length, settles: gains.slice(0, 4).map(([q]) => q) });
  }
  ranked.sort((a, b) => b.value - a.value);
  return { open: Q0, uncertainty: U0, ranked, estimates };
}

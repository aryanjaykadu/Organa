// Organa app: one lab report -> (a) five validated organ models, (b) a rule-based reference-range
// layer for ~45 routine tests, (c) published clinical scores, all mapped onto a 1,600-part 3D body.
import { initBody, LEVEL_COLORS, SYSTEMS } from './body.js';
import { liquidGlass } from './liquid-glass.js';
import { REGIONS, TESTS, TEST, LAB_GROUPS, classify, eGFR, gfrStage, fib4, fib4Band, pce, pceBand, phenoAge, PHENO_INPUTS } from './labs.js';
import { parseReport, pdfText } from './report-import.js';
import { loadReader } from './reader.js';
import { triage, renderCare, nextStepHTML, initCare, careShown, findNearby } from './care.js';
import { initVoice } from './voice.js';

const $ = (s, r = document) => r.querySelector(s), $$ = (s, r = document) => [...r.querySelectorAll(s)];
const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const sigm = z => 1 / (1 + Math.exp(-z));
const pct = p => p > 0.995 ? '>99%' : p < 0.005 ? '<1%' : (p * 100).toFixed(p < 0.1 ? 1 : 0) + '%';
const q = (a, f) => { const s = [...a].sort((x, y) => x - y), i = (s.length - 1) * f, l = Math.floor(i); return s[l] + (s[Math.ceil(i)] - s[l]) * (i - l); };
const RANK = { na: 0, low: 1, mid: 2, high: 3 };
const worst = (a, b) => (RANK[b] || 0) > (RANK[a] || 0) ? b : a;
const fmtN = v => Math.abs(v) >= 100 ? Math.round(v).toString() : Math.abs(v) >= 10 ? (+v.toFixed(1)).toString() : (+v.toFixed(2)).toString();

const ORGANS = ['heart', 'liver', 'fattyliver', 'fibrosis', 'kidney', 'pancreas', 'thyroid', 'bones', 'lungs', 'gallbladder', 'hearing', 'gums'];
const NAMES = { heart: 'Heart (coronary disease)', liver: 'Liver disease', fattyliver: 'Fatty liver', fibrosis: 'Liver scarring', kidney: 'Kidneys', pancreas: 'Pancreas (diabetes)', thyroid: 'Thyroid', bones: 'Bones (osteoporosis)', lungs: 'Lungs (airflow)', gallbladder: 'Gallbladder (gallstones)', hearing: 'Hearing', gums: 'Gums (periodontitis)' };
const SHORT = { heart: 'Heart', liver: 'Liver', fattyliver: 'Fatty liver', fibrosis: 'Liver scarring', kidney: 'Kidneys', pancreas: 'Pancreas', thyroid: 'Thyroid', bones: 'Bones', lungs: 'Lungs', gallbladder: 'Gallbladder', hearing: 'Hearing', gums: 'Gums' };
const MODEL_REGION = { heart: 'heart', liver: 'liver', fattyliver: 'liver', fibrosis: 'liver', kidney: 'kidneys', pancreas: 'pancreas', thyroid: 'thyroid', bones: 'bones', lungs: 'airways', gallbladder: 'biliary', hearing: 'ears', gums: 'mouth' };
const REGION_MODELS = {}; for (const [o, r] of Object.entries(MODEL_REGION)) (REGION_MODELS[r] ||= []).push(o);
// label anchors for whole-body regions (a centroid of all vessels/bones is not meaningful)
const LABEL_AT = { blood: [0.13, 1.27, 0.12], vessels: [-0.14, 1.02, 0.1], bones: [0.2, 0.62, 0.05], muscles: [-0.2, 0.58, 0.05], nerves: [0.12, 1.5, 0.06], brain: [0, 1.62, 0.04] };

/* ------------------------------------------------------------ inputs */
const N = (key, label, unit, o = {}) => ({ key, label, unit, type: 'num', ...o });
const SEL = (key, label, opts, o = {}) => ({ key, label, type: 'sel', opts, ...o });
const YN = [['', '—'], ['0', 'No'], ['1', 'Yes']];
const testField = t => N(t.key, t.label, t.units ? '' : t.unit, { units: t.units, hint: hintOf(t), test: true, maleOnly: t.male });
function hintOf(t) {
  if (t.bands) { const ok = t.bands.find(b => b[2] === 'low'); return `Normal ${ok[0] === 0 ? 'under ' + ok[1] : ok[1] === Infinity ? ok[0] + '+' : ok[0] + '–' + ok[1]} ${t.unit}`; }
  if (t.ageBands) return 'Normal under 125 pg/mL (under 450 if 75+)';
  if (!t.r) return '';
  const f = ([a, b]) => b === Infinity ? `${a}+` : `${a}–${b}`;
  const r = Array.isArray(t.r) ? f(t.r) : [t.r.m && 'men ' + f(t.r.m), t.r.f && 'women ' + f(t.r.f)].filter(Boolean).join(', ');
  return `Normal ${r} ${t.unit}`;
}
const GROUPS = [
  { id: 'basics', title: 'About you', tag: 'used by all', open: true, fields: [
    N('age', 'Age', 'years', { min: 1, max: 110 }), SEL('sex', 'Sex', [['', '—'], ['1', 'Male'], ['0', 'Female']]),
    N('sbp', 'Systolic BP', 'mmHg', { min: 70, max: 250 }), N('dbp', 'Diastolic BP', 'mmHg', { min: 30, max: 150 }),
    N('weight', 'Weight', 'kg', { min: 20, max: 250 }), N('height', 'Height', 'cm', { min: 100, max: 230 }),
    N('bmi', 'BMI', 'kg/m²', { min: 12, max: 70, hint: 'Filled from weight and height if left blank' }), N('waist', 'Waist', 'cm', { min: 40, max: 200 }),
    N('preg', 'Pregnancies', 'count', { min: 0, max: 20, femaleOnly: true }),
    SEL('smoke', 'Smoking', [['', '—'], ['0', 'Never'], ['1', 'Former'], ['2', 'Current']]),
    SEL('htn', 'Diagnosed high BP', YN), SEL('bpmed', 'Taking BP medicine', YN), SEL('dm', 'Diagnosed diabetes', YN),
    SEL('asthma', 'Ever told you have asthma', YN), SEL('fracture', 'Past hip, wrist or spine fracture', YN),
    SEL('noise', 'Loud noise at work (ever)', YN), SEL('guns', 'Ever used firearms', YN),
    SEL('black', 'Heart-risk equation set', [['0', 'General (incl. South Asian)'], ['1', 'African American']], { hint: 'Only used by the 10-year heart attack/stroke equation (PCE), which was built for these two groups' }),
  ] },
  { id: 'symptoms', title: 'Heart symptoms & ECG', tag: 'heart model', fields: [
    SEL('cp', 'Chest pain', [['', '—'], ['0', 'None'], ['1', 'Typical angina'], ['2', 'Atypical'], ['3', 'Non-anginal']]),
    SEL('stt', 'ECG: ST-T change', YN), SEL('lvh', 'ECG: LV hypertrophy', YN),
  ] },
  ...LAB_GROUPS.map(([g, title]) => ({ id: g, title, tag: `${TESTS.filter(t => t.g === g).length} tests`, fields: [
    ...TESTS.filter(t => t.g === g).map(testField), ...(g === 'thyroid' ? [SEL('thx', 'Taking thyroxine', YN)] : []),
  ] })),
];
const FIELDS = Object.fromEntries(GROUPS.flatMap(g => g.fields).map(f => [f.key, f]));
let S = {}; const U = {};
const val = k => (S[k] === undefined || S[k] === '' || S[k] === null) ? null : Number(S[k]);
const bmiV = () => val('bmi') ?? (val('weight') && val('height') ? val('weight') / (val('height') / 100) ** 2 : null);
const cv = k => { const v = val(k), f = FIELDS[k]; return v == null ? null : f?.units ? v * f.units[U[k] || 0][1] : v; }; // canonical unit

function buildInputs() {
  $('#groups').innerHTML = GROUPS.map(g => `<details class="panel group" ${g.open ? 'open' : ''} data-g="${g.id}"><summary>${esc(g.title)} <span class="tag" data-count="${g.id}">${esc(g.tag)}</span></summary>
    ${g.fields.map(f => {
      const id = 'f-' + f.key;
      if (f.type === 'sel') return `<div class="fld" data-k="${f.key}"><label for="${id}">${esc(f.label)}</label><select id="${id}">${f.opts.map(([v, t]) => `<option value="${v}">${esc(t)}</option>`).join('')}</select></div>`;
      const unit = f.units ? `<select aria-label="${esc(f.label)} unit" data-unit="${f.key}">${f.units.map(([u], i) => `<option value="${i}">${esc(u)}</option>`).join('')}</select>` : '';
      return `<div class="fld ${f.units ? 'has-unit' : ''}" data-k="${f.key}" ${f.femaleOnly ? 'data-female' : ''} ${f.maleOnly ? 'data-male' : ''}><label for="${id}">${esc(f.label)}${f.unit ? ` <span class="muted">${esc(f.unit)}</span>` : ''}</label><input id="${id}" type="number" step="any" inputmode="decimal" placeholder="—">${unit}${f.hint ? `<span class="hint">${esc(f.hint)}</span>` : ''}</div>`;
    }).join('')}</details>`).join('');
  $$('.fld').forEach(el => {
    const k = el.dataset.k, f = FIELDS[k], inp = $('input, select:not([data-unit])', el);
    inp.addEventListener('input', () => {
      if (f.type === 'num') {
        const raw = inp.value.trim(), v = Number(raw);
        const bad = raw !== '' && (Number.isNaN(v) || v < (f.min ?? 0) || (f.max != null && v > f.max));
        el.classList.toggle('bad', bad); inp.title = bad ? (f.max != null ? `Expected ${f.min}–${f.max}` : 'Expected a positive number') : '';
        S[k] = raw === '' || bad ? null : v;
      } else S[k] = inp.value;
      $$('.demo').forEach(d => d.setAttribute('aria-pressed', 'false'));
      queue();
    });
    const us = $('select[data-unit]', el); if (us) us.addEventListener('change', () => { U[k] = +us.value; queue(); });
  });
}
function syncInputs() {
  $$('.fld').forEach(el => {
    const k = el.dataset.k, inp = $('input, select:not([data-unit])', el); inp.value = S[k] ?? ''; el.classList.remove('bad');
    const us = $('select[data-unit]', el); if (us) us.value = String(U[k] || 0);
  });
  // open the groups that now hold values
  $$('details.group').forEach(d => { if ($$('.fld', d).some(el => S[el.dataset.k] != null && S[el.dataset.k] !== '')) d.open = true; });
}

/* ------------------------------------------------------------ demo profiles (illustrative values, not real patients) */
const DEMOS = [
  ['Healthy adult', { noise: '0', guns: '0', age: 32, sex: '1', weight: 70, height: 176, waist: 82, smoke: '0', sbp: 118, dbp: 76, htn: '0', bpmed: '0', dm: '0', asthma: '0', fracture: '0', black: '0', cp: '0', stt: '0', lvh: '0', hb: 14.8, wbc: 6.4, plt: 250, lymph: 32, eos: 2, rdw: 12.8, mcv: 88, fglu: 88, hba1c: 5.2, glu2h: 108, tchol: 172, ldl: 98, hdl: 52, tg: 110, tbil: 0.7, dbil: 0.2, alt: 22, ast: 24, alp: 85, ggt: 22, tp: 7.2, alb: 4.5, creat: 0.9, urea: 24, uacr: 8, na: 140, k: 4.2, ca: 9.5, vitd: 34, b12: 420, ferritin: 120, crp: 0.8, tsh: 1.8, t3: 120, t4: 8, thx: '0' }],
  ['Diabetes + kidney strain', { age: 58, sex: '0', preg: 3, weight: 78, height: 158, waist: 102, smoke: '0', sbp: 152, dbp: 94, htn: '1', bpmed: '1', dm: '1', asthma: '0', fracture: '0', black: '0', cp: '2', stt: '1', lvh: '0', hb: 10.2, wbc: 8.1, plt: 260, lymph: 24, rdw: 15.2, mcv: 86, fglu: 168, hba1c: 8.1, glu2h: 196, tchol: 228, ldl: 148, hdl: 38, tg: 240, tbil: 0.8, dbil: 0.2, alt: 30, ast: 28, alp: 110, ggt: 48, tp: 7.0, alb: 3.9, creat: 2.4, urea: 78, uacr: 420, na: 136, k: 5.1, ca: 8.9, phos: 4.9, pth: 110, vitd: 17, b12: 260, crp: 6.5, tsh: 2.5, t3: 110, t4: 7.5, thx: '0' }],
  ['Liver + thyroid pattern', { age: 45, sex: '1', weight: 88, height: 172, waist: 104, smoke: '1', sbp: 130, dbp: 84, htn: '0', bpmed: '0', dm: '0', asthma: '0', fracture: '0', black: '0', cp: '0', stt: '0', lvh: '0', hb: 13, wbc: 6.8, plt: 120, lymph: 27, rdw: 14.6, mcv: 103, fglu: 102, hba1c: 5.9, glu2h: 138, tchol: 205, hdl: 40, tg: 210, tbil: 3.1, dbil: 1.6, alt: 140, ast: 120, alp: 260, ggt: 240, tp: 6.2, alb: 3.0, creat: 1.0, urea: 30, na: 139, k: 4.0, ferritin: 610, crp: 4.1, tsh: 14, ft4: 0.6, t3: 70, t4: 4.2, thx: '0' }],
  ['Men’s health check', { noise: '1', guns: '0', age: 56, sex: '1', weight: 92, height: 175, waist: 106, smoke: '2', sbp: 134, dbp: 86, htn: '0', bpmed: '0', dm: '0', asthma: '0', fracture: '0', black: '0', cp: '0', stt: '0', lvh: '0', hb: 13.6, wbc: 9.2, plt: 210, lymph: 22, eos: 5, rdw: 13.9, mcv: 92, fglu: 104, hba1c: 5.9, tchol: 214, ldl: 136, hdl: 41, tg: 180, alt: 38, ast: 30, alp: 90, ggt: 55, alb: 4.2, creat: 1.1, crp: 3.2, testo: 212, lh: 11.2, fsh: 16.8, prl: 9, psa: 6.4, vitd: 22, ck: 180 }],
  ['Older woman, bones + lungs', { age: 68, sex: '0', preg: 2, weight: 51, height: 154, waist: 80, smoke: '1', sbp: 138, dbp: 80, htn: '1', bpmed: '1', dm: '0', asthma: '1', fracture: '1', black: '0', hb: 12.1, wbc: 7.4, plt: 230, lymph: 28, eos: 7, rdw: 13.6, mcv: 91, fglu: 96, hba1c: 5.6, tchol: 226, ldl: 132, hdl: 58, tg: 130, alt: 18, ast: 22, alp: 118, ggt: 20, alb: 4.0, creat: 0.8, ca: 9.1, phos: 3.6, vitd: 14, pth: 78, crp: 2.1, tsh: 2.6 }],
  ['Chest pain workup', { noise: '1', guns: '1', age: 63, sex: '1', weight: 84, height: 174, waist: 98, smoke: '2', sbp: 146, dbp: 88, htn: '1', bpmed: '1', dm: '0', asthma: '0', fracture: '0', black: '0', cp: '1', stt: '1', lvh: '0', hb: 13.8, wbc: 8.8, plt: 240, lymph: 25, rdw: 13.4, mcv: 90, fglu: 130, hba1c: 6.2, tchol: 246, ldl: 168, hdl: 36, tg: 190, tbil: 0.9, dbil: 0.3, alt: 35, ast: 30, alp: 95, tp: 7.1, alb: 4.1, creat: 1.1, urea: 34, na: 141, k: 4.3, crp: 5.5, bnp: 310, ck: 150, tsh: 2.1, t3: 115, t4: 7.8, thx: '0' }],
  ['Critical values (emergency)', { age: 61, sex: '1', weight: 72, height: 168, smoke: '0', sbp: 168, dbp: 96, htn: '1', bpmed: '1', dm: '1', asthma: '0', fracture: '0', black: '0', cp: '0', hb: 9.4, wbc: 11.2, plt: 210, fglu: 486, hba1c: 11.2, tchol: 210, hdl: 38, creat: 3.4, urea: 112, na: 129, k: 6.8, ca: 8.6, alt: 40, ast: 36, alb: 3.4, tsh: 2.2 }],
];

/* ------------------------------------------------------------ validated models */
let M = {};
function raw(organ) { // organ-specific inputs in model units + what is required
  const male = val('sex');
  switch (organ) {
    case 'liver': return { x: { age: val('age'), male, tbil: cv('tbil'), dbil: cv('dbil'), alp: cv('alp'), alt: cv('alt'), ast: cv('ast'), tp: cv('tp'), alb: cv('alb') }, need: ['alt', 'ast', 'tbil', 'alb'] };
    case 'kidney': return { x: { age: val('age'), bp: val('dbp'), glu: cv('fglu'), urea: cv('urea'), creat: cv('creat'), na: cv('na'), k: cv('k'), hb: cv('hb'), htn: val('htn'), dm: val('dm') }, need: ['creat', 'urea'] };
    case 'pancreas': return { x: { glu2h: cv('glu2h'), bmi: bmiV(), age: val('age'), dbp: val('dbp'), preg: male === 1 ? 0 : val('preg') }, need: ['glu2h', 'bmi'] };
    case 'thyroid': return { x: { age: val('age'), male, tsh: cv('tsh'), t3: cv('t3'), tt4: cv('t4'), on_thyroxine: val('thx') }, need: ['tsh', 'tt4'] };
  }
  // NHANES models: generic feature getters
  const sm = val('smoke');
  const G = { age: val('age'), male, bmi: bmiV(), waist: val('waist'), weight: val('weight'), height: val('height'), dm: val('dm'), fracture: val('fracture'), asthma: val('asthma'), noisejob: val('noise'), firearms: val('guns'),
    smoker: sm == null ? null : +(sm === 2), exsmoker: sm == null ? null : +(sm === 1),
    ...Object.fromEntries(['alt', 'ast', 'ggt', 'tg', 'hdl', 'ldl', 'tchol', 'fglu', 'crp', 'hba1c', 'plt', 'alb', 'alp', 'ca', 'phos', 'creat', 'vitd', 'eos', 'wbc', 'hb'].map(k => [k, cv(k)])) };
  const NEED = { fattyliver: ['age', 'bmi', 'alt', 'tg'], fibrosis: ['age', 'ast', 'alt', 'plt'], bones: ['age', 'weight'], lungs: ['age', 'smoker'],
    gallbladder: ['age', 'bmi', 'alt', 'tchol'], hearing: ['age', 'smoker'], gums: ['age', 'smoker'] };
  return { x: Object.fromEntries(M[organ].features.map(f => [f.key, G[f.key]])), need: NEED[organ] };
}
const NEED_LABEL = { tchol: 'total cholesterol', plt: 'platelets', tg: 'triglycerides', weight: 'weight', smoker: 'smoking status', alt: 'ALT', ast: 'AST', tbil: 'bilirubin', alb: 'albumin', creat: 'creatinine', urea: 'urea', glu2h: '2-hour glucose', bmi: 'BMI', tsh: 'TSH', tt4: 'T4', cp: 'chest pain type', age: 'age' };
function scoreLinear(m, organ) {
  const { x, need } = raw(organ);
  const missing = need.filter(k => x[k] == null);
  if (missing.length) return { missing };
  const fa = m.features.find(f => f.key === 'age');
  if (fa && fa.lo != null && (x.age < fa.lo || x.age > fa.hi)) return { missing: [`age ${fa.lo}–${fa.hi} (the ages it was trained on)`] };
  const v = [], imputed = [], unusual = [];
  m.features.forEach(f => {
    let a = x[f.key];
    if (a == null) { a = f.median; imputed.push(f.label); }
    else if (f.kind === 'num' && (a < f.p01 || a > f.p99)) unusual.push(f.label);
    if (f.kind === 'num' && f.lo != null) a = Math.min(f.hi, Math.max(f.lo, a));
    v.push(f.transform === 'log' ? Math.log(Math.max(a, 1e-3)) : a);
  });
  const z = v.reduce((s, a, i) => s + m.coef[i] * (a - m.mean[i]) / m.scale[i], m.intercept);
  const boot = m.boot.map(r => sigm(v.reduce((s, a, i) => s + r[i + 1] * (a - m.mean[i]) / m.scale[i], r[0])));
  const contrib = m.features.map((f, i) => ({ label: f.label, unit: f.unit, raw: x[f.key], c: m.coef[i] * (v[i] - m.mean[i]) / m.scale[i] }));
  return { p: sigm(z), lo: q(boot, 0.05), hi: q(boot, 0.95), thr: m.threshold, contrib, imputed, unusual, conf: conformal(m, sigm(z)) };
}
function scoreHeart(m) {
  const age = val('age'), male = val('sex'), cp = val('cp'), sbp = val('sbp'), fg = cv('fglu');
  const missing = []; if (age == null) missing.push('age'); if (cp == null) missing.push('cp');
  if (missing.length) return { missing };
  const imputed = []; if (male == null) imputed.push('Sex'); if (val('stt') == null) imputed.push('ECG ST-T'); if (sbp == null) imputed.push('Systolic BP'); if (fg == null) imputed.push('Fasting glucose');
  const v = [age, male ?? 1, +(cp === 1), +(cp === 2), +(cp === 3), sbp ?? m.medians.sbp, +(sbp == null), fg == null ? 0 : +(fg > 120), +(fg == null), val('stt') ?? 0, val('lvh') ?? 0];
  const z = v.reduce((s, a, i) => s + m.coef[i] * (a - m.mean[i]) / m.scale[i], m.intercept);
  const boot = m.boot.map(r => sigm(v.reduce((s, a, i) => s + r[i + 1] * (a - m.mean[i]) / m.scale[i], r[0])));
  const labels = ['Age', 'Male sex', 'Typical angina', 'Atypical chest pain', 'Non-anginal pain', 'Systolic BP', 'BP not recorded', 'Fasting glucose > 120', 'Glucose not recorded', 'ECG ST-T change', 'ECG LVH'];
  const contrib = labels.map((l, i) => ({ label: l, raw: v[i], c: m.coef[i] * (v[i] - m.mean[i]) / m.scale[i] }));
  return { p: sigm(z), lo: q(boot, 0.05), hi: q(boot, 0.95), thr: m.rule_out_threshold, contrib, imputed, unusual: [] };
}
// Split-conformal answer (evaluate.py): each "yes"/"no" is wrong at most 10% of the time, checked
// separately for people with and without the condition; "unsure" when the data can't separate them.
function conformal(m, p) {
  const q = m.conformal?.q; if (!q) return null;
  const yes = 1 - p <= q[1], no = p <= q[0];
  return yes && !no ? 'yes' : no && !yes ? 'no' : 'unsure';
}
const CONF_TEXT = { yes: 'Likely: worth a follow-up', no: 'Likely clear', unsure: 'Can’t tell from these tests' };
const levelOf = r => r.p >= Math.max(0.8, r.thr) ? 'high' : r.p >= r.thr ? 'mid' : 'low';
const LEVEL_TEXT = { low: 'Below the flag line', mid: 'Flag: worth a follow-up', high: 'Flag: follow up soon' };
const LAB_TEXT = { low: 'Within range', mid: 'Borderline', high: 'Outside range', na: 'No single range' };

/* ------------------------------------------------------------ evaluate everything */
let R = {}, LAB = [], SCORES = {}, REG = {}, CARE = null;
function regionsOfTest(t, key = 'direct') {
  const male = val('sex');
  return (t[key] || []).flatMap(r => r === 'gonads' ? (male === 1 ? ['testes'] : male === 0 ? ['ovaries'] : ['testes', 'ovaries']) : [r]);
}
function evaluate() {
  const male = val('sex'), age = val('age');
  R = {}; for (const o of ORGANS) R[o] = o === 'heart' ? scoreHeart(M.heart) : scoreLinear(M[o], o);
  LAB = TESTS.map(t => { const v = cv(t.key); if (v == null) return null; const c = classify(t, v, { male, age }); return c && { t, v: val(t.key), unit: t.units ? t.units[U[t.key] || 0][0] : t.unit, ...c }; }).filter(Boolean);
  SCORES = {};
  const g = eGFR(cv('creat'), age, male); if (g != null) { const [st, lv, tx] = gfrStage(g); SCORES.egfr = { label: 'eGFR (CKD-EPI 2021)', value: `${Math.round(g)} mL/min/1.73m²`, level: lv, text: `${st}: ${tx}`, region: 'kidneys', src: 'Inker et al., NEJM 2021; KDIGO stages' }; }
  const f = fib4(age, cv('ast'), cv('alt'), cv('plt')); if (f != null) { const [lv, tx] = fib4Band(f, age); SCORES.fib4 = { label: 'FIB-4 (liver scarring)', value: f.toFixed(2), level: lv, text: tx + (age < 35 ? ' (less reliable under 35)' : ''), region: 'liver', src: 'Sterling et al., Hepatology 2006' }; }
  const pr = pce({ male, black: val('black') === 1, age, tc: cv('tchol'), hdl: cv('hdl'), sbp: val('sbp'), treated: val('bpmed') === 1, smoker: val('smoke') === 2, dm: val('dm') === 1 });
  if (pr != null) { const [lv, tx] = pceBand(pr); SCORES.pce = { label: '10-year heart attack/stroke risk (PCE)', value: pct(pr), level: lv, text: tx + (val('black') === 1 ? '' : '; may under- or over-estimate for South Asian adults'), region: 'heart', src: 'Goff et al., Circulation 2014' }; }
  const ph = phenoAge({ age, alb: cv('alb'), creat: cv('creat'), glu: cv('fglu'), crp: cv('crp'), lymph: cv('lymph'), mcv: cv('mcv'), rdw: cv('rdw'), alp: cv('alp'), wbc: cv('wbc') });
  SCORES.pheno = ph == null ? { missing: [age == null ? 'age' : null, ...Object.entries(PHENO_INPUTS).map(([k, l]) => cv(k) == null ? l : null)].filter(Boolean) } : { value: ph, diff: ph - age };
  if (bmiV() != null) { const b = bmiV(); SCORES.bmi = { label: 'BMI (Asian cut-offs)', value: b.toFixed(1), level: b < 18.5 ? 'mid' : b < 23 ? 'low' : b < 27.5 ? 'mid' : 'high', text: b < 18.5 ? 'underweight' : b < 23 ? 'healthy' : b < 27.5 ? 'overweight (increased risk)' : 'obesity (high risk)', src: 'WHO expert consultation, Lancet 2004' }; }
  // region status: worst of validated model, direct tests and region scores
  REG = {};
  const bump = (r, level, item) => { const e = (REG[r] ||= { level: 'na', items: [] }); if (level !== 'na') e.level = worst(e.level, level); e.items.push(item); };
  for (const o of ORGANS) if (!R[o].missing) bump(MODEL_REGION[o], levelOf(R[o]), { kind: 'model', o });
  for (const L of LAB) for (const r of regionsOfTest(L.t)) bump(r, L.level, { kind: 'lab', L });
  for (const s of Object.values(SCORES)) if (s && s.region) bump(s.region, s.level, { kind: 'score', s });
}

/* ------------------------------------------------------------ next best test */
// Ranks lab panels by how many open questions (model flags, out-of-range results) each would settle.
// The maths lives in nbt.js; it runs a moment after typing stops so the page stays responsive.
const NBT_PROFILE = ['dm', 'smoke', 'htn', 'thx', 'weight', 'height', 'fracture', 'asthma', 'noise', 'guns'];
let nbtTimer = null;
function scheduleNextTest() { clearTimeout(nbtTimer); nbtTimer = setTimeout(renderNextTest, 350); }
const sig = v => Math.abs(v) >= 100 ? Math.round(v) : Number(v.toPrecision(2));
function questionName(q) {
  const [kind, k] = q.split(':');
  return kind === 'model' ? `${NAMES[k]} flag` : `${TEST[k]?.label || k} range`;
}
let nbtWorker = null, nbtId = 0;
function renderNextTest() {
  const box = $('#nbt'), panel = $('#nbt-panel'); if (!box) return;
  if (!nbtWorker) {
    nbtWorker = new Worker('nbt-worker.js', { type: 'module' });
    nbtWorker.onmessage = e => { if (e.data.id === nbtId) showNextTest(e.data.r, e.data.error); };
  }
  const obs = { age: val('age'), bmi: bmiV(), waist: val('waist'), sbp: val('sbp'), dbp: val('dbp') };
  for (const t of TESTS) { const v = cv(t.key); if (v != null) obs[t.key] = v; }
  const P = { male: val('sex'), dbil: cv('dbil'), ...Object.fromEntries(NBT_PROFILE.map(k => [k, val(k)])) };
  panel.hidden = false;
  if (P.male == null || obs.age == null) return showNextTest(null);
  box.setAttribute('aria-busy', 'true');
  nbtWorker.postMessage({ id: ++nbtId, obs, P, organs: ORGANS.filter(o => o !== 'heart' && o !== 'pancreas') });
}
function showNextTest(r, error) {
  const box = $('#nbt'); box.removeAttribute('aria-busy');
  if (error) console.warn('next best test', error);
  if (!r) { box.innerHTML = '<p class="muted">Enter age and sex, and Organa will suggest which test would tell you the most.</p>'; return; }
  const top = r.ranked.filter(x => x.value >= 0.05).slice(0, 4);
  const unit = k => { const t = TEST[k]; return t ? (t.units ? t.units[0][0] : t.unit) : ''; };
  const guesses = Object.entries(r.estimates).filter(([k, e]) => e.pOff != null && e.pOff >= 0.25 && TEST[k]).sort((a, b) => b[1].pOff - a[1].pOff).slice(0, 4);
  const maxV = Math.max(...top.map(x => x.value), 0.01);
  box.innerHTML = !top.length
    ? '<p class="muted">Your report already answers nearly everything Organa can ask. No further routine test would change much.</p>'
    : `<p class="muted">Organa has about ${r.uncertainty.toFixed(1)} open questions about you. These tests would settle the most.</p>
      <ol class="nbt">${top.map(x => `<li>
        <div class="nbt__head"><b>${esc(x.partial ? x.tests.map(k => TEST[k]?.label || k).join(', ') : x.label)}</b><span>settles about ${x.value.toFixed(1)}</span></div>
        <i class="nbt__bar" style="--w:${(100 * x.value / maxV).toFixed(0)}%"></i>
        ${x.settles.length ? `<small>Mostly: ${esc(x.settles.map(questionName).join(', '))}</small>` : ''}</li>`).join('')}</ol>
      ${guesses.length ? `<h4>Educated guesses, not measured</h4><ul class="labs">${guesses.map(([k, e]) => `<li><span class="dot" data-level="${e.pOff >= 0.5 ? 'high' : 'mid'}"></span>
        <span>${esc(TEST[k].label)}: likely ${sig(e.lo)}–${sig(e.hi)} ${esc(unit(k))}</span><small>${Math.round(100 * e.pOff)}% chance it is outside range</small></li>`).join('')}</ul>` : ''}
      <p class="muted">From a model of how 40 routine lab values move together in 54,000 adults (NHANES). See Evidence.</p>`;
}

/* ------------------------------------------------------------ tube rack */
// One tube per panel, in the cap colour of the tube it is drawn into. Fill = share of that panel entered;
// the label band = its worst result. Clicking opens that panel's inputs.
const TUBE_CAP = { cbc: ['#D8D0F5', '#5B4BB7'], sugar: ['#DCE2EC', '#4A5872'], lytes: ['#CBEBD8', '#2C7A55'] };
const BAND = { low: '#4FB582', mid: '#E9B53A', high: '#E2607A' };
const TUBE_NAME = { cbc: 'Blood', sugar: 'Sugar', lipid: 'Lipids', liver: 'Liver', kidney: 'Kidney', lytes: 'Salts', vit: 'Vitamins', thyroid: 'Thyroid', horm: 'Hormones', heart: 'Heart', panc: 'Pancreas' };
function renderRack() {
  const el = $('#rack'); if (!el) return;
  const rank = { na: 0, low: 1, mid: 2, high: 3 };
  el.innerHTML = LAB_GROUPS.map(([g, title]) => {
    const n = TESTS.filter(t => t.g === g).length, got = LAB.filter(L => L.t.g === g);
    const lv = got.reduce((a, L) => rank[L.level] > rank[a] ? L.level : a, 'na');
    const [cap, deep] = TUBE_CAP[g] || ['#F5E3A8', '#8C6A0C'];
    const f = n ? got.length / n : 0, top = 20 + 72 * (1 - f);
    const body = 'M4 16 V86 a11 11 0 0 0 22 0 V16 Z';
    return `<button class="tube" type="button" data-open-group="${g}" title="${esc(title)}: ${got.length} of ${n} entered">
      <svg viewBox="0 0 30 98" aria-hidden="true"><defs><clipPath id="tc-${g}"><path d="${body}"/></clipPath></defs>
      <rect x="0" y="0" width="30" height="16" rx="5" fill="${cap}"/><rect x="0" y="11" width="30" height="5" rx="2" fill="${deep}" opacity=".3"/>
      <path d="${body}" fill="#fff"/>${f ? `<rect x="0" y="${top}" width="30" height="98" fill="#E9A3AE" clip-path="url(#tc-${g})"/>` : ''}
      ${got.length && BAND[lv] ? `<rect x="4" y="28" width="22" height="6" fill="${BAND[lv]}"/>` : ''}
      <path d="${body}" fill="none" stroke="#20233F" stroke-opacity=".5" stroke-width="1.2"/></svg>
      <b>${TUBE_NAME[g] || g}</b><span>${got.length ? `${got.length}/${n}` : '–'}</span></button>`;
  }).join('');
}
document.addEventListener('click', e => {
  const b = e.target.closest('[data-open-group]'); if (!b) return;
  const d = document.querySelector(`details.group[data-g="${b.dataset.openGroup}"]`);
  if (d) { d.open = true; d.scrollIntoView({ behavior: 'smooth', block: 'start' }); d.querySelector('input,select')?.focus({ preventScroll: true }); }
});

/* ------------------------------------------------------------ render */
let body = null, sel = null; // sel: {type:'model'|'region'|'part', id}
const REGION_PARTS = {};
let rq = false; const queue = () => { if (rq) return; rq = true; requestAnimationFrame(() => { rq = false; render(); }); };
const dot = l => `<i class="dot" data-level="${l}"></i>`;
const arrow = L => L.level === 'low' || L.level === 'na' ? '' : L.dir < 0 ? ' ↓' : L.dir > 0 ? ' ↑' : '';

function render() {
  const male = val('sex');
  $$('[data-female]').forEach(el => { el.hidden = male === 1; });
  $$('[data-male]').forEach(el => { el.hidden = male === 0; });
  evaluate();
  renderRack();
  CARE = triage({ LAB, SCORES, R, levelOf, NAMES, pct, cv, val });
  renderCare(CARE);
  $('#next').innerHTML = nextStepHTML(CARE);
  scheduleNextTest();
  // filled-in counters on each input group
  GROUPS.forEach(g => { const n = g.fields.filter(f => val(f.key) != null).length, el = $(`[data-count="${g.id}"]`); if (el) el.textContent = n ? `${n} of ${g.fields.length} filled` : g.tag; });

  const assessed = ORGANS.filter(o => !R[o].missing), flagged = assessed.filter(o => levelOf(R[o]) !== 'low');
  const out = LAB.filter(L => L.level === 'high' || L.level === 'mid');
  $('#summary').textContent = !assessed.length && !LAB.length ? 'Enter values, or pick a demo, to begin'
    : `${LAB.length} tests read, ${out.length} outside or borderline. ${assessed.length} of ${ORGANS.length} AI models ran, ${flagged.length} flagged`;
  const P = SCORES.pheno;
  $('#bioage').innerHTML = P.missing ? `<p class="muted">Add ${esc(P.missing.join(', '))} to see your biological age.</p>`
    : `<div class="bio" data-level="${P.diff < -1 ? 'low' : P.diff <= 4 ? 'mid' : 'high'}"><span class="big">${Math.round(P.value)}</span><span><b>${Math.abs(P.diff) < 1 ? 'Same as your age' : `${Math.abs(Math.round(P.diff))} years ${P.diff < 0 ? 'younger' : 'older'} than your age (${val('age')})`}</b><small>PhenoAge, from 9 routine blood tests. In US national data each extra year predicted higher mortality. A research measure, not a diagnosis.</small></span></div>`;

  // validated model cards
  $('#cards').innerHTML = ORGANS.map(o => {
    const r = R[o], pressed = sel?.type === 'model' && sel.id === o;
    if (r.missing) return `<button class="ocard" data-o="${o}" data-level="na" aria-pressed="${pressed}"><h3>${NAMES[o]}</h3><span class="pct">—</span><span class="lvl">Not assessed: add ${esc(r.missing.map(k => NEED_LABEL[k] || k).join(', '))}</span></button>`;
    const l = levelOf(r);
    return `<button class="ocard" data-o="${o}" data-level="${l}" aria-pressed="${pressed}"><h3>${NAMES[o]}</h3><span class="pct">${pct(r.p)}</span><span class="lvl">${LEVEL_TEXT[l]}</span><span class="rng">90% range ${pct(r.lo)}–${pct(r.hi)}</span>${r.conf ? `<span class="conf" data-conf="${r.conf}">${CONF_TEXT[r.conf]}</span>` : ''}</button>`;
  }).join('');
  $$('.ocard').forEach(b => b.addEventListener('click', () => choose({ type: 'model', id: b.dataset.o }, true)));

  // report mapped to the body
  const regs = Object.entries(REG).filter(([, e]) => e.items.some(i => i.kind !== 'model')).sort((a, b) => RANK[b[1].level] - RANK[a[1].level]);
  const whole = LAB.filter(L => !regionsOfTest(L.t).length);
  $('#regions').innerHTML = !LAB.length && !Object.keys(SCORES).length ? `<p class="muted">Add any test from the left. Each one lights up the body part it reflects.</p>` :
    regs.map(([r, e]) => {
      const labs = e.items.filter(i => i.kind === 'lab').map(i => i.L), sc = e.items.filter(i => i.kind === 'score').map(i => i.s);
      const bits = [...sc.map(s => `${s.label.split(' (')[0]} ${s.value.split(' ')[0]}`), ...labs.filter(L => L.level !== 'low').map(L => `${L.t.label} ${fmtN(L.v)}${arrow(L)}`)];
      const okN = labs.filter(L => L.level === 'low').length;
      return `<button class="rrow" data-r="${r}" data-level="${e.level}" aria-pressed="${sel?.type === 'region' && sel.id === r}">${dot(e.level)}<span><b>${esc(REGIONS[r]?.label || r)}</b><small>${esc(bits.join(', ') || '')}${bits.length && okN ? ', ' : ''}${okN ? `${okN} normal` : ''}</small></span></button>`;
    }).join('') +
    (whole.length ? `<div class="whole"><p class="muted">Whole-body tests (no single organ):</p>${whole.map(L => `<span class="tchip" data-level="${L.level}" title="${esc(L.text)}">${esc(L.t.label)} ${fmtN(L.v)}${arrow(L)}</span>`).join('')}</div>` : '') +
    (SCORES.bmi ? `<p class="muted">BMI ${SCORES.bmi.value}: ${esc(SCORES.bmi.text)}.</p>` : '');
  $$('.rrow').forEach(b => b.addEventListener('click', () => choose({ type: 'region', id: b.dataset.r }, true)));

  // 3D: colour every part of every region with a status; labels for the specific ones
  if (body) {
    body.layer('reproductive', male !== 0 && layerOn.organs); body.layer('female', male === 0 && layerOn.organs);
    const colors = new Map(), lv = new Map();
    for (const [r, e] of Object.entries(REG)) {
      if (e.level === 'na') continue;
      for (const id of REGION_PARTS[r] || []) { const w = worst(lv.get(id) || 'na', e.level); lv.set(id, w); colors.set(id, LEVEL_COLORS[w]); }
    }
    body.setColors(colors);
    body.setLabels(Object.entries(REG).filter(([r, e]) => e.level !== 'na' && REGION_PARTS[r]?.length).map(([r, e]) => {
      const run = (REGION_MODELS[r] || []).filter(o => R[o] && !R[o].missing).sort((a, b) => RANK[levelOf(R[b])] - RANK[levelOf(R[a])] || R[b].p - R[a].p);
      const mo = run[0], mr = mo ? R[mo] : null;
      return { key: r, level: e.level, ids: REGION_PARTS[r], pos: LABEL_AT[r], text: mr && REGION_MODELS[r].length > 1 ? `${SHORT[mo]} ${pct(mr.p)}` : `${REGIONS[r].label.split(' &')[0].split(',')[0]}${mr ? ' ' + pct(mr.p) : e.level === 'low' ? ' ✓' : e.level === 'high' ? ' !' : ''}` };
    }));
  }
  renderDetail();
}

/* ------------------------------------------------------------ detail panel */
function regionsOfPart(p) { return Object.keys(REGIONS).filter(r => REGION_PARTS[r]?.includes(p.id)).sort((a, b) => REGION_PARTS[a].length - REGION_PARTS[b].length); }
function labRow(L) { return `<li data-level="${L.level}">${dot(L.level)}<span>${esc(L.t.label)} <b>${fmtN(L.v)} ${esc(L.unit)}</b>${arrow(L)}</span><small>${esc(L.text)}</small></li>`; }
function regionBlock(r, { brief, noModel } = {}) {
  const R0 = REGIONS[r], e = REG[r], male = val('sex');
  const labs = (e?.items || []).filter(i => i.kind === 'lab').map(i => i.L);
  const scores = (e?.items || []).filter(i => i.kind === 'score').map(i => i.s);
  const entered = new Set(labs.map(L => L.t.key));
  const could = TESTS.filter(t => regionsOfTest(t).includes(r) && !entered.has(t.key) && !(t.male && male === 0));
  const linked = LAB.filter(L => L.level !== 'low' && L.level !== 'na' && regionsOfTest(L.t, 'affects').includes(r));
  const mos = REGION_MODELS[r] || [];
  const why = labs.filter(L => L.level !== 'low' && (L.dir < 0 ? L.t.low : L.t.high)).map(L => `<p class="note"><b>${esc(L.t.label)}:</b> ${esc(L.dir < 0 ? L.t.low : L.t.high)}</p>`).join('');
  return `${noModel ? '' : mos.map(mo => `<button class="chip" data-goto-model="${mo}">AI model: ${esc(NAMES[mo])}: ${R[mo]?.missing ? 'needs ' + esc(R[mo].missing.map(k => NEED_LABEL[k] || k).join(', ')) : pct(R[mo].p) + ', ' + LEVEL_TEXT[levelOf(R[mo])].toLowerCase()}</button>`).join('')}
    ${scores.map(s => `<p class="kvline">${dot(s.level)} <b>${esc(s.label)}: ${esc(s.value)}</b> <span class="muted">${esc(s.text)}</span></p>`).join('')}
    ${labs.length ? `<ul class="labs">${labs.map(labRow).join('')}</ul>` : ''}
    ${brief ? '' : why}
    ${linked.length ? `<p class="muted">Also linked to this area in your report: ${linked.map(L => `${esc(L.t.label)}${arrow(L)}`).join(', ')}.</p>` : ''}
    ${could.length ? `<p class="muted">Blood tests that check it${labs.length ? ' (not entered yet)' : ''}: ${could.map(t => esc(t.label)).join(', ')}.</p>` : `<p class="muted">${labs.length ? '' : 'No routine blood test measures this directly.'}</p>`}
    <p class="muted"><b>How it’s checked:</b> ${esc(R0.checkedBy)}</p>`;
}
function renderDetail() {
  const d = $('#detail');
  if (!sel) { d.innerHTML = `<h3>Click anything</h3><p class="muted">Click any part of the body (1,600+ of them, down to a single nerve or a testis), a result card, or search above the body. You’ll see what your report says about it, which tests would check it, and how it’s normally examined.</p>`; return; }
  if (sel.type === 'model') { d.innerHTML = modelDetail(sel.id); }
  else if (sel.type === 'region') {
    const e = REG[sel.id];
    d.innerHTML = `<h3>${dot(e?.level || 'na')} ${esc(REGIONS[sel.id].label)}</h3><p class="muted">${e && e.level !== 'na' ? LAB_TEXT[e.level] === 'Within range' ? 'Everything entered for this area is within range.' : 'Something entered for this area is outside the usual range.' : 'Nothing entered for this area yet.'}</p>${regionBlock(sel.id)}`;
  } else {
    const p = body.parts[sel.id], rs = regionsOfPart(p);
    d.innerHTML = `<h3>${esc(p.name)}</h3><p class="muted">${esc(SYSTEMS[p.sys]?.label || p.sys)}${p.schematic ? ', drawn schematically (not in the BodyParts3D scan)' : ', real anatomy from BodyParts3D'}</p>
      ${rs.length ? rs.slice(0, 2).map((r, i) => `<section class="rblock"><h4>${dot(REG[r]?.level || 'na')} Part of: ${esc(REGIONS[r].label)}</h4>${regionBlock(r, { brief: i > 0 })}</section>`).join('')
        : `<p class="muted">No routine blood test reflects this part. It is checked by physical examination or imaging.</p>`}`;
  }
  $$('[data-goto-model]', d).forEach(b => b.addEventListener('click', () => choose({ type: 'model', id: b.dataset.gotoModel }, true)));
}
function modelDetail(o) {
  const r = R[o], m = M[o], ev = m.evaluation;
  const evLine = o === 'heart'
    ? `Tested in 5 hospitals it never saw: AUROC ${ev.auroc.toFixed(2)} pooled (guideline ${ev.baseline.auroc.toFixed(2)}).`
    : `${ev.n > 4000 ? 'Tested on people it never saw (cross-validation): ' : ''}Out-of-fold AUROC ${ev.auroc.toFixed(2)} (95% CI ${ev.auroc_ci[0].toFixed(2)}–${ev.auroc_ci[1].toFixed(2)}) vs ${ev.baseline.auroc.toFixed(2)} for ${ev.baseline.name}.`;
  const data = `<dl class="kv"><dt>Trained on</dt><dd>${esc(o === 'heart' ? '1,223 patients, 5 hospitals' : `${ev.n.toLocaleString()} patients`)}</dd><dt>Outcome</dt><dd>${esc(o === 'heart' ? 'Coronary artery disease (angiography)' : ev.outcome)}</dd></dl>`;
  const notes = (ev.notes || []).map(n => `<p class="note">${esc(n)}</p>`).join('');
  const labs = `<h4>Your tests for this organ</h4>${regionBlock(MODEL_REGION[o], { brief: true, noModel: true })}`;
  if (r.missing) return `<h3>${NAMES[o]} model</h3><p class="muted">Add ${esc(r.missing.map(k => NEED_LABEL[k] || k).join(', '))} to run this model.</p>${data}<p class="muted">${esc(evLine)}</p>${notes}${labs}`;
  const items = r.contrib.filter(c => Math.abs(c.c) > 0.01).sort((a, b) => Math.abs(b.c) - Math.abs(a.c)).slice(0, 6);
  const mx = Math.max(1, ...items.map(c => Math.abs(c.c)));
  const fmt = c => c.raw == null ? 'avg' : (c.raw === 0 || c.raw === 1) && !c.unit ? (c.raw ? 'yes' : 'no') : +(+c.raw).toFixed(2);
  const warn = [];
  if (r.imputed.length) warn.push(`Filled with the dataset’s typical value: ${r.imputed.join(', ')}.`);
  if (r.unusual.length) warn.push(`Outside the range seen in training: ${r.unusual.join(', ')}. Less reliable.`);
  if (o === 'pancreas' && val('sex') === 1) warn.push('This model was trained on women only; treat the score for a man with extra caution.');
  if (o === 'kidney' && val('fglu') != null) warn.push('The kidney dataset used random glucose; your fasting value is used in its place.');
  return `<h3>${NAMES[o]}: ${pct(r.p)}</h3>
    <p class="muted">${LEVEL_TEXT[levelOf(r)]} (line at ${pct(r.thr)}). 90% range ${pct(r.lo)}–${pct(r.hi)}.</p>
    ${r.conf ? `<p class="note conf-note" data-conf="${r.conf}"><b>${CONF_TEXT[r.conf]}.</b> ${r.conf === 'unsure' ? 'Your values sit where people with and without this condition overlap. "Which test next?" shows what would settle it.' : `An answer like this was right for at least ${Math.round(100 * (1 - (m.conformal.alpha ?? 0.1)))}% of people the model never saw, both those with the condition and those without (conformal prediction).`}</p>` : ''}
    <p class="muted" style="margin-top:4px">What pushed the score, vs an average patient in the data (exact Shapley values for this linear model):</p>
    <ul class="contrib">${items.map(c => { const w = Math.abs(c.c) / mx * 50, left = c.c >= 0 ? 50 : 50 - w;
      return `<li><span title="${esc(c.label)}">${esc(c.label)} <small>${esc(fmt(c))}</small></span><span class="track"><i style="left:${left}%;width:${w}%;background:${c.c >= 0 ? 'var(--high)' : 'var(--low)'}"></i></span><b>${c.c >= 0 ? '+' : '−'}${Math.abs(c.c).toFixed(2)}</b></li>`; }).join('')}</ul>
    ${warn.map(w => `<p class="note">${esc(w)}</p>`).join('')}${data}<p class="muted">${esc(evLine)}</p>${notes}${labs}`;
}
function choose(s, focus) {
  const same = sel && s && sel.type === s.type && sel.id === s.id;
  sel = same ? null : s;
  if (body) {
    const ids = !sel ? [] : sel.type === 'part' ? [sel.id] : REGION_PARTS[sel.type === 'model' ? MODEL_REGION[sel.id] : sel.id] || [];
    const systemic = ids.length > 150; // whole systems: highlight but don't fly the camera into them
    body.highlight(ids, focus && !systemic);
  }
  render();
}

/* ------------------------------------------------------------ evidence: next best test */
const POLICY = [['nbt', 'Next best test', '#5B4BB7', ''], ['usual', 'Usual order', '#8C6A0C', ''], ['random', 'Random', '#8A8FAA', '5 4']];
async function renderNextTestEvidence() {
  const box = $('#nbt-chart'); if (!box) return;
  let ev; try { ev = (await fetch('data/nbt.json').then(r => r.json())).evaluation; } catch { return; }
  const C = ev.sequential.curves, n = ev.sequential.steps;
  const W = 640, H = 260, L = 44, R = 120, T = 16, B = 40;
  const all = POLICY.flatMap(([k]) => C[k]), lo = Math.floor(Math.min(...all) * 50) / 50, hi = 1;
  const x = i => L + (W - L - R) * i / n, y = v => T + (H - T - B) * (hi - v) / (hi - lo);
  const ticks = []; for (let v = lo; v <= hi + 1e-9; v += 0.02) ticks.push(+v.toFixed(2));
  const lines = POLICY.map(([k, name, col, dash]) => {
    const pts = C[k].map((v, i) => `${x(i).toFixed(1)},${y(v).toFixed(1)}`).join(' ');
    return `<polyline points="${pts}" fill="none" stroke="${col}" stroke-width="2" stroke-linejoin="round" stroke-linecap="round" ${dash ? `stroke-dasharray="${dash}"` : ''}/>`
      + C[k].map((v, i) => `<circle cx="${x(i)}" cy="${y(v)}" r="4" fill="${col}" stroke="#fff" stroke-width="2"/>`).join('');
  }).join('');
  // end labels, nudged apart so they never collide
  const ends = POLICY.map(([k, name, col]) => ({ name, col, v: C[k][n], yy: y(C[k][n]) })).sort((a, b) => a.yy - b.yy);
  for (let i = 1; i < ends.length; i++) ends[i].yy = Math.max(ends[i].yy, ends[i - 1].yy + 15);
  box.innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Share of final answers already right after each panel ordered, for three ways of choosing the next test">
    ${ticks.map(v => `<line x1="${L}" x2="${W - R}" y1="${y(v)}" y2="${y(v)}" stroke="#E2E4EE"/><text x="${L - 8}" y="${y(v) + 4}" text-anchor="end" class="ax">${Math.round(v * 100)}%</text>`).join('')}
    ${Array.from({ length: n + 1 }, (_, i) => `<text x="${x(i)}" y="${H - B + 18}" text-anchor="middle" class="ax">${i}</text>`).join('')}
    <text x="${(L + W - R) / 2}" y="${H - 4}" text-anchor="middle" class="ax">Panels ordered so far</text>
    ${lines}
    ${ends.map(e => `<line x1="${x(n) + 6}" x2="${x(n) + 12}" y1="${e.yy}" y2="${e.yy}" stroke="${e.col}" stroke-width="2"/><text x="${x(n) + 16}" y="${e.yy + 4}" class="lbl">${e.name}</text>`).join('')}
    <g class="hov">${Array.from({ length: n + 1 }, (_, i) => `<rect x="${x(i) - (W - L - R) / n / 2}" y="${T}" width="${(W - L - R) / n}" height="${H - T - B}" fill="transparent" data-i="${i}"/>`).join('')}</g>
    <line class="cross" y1="${T}" y2="${H - B}" stroke="#20233F" stroke-opacity=".25" visibility="hidden"/>
  </svg><div class="tip" hidden></div>
  <p class="muted">Held-out adults who had every core panel (n = ${ev.sequential.n}) start with only age, BMI, waist and blood pressure. After each panel, we count how many of their final answers (model flags and out-of-range results, from their real full workup) Organa already has right. The usual order is CBC, sugar, lipids, LFT, KFT, HbA1c.</p>`;
  const svg = box.querySelector('svg'), tip = box.querySelector('.tip'), cross = box.querySelector('.cross');
  svg.addEventListener('pointermove', e => {
    const r = e.target.closest('[data-i]'); if (!r) return;
    const i = +r.dataset.i; cross.setAttribute('x1', x(i)); cross.setAttribute('x2', x(i)); cross.setAttribute('visibility', 'visible');
    tip.hidden = false;
    tip.innerHTML = `<b>After ${i} panel${i === 1 ? '' : 's'}</b>` + POLICY.map(([k, name, col]) => `<span><i style="background:${col}"></i>${name}<b>${(C[k][i] * 100).toFixed(1)}%</b></span>`).join('');
    const bx = svg.getBoundingClientRect(); tip.style.left = `${Math.min(bx.width - 190, (x(i) / W) * bx.width + 12)}px`;
  });
  svg.addEventListener('pointerleave', () => { tip.hidden = true; cross.setAttribute('visibility', 'hidden'); });
  const rows = ev.tests.filter(t => t.mix_r2 != null);
  const f = v => v == null ? '–' : v.toFixed(2);
  $('#nbt-tbl').innerHTML = `<tr><th>Test hidden</th><th>R², predicted from the rest of the report</th><th>R², from age and sex only</th><th>80% interval held</th><th>AUROC, out of range</th><th>n</th></tr>` +
    rows.map(t => `<tr><td>${esc(TEST[t.key]?.label || t.key)}</td><td>${f(t.mix_r2)}</td><td>${f(t.agesex_r2)}</td><td>${t.coverage80 == null ? '–' : Math.round(t.coverage80 * 100) + '%'}</td><td>${f(t.auroc)}</td><td>${t.n?.toLocaleString() ?? ''}</td></tr>`).join('');
}

/* ------------------------------------------------------------ evidence */
async function renderModelEvidence() {
  const f3 = v => v.toFixed(3), d3 = (r) => r ? `${f3(r.auroc)} <small>(${r.delta >= 0 ? '+' : '−'}${Math.abs(r.delta).toFixed(3)}; ${r.delta_ci[0].toFixed(3)} to ${r.delta_ci[1].toFixed(3)})</small>` : '–';
  try {
    const B = await fetch('data/benchmark.json').then(r => r.json());
    $('#ev-bench').innerHTML = `<tr><th>Model</th><th>n</th><th>Logistic (shipped)</th><th>XGBoost</th><th>Neural net</th><th>Multi-task net</th></tr>` +
      Object.values(B).map(o => `<tr><td>${esc(o.name)}</td><td>${o.n.toLocaleString()}</td><td><b>${f3(o.learners.logistic.auroc)}</b></td><td>${d3(o.learners.xgboost)}</td><td>${d3(o.learners.mlp)}</td><td>${d3(o.learners.multitask)}</td></tr>`).join('');
  } catch { /* benchmark not built */ }
  const pc = v => `${Math.round(v * 100)}%`;
  $('#ev-conf').innerHTML = `<tr><th>Model</th><th>Right, people with it</th><th>Right, people without it</th><th>Answered yes or no</th><th>Can’t tell</th></tr>` +
    ORGANS.filter(o => M[o].evaluation?.conformal).map(o => { const c = M[o].evaluation.conformal; return `<tr><td>${esc(NAMES[o])}</td><td>${pc(c.coverage_with)}</td><td>${pc(c.coverage_without)}</td><td>${pc(c.decided)}</td><td>${pc(1 - c.decided)}</td></tr>`; }).join('');
  try {
    const E = (await fetch('data/reader.json').then(r => r.json())).evaluation, rs = E.real_style;
    $('#ev-reader').innerHTML = `<p class="muted">Which test does a printed name mean? A character n-gram model (logistic regression over 49 tests and “ignore this line”), trained on ${E.n_train.toLocaleString()} spellings with OCR-style damage, replaces the hand-written patterns. Scored on ${rs.n} lines written separately in other formats (method notes, chain abbreviations, OCR errors, look-alike lines that must be ignored):</p>
      <div class="table-wrap"><table class="tbl"><tr><th>Reader</th><th>Lines right</th><th>Test lines read correctly</th><th>Look-alike lines ignored</th><th>Read as the wrong test</th></tr>
      ${[['Hand-written patterns (before)', rs.regex], ['Learned reader (now)', rs.learned]].map(([n, r]) => `<tr><td>${n}</td><td>${pc(r.accuracy)}</td><td>${pc(r.tests_read)}</td><td>${pc(r.skips_ignored)}</td><td>${r.wrong_test}</td></tr>`).join('')}</table></div>
      <p class="muted">Spellings never seen in training (whole names held out): ${pc(E.unseen_spelling_accuracy)}. ${esc(E.note || '')} First scored run: ${pc(E.first_run_real_style_accuracy)}.</p>`;
  } catch { /* reader not built */ }
}

function renderEvidence() {
  renderNextTestEvidence(); renderModelEvidence();
  $('#ev-cards').innerHTML = ['fattyliver', 'fibrosis', 'bones', 'lungs', 'hearing', 'gums', 'gallbladder', 'liver', 'kidney', 'pancreas', 'thyroid'].map(o => {
    const e = M[o].evaluation, op = e.operating_point;
    return `<section class="panel ev"><h2>${NAMES[o]}</h2><p class="muted">${esc(e.dataset)}. ${esc(e.population)}</p>
      <p class="big">${e.auroc.toFixed(3)} <span class="vs">AUROC (95% CI ${e.auroc_ci[0].toFixed(2)}–${e.auroc_ci[1].toFixed(2)})</span></p>
      <p class="vs">vs ${e.baseline.auroc.toFixed(3)} for ${esc(e.baseline.name)}: Δ ${e.delta.value >= 0 ? '+' : ''}${e.delta.value.toFixed(3)} (${e.delta.ci[0].toFixed(3)}, ${e.delta.ci[1].toFixed(3)})</p>
      <dl class="kv"><dt>At the flag line: sensitivity / specificity</dt><dd>${(op.sensitivity * 100).toFixed(0)}% / ${(op.specificity * 100).toFixed(0)}%</dd>
      <dt>Flagged per 100 / cases missed per 100</dt><dd>${op.flagged_per_100.toFixed(1)} / ${op.missed_per_100.toFixed(1)}</dd>
      <dt>Calibration slope (1 = ideal)</dt><dd>${e.calibration_slope.toFixed(2)}</dd></dl>
      ${e.external ? `<p class="vs"><b>Tested in another country</b> (${esc(e.external.dataset)}, n = ${e.external.n}): AUROC ${e.external.auroc.toFixed(3)} vs ${e.external.baseline_auroc.toFixed(3)} for ${esc(e.baseline.name)}${e.external.auroc < e.external.baseline_auroc ? '. The simple count did better there, so this model does not travel well.' : '.'}</p>` : ''}
      <ul>${e.notes.map(n => `<li>${esc(n)}</li>`).join('')}</ul></section>`;
  }).join('');
  const h = M.heart.evaluation;
  $('#ev-heart').innerHTML = `<tr><th>Held-out hospital</th><th>n</th><th>Organa AUROC</th><th>ESC 2019 guideline</th><th>CAD missed /100</th></tr>` +
    h.per_site.map(r => `<tr class="${r.site.startsWith('All') ? 'em' : ''}"><td>${esc(r.site)}</td><td>${r.n}</td><td>${r.auroc.toFixed(3)}</td><td>${r.esc.toFixed(3)}</td><td>${r.missed_per_100.toFixed(1)}</td></tr>`).join('');
  $('#ev-labs').innerHTML = `<tr><th>Test</th><th>Normal (adult)</th><th>Body parts it reflects</th><th>Source of cut-offs</th></tr>` +
    TESTS.map(t => `<tr><td>${esc(t.label)}</td><td>${esc(hintOf(t).replace(/^Normal /, ''))}</td><td>${esc((t.direct || []).map(r => r === 'gonads' ? 'Testes / ovaries' : REGIONS[r].label).join(', ') || 'whole body')}</td><td>${esc(t.src)}</td></tr>`).join('');
}

/* ------------------------------------------------------------ boot */
function showTab(name) {
  if (!['body', 'care', 'evidence', 'about'].includes(name)) name = 'body';
  $$('[data-tab]').forEach(b => b.setAttribute('aria-selected', String(b.dataset.tab === name)));
  $$('.view').forEach(v => { v.hidden = v.id !== 'view-' + name; });
  if (location.hash !== '#' + name) history.replaceState(null, '', '#' + name);
  if (name === 'care') careShown();
}
const LAYERS = { organs: ['brain', 'heart', 'respiratory', 'digestive', 'urinary', 'endocrine', 'reproductive', 'female', 'senses'], skin: ['skin'], skeleton: ['skeleton'], muscles: ['muscles'], vessels: ['vessels'], nerves: ['nerves'] };
const layerOn = { organs: true, skin: true, skeleton: true, muscles: false, vessels: false, nerves: false };
function applyLayers() {
  if (!body) return;
  for (const [k, list] of Object.entries(LAYERS)) for (const s of list) body.layer(s, layerOn[k]);
  const male = val('sex'); body.layer('reproductive', male !== 0 && layerOn.organs); body.layer('female', male === 0 && layerOn.organs);
  $$('[data-layer]').forEach(b => b.setAttribute('aria-pressed', String(layerOn[b.dataset.layer])));
}
const SYNONYMS = { 'lungs?|airways?|breathing': 'airways', 'testicles?|testes|balls': 'testes', 'womb': 'uterus', 'ovar(y|ies)': 'ovaries', 'guts?|bowels?|intestines?|stomach and intestines': 'gut',
  'bones?|skeleton|joints?': 'bones', 'muscles?': 'muscles', 'blood': 'blood', 'eyes?': 'eyes', 'teeth|tooth|mouth|gums?': 'mouth', 'nerves?': 'nerves', 'brain': 'brain',
  'veins?|arter(y|ies)|vessels?|blood vessels': 'vessels', 'gall ?bladder|bile': 'biliary', 'bladder|urinary': 'urinary', 'adrenals?': 'adrenals', 'pituitary': 'pituitary', 'parathyroids?': 'parathyroid', 'thyroid': 'thyroid', 'liver': 'liver', 'kidneys?': 'kidneys', 'heart': 'heart', 'pancreas': 'pancreas', 'prostate': 'prostate', 'skin': 'skin', 'ears?': 'ears', 'spleen': 'spleen' };
function buildSearch() {
  const opts = [...Object.values(REGIONS).map(r => r.label), ...body.parts.map(p => p.name)];
  $('#part-list').innerHTML = [...new Set(opts)].sort().map(n => `<option value="${esc(n)}"></option>`).join('');
  $('#find').addEventListener('change', e => {
    const v = e.target.value.trim().toLowerCase(); if (!v) return;
    const syn = Object.entries(SYNONYMS).find(([k]) => new RegExp(`^(${k})$`).test(v))?.[1];
    const r = Object.entries(REGIONS).find(([id, R0]) => id === syn || R0.label.toLowerCase() === v)
      || (!body.parts.some(p => p.name.toLowerCase().includes(v)) && Object.entries(REGIONS).find(([, R0]) => R0.label.toLowerCase().includes(v)));
    const wb = new RegExp(`\\b${v.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b`, 'i');
    const p = body.parts.find(p => p.name.toLowerCase() === v) || body.parts.find(p => wb.test(p.name)) || body.parts.find(p => p.name.toLowerCase().includes(v));
    if (!r && !p) { sel = null; render(); $('#detail').innerHTML = `<h3>No match for “${esc(e.target.value)}”</h3><p class="muted">Try a plain name such as femur, prostate, retina or kidney.</p>`; return; }
    if (r) choose({ type: 'region', id: r[0] }, true);
    else if (p) { // make sure its layer is visible
      const layer = Object.entries(LAYERS).find(([, l]) => l.includes(p.sys))?.[0];
      if (layer && !layerOn[layer]) { layerOn[layer] = true; applyLayers(); }
      if (p.sys === 'female' && val('sex') !== 0) body.layer('female', true);
      choose({ type: 'part', id: p.id }, true);
    }
    e.target.blur();
  });
}
async function boot() {
  liquidGlass('.nav', { blur: 9, saturation: 160 });
  $$('[data-tab]').forEach(b => b.addEventListener('click', () => showTab(b.dataset.tab)));
  addEventListener('hashchange', () => showTab(location.hash.slice(1)));
  showTab(location.hash.slice(1) || 'body');
  try {
    const js = await Promise.all(ORGANS.map(o => fetch(`data/organs/${o}.json`).then(r => { if (!r.ok) throw new Error(o); return r.json(); })));
    ORGANS.forEach((o, i) => { M[o] = js[i]; });
    scheduleNextTest();
  } catch (e) { $('#summary').textContent = 'Model files not found: serve the web folder over http'; return; }
  buildInputs();
  $('#demos').innerHTML = DEMOS.map(([t], i) => `<button class="demo" data-i="${i}" aria-pressed="false">${esc(t)}</button>`).join('');
  $$('.demo').forEach(b => b.addEventListener('click', () => {
    S = { ...DEMOS[+b.dataset.i][1] }; for (const k in U) U[k] = 0; syncInputs();
    $$('.demo').forEach(d => d.setAttribute('aria-pressed', String(d === b))); render();
  }));
  // report import: paste text or open a text-based PDF; nothing leaves the browser
  const dlg = $('#import');
  $('#import-open').addEventListener('click', () => { $('#import-msg').textContent = ''; dlg.showModal(); });
  $('#import-close').addEventListener('click', () => dlg.close());
  const apply = async text => {
    try { await loadReader(); } catch (e) { console.warn('learned reader unavailable, using patterns', e); }
    const { values, units } = parseReport(text, FIELDS);
    const keys = Object.keys(values).filter(k => FIELDS[k]);
    if (!keys.length) { $('#import-msg').textContent = 'No test values recognised. If this is a scanned PDF (a photo), type the values in instead.'; return; }
    for (const k of keys) { S[k] = typeof values[k] === 'string' ? values[k] : values[k]; if (units[k] != null) U[k] = units[k]; }
    syncInputs(); $$('.demo').forEach(d => d.setAttribute('aria-pressed', 'false')); render(); dlg.close();
    const t = $('#toast'); t.textContent = `Read ${keys.length} values from your report: ${keys.map(k => FIELDS[k].label).slice(0, 8).join(', ')}${keys.length > 8 ? '…' : ''}. Please check them against the original.`; t.hidden = false;
    clearTimeout(t._h); t._h = setTimeout(() => { t.hidden = true; }, 9000);
  };
  $('#import-go').addEventListener('click', () => apply($('#import-text').value));
  $('#import-file').addEventListener('change', async e => {
    const f = e.target.files[0]; if (!f) return;
    $('#import-msg').textContent = 'Reading…';
    try { apply(f.type === 'application/pdf' || /\.pdf$/i.test(f.name) ? await pdfText(f) : await f.text()); }
    catch (err) { console.warn(err); $('#import-msg').textContent = 'Could not read that file.'; }
    e.target.value = '';
  });
  $('#clear').addEventListener('click', () => { S = {}; syncInputs(); $$('.demo').forEach(d => d.setAttribute('aria-pressed', 'false')); render(); });
  $$('[data-view]').forEach(b => b.addEventListener('click', () => {
    $$('[data-view]').forEach(x => x.setAttribute('aria-pressed', String(x === b))); body && body.view(b.dataset.view);
  }));
  $$('[data-layer]').forEach(b => b.addEventListener('click', () => { layerOn[b.dataset.layer] = !layerOn[b.dataset.layer]; applyLayers(); }));
  renderEvidence();
  initCare({ showTab });
  $('#next').addEventListener('click', e => { if (e.target.closest('[data-tab-go]')) { findNearby(CARE?.sev === 'emergency' ? 'emergency' : CARE?.specs.find(s => s.key !== 'emergency')?.key); } });
  initVoice({
    setValues(values) { // spoken values arrive in each test's default unit
      const ok = [], bad = [];
      for (const [k, v] of Object.entries(values)) {
        const f = FIELDS[k]; if (!f) continue;
        if (v < (f.min ?? 0) || (f.max != null && v > f.max)) { bad.push(k); continue; }
        S[k] = v; if (f.units) U[k] = 0; ok.push(k);
      }
      if (ok.length) { syncInputs(); $$('.demo').forEach(d => d.setAttribute('aria-pressed', 'false')); render(); }
      return { ok, bad };
    },
    labLevel: k => LAB.find(L => L.t.key === k)?.level || (val(k) != null ? 'na' : null),
    label: k => FIELDS[k]?.label || k,
    state: () => ({ LAB, REG, R, SCORES, CARE, assessed: ORGANS.filter(o => !R[o].missing).length }),
    regionLevel: r => REG[r]?.level || 'na',
    showTab, findNearby,
  });
  render();
  try {
    body = await initBody({ host: $('#scene'), labelsHost: $('#labels'), reduced, onPick: p => p ? choose({ type: 'part', id: p.id }, false) : null });
    for (const [r, R0] of Object.entries(REGIONS)) REGION_PARTS[r] = body.parts.filter(p => R0.match.some(m => typeof m === 'string' ? p.sys === m.slice(4) : m.test(p.name))).map(p => p.id);
    $('#part-count').textContent = body.parts.length.toLocaleString();
    buildSearch(); applyLayers();
    liquidGlass('.dock, .pill, .layers');
    render();
    // shareable demo link: ?demo=2 opens the second demo profile
    const dq = +new URLSearchParams(location.search).get('demo');
    if (dq > 0) document.querySelectorAll('.demo')[dq - 1]?.click();
  } catch (e) { console.warn('3D unavailable', e); $('#webgl-off').hidden = false; }
}
boot();

// Read a lab report (pasted text or a text-based PDF) into Organa's fields. Runs entirely in the
// browser: nothing is uploaded. Scanned (image-only) PDFs have no text layer and are not read.

import { readName, readerConfidence } from './reader.js';

// Fallback when the learned reader (reader.js) is unsure.
// field -> name patterns (checked in this order, so specific names come before general ones)
const SYN = [
  ['dbil', /\b(direct|conjugated) bilirubin|bilirubin[ ,(-]*(direct|conjugated)/],
  ['tbil', /\btotal bilirubin|bilirubin[ ,(-]*total|^\s*(serum )?bilirubin\b/],
  ['uacr', /albumin[ /-]*creatinine ratio|\bacr\b|micro ?albumin.{0,12}ratio|\buacr\b/],
  ['_skip', /free t3|\bft3\b|free psa|free testosterone|ck.?mb|absolute|\babs\b|a\/g ratio|globulin|ldl\s*\/\s*hdl|chol(esterol)?\s*\/\s*hdl|bun\s*\/\s*creat|^\s*mchc?\b|mean corpuscular h/],
  ['ft4', /\bfree t4\b|\bft4\b|free thyroxine/],
  ['t3', /\b(total )?t3\b(?!.*free)|triiodothyronine(?!.*free)/],
  ['t4', /\b(total )?t4\b|\bthyroxine\b/],
  ['tsh', /\btsh\b|thyroid stimulating/],
  ['hba1c', /hba1c|\ba1c\b|glycated h(a)?emoglobin|glyco ?s?ylated h(a)?emoglobin/],
  ['hb', /^\s*(h(a)?emoglobin|hgb|hb)\b/],
  ['wbc', /total (wbc|leu[ck]ocyte)|\bwbc\b|\btlc\b|white (blood )?cell/],
  ['plt', /platelet/],
  ['lymph', /^\s*lymphocytes?\b(?!.*abs)/],
  ['eos', /^\s*eosinophils?\b(?!.*abs)/],
  ['mcv', /\bmcv\b|mean corpuscular volume/],
  ['rdw', /\brdw\b/],
  ['glu2h', /(2 ?h(ou)?r?s?|120 ?min).{0,20}(ogtt|glucose tolerance|post.?glucose load)|ogtt.{0,20}(2 ?h|120)/],
  ['fglu', /fasting (blood |plasma )?(glucose|sugar)|\bfbs\b|\bfbg\b|\bfpg\b|glucose[ ,(-]*fasting/],
  ['ldl', /\bldl\b(?!.*(ratio|\/))/],
  ['hdl', /\bhdl\b(?!.*(ratio|\/))/],
  ['tg', /triglycerides?/],
  ['tchol', /total cholesterol|cholesterol[ ,(-]*total|^\s*(serum )?cholesterol\b/],
  ['alt', /\balt\b|sgpt|alanine (amino)?transferase/],
  ['ast', /\bast\b|sgot|aspartate (amino)?transferase/],
  ['alp', /alkaline phosphatase|\balp\b/],
  ['ggt', /\bggt\b|gamma.?glutamyl|\bg\.?g\.?t\.?p?\b/],
  ['tp', /total protein|protein[ ,(-]*total/],
  ['alb', /^\s*(serum )?albumin\b(?!.*(globulin|ratio|creatinine|urine))/],
  ['creat', /^\s*(serum )?creatinine\b(?!.*(ratio|urine|clearance))/],
  ['bun', /blood urea nitrogen|\bbun\b/],
  ['urea', /^\s*(blood |serum )?urea\b/],
  ['uric', /uric acid/],
  ['na', /\bsodium\b|^\s*na\+?\b/],
  ['k', /\bpotassium\b|^\s*k\+?\b/],
  ['ca', /^\s*(serum |total )?calcium\b(?!.*ion)/],
  ['phos', /phosph(orus|ate)/],
  ['pth', /\bpth\b|parathyroid hormone|parathormone/],
  ['vitd', /vitamin d|25.?oh|25.?hydroxy/],
  ['b12', /vitamin b ?12|cobalamin|\bb12\b/],
  ['ferritin', /ferritin/],
  ['crp', /\b(hs.?)?crp\b|c.?reactive protein/],
  ['testo', /^\s*(total )?testosterone\b(?!.*free)/],
  ['lh', /\blh\b|luteini[sz]ing/],
  ['fsh', /\bfsh\b|follicle.?stimulating/],
  ['prl', /prolactin/],
  ['cort', /cortisol/],
  ['psa', /\b(total )?psa\b(?!.*free)|prostate.?specific antigen(?!.*free)/],
  ['bnp', /nt.?pro.?bnp/],
  ['ck', /\bcpk\b(?!.*mb)|^\s*ck\b(?!.*mb)|creatine (phospho)?kinase(?!.*mb)/],
  ['lipase', /lipase/],
  ['amyl', /amylase/],
];
const NUM = /(?<![\w.])([<>]?\s*\d{1,3}(?:,\d{3})+(?:\.\d+)?|[<>]?\s*\d+(?:\.\d+)?)/;

function unitIndex(field, tail) {
  if (!field?.units) return 0;
  const t = tail.toLowerCase().replace(/μ|µ|mc(?=g)|u(?=mol|g\/)/g, 'µ');
  const i = field.units.findIndex(([u]) => t.startsWith(u.toLowerCase().replace(/μ/g, 'µ')) || new RegExp(`^\\s*${u.toLowerCase().replace(/[.*+?^${}()|[\]\\/]/g, '\\$&')}`).test(t));
  return i < 0 ? 0 : i;
}

export function parseReport(text, FIELDS) {
  const found = {}, units = {}, lines = text.replace(/\r/g, '').split(/\n/);
  const all = text.toLowerCase();
  const age = all.match(/\bage\s*[:/-]?\s*(\d{1,3})\b/) || all.match(/\b(\d{1,3})\s*(?:y|yrs?|years?)\s*[/,]\s*(?:m|f|male|female)\b/);
  if (age && +age[1] > 0 && +age[1] < 110) found.age = +age[1];
  const sex = all.match(/\b(?:sex|gender)\s*[:/-]?\s*(male|female|m|f)\b/) || all.match(/\b\d{1,3}\s*(?:y|yrs?|years?)\s*[/,]\s*(male|female|m|f)\b/);
  if (sex) found.sex = sex[1][0] === 'm' ? '1' : '0';
  const take = (key, rest) => {
    const n = rest.match(NUM); if (!n) return false;
    let v = parseFloat(n[1].replace(/[<>\s,]/g, ''));
    const tail = rest.slice(n.index + n[0].length).trim();
    if (!Number.isFinite(v)) return false;
    // common Indian report conventions
    if (key === 'plt') { if (v > 5000) v /= 1000; else if (/lakh/.test(tail) || (v < 10 && !/10\^?3|k\//.test(tail))) v *= 100; }
    if (key === 'wbc' && v > 500) v /= 1000;
    if (key === 'bun') { if (found.urea == null) found.urea = +(v * 2.14).toFixed(1); return true; }
    found[key] = v; units[key] = unitIndex(FIELDS[key], tail);
    return true;
  };
  const conf = readerConfidence();
  for (const raw of lines) {
    const line = raw.toLowerCase().trim();
    if (!line || line.length > 160) continue;
    // learned reader: the name is everything before the first value ("(25-OH)", "(FBS)" are not values)
    const blank = line.replace(/\([^)]*\)/g, m => ' '.repeat(m.length));
    const NUMG = new RegExp(NUM.source, 'g'); let mm, r = null;
    while ((mm = NUMG.exec(blank))) {
      const name = line.slice(0, mm.index);
      if ((name.match(/[a-z\u0900-\u097f]/g) || []).length < 2) continue; // "S.G.O.T." counts
      if (/^(?:st|nd|rd|th)\b/.test(blank.slice(mm.index + mm[0].length))) continue; // "TSH 3rd Gen"
      r = readName(name); if (r) r.rest = blank.slice(mm.index);
      // safety rule: other ratios share 'creatinine ratio' with urine ACR, so ACR must say what it is
      if (r && r.key === 'uacr' && !/alb|acr|micro/.test(name)) r = { key: 'skip', p: 1 };
      break;
    }
    if (r && r.key !== 'skip' && r.p >= conf) { if (found[r.key] == null && (r.key !== 'bun' || found.urea == null)) take(r.key, r.rest); continue; }
    if (r && r.key === 'skip' && r.p >= conf) continue;
    for (const [key, rx] of SYN) {
      const m = line.match(rx); if (!m) continue;
      if (key.startsWith('_') || found[key] != null) break;
      take(key, line.slice(m.index + m[0].length).replace(/\([^)]*\)/g, ' '));
      break;
    }
  }
  return { values: found, units };
}

let pdfjs = null;
export async function pdfText(file) {
  if (!pdfjs) {
    pdfjs = await import('./lib/pdfjs/pdf.min.mjs');
    pdfjs.GlobalWorkerOptions.workerSrc = new URL('./lib/pdfjs/pdf.worker.min.mjs', import.meta.url).href;
  }
  const doc = await pdfjs.getDocument({ data: await file.arrayBuffer() }).promise;
  let out = '';
  for (let i = 1; i <= Math.min(doc.numPages, 20); i++) {
    const page = await doc.getPage(i), tc = await page.getTextContent();
    // rebuild lines from text items by their y position
    const rows = new Map();
    for (const it of tc.items) { const y = Math.round(it.transform[5]); (rows.get(y) || rows.set(y, []).get(y)).push(it); }
    out += [...rows.entries()].sort((a, b) => b[0] - a[0]).map(([, its]) => its.sort((a, b) => a.transform[4] - b.transform[4]).map(t => t.str).join(' ')).join('\n') + '\n';
  }
  return out;
}

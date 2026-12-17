// Learned report-line reader: which test does this printed name mean?
// Character n-grams (2-4, inside words, sublinear TF-IDF) -> multinomial logistic regression over
// 49 tests + "skip", trained by tools/train_reader.py. Character n-grams are why it copes with
// "S.Creat", "Cholesterol HDL" and OCR damage like "Creatlnine". Weights are int8 (~300 KB).

let RD = null;
export async function loadReader() {
  if (RD) return RD;
  const j = await fetch('data/reader.json').then(r => r.json());
  const bytes = Uint8Array.from(atob(j.w), c => c.charCodeAt(0));
  const w = new Int8Array(bytes.buffer);
  RD = { ...j, w, index: new Map(j.vocab.map((g, i) => [g, i])), F: j.vocab.length };
  return RD;
}

// must match norm() in tools/train_reader.py
export function norm(s) {
  s = s.toLowerCase();
  s = s.replace(/\b(?:[a-z]\.\s?){2,}(?:[a-z]\b\.?)?/g, m => m.replace(/[.\s]/g, '') + ' ');
  s = s.replace(/[^0-9a-zऀ-ॿ%/+γ]+/g, ' ');
  return s.replace(/\s+/g, ' ').trim();
}
// sklearn's char_wb analyser: each word padded with spaces, n-grams inside it
function grams(s) {
  const out = [];
  for (const word of s.split(' ').filter(Boolean)) {
    const w = ` ${word} `, L = [...w];
    for (let n = 2; n <= 4; n++) {
      let off = 0;
      out.push(L.slice(off, off + n).join(''));
      while (off + n < L.length) { off++; out.push(L.slice(off, off + n).join('')); }
      if (off === 0) break; // a short word is counted once, as sklearn does
    }
  }
  return out;
}

export function readName(name) {
  if (!RD) return null;
  const tf = new Map();
  for (const g of grams(norm(name))) { const i = RD.index.get(g); if (i != null) tf.set(i, (tf.get(i) || 0) + 1); }
  if (!tf.size) return { key: 'skip', p: 0 };
  let nrm = 0; const x = [];
  for (const [i, c] of tf) { const v = (1 + Math.log(c)) * RD.idf[i]; x.push([i, v]); nrm += v * v; }
  nrm = Math.sqrt(nrm);
  const z = RD.classes.map((_, k) => { let s = RD.intercept[k]; const base = k * RD.F; for (const [i, v] of x) s += RD.w[base + i] * RD.scale[k] * v / nrm; return s; });
  const mx = Math.max(...z), e = z.map(v => Math.exp(v - mx)), se = e.reduce((a, b) => a + b, 0);
  let best = 0; for (let k = 1; k < z.length; k++) if (z[k] > z[best]) best = k;
  return { key: RD.classes[best], p: e[best] / se };
}
export const readerConfidence = () => RD?.hybrid_conf ?? 0.6;

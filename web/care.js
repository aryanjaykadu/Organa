// Organa care: turns the report into (1) how soon to see a doctor, (2) which kind of doctor,
// and (3) hospitals, clinics and specialists near the user, from OpenStreetMap.
// The triage is rule-based: critical-value limits adapted from common hospital-laboratory
// critical-value lists, the NICE NG136 threshold for severe hypertension and KDIGO eGFR stages.
// It is not a validated triage tool and not a diagnosis.

const $ = (s, r = document) => r.querySelector(s), $$ = (s, r = document) => [...r.querySelectorAll(s)];
const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const fmt = v => Math.abs(v) >= 100 ? Math.round(v).toString() : Math.abs(v) >= 10 ? (+v.toFixed(1)).toString() : (+v.toFixed(2)).toString();

export const SEV = ['none', 'routine', 'soon', 'urgent', 'emergency'];
const RK = Object.fromEntries(SEV.map((s, i) => [s, i]));
const maxSev = (a, b) => (RK[b] ?? 0) > (RK[a] ?? 0) ? b : a;

export const SEV_INFO = {
  emergency: { title: 'Possible emergency', when: 'Now', text: 'One or more values are at a level hospital labs treat as critical. Call 108 (ambulance) or 112, or go to the nearest emergency department. Do not drive yourself.' },
  urgent: { title: 'See a doctor within 24–48 hours', when: 'Within 1–2 days', text: 'Some values are far outside the usual range. Book a visit now rather than waiting for a routine appointment. If you feel unwell, go today.' },
  soon: { title: 'See a specialist within 1–2 weeks', when: 'Within 1–2 weeks', text: 'Some results are clearly outside the usual range or flagged by a model. A doctor should look at them soon.' },
  routine: { title: 'Discuss at your next routine visit', when: 'Within 1–3 months', text: 'Some results are borderline. Mention them at your next check-up; no need to rush.' },
  none: { title: 'Nothing to follow up', when: 'Yearly check-up', text: 'Everything entered is within the usual range. Keep up regular check-ups.' },
  empty: { title: 'Enter a report first', when: '', text: 'Pick a demo or enter values on the Body tab. This page then says how soon to see a doctor, which kind, and where.' },
};

// osm: values of the OpenStreetMap tag healthcare:speciality; re: matched against the place name
export const SPECS = {
  emergency: { label: 'Emergency department', plain: 'any hospital with a 24-hour emergency department', osm: ['emergency'], re: /emergency|trauma|casualty/i },
  cardio: { label: 'Cardiologist', plain: 'heart specialist', osm: ['cardiology', 'cardiac_surgery', 'cardiothoracic_surgery', 'vascular_surgery'], re: /cardi|heart|hriday|hrudaya/i },
  gastro: { label: 'Gastroenterologist / hepatologist', plain: 'stomach and liver specialist', osm: ['gastroenterology', 'hepatology'], re: /gastro|liver|hepat|digestive/i },
  nephro: { label: 'Nephrologist', plain: 'kidney specialist', osm: ['nephrology', 'dialysis'], re: /nephro|kidney|renal|dialysis/i },
  endo: { label: 'Endocrinologist / diabetologist', plain: 'diabetes, thyroid and hormone specialist', osm: ['endocrinology', 'diabetology'], re: /diabet|endocrin|thyroid|hormone|sugar/i },
  ortho: { label: 'Orthopaedist', plain: 'bone and joint specialist', osm: ['orthopaedics', 'orthopedics', 'rheumatology'], re: /ortho|bone|joint|spine|fracture/i },
  pulmo: { label: 'Pulmonologist', plain: 'chest and lung specialist', osm: ['pulmonology', 'pneumology', 'tuberculosis'], re: /chest|pulmo|lung|respir|tuberculosis|\btb\b/i },
  ent: { label: 'ENT specialist', plain: 'ear, nose and throat specialist', osm: ['otolaryngology', 'otorhinolaryngology', 'audiology'], re: /\bE\.?N\.?T\b|otolaryn|\bear\b|hearing/i },
  dental: { label: 'Dentist', plain: 'teeth and gums', osm: ['dentistry', 'orthodontics', 'periodontics'], re: /dental|dentist|\bteeth\b|tooth|dant/i },
  haem: { label: 'Haematologist', plain: 'blood specialist', osm: ['haematology', 'hematology'], re: /haemat|hemat/i },
  uro: { label: 'Urologist', plain: 'urinary tract and prostate specialist', osm: ['urology', 'andrology'], re: /urolog|\buro\b|prostate/i },
  gyn: { label: 'Gynaecologist', plain: "women's health specialist", osm: ['gynaecology', 'gynecology', 'obstetrics'], re: /gyn|women|maternity|obstet|mother|prasuti/i },
  eye: { label: 'Eye specialist', plain: 'ophthalmologist', osm: ['ophthalmology'], re: /\beye|netra|nethra|ophthal|vision/i },
  derm: { label: 'Dermatologist', plain: 'skin specialist', osm: ['dermatology'], re: /derma|\bskin\b/i },
  neuro: { label: 'Neurologist', plain: 'brain and nerve specialist', osm: ['neurology', 'neurosurgery'], re: /neuro|brain/i },
  gp: { label: 'General physician', plain: 'family doctor or physician; the first stop for most results', osm: ['general', 'family_medicine', 'internal', 'general_practice'], re: /clinic|physician|family|general|polyclinic|dispensary|PHC|health cent/i },
};

const REGION_SPEC = { heart: 'cardio', vessels: 'cardio', blood: 'gp', liver: 'gastro', biliary: 'gastro', pancreas: 'endo', kidneys: 'nephro', urinary: 'uro',
  thyroid: 'endo', parathyroid: 'endo', adrenals: 'endo', pituitary: 'endo', testes: 'endo', prostate: 'uro', penis: 'uro', ovaries: 'gyn', uterus: 'gyn',
  bones: 'ortho', muscles: 'gp', brain: 'neuro', nerves: 'neuro', eyes: 'eye', airways: 'pulmo', gut: 'gastro', spleen: 'haem', mouth: 'dental', skin: 'derm', thymus: 'gp', pineal: 'gp', ears: 'ent' };
const MODEL_SPEC = { heart: 'cardio', liver: 'gastro', fattyliver: 'gastro', fibrosis: 'gastro', kidney: 'nephro', pancreas: 'endo', thyroid: 'endo', bones: 'ortho', lungs: 'pulmo', gallbladder: 'gastro', hearing: 'ent', gums: 'dental' };
// tests whose usual first stop differs from the organ they reflect
const LAB_SPEC = { hb: 'gp', wbc: 'gp', plt: 'gp', lymph: 'gp', eos: 'gp', rdw: 'gp', mcv: 'gp', vitd: 'gp', b12: 'gp', ferritin: 'gp', crp: 'gp', uric: 'gp', ck: 'gp', na: 'gp', k: 'nephro',
  tchol: 'gp', ldl: 'gp', hdl: 'gp', tg: 'gp', lipase: 'gastro', amyl: 'gastro', psa: 'uro', fglu: 'endo', hba1c: 'endo', glu2h: 'endo' };

// Critical values (canonical units). em = emergency, ur = see a doctor within 1–2 days.
const CRITICAL = [
  { k: 'k', name: 'Potassium', unit: 'mmol/L', em: v => v >= 6.5 || v < 2.5, ur: v => v >= 6.0 || v < 3.0, spec: 'nephro', why: 'can disturb the heart rhythm' },
  { k: 'na', name: 'Sodium', unit: 'mmol/L', em: v => v < 120 || v > 160, ur: v => v < 125 || v > 155, spec: 'gp', why: 'can cause confusion, falls or seizures' },
  { k: 'fglu', name: 'Glucose', unit: 'mg/dL', em: v => v >= 500 || v < 40, ur: v => v >= 300 || v < 54, spec: 'endo', why: 'very high or very low blood sugar' },
  { k: 'hb', name: 'Haemoglobin', unit: 'g/dL', em: v => v < 6, ur: v => v < 8, spec: 'haem', why: 'severe anaemia' },
  { k: 'plt', name: 'Platelets', unit: '×10³/µL', em: v => v < 20, ur: v => v < 50 || v > 1000, spec: 'haem', why: 'risk of bleeding or clotting' },
  { k: 'wbc', name: 'White cells', unit: '×10³/µL', em: v => v < 1 || v > 100, ur: v => v < 2 || v > 30, spec: 'haem', why: 'possible severe infection or blood disorder' },
  { k: 'ca', name: 'Calcium', unit: 'mg/dL', em: v => v >= 14 || v < 6.5, ur: v => v >= 12 || v < 7.5, spec: 'endo', why: 'can affect the heart, muscles and brain' },
  { k: 'alt', name: 'ALT', unit: 'U/L', em: () => false, ur: v => v >= 500, spec: 'gastro', why: 'possible acute liver injury' },
  { k: 'ast', name: 'AST', unit: 'U/L', em: () => false, ur: v => v >= 500, spec: 'gastro', why: 'possible acute liver injury' },
  { k: 'tbil', name: 'Bilirubin', unit: 'mg/dL', em: () => false, ur: v => v >= 5, spec: 'gastro', why: 'marked jaundice' },
  { k: 'ck', name: 'Creatine kinase', unit: 'U/L', em: () => false, ur: v => v >= 5000, spec: 'gp', why: 'muscle breakdown that can harm the kidneys' },
];

/* ------------------------------------------------------------ triage */
// ctx: { LAB, SCORES, R, levelOf, NAMES, pct, cv, val }
export function triage(ctx) {
  const { LAB, SCORES, R, levelOf, NAMES, pct, cv, val } = ctx;
  const specs = {}, alerts = [];
  let sev = 'none', any = LAB.length > 0 || Object.values(R).some(r => !r.missing);
  const add = (s, lv, reason, region) => {
    const e = (specs[s] ||= { key: s, sev: 'none', reasons: [], regions: [] });
    e.sev = maxSev(e.sev, lv); sev = maxSev(sev, lv);
    if (reason && !e.reasons.includes(reason)) e.reasons.push(reason);
    if (region && !e.regions.includes(region)) e.regions.push(region);
  };
  for (const c of CRITICAL) {
    const v = cv(c.k); if (v == null) continue;
    const lv = c.em(v) ? 'emergency' : c.ur(v) ? 'urgent' : null; if (!lv) continue;
    alerts.push({ sev: lv, text: `${c.name} ${fmt(v)} ${c.unit}: ${c.why}.` });
    add(lv === 'emergency' ? 'emergency' : c.spec, lv, `${c.name} ${fmt(v)} ${c.unit} (critical)`);
    if (lv === 'emergency') add(c.spec, 'urgent', `${c.name} ${fmt(v)} ${c.unit}`);
  }
  const sbp = val('sbp'), dbp = val('dbp');
  if ((sbp ?? 0) >= 180 || (dbp ?? 0) >= 120) {
    any = true;
    alerts.push({ sev: 'urgent', text: `Blood pressure ${sbp ?? '—'}/${dbp ?? '—'} mmHg is in the severe range. If you also have chest pain, breathlessness, a severe headache, confusion or weakness, this is an emergency: call 108.` });
    add('cardio', 'urgent', `BP ${sbp ?? '—'}/${dbp ?? '—'} (severe)`, 'heart');
  }
  if (val('cp') === 1) {
    any = true;
    const ecg = val('stt') === 1;
    alerts.push({ sev: ecg ? 'urgent' : 'soon', text: `Typical angina${ecg ? ' with an ECG ST-T change' : ''}. If chest pain comes at rest or lasts more than 15 minutes, call 108 now.` });
    add('cardio', ecg ? 'urgent' : 'soon', `Typical chest pain${ecg ? ' + ECG change' : ''}`, 'heart');
  }
  if (SCORES.egfr) {
    const g = parseFloat(SCORES.egfr.value);
    if (g < 15) { alerts.push({ sev: 'urgent', text: `eGFR ${Math.round(g)}: kidney function is very low (stage G5).` }); add('nephro', 'urgent', `eGFR ${Math.round(g)} (G5)`, 'kidneys'); }
  }
  // everything outside or at the edge of its range
  for (const L of LAB) {
    if (L.level !== 'mid' && L.level !== 'high') continue;
    const region = (L.t.direct || []).find(r => r !== 'gonads') || (L.t.direct || [])[0];
    const s = LAB_SPEC[L.t.key] || (region === 'gonads' ? (val('sex') === 0 ? 'gyn' : 'endo') : REGION_SPEC[region]) || 'gp';
    add(s, L.level === 'high' ? 'soon' : 'routine', `${L.t.label} ${fmt(L.v)}${L.dir < 0 ? ' ↓' : L.dir > 0 ? ' ↑' : ''}`, region);
  }
  for (const [o, r] of Object.entries(R)) {
    if (r.missing) continue; const l = levelOf(r); if (l === 'low') continue;
    add(MODEL_SPEC[o], l === 'high' ? 'soon' : 'routine', `${NAMES[o]} model ${pct(r.p)}`, null);
  }
  for (const s of Object.values(SCORES)) {
    if (!s || !s.region || (s.level !== 'mid' && s.level !== 'high')) continue;
    add(REGION_SPEC[s.region] || 'gp', s.level === 'high' ? 'soon' : 'routine', `${s.label.split(' (')[0]} ${s.value.split(' ')[0]}`, s.region);
  }
  if (SCORES.bmi && SCORES.bmi.level === 'high') add('gp', 'routine', `BMI ${SCORES.bmi.value}`, null);
  const list = Object.values(specs).sort((a, b) => RK[b.sev] - RK[a.sev] || (a.key === 'emergency' ? -1 : b.key === 'emergency' ? 1 : 0) || b.reasons.length - a.reasons.length);
  alerts.sort((a, b) => RK[b.sev] - RK[a.sev]);
  return { sev: any ? sev : 'empty', specs: list, alerts };
}

/* ------------------------------------------------------------ rendering */
let T = { sev: 'empty', specs: [], alerts: [] }, api = null;
const SEV_LEVEL = { emergency: 'high', urgent: 'high', soon: 'mid', routine: 'mid', none: 'low', empty: 'na' };

export function nextStepHTML(t) {
  const I = SEV_INFO[t.sev];
  if (t.sev === 'empty') return `<p class="muted">Enter values or pick a demo to see how soon to see a doctor, and which kind.</p>`;
  const who = t.specs.filter(s => s.key !== 'emergency').slice(0, 3).map(s => SPECS[s.key].label);
  return `<div class="nx" data-level="${SEV_LEVEL[t.sev]}" data-sev="${t.sev}"><b>${esc(I.title)}</b>
    ${who.length ? `<small>Suggested: ${esc(who.join(', '))}</small>` : ''}
    ${t.sev === 'emergency' ? `<a class="call" href="tel:108">Call 108</a>` : ''}</div>
    <button class="chip chip--accent" data-tab-go="care" type="button">Find ${t.sev === 'emergency' ? 'the nearest emergency department' : who.length ? 'these doctors nearby' : 'a doctor nearby'} →</button>`;
}

export function renderCare(t) {
  T = t;
  const I = SEV_INFO[t.sev], el = $('#care-sev'); if (!el) return;
  el.dataset.level = SEV_LEVEL[t.sev]; el.dataset.sev = t.sev;
  el.innerHTML = `<div class="sev__head"><span class="sev__when">${esc(I.when || '—')}</span><h2>${esc(I.title)}</h2></div><p>${esc(I.text)}</p>
    ${t.alerts.length ? `<ul class="alerts">${t.alerts.map(a => `<li data-level="${SEV_LEVEL[a.sev]}">${esc(a.text)}</li>`).join('')}</ul>` : ''}
    ${t.sev === 'emergency' || t.sev === 'urgent' ? `<div class="row"><a class="call" href="tel:108">Call 108 · ambulance</a><a class="call call--2" href="tel:112">Call 112 · emergency</a></div>` : ''}`;
  const specs = t.specs.length ? t.specs : t.sev === 'none' ? [{ key: 'gp', sev: 'none', reasons: ['Yearly check-up'], regions: [] }] : [];
  $('#care-specs').innerHTML = !specs.length ? `<p class="muted">Nothing to suggest yet.</p>` : specs.map(s => `
    <article class="spec" data-level="${SEV_LEVEL[s.sev]}">
      <div><h3>${esc(SPECS[s.key].label)}</h3><small>${esc(SPECS[s.key].plain)}</small></div>
      <span class="spec__when">${esc(SEV_INFO[s.sev].when)}</span>
      <p class="spec__why">${esc(s.reasons.slice(0, 5).join(' · '))}${s.reasons.length > 5 ? ` · +${s.reasons.length - 5} more` : ''}</p>
      <button class="chip" data-find="${s.key}" aria-pressed="${filter === s.key}" type="button">Find nearby</button>
    </article>`).join('');
  $$('[data-find]', $('#care-specs')).forEach(b => b.addEventListener('click', () => findNearby(b.dataset.find)));
  renderFilters();
  if (places.length) renderPlaces();
}

/* ------------------------------------------------------------ nearby care (OpenStreetMap) */
let Lf = null, map = null, layer = null, here = null, places = [], filter = null, busy = false;
// public Overpass instances, asked two at a time; any one can be down or rate-limited
const OVERPASS = [['https://overpass-api.de/api/interpreter', 'https://maps.mail.ru/osm/tools/overpass/api/interpreter'], ['https://overpass.private.coffee/api/interpreter', 'https://overpass.kumi.systems/api/interpreter']];
const round = x => Math.round(x * 100) / 100; // ~1 km: coarse on purpose
const km = (a, b) => { const R = 6371, r = Math.PI / 180, dLa = (b.lat - a.lat) * r, dLo = (b.lon - a.lon) * r; const h = Math.sin(dLa / 2) ** 2 + Math.cos(a.lat * r) * Math.cos(b.lat * r) * Math.sin(dLo / 2) ** 2; return 2 * R * Math.asin(Math.sqrt(h)); };
const msg = t => { const m = $('#care-msg'); if (m) m.textContent = t; };

export function initCare(a) {
  api = a;
  $('#care-locate')?.addEventListener('click', locate);
  $('#care-q')?.addEventListener('submit', e => { e.preventDefault(); const q = $('#care-place').value.trim(); if (q) geocode(q); });
}
export async function careShown() {
  if (!map) await ensureMap(); else map.invalidateSize();
}
async function ensureMap() {
  if (map) return;
  try {
    Lf = await import('./lib/leaflet/leaflet-src.esm.js');
    map = Lf.map($('#care-map'), { zoomControl: true, attributionControl: true }).setView([20.6, 78.9], 4);
    Lf.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors' }).addTo(map);
    layer = Lf.layerGroup().addTo(map);
    setTimeout(() => map.invalidateSize(), 50);
  } catch (e) { console.warn('map unavailable', e); $('#care-map').innerHTML = `<p class="muted">The map could not load (offline?). The list below still works.</p>`; }
}

export function findNearby(spec) {
  filter = spec || null;
  if (api) api.showTab('care');
  if (!here) { msg('Choose “Use my location” or type a city, area or PIN code to see places near you.'); renderFilters(); $$('[data-find]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.find === filter))); return; }
  renderFilters(); renderPlaces();
}
function locate() {
  if (!navigator.geolocation) { msg('This browser cannot share a location. Type a city or PIN code instead.'); return; }
  msg('Asking your browser for your location…');
  navigator.geolocation.getCurrentPosition(
    p => setHere(round(p.coords.latitude), round(p.coords.longitude), 'your location (rounded to about 1 km)'),
    e => msg(e.code === 1 ? 'Location permission was declined. Type a city, area or PIN code instead.' : 'Could not get your location. Type a city, area or PIN code instead.'),
    { enableHighAccuracy: false, timeout: 12000, maximumAge: 600000 });
}
async function geocode(q) {
  msg(`Looking up “${q}”…`);
  try {
    const r = await fetch(`https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=${encodeURIComponent(q)}`, { headers: { 'Accept-Language': 'en' } });
    const j = await r.json();
    if (!j.length) { msg(`No place called “${q}” found. Try a bigger town or a PIN code.`); return; }
    setHere(round(+j[0].lat), round(+j[0].lon), j[0].display_name.split(',').slice(0, 3).join(','));
  } catch (e) { msg('Place search failed (offline?). Try again.'); }
}
export function hasLocation() { return !!here; }
async function setHere(lat, lon, label) {
  here = { lat, lon, label };
  await ensureMap();
  if (map) map.setView([lat, lon], 13);
  await search();
}
async function overpassAt(url, q) {
  const r = await fetch(url, { method: 'POST', body: 'data=' + encodeURIComponent(q), headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, signal: AbortSignal.timeout(20000) });
  if (!r.ok) throw new Error(url + ' ' + r.status);
  const j = await r.json(); // errors come back as 200 with an error/remark field
  if (!Array.isArray(j.elements) || j.error || /error/i.test(j.remark || '')) throw new Error(url + ' ' + (j.error || j.remark || 'bad reply'));
  return j.elements;
}
async function overpass(radius) {
  const { lat, lon } = here;
  const q = `[out:json][timeout:25];(nwr(around:${radius},${lat},${lon})["amenity"~"^(hospital|clinic|doctors|dentist)$"];nwr(around:${radius},${lat},${lon})["healthcare"~"^(hospital|clinic|doctor|dentist|centre)$"];);out center tags 400;`;
  let err;
  for (const pair of OVERPASS) {
    try { return await Promise.any(pair.map(u => overpassAt(u, q))); } catch (e) { err = e; }
  }
  throw err;
}
// fallback when every Overpass instance fails: Nominatim category search in a box around the point
async function nominatimPlaces() {
  const { lat, lon } = here, d = 0.07; // ~8 km
  const out = [];
  for (const what of ['hospital', 'clinic', 'doctors', 'dentist']) {
    try {
      const r = await fetch(`https://nominatim.openstreetmap.org/search?format=jsonv2&q=${what}&viewbox=${lon - d},${lat + d},${lon + d},${lat - d}&bounded=1&limit=40&extratags=1`, { signal: AbortSignal.timeout(15000) });
      for (const x of await r.json()) out.push({ type: x.osm_type, id: x.osm_id, lat: +x.lat, lon: +x.lon, tags: { name: x.name, amenity: x.type, ...(x.extratags || {}) } });
    } catch (e) { /* keep what we have */ }
    await new Promise(res => setTimeout(res, 1100)); // Nominatim policy: at most 1 request per second
  }
  if (!out.length) throw new Error('nominatim: nothing');
  return out;
}
async function search() {
  if (busy) return; busy = true;
  msg(`Searching OpenStreetMap near ${here.label}…`);
  try {
    let els;
    try {
      els = await overpass(5000);
      if (els.filter(e => e.tags?.name).length < 12) els = await overpass(15000);
    } catch (e) { console.warn('Overpass unavailable, using Nominatim', e); msg(`Map-data servers are busy; trying a second OpenStreetMap service near ${here.label}…`); els = await nominatimPlaces(); }
    const seen = new Set();
    places = els.map(e => {
      const t = e.tags || {}, lat = e.lat ?? e.center?.lat, lon = e.lon ?? e.center?.lon, name = t.name || t['name:en'];
      if (!name || lat == null) return null;
      const key = name.toLowerCase() + Math.round(lat * 1e3) + Math.round(lon * 1e3); if (seen.has(key)) return null; seen.add(key);
      const kind = t.amenity || t.healthcare;
      return { id: e.type + e.id, name, kind, lat, lon, dist: km(here, { lat, lon }),
        specs: (t['healthcare:speciality'] || '').toLowerCase().split(/[;,]/).map(s => s.trim()).filter(Boolean),
        emergency: t.emergency, phone: t.phone || t['contact:phone'] || t['contact:mobile'], web: t.website || t['contact:website'],
        addr: [t['addr:housenumber'], t['addr:street'], t['addr:suburb'] || t['addr:city']].filter(Boolean).join(', '), hours: t.opening_hours };
    }).filter(Boolean);
    msg(places.length ? `${places.length} hospitals, clinics and doctors within ${Math.ceil(Math.max(...places.map(p => p.dist)))} km of ${here.label}. Listings come from OpenStreetMap volunteers and can be out of date: call ahead.`
      : `OpenStreetMap lists no named hospitals or clinics near ${here.label}. Try a nearby town.`);
    renderFilters(); renderPlaces();
  } catch (e) { console.warn(e); msg('OpenStreetMap search failed (offline or busy). Try again in a minute.'); }
  busy = false;
}
// how well a place fits the doctor we are looking for: 3 = named or tagged for it, 1 = a hospital that may have it
function fit(p, key) {
  if (!key) return p.kind === 'hospital' ? 1 : 0;
  const S = SPECS[key];
  if (key === 'emergency') return p.kind === 'hospital' ? (p.emergency === 'yes' ? 3 : p.emergency === 'no' ? 0 : 2) : 0;
  if (key === 'dental' && p.kind === 'dentist') return 3;
  if (p.specs.some(s => S.osm.includes(s)) || S.re.test(p.name)) return 3;
  if (key === 'gp' && (p.kind === 'doctors' || p.kind === 'doctor' || p.kind === 'clinic' || p.kind === 'centre')) return 2;
  if (p.kind === 'hospital') return 1;
  return 0;
}
function renderFilters() {
  const el = $('#care-filters'); if (!el) return;
  const keys = [...new Set([...(T.sev === 'emergency' || T.sev === 'urgent' ? ['emergency'] : []), ...T.specs.map(s => s.key), 'gp'])];
  el.innerHTML = `<span class="muted">Show:</span>` + [['', 'All places'], ...keys.map(k => [k, SPECS[k].label])].map(([k, l]) => `<button class="chip" data-filter="${k}" aria-pressed="${(filter || '') === k}" type="button">${esc(l)}</button>`).join('');
  $$('[data-filter]', el).forEach(b => b.addEventListener('click', () => { filter = b.dataset.filter || null; renderFilters(); renderPlaces(); $$('[data-find]').forEach(x => x.setAttribute('aria-pressed', String(x.dataset.find === filter))); }));
}
const KIND = { hospital: 'Hospital', clinic: 'Clinic', doctors: 'Doctor', doctor: 'Doctor', dentist: 'Dentist', centre: 'Health centre' };
function renderPlaces() {
  const list = $('#care-list'); if (!list) return;
  const ranked = places.map(p => ({ ...p, fit: fit(p, filter) }))
    .filter(p => !filter || filter === 'gp' || p.fit > 0)
    .sort((a, b) => a.dist / (1 + a.fit) - b.dist / (1 + b.fit)).slice(0, 30);
  const label = filter ? SPECS[filter].label : null;
  list.innerHTML = !ranked.length ? `<li class="muted">${places.length ? `No place nearby is tagged for ${esc(label)}. Large hospitals usually have one: try “All places”.` : ''}</li>` : ranked.map((p, i) => `
    <li data-fit="${p.fit}" data-id="${p.id}">
      <span class="pn">${i + 1}</span>
      <div><b>${esc(p.name)}</b>
        <small>${esc(KIND[p.kind] || 'Health facility')} · ${p.dist < 1 ? Math.round(p.dist * 1000) + ' m' : p.dist.toFixed(1) + ' km'}${p.emergency === 'yes' ? ' · 24 h emergency' : ''}${p.fit === 3 && label ? ` · matches ${esc(label)}` : p.fit === 1 && filter && filter !== 'emergency' ? ' · hospital, may have this department' : ''}</small>
        ${p.addr ? `<small>${esc(p.addr)}</small>` : ''}
        <span class="row">${p.phone ? `<a class="chip" href="tel:${esc(p.phone.split(/[;,]/)[0].replace(/\s+/g, ''))}">Call</a>` : ''}<a class="chip" target="_blank" rel="noopener" href="https://www.google.com/maps/dir/?api=1&destination=${p.lat},${p.lon}">Directions</a>${p.web ? `<a class="chip" target="_blank" rel="noopener" href="${esc(/^https?:/.test(p.web) ? p.web : 'https://' + p.web)}">Website</a>` : ''}</span>
      </div></li>`).join('');
  if (!map || !Lf) return;
  layer.clearLayers();
  Lf.circleMarker([here.lat, here.lon], { radius: 8, color: '#64D2FF', weight: 3, fillOpacity: .5 }).addTo(layer).bindTooltip(here.label.startsWith('your') ? 'You (approx.)' : here.label);
  const pts = [[here.lat, here.lon]];
  ranked.forEach((p, i) => {
    const c = p.fit >= 3 ? '#30D158' : p.fit >= 1 ? '#0A84FF' : '#8E8E98';
    Lf.circleMarker([p.lat, p.lon], { radius: 7, color: c, weight: 2, fillColor: c, fillOpacity: .75 }).addTo(layer)
      .bindPopup(`<b>${i + 1}. ${esc(p.name)}</b><br>${esc(KIND[p.kind] || '')} · ${p.dist.toFixed(1)} km${p.phone ? `<br><a href="tel:${esc(p.phone.split(/[;,]/)[0].replace(/\s+/g, ''))}">${esc(p.phone.split(/[;,]/)[0])}</a>` : ''}`);
    if (i < 10) pts.push([p.lat, p.lon]);
  });
  if (pts.length > 1) map.fitBounds(pts, { padding: [30, 30], maxZoom: 15 });
  $$('li[data-id]', list).forEach(li => li.addEventListener('click', e => {
    if (e.target.closest('a')) return;
    const p = ranked.find(x => x.id === li.dataset.id); if (p) map.setView([p.lat, p.lon], 16);
  }));
}
export function currentTriage() { return T; }

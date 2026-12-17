// Export the web app's data tables to JSON for the Android app, so both apps share one source of truth.
// Usage: node tools/export_mobile_assets.mjs
// Writes android/app/src/main/assets/{tests,report_syn,voice,i18n,demos}.json and copies the organ models.
import { readFileSync, writeFileSync, mkdirSync, copyFileSync, readdirSync, rmSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { tmpdir } from 'node:os';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const WEB = join(ROOT, 'web');
const OUT = join(ROOT, 'android', 'app', 'src', 'main', 'assets');
mkdirSync(join(OUT, 'organs'), { recursive: true });

// Load a web module with extra exports appended (the originals stay untouched).
const TMP = join(tmpdir(), 'organa-export-' + process.pid);
mkdirSync(TMP, { recursive: true });
async function load(file, extra = '') {
  for (const f of ['i18n.js', 'labs.js', 'reader.js']) copyFileSync(join(WEB, f), join(TMP, f));
  const p = join(TMP, 'x_' + file);
  writeFileSync(p, readFileSync(join(WEB, file), 'utf8') + '\n' + extra);
  return import(pathToFileURL(p).href);
}
globalThis.window = {}; globalThis.document = {};

const write = (name, obj) => { writeFileSync(join(OUT, name), JSON.stringify(obj)); console.log('wrote', name); };

// 1. tests and groups
const labs = await load('labs.js');
write('tests.json', {
  groups: labs.LAB_GROUPS,
  tests: labs.TESTS.map(t => Object.fromEntries(Object.entries(t).filter(([, v]) => typeof v !== 'function'))),
  regions: Object.fromEntries(Object.entries(labs.REGIONS).map(([k, r]) => [k, { label: r.label, checkedBy: r.checkedBy }])),
});

// 2. report-reading name patterns
const rep = await load('report-import.js', 'export { SYN, NUM };');
write('report_syn.json', { syn: rep.SYN.map(([k, rx]) => [k, rx.source]), num: rep.NUM.source });

// 3. voice vocabulary and intents
const v = await load('voice.js', 'export { VOCAB, INTENTS, YEARS, KILO, POINT, BY, CHILLU };');
write('voice.json', {
  vocab: v.VOCAB, years: v.YEARS, kilo: v.KILO, point: v.POINT.source, by: v.BY.source, chillu: v.CHILLU,
  intents: Object.fromEntries(Object.entries(v.INTENTS).map(([k, d]) => [k, { re: d.re.source, nat: d.nat }])),
});

// 4. spoken reply templates in 12 languages
const i = await load('i18n.js', 'export { L, ORG, SPC };');
write('i18n.json', { langs: i.LANGS, regionOrgan: i.REGION_ORGAN, org: i.ORG, spc: i.SPC, L: i.L });

// 5. demo profiles (illustrative values, not real patients)
const app = readFileSync(join(WEB, 'app.js'), 'utf8');
const demoSrc = app.slice(app.indexOf('const DEMOS = ['), app.indexOf('];', app.indexOf('const DEMOS = [')) + 2);
write('demos.json', new Function(demoSrc.replace('const DEMOS =', 'return'))());

// 6. organ models
for (const f of readdirSync(join(WEB, 'data', 'organs'))) copyFileSync(join(WEB, 'data', 'organs', f), join(OUT, 'organs', f));
console.log('copied organ models');
rmSync(TMP, { recursive: true, force: true });
// learned models for the phone (built by tools/train_nbt.py and tools/train_reader.py)
for (const f of ['nbt.json', 'reader.json']) copyFileSync(join(WEB, 'data', f), join(OUT, f));
console.log('copied nbt.json, reader.json');

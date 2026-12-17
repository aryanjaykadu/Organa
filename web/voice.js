// Organa voice: two-way voice in 12 Indian languages.
//   in:  browser speech recognition (Web Speech API) -> transcript -> test values or a question
//   out: fixed, reviewable sentence templates (i18n.js) -> browser speech synthesis
// Test names are matched across scripts by a "consonant skeleton": the nine Brahmi-derived Unicode
// blocks share one layout, so any of them maps onto Devanagari, and English loanwords such as
// "sugar" (शुगर, சுகர், ಶುಗರ್, ഷുഗർ …) reduce to the same skeleton S-K-R.
import { LANGS, REGION_ORGAN, t, organWord, specWord, statusWord, listSep } from './i18n.js';

const $ = (s, r = document) => r.querySelector(s);
const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

/* ------------------------------------------------------------ script normalisation */
const CHILLU = { 'ൺ': 'ण', 'ൻ': 'न', 'ർ': 'र', 'ൽ': 'ल', 'ൾ': 'ळ', 'ൿ': 'क', 'ৎ': 'त' };
export function toDeva(s) {
  return s.replace(/[‌‍]/g, '').replace(/\u0D31\u0D4D\u0D31/g, '\u0D1F').replace(/[ൺ-ൿৎ]/g, c => CHILLU[c])
    .replace(/[ঀ-ൿ]/g, ch => String.fromCodePoint(0x0900 + (ch.codePointAt(0) - 0x0900) % 0x80));
}
// all Indic digit sets (and Arabic-Indic) -> ASCII
export function digits(s) {
  return s.replace(/[०-९০-৯੦-੯૦-૯୦-୯௦-௯౦-౯೦-೯൦-൯]/g, d => String((d.codePointAt(0) - 0x0966) % 0x80 % 16))
    .replace(/[٠-٩]/g, d => String(d.codePointAt(0) - 0x0660)).replace(/[۰-۹]/g, d => String(d.codePointAt(0) - 0x06F0))
    .replace(/٫/g, '.');
}
const CLS = {};
[[0x15, 0x18, 'K'], [0x19, 0x19, 'N'], [0x1A, 0x1D, 'C'], [0x1E, 0x1E, 'N'], [0x1F, 0x22, 'T'], [0x23, 0x23, 'N'], [0x24, 0x27, 'T'], [0x28, 0x29, 'N'],
  [0x2A, 0x2D, 'P'], [0x2E, 0x2E, 'M'], [0x2F, 0x2F, 'Y'], [0x30, 0x31, 'R'], [0x32, 0x34, 'L'], [0x35, 0x35, 'P'], [0x36, 0x38, 'S'], [0x39, 0x39, 'H'],
  [0x58, 0x5A, 'K'], [0x5B, 0x5B, 'C'], [0x5C, 0x5D, 'R'], [0x5E, 0x5E, 'P'], [0x5F, 0x5F, 'Y']].forEach(([a, b, c]) => { for (let o = a; o <= b; o++) CLS[o] = c; });
export function skel(s) {
  let out = '', prevVirama = false;
  for (const ch of toDeva(s.normalize('NFC'))) {
    const o = ch.codePointAt(0) - 0x0900;
    if (o === 0x4D) { prevVirama = true; continue; }
    const c = CLS[o];
    if (c) { if (!(prevVirama && out.endsWith(c))) out += c; prevVirama = false; }
  }
  return out;
}

/* ------------------------------------------------------------ vocabulary */
// en: Latin phrases; dv: Devanagari spellings matched by skeleton in every Brahmi script; nat: exact words in any script
const VOCAB = {
  fglu: { en: ['sugar', 'fasting sugar', 'fasting glucose', 'glucose', 'blood sugar', 'fbs', 'fasting blood sugar'], dv: ['शुगर', 'ब्लड शुगर', 'फास्टिंग शुगर', 'ग्लूकोज', 'शक्कर', 'शर्करा', 'साखर'], nat: ['சர்க்கரை', 'చక్కెర', 'ಸಕ್ಕರೆ', 'പഞ്ചസാര', 'চিনি', 'ખાંડ', 'شوگر', 'شکر'] },
  glu2h: { en: ['pp sugar', 'ppbs', 'post meal sugar', 'post prandial sugar', 'ogtt'], dv: ['पीपी शुगर'] },
  hba1c: { en: ['hba1c', 'a1c', 'hb a1c', 'glycated hemoglobin', 'glycosylated hemoglobin'] },
  hb: { en: ['hemoglobin', 'haemoglobin', 'hb', 'hgb'], dv: ['हीमोग्लोबिन', 'हिमोग्लोबिन'], nat: ['ہیموگلوبن'] },
  bp: { en: ['bp', 'blood pressure', 'pressure'], dv: ['ब्लड प्रेशर', 'प्रेशर', 'रक्तचाप', 'रक्त दाब'], nat: ['बीपी', 'বিপি', 'பிபி', 'బీపీ', 'బిపి', 'ಬಿಪಿ', 'ബിപി', 'ਬੀਪੀ', 'બીપી', 'ବିପି', 'بی پی', 'بلڈ پریشر'] },
  age: { en: ['age'], nat: ['उम्र', 'उमर', 'आयु', 'वय', 'বয়স', 'வயது', 'వయస్సు', 'వయసు', 'ವಯಸ್ಸು', 'വയസ്സ്', 'ਉਮਰ', 'ઉંમર', 'ବୟସ', 'عمر'] },
  weight: { en: ['weight'], dv: ['वजन', 'वज़न'], nat: ['ওজন', 'எடை', 'బరువు', 'ತೂಕ', 'ഭാരം', 'ਭਾਰ', 'ଓଜନ', 'وزن'] },
  height: { en: ['height'], nat: ['लंबाई', 'ऊंचाई', 'उंची', 'উচ্চতা', 'உயரம்', 'ఎత్తు', 'ಎತ್ತರ', 'ഉയരം', 'ਕੱਦ', 'ઊંચાઈ', 'ଉଚ୍ଚତା', 'قد'] },
  tchol: { en: ['cholesterol', 'total cholesterol'], dv: ['कोलेस्ट्रॉल', 'कोलेस्ट्रोल', 'कोलेस्टेरॉल'], nat: ['کولیسٹرول'] },
  ldl: { en: ['ldl', 'bad cholesterol'], dv: ['एलडीएल'] },
  hdl: { en: ['hdl', 'good cholesterol'], dv: ['एचडीएल'] },
  tg: { en: ['triglycerides', 'triglyceride', 'tg'], dv: ['ट्राइग्लिसराइड', 'ट्राइग्लिसराइड्स'] },
  alt: { en: ['alt', 'sgpt'], dv: ['एसजीपीटी'] },
  ast: { en: ['ast', 'sgot'], dv: ['एसजीओटी'] },
  alp: { en: ['alp', 'alkaline phosphatase'] },
  ggt: { en: ['ggt', 'gamma gt'] },
  tbil: { en: ['bilirubin', 'total bilirubin'], dv: ['बिलीरुबिन'] },
  alb: { en: ['albumin'], dv: ['एल्ब्यूमिन', 'एल्बुमिन'] },
  creat: { en: ['creatinine', 'serum creatinine'], dv: ['क्रिएटिनिन', 'क्रियेटिनिन'], nat: ['کریٹینن'] },
  urea: { en: ['urea', 'blood urea', 'bun'], nat: ['यूरिया', 'ইউরিয়া', 'யூரியா', 'యూరియా', 'ಯೂರಿಯಾ', 'യൂറിയ', 'ਯੂਰੀਆ', 'યુરિયા', 'ୟୁରିଆ', 'یوریا'] },
  uric: { en: ['uric acid'], dv: ['यूरिक एसिड'] },
  na: { en: ['sodium'], dv: ['सोडियम'] },
  k: { en: ['potassium'], dv: ['पोटैशियम', 'पोटेशियम', 'पोटाशियम'] },
  ca: { en: ['calcium'], dv: ['कैल्शियम', 'कैल्सियम'] },
  tsh: { en: ['tsh'], dv: ['टीएसएच'] },
  vitd: { en: ['vitamin d', 'vit d', 'vitamin d3'], dv: ['विटामिन डी'] },
  b12: { en: ['b12', 'vitamin b12'] },
  plt: { en: ['platelets', 'platelet', 'platelet count'], dv: ['प्लेटलेट', 'प्लेटलेट्स', 'प्लेटलेट काउंट'] },
  wbc: { en: ['wbc', 'white cells', 'white blood cells', 'tlc', 'total count'] },
  crp: { en: ['crp'], dv: ['सीआरपी'] },
  ferritin: { en: ['ferritin'], dv: ['फेरिटिन'] },
  psa: { en: ['psa'] },
  ck: { en: ['ck', 'cpk', 'creatine kinase'] },
  bnp: { en: ['bnp', 'nt probnp', 'ntprobnp', 'nt pro bnp'] },
};
const EN = new Map(), SK = new Map(), NAT = new Map();
for (const [k, v] of Object.entries(VOCAB)) {
  (v.en || []).forEach(p => EN.set(p, k));
  (v.dv || []).forEach(p => { const s = skel(p.replace(/\s+/g, '')); if (s.length >= 3) SK.set(s, k); });
  (v.nat || []).forEach(p => NAT.set(p, k));
}
const YEARS = ['years', 'year', 'yrs', 'साल', 'वर्ष', 'বছর', 'ஆண்டு', 'வயது', 'ఏళ్ళు', 'సంవత్సరాలు', 'ವರ್ಷ', 'വയസ്സ്', 'ਸਾਲ', 'વર્ષ', 'ବର୍ଷ', 'سال'];
const KILO = ['kg', 'kgs', 'kilo', 'kilos', 'kilogram', 'किलो', 'किलोग्राम', 'কেজি', 'கிலோ', 'కిలో', 'ಕೆಜಿ', 'ಕಿಲೋ', 'കിലോ', 'ਕਿਲੋ', 'ਕਿੱਲੋ', 'કિલો', 'କିଲୋ', 'کلو'];
const POINT = /(\d)\s*(?:point|dot|दशमलव|पॉइंट|प्वाइंट|দশমিক|পয়েন্ট|புள்ளி|పాయింట్|ಪಾಯಿಂಟ್|ദശാംശം|പോയിന്റ്|ਦਸ਼ਮਲਵ|ਪੁਆਇੰਟ|દશાંશ|પોઇન્ટ|ଦଶମିକ|پوائنٹ|اعشاریہ)\s*(\d)/gi;
const BY = /^(by|over|upon|बाय|ओवर|बटा|বাই|பை|బై|ಬೈ|ബൈ|ਬਾਈ|બાય|ବାଇ|بائے|\/)$/i;

const INTENTS = {
  emergency: { re: /emergenc|ambulance|chest pain|can'?t breathe/i, nat: ['आपातकाल', 'इमरजेंसी', 'एम्बुलेंस', 'आणीबाणी', 'জরুরি', 'ইমার্জেন্সি', 'அவசர', 'అత్యవసర', 'ತುರ್ತು', 'അടിയന്തര', 'ਐਮਰਜੈਂਸੀ', 'ઇમરજન્સી', 'ଜରୁରୀ', 'ایمرجنسی'] },
  doctor: { re: /doctor|hospital|clinic|specialist|nearby|near me/i, nat: ['डॉक्टर', 'डाक्टर', 'अस्पताल', 'दवाखाना', 'रुग्णालय', 'ডাক্তার', 'হাসপাতাল', 'மருத்துவர்', 'டாக்டர்', 'மருத்துவமனை', 'డాక్టర్', 'వైద్యుడు', 'ఆసుపత్రి', 'ವೈದ್ಯ', 'ಡಾಕ್ಟರ್', 'ಆಸ್ಪತ್ರೆ', 'ഡോക്ടർ', 'ആശുപത്രി', 'ਡਾਕਟਰ', 'ਹਸਪਤਾਲ', 'ડૉક્ટર', 'ડોક્ટર', 'હોસ્પિટલ', 'ଡାକ୍ତର', 'ହସ୍ପିଟାଲ', 'ڈاکٹر', 'ہسپتال'] },
  heart: { re: /\bheart\b/i, nat: ['दिल', 'हृदय', 'हार्ट', 'হৃদয়', 'হার্ট', 'இதயம்', 'గుండె', 'ಹೃದಯ', 'ഹൃദയം', 'ਦਿਲ', 'હૃદય', 'ହୃଦୟ', 'دل'] },
  liver: { re: /\bliver\b/i, nat: ['लिवर', 'लिव्हर', 'जिगर', 'यकृत', 'যকৃৎ', 'লিভার', 'கல்லீரல்', 'లివర్', 'కాలేయం', 'ಯಕೃತ್ತು', 'ಲಿವರ್', 'കരൾ', 'ਜਿਗਰ', 'લીવર', 'યકૃત', 'ଯକୃତ', 'جگر'] },
  kidneys: { re: /\bkidney/i, nat: ['किडनी', 'गुर्दा', 'गुर्दे', 'मूत्रपिंड', 'কিডনি', 'சிறுநீரக', 'కిడ్నీ', 'మూత్రపిండ', 'ಮೂತ್ರಪಿಂಡ', 'ಕಿಡ್ನಿ', 'വൃക്ക', 'ਗੁਰਦ', 'કિડની', 'ବୃକକ', 'گرد'] },
  thyroid: { re: /\bthyroid/i, nat: ['थायराइड', 'थायरॉइड', 'थायरॉईड', 'থাইরয়েড', 'தைராய்டு', 'థైరాయిడ్', 'ಥೈರಾಯ್ಡ್', 'തൈറോയ്ഡ്', 'ਥਾਇਰਾਇਡ', 'થાઇરોઇડ', 'ଥାଇରଏଡ୍', 'تھائیرائیڈ'] },
  summary: { re: /summar|report|result|how am i|status|overall/i, nat: ['सारांश', 'रिपोर्ट', 'नतीजा', 'रिज़ल्ट', 'निकाल', 'সারাংশ', 'রিপোর্ট', 'சுருக்கம்', 'அறிக்கை', 'ரிப்போர்ட்', 'సారాంశం', 'రిపోర్ట్', 'ಸಾರಾಂಶ', 'ರಿಪೋರ್ಟ್', 'ವರದಿ', 'സംഗ്രഹം', 'റിപ്പോർട്ട്', 'ਸਾਰ', 'ਰਿਪੋਰਟ', 'સારાંશ', 'રિપોર્ટ', 'ସାରାଂଶ', 'ରିପୋର୍ଟ', 'خلاصہ', 'رپورٹ'] },
};
const ORGAN_REGION = { heart: 'heart', liver: 'liver', kidneys: 'kidneys', thyroid: 'thyroid' };

/* ------------------------------------------------------------ parsing */
const isNum = w => /^\d+(?:\.\d+)?$/.test(w);
export function parse(text) {
  const clean = digits(text.normalize('NFC')).replace(POINT, '$1.$2').replace(/(\d),(\d{3})\b/g, '$1$2')
    .replace(/(\d+(?:\.\d+)?)\s*\/\s*(\d+)/g, '$1 / $2').replace(/[,;:=!?।॥،۔]/g, ' ').replace(/(\d)\.(?!\d)/g, '$1 ');
  const toks = clean.split(/\s+/).filter(Boolean).map(w => w.replace(/^[("'“”‘’]+|[)"'“”‘’.]+$/g, '')).filter(Boolean);
  const low = toks.map(w => w.toLowerCase().replace(/-/g, ' '));
  const found = {}, said = {};
  const take = (k, v, phrase) => { if (found[k] == null) { found[k] = v; said[k] = phrase; } };
  for (let i = 0; i < toks.length; i++) {
    if (isNum(toks[i])) { // "45 years", "72 kg"
      const nx = low[i + 1];
      if (nx && YEARS.includes(nx)) take('age', +toks[i], `${toks[i]} ${toks[i + 1]}`);
      else if (nx && KILO.includes(nx)) take('weight', +toks[i], `${toks[i]} ${toks[i + 1]}`);
      continue;
    }
    let hit = null;
    for (let n = Math.min(4, toks.length - i); n >= 1 && !hit; n--) {
      const win = toks.slice(i, i + n); if (win.some(isNum)) continue;
      const en = low.slice(i, i + n).join(' '), nat = win.join(' ');
      const k = EN.get(en) || NAT.get(nat) || (/[ऀ-ൿ]/.test(nat) && (() => { const s = skel(win.join('')); return s.length >= 3 ? SK.get(s) || SK.get(s.replace(/C/g, 'S')) : null; /* Tamil ச is often 's' */ })())
        || (n === 1 && nat.length >= 3 && [...NAT.entries()].find(([w]) => w.length >= 3 && nat.startsWith(w))?.[1]);
      if (k) hit = { k, n, phrase: nat };
    }
    if (!hit) continue;
    const nums = [];
    for (let j = i + hit.n; j < Math.min(toks.length, i + hit.n + 5) && nums.length < 2; j++) {
      if (isNum(toks[j])) nums.push({ v: +toks[j], j });
      else if (nums.length === 1 && !BY.test(toks[j])) break;
      else if (nums.length === 0 && (EN.has(low[j]) || NAT.has(toks[j]))) break;
    }
    if (!nums.length) { i += hit.n - 1; continue; }
    if (hit.k === 'bp') {
      const [a, b] = nums;
      take('sbp', a.v, `${hit.phrase} ${a.v}${b && b.v < a.v ? '/' + b.v : ''}`);
      if (b && b.v < a.v) take('dbp', b.v, '');
      i = (b && b.v < a.v ? b.j : a.j);
    } else { take(hit.k, nums[0].v, `${hit.phrase} ${nums[0].v}`); i = nums[0].j; }
  }
  const intents = Object.entries(INTENTS).filter(([, d]) => d.re.test(clean) || d.nat.some(w => clean.includes(w))).map(([k]) => k);
  return { values: found, said, intents };
}

/* ------------------------------------------------------------ UI + speech */
let api, lang = 'en-IN', rec = null, listening = false, voices = [];
const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
const synth = window.speechSynthesis;

function log(who, text, extra = '') {
  const el = $('#voice-log'), p = document.createElement('p');
  p.className = 'vmsg vmsg--' + who; p.dir = 'auto';
  p.innerHTML = `${esc(text)}${extra}`;
  el.append(p); el.scrollTop = el.scrollHeight;
  return p;
}
function voiceFor(code) {
  const base = code.split('-')[0];
  return voices.find(v => v.lang.replace('_', '-') === code) || voices.find(v => v.lang.replace('_', '-').split('-')[0] === base) || null;
}
function speak(text) {
  log('bot', text);
  if (!synth) return;
  synth.cancel();
  const u = new SpeechSynthesisUtterance(text), v = voiceFor(lang);
  u.lang = lang; if (v) u.voice = v; u.rate = 0.95;
  if (!v && lang !== 'en-IN') note(`No ${LANGS.find(l => l.code === lang).en} voice is installed on this device, so replies are shown as text. Edge, and Chrome on Android, include voices for most Indian languages.`);
  synth.speak(u);
}
function note(s) { $('#voice-note').textContent = s; }

function summaryLines() {
  const { LAB, REG, CARE, assessed } = api.state();
  if (!LAB.length && !assessed) return [t(lang, 'empty')];
  const out = [];
  const k = LAB.filter(L => L.level === 'mid' || L.level === 'high').length;
  out.push(t(lang, 'summary', { n: LAB.length, k }));
  const organs = [...new Set(Object.entries(REG).filter(([, e]) => e.level === 'high' || e.level === 'mid').sort((a, b) => (b[1].level === 'high') - (a[1].level === 'high')).map(([r]) => REGION_ORGAN[r]).filter(Boolean))];
  out.push(organs.length ? t(lang, 'attention', { list: organs.slice(0, 5).map(o => organWord(lang, o)).join(listSep(lang)) }) : t(lang, 'allclear'));
  if (CARE && CARE.sev !== 'empty') {
    out.push(t(lang, CARE.sev));
    const sp = CARE.specs.filter(s => s.key !== 'emergency').slice(0, 3).map(s => specWord(lang, s.key));
    if (sp.length && CARE.sev !== 'none') out.push(t(lang, 'see', { list: sp.join(listSep(lang)) }));
  }
  out.push(t(lang, 'disclaimer'));
  return out;
}

function handle(text) {
  if (!text.trim()) return;
  log('you', text);
  const { values, said, intents } = parse(text);
  const keys = Object.keys(values);
  if (keys.length) {
    const vals = { ...values };
    const { ok, bad } = api.setValues(vals);
    const parts = ok.filter(k => said[k]).map(k => { const lv = api.labLevel(k); return `${said[k]}${lv && lv !== 'na' ? ` (${statusWord(lang, lv)})` : ''}`; });
    if (parts.length) speak(t(lang, 'recorded', { list: parts.join(listSep(lang)) }));
    if (bad.length && !ok.length) speak(t(lang, 'noparse'));
    return;
  }
  if (intents.includes('emergency')) { speak(t(lang, 'emergency')); api.findNearby('emergency'); return; }
  const organ = intents.find(i => ORGAN_REGION[i]);
  if (organ) { speak(`${organWord(lang, REGION_ORGAN[ORGAN_REGION[organ]])}: ${statusWord(lang, api.regionLevel(ORGAN_REGION[organ]))}${{ 'hi-IN': '।', 'bn-IN': '।', 'pa-IN': '।', 'or-IN': '।', 'ur-IN': '۔' }[lang] || '.'}`); return; }
  if (intents.includes('doctor')) {
    const { CARE } = api.state();
    if (!CARE || CARE.sev === 'empty') { speak(t(lang, 'empty')); return; }
    const top = CARE.sev === 'emergency' ? 'emergency' : CARE.specs.find(s => s.key !== 'emergency')?.key || 'gp';
    speak([t(lang, CARE.sev), t(lang, 'nearby', { what: specWord(lang, top) })].join(' '));
    api.findNearby(top); return;
  }
  if (intents.includes('summary')) { speak(summaryLines().join(' ')); return; }
  speak(t(lang, 'noparse'));
}

function listen() {
  if (!SR) { note('Speech input is not available in this browser (use Chrome or Edge). You can type instead; replies are still spoken.'); $('#voice-text').focus(); return; }
  if (listening) { rec.stop(); return; }
  synth?.cancel();
  rec = new SR(); rec.lang = lang; rec.interimResults = true; rec.maxAlternatives = 1; rec.continuous = false;
  let live = null, final = '';
  rec.onstart = () => { listening = true; $('#voice-mic').setAttribute('aria-pressed', 'true'); live = log('you', '…'); live.classList.add('vmsg--live'); };
  rec.onresult = e => {
    let interim = ''; final = '';
    for (const r of e.results) (r.isFinal ? (final += r[0].transcript) : (interim += r[0].transcript));
    if (live) live.textContent = final || interim || '…';
  };
  rec.onerror = e => { note(e.error === 'not-allowed' ? 'Microphone permission was declined. You can type instead.' : e.error === 'no-speech' ? 'No speech heard. Tap the microphone and try again.' : e.error === 'language-not-supported' ? 'This browser cannot recognise that language yet. You can type instead.' : `Speech input error: ${e.error}.`); };
  rec.onend = () => {
    listening = false; $('#voice-mic').setAttribute('aria-pressed', 'false');
    if (live) live.remove(); live = null;
    if (final.trim()) handle(final);
  };
  rec.start();
}

export function initVoice(a) {
  api = a;
  const saved = localStorage.getItem('organa-lang'), nav = navigator.language;
  lang = LANGS.some(l => l.code === saved) ? saved : LANGS.find(l => l.code === nav)?.code || 'en-IN';
  const sel = $('#voice-lang');
  sel.innerHTML = LANGS.map(l => `<option value="${l.code}">${esc(l.name)}${l.name !== l.en ? ' (' + l.en + ')' : ''}</option>`).join('');
  sel.value = lang;
  const loadVoices = () => { voices = synth ? synth.getVoices() : []; };
  loadVoices(); synth?.addEventListener?.('voiceschanged', loadVoices);
  const panel = $('#voice'), open = $('#voice-open');
  let greeted = false;
  const toggle = show => {
    panel.hidden = !show; open.setAttribute('aria-expanded', String(show));
    if (show && !greeted) { greeted = true; log('bot', t(lang, 'greet')); }
    if (!show) { synth?.cancel(); if (listening) rec.stop(); }
  };
  open.addEventListener('click', () => toggle(panel.hidden));
  $('#voice-close').addEventListener('click', () => toggle(false));
  sel.addEventListener('change', () => { lang = sel.value; localStorage.setItem('organa-lang', lang); note(''); speak(t(lang, 'greet')); });
  $('#voice-mic').addEventListener('click', listen);
  $('#voice-form').addEventListener('submit', e => { e.preventDefault(); const i = $('#voice-text'); handle(i.value); i.value = ''; });
  $('#voice-summary').addEventListener('click', () => speak(summaryLines().join(' ')));
  $('#voice-stop').addEventListener('click', () => synth?.cancel());
  note(SR ? 'Speech is recognised by your browser’s speech service (Chrome and Edge send the audio to their cloud). Typing works too and stays on your device.' : 'Speech input needs Chrome or Edge; type instead. Replies are still spoken.');
}

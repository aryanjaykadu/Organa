// Organa lab layer: routine tests -> reference ranges -> the body parts they reflect.
// This is rule-based (published reference intervals and guideline cut-offs), NOT a trained model.
// Ranges are typical adult values; a lab's own printed range should always take precedence.

// ---------------------------------------------------------------- body regions
// match: tested against each 3D part's name (BodyParts3D) or its system (sys:xxx).
// checkedBy: how this region is normally examined, for parts no blood test reaches.
export const REGIONS = {
  heart:       { label: 'Heart', match: [/^Wall of|valve$|leaflet|cusp of|papillary muscle|^Coronary sinus$/], checkedBy: 'ECG, echocardiogram, stress test; blood: NT-proBNP, troponin.' },
  vessels:     { label: 'Arteries', match: [/aorta|artery|arteries|arterial|Pulmonary trunk|Celiac trunk|costocervical trunk|thyrocervical trunk|Brachiocephalic trunk/i], checkedBy: 'Blood pressure, lipid profile, pulse exam; Doppler ultrasound or angiography when needed.' },
  blood:       { label: 'Blood', match: [/^(Ascending aorta|Arch of aorta|Descending thoracic aorta|Abdominal aorta|Superior vena cava|Inferior vena cava|Pulmonary trunk)$/, /^Spleen$/], checkedBy: 'Complete blood count (CBC). Blood cells are made in the bone marrow; the 3D view marks the great vessels and spleen.' },
  liver:       { label: 'Liver', match: [/Hepatovenous segment|Caudate lobe of liver/], checkedBy: 'Liver function tests, ultrasound, FibroScan.' },
  biliary:     { label: 'Gallbladder & bile ducts', match: [/Gallbladder|hepatic duct|Cystic duct|biliary tree|duct of caudate/], checkedBy: 'Bilirubin, ALP, GGT; ultrasound.' },
  pancreas:    { label: 'Pancreas', match: [/^Pancreas$|^Pancreatic duct/], checkedBy: 'Glucose, HbA1c, lipase/amylase; CT or ultrasound.' },
  kidneys:     { label: 'Kidneys', match: [/^(Left|Right) kidney$/], checkedBy: 'Creatinine with eGFR, urine albumin; ultrasound.' },
  urinary:     { label: 'Ureters, bladder & urethra', match: [/ureter$|Urinary bladder|^Urethra$/], checkedBy: 'Urine routine, ultrasound, cystoscopy.' },
  thyroid:     { label: 'Thyroid', match: [/^Thyroid gland/], checkedBy: 'TSH, free T4; ultrasound for lumps.' },
  parathyroid: { label: 'Parathyroid glands', match: [/^Parathyroid/], checkedBy: 'Calcium and PTH.' },
  adrenals:    { label: 'Adrenal glands', match: [/adrenal gland/], checkedBy: 'Morning cortisol, sodium/potassium; CT.' },
  pituitary:   { label: 'Pituitary gland', match: [/^Pituitary gland$/], checkedBy: 'Hormones it controls (TSH, LH, FSH, prolactin, ACTH); MRI.' },
  testes:      { label: 'Testes', match: [/testis$|epididymis$/], checkedBy: 'Monthly self-exam for lumps; ultrasound; testosterone, LH, FSH; semen analysis for fertility.' },
  prostate:    { label: 'Prostate', match: [/^Prostate$|seminal vesicle/], checkedBy: 'PSA blood test and digital rectal exam (discuss screening with a doctor from about age 50, or 45 with family history).' },
  penis:       { label: 'Penis', match: [/penis|Corpus (cavernosum|spongiosum)/], checkedBy: 'Physical exam.' },
  ovaries:     { label: 'Ovaries', match: [/^(Left|Right) ovary/], checkedBy: 'Pelvic ultrasound; hormones (FSH, LH, estradiol, AMH) timed to the cycle.' },
  uterus:      { label: 'Uterus', match: [/^Uterus/], checkedBy: 'Pelvic exam, Pap/HPV test, ultrasound.' },
  bones:       { label: 'Bones & joints', match: ['sys:skeleton'], checkedBy: 'X-ray, DEXA bone-density scan; blood: calcium, ALP, vitamin D.' },
  muscles:     { label: 'Muscles', match: ['sys:muscles'], checkedBy: 'Strength exam; blood: CK for muscle damage.' },
  brain:       { label: 'Brain', match: ['sys:brain'], checkedBy: 'Neurological exam; CT or MRI. No routine blood test measures the brain directly.' },
  nerves:      { label: 'Nerves', match: ['sys:nerves'], checkedBy: 'Neurological exam, nerve-conduction studies; blood: B12, glucose.' },
  eyes:        { label: 'Eyes', match: [/eyeball|cornea|lens$|iris$|retina|sclera|choroid$|vitreous|corona ciliaris|lacrimal|eyelid|optic/i], checkedBy: 'Eye exam with a dilated retina check (yearly if you have diabetes).' },
  airways:     { label: 'Airways & lungs', match: ['sys:respiratory'], checkedBy: 'Spirometry, chest X-ray, oxygen saturation. No routine blood test measures the lungs directly.' },
  gut:         { label: 'Stomach & intestines', match: [/Stomach|Esophagus|Duodenum|jejunum|ileum|Ileocecal|colon|Rectum|Appendix|Cecum|anal sphincter|Mesentery|mesocolon|Taenia/], checkedBy: 'Endoscopy, colonoscopy, stool tests (colon screening from about age 45).' },
  spleen:      { label: 'Spleen', match: [/^Spleen$/], checkedBy: 'Exam, ultrasound; blood count (platelets).' },
  mouth:       { label: 'Mouth, teeth & glands', match: [/tooth|Gingiva|Tongue|^Lip$|sublingual gland|submandibular gland/], checkedBy: 'Dental exam every 6–12 months.' },
  skin:        { label: 'Skin', match: [/^Skin$/], checkedBy: 'Skin exam; see a doctor for a mole that changes.' },
  thymus:      { label: 'Thymus', match: [/thymus/], checkedBy: 'Imaging only when symptoms suggest it.' },
  pineal:      { label: 'Pineal gland', match: [/^Pineal body$/], checkedBy: 'Imaging only.' },
  ears:        { label: 'Ears', match: [/External ear/], checkedBy: 'Hearing test, otoscope exam.' },
};

// ---------------------------------------------------------------- tests
// r: reference range [lo, hi] (canonical unit), per sex if {m, f}. bands: explicit guideline cut-offs.
// direct: regions this test measures. affects: regions an abnormal value is linked to (shown, not coloured).
// units: [label, factor to canonical]. src: where the cut-offs come from.
const T = (key, label, unit, o) => ({ key, label, unit, ...o });
const REF = 'Typical adult reference interval (e.g. Mayo Clinic Laboratories); your lab’s range takes precedence';
export const TESTS = [
  // blood count
  T('hb', 'Haemoglobin', 'g/dL', { g: 'cbc', r: { m: [13, 17.5], f: [12, 15.5] }, units: [['g/dL', 1], ['g/L', 0.1]], direct: ['blood'], affects: ['kidneys', 'gut'], low: 'Anaemia: tiredness, breathlessness. Common causes: iron loss (gut, periods), kidney disease, B12 lack.', high: 'Can come with smoking, dehydration, lung disease or a bone-marrow condition.', src: 'WHO anaemia cut-offs (13 g/dL men, 12 g/dL women)' }),
  T('wbc', 'White cells (WBC)', '×10³/µL', { g: 'cbc', r: [4, 11], direct: ['blood'], low: 'Low white cells raise infection risk; causes include viral illness, medicines, bone-marrow problems.', high: 'Often infection or inflammation; very high counts need a doctor soon.', src: REF }),
  T('plt', 'Platelets', '×10³/µL', { g: 'cbc', r: [150, 400], direct: ['blood'], affects: ['spleen', 'liver'], low: 'Bleeding/bruising risk; causes include viral infection, enlarged spleen, liver scarring.', high: 'Often inflammation or iron deficiency; rarely a marrow condition.', src: REF }),
  T('lymph', 'Lymphocytes', '%', { g: 'cbc', r: [20, 40], direct: ['blood'], src: REF }),
  T('eos', 'Eosinophils', '%', { g: 'cbc', r: [1, 6], direct: ['blood'], affects: ['airways'], high: 'Raised with allergy, asthma and some parasite infections.', src: REF }),
  T('rdw', 'RDW (red-cell size spread)', '%', { g: 'cbc', r: [11.5, 14.5], direct: ['blood'], high: 'Mixed red-cell sizes: often early iron, B12 or folate deficiency.', src: REF }),
  T('mcv', 'MCV (red-cell size)', 'fL', { g: 'cbc', r: [80, 100], direct: ['blood'], low: 'Small red cells: usually iron deficiency or thalassaemia trait.', high: 'Large red cells: B12/folate lack, alcohol, thyroid or liver issues.', src: REF }),
  // sugar
  T('fglu', 'Fasting glucose', 'mg/dL', { g: 'sugar', units: [['mg/dL', 1], ['mmol/L', 18.016]], bands: [[0, 70, 'mid', 'low'], [70, 100, 'low', 'normal'], [100, 126, 'mid', 'prediabetes range'], [126, Infinity, 'high', 'diabetes range']], direct: ['pancreas'], affects: ['vessels', 'kidneys', 'eyes', 'nerves', 'heart'], high: 'High sugar over years damages small vessels: eyes, kidneys, nerves, heart.', low: 'Low sugar can cause shakiness and confusion.', src: 'American Diabetes Association Standards of Care 2024' }),
  T('hba1c', 'HbA1c', '%', { g: 'sugar', bands: [[0, 5.7, 'low', 'normal'], [5.7, 6.5, 'mid', 'prediabetes range'], [6.5, Infinity, 'high', 'diabetes range']], direct: ['pancreas'], affects: ['vessels', 'kidneys', 'eyes', 'nerves', 'heart'], high: 'Average sugar over ~3 months. Each 1% above target raises the risk to eyes, kidneys and nerves.', src: 'American Diabetes Association Standards of Care 2024' }),
  T('glu2h', '2-hour glucose (OGTT)', 'mg/dL', { g: 'sugar', units: [['mg/dL', 1], ['mmol/L', 18.016]], bands: [[0, 140, 'low', 'normal'], [140, 200, 'mid', 'impaired tolerance'], [200, Infinity, 'high', 'diabetes range']], direct: ['pancreas'], affects: ['vessels', 'kidneys', 'eyes', 'nerves'], high: 'Shows how well insulin clears a sugar load.', src: 'American Diabetes Association Standards of Care 2024' }),
  // lipids
  T('tchol', 'Total cholesterol', 'mg/dL', { g: 'lipid', units: [['mg/dL', 1], ['mmol/L', 38.67]], bands: [[0, 200, 'low', 'desirable'], [200, 240, 'mid', 'borderline high'], [240, Infinity, 'high', 'high']], direct: ['vessels'], affects: ['heart', 'brain'], high: 'Raises the chance of plaque in arteries (heart attack, stroke).', src: 'NCEP ATP III' }),
  T('ldl', 'LDL cholesterol', 'mg/dL', { g: 'lipid', units: [['mg/dL', 1], ['mmol/L', 38.67]], bands: [[0, 130, 'low', 'optimal / near optimal'], [130, 160, 'mid', 'borderline high'], [160, Infinity, 'high', 'high']], direct: ['vessels'], affects: ['heart', 'brain'], high: 'The main cholesterol that builds plaque in arteries.', src: 'NCEP ATP III (targets are lower if you already have heart disease or diabetes)' }),
  T('hdl', 'HDL cholesterol', 'mg/dL', { g: 'lipid', units: [['mg/dL', 1], ['mmol/L', 38.67]], r: { m: [40, Infinity], f: [50, Infinity] }, direct: ['vessels'], affects: ['heart'], low: 'Low “good” cholesterol adds to artery risk.', src: 'NCEP ATP III' }),
  T('tg', 'Triglycerides', 'mg/dL', { g: 'lipid', units: [['mg/dL', 1], ['mmol/L', 88.57]], bands: [[0, 150, 'low', 'normal'], [150, 200, 'mid', 'borderline high'], [200, 500, 'high', 'high'], [500, Infinity, 'high', 'very high: pancreatitis risk']], direct: ['vessels'], affects: ['pancreas', 'liver', 'heart'], high: 'Linked to fatty liver and artery risk; above 500 mg/dL can inflame the pancreas.', src: 'NCEP ATP III' }),
  // liver
  T('alt', 'ALT (SGPT)', 'U/L', { g: 'liver', r: [7, 56], direct: ['liver'], high: 'Liver cells are leaking this enzyme: fatty liver, hepatitis, alcohol or medicines are common causes.', src: REF }),
  T('ast', 'AST (SGOT)', 'U/L', { g: 'liver', r: [10, 40], direct: ['liver'], affects: ['muscles', 'heart'], high: 'Liver injury, but AST also comes from muscle and heart.', src: REF }),
  T('alp', 'Alkaline phosphatase', 'U/L', { g: 'liver', r: [44, 147], direct: ['liver', 'biliary'], affects: ['bones'], high: 'Comes from bile ducts and from growing or remodelling bone (normal in teenagers and pregnancy).', src: REF }),
  T('ggt', 'GGT', 'U/L', { g: 'liver', r: { m: [8, 61], f: [5, 36] }, direct: ['liver', 'biliary'], high: 'Bile-duct or alcohol-related liver stress; helps tell whether a high ALP is from liver or bone.', src: REF }),
  T('tbil', 'Total bilirubin', 'mg/dL', { g: 'liver', r: [0.1, 1.2], units: [['mg/dL', 1], ['µmol/L', 1 / 17.1]], direct: ['liver', 'biliary'], affects: ['blood'], high: 'Yellow pigment from old red cells, cleared by the liver into bile. High: jaundice from liver, bile-duct blockage, red-cell breakdown, or harmless Gilbert syndrome.', src: REF }),
  T('dbil', 'Direct bilirubin', 'mg/dL', { g: 'liver', r: [0, 0.3], units: [['mg/dL', 1], ['µmol/L', 1 / 17.1]], direct: ['biliary', 'liver'], high: 'Points to a liver or bile-flow problem rather than red-cell breakdown.', src: REF }),
  T('alb', 'Albumin', 'g/dL', { g: 'liver', r: [3.4, 5.4], units: [['g/dL', 1], ['g/L', 0.1]], direct: ['liver'], affects: ['kidneys'], low: 'Made by the liver; low with liver disease, poor nutrition, or protein loss through the kidneys.', src: REF }),
  T('tp', 'Total protein', 'g/dL', { g: 'liver', r: [6.0, 8.3], units: [['g/dL', 1], ['g/L', 0.1]], direct: [], affects: ['liver', 'kidneys', 'blood'], src: REF }),
  // kidney
  T('creat', 'Creatinine', 'mg/dL', { g: 'kidney', r: { m: [0.74, 1.35], f: [0.59, 1.04] }, units: [['mg/dL', 1], ['µmol/L', 1 / 88.42]], direct: ['kidneys'], affects: ['muscles'], high: 'Waste from muscle cleared by the kidneys; read it as eGFR, which adjusts for age and sex.', src: REF }),
  T('urea', 'Blood urea', 'mg/dL', { g: 'kidney', r: [15, 40], direct: ['kidneys'], high: 'Rises with reduced kidney function, dehydration or a high-protein diet.', src: REF + ' (urea, not BUN; BUN × 2.14 = urea)' }),
  T('uacr', 'Urine albumin/creatinine (ACR)', 'mg/g', { g: 'kidney', units: [['mg/g', 1], ['mg/mmol', 8.84]], bands: [[0, 30, 'low', 'A1 normal'], [30, 300, 'mid', 'A2 moderately increased'], [300, Infinity, 'high', 'A3 severely increased']], direct: ['kidneys'], affects: ['vessels', 'heart'], high: 'Protein leaking into urine: an early sign of kidney damage, often from diabetes or high BP.', src: 'KDIGO 2024 CKD guideline' }),
  T('uric', 'Uric acid', 'mg/dL', { g: 'kidney', r: { m: [3.4, 7.0], f: [2.4, 6.0] }, direct: [], affects: ['bones', 'kidneys'], high: 'Can crystallise in joints (gout) and kidneys (stones).', src: REF }),
  // electrolytes & minerals
  T('na', 'Sodium', 'mmol/L', { g: 'lytes', r: [135, 145], direct: [], affects: ['kidneys', 'adrenals', 'pituitary', 'brain'], low: 'Water balance problem; low sodium can cause confusion and falls.', high: 'Usually dehydration.', src: REF }),
  T('k', 'Potassium', 'mmol/L', { g: 'lytes', r: [3.5, 5.0], direct: [], affects: ['heart', 'kidneys', 'adrenals', 'muscles'], low: 'Can cause cramps, weakness and heart-rhythm problems.', high: 'Can disturb heart rhythm; often kidney-related or from medicines. Very high values need urgent care.', src: REF }),
  T('ca', 'Calcium', 'mg/dL', { g: 'lytes', r: [8.6, 10.3], units: [['mg/dL', 1], ['mmol/L', 4.008]], direct: ['parathyroid'], affects: ['bones', 'kidneys'], high: 'Most often an overactive parathyroid gland.', low: 'Low vitamin D, low albumin or underactive parathyroid.', src: REF }),
  T('phos', 'Phosphate', 'mg/dL', { g: 'lytes', r: [2.5, 4.5], direct: [], affects: ['bones', 'kidneys', 'parathyroid'], src: REF }),
  T('pth', 'Parathyroid hormone (PTH)', 'pg/mL', { g: 'lytes', r: [15, 65], direct: ['parathyroid'], affects: ['bones', 'kidneys'], high: 'High with an overactive gland or as a response to low vitamin D or kidney disease.', src: REF }),
  T('vitd', 'Vitamin D (25-OH)', 'ng/mL', { g: 'vit', units: [['ng/mL', 1], ['nmol/L', 1 / 2.496]], bands: [[0, 20, 'high', 'deficient'], [20, 30, 'mid', 'insufficient'], [30, 100, 'low', 'sufficient'], [100, Infinity, 'mid', 'higher than needed']], direct: [], affects: ['bones', 'muscles', 'parathyroid'], low: 'Weakens bones and muscles over time.', src: 'Endocrine Society 2011 guideline' }),
  T('b12', 'Vitamin B12', 'pg/mL', { g: 'vit', units: [['pg/mL', 1], ['pmol/L', 1.355]], bands: [[0, 200, 'high', 'deficient'], [200, 300, 'mid', 'borderline'], [300, Infinity, 'low', 'normal']], direct: [], affects: ['nerves', 'blood', 'gut', 'brain'], low: 'Causes anaemia and nerve damage (tingling, memory). Common with vegetarian diets and metformin.', src: 'Common clinical cut-offs (e.g. BMJ Best Practice)' }),
  T('ferritin', 'Ferritin', 'ng/mL', { g: 'vit', r: { m: [24, 336], f: [11, 307] }, direct: ['blood'], affects: ['gut', 'liver'], low: 'Iron stores are empty. In men and after menopause, a doctor should look for blood loss from the gut.', high: 'Inflammation, liver disease, or iron overload.', src: REF }),
  T('crp', 'CRP', 'mg/L', { g: 'vit', bands: [[0, 5, 'low', 'normal'], [5, 10, 'mid', 'mildly raised'], [10, Infinity, 'high', 'raised']], direct: [], affects: ['blood'], high: 'Non-specific sign of inflammation or infection somewhere in the body.', src: REF }),
  // thyroid
  T('tsh', 'TSH', 'mIU/L', { g: 'thyroid', r: [0.4, 4.0], direct: ['thyroid'], affects: ['pituitary', 'heart'], high: 'Underactive thyroid (the pituitary is pushing harder).', low: 'Overactive thyroid, or too much thyroxine.', src: REF }),
  T('ft4', 'Free T4', 'ng/dL', { g: 'thyroid', r: [0.8, 1.8], units: [['ng/dL', 1], ['pmol/L', 0.0777]], direct: ['thyroid'], src: REF }),
  T('t3', 'Total T3', 'nmol/L', { g: 'thyroid', r: [1.23, 3.07], units: [['ng/dL', 0.01536], ['nmol/L', 1]], direct: ['thyroid'], src: REF + ' (80–200 ng/dL)' }),
  T('t4', 'Total T4', 'nmol/L', { g: 'thyroid', r: [64, 154], units: [['µg/dL', 12.87], ['nmol/L', 1]], direct: ['thyroid'], src: REF + ' (5–12 µg/dL)' }),
  // hormones
  T('testo', 'Total testosterone', 'ng/dL', { g: 'horm', r: { m: [264, 916], f: [8, 60] }, units: [['ng/dL', 1], ['nmol/L', 28.84]], direct: ['gonads'], affects: ['pituitary', 'bones', 'muscles'], low: 'In men: low energy, libido and bone strength; check a repeat morning sample.', high: 'In women: can point to PCOS or an adrenal/ovarian source.', src: 'Men: CDC-harmonised range (Travison 2017, ages 19–39). Women: ' + REF }),
  T('lh', 'LH', 'IU/L', { g: 'horm', r: { m: [1.7, 8.6] }, direct: ['pituitary'], affects: ['gonads'], note: 'Women: depends on the cycle day, so no single range is used.', src: REF }),
  T('fsh', 'FSH', 'IU/L', { g: 'horm', r: { m: [1.5, 12.4] }, direct: ['pituitary'], affects: ['gonads'], high: 'In men, high FSH with low testosterone points to the testes rather than the pituitary.', note: 'Women: depends on the cycle day and menopause.', src: REF }),
  T('prl', 'Prolactin', 'ng/mL', { g: 'horm', r: { m: [4, 15.2], f: [4.8, 23.3] }, direct: ['pituitary'], affects: ['gonads'], high: 'Can come from a small pituitary tumour, some medicines, or pregnancy.', src: REF }),
  T('cort', 'Cortisol (8 am)', 'µg/dL', { g: 'horm', r: [6.2, 19.4], units: [['µg/dL', 1], ['nmol/L', 1 / 27.59]], direct: ['adrenals'], affects: ['pituitary'], low: 'Possible adrenal insufficiency; needs a doctor’s stimulation test.', src: REF + ' (morning sample only)' }),
  T('psa', 'PSA', 'ng/mL', { g: 'horm', male: true, bands: [[0, 4, 'low', 'below the usual biopsy threshold'], [4, 10, 'mid', 'raised: discuss with a urologist'], [10, Infinity, 'high', 'clearly raised']], direct: ['prostate'], high: 'Rises with prostate enlargement, infection or cancer. Not a diagnosis by itself.', src: 'Traditional 4 ng/mL threshold (AUA/EAU discuss age-specific use)' }),
  // heart & muscle
  T('bnp', 'NT-proBNP', 'pg/mL', { g: 'heart', direct: ['heart'], ageBands: true, high: 'Heart muscle under strain; used to rule out heart failure.', src: 'ESC 2021 heart-failure guideline (non-acute rule-out <125 pg/mL)' }),
  T('ck', 'Creatine kinase (CK)', 'U/L', { g: 'heart', r: { m: [39, 308], f: [26, 192] }, direct: ['muscles'], affects: ['heart', 'kidneys'], high: 'Muscle damage: hard exercise, injury, statins; very high levels can harm the kidneys.', src: REF }),
  // pancreas enzymes
  T('lipase', 'Lipase', 'U/L', { g: 'panc', r: [13, 60], direct: ['pancreas'], high: 'More than 3× the upper limit with belly pain suggests pancreatitis.', src: REF }),
  T('amyl', 'Amylase', 'U/L', { g: 'panc', r: [28, 100], direct: ['pancreas', 'mouth'], high: 'Pancreas or salivary glands.', src: REF }),
];
export const TEST = Object.fromEntries(TESTS.map(t => [t.key, t]));

export const LAB_GROUPS = [
  ['cbc', 'Blood count (CBC)'], ['sugar', 'Sugar'], ['lipid', 'Cholesterol (lipid profile)'], ['liver', 'Liver function (LFT)'],
  ['kidney', 'Kidney function (KFT)'], ['lytes', 'Salts & minerals'], ['vit', 'Vitamins, iron & inflammation'], ['thyroid', 'Thyroid profile'],
  ['horm', 'Hormones'], ['heart', 'Heart & muscle'], ['panc', 'Pancreas enzymes'],
];

// ---------------------------------------------------------------- classify one value
// returns {level: low|mid|high, text} where 'low' = within range (green), 'mid' = borderline, 'high' = clearly outside.
export function classify(t, v, { male, age }) {
  if (v == null) return null;
  if (t.male && male === 0) return null;
  if (t.ageBands) { // NT-proBNP
    const cut = age != null && age >= 75 ? 450 : 125;
    return v < cut ? { level: 'low', text: `below ${cut} (rule-out)` } : v < cut * 3 ? { level: 'mid', text: `above ${cut}` } : { level: 'high', text: `well above ${cut}` };
  }
  if (t.bands) {
    const b = t.bands.find(([lo, hi]) => v >= lo && v < hi);
    return { level: b[2], text: b[3], dir: b[2] === 'low' ? 0 : v < t.bands.find(x => x[2] === 'low')?.[0] ? -1 : 1 };
  }
  const r = Array.isArray(t.r) ? t.r : male === 1 ? t.r.m : male === 0 ? t.r.f : (t.r.m && t.r.f ? [Math.min(t.r.m[0], t.r.f[0]), Math.max(t.r.m[1], t.r.f[1])] : null);
  if (!r) return { level: 'na', text: t.note || 'no single reference range' };
  const [lo, hi] = r;
  if (v >= lo && v <= hi) return { level: 'low', text: 'within range', range: r };
  const width = Number.isFinite(hi) ? hi - lo : lo;
  const off = v < lo ? (lo - v) / width : (v - hi) / width;
  return { level: off <= 0.25 ? 'mid' : 'high', text: v < lo ? 'below range' : 'above range', dir: v < lo ? -1 : 1, range: r };
}

// ---------------------------------------------------------------- validated clinical scores (published equations)
export function eGFR(creat, age, male) { // CKD-EPI 2021 (race-free), Inker et al. NEJM 2021
  if (creat == null || age == null || male == null || age < 18) return null;
  const k = male ? 0.9 : 0.7, a = male ? -0.302 : -0.241;
  return 142 * Math.min(creat / k, 1) ** a * Math.max(creat / k, 1) ** -1.2 * 0.9938 ** age * (male ? 1 : 1.012);
}
export function gfrStage(g) { // KDIGO
  return g >= 90 ? ['G1', 'low', 'normal'] : g >= 60 ? ['G2', 'low', 'mildly decreased (normal for many older adults)'] : g >= 45 ? ['G3a', 'mid', 'mildly to moderately decreased'] : g >= 30 ? ['G3b', 'high', 'moderately to severely decreased'] : g >= 15 ? ['G4', 'high', 'severely decreased'] : ['G5', 'high', 'kidney failure range'];
}
export function fib4(age, ast, alt, plt) { // Sterling et al. Hepatology 2006
  if ([age, ast, alt, plt].some(v => v == null) || alt <= 0 || plt <= 0) return null;
  return age * ast / (plt * Math.sqrt(alt));
}
export function fib4Band(f, age) {
  const lowCut = age >= 65 ? 2.0 : 1.3; // McPherson 2017: higher rule-out cut-off from 65
  return f < lowCut ? ['low', `below ${lowCut}: advanced scarring unlikely`] : f <= 2.67 ? ['mid', 'indeterminate: FibroScan or ELF test advised'] : ['high', 'above 2.67: advanced scarring possible, see a liver specialist'];
}

// ---------------------------------------------------------------- 10-year heart attack / stroke risk
// Pooled Cohort Equations (Goff et al., Circulation 2014). Checked against the published worked
// examples in tools/validate_scores.py. Valid for ages 40-79 without known heart disease.
const PCE = {
  'f/white': { a: -29.799, a2: 4.884, tc: 13.540, atc: -3.114, h: -13.578, ah: 3.149, ts: 2.019, ats: 0, us: 1.957, aus: 0, sm: 7.574, asm: -1.665, dm: 0.661, s0: 0.9665, mean: -29.18 },
  'f/black': { a: 17.114, a2: 0, tc: 0.940, atc: 0, h: -18.920, ah: 4.475, ts: 29.291, ats: -6.432, us: 27.820, aus: -6.087, sm: 0.691, asm: 0, dm: 0.874, s0: 0.9533, mean: 86.61 },
  'm/white': { a: 12.344, a2: 0, tc: 11.853, atc: -2.664, h: -7.990, ah: 1.769, ts: 1.797, ats: 0, us: 1.764, aus: 0, sm: 7.837, asm: -1.795, dm: 0.658, s0: 0.9144, mean: 61.18 },
  'm/black': { a: 2.469, a2: 0, tc: 0.302, atc: 0, h: -0.307, ah: 0, ts: 1.916, ats: 0, us: 1.809, aus: 0, sm: 0.549, asm: 0, dm: 0.645, s0: 0.8954, mean: 19.54 },
};
export function pce({ male, black, age, tc, hdl, sbp, treated, smoker, dm }) {
  if ([male, age, tc, hdl, sbp].some(v => v == null) || age < 40 || age > 79) return null;
  const c = PCE[`${male ? 'm' : 'f'}/${black ? 'black' : 'white'}`];
  const la = Math.log(age), lt = Math.log(tc), lh = Math.log(hdl), ls = Math.log(sbp);
  const s = c.a * la + c.a2 * la * la + c.tc * lt + c.atc * la * lt + c.h * lh + c.ah * la * lh
    + (treated ? c.ts * ls + c.ats * la * ls : c.us * ls + c.aus * la * ls) + c.sm * (smoker ? 1 : 0) + c.asm * la * (smoker ? 1 : 0) + c.dm * (dm ? 1 : 0);
  return 1 - c.s0 ** Math.exp(s - c.mean);
}
export function pceBand(r) { // ACC/AHA 2019 primary-prevention categories
  return r < 0.05 ? ['low', 'low (<5%)'] : r < 0.075 ? ['mid', 'borderline (5–7.5%)'] : r < 0.2 ? ['high', 'intermediate (7.5–20%): discuss a statin'] : ['high', 'high (≥20%)'];
}

// ---------------------------------------------------------------- biological age
// PhenoAge (Levine et al., Aging 2018): 9 routine blood tests + age, trained on NHANES mortality.
// Our check on NHANES 2017–2020: r = 0.92 with real age, mean difference −0.9 years.
export function phenoAge({ age, alb, creat, glu, crp, lymph, mcv, rdw, alp, wbc }) {
  if ([age, alb, creat, glu, crp, lymph, mcv, rdw, alp, wbc].some(v => v == null)) return null;
  const xb = -19.907 - 0.0336 * alb * 10 + 0.0095 * creat * 88.42 + 0.1953 * glu / 18.016 + 0.0954 * Math.log(Math.max(crp, 0.01) / 10)
    - 0.0120 * lymph + 0.0268 * mcv + 0.3306 * rdw + 0.00188 * alp + 0.0554 * wbc + 0.0804 * age;
  const g = 0.0076927, m = 1 - Math.exp(-Math.exp(xb) * (Math.exp(120 * g) - 1) / g);
  const pa = 141.50225 + Math.log(-0.00553 * Math.log(1 - m)) / 0.090165;
  return Number.isFinite(pa) ? pa : null;
}
export const PHENO_INPUTS = { alb: 'Albumin', creat: 'Creatinine', fglu: 'Fasting glucose', crp: 'CRP', lymph: 'Lymphocytes %', mcv: 'MCV', rdw: 'RDW', alp: 'ALP', wbc: 'WBC' };

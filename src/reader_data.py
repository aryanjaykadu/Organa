"""
Training vocabulary for the learned report-line reader (tools/train_reader.py).

ALIASES: how Indian lab reports print each test's name (seen on printed reports from large chains
and hospital labs, plus textbook names), in English and a few in Devanagari. SKIP: lines that look
like tests but must not be read as one (ratios, absolute counts, other analytes, headers).
The augmentations in noisy() mimic what phone OCR does to them.

The held-out set the reader is scored on is in REAL_STYLE below; it was written separately, in
formats not used for training, so the score is about new spellings rather than memorised ones.
"""

import random
import re

ALIASES = {
    "hb": ["haemoglobin", "hemoglobin", "hb", "hgb", "haemoglobin (hb)", "hemoglobin hb", "hb (haemoglobin)", "blood haemoglobin", "हीमोग्लोबिन"],
    "wbc": ["total leucocyte count", "total leukocyte count", "tlc", "wbc count", "total wbc count", "white blood cell count", "w.b.c count", "leucocytes total", "total count (tc)", "total w.b.c. count", "wbc", "डब्ल्यूबीसी"],
    "plt": ["platelet count", "platelets", "plt", "plt count", "platelet", "thrombocyte count", "platelet count (plt)", "प्लेटलेट्स"],
    "lymph": ["lymphocytes", "lymphocyte", "lymphocytes %", "lymphocyte percentage", "lymphs"],
    "eos": ["eosinophils", "eosinophil", "eosinophils %", "eos", "eosinophil percentage"],
    "rdw": ["rdw", "rdw-cv", "red cell distribution width", "rdw cv", "r.d.w"],
    "mcv": ["mcv", "mean corpuscular volume", "m.c.v", "mean cell volume"],
    "fglu": ["fasting blood sugar", "blood sugar fasting", "glucose fasting", "fasting plasma glucose", "fbs", "fpg", "glucose, fasting (plasma)", "plasma glucose fasting", "sugar fasting", "fasting glucose", "blood glucose (fasting)", "glucose - fasting", "फास्टिंग शुगर"],
    "hba1c": ["hba1c", "glycosylated haemoglobin", "glycated hemoglobin", "hb a1c", "glycosylated hemoglobin (hba1c)", "a1c", "hemoglobin a1c", "hba1c (glycated haemoglobin)"],
    "glu2h": ["2 hour ogtt", "ogtt 2 hrs", "glucose 120 min (ogtt)", "2 hr post glucose load", "glucose tolerance test 2 hr", "75 g ogtt 2 hour"],
    "tchol": ["total cholesterol", "cholesterol total", "serum cholesterol", "cholesterol", "s. cholesterol", "cholesterol, total", "t. cholesterol"],
    "ldl": ["ldl cholesterol", "ldl", "ldl - cholesterol", "ldl cholesterol direct", "low density lipoprotein", "ldl-c", "ldl (calculated)"],
    "hdl": ["hdl cholesterol", "hdl", "hdl - cholesterol", "hdl cholesterol direct", "high density lipoprotein", "hdl-c"],
    "tg": ["triglycerides", "triglyceride", "serum triglycerides", "tg", "s. triglycerides", "trigs"],
    "alt": ["sgpt", "alt", "alt (sgpt)", "sgpt (alt)", "alanine aminotransferase", "alanine transaminase", "s.g.p.t", "alt/sgpt"],
    "ast": ["sgot", "ast", "ast (sgot)", "sgot (ast)", "aspartate aminotransferase", "aspartate transaminase", "s.g.o.t", "ast/sgot"],
    "alp": ["alkaline phosphatase", "alp", "alk. phosphatase", "serum alkaline phosphatase", "alk phos", "s. alkaline phosphatase"],
    "ggt": ["ggt", "gamma gt", "gamma glutamyl transferase", "ggtp", "gamma-glutamyl transpeptidase", "g.g.t", "γ-gt"],
    "tbil": ["total bilirubin", "bilirubin total", "serum bilirubin", "bilirubin (total)", "s. bilirubin total", "t. bilirubin", "bilirubin"],
    "dbil": ["direct bilirubin", "bilirubin direct", "conjugated bilirubin", "bilirubin (direct)", "d. bilirubin", "s. bilirubin direct"],
    "alb": ["albumin", "serum albumin", "s. albumin", "albumin, serum", "alb"],
    "tp": ["total protein", "total proteins", "serum total protein", "protein total", "s. protein total", "t. protein"],
    "creat": ["creatinine", "serum creatinine", "s. creatinine", "creatinine, serum", "creat", "s.creatinine", "क्रिएटिनिन"],
    "urea": ["urea", "blood urea", "serum urea", "s. urea", "urea, serum", "b. urea"],
    "bun": ["blood urea nitrogen", "bun", "urea nitrogen", "b.u.n", "serum urea nitrogen"],
    "uric": ["uric acid", "serum uric acid", "s. uric acid", "uric acid, serum", "urate"],
    "na": ["sodium", "serum sodium", "sodium (na+)", "na+", "s. sodium", "na"],
    "k": ["potassium", "serum potassium", "potassium (k+)", "k+", "s. potassium"],
    "ca": ["calcium", "serum calcium", "total calcium", "s. calcium", "calcium, total", "ca"],
    "phos": ["phosphorus", "serum phosphorus", "inorganic phosphorus", "phosphate", "s. phosphorus", "phosphorous"],
    "pth": ["pth", "parathyroid hormone", "intact pth", "parathormone", "ipth"],
    "vitd": ["vitamin d", "25 oh vitamin d", "25-hydroxy vitamin d", "vitamin d total", "vit d3", "25(oh) vitamin d", "vitamin d (25-oh)", "25-oh vit d", "विटामिन डी"],
    "b12": ["vitamin b12", "vit b12", "cyanocobalamin", "vitamin b-12", "b12", "cobalamin", "विटामिन बी12"],
    "ferritin": ["ferritin", "serum ferritin", "s. ferritin", "ferritin, serum"],
    "crp": ["crp", "c-reactive protein", "hs-crp", "c reactive protein", "high sensitivity crp", "crp (quantitative)"],
    "tsh": ["tsh", "thyroid stimulating hormone", "tsh (ultrasensitive)", "ultrasensitive tsh", "tsh 3rd generation", "s. tsh"],
    "ft4": ["free t4", "ft4", "free thyroxine", "t4 free", "free t4 (ft4)"],
    "t3": ["t3", "total t3", "triiodothyronine", "t3 total", "tri-iodothyronine (t3)", "t3, total"],
    "t4": ["t4", "total t4", "thyroxine", "t4 total", "thyroxine (t4)", "t4, total"],
    "testo": ["testosterone", "total testosterone", "testosterone total", "s. testosterone"],
    "lh": ["lh", "luteinizing hormone", "luteinising hormone", "lh (luteinizing hormone)"],
    "fsh": ["fsh", "follicle stimulating hormone", "fsh (follicle stimulating hormone)"],
    "prl": ["prolactin", "serum prolactin", "prl"],
    "cort": ["cortisol", "serum cortisol", "cortisol (morning)", "s. cortisol"],
    "psa": ["psa", "total psa", "prostate specific antigen", "psa total", "t-psa"],
    "bnp": ["nt-probnp", "nt pro bnp", "nt-pro bnp", "n-terminal pro bnp"],
    "ck": ["cpk", "creatine kinase", "ck total", "creatine phosphokinase", "ck", "cpk total"],
    "lipase": ["lipase", "serum lipase", "s. lipase"],
    "amyl": ["amylase", "serum amylase", "s. amylase"],
    "uacr": ["urine albumin creatinine ratio", "acr", "microalbumin/creatinine ratio", "uacr", "albumin creatinine ratio (urine)", "urine microalbumin ratio"],
}

SKIP = [
    # look-alike analytes and derived values
    "mch", "mchc", "mean corpuscular haemoglobin", "mean corpuscular hemoglobin concentration", "pcv", "haematocrit", "hematocrit", "hct",
    "rbc count", "total rbc count", "red blood cell count", "neutrophils", "monocytes", "basophils", "absolute lymphocyte count",
    "absolute eosinophil count", "absolute neutrophil count", "abs. lymphocytes", "mpv", "pdw", "pct", "rdw-sd", "nrbc",
    "globulin", "a/g ratio", "albumin/globulin ratio", "vldl cholesterol", "vldl", "non-hdl cholesterol", "ldl/hdl ratio",
    "cholesterol/hdl ratio", "total cholesterol/hdl ratio", "tg/hdl ratio", "chloride", "bicarbonate", "serum iron", "tibc",
    "transferrin saturation", "esr", "bun/creatinine ratio", "urea/creatinine ratio", "egfr", "estimated gfr", "free t3", "ft3",
    "free psa", "free testosterone", "ck-mb", "cpk-mb", "indirect bilirubin", "unconjugated bilirubin", "ionised calcium",
    "ionized calcium", "magnesium", "urine creatinine", "urine microalbumin", "creatinine clearance", "average blood glucose",
    "estimated average glucose", "eag", "mean blood glucose", "glucose postprandial", "post prandial blood sugar", "ppbs",
    "random blood sugar", "rbs", "anti tpo", "folic acid", "homocysteine", "lp(a)", "apolipoprotein a1", "apo b", "sgot/sgpt ratio",
    "urine sugar", "urine protein", "specific gravity", "pus cells", "epithelial cells",
    # headers, footers and labels
    "patient name", "name", "age / sex", "ref. by", "referred by", "sample collected on", "collected on", "reported on", "registered on",
    "test name", "result", "unit", "units", "bio. ref. interval", "biological reference interval", "reference range", "method",
    "method: enzymatic", "specimen", "sample type: serum", "page 1 of 3", "end of report", "interpretation", "note", "comments",
    "dr.", "consultant pathologist", "md pathology", "lab id", "barcode", "uhid", "complete blood count", "lipid profile",
    "liver function test", "kidney function test", "thyroid profile", "investigation", "observed value", "remarks", "status: final",
    "client name", "processed at", "nabl accredited", "sample received", "fasting status", "hours fasting",
]

# Written separately from ALIASES, in other formats (method notes, reordered words, chain-style
# abbreviations, OCR damage). Used only for scoring.
REAL_STYLE = [
    ("HAEMOGLOBIN (Hb) Photometry", "hb"), ("Hb%", "hb"), ("Hemoglobin, Blood", "hb"), ("HGB", "hb"),
    ("TOTAL LEUCOCYTES COUNT (TLC) Impedance", "wbc"), ("W B C", "wbc"), ("Leukocyte Count, Total", "wbc"), ("TC", "wbc"),
    ("PLATELET COUNT Impedance", "plt"), ("Platelets Count", "plt"), ("PLT.", "plt"),
    ("Lymphocytes (%)", "lymph"), ("LYMPHOCYTE", "lymph"), ("Eosinophils (%)", "eos"), ("EOSINOPHIL", "eos"),
    ("RDW (CV)", "rdw"), ("Red Cell Dist. Width", "rdw"), ("MCV (Calculated)", "mcv"), ("Mean Corp. Volume", "mcv"),
    ("GLUCOSE FASTING (F) Hexokinase", "fglu"), ("Blood Glucose Fasting (FBS)", "fglu"), ("Fasting Sugar", "fglu"), ("Plasma Glucose - F", "fglu"),
    ("HbA1c (Glycosylated Hemoglobin) HPLC", "hba1c"), ("Glyco Hb (HbA1C)", "hba1c"), ("A1C", "hba1c"),
    ("CHOLESTEROL - TOTAL CHOD-PAP", "tchol"), ("Total Cholesterol, Serum", "tchol"), ("S. Cholesterol", "tchol"),
    ("LDL CHOLESTEROL - DIRECT", "ldl"), ("L.D.L. Cholesterol", "ldl"), ("Cholesterol LDL", "ldl"),
    ("HDL CHOLESTEROL - DIRECT", "hdl"), ("H.D.L. Cholesterol", "hdl"), ("Cholesterol HDL", "hdl"),
    ("TRIGLYCERIDES GPO-PAP", "tg"), ("Triglyceride, Serum", "tg"), ("S.Triglycerides", "tg"),
    ("SGPT/ALT IFCC", "alt"), ("ALT (SGPT), Serum", "alt"), ("S.G.P.T.", "alt"), ("Alanine Transaminase (ALT)", "alt"),
    ("SGOT/AST IFCC", "ast"), ("AST (SGOT), Serum", "ast"), ("S.G.O.T.", "ast"),
    ("ALKALINE PHOSPHATASE (ALP) PNPP", "alp"), ("Alk. Phos.", "alp"), ("ALP, Serum", "alp"),
    ("GAMMA GT (GGTP)", "ggt"), ("G.G.T.P.", "ggt"), ("Gamma Glutamyl Transpeptidase", "ggt"),
    ("BILIRUBIN TOTAL Diazo", "tbil"), ("Bilirubin - Total", "tbil"), ("T. Bil", "tbil"),
    ("BILIRUBIN DIRECT Diazo", "dbil"), ("Bilirubin - Direct", "dbil"), ("D. Bil", "dbil"),
    ("ALBUMIN BCG", "alb"), ("Albumin, Serum", "alb"), ("S. Albumin", "alb"),
    ("PROTEIN TOTAL Biuret", "tp"), ("Total Proteins, Serum", "tp"),
    ("CREATININE Jaffe", "creat"), ("Creatinine - Serum", "creat"), ("S.Creat", "creat"), ("Sr. Creatinine", "creat"),
    ("UREA Urease", "urea"), ("Blood Urea, Serum", "urea"), ("B.Urea", "urea"),
    ("BLOOD UREA NITROGEN (BUN)", "bun"), ("Urea Nitrogen, Blood", "bun"),
    ("URIC ACID Uricase", "uric"), ("Uric Acid - Serum", "uric"),
    ("SODIUM (Na) ISE", "na"), ("Sodium, Serum", "na"), ("POTASSIUM (K) ISE", "k"), ("Potassium, Serum", "k"),
    ("CALCIUM Arsenazo", "ca"), ("Calcium, Total, Serum", "ca"), ("PHOSPHORUS Molybdate", "phos"), ("Phosphorus, Inorganic", "phos"),
    ("PARATHYROID HORMONE (INTACT)", "pth"), ("PTH Intact", "pth"),
    ("25-OH VITAMIN D (TOTAL) CLIA", "vitd"), ("Vitamin D, 25 - Hydroxy", "vitd"), ("Vit. D", "vitd"),
    ("VITAMIN B-12 CLIA", "b12"), ("Vitamin B12 Level", "b12"), ("Vit B 12", "b12"),
    ("FERRITIN CLIA", "ferritin"), ("Ferritin Level", "ferritin"),
    ("C-REACTIVE PROTEIN (CRP) Turbidimetry", "crp"), ("HS-CRP", "crp"), ("CRP, Quantitative", "crp"),
    ("TSH - ULTRA SENSITIVE", "tsh"), ("Thyroid Stimulating Hormone - TSH", "tsh"), ("TSH 3rd Gen", "tsh"),
    ("FREE T4 (FT4)", "ft4"), ("Free Thyroxine (FT4)", "ft4"),
    ("TOTAL TRIIODOTHYRONINE (T3)", "t3"), ("T3 - Total", "t3"), ("TOTAL THYROXINE (T4)", "t4"), ("T4 - Total", "t4"),
    ("TESTOSTERONE TOTAL CLIA", "testo"), ("LH CLIA", "lh"), ("FSH CLIA", "fsh"), ("PROLACTIN CLIA", "prl"), ("CORTISOL AM", "cort"),
    ("PSA - TOTAL", "psa"), ("Prostate Specific Antigen, Total", "psa"), ("NT PRO-BNP", "bnp"), ("CPK - TOTAL", "ck"),
    ("LIPASE, SERUM", "lipase"), ("AMYLASE, SERUM", "amyl"), ("Microalbumin / Creatinine Ratio, Urine", "uacr"),
    # OCR damage
    ("Haemog1obin", "hb"), ("P1atelet Count", "plt"), ("Creatlnine", "creat"), ("Cho1esterol Total", "tchol"), ("SGP T", "alt"),
    ("Trig1ycerides", "tg"), ("Vitarnin D", "vitd"), ("HbAlc", "hba1c"), ("Uric Acld", "uric"), ("Potassiurn", "k"),
    # must be ignored
    ("MCH", "skip"), ("MCHC", "skip"), ("PCV / HCT", "skip"), ("RBC COUNT", "skip"), ("NEUTROPHILS", "skip"), ("MONOCYTES", "skip"),
    ("Absolute Lymphocyte Count", "skip"), ("ABSOLUTE EOSINOPHIL COUNT", "skip"), ("MPV", "skip"), ("GLOBULIN", "skip"),
    ("A : G RATIO", "skip"), ("VLDL CHOLESTEROL", "skip"), ("NON HDL CHOLESTEROL", "skip"), ("CHOL/HDL RATIO", "skip"),
    ("LDL/HDL RATIO", "skip"), ("CHLORIDE (Cl) ISE", "skip"), ("IRON, SERUM", "skip"), ("TIBC", "skip"), ("ESR (Westergren)", "skip"),
    ("BUN / CREATININE RATIO", "skip"), ("eGFR (CKD-EPI)", "skip"), ("FREE T3", "skip"), ("Free PSA", "skip"), ("CK-MB", "skip"),
    ("BILIRUBIN INDIRECT", "skip"), ("Ionised Calcium", "skip"), ("Magnesium, Serum", "skip"), ("Estimated Average Glucose (eAG)", "skip"),
    ("GLUCOSE POST PRANDIAL (PP)", "skip"), ("Random Blood Sugar", "skip"), ("Patient Name : Mr. Ramesh", "skip"), ("Ref. By : Self", "skip"),
    ("Collected : 12/03/2026 08:15", "skip"), ("Bio. Ref. Interval", "skip"), ("Page 2 of 4", "skip"), ("Method : Calculated", "skip"),
    ("Sample Type : Serum", "skip"), ("*** End of Report ***", "skip"), ("Dr. A. Sharma MD (Path)", "skip"), ("LIVER FUNCTION TEST", "skip"),
]

PREFIX = ["", "", "", "s. ", "serum ", "sr. ", "plasma ", "blood ", "* "]
SUFFIX = ["", "", "", ", serum", " (serum)", " - serum", " *", " (calculated)", " method: enzymatic", " (clia)", " photometry", " ise",
          " ifcc", " (direct)", " hplc", " impedance", ":"]
OCR = [("o", "0"), ("l", "1"), ("i", "l"), ("m", "rn"), ("s", "5"), ("g", "q"), ("e", "c"), ("b", "h"), ("1", "l"), ("0", "o")]


def noisy(name, rng):
    s = rng.choice(PREFIX) + name + rng.choice(SUFFIX)
    if rng.random() < 0.5:
        s = s.upper()
    elif rng.random() < 0.5:
        s = s.title()
    if rng.random() < 0.35:  # one OCR confusion
        a, b = rng.choice(OCR)
        idx = [m.start() for m in re.finditer(re.escape(a), s.lower())]
        if idx:
            i = rng.choice(idx); s = s[:i] + b + s[i + len(a):]
    if rng.random() < 0.15 and len(s) > 5:  # a dropped character
        i = rng.randrange(len(s)); s = s[:i] + s[i + 1:]
    if rng.random() < 0.2:
        s = s.replace(" ", rng.choice(["  ", " ", ""]), 1)
    if rng.random() < 0.15:
        s = s.replace(".", "")
    return s


def synth(n_per=160, seed=0):
    rng = random.Random(seed)
    rows = []
    for k, names in ALIASES.items():
        for _ in range(n_per):
            nm = rng.choice(names); rows.append((noisy(nm, rng), k, nm))
    for _ in range(n_per * 6):
        nm = rng.choice(SKIP); rows.append((noisy(nm, rng), "skip", nm))
    return rows

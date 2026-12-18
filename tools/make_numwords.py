"""Builds android/app/src/main/assets/numwords.json: number words -> values for Organa's 12 languages.

Sources: Unicode CLDR spell-out rules via ICU4J (en, hi, ta, gu; tools/MakeNumWords.java writes icu.json first),
num2words (bn, te, kn). The other five are derived from their closest relative and checked on the phone with
SpeechBench: ur from hi (same spoken words, Urdu script), mr from hi plus Marathi's own 0-20, tens and hundreds,
pa from hi (Gurmukhi), or from bn and hi (Odia script), ml from ta (Malayalam script). The app also matches by
consonant skeleton, so small spelling differences in what the speech model writes still read as the right number.
Usage: python tools/make_numwords.py icu.json android/app/src/main/assets/numwords.json
"""
import json, sys, unicodedata
from num2words import num2words

icu = json.load(open(sys.argv[1], encoding="utf-8"))
out = {}

def table(phrases, mult, point):
    return {"w": phrases, "m": mult, "p": sorted(set(point))}

def point_word(p25, two, five):
    return [x for x in p25.split() if x not in two.split() and x not in five.split()]

for l, d in icu.items():
    if d is None: continue
    w = {d["n"][i]: i for i in range(1000)}
    out[l] = table(w, d["m"], point_word(d["p"], d["two"], d["five"]))

for l, code in (("bn-IN", "bn"), ("te-IN", "te"), ("kn-IN", "kn")):
    w = {num2words(i, lang=code): i for i in range(1000)}
    m = {num2words(1000, lang=code): 1000, num2words(100000, lang=code): 100000}
    out[l] = table(w, m, point_word(num2words(2.5, lang=code), num2words(2, lang=code), num2words(5, lang=code)))

def shift(s, delta):
    """Move text between Brahmi scripts that share Unicode's layout; None if a letter has no counterpart."""
    r = []
    for ch in s:
        o = ord(ch)
        if 0x0900 <= o <= 0x0D7F and (o & 0x7F) >= 0x01:
            c = chr((o & 0x7F) + ((o & ~0x7F) + delta))
            if unicodedata.name(c, None) is None: return None
            r.append(c)
        else: r.append(ch)
    return "".join(r)

def derive(src, delta):
    w = {}
    for k, v in src["w"].items():
        t = shift(k, delta)
        if t: w.setdefault(t, v)
    m = {}
    for k, v in src["m"].items():
        t = shift(k, delta)
        if t: m[t] = v
    return w, m

# Urdu: Hindi words, Urdu script
U = {"क": "ک", "ख": "کھ", "ग": "گ", "घ": "گھ", "च": "چ", "छ": "چھ", "ज": "ج", "झ": "جھ", "ट": "ٹ", "ठ": "ٹھ", "ड": "ڈ", "ढ": "ڈھ", "ण": "ن",
     "त": "ت", "थ": "تھ", "द": "د", "ध": "دھ", "न": "ن", "प": "پ", "फ": "پھ", "ब": "ب", "भ": "بھ", "म": "م", "य": "ی", "र": "ر", "ल": "ل", "व": "و",
     "श": "ش", "ष": "ش", "स": "س", "ह": "ہ", "ड़": "ڑ", "ढ़": "ڑھ", "ज़": "ز", "फ़": "ف", "ख़": "خ", "ग़": "غ", "क़": "ق",
     "ा": "ا", "ि": "", "ी": "ی", "ु": "", "ू": "و", "े": "ے", "ै": "ے", "ो": "و", "ौ": "و", "ं": "ں", "ँ": "ں", "्": "", "ः": "",
     "अ": "ا", "आ": "آ", "इ": "ا", "ई": "ای", "उ": "ا", "ऊ": "او", "ए": "ای", "ऐ": "ای", "ओ": "او", "औ": "او", "ृ": "ر", "़": ""}
def urdu(s):
    s = unicodedata.normalize("NFC", s)
    r = "".join(U.get(ch, ch) for ch in s)
    return r.replace("ںا", "نا").replace("ںی", "نی").replace("ںو", "نو")
hi = out["hi-IN"]
out["ur-IN"] = table({urdu(k): v for k, v in hi["w"].items()}, {urdu(k): v for k, v in hi["m"].items()}, ["اعشاریہ", "پوائنٹ"])

# Marathi: Hindi base, Marathi's own words where they differ (0-20, tens, hundreds)
mr_w = dict(hi["w"])
own = "शून्य एक दोन तीन चार पाच सहा सात आठ नऊ दहा अकरा बारा तेरा चौदा पंधरा सोळा सतरा अठरा एकोणीस वीस".split()
tens = {30: "तीस", 40: "चाळीस", 50: "पन्नास", 60: "साठ", 70: "सत्तर", 80: "ऐंशी", 90: "नव्वद"}
hund = {1: "एकशे", 2: "दोनशे", 3: "तीनशे", 4: "चारशे", 5: "पाचशे", 6: "सहाशे", 7: "सातशे", 8: "आठशे", 9: "नऊशे"}
base = {i: own[i] for i in range(21)}; base.update(tens)
for i, t in base.items(): mr_w[t] = i
mr_w["शंभर"] = 100
for h, hw in hund.items():
    mr_w[hw] = h * 100
    for r, rw in base.items():
        if r: mr_w[hw + " " + rw] = h * 100 + r
out["mr-IN"] = table(mr_w, {"हजार": 1000, "एक हजार": 1000, "लाख": 100000, "एक लाख": 100000}, ["पूर्णांक", "दशांश", "पॉइंट"])

# Punjabi (Gurmukhi) from Hindi, Odia from Bengali and Hindi, Malayalam from Tamil
w, m = derive(hi, 0x0A00 - 0x0900); out["pa-IN"] = table(w, m, ["ਦਸ਼ਮਲਵ", "ਪੁਆਇੰਟ"])
w1, m1 = derive(out["bn-IN"], 0x0B00 - 0x0980); w2, m2 = derive(hi, 0x0B00 - 0x0900)
for k, v in w2.items(): w1.setdefault(k, v)
m1.update(m2); out["or-IN"] = table(w1, m1, ["ଦଶମିକ", "ପଏଣ୍ଟ"])
w, m = derive(out["ta-IN"], 0x0D00 - 0x0B80); out["ml-IN"] = table(w, m, ["ദശാംശം", "പോയിന്റ്"])

order = ["en-IN", "hi-IN", "bn-IN", "mr-IN", "te-IN", "ta-IN", "gu-IN", "ur-IN", "kn-IN", "or-IN", "ml-IN", "pa-IN"]
json.dump({l: out[l] for l in order}, open(sys.argv[2], "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
for l in order: print(l, len(out[l]["w"]), "phrases", len(out[l]["m"]), "multipliers")

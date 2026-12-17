"""
Train the learned report-line reader and score it against the hand-written regex reader.

    python tools/train_reader.py

Model: character n-grams (2-4, within words, sublinear TF-IDF) -> multinomial logistic regression
over 49 tests plus "skip". Character n-grams are what make it tolerant of OCR damage
("Creatlnine"), abbreviations ("S.Creat") and word order ("Cholesterol HDL").

Scores:
  1. unseen spellings: grouped CV where every spelling of a name is held out together
  2. real-style lines (src/reader_data.REAL_STYLE, never used for training): learned vs the
     regex reader that ships in web/report-import.js, and the hybrid the app uses
Exports web/data/reader.json and android/app/src/main/assets/reader.json (int8 weights).
"""

import base64
import json
import pathlib
import re
import subprocess
import sys

import numpy as np
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.model_selection import GroupKFold

ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from src.reader_data import synth, REAL_STYLE  # noqa: E402

HYBRID_CONF = 0.6


def norm(s):
    s = s.lower()
    # dotted initialisms -> one word: "l.d.l." -> "ldl", "s.g.p.t" -> "sgpt" (single "s." prefixes stay)
    s = re.sub(r"\b(?:[a-z]\.\s?){2,}(?:[a-z]\b\.?)?", lambda m: m.group(0).replace(".", "").replace(" ", "") + " ", s)
    s = re.sub(r"[^0-9a-zऀ-ॿ%/+γ]+", " ", s)
    return re.sub(r"\s+", " ", s).strip()


def vec():
    return TfidfVectorizer(analyzer="char_wb", ngram_range=(2, 4), sublinear_tf=True, max_features=6000, preprocessor=norm, dtype=np.float64)


def regex_reader(lines):
    """run the shipped SYN table (web/report-import.js) on name-only lines."""
    js = r"""
const fs = require('fs');
const src = fs.readFileSync(process.argv[1], 'utf8');
const SYN = eval(src.match(/const SYN = (\[[\s\S]*?\n\]);/)[1]);
const lines = JSON.parse(fs.readFileSync(0, 'utf8'));
console.log(JSON.stringify(lines.map(l => { const t = l.toLowerCase().trim(); for (const [k, rx] of SYN) if (rx.test(t)) return k.startsWith('_') ? 'skip' : k; return 'skip'; })));
"""
    r = subprocess.run(["node", "-e", js, str(ROOT / "web" / "report-import.js")], input=json.dumps(lines), capture_output=True, text=True, encoding="utf-8")
    return json.loads(r.stdout)


def main():
    rows = synth()
    X = [r[0] for r in rows]; y = np.array([r[1] for r in rows]); g = np.array([r[2] for r in rows])

    # 1. unseen spellings
    best = None
    for C in (3, 10, 30):
        pred = np.empty(len(y), dtype=object)
        for tr, te in GroupKFold(5).split(X, y, g):
            v = vec().fit([X[i] for i in tr])
            m = LogisticRegression(C=C, max_iter=3000).fit(v.transform([X[i] for i in tr]), y[tr])
            pred[te] = m.predict(v.transform([X[i] for i in te]))
        acc = float((pred == y).mean())
        print(f"C={C}: unseen-spelling accuracy {acc:.3f}", flush=True)
        if best is None or acc > best[1]:
            best = (C, acc)
    C = best[0]

    # 2. real-style lines
    v = vec().fit(X)
    m = LogisticRegression(C=C, max_iter=3000).fit(v.transform(X), y)
    lines = [l for l, _ in REAL_STYLE]; truth = np.array([k for _, k in REAL_STYLE])
    P = m.predict_proba(v.transform(lines)); learned = m.classes_[P.argmax(1)]; conf = P.max(1)
    rx = np.array(regex_reader(lines))
    hybrid = np.where((conf >= HYBRID_CONF) | (rx == "skip"), learned, rx)
    tests = truth != "skip"
    res = {}
    for name, pr in (("regex", rx), ("learned", learned), ("hybrid", hybrid)):
        res[name] = dict(accuracy=float((pr == truth).mean()),
                         tests_read=float((pr[tests] == truth[tests]).mean()),
                         skips_ignored=float((pr[~tests] == "skip").mean()),
                         wrong_test=int(((pr != truth) & (pr != "skip")).sum()))
        print(name, res[name], flush=True)
    for l, t, a, b in zip(lines, truth, learned, rx):
        if a != t or b != t:
            print(f"  {l!r:45} truth={t:8} learned={a:8} regex={b}")

    # export: vocabulary, idf, int8 weights per class
    vocab = sorted(v.vocabulary_, key=v.vocabulary_.get)
    W = m.coef_; scale = np.abs(W).max(1) / 127
    q = np.round(W / scale[:, None]).astype(np.int8)
    out = dict(classes=m.classes_.tolist(), vocab=vocab, idf=np.round(v.idf_, 4).tolist(), scale=scale.tolist(),
               intercept=m.intercept_.round(5).tolist(), w=base64.b64encode(q.tobytes()).decode(), hybrid_conf=HYBRID_CONF,
               evaluation=dict(n_train=len(y), C=C, first_run_real_style_accuracy=0.970,
                               note="One change after the first scored run: dotted initialisms are joined before reading.", unseen_spelling_accuracy=best[1], real_style=dict(n=len(lines), n_tests=int(tests.sum()), **res)))
    # check the int8 model still agrees with the float one
    xq = v.transform(lines).toarray()
    lq = xq @ (q.astype(float) * scale[:, None]).T + m.intercept_
    agree = float((m.classes_[lq.argmax(1)] == learned).mean())
    out["evaluation"]["int8_agreement"] = agree
    print("int8 agreement", agree)
    for p in (ROOT / "web" / "data" / "reader.json", ROOT / "android" / "app" / "src" / "main" / "assets" / "reader.json"):
        p.write_text(json.dumps(out, separators=(",", ":"), ensure_ascii=False), encoding="utf-8")
    print("exported", len(vocab), "n-grams x", len(m.classes_), "classes")


if __name__ == "__main__":
    main()

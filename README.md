# Organa

**Live demo:** https://aryanjaykadu.github.io/Organa/ · try a demo profile: [men's health check](https://aryanjaykadu.github.io/Organa/?demo=4#body), [older woman, bones + lungs](https://aryanjaykadu.github.io/Organa/?demo=5#body)

![Organa: a lab report mapped onto a 1,658-part 3D body](docs/images/mens-health.png)

**One lab report. Every body part. In 3D.** You type values from a routine blood report, and Organa maps each one onto a 3D body of **1,658 clickable parts**: bones, muscles, vessels, nerves, brain, organs, glands, eyes, teeth, testes and prostate. All of it runs in the browser, in three clearly separated layers:

1. **Reference-range layer**: 45 routine tests (CBC, sugar, lipids, LFT, KFT, minerals, vitamins, thyroid, hormones, PSA, CK, NT-proBNP, enzymes). Each is checked against a published adult range or guideline cut-off and linked to the body parts it reflects. It is rule-based, not machine learning.
2. **Published clinical equations**: eGFR (CKD-EPI 2021), FIB-4, 10-year heart attack/stroke risk (Pooled Cohort Equations) and **biological age** (PhenoAge). Both new equations are checked against published values in `tools/validate_scores.py`.
3. **Twelve trained AI models**, each with an out-of-fold evaluation, uncertainty and per-input explanations. Six were trained on every NHANES survey cycle that ran the reference test (about 51,000 exams, 2005–2023): FibroScan for fatty liver and scarring, DXA for osteoporosis, spirometry for lung obstruction, audiometry for hearing loss, and a full-mouth dental exam for gum disease. Others come from India, Iran, Europe, the US, Australia and Turkey, and the Indian liver model was tested on a German cohort.

**New for Innovate for Impact 2026:**
- **What to do next.** A rule-based triage reads critical lab values, severe blood pressure, typical chest pain and every flagged result. It gives one follow-up level: *emergency (call 108)*, *within 1–2 days*, *within 1–2 weeks* or *routine*. It also names the kind of doctor each finding needs: nephrologist, cardiologist, endocrinologist and so on.
- **Care near me.** Using your location (rounded to about 1 km) or a typed city or PIN code, Organa finds hospitals, clinics and specialists near you on OpenStreetMap. It ranks them by distance and specialty match, with call and directions links. Try the [critical-values demo](https://aryanjaykadu.github.io/Organa/?demo=7#care).
- **Two-way voice in 12 Indian languages.** The languages are English, Hindi, Bengali, Marathi, Telugu, Tamil, Gujarati, Urdu, Kannada, Odia, Malayalam and Punjabi. You can speak values ("शुगर 140", "சுகர் 180", "BP 150 by 95") or questions ("रिपोर्ट बताओ", "डॉक्टर"), and Organa speaks the answer back. Test names are matched across scripts with a consonant-skeleton trick, because the nine Brahmi-derived Unicode blocks share one layout. Replies are fixed templates in `web/i18n.js`, written to be checked by native speakers.

You can **import a lab report** as a PDF or pasted text. Values and units are read on your device, and nothing is uploaded.

Click any part, or search for it ("testicle", "retina", "femur"). Organa shows what your report says about that part, which blood tests would check it, and how it's normally examined. For parts no blood test can see, such as the lungs, brain, skin and gut, it says so.

Started for Goa Buildathon ’27; extended for Innovate for Impact 2026 (see [SUBMISSION.md](SUBMISSION.md)). It is research software, **not a medical device and not a diagnosis**.

## Screenshots
| Bones and lungs demo | Evidence page |
|---|---|
| ![Older woman demo: bones and lungs flagged, biological age](docs/images/hero.png) | ![Evidence page: every model against a clinical baseline](docs/images/evidence.png) |

## Run it
```
python serve.py            # opens http://localhost:8080 (use --port to change it)
```
It needs no install. Everything works offline except *Care near me* (OpenStreetMap) and speech recognition, which in Chrome and Edge uses the browser's cloud speech service. The models, meshes and three.js are all inside `web/`.

## Android app
A native app in `android/` (Kotlin, Jetpack Compose) that runs the same engine on the phone, with no server and no account.
- **Read a report with the camera.** CameraX takes the photo; a quick check refuses blurred or dark photos before reading (variance of the Laplacian, mean brightness). ML Kit reads the text on the device (Latin, plus Devanagari for rows written in it). The reader then:
  - finds the page's slant by trying angles from −8° to +8° and keeping the one that lines the text up into the most table rows, so tilted photos keep each value on its own row;
  - joins a test name printed alone on a line to the numbers on the next line;
  - finds the *Result* / *Observed value* column and takes the number under it, so a reference range printed before the result is never read as the result; skips ranges, "< 100" bounds, the "2" in "2 hour" and the ends of broken ranges;
  - when the printed unit gives a value no body produces (often a misread "µg" as "Hg"), uses the unit that fits; still-impossible values are flagged on the review screen, unticked, with the printed row they came from.

  Names it doesn't know can be taught once; Organa remembers them on the phone. **Accuracy on photographed reports** (`tools/make_scan_bench.py`: 4 table layouts, 10 fonts, tilt up to 4.5°, perspective, uneven light, blur, noise, JPEG; read on the phone by the app's own pipeline, scored by `tools/score_scan_bench.py`): 91.5% of 950 values read exactly right on 80 held-out photos (2.1% missed); still-impossible values are flagged, not silently added. On the tuning set it went from 65% to 89.5% with the slant search.
- **Two-way voice in 12 Indian languages, understood on the phone.** Organa's speech model (Meta's Omnilingual ASR 300M, int8, Apache-2.0, run by [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)) is built into the APK, so the microphone is recorded and transcribed inside Organa from the first launch, with no Google service and no internet. The model is too big for git: the build unpacks it from `organa-speech-omnilingual.zip` placed next to the repo (or `-Porgana.speechZip=<path>`); a build without it takes the zip through *Language packs* instead. One model covers all 12 languages. It loads in about 2 s and turns a sentence into text in under a second on the test emulator. Number words come back as digits in every language ("एक सौ चालीस" → 140, "two point four" → 2.4), using tables built from Unicode CLDR and num2words (`tools/MakeNumWords.java`, `tools/make_numwords.py`). Test names heard with a letter or two wrong still match ("creatonine 2.4" → creatinine). *Conversation* mode reopens the microphone after each spoken reply, so a whole exchange needs no taps. Without the model, the microphone falls back to the phone's on-device recogniser, then the default recogniser, then the system voice-typing screen. Replies are spoken by the phone's own text-to-speech voices. To check listening, run the app with `--ez asrbench true`: it transcribes `files/asr_bench/*.wav` and checks number words in all 12 languages.
- **Report self-check.** Lab values are tied by chemistry (LDL + HDL ≤ total cholesterol, direct ≤ total bilirubin, albumin < total protein, HbA1c tracks average glucose). Values that break those ties, or that no living person could have, are flagged as likely misreads, and a slipped decimal or wrong unit is offered as a one-tap fix.
- **What would change the result.** For every organ model that flags you, Organa re-runs the model with one value at a time moved to the edge of its normal range (plus BP, weight and smoking) and finds the value at which the flag clears: counterfactual explanations computed on the phone.
- **Care near you, offline.** With location permission, GPS gives your position (no internet needed) and Organa lists the nearest hospitals, clinics, labs and specialists from 96,819 places in India bundled in the app (OpenStreetMap, 1.7 MB): distance, direction, an offline map drawn on the phone (drag, pinch, tap a pin; no map tiles), *Call* and *Directions* (opens your map app, or a browser if there is none). When GPS cannot fix, type a city or district instead: the list's 700+ areas are searched offline. Specialists are matched on OSM's speciality tag or a telling name, with hospitals as the fallback. Your position never leaves the phone.
- **Questions for your doctor and a shareable summary.** Built from what is actually off in the report, read aloud or sent through the phone's share sheet.
- **Track over time.** Save a report; next time each value shows whether it moved toward or away from its range, and the on-device AI is told the trend too.
- **The same models.** The 12 organ models, reference ranges, eGFR, FIB-4, PCE, PhenoAge and severity triage are ported to Kotlin and read the same data as the website. `node tools/export_mobile_assets.mjs` re-exports that data into `android/app/src/main/assets/`.
- **Motion and haptics.** Material 3 Expressive motion scheme, spring transitions between tabs, a liquid pill that stretches as it slides, screens that rise in one card at a time, tubes that fill and ripple, press-to-sink buttons, a typing indicator, and haptic ticks, confirms and warnings (no vibration permission needed).
- **Liquid glass bar.** The bottom bar uses [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) (Apache-2.0): it blurs on Android 12+ and refracts on Android 13+, with a plain frosted fallback on older phones.

The models were trained on public datasets and run on the phone. They do not retrain on your data.

Build it (Android Studio's JDK, SDK platform 37.2):
```
cd android
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
```
To install on a phone, either copy the APK over and allow "Install unknown apps" for your file manager, or connect over USB with debugging on and run `adb install -r app-debug.apk`.

## Rebuild from source (optional)
```
pip install numpy pandas scikit-learn scipy
python tools/fetch_data.py   # downloads every NHANES cycle and UCI dataset used (no account needed)
python evaluate.py           # trains + evaluates 11 organ models, writes web/data/organs/*.json and reports/
python tools/validate_scores.py  # checks PCE and PhenoAge against published values / NHANES
python tools/build_body.py   # BodyParts3D OBJ -> web/assets/body/parts.bin + parts.json (1,648 parts, 5.4 MB)
python tools/train_nbt.py 8 400   # next-best-test mixture model + sequential simulation (~35 min)
python tools/benchmark.py    # logistic vs XGBoost vs neural nets vs multi-task net (needs torch, xgboost)
python tools/train_reader.py # learned report-line reader
node tools/export_mobile_assets.mjs  # copies models and tables into the Android app
```
Both need the raw downloads in `data/raw/` (see Data below). The BodyParts3D zip is 137 MB, so git ignores it.

## The machine learning
- **Which test next?** A mixture of 8 Gaussians per sex, fitted by EM on incomplete rows, learns how 39 routine lab values move together in 54,426 NHANES adults. For a partial report it predicts every missing value with an interval (80% intervals hold 79–84% of the time on held-out adults) and ranks the panels you could order by expected value of information: how many open questions each would settle. In a simulation on 400 held-out adults, ordering by Organa's suggestion got more final answers right at every step than the usual CBC, sugar, lipids order (95.3% vs 94.1% after three panels) and far more than random. `src/gmm.py`, `src/nbt.py`, `web/nbt.js` (runs in a Web Worker), `NextTest.kt`.
- **Conformal answers.** Each organ model also gives yes, no, or "can't tell from these tests", using class-conditional split conformal prediction (alpha 0.10). On people it never saw, each yes and no was right at least 90% of the time for both those with and without the condition.
- **Bigger models, checked.** `tools/benchmark.py` re-runs every model against XGBoost, a per-organ neural net and a multi-task net on the same folds with paired bootstrap CIs. None beat logistic regression by a margin that matters, so logistic regression stays, and its contributions are exact Shapley values.
- **Learned report reader.** A character n-gram logistic regression (49 tests plus "ignore this line", int8 weights) reads report line names. On held-out real-style lines it gets 98% right against 79% for the hand-written patterns, and the patterns remain as the fallback when it is unsure. `web/reader.js`, `LineReader.kt`.
- **On-device AI, fully offline (Android).** The app has no internet permission at all (removed in the manifest, so not even a library can go online). Every step runs on the phone: camera text recognition (ML Kit, bundled), the learned line reader, the organ models, conformal answers and next best test. Free questions in Talk go to a language model on the phone, in tiers:
  1. Gemini Nano through Android AICore, used automatically on phones that have it.
  2. Otherwise a free open model added once, run with MediaPipe LLM Inference on the CPU: `organa-qwen2.5-1.5b-q8.task` (Qwen2.5-1.5B-Instruct, 1.6 GB, best answers, phones with 6 GB RAM or more) or `organa-qwen2.5-0.5b-q8.task` (Qwen2.5-0.5B-Instruct, 547 MB, any phone). Both Apache-2.0, from [litert-community](https://huggingface.co/litert-community). Copy one to the phone and pick it under Talk, Language packs.
  3. Otherwise Organa's own rule-based answers.

  Organa writes every answer itself from the report: the results the question is about, Organa's note on each out-of-range one, and the matching organ models with their conformal verdicts. The language model's only job is to reword that note in plainer English. Its rewrite is shown only if it passes every check: each out-of-range value is still there, no number that is not in the note, each number stays with the same test or model, no result's status changes, and no added alarm, reassurance or diagnosis. Otherwise Organa's own note is shown, so the answer is always correct even when the model is not. The model writes reliable English only, so in other languages Organa answers in that language first and adds the English version, labelled. The litert-community Qwen file embeds a chat template with literal `\n` characters that sends the model into loops, so Organa sets the template itself.

## What's inside
| Path | What it is |
|---|---|
| `src/organs.py` | Hospital-dataset loaders (liver, kidney, pancreas, thyroid), units, input ranges, baselines |
| `src/nhanes.py` | NHANES loaders and specs: fatty liver, liver scarring, osteoporosis, lung obstruction, hearing loss, gum disease. Pools every survey cycle that ran the reference test |
| `src/international.py` | Turkish gallstone dataset (gallbladder model) and the German HCV cohort used as an external test of the Indian liver model |
| `tools/fetch_data.py` | Downloads all of the above from the CDC and UCI |
| `web/report-import.js` | Reads a PDF (pdf.js) or pasted report text into the input fields |
| `evaluate.py` | 5×5-fold CV, tuned L2 logistic regression, bootstrap CIs, a 90%-sensitivity flag line, and 200 bootstrap refits for uncertainty. Exports browser models |
| `tools/build_body.py` | Every named BodyParts3D structure becomes one part, tagged by body system, simplified and quantised (uses helpers from `tools/build_meshes.py`) |
| `web/labs.js` | 45 tests: reference ranges, units, linked body regions, sources; eGFR and FIB-4 |
| `web/body.js` | three.js atlas: parts merged per system (~15 draw calls), per-part picking and colouring, layers, schematic thyroid/parathyroids/female pelvic organs |
| `web/care.js` | Severity triage (critical values, NICE severe-hypertension cut-off, KDIGO G5), finding → specialty routing, OpenStreetMap search (Nominatim + Overpass) and Leaflet map |
| `web/voice.js` | Web Speech recognition and synthesis, Indic digit normalisation, cross-script test-name matching, intents |
| `web/i18n.js` | Every sentence the voice can say, in 12 languages |
| `android/` | Native Android app: camera OCR, offline voice (sherpa-onnx), on-device models, liquid-glass UI |
| `tools/export_mobile_assets.mjs` | Exports the web's tests, synonyms, voice vocabulary, 12-language text and demos to JSON for the app |
| `web/app.js` | Lab inputs with unit conversion, the three layers, part search, detail panel, demo profiles, evidence page |
| `web/data/organs/heart.json` | Heart model reused from our earlier project CardioAI (validated in 5 hospitals) |

## Results (out-of-fold, `reports/summary.md`)
| Organ | AUROC (95% CI) | One-marker baseline | Caveat |
|---|---|---|---|
| Liver (ILPD, n=583) | 0.750 (0.71–0.79) | 0.701 (count of abnormal LFTs) | Modest; hospital sample, 71% diseased |
| Kidney (CKD, n=400) | 0.993 | 0.922 (creatinine) | Dataset is known to be too easy |
| Pancreas/diabetes (Pima, n=768) | 0.831 (0.80–0.86) | 0.792 (2-h glucose) | Women of one heritage; needs 2-h OGTT glucose |
| Thyroid (allhypo, n=3,772) | 0.992 | 0.987 (TSH) | Label largely defined by TSH and T4 |
| Heart (5 hospitals, n=1,223) | 0.745 external | 0.695 (ESC 2019) | Failed to transfer to Tehran |
| **Fatty liver** (NHANES FibroScan, n=13,292) | 0.843 (0.84–0.85) | 0.816 (Fatty Liver Index) | Liver fat by FibroScan, not biopsy |
| **Liver scarring** (NHANES FibroScan, n=13,294) | 0.801 (0.79–0.81) | 0.609 (FIB-4) | Stiffness ≥ 8 kPa; BMI affects the reading |
| **Osteoporosis** (NHANES DXA, n=10,981, 50+) | 0.864 (0.85–0.88) | 0.846 (OST) | Weight and age carry most of the signal |
| **Lung obstruction** (NHANES spirometry, n=8,002) | 0.777 (0.76–0.79) | 0.655 (smoking history) | Pre-bronchodilator; means “get spirometry” |
| **Hearing loss** (NHANES audiometry, n=8,113) | 0.834 (0.82–0.85) | 0.820 (age alone) | Mostly age, sex and noise |
| **Gum disease** (NHANES periodontal exam, n=10,660) | 0.738 (0.73–0.75) | 0.600 (smoking history) | Income and dental care not on a lab report |
| **Gallbladder** (Turkey, ultrasound, n=319) | 0.846 (0.80–0.88) | 0.570 (BMI) | Small case-control set; CRP may reflect inflammation already present |

**External test, another country:** the liver model (trained on ILPD, India) scored AUROC 0.718 on the German HCV cohort (n=608), *below* the 0.861 of simply counting abnormal liver tests. It does not transfer well, and the app says so.

Reference ranges are typical adult values: a lab's own printed range takes precedence, and "outside range" means worth discussing, not disease. Each model was trained on different people, so the scores are separate estimates, not one joint prediction. The app's **About & limits** page lists who could be harmed and how.

## Data
Put these in `data/raw/` to rebuild:
- `ilpd/`: Indian Liver Patient Dataset, UCI #225
- `ckd/`: Chronic Kidney Disease, UCI #336
- `thyroid/`: Thyroid Disease, UCI #102 (allhypo)
- `pima/`: Pima Indians Diabetes, OpenML #37
- `nhanes/`, `gallstone/`, `hcv/`: fetched by `python tools/fetch_data.py`
- `bodyparts3d/`: BodyParts3D 4.0 OBJ (`bp3d_obj_99.zip`)

## Attribution
- 3D anatomy: BodyParts3D, © The Database Center for Life Science, CC BY-SA 2.1 Japan. The meshes here are simplified derivatives, released under the same licence. The 3D body is one adult male. The thyroid, parathyroids, uterus and ovaries are not in the archive, so they are drawn schematically and labelled as such.
- ILPD (India), CKD (India), Thyroid (Australia), Gallstone (Turkey) and HCV data (Germany): UCI Machine Learning Repository (CC BY 4.0).
- Pima Indians Diabetes: NIDDK, via OpenML.
- NHANES (2005–2023): US CDC / National Center for Health Statistics, public domain. Analyses are unweighted.
- pdf.js: Mozilla, Apache-2.0 (`web/lib/pdfjs/`).
- three.js: MIT licence.
- Android "near you" places: © OpenStreetMap contributors, ODbL 1.0, fetched from the Overpass API and packed by `tools/pack_facilities.py` (`android/app/src/main/assets/places.tsv.gz`).
- Leaflet 1.9.4: BSD-2-Clause (`web/lib/leaflet/`). Map data © OpenStreetMap contributors, ODbL; place search via Nominatim and the Overpass API.
- Voice: the browser's Web Speech API (SpeechRecognition / speechSynthesis).
- Fonts: Young Serif (Bryan Kirschen) and Atkinson Hyperlegible (Braille Institute), SIL Open Font License 1.1 (`web/assets/fonts/`).
- Android: Jetpack Compose and CameraX (Apache-2.0), ML Kit on-device text recognition (Google), AndroidLiquidGlass by Kyant0 (Apache-2.0).

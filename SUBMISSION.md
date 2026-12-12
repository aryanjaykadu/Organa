# Organa: Innovate for Impact 2026 submission

**Tracks:** Healthcare & Accessibility (primary), AI & Technology
**Live demo:** https://aryanjaykadu.github.io/Organa/
**Source code:** https://github.com/aryanjaykadu/Organa
**Team:** Aryan Kadu (lead), Anirudh, Shantanu, Aman

---

## Project title
**Organa: understand your lab report, by voice, in your language, and know which doctor to see and where.**

## Problem statement
Hundreds of millions of blood tests are done in India every year, and the report goes home as a page of numbers, abbreviations and reference ranges in English. Three gaps follow:

1. **Understanding.** Most people cannot tell which value matters, which organ it concerns, or whether "H" next to a number is urgent. Many cannot read English at all.
2. **Urgency.** A dangerously high potassium value looks the same on paper as a slightly high cholesterol. People either panic over borderline values or ignore critical ones until the next visit.
3. **Access.** Even when people know they need care, they often don't know *which kind of doctor* to see (nephrologist? endocrinologist?) or where the nearest one is. In emergencies, minutes spent searching cost lives.

These gaps hit hardest for people who are older, rural, low-literacy, or not comfortable in English.

## Proposed solution
Organa turns a routine lab report into three answers: **what it means, how urgent it is, and where to go**. You can type it, import it, or speak it in 12 Indian languages.

1. **Understand.** Values are typed, imported from a PDF, or spoken, and mapped onto a 3D body of 1,658 clickable parts. Each test is checked against a published reference range. Published clinical equations (eGFR, FIB-4, 10-year heart risk, biological age) and twelve evaluated AI organ models add context, each with its uncertainty shown.
2. **Triage (new).** Rule-based severity levels:
   - **Emergency: call 108**
   - **See a doctor within 1–2 days**
   - **Within 1–2 weeks**
   - **Routine**

   Each finding is routed to the right specialty, for example creatinine to a nephrologist, HbA1c to an endocrinologist, PSA to a urologist.
3. **Find care (new).** With consent, Organa uses your location (rounded to about 1 km), or a typed city or PIN code. It finds nearby hospitals, clinics and specialists on OpenStreetMap, ranked by distance and specialty match, with Call and Directions buttons. In an emergency it shows the nearest hospitals with one-tap calls to 108 and 112.
4. **Two-way voice in 12 Indian languages (new).** English, हिन्दी, বাংলা, मराठी, తెలుగు, தமிழ், ગુજરાતી, اردو, ಕನ್ನಡ, ଓଡ଼ିଆ, മലയാളം, ਪੰਜਾਬੀ.
   - People can speak values ("शुगर 140", "சுகர் 180", "BP 150 by 95") or ask questions ("रिपोर्ट बताओ", "मेरा लिवर कैसा है", "डॉक्टर").
   - Organa answers aloud in the same language: the summary, the urgency, and the kind of doctor to see.

## Technical implementation
| Layer | Technology | How it is used |
|---|---|---|
| App | Plain HTML/CSS + ES modules, no framework or build step | Runs on any phone or laptop browser; deployed on GitHub Pages |
| 3D body | three.js r186 + BodyParts3D meshes (1,658 parts, merged per system) | Per-part picking and colouring by result |
| Lab layer | `labs.js`: 45 tests, published reference ranges and units | Each test linked to the body parts it reflects |
| AI models | Python (pandas, scikit-learn, SciPy) → JSON → in-browser scoring | 12 calibrated logistic regressions, 5×5-fold CV, bootstrap CIs, per-input explanations. Six trained on about 51,000 NHANES exams against objective tests (FibroScan, DXA, spirometry, audiometry, dental exam) |
| Report import | pdf.js + a custom parser | PDFs read on the device, units converted |
| **Triage** (`care.js`) | Rule engine | Critical-value limits adapted from hospital-lab critical-value lists (K⁺, Na⁺, glucose, Hb, platelets, WBC, Ca, ALT/AST, bilirubin, CK); NICE NG136 severe hypertension (≥180/120); KDIGO eGFR stage G5; typical angina with an ECG change. Each finding is mapped to a specialty |
| **Nearby care** (`care.js`) | Browser Geolocation API, Nominatim, Overpass API, Leaflet 1.9.4, OSM tiles | Location rounded to 2 decimals (about 1 km) before any request. Queries `amenity=hospital/clinic/doctors/dentist` and `healthcare=*` within 5 km, widening to 15 km. Places are ranked by distance ÷ (1 + specialty fit), where fit uses `healthcare:speciality` tags and name keywords. Four public Overpass mirrors with timeouts, and a Nominatim fallback if all of them are down |
| **Voice in** (`voice.js`) | Web Speech API `SpeechRecognition` with Indian locale codes | All Indic digit systems normalised to ASCII. Spoken decimals ("दशमलव", "புள்ளி", "point") handled. "150 by 95" read as BP |
| **Cross-script matching** (`voice.js`) | Original algorithm: consonant skeletons | The nine Brahmi-derived Unicode blocks share one layout, so any script maps onto Devanagari by code-point offset. Then each word reduces to a consonant-class skeleton: "sugar" in शुगर, সুগার, சுகர், ಶುಗರ್, ഷുഗർ and ਸ਼ੂਗਰ all become **S-K-R**. Script quirks are handled: Malayalam chillus and റ്റ, Tamil ச as "s", and geminates. So one Devanagari vocabulary of about 60 test names covers 10 scripts, plus native-word lists for Urdu and non-loanwords |
| **Voice out** (`i18n.js`, `voice.js`) | `speechSynthesis` | Every sentence the app can say is a fixed template in `i18n.js`, so all 12 languages can be reviewed by native speakers. There is no free-form generation, so nothing is made up |

**Privacy by design:**
- Lab values never leave the device.
- Location is coarse and goes only to OpenStreetMap services.
- Speech recognition is done by the browser: Chrome and Edge send audio to their cloud speech service. This is disclosed in the app, and typing works as a fallback.

## Project demonstration
**Live:** https://aryanjaykadu.github.io/Organa/

**Fast path for judges:**
1. Open https://aryanjaykadu.github.io/Organa/?demo=7#body, the *Critical values* demo profile. The "What to do next" card shows **Possible emergency** and a **Call 108** button.
2. Click **Find the nearest emergency department**, type a city (e.g. "Pune") and press Search. The map shows nearby hospitals; choose **Cardiologist** or **Nephrologist** to re-rank by specialty.
3. Click **Voice · भाषा** and pick हिन्दी. Tap the mic and say "शुगर 140 और बीपी 150 बाय 95", or type it. Then say "रिपोर्ट बताओ". The answer is spoken in Hindi.
4. Switch to தமிழ் and say "சுகர் 180". The value is entered and confirmed in Tamil.

Voice output needs a voice for that language on the device. Microsoft Edge and Chrome on Android have most Indian languages; otherwise the reply is shown as text.

## Demo video (2–5 min): script
| Time | Scene | Voice-over |
|---|---|---|
| 0:00–0:20 | Photo of a paper lab report | "This is what millions of Indians get after a blood test: numbers, abbreviations, English. Which one is dangerous? Which doctor should you see?" |
| 0:20–0:50 | Organa, *Liver + thyroid* demo, 3D body lights up | "Organa reads the report and maps every value onto a 3D body, with published ranges and twelve evaluated AI models." |
| 0:50–1:30 | Voice panel in Hindi: speak "शुगर 140, बीपी 150 बाय 95", then "रिपोर्ट बताओ" | "Now it listens and talks back in 12 Indian languages. No English needed." |
| 1:30–1:50 | Switch to Tamil and Bengali, speak a value in each | "One cross-script matcher understands शुगर, சுகர் and সুগার as the same test." |
| 1:50–2:30 | *Critical values* demo: emergency banner, Call 108 | "When a value is critical, like potassium at 6.8, Organa says so plainly: this may be an emergency, call 108." |
| 2:30–3:20 | Care near me: search a city, filter Nephrologist, tap Directions | "It tells you which kind of doctor each finding needs and finds them near you on OpenStreetMap, with call and directions links. Your lab values never leave your phone." |
| 3:20–3:50 | Evidence page | "Every model is tested on people it never saw, and compared with what doctors use today." |
| 3:50–4:10 | Team + disclaimer | "Organa is decision support, not a diagnosis. Our goal: no one should ignore a critical result because they couldn't read it." |

## Potential impact
**Who benefits:**
- **Patients and families**, especially older, rural, low-literacy and non-English-speaking people. They get a spoken explanation of their report in their own language and a clear next step. The 12 languages are the first language of over 90% of Indians (Census 2011).
- **Frontline health workers** (ASHAs, pharmacists, lab technicians). They can read out a report and point people to the right service without specialist knowledge.
- **The health system.** Critical results get escalated sooner. Borderline ones go to routine care instead of crowding specialist clinics, because each finding is matched to the right specialty.

**How we would evaluate effectiveness:**
1. **Triage safety.** Run Organa on a labelled set of anonymised reports and have clinicians assign urgency independently. Measure sensitivity for emergency and urgent cases (target ≥ 95%) and over-triage rate. Report it on the Evidence page the same way as the AI models.
2. **Voice accuracy.** For each language, record native speakers reading 50 test–value pairs. Measure the share of values correctly entered (word and value accuracy). Have native speakers rate every template in `i18n.js`.
3. **Comprehension.** Run a small user study (e.g. 30 participants per language) before and after. Ask "Which result needs attention? How soon? Which doctor?" and compare correct answers with the paper report alone.
4. **Access.** Measure the time to find a suitable nearby facility versus a manual search, and the OpenStreetMap coverage of specialty tags by district. The gaps are also a chance to contribute data back.

## What was built during the hackathon period
Organa existed before this hackathon (see *Pre-existing work* below). **New during Innovate for Impact 2026:**
- `web/care.js`: severity triage engine, specialty routing, OpenStreetMap search, Leaflet map, "What to do next" card and the *Care near me* page.
- `web/voice.js`: two-way voice, Indic digit normalisation, the cross-script consonant-skeleton matcher and intents.
- `web/i18n.js`: response templates in 12 languages.
- A new *Critical values* demo profile, UI and styling for the above, plus README and documentation updates.

## Acknowledgments and disclosures
**Pre-existing work (ours):**
- Organa's 3D body, lab-reference layer, clinical equations and twelve organ models were built earlier for Goa Buildathon ’27.
- The heart model comes from our earlier project CardioAI.

**Open-source libraries:**
- three.js (MIT)
- pdf.js (Apache-2.0)
- Leaflet 1.9.4 (BSD-2-Clause)
- The Liquid-Glass technique, adapted from liquid-glass-react (MIT)

**APIs and data services:**
- OpenStreetMap data © OpenStreetMap contributors (ODbL), with OSM tile servers
- Nominatim geocoding and the Overpass API (public instances)
- Browser Web Speech API. Speech recognition in Chrome and Edge is processed by the browser vendor's cloud service.

**Datasets:**
- BodyParts3D (DBCLS, CC BY-SA 2.1 JP)
- NHANES 2005–2023 (US CDC/NCHS, public domain)
- UCI repository datasets ILPD, CKD, Thyroid, Gallstone, HCV, Z-Alizadeh Sani and Heart Disease (CC BY 4.0)
- Pima Indians Diabetes (NIDDK, via OpenML)

**Clinical sources:**
- Critical-value limits adapted from common hospital-laboratory critical-value lists
- NICE NG136 (hypertension)
- KDIGO (CKD staging)
- Cited reference ranges and equations listed on the app's Evidence page

**AI tools:**
- We used an AI coding assistant (Anthropic's Claude) during development: to help draft and debug code, draft the translated voice templates, and edit documentation.
- All design decisions, testing and validation were done by the team.
- The translations are marked in the code as needing native-speaker review.

**Disclaimer:** Organa is a research prototype. It is not a medical device and does not give a diagnosis.

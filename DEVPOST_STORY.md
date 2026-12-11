# Devpost: Organa (Innovate for Impact 2026)

## Project Story (paste into "About the project")

## Inspiration
A lab report in India usually goes home as one page of numbers, abbreviations and English reference ranges. We kept seeing the same three problems in our own families:

- **People can't tell what matters.** A slightly high cholesterol and a dangerous potassium look the same on paper.
- **Many can't read the report at all.** For many people English isn't a comfortable language.
- **Even when they know something is wrong, they don't know where to go.** Do they need a nephrologist, an endocrinologist, or the emergency department? And where is the nearest one?

We had already built **Organa**, which maps a blood report onto a 3D body of 1,658 clickable parts using published reference ranges and twelve evaluated AI organ models. For Innovate for Impact we asked: *what would make it useful for someone who can't read the report, in a language they speak, at the moment they need to act?*

## What it does
Organa now answers three questions about any lab report: **what does it mean, how urgent is it, and where should I go?**

- **Understand.** Values are typed, imported from a PDF, or spoken. Each one lights up the body part it reflects, with its reference range, published clinical scores (eGFR, FIB-4, 10-year heart risk, biological age) and AI organ models with uncertainty.
- **Triage.** A rule-based engine sets one follow-up level: **emergency: call 108**, **within 1–2 days**, **within 1–2 weeks**, or **routine**. It also routes each finding to the right specialist: creatinine to a nephrologist, HbA1c to a diabetologist, PSA to a urologist.
- **Find care.** With consent, Organa finds nearby hospitals, clinics and specialists on OpenStreetMap, using your location (rounded to about 1 km) or a typed city or PIN code. Results are ranked by distance and specialty, with one-tap **Call** and **Directions**.
- **Talk to it in 12 Indian languages.** English, हिन्दी, বাংলা, मराठी, తెలుగు, தமிழ், ગુજરાતી, اردو, ಕನ್ನಡ, ଓଡ଼ିଆ, മലയാളം and ਪੰਜਾਬੀ. Say *"शुगर 140 और बीपी 150 बाय 95"* or *"रिपोर्ट बताओ"* and Organa enters the values, then speaks the summary, the urgency and the doctor to see.

## How we built it
Organa is a static web app (HTML, CSS, ES modules, no build step), so it runs on any phone browser and is hosted on GitHub Pages.

**Triage.** Critical-value limits are adapted from hospital-lab critical-value lists: potassium, sodium, glucose, haemoglobin, platelets, white cells, calcium, liver enzymes, bilirubin and CK. On top of those we use:

- the NICE NG136 severe-hypertension cut-off, systolic \\( \ge 180 \\) or diastolic \\( \ge 120 \\) mmHg
- KDIGO stage G5, eGFR \\( < 15 \\)
- typical angina with an ECG change

Each region, model or test that is outside its range maps to a specialty. The overall level is the worst level across all findings.

**Nearby care.** The browser's Geolocation API (or Nominatim, for a typed place) gives a point. It is rounded to two decimals, about 1 km, before any request leaves the device. An Overpass API query finds `amenity=hospital|clinic|doctors|dentist` and `healthcare=*` within 5 km, widening to 15 km if there are few results. Each place gets a specialty fit \\( f \in \{0,1,2,3\} \\) from its `healthcare:speciality` tags and its name. Places are ranked by

$$ \text{rank} = \frac{d_{\text{km}}}{1 + f} $$

so a cardiac clinic 3 km away can outrank a general clinic 1 km away. The map is drawn with Leaflet and OpenStreetMap tiles.

**Voice.** Speech comes in through the Web Speech API with Indian locale codes, and goes out through `speechSynthesis`. Every sentence Organa can say is a fixed template in each language. There is no free-form generation, so it can't make up medical advice, and native speakers can review every line.

**The part we're proudest of: one matcher for ten scripts.** People say test names as English loanwords, and the recogniser writes them in their own script: शुगर, সুগার, சுகர், ಶುಗರ್, ഷുഗർ, ਸ਼ੂਗਰ. The nine Brahmi-derived Unicode blocks share one layout, so any character maps onto Devanagari by an offset:

$$ c_{\text{Deva}} = \texttt{0x0900} + \big( (c - \texttt{0x0900}) \bmod \texttt{0x80} \big) $$

Each word is then reduced to a **consonant skeleton** by grouping consonants into classes (k/kh/g/gh → K, t/ṭ/d/ḍ → T, s/ś/ṣ → S …) and dropping vowels. "Sugar" becomes **S-K-R** in every script. A single list of about 60 Devanagari test names therefore covers ten scripts, plus native-word lists for Urdu and words that aren't loanwords. Indic digits (१४०, ১৪০, ௧௪௦) and spoken decimals ("दशमलव", "புள்ளி") are normalised before the values are read.

**Privacy.**
- Lab values never leave the device.
- Location is coarse and only goes to OpenStreetMap services.
- The app states openly that browser speech recognition may be processed in the browser vendor's cloud, and typing always works as a fallback.

## Challenges we ran into
- **Scripts don't line up perfectly.** Tamil has no voiced consonants and writes "s" with ச, which is "ch" elsewhere. Malayalam uses chillu letters and writes English "t" as റ്റ. Gemination differs between languages. Each needed its own rule before skeletons matched.
- **Urgency without over-alarming.** Most out-of-range values aren't emergencies. We kept the emergency level for lab critical values and clear red flags, and sent everything else to the 1–2 week or routine levels.
- **OpenStreetMap coverage is uneven.** Many clinics have no specialty tag, so we also match on names ("Heart Clinic", "Netralaya") and treat large hospitals as possible matches. Public Overpass servers can be slow, so we added mirrors with timeouts.
- **Voices vary by device.** Not every phone has a Tamil or Odia voice. Organa detects this and shows the reply as text.

## Accomplishments that we're proud of
- From any of 12 languages, a user goes from a paper report to "this may be an emergency, here are the three nearest hospitals, tap to call 108" in under a minute.
- The cross-script matcher: one vocabulary, ten scripts, no machine-translation service.
- No server, no account. Health data stays on the phone.

## What we learned
- Accessibility is more than translation. Fixed, reviewable sentences are safer than generated ones in a medical context.
- Unicode's shared Indic layout is a powerful and under-used tool.
- Saying clearly what an app can't do (not a diagnosis, translations need review, speech may use the cloud) builds more trust than hiding it.

## What's next
- Have native speakers review every language, then add the remaining scheduled languages through Bhashini.
- Run a clinician-labelled triage evaluation; our target is at least 95% sensitivity for emergency and urgent cases.
- Read scanned reports with on-device OCR.
- Add an ASHA-worker mode for reading reports aloud in the field.

## Disclosure
Organa's 3D body, lab layer and organ models were built before this hackathon. The triage engine, nearby-care search, two-way voice and 12-language templates were built during it. We used an AI coding assistant (Claude) to help draft code, translations and documentation; the design, testing and validation were done by the team. Organa is a research prototype, not a medical device or a diagnosis.

## Built with (tags)

`javascript`, `html5`, `css3`, `three.js`, `leaflet`, `openstreetmap`, `overpass-api`, `nominatim`, `web-speech-api`, `speech-synthesis`, `geolocation-api`, `pdf.js`, `python`, `scikit-learn`, `pandas`, `numpy`, `scipy`, `nhanes`, `bodyparts3d`, `github-pages`, `github-actions`, `unicode`, `machine-learning`, `healthcare`, `accessibility`

## "Try it out" links

- https://aryanjaykadu.github.io/Organa/?demo=7#body (critical-values demo; only works once the new code is pushed)
- https://github.com/aryanjaykadu/Organa

## Image gallery (3:2, for example 1500×1000)

1. The 3D body with a demo loaded. You already have `docs/images/mens-health.png`.
2. The "What to do next" card showing **Possible emergency** and **Call 108** (critical-values demo).
3. The Care near me page with the map, the list and the Cardiologist filter on.
4. The voice panel with a Hindi conversation.
5. The voice panel in Tamil or Bengali, to show more than one script.
6. The Evidence page (`docs/images/evidence.png`).

## Video demo link

Upload the recording to YouTube (unlisted is fine) and paste the link here. The scene-by-scene script is in SUBMISSION.md.

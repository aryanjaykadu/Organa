# Organa evaluation

5x5-fold CV, seed 42, bootstrap B=1000. Flag threshold set inside training folds for 90% sensitivity.

| Organ | Dataset (n, prevalence) | AUROC (95% CI) | One-marker baseline | Δ vs baseline (95% CI) | Sens. | Spec. | Flagged /100 | Missed /100 | Cal. slope |
|---|---|---|---|---|---|---|---|---|---|
| Liver | Indian Liver Patient Dataset (ILPD), UCI #225 (583, 71%) | 0.750 (0.710-0.788) | Count of abnormal liver tests: 0.701 | +0.049 (+0.023, +0.074) | 0.90 | 0.26 | 85.2 | 7.3 | 1.03 |
| Kidneys | Chronic Kidney Disease, UCI #336 (400, 62%) | 0.993 (0.988-0.998) | Serum creatinine alone: 0.922 | +0.072 (+0.049, +0.096) | 0.91 | 0.98 | 57.9 | 5.3 | 1.16 |
| Pancreas (diabetes) | Pima Indians Diabetes, NIDDK via OpenML #37 (768, 35%) | 0.831 (0.803-0.859) | 2-hour glucose alone: 0.792 | +0.040 (+0.019, +0.060) | 0.90 | 0.56 | 59.7 | 3.5 | 1.01 |
| Thyroid (hypothyroidism) | Thyroid Disease 'allhypo', UCI #102 (Garvan Institute) (3772, 8%) | 0.992 (0.984-0.997) | TSH alone: 0.987 | +0.004 (+0.001, +0.007) | 0.90 | 0.99 | 7.7 | 0.8 | 1.10 |
| Fatty liver | NHANES 2017–2023 (US CDC), FibroScan (13292, 41%) | 0.843 (0.837-0.850) | Fatty Liver Index: 0.816 | +0.027 (+0.024, +0.031) | 0.90 | 0.58 | 61.9 | 4.0 | 1.00 |
| Liver scarring | NHANES 2017–2023 (US CDC), FibroScan (13294, 11%) | 0.801 (0.790-0.814) | FIB-4: 0.609 | +0.192 (+0.175, +0.209) | 0.90 | 0.43 | 60.3 | 1.1 | 1.00 |
| Bones | NHANES 2005–10, 2013–14, 2017–18 (US CDC), DXA hip scan (10981, 6%) | 0.864 (0.849-0.878) | OST score: 0.846 | +0.018 (+0.010, +0.024) | 0.90 | 0.61 | 42.2 | 0.6 | 1.01 |
| Lungs | NHANES 2007–2012 (US CDC), spirometry (8002, 19%) | 0.777 (0.763-0.789) | Smoking history: 0.655 | +0.122 (+0.107, +0.135) | 0.90 | 0.44 | 62.7 | 1.9 | 1.00 |
| Hearing | NHANES 2011–12 + 2015–16 (US CDC), audiometry (8113, 9%) | 0.834 (0.819-0.848) | Age alone: 0.820 | +0.014 (+0.007, +0.020) | 0.90 | 0.59 | 45.3 | 0.9 | 0.99 |
| Gums | NHANES 2009–2014 (US CDC), full-mouth periodontal exam (10660, 47%) | 0.738 (0.729-0.748) | Smoking history: 0.600 | +0.138 (+0.128, +0.148) | 0.90 | 0.35 | 76.5 | 4.7 | 1.00 |
| Gallbladder | Gallstone dataset, UCI #1150 (Turkey) (319, 50%) | 0.846 (0.801-0.884) | BMI alone: 0.570 | +0.276 (+0.203, +0.348) | 0.90 | 0.53 | 68.3 | 5.0 | 1.05 |

## External test in another country

The final model, trained on one country, scored without refitting on a cohort from another.

| Organ | Trained on | Tested on (n, prevalence) | AUROC (95% CI) | Baseline AUROC | Sens. / Spec. at the app's flag line |
|---|---|---|---|---|---|
| Liver | Indian Liver Patient Dataset (ILPD), UCI #225 | HCV data, Hannover, Germany (UCI #571) (608, 12%) | 0.718 (0.636-0.794) | Count of abnormal liver tests: 0.861 | 0.51 / 0.91 |

## Caveats per organ

- **Liver:** 71% of this cohort had liver disease (a hospital sample), so probabilities run high for a general population.
- **Kidneys:** Near-perfect separation in this dataset. Treat as an upper bound: real-world data will be messier. One hospital, many missing values, and clear-cut cases; the dataset is known to be easy to separate.
- **Pancreas (diabetes):** Women of one heritage group only, and the glucose input is a 2-hour OGTT value, not a fasting glucose.
- **Thyroid (hypothyroidism):** Near-perfect separation in this dataset. Treat as an upper bound: real-world data will be messier. The label was assigned largely from TSH and T4, so a high score is expected and mainly shows the model reproduces lab-based diagnosis.
- **Fatty liver:** Outcome is liver fat measured by FibroScan, not biopsy; CAP ≥ 274 dB/m detects about 9 in 10 cases of any fatty liver (Eddowes 2019). US survey participants; no survey weights; fat thresholds may differ for South Asian adults.
- **Liver scarring:** Stiffness ≥ 8 kPa is a FibroScan cut-off for likely significant fibrosis, not a biopsy diagnosis. Part of the gain over FIB-4 comes from BMI and HbA1c: obesity and diabetes raise both true scarring risk and the stiffness reading itself. Few people in a general survey have advanced scarring, so the flag line catches most cases at the cost of many referrals.
- **Bones:** T-scores use the NHANES III young white-women reference for everyone, as recommended by ISCD; spine scans are not included. Weight and age carry most of the signal; blood tests add little. That is a finding, not a bug.
- **Lungs:** Pre-bronchodilator spirometry overestimates COPD compared with post-bronchodilator testing; a positive result means ‘get spirometry’, not ‘you have COPD’. Blood tests barely reflect the lungs; most of the signal is smoking, age and asthma history.
- **Hearing:** Outcome is a measured hearing test (pure-tone audiometry), not self-report. Most of the signal is age, sex and noise exposure; blood tests add little. A flag means ‘get a hearing test’.
- **Gums:** Outcome is a dentist’s full-mouth exam measuring gum pockets and attachment loss (CDC/AAP case definition). Income and dental care strongly affect gum disease but are not on a lab report, so they are not used.
- **Gallbladder:** Case-control sample (half with gallstones), so probabilities run high for a general population. Small single-hospital dataset from Turkey; treat as a pointer to get an ultrasound, not a finding. CRP (inflammation) carries the most weight, so the model partly picks up gallbladder inflammation that is already present.

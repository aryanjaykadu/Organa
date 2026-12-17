package com.organa.app.engine

import kotlin.math.pow
import kotlin.math.roundToInt

/** The values a person has entered, always in the canonical unit of each test (web: cv()). */
data class Report(val values: Map<String, Double> = emptyMap()) {
    fun v(k: String): Double? = values[k]
    fun bmi(): Double? = v("bmi") ?: run {
        val w = v("weight"); val h = v("height")
        if (w != null && h != null && h > 0) w / (h / 100).pow(2) else null
    }
    fun with(more: Map<String, Double>) = copy(values = values + more)
    val isEmpty get() = values.isEmpty()
}

data class Spec(val key: String, val label: String, val plain: String, val search: String)
data class SevInfo(val title: String, val whenText: String, val text: String)

// Severity triage: a port of web/care.js. Rule-based, from hospital critical-value lists and guideline cut-offs.
object Care {
    val SEV = listOf("none", "routine", "soon", "urgent", "emergency")
    private val RK = SEV.withIndex().associate { it.value to it.index }
    private fun maxSev(a: String, b: String) = if ((RK[b] ?: 0) > (RK[a] ?: 0)) b else a

    val SEV_INFO = mapOf(
        "emergency" to SevInfo("Possible emergency", "Now", "One or more values are at a level hospital labs treat as critical. Call 108 (ambulance) or 112, or go to the nearest emergency department. Do not drive yourself."),
        "urgent" to SevInfo("See a doctor within 24–48 hours", "Within 1–2 days", "Some values are far outside the usual range. Book a visit now rather than waiting for a routine appointment. If you feel unwell, go today."),
        "soon" to SevInfo("See a specialist within 1–2 weeks", "Within 1–2 weeks", "Some results are clearly outside the usual range or flagged by a model. A doctor should look at them soon."),
        "routine" to SevInfo("Discuss at your next routine visit", "Within 1–3 months", "Some results are borderline. Mention them at your next check-up; no need to rush."),
        "none" to SevInfo("Nothing to follow up", "Yearly check-up", "Everything entered is within the usual range. Keep up regular check-ups."),
        "empty" to SevInfo("Add a report first", "", "Scan a report, say your values, or pick a sample. Organa then says how soon to see a doctor, which kind, and where."),
    )

    val SPECS = listOf(
        Spec("emergency", "Emergency department", "any hospital with a 24-hour emergency department", "hospital emergency"),
        Spec("cardio", "Cardiologist", "heart specialist", "cardiologist"),
        Spec("gastro", "Gastroenterologist / hepatologist", "stomach and liver specialist", "gastroenterologist"),
        Spec("nephro", "Nephrologist", "kidney specialist", "nephrologist"),
        Spec("endo", "Endocrinologist / diabetologist", "diabetes, thyroid and hormone specialist", "diabetologist endocrinologist"),
        Spec("ortho", "Orthopaedist", "bone and joint specialist", "orthopaedic doctor"),
        Spec("pulmo", "Pulmonologist", "chest and lung specialist", "pulmonologist chest specialist"),
        Spec("ent", "ENT specialist", "ear, nose and throat specialist", "ENT specialist"),
        Spec("dental", "Dentist", "teeth and gums", "dentist"),
        Spec("haem", "Haematologist", "blood specialist", "haematologist"),
        Spec("uro", "Urologist", "urinary tract and prostate specialist", "urologist"),
        Spec("gyn", "Gynaecologist", "women's health specialist", "gynaecologist"),
        Spec("eye", "Eye specialist", "ophthalmologist", "eye hospital"),
        Spec("derm", "Dermatologist", "skin specialist", "dermatologist"),
        Spec("neuro", "Neurologist", "brain and nerve specialist", "neurologist"),
        Spec("gp", "General physician", "family doctor or physician; the first stop for most results", "general physician clinic"),
    ).associateBy { it.key }

    private val REGION_SPEC = mapOf("heart" to "cardio", "vessels" to "cardio", "blood" to "gp", "liver" to "gastro", "biliary" to "gastro", "pancreas" to "endo",
        "kidneys" to "nephro", "urinary" to "uro", "thyroid" to "endo", "parathyroid" to "endo", "adrenals" to "endo", "pituitary" to "endo", "testes" to "endo",
        "prostate" to "uro", "penis" to "uro", "ovaries" to "gyn", "uterus" to "gyn", "bones" to "ortho", "muscles" to "gp", "brain" to "neuro", "nerves" to "neuro",
        "eyes" to "eye", "airways" to "pulmo", "gut" to "gastro", "spleen" to "haem", "mouth" to "dental", "skin" to "derm", "thymus" to "gp", "pineal" to "gp", "ears" to "ent")
    private val MODEL_SPEC = mapOf("heart" to "cardio", "liver" to "gastro", "fattyliver" to "gastro", "fibrosis" to "gastro", "kidney" to "nephro", "pancreas" to "endo",
        "thyroid" to "endo", "bones" to "ortho", "lungs" to "pulmo", "gallbladder" to "gastro", "hearing" to "ent", "gums" to "dental")
    private val LAB_SPEC = mapOf("hb" to "gp", "wbc" to "gp", "plt" to "gp", "lymph" to "gp", "eos" to "gp", "rdw" to "gp", "mcv" to "gp", "vitd" to "gp", "b12" to "gp",
        "ferritin" to "gp", "crp" to "gp", "uric" to "gp", "ck" to "gp", "na" to "gp", "k" to "nephro", "tchol" to "gp", "ldl" to "gp", "hdl" to "gp", "tg" to "gp",
        "lipase" to "gastro", "amyl" to "gastro", "psa" to "uro", "fglu" to "endo", "hba1c" to "endo", "glu2h" to "endo")
    private val NAMES = mapOf("heart" to "Heart", "liver" to "Liver", "fattyliver" to "Fatty liver", "fibrosis" to "Liver scarring", "kidney" to "Kidney",
        "pancreas" to "Diabetes", "thyroid" to "Thyroid", "bones" to "Bone", "lungs" to "Lung", "gallbladder" to "Gallbladder", "hearing" to "Hearing", "gums" to "Gum")

    private class Critical(val k: String, val name: String, val unit: String, val em: (Double) -> Boolean, val ur: (Double) -> Boolean, val spec: String, val why: String)
    private val CRITICAL = listOf(
        Critical("k", "Potassium", "mmol/L", { it >= 6.5 || it < 2.5 }, { it >= 6.0 || it < 3.0 }, "nephro", "can disturb the heart rhythm"),
        Critical("na", "Sodium", "mmol/L", { it < 120 || it > 160 }, { it < 125 || it > 155 }, "gp", "can cause confusion, falls or seizures"),
        Critical("fglu", "Glucose", "mg/dL", { it >= 500 || it < 40 }, { it >= 300 || it < 54 }, "endo", "very high or very low blood sugar"),
        Critical("hb", "Haemoglobin", "g/dL", { it < 6 }, { it < 8 }, "haem", "severe anaemia"),
        Critical("plt", "Platelets", "×10³/µL", { it < 20 }, { it < 50 || it > 1000 }, "haem", "risk of bleeding or clotting"),
        Critical("wbc", "White cells", "×10³/µL", { it < 1 || it > 100 }, { it < 2 || it > 30 }, "haem", "possible severe infection or blood disorder"),
        Critical("ca", "Calcium", "mg/dL", { it >= 14 || it < 6.5 }, { it >= 12 || it < 7.5 }, "endo", "can affect the heart, muscles and brain"),
        Critical("alt", "ALT", "U/L", { false }, { it >= 500 }, "gastro", "possible acute liver injury"),
        Critical("ast", "AST", "U/L", { false }, { it >= 500 }, "gastro", "possible acute liver injury"),
        Critical("tbil", "Bilirubin", "mg/dL", { false }, { it >= 5 }, "gastro", "marked jaundice"),
        Critical("ck", "Creatine kinase", "U/L", { false }, { it >= 5000 }, "gp", "muscle breakdown that can harm the kidneys"),
    )

    fun triage(r: Report, labs: List<LabResult>, scores: Map<String, Score>, models: Map<String, ModelResult>): Triage {
        val specs = linkedMapOf<String, SpecNeed>(); val alerts = mutableListOf<Alert>()
        var sev = "none"; var any = labs.isNotEmpty() || models.values.any { it.ran }
        fun add(s: String, lv: String, reason: String?, region: String?) {
            val e = specs.getOrPut(s) { SpecNeed(s, "none", mutableListOf(), mutableListOf()) }
            e.sev = maxSev(e.sev, lv); sev = maxSev(sev, lv)
            if (reason != null && reason !in e.reasons) e.reasons += reason
            if (region != null && region !in e.regions) e.regions += region
        }
        for (c in CRITICAL) {
            val v = r.v(c.k) ?: continue
            val lv = if (c.em(v)) "emergency" else if (c.ur(v)) "urgent" else continue
            alerts += Alert(lv, "${c.name} ${fmt(v)} ${c.unit}: ${c.why}.")
            add(if (lv == "emergency") "emergency" else c.spec, lv, "${c.name} ${fmt(v)} ${c.unit} (critical)", null)
            if (lv == "emergency") add(c.spec, "urgent", "${c.name} ${fmt(v)} ${c.unit}", null)
        }
        val sbp = r.v("sbp"); val dbp = r.v("dbp")
        if ((sbp ?: 0.0) >= 180 || (dbp ?: 0.0) >= 120) {
            any = true
            val bp = "${sbp?.let(::fmt) ?: "—"}/${dbp?.let(::fmt) ?: "—"}"
            alerts += Alert("urgent", "Blood pressure $bp mmHg is in the severe range. With chest pain, breathlessness, a severe headache, confusion or weakness, this is an emergency: call 108.")
            add("cardio", "urgent", "BP $bp (severe)", "heart")
        }
        if (r.v("cp") == 1.0) {
            any = true; val ecg = r.v("stt") == 1.0
            alerts += Alert(if (ecg) "urgent" else "soon", "Typical angina${if (ecg) " with an ECG ST-T change" else ""}. If chest pain comes at rest or lasts more than 15 minutes, call 108 now.")
            add("cardio", if (ecg) "urgent" else "soon", "Typical chest pain${if (ecg) " + ECG change" else ""}", "heart")
        }
        scores["egfr"]?.let { s ->
            val g = s.value.substringBefore(' ').toDoubleOrNull() ?: return@let
            if (g < 15) { alerts += Alert("urgent", "eGFR ${g.roundToInt()}: kidney function is very low (stage G5)."); add("nephro", "urgent", "eGFR ${g.roundToInt()} (G5)", "kidneys") }
        }
        for (l in labs) {
            if (l.level != "mid" && l.level != "high") continue
            val region = l.t.direct.firstOrNull { it != "gonads" } ?: l.t.direct.firstOrNull()
            val s = LAB_SPEC[l.t.key] ?: (if (region == "gonads") (if (r.v("sex") == 0.0) "gyn" else "endo") else REGION_SPEC[region]) ?: "gp"
            add(s, if (l.level == "high") "soon" else "routine", "${l.t.label} ${fmt(l.v)}${if (l.dir < 0) " ↓" else if (l.dir > 0) " ↑" else ""}", region)
        }
        for ((o, m) in models) {
            if (!m.ran || m.level == "low") continue
            add(MODEL_SPEC.getValue(o), if (m.level == "high") "soon" else "routine", "${NAMES[o]} model ${(m.p * 100).roundToInt()}%", null)
        }
        for (s in scores.values) {
            if (s.region == null || (s.level != "mid" && s.level != "high")) continue
            add(REGION_SPEC[s.region] ?: "gp", if (s.level == "high") "soon" else "routine", "${s.label.substringBefore(" (")} ${s.value.substringBefore(' ')}", s.region)
        }
        if (scores["bmi"]?.level == "high") add("gp", "routine", "BMI ${scores["bmi"]!!.value}", null)
        val list = specs.values.sortedWith(compareByDescending<SpecNeed> { RK[it.sev] }.thenBy { if (it.key == "emergency") 0 else 1 }.thenByDescending { it.reasons.size })
        return Triage(if (any) sev else "empty", list, alerts.sortedByDescending { RK[it.sev] })
    }
}

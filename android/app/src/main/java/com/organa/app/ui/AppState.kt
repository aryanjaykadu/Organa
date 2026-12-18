package com.organa.app.ui

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.organa.app.engine.NextTest
import com.organa.app.engine.NextTestResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.organa.app.engine.AliasStore
import com.organa.app.engine.ChatPack
import com.organa.app.engine.Data
import com.organa.app.engine.Engine
import com.organa.app.engine.Evaluation
import com.organa.app.engine.I18n
import com.organa.app.engine.Report
import com.organa.app.engine.VoiceParser
import com.organa.app.engine.fmt
import org.json.JSONObject
import kotlin.math.roundToInt

enum class Tab { Home, Report, Talk, Care }
data class Msg(val fromMe: Boolean, val text: String, val byModel: Boolean = false)

class AppState(app: Application) : AndroidViewModel(app) {
    private val prefs: SharedPreferences = app.getSharedPreferences("organa", Context.MODE_PRIVATE)
    val aliases = AliasStore(app)

    init { Data.load(app); NextTest.load(app); com.organa.app.engine.LineReader.load(app) }

    var report by mutableStateOf(restore()); private set
    var eval: Evaluation by mutableStateOf(Engine.evaluate(report)); private set
    var next by mutableStateOf<NextTestResult?>(null); private set
    var nextBusy by mutableStateOf(false); private set
    var whatIfs by mutableStateOf<List<com.organa.app.engine.WhatIf>>(emptyList()); private set
    private var nextJob: Job? = null
    var tab by mutableStateOf(Tab.Home)
    var scanning by mutableStateOf(false)
    var lang by mutableStateOf(prefs.getString("lang", "en-IN")!!); private set
    val chat = mutableStateListOf<Msg>()
    var note by mutableStateOf<String?>(null)
    var thinking by mutableStateOf(false)
    /** Conversation mode: the microphone reopens after each spoken reply. */
    var handsFree by mutableStateOf(false)
    var chatPack by mutableStateOf(ChatPack.installed(app))
    var packBusy by mutableStateOf<String?>(null)

    // where the person is, for care near them (GPS only, never leaves the phone)
    var here by mutableStateOf<android.location.Location?>(null)
    var locating by mutableStateOf(false)
    var locNote by mutableStateOf<String?>(null)
    var hereName by mutableStateOf<String?>(null)
    /** The kind of care to show in the offline "near you" list, set by the Care screen's buttons. */
    var nearNeed by mutableStateOf<String?>(null)
    val speaker = Speaker(app)
    val listener = Listener(app)

    // ---------------------------------------------------------------- saved reports, for trends (on this phone only)
    data class Snap(val time: Long, val values: Map<String, Double>)
    var history by mutableStateOf(loadHistory()); private set
    private fun loadHistory(): List<Snap> = try {
        val a = org.json.JSONArray(prefs.getString("history", "[]")!!)
        List(a.length()) { i -> a.getJSONObject(i).let { o -> val v = o.getJSONObject("v"); Snap(o.getLong("t"), v.keys().asSequence().associateWith { v.getDouble(it) }) } }
    } catch (_: Exception) { emptyList() }
    fun saveSnapshot() {
        if (report.isEmpty) return
        if (history.lastOrNull()?.values == report.values) { note = "This report is already saved."; return }
        history = (history + Snap(System.currentTimeMillis(), report.values)).takeLast(24)
        val a = org.json.JSONArray(); history.forEach { h -> a.put(JSONObject().put("t", h.time).put("v", JSONObject(h.values))) }
        prefs.edit().putString("history", a.toString()).apply()
    }
    /** Speak text aloud in the chosen language, without adding it to the chat. */
    fun speak(text: String) { speaker.speak(text, lang) }

    fun setValues(v: Map<String, Double>) = update(report.with(v))
    fun clear() = update(Report())
    fun remove(key: String) = update(Report(report.values - key))
    fun loadDemo(i: Int) = update(Report(Data.canon(Data.demos[i].second)))

    private fun update(r: Report) {
        report = r; eval = Engine.evaluate(r)
        refreshNext()
        prefs.edit().putString("report", JSONObject(r.values).toString()).apply() // stays on this phone
    }
    // ~a second of simulation, so it runs off the main thread and only after edits settle
    private fun refreshNext() {
        nextJob?.cancel()
        val r = report
        nextJob = viewModelScope.launch {
            delay(300); nextBusy = true
            val res = withContext(Dispatchers.Default) { runCatching { NextTest.run(r) }.getOrNull() }
            next = res; nextBusy = false
            whatIfs = withContext(Dispatchers.Default) { runCatching { com.organa.app.engine.Insight.whatIf(r, Engine.evaluate(r)) }.getOrDefault(emptyList()) }
        }
    }
    init { refreshNext() }

    private fun restore(): Report = try {
        val o = JSONObject(prefs.getString("report", "{}")!!)
        Report(o.keys().asSequence().associateWith { o.getDouble(it) })
    } catch (_: Exception) { Report() }

    fun chooseLang(code: String) {
        lang = code; prefs.edit().putString("lang", code).apply()
        chat.clear(); note = null
        say(I18n.t(code, "greet"))
    }

    // ---------------------------------------------------------------- two-way voice: what to answer (port of web/voice.js handle())
    private fun say(text: String, byModel: Boolean = false) {
        chat += Msg(false, text, byModel)
        if (!speaker.speak(text, lang)) {
            val l = Data.langs.firstOrNull { it.code == lang }
            note = "No ${l?.en ?: lang} voice is installed on this phone, so replies are shown as text. Install it under Language packs."
        }
    }

    fun hear(text: String) {
        if (text.isBlank()) return
        chat += Msg(true, text)
        // "what should I ask my doctor?": the question list, built from the report
        if (Regex("(?i)\\b(ask|questions?)\\b.*\\b(doctor|dr)\\b|\\bwhat (should|do) i ask\\b").containsMatchIn(text) && !report.isEmpty) {
            val qs = doctorQuestions(this)
            say(if (qs.isEmpty()) "Your results are in range, so just ask when your next routine check-up should be."
                else "You could ask: " + qs.mapIndexed { i, q -> "${i + 1}. $q" }.joinToString(" "))
            return
        }
        val h = VoiceParser.parse(text)
        if (h.values.isNotEmpty()) {
            setValues(Data.canon(h.values))
            val parts = h.values.keys.filter { !h.said[it].isNullOrEmpty() }.map { k ->
                val lv = eval.labs.firstOrNull { it.t.key == k }?.level
                h.said[k] + if (lv != null && lv != "na") " (${I18n.statusWord(lang, lv)})" else ""
            }
            if (parts.isNotEmpty()) say(I18n.t(lang, "recorded", mapOf("list" to parts.joinToString(I18n.listSep(lang)))))
            return
        }
        val t = eval.triage
        if ("emergency" in h.intents) { say(I18n.t(lang, "emergency")); tab = Tab.Care; return }
        val organ = h.intents.firstOrNull { it in setOf("heart", "liver", "kidneys", "thyroid") }
        val organAnswer = organ?.let { "${I18n.organWord(lang, I18n.regionOrgan(it) ?: it)}: ${I18n.statusWord(lang, eval.regions[it] ?: "na")}${I18n.stop(lang)}" }
        // with on-device AI, questions get a worded answer; the rule answer is the fallback
        if (!thinking && (chatPack || lang.startsWith("en")) && "doctor" !in h.intents && !(organ == null && "summary" in h.intents) && t.sev != "empty") { askModel(text, organAnswer); return }
        if (organAnswer != null) { say(organAnswer); return }
        if ("doctor" in h.intents) {
            if (t.sev == "empty") { say(I18n.t(lang, "empty")); return }
            val top = if (t.sev == "emergency") "emergency" else t.specs.firstOrNull { it.key != "emergency" }?.key ?: "gp"
            say(I18n.t(lang, t.sev) + " " + I18n.t(lang, "nearby", mapOf("what" to I18n.specWord(lang, top))))
            tab = Tab.Care; return
        }
        if ("summary" in h.intents) { say(summary().joinToString(" ")); return }
        say(I18n.t(lang, "noparse"))
    }

    // ---------------------------------------------------------------- optional on-device language model
    /** What the model may use: this person's results in Organa's own words, nothing else. */
    private val TOPICS = mapOf(
        "kidney" to setOf("creat", "urea", "uacr", "uric", "na", "k", "kidney"), "liver" to setOf("alt", "ast", "alp", "ggt", "tbil", "dbil", "alb", "tp", "liver", "fattyliver", "fibrosis"),
        "sugar" to setOf("fglu", "hba1c", "glu2h", "pancreas"), "diabet" to setOf("fglu", "hba1c", "glu2h", "pancreas"), "heart" to setOf("ldl", "hdl", "tchol", "tg", "bnp", "ck", "heart"),
        "cholesterol" to setOf("ldl", "hdl", "tchol", "tg"), "thyroid" to setOf("tsh", "ft4", "t3", "t4", "thyroid"), "blood" to setOf("hb", "wbc", "plt", "lymph", "eos", "rdw", "mcv"),
        "anaemi" to setOf("hb", "mcv", "rdw", "ferritin", "b12"), "anemi" to setOf("hb", "mcv", "rdw", "ferritin", "b12"), "bone" to setOf("ca", "phos", "vitd", "pth", "bones"),
        "vitamin" to setOf("vitd", "b12"), "iron" to setOf("ferritin", "hb"), "gall" to setOf("gallbladder", "tbil"), "lung" to setOf("lungs"),
    )
    private fun topicKeys(question: String): Set<String> {
        val q = question.lowercase()
        return TOPICS.filterKeys { it in q }.values.flatten().toSet() +
            Data.tests.filter { t -> (t.key.length > 2 && Regex("\\b${Regex.escape(t.key)}\\b").containsMatchIn(q)) || t.label.lowercase().split(" ", "(", ")").any { w -> w.length > 4 && w in q } }.map { it.key }
    }

    /**
     * Organa's own answer to a question, in English, written only from this report: the results the
     * question is about (out-of-range ones with Organa's explanation), the matching organ models
     * and their conformal verdicts. The language model may only reword this.
     */
    fun draft(question: String): Pair<String, List<String>> {
        val keys = topicKeys(question)
        fun isOff(l: com.organa.app.engine.LabResult) = l.level == "mid" || l.level == "high"
        var rel = eval.labs.filter { it.t.key in keys }
        if (rel.isEmpty()) rel = eval.labs.filter { isOff(it) }.sortedByDescending { it.level == "high" }.take(4)
        val out = mutableListOf<String>(); val must = mutableListOf<String>()
        rel.filter { isOff(it) }.sortedByDescending { it.level == "high" }.take(3).forEach { l ->
            val why = (if (l.dir < 0) l.t.low else l.t.high)?.trim()?.removeSuffix(".")
            out += "${l.t.label} is ${fmt(l.v)} ${l.t.unit}, ${if (l.dir < 0) "below" else "above"} the normal range." + (why?.let { " Organa's note: $it." } ?: "") +
                (trendOf(this, l)?.let { (_, better) ->
                    val pv = history.last { it.values.containsKey(l.t.key) }.values.getValue(l.t.key)
                    must += fmt(pv)
                    " Last saved report: ${fmt(pv)}, so it has ${if (better) "improved" else "moved further from the range"}."
                } ?: "")
            must += fmt(l.v)
        }
        val fine = rel.filter { !isOff(it) }.map { it.t.label }
        if (fine.isNotEmpty()) out += "${fine.take(5).joinToString(", ")} ${if (fine.size == 1) "is" else "are"} in the normal range."
        val models = eval.models.values.filter { it.ran && (it.organ in keys || (keys.isEmpty() && it.conf == "yes")) }.sortedByDescending { it.p }.take(2)
        models.forEach { m ->
            val name = Data.models[m.organ]?.name ?: m.organ
            out += "Organa's $name model estimates ${(m.p * 100).roundToInt()}%" + when (m.conf) { "yes" -> ", worth a follow-up with a doctor."; "no" -> ", likely clear."; "unsure" -> ", which these tests can't settle."; else -> "." }
        }
        if (out.isEmpty()) out += summary().joinToString(" ")
        return out.joinToString(" ") to must
    }

    private val GENERIC = setOf("total", "serum", "blood", "level", "levels", "count", "ratio", "urine", "test", "fasting", "random", "free")
    private val SAYS_HIGH = Regex("""\b(above|high|higher|elevated|raised|increased|exceeds?)\b""")
    private val SAYS_LOW = Regex("""\b(below|low|lower|decreased|reduced|deficien\w*)\b""")
    private val SAYS_NORMAL = Regex("""\b(normal|within|healthy|fine|in range)\b""")
    /**
     * Second guard after the number check: a sentence that calls a result high, low or normal against
     * what the report says is removed. Returns null when half or more of the answer had to go.
     */
    fun factCheck(answer: String): String? {
        val labs = eval.labs.map { l ->
            val names = Regex("[a-z0-9]{3,}").findAll(l.t.label.lowercase()).map { it.value }.filter { it !in GENERIC }.toSet() + l.t.key
            val actual = if (l.level == "mid" || l.level == "high") (if (l.dir < 0) -1 else 1) else 0
            names to actual
        }
        val sentences = Regex("""(?<=[.!?])\s+""").split(answer.trim()).filter { it.isNotBlank() }
        val kept = sentences.filter { sen ->
            val low = sen.lowercase()
            labs.filter { (names, _) -> names.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(low) } }.all { (_, actual) ->
                when {
                    SAYS_HIGH.containsMatchIn(low) && !SAYS_LOW.containsMatchIn(low) -> actual == 1
                    SAYS_LOW.containsMatchIn(low) && !SAYS_HIGH.containsMatchIn(low) -> actual == -1
                    SAYS_NORMAL.containsMatchIn(low) && !SAYS_HIGH.containsMatchIn(low) && !SAYS_LOW.containsMatchIn(low) -> actual == 0
                    else -> true
                }
            }
        }
        return if (kept.isEmpty() || kept.size * 2 <= sentences.size) null else kept.joinToString(" ")
    }

    private fun askModel(q: String, fallback: String? = null) {
        thinking = true
        val english = lang.startsWith("en")
        // the on-device models write reliable English only, so in other languages Organa answers in
        // that language first and the reworded English note follows, labelled
        if (!english) say(fallback ?: summary().joinToString(" "))
        val (note, must) = draft(q)
        if (!chatPack) { thinking = false; say(note); return }
        viewModelScope.launch {
            val a = withContext(Dispatchers.Default) { ChatPack.reword(getApplication(), note) }
            thinking = false
            // keep the rewrite only if it still names every out-of-range test and gets no status wrong
            val checked = a.text?.takeIf { t -> must.all { v -> Regex("(?<![0-9.])${Regex.escape(v)}(?![0-9])").containsMatchIn(t) } && !addsAlarm(t, note) && numbersStayPut(t, note) }?.let { factCheck(it) }
            aiNote = when {
                a.text == null && a.why != "no model" -> "The on-device AI's wording was not used (${a.why}), so this is Organa's own answer."
                a.text != null && checked == null -> "The on-device AI dropped or changed a result, so this is Organa's own answer."
                else -> null
            }
            val text = checked ?: note
            if (english) say(text, byModel = checked != null) else chat += Msg(false, text, checked != null)
        }
    }

    private val ALARM = Regex("""\b(very|extremely|severe|serious|critical|crucial|urgent|urgently|struggling|danger\w*|alarming|failure|high risk|emergency|life)\b""")
    private val REASSURE_OR_DIAGNOSE = Regex("""\b(diagnos\w*|you have|has diabetes|have diabetes|disease|cancer|properly|optimally|good indication|healthy|nothing to worry|no need)\b""")
    private val STOP = setOf("the", "and", "with", "your", "you", "this", "that", "which", "are", "was", "for", "from", "organa", "model", "estimates", "normal", "range", "above", "below", "level", "levels", "note")
    private fun words(s: String) = Regex("[a-z]{3,}").findAll(s.lowercase()).map { it.value.take(5) }.filter { it !in STOP }.toSet()

    /** The rewrite may not sound worse, or more reassuring, than Organa's note, and may not diagnose. */
    private fun addsAlarm(text: String, note: String): Boolean {
        val n = note.lowercase(); val t = text.lowercase()
        return ALARM.findAll(t).any { it.value !in n } || REASSURE_OR_DIAGNOSE.findAll(t).any { it.value !in n }
    }

    /** Each number in the rewrite must sit with the same test or model it sits with in the note. */
    private fun numbersStayPut(text: String, note: String): Boolean {
        val split = Regex("""(?<=[.!?])\s+""")
        val noteSentences = split.split(note)
        val num = Regex("""\d+(?:\.\d+)?""")
        return split.split(text).all { sen ->
            num.findAll(sen).all { m ->
                val homes = noteSentences.filter { ns -> num.findAll(ns).any { it.value == m.value } }
                homes.isEmpty() || homes.any { ns -> (words(ns) intersect words(sen)).isNotEmpty() }
            }
        }
    }

    fun importPack(uri: android.net.Uri) {
        packBusy = "Copying the model into Organa…"
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { ChatPack.import(getApplication(), uri) } }
            chatPack = ChatPack.installed(getApplication()) || ChatPack.nanoReady
            packBusy = if (r.isSuccess) null else "That file could not be used (${r.exceptionOrNull()?.message ?: "error"}). Pick the organa-qwen2.5-0.5b-q8.task file, or another MediaPipe .task model."
        }
    }
    // Organa's own speech model (all 12 languages, on the phone)
    var speechPack by mutableStateOf(com.organa.app.engine.SpeechPack.installed(app))
    var speechBusy by mutableStateOf<String?>(null)
    fun importSpeech(uri: android.net.Uri) {
        speechBusy = "Copying the speech model into Organa… (about a minute)"
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { com.organa.app.engine.SpeechPack.import(getApplication(), uri); com.organa.app.engine.SpeechPack.load(getApplication()) ?: error("the model would not load") } }
            speechPack = com.organa.app.engine.SpeechPack.installed(getApplication()) && r.isSuccess
            speechBusy = if (r.isSuccess) "Ready. Tap the microphone and speak in any of the 12 languages." else "That file could not be used (${r.exceptionOrNull()?.message ?: "error"}). Pick organa-speech-omnilingual.zip."
        }
    }
    fun removeSpeech() { com.organa.app.engine.SpeechPack.remove(getApplication()); speechPack = false; speechBusy = null }
    fun removePack() { ChatPack.remove(getApplication()); chatPack = ChatPack.nanoReady }
    var aiNote by mutableStateOf<String?>(null)
    val aiTier get() = ChatPack.tier(getApplication())
    init { viewModelScope.launch(Dispatchers.Default) { if (ChatPack.probeNano(getApplication())) chatPack = true } }

    fun summary(): List<String> {
        val labs = eval.labs; val t = eval.triage
        if (labs.isEmpty() && eval.models.values.none { it.ran }) return listOf(I18n.t(lang, "empty"))
        val out = mutableListOf<String>()
        out += I18n.t(lang, "summary", mapOf("n" to labs.size.toString(), "k" to labs.count { it.level == "mid" || it.level == "high" }.toString()))
        val organs = eval.regions.entries.filter { it.value == "high" || it.value == "mid" }.sortedByDescending { it.value == "high" }
            .mapNotNull { I18n.regionOrgan(it.key) }.distinct()
        out += if (organs.isNotEmpty()) I18n.t(lang, "attention", mapOf("list" to organs.take(5).joinToString(I18n.listSep(lang)) { I18n.organWord(lang, it) })) else I18n.t(lang, "allclear")
        if (t.sev != "empty") {
            out += I18n.t(lang, t.sev)
            val sp = t.specs.filter { it.key != "emergency" }.take(3).map { I18n.specWord(lang, it.key) }
            if (sp.isNotEmpty() && t.sev != "none") out += I18n.t(lang, "see", mapOf("list" to sp.joinToString(I18n.listSep(lang))))
        }
        out += I18n.t(lang, "disclaimer")
        return out
    }

    fun readAloud() = say(summary().joinToString(" "))

    fun valueText(key: String): String {
        val v = report.v(key) ?: return "—"
        return "${fmt(v)} ${Data.test[key]?.unit ?: ""}".trim()
    }

    override fun onCleared() { speaker.shutdown(); listener.destroy() }
}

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
    private var nextJob: Job? = null
    var tab by mutableStateOf(Tab.Home)
    var scanning by mutableStateOf(false)
    var lang by mutableStateOf(prefs.getString("lang", "en-IN")!!); private set
    val chat = mutableStateListOf<Msg>()
    var note by mutableStateOf<String?>(null)
    var thinking by mutableStateOf(false)
    var chatPack by mutableStateOf(ChatPack.installed(app))
    var packBusy by mutableStateOf<String?>(null)

    val speaker = Speaker(app)
    val listener = Listener(app)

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
        if (organ != null) {
            val level = eval.regions[organ] ?: "na"
            say("${I18n.organWord(lang, I18n.regionOrgan(organ) ?: organ)}: ${I18n.statusWord(lang, level)}${I18n.stop(lang)}")
            return
        }
        if ("doctor" in h.intents) {
            if (t.sev == "empty") { say(I18n.t(lang, "empty")); return }
            val top = if (t.sev == "emergency") "emergency" else t.specs.firstOrNull { it.key != "emergency" }?.key ?: "gp"
            say(I18n.t(lang, t.sev) + " " + I18n.t(lang, "nearby", mapOf("what" to I18n.specWord(lang, top))))
            tab = Tab.Care; return
        }
        if ("summary" in h.intents) { say(summary().joinToString(" ")); return }
        if (chatPack && !thinking) { askModel(text); return }
        say(I18n.t(lang, "noparse"))
    }

    // ---------------------------------------------------------------- optional on-device language model
    /** What the model may use: this person's results in Organa's own words, nothing else. */
    fun facts(): List<String> {
        val out = mutableListOf<String>()
        report.v("age")?.let { out += "Age ${fmt(it)}" }
        report.v("sex")?.let { out += if (it == 1.0) "Sex male" else "Sex female" }
        eval.labs.forEach { l -> out += "${l.t.label}: ${fmt(l.v)} ${l.t.unit}, ${I18n.statusWord("en-IN", l.level)}. ${l.text}".trim() }
        eval.models.values.filter { it.ran }.forEach { m ->
            out += "Organa model for ${Data.models[m.organ]?.name ?: m.organ}: ${(m.p * 100).roundToInt()}% chance" +
                when (m.conf) { "yes" -> ", likely: worth a follow-up"; "no" -> ", likely clear"; "unsure" -> ", can't tell from these tests"; else -> "" }
        }
        if (eval.triage.sev != "empty") out += "Overall: " + I18n.t("en-IN", eval.triage.sev)
        next?.ranked?.firstOrNull()?.let { out += "Most useful next test: ${it.label}" }
        return out
    }

    private fun askModel(q: String) {
        thinking = true
        val langName = Data.langs.firstOrNull { it.code == lang }?.en ?: "English"
        val f = facts()
        viewModelScope.launch {
            val a = withContext(Dispatchers.Default) { ChatPack.ask(getApplication(), q, f, langName) }
            thinking = false
            if (a.text != null) say(a.text, byModel = true)
            else say(I18n.t(lang, "noparse"))
        }
    }

    fun importPack(uri: android.net.Uri) {
        packBusy = "Copying the model into Organa…"
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { ChatPack.import(getApplication(), uri) }.isSuccess }
            chatPack = ok && ChatPack.installed(getApplication())
            packBusy = if (chatPack) null else "That file could not be used. Pick a MediaPipe .task model."
        }
    }
    fun removePack() { ChatPack.remove(getApplication()); chatPack = false }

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

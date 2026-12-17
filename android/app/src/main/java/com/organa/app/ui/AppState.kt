package com.organa.app.ui

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.organa.app.engine.AliasStore
import com.organa.app.engine.Data
import com.organa.app.engine.Engine
import com.organa.app.engine.Evaluation
import com.organa.app.engine.I18n
import com.organa.app.engine.Report
import com.organa.app.engine.VoiceParser
import com.organa.app.engine.fmt
import org.json.JSONObject

enum class Tab { Home, Report, Talk, Care }
data class Msg(val fromMe: Boolean, val text: String)

class AppState(app: Application) : AndroidViewModel(app) {
    private val prefs: SharedPreferences = app.getSharedPreferences("organa", Context.MODE_PRIVATE)
    val aliases = AliasStore(app)

    init { Data.load(app) }

    var report by mutableStateOf(restore()); private set
    var eval: Evaluation by mutableStateOf(Engine.evaluate(report)); private set
    var tab by mutableStateOf(Tab.Home)
    var scanning by mutableStateOf(false)
    var lang by mutableStateOf(prefs.getString("lang", "en-IN")!!); private set
    val chat = mutableStateListOf<Msg>()
    var note by mutableStateOf<String?>(null)

    val speaker = Speaker(app)
    val listener = Listener(app)

    fun setValues(v: Map<String, Double>) = update(report.with(v))
    fun clear() = update(Report())
    fun remove(key: String) = update(Report(report.values - key))
    fun loadDemo(i: Int) = update(Report(Data.demos[i].second))

    private fun update(r: Report) {
        report = r; eval = Engine.evaluate(r)
        prefs.edit().putString("report", JSONObject(r.values).toString()).apply() // stays on this phone
    }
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
    private fun say(text: String) {
        chat += Msg(false, text)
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
            setValues(h.values)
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
        say(I18n.t(lang, "noparse"))
    }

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

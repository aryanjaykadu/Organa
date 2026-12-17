package com.organa.app.engine

import android.content.Context
import android.net.Uri
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import java.io.File

/**
 * Optional on-device language model (MediaPipe LLM Inference, e.g. Gemma 3 1B int4 `.task`).
 * Not bundled: the person imports a model file they downloaded themselves (Gemma needs its licence
 * accepted). Used only for free-form questions the rule-based assistant can't parse, and only with
 * facts from this person's own report. An answer that mentions a number not in those facts is thrown
 * away, so the model can rephrase what Organa knows but cannot invent values.
 */
object ChatPack {
    private var llm: LlmInference? = null
    private fun file(ctx: Context) = File(ctx.filesDir, "llm/model.task")
    fun installed(ctx: Context) = file(ctx).let { it.exists() && it.length() > 1_000_000 }
    fun sizeMb(ctx: Context) = file(ctx).length() / 1_000_000

    /** Copy the chosen .task file into app storage (slow: run off the main thread). */
    fun import(ctx: Context, uri: Uri) {
        val f = file(ctx); f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "model.part")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
        close(); f.delete(); tmp.renameTo(f)
    }
    fun remove(ctx: Context) { close(); file(ctx).delete() }
    fun close() { llm?.close(); llm = null }

    private fun engine(ctx: Context): LlmInference? {
        llm?.let { return it }
        if (!installed(ctx)) return null
        return try {
            LlmInference.createFromOptions(ctx, LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file(ctx).absolutePath).setMaxTokens(768).build()).also { llm = it }
        } catch (e: Throwable) { null }
    }

    data class Answer(val text: String?, val why: String)

    /** Blocking; call from a background dispatcher. */
    fun ask(ctx: Context, question: String, facts: List<String>, language: String): Answer {
        val e = engine(ctx) ?: return Answer(null, "no model")
        val prompt = """<start_of_turn>user
You explain a lab report to a patient in plain words, in $language. Use ONLY the facts below. Do not add any number that is not in the facts. Do not name medicines or doses. If the facts do not answer the question, say so and suggest asking the doctor. Answer in at most 4 short sentences.

Facts from this person's report (from Organa, a research prototype, not a diagnosis):
${facts.joinToString("\n") { "- $it" }}

Question: $question<end_of_turn>
<start_of_turn>model
"""
        val out = try { e.generateResponse(prompt).trim() } catch (t: Throwable) { return Answer(null, "model error") }
        if (out.isBlank()) return Answer(null, "empty")
        return if (grounded(out, facts)) Answer(out, "ok") else Answer(null, "mentioned a number not in the report")
    }

    private val NUM = Regex("""\d+(?:[.,]\d+)?""")
    /** Every number in the answer must appear in the facts (small counting words like 1-4 aside). */
    fun grounded(answer: String, facts: List<String>): Boolean {
        val have = facts.flatMap { f -> NUM.findAll(f).map { it.value.replace(',', '.').toDouble() }.toList() }.toSet()
        return NUM.findAll(answer).all { m -> val v = m.value.replace(',', '.').toDouble(); v in have || (v <= 4 && v == Math.floor(v)) }
    }
}

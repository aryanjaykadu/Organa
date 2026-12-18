package com.organa.app.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mediapipe.tasks.genai.llminference.PromptTemplates
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import java.io.File

/**
 * Organa's on-device language model, in three tiers. Nothing here touches the network: the app has
 * no internet permission at all.
 *
 *  1. Gemini Nano, built into Android through AICore, on phones that have it (Pixel 10 and newer
 *     flagships). Google's system service manages that model; Organa just asks it.
 *  2. A free open model the person adds once (default: Qwen2.5-0.5B-Instruct, Apache-2.0, 547 MB,
 *     MediaPipe LLM Inference on the CPU). Copied from phone storage, so it works with no internet.
 *  3. Otherwise Organa's own rule-based answers, which always work.
 *
 * Whatever the tier, the model only sees facts from this person's own report, and an answer that
 * mentions a number not in those facts is thrown away: it can rephrase what Organa knows, never
 * invent values.
 */
object ChatPack {
    enum class Tier(val label: String) { NANO("Gemini Nano, built into this phone"), PACK("Open model on this phone"), NONE("Organa's built-in answers") }

    private var llm: LlmInference? = null
    /** The free Qwen pack is built for 1,280 tokens (prompt + answer). Going over crashes natively, so prompts are measured first. */
    private const val CONTEXT = 1280
    private const val ANSWER_ROOM = 320
    private var nano: GenerativeModel? = null
    @Volatile var nanoReady = false; private set

    private fun dir(ctx: Context) = File(ctx.filesDir, "llm").also { it.mkdirs() }
    private fun file(ctx: Context) = File(dir(ctx), "model.task")
    private fun meta(ctx: Context) = File(dir(ctx), "model.name")
    fun installed(ctx: Context) = file(ctx).let { it.exists() && it.length() > 1_000_000 }
    fun sizeMb(ctx: Context) = file(ctx).length() / 1_000_000
    fun modelName(ctx: Context) = meta(ctx).takeIf { it.exists() }?.readText()?.trim().orEmpty().ifEmpty { "model.task" }
    fun tier(ctx: Context) = when { nanoReady -> Tier.NANO; installed(ctx) -> Tier.PACK; else -> Tier.NONE }

    /** Ask AICore whether Gemini Nano is on this phone. Cheap; safe to call on any device. */
    suspend fun probeNano(ctx: Context): Boolean {
        nanoReady = try {
            val m = nano ?: Generation.getClient().also { nano = it }
            when (m.checkStatus()) {
                FeatureStatus.AVAILABLE -> true
                FeatureStatus.DOWNLOADABLE -> { runCatching { m.download().collect { } }; m.checkStatus() == FeatureStatus.AVAILABLE }
                else -> false
            }
        } catch (t: Throwable) { false } // no AICore on this phone
        return nanoReady
    }

    /** Copy a chosen .task file into app storage (slow: run off the main thread). */
    fun import(ctx: Context, uri: Uri) {
        val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "model.task"
        require(name.endsWith(".task", true)) { "not a .task file" }
        val tmp = File(dir(ctx), "model.part")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
        close(); file(ctx).delete(); require(tmp.renameTo(file(ctx))); meta(ctx).writeText(name)
        // make sure it really loads before saying it is installed
        if (engine(ctx) == null) { remove(ctx); error("model did not load") }
    }
    fun remove(ctx: Context) { close(); file(ctx).delete(); meta(ctx).delete() }
    fun close() { llm?.close(); llm = null }

    private fun engine(ctx: Context): LlmInference? {
        llm?.let { return it }
        if (!installed(ctx)) return null
        return try {
            LlmInference.createFromOptions(ctx, LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file(ctx).absolutePath).setMaxTokens(CONTEXT).build()).also { llm = it }
        } catch (e: Throwable) { null }
    }

    data class Answer(val text: String?, val why: String, val tier: Tier = Tier.NONE)

    private const val REWRITE =
        "Rewrite the note below in simple, warm English, speaking to the person directly as \"you\" (never \"the patient\"). Keep every test name, every number and every verdict exactly as written. " +
        "Do not add any fact, cause, medicine or advice that is not in the note, and do not call anything healthy, mild, moderate or severe unless the note does. " +
        "Do not explain what test abbreviations stand for. At most 6 short sentences."

    /** The same chat format as [packPrompt], as session templates (the query is then the bare note). */
    private fun templates(ctx: Context, system: String): PromptTemplates {
        val n = modelName(ctx).lowercase()
        val b = PromptTemplates.builder().setSystemPrefix("").setSystemSuffix("")
        return when {
            "gemma" in n -> b.setUserPrefix("<start_of_turn>user\n$system\n\n").setUserSuffix("<end_of_turn>\n").setModelPrefix("<start_of_turn>model\n").setModelSuffix("<end_of_turn>\n")
            "phi" in n -> b.setUserPrefix("<|system|>\n$system<|end|>\n<|user|>\n").setUserSuffix("<|end|>\n").setModelPrefix("<|assistant|>\n").setModelSuffix("<|end|>\n")
            else -> b.setUserPrefix("<|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n").setUserSuffix("<|im_end|>\n").setModelPrefix("<|im_start|>assistant\n").setModelSuffix("<|im_end|>\n")
        }.build()
    }

    /** Chat format of the model in the pack, from its file name. */
    private fun packPrompt(ctx: Context, system: String, user: String): String {
        val n = modelName(ctx).lowercase()
        return when {
            "gemma" in n -> "<start_of_turn>user\n$system\n\n$user<end_of_turn>\n<start_of_turn>model\n"
            "phi" in n -> "<|system|>\n$system<|end|>\n<|user|>\n$user<|end|>\n<|assistant|>\n"
            else -> "<|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n" // Qwen, SmolLM
        }
    }

    /**
     * Organa writes the answer itself from the report ([note]); the model only rewords it.
     * Rewording is a task a small model does well, unlike reasoning over raw lab values.
     * Call from a background coroutine.
     */
    suspend fun reword(ctx: Context, note: String): Answer {
        val user = "Note: " + note
        var why = "no model"
        if (nanoReady) {
            val out = try { nano?.generateContent("$REWRITE\n\n$user")?.candidates?.firstOrNull()?.text?.let { sentences(it) } } catch (t: Throwable) { null }
            if (!out.isNullOrBlank()) { if (grounded(out, listOf(note))) return Answer(out, "ok", Tier.NANO); why = "mentioned a number not in the report" }
        }
        val e = engine(ctx) ?: return Answer(null, why)
        val prompt = packPrompt(ctx, REWRITE, user)
        // going over the model's context crashes natively, so measure first
        if (runCatching { e.sizeInTokens(prompt) }.getOrDefault(Int.MAX_VALUE) > CONTEXT - ANSWER_ROOM) return Answer(null, "note too long")
        // .task files carry their own chat template, and the litert-community Qwen build's has literal
        // "\n" instead of line breaks, which sends the model into loops. Organa sets the template itself.
        val tpl = templates(ctx, REWRITE)
        fun run(seed: Int, temp: Float) = LlmInferenceSession.createFromOptions(e, LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTemperature(temp).setTopK(20).setRandomSeed(seed).setPromptTemplates(tpl).build())
            .use { ses -> ses.addQueryChunk(user); sentences(clean(ses.generateResponse())) }
        // small models sometimes fall into a loop of blank lines; one retry with another seed
        val out = try { run(7, 0.2f).ifBlank { run(23, 0.4f) } } catch (t: Throwable) { return Answer(null, "model error") }
        if (out.none { it.isLetter() }) return Answer(null, "empty")
        return if (grounded(out, listOf(note))) Answer(out, "ok", Tier.PACK) else Answer(null, "mentioned a number not in the report")
    }

    /** Small models run long: keep the first [n] sentences. */
    private fun sentences(s: String, n: Int = 6): String {
        val parts = Regex("""(?<=[.!?।])\s+""").split(s.trim())
        return parts.take(n).joinToString(" ")
    }
    private fun clean(s: String) = s.replace(Regex("<\\|?(im_end|end|end_of_turn|eot_id)\\|?>.*", RegexOption.DOT_MATCHES_ALL), "")
        .replace("\\n", " ").replace("**", "").replace(Regex("#+\\s*"), "").replace(Regex("(^|\\s)(\\d+\\.|-)\\s+(?=[A-Za-z*])"), " ")
        .replace(Regex("^(Based on the (information|note)[^:]*:|Here is[^:]*:)\\s*", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim().let { if (it.none { c -> c.isLetter() }) "" else it }

    private val NUM = Regex("""\d+(?:[.,]\d+)?""")
    /** Every number in the answer must appear in the facts (small counting numbers 1-4 aside). */
    fun grounded(answer: String, facts: List<String>): Boolean {
        val have = facts.flatMap { f -> NUM.findAll(f).map { it.value.replace(',', '.').toDouble() }.toList() }.toSet()
        return NUM.findAll(answer).all { m -> val v = m.value.replace(',', '.').toDouble(); v in have || (v <= 4 && v == Math.floor(v)) }
    }
}

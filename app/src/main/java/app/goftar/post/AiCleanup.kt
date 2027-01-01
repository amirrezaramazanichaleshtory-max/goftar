package app.goftar.post

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Layer 5 (optional, off by default): text-only cleanup with the user's own key on any OpenAI-compatible
 * /chat/completions endpoint. Only the transcript text is sent, never audio. On any error, timeout or a reply that
 * looks like more than cleanup, the caller inserts the local result.
 */
class AiCleanup(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val timeoutMs: Int = 6000,
) {
    data class Result(val text: String, val usedAi: Boolean, val error: String? = null)

    fun clean(local: String, style: WritingStyle, personalTerms: List<String>): Result {
        if (local.isBlank()) return Result(local, false)
        return try {
            val reply = call(local, style, personalTerms)
            if (isSafe(local, reply)) Result(reply, true) else Result(local, false, "rejected")
        } catch (t: Throwable) {
            Result(local, false, t.javaClass.simpleName + ": " + (t.message ?: ""))
        }
    }

    private fun call(text: String, style: WritingStyle, terms: List<String>): String {
        val url = URL(baseUrl.trimEnd('/') + "/chat/completions")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        if (apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $apiKey")
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPrompt(style, terms)))
                .put(JSONObject().put("role", "user").put("content", text)))
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val resp = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        conn.disconnect()
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
        val content = JSONObject(resp).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        return content.trim().removeSurrounding("\"").removeSurrounding("«", "»").trim()
    }

    companion object {
        fun systemPrompt(style: WritingStyle, terms: List<String>): String = buildString {
            append("You clean up dictated text written by a speech recognizer. The text is Persian (Farsi) with English words mixed in. ")
            append("Rules: 1) Write every English word in Latin script (e.g. میتینگ -> meeting, گیت هاب -> GitHub); keep Persian words in Persian script; keep Persian suffixes attached with a zero-width non-joiner (meeting\u200Cها). ")
            append("2) Fix punctuation using Persian marks (، ؟ ؛) in Persian sentences. ")
            append("3) Remove hesitations and fillers (اِم، اوم، um, uh). ")
            append("4) Apply the speaker's self-corrections: when they say something and then correct it (\"نه، یعنی ...\", \"ببخشید ...\", \"I mean ...\"), keep only the corrected version. ")
            append("NEVER translate, summarize, answer, explain, add content, or change the meaning or the colloquial register. ")
            append("Output only the cleaned text, nothing else.")
            when (style) {
                WritingStyle.CASUAL -> append(" Style: casual chat; no period at the very end.")
                WritingStyle.FORMAL -> append(" Style: tidy, complete sentences, but keep the speaker's own words.")
                WritingStyle.RAW -> append(" Style: change as little as possible; do not add punctuation.")
                WritingStyle.DEFAULT -> {}
            }
            if (terms.isNotEmpty()) append(" Spell these terms exactly like this: ").append(terms.take(80).joinToString(", ")).append('.')
        }

        /** Guard against an endpoint that translates, answers or pads: length and script must stay close. */
        fun isSafe(input: String, output: String): Boolean {
            if (output.isBlank()) return false
            val a = input.filter { it.isLetterOrDigit() }.length.coerceAtLeast(1)
            val b = output.filter { it.isLetterOrDigit() }.length
            val ratio = b.toDouble() / a
            if (ratio < 0.5 || ratio > 1.35 && b - a > 12) return false
            // Persian input must stay mostly Persian (translation to English would flip this).
            val inFa = input.count { PersianText.isPersianLetter(it) }
            val outFa = output.count { PersianText.isPersianLetter(it) }
            if (inFa > 10 && outFa < inFa * 0.4) return false
            return true
        }
    }
}

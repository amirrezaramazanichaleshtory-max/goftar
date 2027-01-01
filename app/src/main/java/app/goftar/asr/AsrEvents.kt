package app.goftar.asr

import org.json.JSONArray
import org.json.JSONObject

/** One recognized word with its time span in seconds (from the start of the session). */
data class AsrWord(val text: String, val start: Double, val end: Double, val join: Boolean = false)

/** The events tinyasr_session_push / tinyasr_session_finish return (see tinyasr.h). */
sealed interface AsrEvent {
    /** Final words, appended. */
    data class Commit(val words: List<AsrWord>) : AsrEvent
    /** At finish when tinypar is set: replaces all committed words of the session. */
    data class Replace(val words: List<AsrWord>) : AsrEvent
    /** Words not final yet; replaces the previous partial. */
    data class Partial(val open: List<AsrWord>, val tail: List<AsrWord>) : AsrEvent
    /** End-of-turn head at a pause; p > 0.5 means the sentence ends. */
    data class EndOfUtterance(val at: Double, val p: Double) : AsrEvent
}

object AsrJson {
    fun parseEvents(json: String?): List<AsrEvent> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = JSONArray(json)
        val out = ArrayList<AsrEvent>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            when (o.optString("type")) {
                "commit" -> out += AsrEvent.Commit(words(o.optJSONArray("words")))
                "replace" -> out += AsrEvent.Replace(words(o.optJSONArray("words")))
                "partial" -> out += AsrEvent.Partial(words(o.optJSONArray("open")), words(o.optJSONArray("tail")))
                "eou" -> out += AsrEvent.EndOfUtterance(o.optDouble("at", 0.0), o.optDouble("p", 0.0))
            }
        }
        return out
    }

    /** tinyasr_file_next: a JSON array of {"text","start","end"}. */
    fun parseWords(json: String?): List<AsrWord> = if (json.isNullOrBlank()) emptyList() else words(JSONArray(json))

    private fun words(arr: JSONArray?): List<AsrWord> {
        if (arr == null) return emptyList()
        val out = ArrayList<AsrWord>(arr.length())
        for (i in 0 until arr.length()) {
            val w: JSONObject = arr.getJSONObject(i)
            out += AsrWord(w.optString("text"), w.optDouble("start", 0.0), w.optDouble("end", 0.0), w.optBoolean("join", false))
        }
        return out
    }

    /** Joins words the way tinyasr means them: a space before each word unless it has join=true; "\n" words break lines. */
    fun join(words: List<AsrWord>): String {
        val sb = StringBuilder()
        for (w in words) {
            val isBreak = w.text == "\n" || w.text == "\n\n"
            if (sb.isNotEmpty() && !w.join && !isBreak && !sb.endsWith("\n")) sb.append(' ')
            sb.append(w.text)
        }
        return sb.toString()
    }
}

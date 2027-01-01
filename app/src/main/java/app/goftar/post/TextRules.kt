package app.goftar.post

/** Filler words and hesitations, Persian and English. Whole tokens only. */
object FillerRemover {
    private val fillers = setOf(
        "اممم", "امم", "اِم", "اِ", "ااا", "اا", "آآ", "آآآ", "ا", "اوم", "اومم", "هوم", "همم", "هممم", "اهم", "ااام", "اه‌ه",
        "um", "umm", "uh", "uhh", "uhm", "erm", "er", "hmm", "hm", "mm", "ah",
    )

    fun remove(text: String): String {
        val tokens = PersianText.tokenize(text)
        val kept = ArrayList<PersianText.Token>(tokens.size)
        for (t in tokens) {
            val k = PersianText.key(t.core)
            if (k in fillers || isStretchedHesitation(k)) {
                // Keep sentence punctuation that was attached to the filler on the previous word.
                if (t.trail.isNotBlank() && kept.isNotEmpty()) {
                    val prev = kept.removeAt(kept.size - 1)
                    if (prev.trail.isEmpty()) kept += prev.copy(trail = t.trail.trim()) else kept += prev
                }
                continue
            }
            kept += t
        }
        // A leading "،" or "," left behind by a removed opener.
        return PersianText.join(kept).trimStart('،', ',', ' ')
    }

    /** "اااااا", "ممممم", "uhhhh": one or two letters stretched out. */
    private fun isStretchedHesitation(k: String): Boolean {
        if (k.length < 3) return false
        val letters = k.toSet()
        return letters.size <= 2 && letters.all { it in "اآمهuhmae" } && k.length >= 3 && (letters.size == 1 || k.length >= 4)
    }
}

/**
 * Punctuation fixes. tinyasr already writes punctuation and capitals; this layer makes it Persian-correct:
 * Persian comma / question mark / semicolon after Persian words, no space before punctuation, a closing mark at the end.
 * Optional spoken commands ("نقطه", "علامت سوال", "خط بعد") are off by default because they are ordinary words too.
 */
object Punctuation {
    private val spokenCommands = linkedMapOf(
        "علامت سوال" to "؟", "علامت تعجب" to "!", "نقطه ویرگول" to "؛", "دو نقطه" to ":",
        "ویرگول" to "،", "نقطه" to ".", "خط بعد" to "\n", "خط جدید" to "\n", "پاراگراف جدید" to "\n\n",
        "question mark" to "?", "exclamation mark" to "!", "comma" to ",", "period" to ".", "full stop" to ".", "new line" to "\n",
    )

    fun apply(text: String, spokenPunctuation: Boolean = false, closeSentence: Boolean = true): String {
        var t = text
        if (spokenPunctuation) t = applySpoken(t)
        // Latin punctuation after a Persian word becomes Persian.
        t = Regex("([\\u0621-\\u065F\\u066E-\\u06D5\\u200C])\\s*,").replace(t) { it.groupValues[1] + "،" }
        t = Regex("([\\u0621-\\u065F\\u066E-\\u06D5\\u200C])\\s*\\?").replace(t) { it.groupValues[1] + "؟" }
        t = Regex("([\\u0621-\\u065F\\u066E-\\u06D5\\u200C])\\s*;").replace(t) { it.groupValues[1] + "؛" }
        // No space before punctuation, one space after (not before a digit, not inside numbers like 3.5).
        t = Regex("\\s+([،؛؟!.,:;?])").replace(t) { it.groupValues[1] }
        t = Regex("([،؛؟!])(?=[^\\s\\d،؛؟!.,:;?\"')»])").replace(t) { it.groupValues[1] + " " }
        t = Regex("([,;?])(?=\\p{L})").replace(t) { it.groupValues[1] + " " }
        t = Regex("[ \\t]{2,}").replace(t, " ").trim()
        // Doubled marks from spoken commands or the model.
        t = Regex("([.،؟!])\\1+").replace(t) { it.groupValues[1] }
        if (closeSentence && t.isNotEmpty() && t.last().let { it.isLetterOrDigit() || it == '\u200C' }) t += "."
        return t
    }

    fun applySpoken(text: String): String {
        var t = text
        for ((phrase, mark) in spokenCommands) {
            val re = Regex("(^|\\s)" + Regex.escape(phrase) + "(?=$|\\s|[.،؟!])", RegexOption.IGNORE_CASE)
            t = re.replace(t) { mark }
        }
        return t.replace(Regex("[ \\t]*\\n[ \\t]*"), "\n")
    }

    /** Capitalizes the first Latin letter of each sentence when a sentence starts in English. */
    fun capitalizeLatinSentenceStarts(text: String): String {
        val sb = StringBuilder(text)
        var atStart = true
        for (i in sb.indices) {
            val c = sb[i]
            if (atStart && c.isLetter()) {
                if (c in 'a'..'z') sb.setCharAt(i, c.uppercaseChar())
                atStart = false
            } else if (c == '.' || c == '?' || c == '!' || c == '؟' || c == '\n') {
                atStart = true
            }
        }
        return sb.toString()
    }
}

/** A voice snippet: saying the trigger inserts the expansion. */
data class Snippet(val trigger: String, val expansion: String)

object SnippetExpander {
    /** The whole utterance equals a trigger, or a trigger appears as a whole phrase. Longest trigger first. */
    fun expand(text: String, snippets: List<Snippet>): String {
        if (snippets.isEmpty()) return text
        val clean = PersianText.key(text.trim().trimEnd('.', '؟', '?', '!', '،', ','))
        snippets.firstOrNull { PersianText.key(it.trigger) == clean }?.let { return it.expansion }
        var t = text
        for (s in snippets.sortedByDescending { it.trigger.length }) {
            val trig = s.trigger.trim()
            if (trig.isEmpty()) continue
            val pattern = trig.split(Regex("\\s+")).joinToString("[\\s\\u200C]+") { Regex.escape(PersianText.normalize(it)) }
            val re = Regex("(?<![\\p{L}\\p{N}])$pattern(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            t = re.replace(PersianText.normalize(t)) { s.expansion.replace("$", "\\$") }
        }
        return t
    }
}

/** Writing style per app. */
enum class WritingStyle(val id: String) {
    /** Leave the text as recognized (after the other layers). */
    DEFAULT("default"),
    /** Chat: no final period, relaxed. */
    CASUAL("casual"),
    /** Email, documents: sentences closed and capitalized. */
    FORMAL("formal"),
    /** Code, terminals, search boxes: no punctuation added or changed. */
    RAW("raw");

    companion object {
        fun from(id: String?) = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

object StyleApplier {
    fun apply(text: String, style: WritingStyle): String = when (style) {
        WritingStyle.DEFAULT -> text
        WritingStyle.CASUAL -> text.trimEnd().let { if (it.endsWith(".") && !it.endsWith("..")) it.dropLast(1) else it }
        WritingStyle.FORMAL -> Punctuation.capitalizeLatinSentenceStarts(text).let {
            if (it.isNotEmpty() && it.last().isLetterOrDigit()) "$it." else it
        }
        WritingStyle.RAW -> text
    }
}

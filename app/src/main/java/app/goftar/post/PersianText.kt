package app.goftar.post

/** Persian script helpers shared by the post-processing layers. Pure Kotlin, unit-tested on the JVM. */
object PersianText {
    const val ZWNJ = '\u200C'

    private val diacritics = Regex("[\u064B-\u065F\u0670\u0640]") // harakat, superscript alef, tatweel

    /** Canonical Persian letters: Arabic yeh/kaf to Persian, drop diacritics and tatweel, unify spaces. */
    fun normalize(s: String): String {
        var t = s.replace('\u064A', 'ی').replace('\u0649', 'ی').replace('\u0643', 'ک')
            .replace('\u0629', 'ه').replace('\u06C0', 'ه')
        t = diacritics.replace(t, "")
        return t
    }

    /** Key used for lexicon lookups: normalized, ZWNJ and spaces collapsed to one space, lowercase Latin. */
    fun key(s: String): String =
        normalize(s).replace(ZWNJ, ' ').replace(Regex("\\s+"), " ").trim().lowercase()

    fun isPersianLetter(c: Char): Boolean = c in '\u0600'..'\u06FF' && c.isLetter() || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF'

    fun isLatinLetter(c: Char): Boolean = (c in 'a'..'z') || (c in 'A'..'Z')

    fun hasPersian(s: String): Boolean = s.any { isPersianLetter(it) }
    fun hasLatin(s: String): Boolean = s.any { isLatinLetter(it) }

    /** Is the character a word character (letters, digits, ZWNJ, apostrophe, hyphen inside words)? */
    fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == ZWNJ || c == '\'' || c == '’' || c == '-' || c == '_'

    /**
     * A token: leading punctuation, the word core, trailing punctuation. Splitting on whitespace keeps the layers
     * from ever touching part of a word.
     */
    data class Token(val lead: String, val core: String, val trail: String) {
        override fun toString() = lead + core + trail
    }

    private val leadRe = Regex("^[^\\p{L}\\p{N}]+")
    private val trailRe = Regex("[^\\p{L}\\p{N}\u200C]+$")

    fun tokenize(s: String): List<Token> {
        val out = ArrayList<Token>()
        for (m in Regex("\n+|[^\\s]+").findAll(s)) {
            val part = m.value
            if (part.startsWith("\n")) { out += Token("", "", part); continue }
            val lead = leadRe.find(part)?.value ?: ""
            val rest = part.substring(lead.length)
            val trail = trailRe.find(rest)?.value ?: ""
            val core = rest.substring(0, rest.length - trail.length)
            out += Token(lead, core.trimEnd(ZWNJ), trail)
        }
        return out
    }

    /** Rejoins tokens with single spaces, keeping line breaks tinyasr inserted as their own tokens. */
    fun join(tokens: List<Token>): String {
        val sb = StringBuilder()
        for (t in tokens) {
            val s = t.toString()
            if (s.isEmpty()) continue
            if (sb.isNotEmpty() && !sb.endsWith("\n") && !s.startsWith("\n")) sb.append(' ')
            sb.append(s)
        }
        return sb.toString()
    }
}

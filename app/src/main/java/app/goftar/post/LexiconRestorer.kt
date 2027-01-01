package app.goftar.post

import app.goftar.post.PersianText.ZWNJ

/**
 * Layer 3: writes English words the recognizer spelled in Persian script back in Latin script.
 *
 * - Whole words and phrases only (longest phrase first); never part of a word.
 * - Persian suffixes stay Persian, joined with a ZWNJ: "میتینگ‌هامون" -> "meeting‌هامون".
 * - Words in the never-convert list are left alone.
 * - Punctuation around a word is kept; Persian punctuation is untouched.
 */
class LexiconRestorer(private val lexicon: Lexicon) {

    /** Plural, possessive, ezafe and object suffixes, longest first. */
    private val suffixes = listOf(
        "هایشان", "هایتان", "هایمان", "هاشون", "هاتون", "هامون", "هایی", "هایش", "هایم", "هایت",
        "های", "هام", "هات", "هاش", "ها",
        "شون", "تون", "مون", "شان", "تان", "مان",
        "ای", "ام", "ات", "اش", "یی",
        "ی", "م", "ت", "ش", "و",
    )

    fun restore(text: String): String {
        val tokens = PersianText.tokenize(text)
        if (tokens.isEmpty()) return text
        val out = ArrayList<PersianText.Token>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.core.isEmpty() || !PersianText.hasPersian(t.core)) { out += t; i++; continue }
            var matched = false
            // Phrases: tokens i..i+n-1, only when no sentence punctuation sits between them.
            val maxN = minOf(lexicon.maxPhraseTokens, tokens.size - i)
            for (n in maxN downTo 2) {
                val span = tokens.subList(i, i + n)
                if (span.dropLast(1).any { it.trail.isNotEmpty() } || span.drop(1).any { it.lead.isNotEmpty() }) continue
                val last = span.last()
                val head = span.dropLast(1).joinToString(" ") { it.core }
                val hit = matchWithSuffix(head, last.core)
                if (hit != null) {
                    out += PersianText.Token(span.first().lead, hit, last.trail)
                    i += n
                    matched = true
                    break
                }
            }
            if (matched) continue
            val hit = matchWithSuffix(null, t.core)
            out += if (hit != null) PersianText.Token(t.lead, hit, t.trail) else t
            i++
        }
        return PersianText.join(out)
    }

    /** head: the earlier words of a phrase (or null); last: the final word, which may carry a suffix. */
    private fun matchWithSuffix(head: String?, last: String): String? {
        fun full(w: String) = if (head == null) w else "$head $w"
        val whole = PersianText.key(full(last))
        if (whole in lexicon.neverConvert) return null
        lexicon.byPersian[whole]?.let { return it }

        // Suffix split: explicit ZWNJ first ("میتینگ‌ها"), then attached suffixes ("میتینگها").
        val z = last.indexOf(ZWNJ)
        if (z > 0) {
            val stem = last.substring(0, z)
            val suf = last.substring(z + 1)
            val k = PersianText.key(full(stem))
            if (k !in lexicon.neverConvert && isSuffixChain(suf)) {
                lexicon.byPersian[k]?.let { return it + ZWNJ + suf }
            }
        }
        for (suf in suffixes) {
            if (!last.endsWith(suf) || last.length - suf.length < 2) continue
            val stem = last.substring(0, last.length - suf.length)
            // Single-letter suffixes are ambiguous: require a stem of at least 4 letters.
            if (suf.length == 1 && stem.length < 4) continue
            val k = PersianText.key(full(stem))
            if (k in lexicon.neverConvert) continue
            val en = lexicon.byPersian[k] ?: continue
            // "پروژه‌ای" style: a stem ending in ه takes ی/ای after a ZWNJ; otherwise ZWNJ always separates scripts.
            return en + ZWNJ + suf
        }
        return null
    }

    private fun isSuffixChain(s: String): Boolean {
        if (s.isEmpty()) return false
        val parts = s.split(ZWNJ)
        return parts.all { p -> p.isNotEmpty() && (p in suffixes || suffixes.any { p.startsWith(it) && p.removePrefix(it) in suffixes }) }
    }
}

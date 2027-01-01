package app.goftar.post

import app.goftar.asr.AsrWord

/**
 * Rough sound skeletons for comparing a Persian-script word with an English word: consonants only, grouped into
 * classes that Persian speakers and the recognizer mix up (k/g/q, t/d, p/b, s/z, ...). Vowels and the
 * vowel-like letters (ا و ی / a e i o u w y h) are dropped because Persian script leaves most vowels unwritten.
 */
object Phonetic {
    fun persian(word: String): String {
        val sb = StringBuilder()
        for (c in PersianText.normalize(word)) {
            val code = when (c) {
                'ب', 'پ' -> 'P'
                'ت', 'ط', 'د' -> 'T'
                'ث', 'س', 'ص', 'ز', 'ذ', 'ض', 'ظ' -> 'S'
                'ج', 'چ', 'ژ' -> 'J'
                'ش' -> 'X'
                'خ', 'ق', 'غ', 'ک', 'گ' -> 'K'
                'ف' -> 'F'
                'ل' -> 'L'
                'م' -> 'M'
                'ن' -> 'N'
                'ر' -> 'R'
                'و' -> 'V' // v or a vowel: compared both ways in [similarity]
                else -> null // ا آ ی ه ح ع ء and non-letters
            }
            if (code != null && (sb.isEmpty() || sb.last() != code)) sb.append(code)
        }
        return sb.toString()
    }

    fun english(word: String): String {
        var w = word.lowercase().filter { it in 'a'..'z' }
        w = w.replace("tion", "shn").replace("sion", "shn").replace("ph", "f").replace("ck", "k")
            .replace("sh", "X").replace("ch", "J").replace("th", "t").replace("qu", "k").replace("x", "ks")
            .replace("gh", "").replace("wr", "r").replace("kn", "n")
        val sb = StringBuilder()
        for ((i, c) in w.withIndex()) {
            val next = w.getOrNull(i + 1)
            val code = when (c) {
                'b', 'p' -> 'P'
                't', 'd' -> 'T'
                's', 'z' -> 'S'
                'c' -> if (next == 'e' || next == 'i' || next == 'y') 'S' else 'K'
                'k', 'g', 'q' -> if (c == 'g' && (next == 'e' || next == 'i') && i > 0) 'J' else 'K'
                'j', 'J' -> 'J'
                'X' -> 'X'
                'f' -> 'F'
                'v', 'w' -> 'V'
                'l' -> 'L'
                'm' -> 'M'
                'n' -> 'N'
                'r' -> 'R'
                else -> null
            }
            if (code != null && (sb.isEmpty() || sb.last() != code)) sb.append(code)
        }
        return sb.toString()
    }

    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val d = levenshtein(a, b)
        return 1.0 - d.toDouble() / maxOf(a.length, b.length)
    }

    fun levenshtein(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return prev[b.length]
    }

    /** Do the two sound alike enough? Short skeletons need an exact match. */
    fun matches(persianWord: String, englishWord: String, threshold: Double = 0.67): Boolean {
        val p = persian(persianWord)
        val e = english(englishWord)
        // Persian و is either v or a vowel (o/u): try the skeletons with and without it.
        return match(p, e, threshold) || match(dedupe(p.replace("V", "")), dedupe(e.replace("V", "")), threshold)
    }

    private fun match(p: String, e: String, threshold: Double): Boolean {
        if (p.length < 2 || e.length < 2) return false
        if (minOf(p.length, e.length) <= 3) return p == e
        return similarity(p, e) >= threshold
    }

    private fun dedupe(s: String): String = buildString { for (c in s) if (isEmpty() || last() != c) append(c) }
}

/**
 * Layer 4 (experimental, off by default): the same audio decoded again with lang="en". A Persian-script word is
 * replaced by the English words that overlap it in time only when the English candidate is a known word (lexicon or
 * personal dictionary) AND it sounds like the Persian word.
 */
class DualPassMerger(private val knownEnglish: Set<String>) {

    fun merge(fa: List<AsrWord>, en: List<AsrWord>): List<AsrWord> {
        if (fa.isEmpty() || en.isEmpty()) return fa
        val out = ArrayList<AsrWord>(fa.size)
        var i = 0
        while (i < fa.size) {
            val w = fa[i]
            val core = PersianText.tokenize(w.text).firstOrNull()
            if (core == null || !PersianText.hasPersian(core.core)) { out += w; i++; continue }
            // Try two Persian words against the English words overlapping them (phrases like "پول ریکوئست"), then one.
            var done = false
            for (n in 2 downTo 1) {
                if (i + n > fa.size) continue
                val span = fa.subList(i, i + n)
                if (span.dropLast(1).any { PersianText.tokenize(it.text).firstOrNull()?.trail?.isNotEmpty() == true }) continue
                val start = span.first().start
                val end = span.last().end
                val cands = en.filter { w ->
                    val ov = overlap(w.start, w.end, start, end)
                    (ov > 0.0 && ov >= 0.5 * minOf(w.end - w.start, end - start)) || near(w, start, end)
                }
                if (cands.isEmpty() || cands.size > 3) continue
                val enText = cands.joinToString(" ") { stripPunct(it.text) }.trim()
                if (enText.isEmpty() || !isKnown(enText)) continue
                val faText = span.joinToString(" ") { PersianText.tokenize(it.text).firstOrNull()?.core ?: it.text }
                if (!Phonetic.matches(faText, enText)) continue
                val lastTok = PersianText.tokenize(span.last().text).lastOrNull()
                val lead = PersianText.tokenize(span.first().text).firstOrNull()?.lead ?: ""
                out += AsrWord(lead + canonical(enText) + (lastTok?.trail ?: ""), start, end)
                i += n
                done = true
                break
            }
            if (!done) { out += w; i++ }
        }
        return out
    }

    private fun stripPunct(s: String) = s.trim().trim('.', ',', '?', '!', ';', ':', '"', '\'')

    private fun isKnown(s: String) = s.lowercase() in knownEnglish

    /** Keep the lexicon's spelling ("GitHub") when the English pass wrote "github". */
    private fun canonical(s: String): String = canonicalCase[s.lowercase()] ?: s
    private val canonicalCase = HashMap<String, String>()
    fun withCanonical(forms: Collection<String>): DualPassMerger { forms.forEach { canonicalCase[it.lowercase()] = it }; return this }

    private fun overlap(a0: Double, a1: Double, b0: Double, b1: Double): Double = maxOf(0.0, minOf(a1, b1) - maxOf(a0, b0))

    /** tinyasr's word times are short spans: an English word starting from 120 ms before the Persian span until its end belongs to it. */
    private fun near(w: AsrWord, start: Double, end: Double) = w.start >= start - 0.12 && w.start < end
}

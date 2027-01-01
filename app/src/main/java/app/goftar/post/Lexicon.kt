package app.goftar.post

import org.json.JSONObject

/** One English word or phrase and the Persian-script spellings the recognizer writes for it. */
data class LexiconEntry(
    val english: String,
    val persian: List<String>,
    val category: String = "",
    val enabled: Boolean = true,
)

/**
 * The bundled lexicon (assets/lexicon_en_fa.json) merged with the user's edits. [neverConvert] holds established
 * Persian words that must stay in Persian script even if some entry spells them.
 */
class Lexicon(entries: List<LexiconEntry>, neverConvert: Collection<String>) {
    val entries: List<LexiconEntry> = entries
    val neverConvert: Set<String> = neverConvert.map { PersianText.key(it) }.toSet()

    /** Persian key ("پول ریکوئست") -> English ("pull request"). */
    val byPersian: Map<String, String>
    /** Longest phrase, in tokens, among the keys. */
    val maxPhraseTokens: Int
    /** Lower-case English forms, for "is this a known English word" checks. */
    val englishWords: Set<String>

    init {
        val m = HashMap<String, String>()
        var maxTok = 1
        for (e in entries) {
            if (!e.enabled) continue
            for (p in e.persian) {
                val k = PersianText.key(p)
                if (k.isEmpty() || k in this.neverConvert) continue
                m[k] = e.english
                maxTok = maxOf(maxTok, k.count { it == ' ' } + 1)
            }
        }
        byPersian = m
        maxPhraseTokens = maxTok
        englishWords = entries.filter { it.enabled }.flatMap { e ->
            listOf(e.english.lowercase()) + e.english.lowercase().split(' ', '-')
        }.toSet()
    }

    /** The user's edits win: same English (case-insensitive) replaces the bundled entry; disabled ones drop out. */
    fun withOverrides(overrides: List<LexiconEntry>, extraNeverConvert: Collection<String> = emptyList()): Lexicon {
        val byEn = LinkedHashMap<String, LexiconEntry>()
        for (e in entries) byEn[e.english.lowercase()] = e
        for (o in overrides) byEn[o.english.lowercase()] = o
        return Lexicon(byEn.values.toList(), neverConvert + extraNeverConvert)
    }

    companion object {
        fun fromJson(json: String): Lexicon {
            val root = JSONObject(json)
            val arr = root.getJSONArray("entries")
            val list = ArrayList<LexiconEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val fa = o.getJSONArray("fa")
                list += LexiconEntry(
                    english = o.getString("en"),
                    persian = (0 until fa.length()).map { fa.getString(it) },
                    category = o.optString("cat"),
                )
            }
            val nc = root.optJSONArray("never_convert")
            val never = if (nc == null) emptyList() else (0 until nc.length()).map { nc.getString(it) }
            return Lexicon(list, never)
        }
    }
}

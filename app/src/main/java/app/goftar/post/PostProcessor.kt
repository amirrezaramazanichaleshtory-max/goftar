package app.goftar.post

/** What the local post-processing does; built from the user's settings for each dictation. */
data class PostOptions(
    val removeFillers: Boolean = true,
    val autoPunctuation: Boolean = true,
    val spokenPunctuation: Boolean = false,
    val lexiconRestore: Boolean = true,
    val style: WritingStyle = WritingStyle.DEFAULT,
    val snippets: List<Snippet> = emptyList(),
)

/**
 * The local (offline) text pipeline applied to what tinyasr returns:
 * fillers -> snippets -> lexicon restore (layer 3) -> punctuation -> per-app style.
 * Layers 1-2 (model + context biasing) happen in the engine, layer 4 before this (on word timings), layer 5 (AI) after.
 */
class PostProcessor(private val lexicon: Lexicon) {
    private val restorer = LexiconRestorer(lexicon)

    fun process(raw: String, o: PostOptions): String {
        var t = PersianText.normalize(raw).replace("...", "…").trim()
        if (t.isEmpty()) return t
        // tinyasr marks a sentence cut off mid-thought with "..."; drop that marker from inserted text.
        t = t.removeSuffix("…").trimEnd()
        if (o.removeFillers) t = FillerRemover.remove(t)
        if (o.snippets.isNotEmpty()) t = SnippetExpander.expand(t, o.snippets)
        if (o.lexiconRestore) t = restorer.restore(t)
        if (o.style == WritingStyle.RAW) return t.trim()
        if (o.autoPunctuation) {
            t = Punctuation.apply(t, o.spokenPunctuation, closeSentence = true)
            // A question in a Persian sentence ends with the Persian question mark even after an English word.
            if (t.endsWith("?") && PersianText.hasPersian(t)) t = t.dropLast(1) + "؟"
        } else if (o.spokenPunctuation) {
            t = Punctuation.applySpoken(t)
        }
        t = StyleApplier.apply(t, o.style)
        return t.trim()
    }

    /** Cheap version for the live preview while the user is still talking. */
    fun preview(raw: String, lexiconRestore: Boolean): String {
        val t = PersianText.normalize(raw)
        return if (lexiconRestore) restorer.restore(t) else t
    }

    /** Joins a dictated piece onto text already before the cursor with the right spacing. */
    companion object {
        fun spacingBefore(before: CharSequence?, piece: String): String {
            if (before.isNullOrEmpty() || piece.isEmpty()) return piece
            val last = before.last()
            return if (last.isWhitespace() || piece.first().isWhitespace() || piece.first() in ".،,؟?!؛;:)") piece else " $piece"
        }
    }
}

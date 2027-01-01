package app.goftar.post

import app.goftar.asr.AsrJson
import app.goftar.asr.AsrWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualPassTest {
    @Test fun phoneticMatches() {
        assertTrue(Phonetic.matches("میتینگ", "meeting"))
        assertTrue(Phonetic.matches("پول ریکویست", "pull request"))
        assertTrue(Phonetic.matches("ریویو", "review"))
        assertTrue(Phonetic.matches("دیپلوی", "deploy"))
        assertFalse(Phonetic.matches("دانشگاه", "meeting"))
        assertFalse(Phonetic.matches("کتاب", "review"))
    }

    @Test fun replacesOnlyKnownAndSimilar() {
        val fa = listOf(
            AsrWord("امروز", 0.16, 0.20), AsrWord("یه", 0.48, 0.64), AsrWord("میتینگ", 0.64, 1.12),
            AsrWord("دارم", 1.12, 1.36), AsrWord("کتاب", 1.40, 1.80),
        )
        val en = listOf(
            AsrWord("Emruz", 0.16, 0.30), AsrWord("a", 0.48, 0.60), AsrWord("meeting", 0.66, 1.10),
            AsrWord("darm", 1.12, 1.30), AsrWord("cat", 1.42, 1.70),
        )
        val merged = DualPassMerger(setOf("meeting", "cat")).merge(fa, en)
        // "cat" is known but does not sound like "کتاب"; "Emruz" sounds like "امروز" but is not a known word.
        assertEquals("امروز یه meeting دارم کتاب", AsrJson.join(merged))
    }

    @Test fun keepsPunctuationAndCanonicalCase() {
        val fa = listOf(AsrWord("گیتهاب.", 0.5, 0.9))
        val en = listOf(AsrWord("github", 0.5, 0.9))
        val merged = DualPassMerger(setOf("github")).withCanonical(listOf("GitHub")).merge(fa, en)
        assertEquals("GitHub.", AsrJson.join(merged))
    }

    @Test fun parsesEventsJson() {
        val ev = AsrJson.parseEvents("""[{"type":"commit","words":[{"text":"سلام،","start":0.20,"end":0.32}]},{"type":"partial","open":[{"text":"حال","start":0.6,"end":0.64}],"tail":[]},{"type":"eou","at":3.1,"p":0.93}]""")
        assertEquals(3, ev.size)
        assertEquals("سلام،", (ev[0] as app.goftar.asr.AsrEvent.Commit).words[0].text)
        assertEquals(0.93, (ev[2] as app.goftar.asr.AsrEvent.EndOfUtterance).p, 1e-9)
    }
}

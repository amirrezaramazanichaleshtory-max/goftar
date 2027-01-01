package app.goftar.post

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class PostProcessorTest {
    companion object {
        const val Z = "\u200C"
        lateinit var lexicon: Lexicon
        lateinit var restorer: LexiconRestorer
        lateinit var pp: PostProcessor

        @BeforeClass
        @JvmStatic
        fun load() {
            val f = listOf("src/main/assets/lexicon_en_fa.json", "app/src/main/assets/lexicon_en_fa.json").map(::File).first { it.exists() }
            lexicon = Lexicon.fromJson(f.readText())
            restorer = LexiconRestorer(lexicon)
            pp = PostProcessor(lexicon)
        }
    }

    // ---- the core requirement ----

    @Test fun coreSentenceFromRecognizerOutput() {
        // What tinyasr (en-fa, lang=fa) actually returned for a synthesized reading of the core sentence,
        // with its misheard "ریو" replaced by the correct "ریویو".
        val raw = "امروز یه میتینگ دارم و باید پول ریکوئست رو ریویو کنم."
        assertEquals("امروز یه meeting دارم و باید pull request رو review کنم.", pp.process(raw, PostOptions()))
    }

    @Test fun lexiconHasAtLeast400Entries() = assertTrue(lexicon.entries.size >= 400)

    @Test fun phraseBeatsSingleWords() {
        assertEquals("pull request", restorer.restore("پول ریکویست"))
        assertEquals("code review", restorer.restore("کد ریویو"))
        assertEquals("GitHub", restorer.restore("گیت هاب"))
        assertEquals("GitHub", restorer.restore("گیت${Z}هاب"))
    }

    // ---- suffixes and ZWNJ ----

    @Test fun pluralWithZwnj() = assertEquals("meeting${Z}ها", restorer.restore("میتینگ${Z}ها"))
    @Test fun pluralAttached() = assertEquals("meeting${Z}ها", restorer.restore("میتینگها"))
    @Test fun pluralWithSpace() = assertEquals("meeting ها", restorer.restore("میتینگ ها"))
    @Test fun hayeEzafe() = assertEquals("task${Z}های امروز", restorer.restore("تسک‌های امروز"))
    @Test fun possessiveM() = assertEquals("laptop${Z}م خراب شد", restorer.restore("لپتاپم خراب شد"))
    @Test fun possessiveSh() = assertEquals("deadline${Z}ش فرداست", restorer.restore("ددلاینش فرداست"))
    @Test fun chainedSuffix() = assertEquals("meeting${Z}هامون", restorer.restore("میتینگ‌هامون"))
    @Test fun suffixOnPhrase() = assertEquals("pull request${Z}ها", restorer.restore("پول ریکوئست‌ها"))
    @Test fun punctuationKept() = assertEquals("«review»، بعد commit.", restorer.restore("«ریویو»، بعد کامیت."))

    // ---- false positives ----

    @Test fun moneyIsNotPull() = assertEquals("پول ندارم", restorer.restore("پول ندارم"))
    @Test fun establishedWordsStayPersian() {
        assertEquals("فایل رو روی کامپیوتر بذار", restorer.restore("فایل رو روی کامپیوتر بذار"))
        assertEquals("با تلفن به بانک زنگ زدم", restorer.restore("با تلفن به بانک زنگ زدم"))
        assertEquals("تست کرونا دادم", restorer.restore("تست کرونا دادم"))
    }
    @Test fun noPartialWordMatch() {
        // "باگ" must not match inside "باغ"-like words or longer words.
        assertEquals("باغچه", restorer.restore("باغچه"))
        assertEquals("تسکین", restorer.restore("تسکین")) // "relief", contains تسک
        assertEquals("برنامه", restorer.restore("برنامه"))
    }
    @Test fun shortStemWithSingleLetterSuffixIgnored() {
        // "اپم" would be app+م but 2-letter stems with one-letter suffixes are too ambiguous.
        assertEquals("اپم", restorer.restore("اپم"))
    }
    @Test fun neverConvertWinsOverUserEntry() {
        val lx = lexicon.withOverrides(listOf(LexiconEntry("file", listOf("فایل"))))
        assertEquals("فایل", LexiconRestorer(lx).restore("فایل"))
    }
    @Test fun userEntryAddsWord() {
        val lx = lexicon.withOverrides(listOf(LexiconEntry("Goftar", listOf("گفتار اپ"))))
        assertEquals("Goftar خوبه", LexiconRestorer(lx).restore("گفتار اپ خوبه"))
    }
    @Test fun disabledEntryStaysPersian() {
        val lx = lexicon.withOverrides(listOf(LexiconEntry("meeting", listOf("میتینگ"), enabled = false)))
        assertEquals("میتینگ", LexiconRestorer(lx).restore("میتینگ"))
    }
    @Test fun latinUntouched() = assertEquals("Hello GitHub review", restorer.restore("Hello GitHub review"))
    @Test fun phraseNotAcrossPunctuation() = assertEquals("پول، ریکوئست", restorer.restore("پول، ریکوئست").replace("request", "ریکوئست"))

    // ---- punctuation ----

    @Test fun persianCommaAndQuestion() = assertEquals("سلام، خوبی؟", Punctuation.apply("سلام , خوبی ?"))
    @Test fun closesSentence() = assertEquals("فردا میام.", Punctuation.apply("فردا میام"))
    @Test fun noSpaceBeforePunct() = assertEquals("کار تموم شد، بریم.", Punctuation.apply("کار تموم شد ، بریم ."))
    @Test fun decimalsKept() = assertEquals("نسخه 3.5 اومده.", Punctuation.apply("نسخه 3.5 اومده"))
    @Test fun englishCommaAfterEnglish() = assertEquals("Hi, John.", Punctuation.apply("Hi,John"))
    @Test fun doubledMarksCollapsed() = assertEquals("واقعا؟", Punctuation.apply("واقعا؟؟"))
    @Test fun persianDigitsKeepLatinComma() = assertEquals("۱,۰۰۰ تومن.", Punctuation.apply("۱,۰۰۰ تومن"))
    @Test fun spokenCommands() = assertEquals("سلام، خوبی؟", Punctuation.apply("سلام ویرگول خوبی علامت سوال", spokenPunctuation = true))
    @Test fun questionAfterEnglishWordInPersianSentence() =
        assertEquals("میای meeting؟", pp.process("میای میتینگ?", PostOptions()))

    // ---- fillers, snippets, styles, full pipeline ----

    @Test fun fillersRemoved() = assertEquals("فردا میام.", pp.process("اممم فردا اِ میام", PostOptions()))
    @Test fun stretchedFiller() = assertEquals("خب بریم.", pp.process("خب ااااا بریم", PostOptions()))
    @Test fun fillersKeptWhenOff() = assertEquals("اممم فردا میام.", pp.process("اممم فردا میام", PostOptions(removeFillers = false)))
    @Test fun snippetWholeUtterance() =
        assertEquals("amir@example.com", pp.process("ایمیل من", PostOptions(snippets = listOf(Snippet("ایمیل من", "amir@example.com")), style = WritingStyle.RAW)))
    @Test fun snippetInside() = assertEquals(
        "آدرس: خیابان آزادی پلاک ۱۰ رو بفرست.",
        pp.process("آدرس: آدرس خونه رو بفرست", PostOptions(snippets = listOf(Snippet("آدرس خونه", "خیابان آزادی پلاک ۱۰"))))
    )
    @Test fun casualDropsFinalPeriod() = assertEquals("باشه میام", pp.process("باشه میام", PostOptions(style = WritingStyle.CASUAL)))
    @Test fun rawKeepsPunctuationAlone() = assertEquals("git push", pp.process("git push", PostOptions(style = WritingStyle.RAW)))
    @Test fun cutOffMarkerDropped() = assertEquals("من فکر می‌کنم.", pp.process("من فکر می‌کنم...", PostOptions()))
    @Test fun arabicLettersNormalized() = assertEquals("کی میای؟", pp.process("كي میاي?", PostOptions()))

    @Test fun spacingBeforeInsertion() {
        assertEquals(" سلام", PostProcessor.spacingBefore("متن", "سلام"))
        assertEquals("سلام", PostProcessor.spacingBefore("متن ", "سلام"))
        assertEquals("، سلام", PostProcessor.spacingBefore("متن", "، سلام"))
    }

    // ---- self-test sentences are reachable by the lexicon ----

    @Test fun selfTestEnglishWordsAreInLexicon() {
        val f = listOf("src/main/assets/selftest_sentences.json", "app/src/main/assets/selftest_sentences.json").map(::File).first { it.exists() }
        val arr = org.json.JSONObject(f.readText()).getJSONArray("sentences")
        assertEquals(30, arr.length())
        val known = lexicon.englishWords
        val missing = (0 until arr.length()).flatMap { i ->
            val en = arr.getJSONObject(i).getJSONArray("english")
            (0 until en.length()).map { en.getString(it) }
        }.filter { it.lowercase() !in known }
        assertTrue("missing: $missing", missing.isEmpty())
    }

    // ---- AI guard ----

    @Test fun aiGuardRejectsTranslation() =
        assertFalse(AiCleanup.isSafe("امروز یه میتینگ دارم و باید پول ریکوئست رو ریویو کنم", "Today I have a meeting and I must review the pull request"))
    @Test fun aiGuardAcceptsCleanup() =
        assertTrue(AiCleanup.isSafe("امروز یه میتینگ دارم و باید پول ریکوئست رو ریویو کنم", "امروز یه meeting دارم و باید pull request رو review کنم."))
    @Test fun aiGuardRejectsPadding() =
        assertFalse(AiCleanup.isSafe("سلام خوبی", "سلام خوبی؟ من یک دستیار هوش مصنوعی هستم و خوشحالم که می‌توانم به شما کمک کنم."))
}

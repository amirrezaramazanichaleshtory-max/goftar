package app.goftar.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import app.goftar.GoftarApp
import app.goftar.asr.AsrJson
import app.goftar.asr.AudioRecorder
import app.goftar.asr.FloatArrayBuilder
import app.goftar.asr.ModelManager
import app.goftar.data.AppSettings
import app.goftar.post.DualPassMerger
import app.goftar.post.LexiconRestorer
import app.goftar.post.PersianText
import app.goftar.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class SelfTestSentence(val text: String, val english: List<String>)

/** Result of one sentence: found / expected English words in Latin script, for each layer combination. */
data class SelfTestResult(val l1: Int, val l123: Int, val l4: Int, val total: Int, val out1: String, val out123: String, val out4: String)

object SelfTestScoring {
    /** How many of [expected] (in order, each used once) appear in [text] written in Latin script. */
    fun count(text: String, expected: List<String>): Int {
        val tokens = PersianText.tokenize(text).map { it.core.substringBefore(PersianText.ZWNJ).lowercase() }.toMutableList()
        var n = 0
        for (e in expected) {
            val i = tokens.indexOf(e.lowercase().trim('.', ',', '?'))
            if (i >= 0) { n++; tokens[i] = "" }
        }
        return n
    }
}

@Composable
fun SelfTestScreen(app: GoftarApp, s: AppSettings) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sentences by remember { mutableStateOf<List<SelfTestSentence>>(emptyList()) }
    val results = remember { mutableStateListOf<SelfTestResult?>() }
    var index by remember { mutableIntStateOf(0) }
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var level by remember { mutableFloatStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    val buffer = remember { arrayOf(FloatArrayBuilder()) }
    val recorder = remember {
        AudioRecorder(
            onChunk = { pcm, n -> synchronized(buffer) { buffer[0].append(pcm, n) } },
            onLevel = { level = it },
            onError = { error = it },
        )
    }
    DisposableEffect(Unit) { onDispose { recorder.stop() } }
    LaunchedEffect(Unit) {
        sentences = withContext(Dispatchers.IO) {
            val arr = JSONObject(ctx.assets.open("selftest_sentences.json").bufferedReader().use { it.readText() }).getJSONArray("sentences")
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val en = o.getJSONArray("english")
                SelfTestSentence(o.getString("text"), (0 until en.length()).map { en.getString(it) })
            }
        }
        results.clear(); repeat(sentences.size) { results.add(null) }
    }
    if (sentences.isEmpty()) return

    suspend fun evaluate(i: Int, pcm: FloatArray) {
        val model = ModelManager.Model.from(s.model)
        val lx = app.dictation.loadLexicon()
        val dictTerms = app.db.dictionary().enabled().map { it.term }
        val expected = sentences[i].english
        // Layer 1: the model alone.
        val w1 = app.engine.decodeBlocking(model, "fa", pcm).getOrElse { error = it.message; return }
        val out1 = AsrJson.join(w1)
        // Layers 1-3: + context biasing (personal dictionary) + lexicon restore.
        val ctxText = dictTerms.joinToString(", ").ifBlank { null }
        val w2 = if (ctxText == null) w1 else app.engine.decodeBlocking(model, "fa", pcm, ctxText).getOrElse { w1 }
        val restorer = LexiconRestorer(lx)
        val out123 = restorer.restore(AsrJson.join(w2))
        // + Layer 4: dual pass with lang="en".
        val en = app.engine.decodeBlocking(model, "en", pcm, beam = 1).getOrElse { emptyList() }
        val merged = DualPassMerger(lx.englishWords + dictTerms.map { it.lowercase() }).withCanonical(lx.entries.map { it.english }).merge(w2, en)
        val out4 = restorer.restore(AsrJson.join(merged))
        results[i] = SelfTestResult(
            SelfTestScoring.count(out1, expected), SelfTestScoring.count(out123, expected), SelfTestScoring.count(out4, expected),
            expected.size, out1, out123, out4,
        )
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        val done = results.filterNotNull()
        val total = done.sumOf { it.total }.coerceAtLeast(1)
        SectionCard("نتیجه") {
            Text("${done.size.toLong().faDigits()} از ${sentences.size.toLong().faDigits()} جمله خوانده شده. درصد واژه‌های انگلیسی که به خط لاتین نوشته شدند:")
            Score("فقط مدل (لایه‌ی ۱)", done.sumOf { it.l1 } * 100 / total)
            Score("با سوگیری و واژه‌نامه (لایه‌های ۱ تا ۳)", done.sumOf { it.l123 } * 100 / total)
            Score("با پردازش دوگانه (لایه‌ی ۴)", done.sumOf { it.l4 } * 100 / total)
        }
        SectionCard("جمله‌ی ${(index + 1).toLong().faDigits()} از ${sentences.size.toLong().faDigits()}") {
            Text(sentences[index].text, style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Content))
            if (recording) LinearProgressIndicator(progress = { (level * 10f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && MainActivity.hasMic(ctx), onClick = {
                    if (!recording) {
                        synchronized(buffer) { buffer[0] = FloatArrayBuilder() }
                        error = null
                        recording = recorder.start()
                    } else {
                        recorder.stop(); recording = false; busy = true
                        val pcm = synchronized(buffer) { buffer[0].build() }
                        val i = index
                        scope.launch {
                            withContext(Dispatchers.IO) { evaluate(i, pcm) }
                            busy = false
                            if (index < sentences.size - 1) index++
                        }
                    }
                }) { Text(if (recording) "پایان و بررسی" else "ضبط") }
                OutlinedButton(enabled = !recording && !busy && index > 0, onClick = { index-- }) { Text("قبلی") }
                OutlinedButton(enabled = !recording && !busy && index < sentences.size - 1, onClick = { index++ }) { Text("بعدی") }
            }
            results.getOrNull(index)?.let { r ->
                Text("۱: ${r.out1}", style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content))
                Text("۱-۳: ${r.out123}", style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content))
                Text("۴: ${r.out4}", style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content))
            }
        }
        Text("صدای آزمون فقط در حافظه نگه داشته و پس از بررسی دور ریخته می‌شود. نتیجه‌ی لایه‌ی ۵ (هوش مصنوعی) در این آزمون حساب نمی‌شود.",
            Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Score(label: String, pct: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label)
        Text("٪${pct.toLong().faDigits()}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
    }
}

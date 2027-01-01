package app.goftar.ui.screens

import app.goftar.diag.Diag
import app.goftar.service.GoftarAccessibilityService
import app.goftar.service.MicService
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.goftar.GoftarApp
import app.goftar.asr.ModelManager
import app.goftar.data.AppSettings
import app.goftar.data.ThemeMode
import app.goftar.post.AiCleanup
import app.goftar.post.WritingStyle
import app.goftar.ui.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(app: GoftarApp, s: AppSettings, onNavigate: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun set(block: (AppSettings) -> AppSettings) = scope.launch { app.settings.update(block) }
    var importing by remember { mutableStateOf(false) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    app.models.importCustom(uri)
                    val err = kotlinx.coroutines.suspendCancellableCoroutine<String?> { c -> app.engine.preload(ModelManager.Model.CUSTOM) { c.resume(it) { } } }
                    if (err == null) null else "مدل بارگذاری نشد: $err"
                } catch (t: Throwable) { "خطا: ${t.message}" }
            }
            importing = false
            if (msg == null) { set { it.copy(model = "custom") }; Toast.makeText(ctx, "مدل سفارشی فعال شد", Toast.LENGTH_SHORT).show() }
            else Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        SectionCard("زبان و مدل") {
            Text("زبان دیکته (در هر نوبت یک زبان)")
            Radio("فارسی و ترکیبی (fa)", s.language == "fa") { set { it.copy(language = "fa") } }
            Radio("فقط انگلیسی (en)", s.language == "en") { set { it.copy(language = "en") } }
            Text("مدل")
            Radio("en-fa (پیش‌فرض، فارسی + انگلیسی)", s.model == "en-fa") { set { it.copy(model = "en-fa") } }
            val faOk = app.models.isAvailable(ModelManager.Model.FA)
            Radio("fa (فقط فارسی)${if (!faOk) " — در این نسخه بسته‌بندی نشده" else ""}", s.model == "fa", enabled = faOk) { set { it.copy(model = "fa") } }
            val customOk = app.models.isAvailable(ModelManager.Model.CUSTOM)
            Radio("مدل سفارشی (.tzf)", s.model == "custom", enabled = customOk) { set { it.copy(model = "custom") } }
            OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }, enabled = !importing) { Text(if (importing) "در حال بررسی…" else "وارد کردن مدل .tzf") }
        }

        SectionCard("لایه‌های ترکیب فارسی و انگلیسی") {
            SwitchRow("سوگیری با واژه‌نامه‌ی شخصی", "واژه‌های شما به موتور داده می‌شود (لایه‌ی ۲)", s.contextBiasing) { v -> set { it.copy(contextBiasing = v) } }
            SwitchRow("بازگرداندن واژه‌های انگلیسی به لاتین", "با فهرست بیش از ۴۰۰ واژه (لایه‌ی ۳)", s.lexiconRestore) { v -> set { it.copy(lexiconRestore = v) } }
            SwitchRow("پردازش دوگانه (آزمایشی)", "همان صدا دوباره با انگلیسی هم خوانده می‌شود؛ کندتر (لایه‌ی ۴)", s.dualPass) { v -> set { it.copy(dualPass = v) } }
            OutlinedButton(onClick = { onNavigate(Screen.SelfTest) }, Modifier.fillMaxWidth()) { Text("آزمون دقت") }
        }

        SectionCard("متن") {
            SwitchRow("حذف مکث‌ها و اِ، اوم", null, s.removeFillers) { v -> set { it.copy(removeFillers = v) } }
            SwitchRow("نشانه‌گذاری خودکار", "ویرگول و علامت سؤال فارسی، نقطه‌ی پایانی", s.autoPunctuation) { v -> set { it.copy(autoPunctuation = v) } }
            SwitchRow("نشانه‌های گفتنی", "گفتن «نقطه»، «ویرگول»، «علامت سوال»، «خط بعد»", s.spokenPunctuation) { v -> set { it.copy(spokenPunctuation = v) } }
            SwitchRow("پایان خودکار با مکث", "وقتی جمله تمام شد ضبط خودش می‌ایستد", s.autoStopOnPause) { v -> set { it.copy(autoStopOnPause = v) } }
            OutlinedButton(onClick = { onNavigate(Screen.Styles) }, Modifier.fillMaxWidth()) { Text("سبک نوشتار هر برنامه") }
        }

        AiSection(s) { block -> set(block) }

        SectionCard("حباب") {
            Text("اندازه: ${s.bubbleSizeDp.toLong().faDigits()}")
            CommitSlider(value = s.bubbleSizeDp.toFloat(), valueRange = 40f..96f) { v -> set { it.copy(bubbleSizeDp = v.toInt()) } }
            Text("حباب را بکشید تا جابه‌جا شود، روی ✕ رها کنید تا یک ساعت پنهان شود، با دو انگشت بزرگ و کوچکش کنید.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { set { it.copy(bubbleX = -1, bubbleY = -1, snoozeUntil = 0) } }) { Text("بازنشانی جای حباب") }
        }

        ExcludedAppsSection(s) { block -> set(block) }

        SectionCard("کارایی") {
            Text("آزاد کردن مدل پس از ${s.idleReleaseSec.toLong().faDigits()} ثانیه بی‌کاری")
            CommitSlider(value = s.idleReleaseSec.toFloat(), valueRange = 15f..600f) { v -> set { it.copy(idleReleaseSec = v.toInt()) } }
            SwitchRow("حالت کم‌مصرف", "پردازنده‌ی کمتر، دقت کمی پایین‌تر", s.lowCpu) { v -> set { it.copy(lowCpu = v) } }
            Text("پهنای جست‌وجو (beam): ${if (s.beam == 0) "پیش‌فرض" else s.beam.toLong().faDigits()}")
            CommitSlider(value = s.beam.toFloat(), valueRange = 0f..8f, steps = 7) { v -> set { it.copy(beam = v.toInt()) } }
            Text("رشته‌ها: ${app.engine.threads.toLong().faDigits()} · زمان بارگذاری: ${app.engine.lastLoadMs.faDigits()} میلی‌ثانیه", style = MaterialTheme.typography.bodySmall)
        }

        SectionCard("ظاهر") {
            Radio("تیره", s.theme == ThemeMode.DARK) { set { it.copy(theme = ThemeMode.DARK) } }
            Radio("روشن", s.theme == ThemeMode.LIGHT) { set { it.copy(theme = ThemeMode.LIGHT) } }
            Radio("مطابق سیستم", s.theme == ThemeMode.SYSTEM) { set { it.copy(theme = ThemeMode.SYSTEM) } }
        }

        SectionCard("درباره") {
            Text("گفتار بدون هیچ آماری کار می‌کند. صدا هرگز ذخیره یا آپلود نمی‌شود. تشخیص گفتار: tinyasr (Apache 2.0) با Silero VAD (MIT). قلم: وزیرمتن (OFL).", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { set { it.copy(onboardingDone = false) } }) { Text("نمایش دوباره‌ی راهنمای شروع") }
            OutlinedButton(onClick = {
                scope.launch {
                    val extra = "Native: ${if (app.engine.isNativeAvailable) "ok" else app.engine.nativeError}; threads=${app.engine.threads}; load=${app.engine.lastLoadMs}ms; " +
                        "a11y service=${GoftarAccessibilityService.instance != null}; mic service=${MicService.running}; " +
                        "settings: lang=${s.language} model=${s.model} dual=${s.dualPass} ai=${s.aiEnabled} bubble=${s.bubbleSizeDp}dp snoozedUntil=${s.snoozeUntil}"
                    val report = withContext(Dispatchers.IO) { Diag.report(ctx, extra) }.take(200_000)
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "Goftar debug report")
                        putExtra(android.content.Intent.EXTRA_TEXT, report)
                    }
                    ctx.startActivity(android.content.Intent.createChooser(send, "ارسال گزارش عیب‌یابی"))
                }
            }, Modifier.fillMaxWidth()) { Text("ارسال گزارش عیب‌یابی") }
            Text("گزارش فقط زمان‌ها، وضعیت‌ها و خطاهای خود گفتار را دارد؛ متن دیکته و صدا در آن نیست.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Radio(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Text(label, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AiSection(s: AppSettings, set: ((AppSettings) -> AppSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember(s.aiBaseUrl) { mutableStateOf(s.aiBaseUrl) }
    var model by remember(s.aiModel) { mutableStateOf(s.aiModel) }
    var key by remember(s.aiKey) { mutableStateOf(s.aiKey) }
    var testResult by remember { mutableStateOf<String?>(null) }
    SectionCard("پاک‌سازی با هوش مصنوعی (اختیاری)") {
        SwitchRow("روشن", "فقط متن (نه صدا) با کلید خودتان به سرویس سازگار با OpenAI فرستاده می‌شود. ترجمه یا خلاصه نمی‌کند؛ اگر خطا یا تأخیر شد، متن محلی درج می‌شود.", s.aiEnabled) { v -> set { it.copy(aiEnabled = v) } }
        if (s.aiEnabled) {
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("آدرس پایه (…/v1)") }, singleLine = true)
            OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(), label = { Text("مدل") }, singleLine = true)
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("کلید API") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Text("مهلت: ${(s.aiTimeoutMs / 1000).toLong().faDigits()} ثانیه")
            CommitSlider(value = s.aiTimeoutMs.toFloat(), valueRange = 2000f..20000f) { v -> set { it.copy(aiTimeoutMs = v.toInt()) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { set { it.copy(aiBaseUrl = url.trim(), aiModel = model.trim(), aiKey = key.trim()) } }) { Text("ذخیره") }
                OutlinedButton(onClick = {
                    testResult = "…"
                    scope.launch {
                        val sample = "اممم امروز یه میتینگ دارم نه یعنی دو تا میتینگ و باید پول ریکوئست رو ریویو کنم"
                        val r = withContext(Dispatchers.IO) { AiCleanup(url.trim(), key.trim(), model.trim(), s.aiTimeoutMs).clean(sample, WritingStyle.DEFAULT, emptyList()) }
                        testResult = if (r.usedAi) "نتیجه: ${r.text}" else "ناموفق (${r.error}); متن محلی درج می‌شد."
                    }
                }) { Text("آزمایش") }
            }
            testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text("کلید فقط روی همین گوشی، در حافظه‌ی خصوصی برنامه نگه داشته می‌شود.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ExcludedAppsSection(s: AppSettings, set: ((AppSettings) -> AppSettings) -> Unit) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(open) { if (open && apps.isEmpty()) apps = withContext(Dispatchers.IO) { launchableApps(ctx.packageManager) } }
    SectionCard("برنامه‌های مستثنا") {
        SwitchRow("برنامه‌های بانکی و پرداخت", "حباب در بانک‌ها، کیف‌پول‌ها و مدیرهای رمز نمایش داده نمی‌شود", s.bankingPreset) { v -> set { it.copy(bankingPreset = v) } }
        Text("روی کادرهای رمز عبور حباب هیچ‌وقت نمایش داده نمی‌شود.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { open = true }) { Text("انتخاب برنامه‌ها (${s.excludedApps.size.toLong().faDigits()})") }
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("حباب در این برنامه‌ها نمایش داده نشود") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppChips(s.excludedApps, apps) { pkg ->
                    set { cur -> cur.copy(excludedApps = if (pkg in cur.excludedApps) cur.excludedApps - pkg else cur.excludedApps + pkg) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("بستن") } },
    )
}

/** Slider that shows its value while dragging and saves only when the finger lifts (saving every frame made it lag). */
@Composable
private fun CommitSlider(value: Float, valueRange: ClosedFloatingPointRange<Float>, steps: Int = 0, onCommit: (Float) -> Unit) {
    var local by remember(value) { mutableStateOf(value) }
    Slider(value = local, onValueChange = { local = it }, onValueChangeFinished = { onCommit(local) }, valueRange = valueRange, steps = steps)
}

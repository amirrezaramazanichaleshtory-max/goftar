package app.goftar.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.goftar.GoftarApp
import app.goftar.data.AppSettings
import app.goftar.service.MicService
import app.goftar.ui.MainActivity
import app.goftar.ui.rememberOnResume
import kotlinx.coroutines.launch

@SuppressLint("BatteryLife")
@Composable
fun OnboardingScreen(app: GoftarApp, s: AppSettings) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableIntStateOf(0) }
    val steps = 5
    val micGranted = rememberOnResume { MainActivity.hasMic(ctx) }
    val a11y = rememberOnResume { MainActivity.isAccessibilityEnabled(ctx) }
    val batteryOk = rememberOnResume { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }
    var micNow by remember { mutableStateOf(micGranted) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micNow = it }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LinearProgressIndicator(progress = { (step + 1f) / steps }, modifier = Modifier.fillMaxWidth())
            when (step) {
                0 -> {
                    Text("گفتار", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
                    Text("هر جا می‌نویسید، حرف بزنید. گفتار فارسی شما را با همان واژه‌های انگلیسی‌ای که وسط حرف‌تان می‌گویید می‌نویسد:", style = MaterialTheme.typography.bodyLarge)
                    SectionCard { Text("امروز یه meeting دارم و باید pull request رو review کنم", style = MaterialTheme.typography.titleMedium) }
                    Text("همه‌چیز روی خود گوشی و بدون اینترنت انجام می‌شود. صدای شما هرگز ذخیره یا فرستاده نمی‌شود.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { step = 1 }, Modifier.fillMaxWidth()) { Text("شروع") }
                }
                1 -> {
                    Text("میکروفون", style = MaterialTheme.typography.headlineSmall)
                    Text("برای شنیدن صدای شما هنگام دیکته. ضبط فقط وقتی حباب را می‌زنید انجام می‌شود و صدا فقط در حافظه‌ی گوشی پردازش و بلافاصله دور ریخته می‌شود.")
                    Done(micGranted || micNow, "اجازه‌ی میکروفون داده شد")
                    Button(onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }, Modifier.fillMaxWidth()) { Text("اجازه‌ی میکروفون") }
                    if (Build.VERSION.SDK_INT >= 33) {
                        Text("اعلان‌ها: گفتار هنگام آماده‌بودن یک اعلان ثابت نشان می‌دهد (قانون اندروید برای ضبط روی برنامه‌های دیگر).", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }, Modifier.fillMaxWidth()) { Text("اجازه‌ی اعلان") }
                    }
                    Nav(onBack = { step = 0 }, onNext = { step = 2 }, nextEnabled = micGranted || micNow)
                }
                2 -> {
                    Text("دسترسی‌پذیری", style = MaterialTheme.typography.headlineSmall)
                    Text("گفتار برای نشان‌دادن حباب کنار صفحه‌کلید و نوشتن متن در جای مکان‌نما از سرویس دسترسی‌پذیری اندروید استفاده می‌کند. صفحه‌کلید شما عوض نمی‌شود.")
                    SectionCard("گفتار چه چیزهایی را می‌خواند و چرا") {
                        Text("• این‌که کدام کادر متنی فوکوس دارد و قابل ویرایش است — برای نشان‌دادن حباب فقط هنگام تایپ.")
                        Text("• این‌که کادر رمز عبور است — تا روی رمزها هرگز نمایش داده نشود.")
                        Text("• متن و جای مکان‌نمای همان کادر — برای درج متن دیکته‌شده در همان‌جا.")
                        Text("• نام بسته‌ی برنامه‌ی جلوی صفحه — برای برنامه‌های مستثنا (مثل بانک‌ها) و سبک نوشتار هر برنامه.")
                        Text("• جای صفحه‌کلید روی صفحه — برای قراردادن حباب بالای آن.")
                        Text("هیچ‌کدام ذخیره، ثبت یا به جایی فرستاده نمی‌شود. گفتار هیچ آماری جمع نمی‌کند.", color = MaterialTheme.colorScheme.primary)
                    }
                    Done(a11y, "سرویس گفتار روشن است")
                    Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, Modifier.fillMaxWidth()) { Text("باز کردن تنظیمات دسترسی‌پذیری") }
                    Text("در تنظیمات: برنامه‌های نصب‌شده ← گفتار ← روشن. در اندروید ۱۳ به بعد اگر گزینه خاکستری بود: تنظیمات ← برنامه‌ها ← گفتار ← منوی ⋮ ← «مجاز کردن تنظیمات محدودشده».", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Nav(onBack = { step = 1 }, onNext = { step = 3 }, nextEnabled = a11y)
                }
                3 -> {
                    Text("بهینه‌سازی باتری", style = MaterialTheme.typography.headlineSmall)
                    Text("بعضی گوشی‌ها سرویس‌های پس‌زمینه را می‌بندند و حباب ناپدید می‌شود. گفتار را از بهینه‌سازی باتری مستثنا کنید.")
                    Done(batteryOk, "گفتار از بهینه‌سازی باتری مستثناست")
                    Button(onClick = {
                        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
                    }, Modifier.fillMaxWidth()) { Text("مستثنا کردن") }
                    SectionCard("شیائومی / ردمی / پوکو (MIUI، HyperOS)") {
                        Text("تنظیمات ← برنامه‌ها ← گفتار ← صرفه‌جویی باتری ← «بدون محدودیت». همان‌جا «شروع خودکار» را روشن کنید. در فهرست برنامه‌های اخیر، کارت گفتار را پایین بکشید و قفل کنید.")
                    }
                    SectionCard("سامسونگ (One UI)") {
                        Text("تنظیمات ← برنامه‌ها ← گفتار ← باتری ← «بدون محدودیت». سپس تنظیمات ← مراقبت از دستگاه ← باتری ← محدودیت‌های مصرف در پس‌زمینه ← گفتار را به «برنامه‌هایی که هرگز به خواب نمی‌روند» اضافه کنید.")
                    }
                    Nav(onBack = { step = 2 }, onNext = { step = 4 }, nextEnabled = true)
                }
                else -> {
                    Text("امتحان کنید", style = MaterialTheme.typography.headlineSmall)
                    Text("روی کادر زیر بزنید تا صفحه‌کلید باز شود. حباب گفتار کنار صفحه‌کلید ظاهر می‌شود: یک بار بزنید و حرف بزنید، دوباره بزنید تا متن نوشته شود. یا نگه دارید، حرف بزنید و رها کنید.")
                    var text by remember { mutableStateOf("") }
                    MixedTextField(text, { text = it }, "این‌جا دیکته کنید", minLines = 3)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        scope.launch {
                            app.settings.update { it.copy(onboardingDone = true) }
                            if (MainActivity.hasMic(ctx)) MicService.start(ctx)
                        }
                    }, Modifier.fillMaxWidth()) { Text("تمام") }
                    TextButton(onClick = { step = 3 }) { Text("قبلی") }
                }
            }
        }
    }
    // Start the microphone standby service as soon as everything is granted (the activity is visible now).
    androidx.compose.runtime.LaunchedEffect(step, micGranted, a11y) {
        if (step == 4 && micGranted && a11y && !MicService.running) MicService.start(ctx)
    }
}

@Composable
private fun Done(ok: Boolean, text: String) {
    if (!ok) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
        Text("  $text", color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Nav(onBack: () -> Unit, onNext: () -> Unit, nextEnabled: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = onBack) { Text("قبلی") }
        Button(onClick = onNext, enabled = nextEnabled) { Text("بعدی") }
    }
}

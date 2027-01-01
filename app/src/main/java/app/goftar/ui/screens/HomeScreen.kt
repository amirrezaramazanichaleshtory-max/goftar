package app.goftar.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.goftar.GoftarApp
import app.goftar.data.AppSettings
import app.goftar.service.MicService
import app.goftar.ui.MainActivity
import app.goftar.ui.Screen
import app.goftar.ui.rememberOnResume
import kotlinx.coroutines.launch

/** Typing speed used for "time saved": an average mobile typist, about 36 words per minute. */
const val TYPING_WPM = 36.0

@Composable
fun HomeScreen(app: GoftarApp, s: AppSettings, onNavigate: (Screen) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val a11y = rememberOnResume { MainActivity.isAccessibilityEnabled(ctx) }
    val mic = rememberOnResume { MainActivity.hasMic(ctx) }
    val standby = rememberOnResume { MicService.running }
    val snoozed = s.snoozeUntil > System.currentTimeMillis()

    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        SectionCard("وضعیت") {
            Status(a11y, "سرویس دسترسی‌پذیری", "خاموش است؛ حباب نمایش داده نمی‌شود")
            Status(mic, "میکروفون", "اجازه داده نشده")
            Status(standby, "آماده‌ی ضبط روی برنامه‌های دیگر", "با باز بودن گفتار خودکار آماده می‌شود")
            Status(app.engine.isNativeAvailable, "موتور تشخیص گفتار (آفلاین)", "کتابخانه بارگذاری نشد: ${app.engine.nativeError}")
            if (!a11y) Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("روشن کردن") }
            if (snoozed) OutlinedButton(onClick = { scope.launch { app.settings.update { it.copy(snoozeUntil = 0) } } }) { Text("نمایش دوباره‌ی حباب (اکنون پنهان است)") }
        }

        val minutes = s.statSpeakingMs / 60000.0
        val wpm = if (minutes > 0.05) (s.statWords / minutes) else 0.0
        val savedMin = (s.statWords / TYPING_WPM - minutes).coerceAtLeast(0.0)
        SectionCard("آمار") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                Stat(s.statWords.faDigits(), "واژه")
                Stat(wpm.toLong().faDigits(), "واژه در دقیقه")
                Stat(savedMin.toLong().faDigits(), "دقیقه صرفه‌جویی")
            }
            Text("صرفه‌جویی در برابر تایپ با سرعت ${TYPING_WPM.toLong().faDigits()} واژه در دقیقه محاسبه می‌شود. ${s.statSessions.faDigits()} بار دیکته.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard("امتحان کنید") {
            var text by remember { mutableStateOf("") }
            MixedTextField(text, { text = it }, "روی کادر بزنید و حباب را لمس کنید", minLines = 3)
        }

        SectionCard("میان‌برها") {
            OutlinedButton(onClick = { onNavigate(Screen.SelfTest) }, Modifier.fillMaxWidth()) { Text("آزمون دقت واژه‌های انگلیسی") }
            OutlinedButton(onClick = { onNavigate(Screen.Styles) }, Modifier.fillMaxWidth()) { Text("سبک نوشتار هر برنامه") }
        }
    }
}

@Composable
private fun Status(ok: Boolean, title: String, bad: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, null, tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Column(Modifier.padding(start = 10.dp)) {
            Text(title)
            if (!ok) Text(bad, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

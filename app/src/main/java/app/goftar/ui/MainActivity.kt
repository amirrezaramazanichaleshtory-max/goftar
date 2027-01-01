package app.goftar.ui

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShortText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.goftar.GoftarApp
import app.goftar.data.AppSettings
import app.goftar.service.GoftarAccessibilityService
import app.goftar.service.MicService
import app.goftar.ui.screens.DictionaryScreen
import app.goftar.ui.screens.HistoryScreen
import app.goftar.ui.screens.HomeScreen
import app.goftar.ui.screens.OnboardingScreen
import app.goftar.ui.screens.SelfTestScreen
import app.goftar.ui.screens.SettingsScreen
import app.goftar.ui.screens.SnippetsScreen
import app.goftar.ui.screens.StylesScreen
import app.goftar.ui.theme.GoftarTheme

enum class Screen(val title: String) {
    Home("گفتار"), History("تاریخچه"), Dictionary("واژه‌نامه"), Snippets("میان‌برهای صوتی"),
    Styles("سبک نوشتار هر برنامه"), Settings("تنظیمات"), SelfTest("آزمون دقت انگلیسی"),
}

class MainActivity : ComponentActivity() {
    private val app get() = application as GoftarApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by app.settings.flow.collectAsState(initial = null)
            val s = settings ?: return@setContent
            GoftarTheme(s.theme) {
                if (!s.onboardingDone) OnboardingScreen(app, s) else AppShell(app, s)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Goftar is visible now: the one moment Android 14+ lets it create the microphone foreground service.
        lifecycleScope.launch {
            val s = app.settings.current()
            if (s.onboardingDone && isAccessibilityEnabled(this@MainActivity) && hasMic(this@MainActivity)) MicService.start(this@MainActivity)
        }
    }

    companion object {
        fun isAccessibilityEnabled(ctx: Context): Boolean {
            val expected = ComponentName(ctx, GoftarAccessibilityService::class.java).flattenToString()
            val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
            return splitter.any { it.equals(expected, ignoreCase = true) }
        }

        fun hasMic(ctx: Context) = ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppShell(app: GoftarApp, s: AppSettings) {
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }
    val tabs = listOf(Screen.Home, Screen.History, Screen.Dictionary, Screen.Snippets, Screen.Settings)
    BackHandler(enabled = screen != Screen.Home) { screen = if (screen == Screen.SelfTest || screen == Screen.Styles) Screen.Settings else Screen.Home }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(screen.title) },
                navigationIcon = {
                    if (screen !in tabs) IconButton(onClick = { screen = Screen.Settings }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "بازگشت") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                val items = listOf(
                    Triple(Screen.Home, Icons.Filled.Home, "خانه"),
                    Triple(Screen.History, Icons.Filled.History, "تاریخچه"),
                    Triple(Screen.Dictionary, Icons.Filled.MenuBook, "واژه‌نامه"),
                    Triple(Screen.Snippets, Icons.Filled.ShortText, "میان‌برها"),
                    Triple(Screen.Settings, Icons.Filled.Settings, "تنظیمات"),
                )
                for ((sc, icon, label) in items) {
                    NavigationBarItem(selected = screen == sc || (sc == Screen.Settings && screen !in tabs), onClick = { screen = sc }, icon = { Icon(icon, null) }, label = { Text(label) })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (screen) {
                Screen.Home -> HomeScreen(app, s, onNavigate = { screen = it })
                Screen.History -> HistoryScreen(app, s)
                Screen.Dictionary -> DictionaryScreen(app)
                Screen.Snippets -> SnippetsScreen(app)
                Screen.Styles -> StylesScreen(app)
                Screen.Settings -> SettingsScreen(app, s, onNavigate = { screen = it })
                Screen.SelfTest -> SelfTestScreen(app, s)
            }
        }
    }
}

/** Re-reads a value whenever the activity resumes (permissions and accessibility change in Settings). */
@Composable
fun <T> rememberOnResume(read: () -> T): T {
    var value by remember { mutableStateOf(read()) }
    val owner = LocalLifecycleOwner.current
    androidx.compose.runtime.LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { value = read() }
    }
    return value
}

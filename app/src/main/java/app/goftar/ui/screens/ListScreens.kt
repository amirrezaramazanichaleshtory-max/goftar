package app.goftar.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import app.goftar.GoftarApp
import app.goftar.data.AppSettings
import app.goftar.data.AppStyleEntity
import app.goftar.data.DictionaryEntry
import app.goftar.data.LexiconOverrideEntity
import app.goftar.data.SnippetEntity
import app.goftar.post.Lexicon
import app.goftar.post.WritingStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

// ---------------- History ----------------

@Composable
fun HistoryScreen(app: GoftarApp, s: AppSettings) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by app.db.history().observe().collectAsState(initial = emptyList())
    var confirmClear by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        SectionCard {
            SwitchRow("ذخیره‌ی تاریخچه", "فقط متن، روی همین گوشی. صدا هرگز ذخیره نمی‌شود.", s.historyEnabled) { v ->
                scope.launch { app.settings.update { it.copy(historyEnabled = v) } }
            }
            if (items.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("پاک کردن همه", color = MaterialTheme.colorScheme.error) }
        }
        if (items.isEmpty()) {
            Text("هنوز چیزی دیکته نشده.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(items, key = { it.id }) { h ->
                ListItem(
                    headlineContent = { Text(h.text, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content)) },
                    supportingContent = {
                        Text("${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(h.createdAt))} · ${h.appPackage}${if (h.usedAi) " · AI" else ""}",
                            style = MaterialTheme.typography.bodySmall)
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = {
                                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Goftar", h.text))
                                Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
                            }) { Icon(Icons.Filled.ContentCopy, "کپی") }
                            IconButton(onClick = { scope.launch { app.db.history().delete(h) } }) { Icon(Icons.Filled.Delete, "حذف") }
                        }
                    },
                )
                HorizontalDivider()
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("همه‌ی تاریخچه پاک شود؟") },
        confirmButton = { TextButton(onClick = { scope.launch { app.db.history().clear() }; confirmClear = false }) { Text("پاک کن") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("انصراف") } },
    )
}

// ---------------- Dictionary + lexicon ----------------

@Composable
fun DictionaryScreen(app: GoftarApp) {
    var tab by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("واژه‌نامه‌ی شخصی") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("واژه‌های انگلیسی") })
        }
        if (tab == 0) PersonalDictionary(app) else LexiconEditor(app)
    }
}

@Composable
private fun PersonalDictionary(app: GoftarApp) {
    val scope = rememberCoroutineScope()
    val items by app.db.dictionary().observe().collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<DictionaryEntry?>(null) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text("نام‌ها و اصطلاح‌هایی که زیاد می‌گویید (مثل نام همکاران، محصولات یا پروژه‌ها). موتور به سمت آن‌ها سوگیری می‌کند و اگر املای فارسی بدهید، همان‌ها به شکل درست نوشته می‌شوند.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(items, key = { it.id }) { d ->
                ListItem(
                    modifier = Modifier.clickable { editing = d },
                    headlineContent = { Text(d.term) },
                    supportingContent = { if (d.spokenForms.isNotBlank()) Text(d.spokenForms) },
                    trailingContent = { Switch(d.enabled, { v -> scope.launch { app.db.dictionary().upsert(d.copy(enabled = v)) } }) },
                )
                HorizontalDivider()
            }
        }
        ExtendedFloatingActionButton(onClick = { editing = DictionaryEntry(term = "") }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Filled.Add, null) }, text = { Text("افزودن") })
    }
    editing?.let { d ->
        TwoFieldDialog(
            title = if (d.id == 0L) "واژه‌ی تازه" else "ویرایش واژه",
            firstLabel = "نوشتار درست (مثلاً Kubernetes)", secondLabel = "املاهای فارسی، با ، جدا (اختیاری)",
            first = d.term, second = d.spokenForms,
            onDismiss = { editing = null },
            onSave = { a, b -> scope.launch { app.db.dictionary().upsert(d.copy(term = a, spokenForms = b)) }; editing = null },
            onDelete = if (d.id != 0L) ({ scope.launch { app.db.dictionary().delete(d) }; editing = null }) else null,
        )
    }
}

@Composable
private fun LexiconEditor(app: GoftarApp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val overrides by app.db.lexicon().observe().collectAsState(initial = emptyList())
    var base by remember { mutableStateOf<Lexicon?>(null) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<LexiconOverrideEntity?>(null) }
    LaunchedEffect(Unit) {
        base = withContext(Dispatchers.IO) { Lexicon.fromJson(ctx.assets.open("lexicon_en_fa.json").bufferedReader().use { it.readText() }) }
    }
    val lx = base ?: return
    val byEn = overrides.associateBy { it.english.lowercase() }
    val rows = (lx.entries.map { e -> byEn[e.english.lowercase()] ?: LexiconOverrideEntity(e.english, e.persian.joinToString("، "), true) } +
        overrides.filter { o -> lx.entries.none { it.english.equals(o.english, true) } })
        .filter { query.isBlank() || it.english.contains(query, true) || it.persianForms.contains(query) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${lx.entries.size.toLong().faDigits()} واژه‌ی انگلیسی رایج در گفتار فارسی. اگر موتور یکی را به خط فارسی نوشت، گفتار آن را به لاتین برمی‌گرداند. هر ردیف را می‌توانید ویرایش یا خاموش کنید.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("جست‌وجو") }, singleLine = true)
                }
            }
            items(rows, key = { it.english }) { r ->
                ListItem(
                    modifier = Modifier.clickable { editing = r },
                    headlineContent = { Text(r.english) },
                    supportingContent = { Text(r.persianForms + if (r.neverConvert) "  (همیشه فارسی)" else "") },
                    trailingContent = { Switch(r.enabled, { v -> scope.launch { app.db.lexicon().upsert(r.copy(enabled = v)) } }) },
                )
                HorizontalDivider()
            }
        }
        ExtendedFloatingActionButton(onClick = { editing = LexiconOverrideEntity("", "") }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Filled.Add, null) }, text = { Text("افزودن") })
    }
    editing?.let { r ->
        var never by remember(r) { mutableStateOf(r.neverConvert) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (r.english.isEmpty()) "واژه‌ی تازه" else r.english) },
            text = {
                var en by remember(r) { mutableStateOf(r.english) }
                var fa by remember(r) { mutableStateOf(r.persianForms) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MixedTextField(en, { en = it; editing = r.copy(english = it, persianForms = fa, neverConvert = never) }, "انگلیسی", singleLine = true)
                    MixedTextField(fa, { fa = it; editing = r.copy(english = en, persianForms = it, neverConvert = never) }, "املاهای فارسی، با ، جدا")
                    SwitchRow("همیشه فارسی بماند", "این املاها هرگز به لاتین برنگردند", never) { never = it; editing = r.copy(neverConvert = it) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val e = editing
                    if (e != null && e.english.isNotBlank()) scope.launch { app.db.lexicon().upsert(e.copy(neverConvert = never)) }
                    editing = null
                }) { Text("ذخیره") }
            },
            dismissButton = {
                Row {
                    if (byEn.containsKey(r.english.lowercase())) TextButton(onClick = { scope.launch { app.db.lexicon().delete(byEn.getValue(r.english.lowercase())) }; editing = null }) { Text("بازگشت به پیش‌فرض") }
                    TextButton(onClick = { editing = null }) { Text("انصراف") }
                }
            },
        )
    }
}

// ---------------- Snippets ----------------

@Composable
fun SnippetsScreen(app: GoftarApp) {
    val scope = rememberCoroutineScope()
    val items by app.db.snippets().observe().collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<SnippetEntity?>(null) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text("یک عبارت کوتاه بگویید تا متن کامل نوشته شود؛ مثلاً «ایمیل من» ← آدرس ایمیل، یا «امضای کاری» ← امضای کامل.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(items, key = { it.id }) { sn ->
                ListItem(modifier = Modifier.clickable { editing = sn }, headlineContent = { Text(sn.trigger) },
                    supportingContent = { Text(sn.expansion, maxLines = 2) })
                HorizontalDivider()
            }
        }
        ExtendedFloatingActionButton(onClick = { editing = SnippetEntity(trigger = "", expansion = "") }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            icon = { Icon(Icons.Filled.Add, null) }, text = { Text("افزودن") })
    }
    editing?.let { sn ->
        TwoFieldDialog(
            title = if (sn.id == 0L) "میان‌بر تازه" else "ویرایش میان‌بر", firstLabel = "عبارت گفتنی", secondLabel = "متنی که نوشته شود",
            first = sn.trigger, second = sn.expansion, secondMinLines = 3,
            onDismiss = { editing = null },
            onSave = { a, b -> scope.launch { app.db.snippets().upsert(sn.copy(trigger = a, expansion = b)) }; editing = null },
            onDelete = if (sn.id != 0L) ({ scope.launch { app.db.snippets().delete(sn) }; editing = null }) else null,
        )
    }
}

// ---------------- Per-app writing style ----------------

private val styleNames = mapOf(
    WritingStyle.DEFAULT to "پیش‌فرض", WritingStyle.CASUAL to "گفت‌وگو (بی‌نقطه‌ی پایانی)",
    WritingStyle.FORMAL to "رسمی (جمله‌های کامل)", WritingStyle.RAW to "خام (بدون تغییر نشانه‌ها)",
)

@Composable
fun StylesScreen(app: GoftarApp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved by app.db.styles().observe().collectAsState(initial = emptyList())
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { launchableApps(ctx.packageManager) }
    }
    val savedMap = saved.associateBy { it.packageName }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("برای هر برنامه سبک نوشتن را انتخاب کنید؛ مثلاً گفت‌وگو برای پیام‌رسان‌ها و رسمی برای ایمیل. اگر پاک‌سازی هوش مصنوعی روشن باشد، همین سبک به آن هم داده می‌شود.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("جست‌وجوی برنامه") }, singleLine = true)
            }
        }
        items(apps.filter { query.isBlank() || it.second.contains(query, true) || it.first.contains(query, true) }, key = { it.first }) { (pkg, label) ->
            var open by remember { mutableStateOf(false) }
            val cur = WritingStyle.from(savedMap[pkg]?.style)
            ListItem(
                modifier = Modifier.clickable { open = true },
                headlineContent = { Text(label) },
                supportingContent = { Text(styleNames.getValue(cur)) },
                trailingContent = {
                    Box {
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            for (st in WritingStyle.entries) DropdownMenuItem(text = { Text(styleNames.getValue(st)) }, onClick = {
                                open = false
                                scope.launch {
                                    if (st == WritingStyle.DEFAULT) savedMap[pkg]?.let { app.db.styles().delete(it) }
                                    else app.db.styles().put(AppStyleEntity(pkg, label, st.id))
                                }
                            })
                        }
                    }
                },
            )
            HorizontalDivider()
        }
    }
}

fun launchableApps(pm: PackageManager): List<Pair<String, String>> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .distinctBy { it.first }
        .sortedBy { it.second.lowercase() }
}

@Composable
fun AppChips(selected: Set<String>, apps: List<Pair<String, String>>, onToggle: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((pkg, label) in apps) {
            FilterChip(selected = pkg in selected, onClick = { onToggle(pkg) }, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
        }
    }
}

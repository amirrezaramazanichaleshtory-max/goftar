package app.goftar.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

enum class ThemeMode(val id: String) { DARK("dark"), LIGHT("light"), SYSTEM("system");
    companion object { fun from(id: String?) = entries.firstOrNull { it.id == id } ?: DARK } }

/** Everything the user can set. Defaults are the README's documented defaults. */
data class AppSettings(
    val onboardingDone: Boolean = false,
    val theme: ThemeMode = ThemeMode.DARK,
    val model: String = "en-fa",
    /** "fa" (Persian and mixed) or "en" (English only). One language per session. */
    val language: String = "fa",
    val removeFillers: Boolean = true,
    val autoPunctuation: Boolean = true,
    val spokenPunctuation: Boolean = false,
    val lexiconRestore: Boolean = true,
    val contextBiasing: Boolean = true,
    val dualPass: Boolean = false,
    val aiEnabled: Boolean = false,
    val aiBaseUrl: String = "https://api.openai.com/v1",
    val aiModel: String = "gpt-4o-mini",
    val aiKey: String = "",
    val aiTimeoutMs: Int = 6000,
    val historyEnabled: Boolean = true,
    val excludedApps: Set<String> = emptySet(),
    val bankingPreset: Boolean = true,
    val bubbleSizeDp: Int = 56,
    val bubbleX: Int = -1,
    val bubbleY: Int = -1,
    val snoozeUntil: Long = 0,
    val idleReleaseSec: Int = 60,
    val beam: Int = 0,
    val lowCpu: Boolean = false,
    val biasScore: Float = 0f,
    val autoStopOnPause: Boolean = false,
    // Stats kept apart from history so they survive deleting or turning history off.
    val statWords: Long = 0,
    val statSpeakingMs: Long = 0,
    val statSessions: Long = 0,
)

class SettingsRepository(private val context: Context) {
    private object K {
        val onboarding = booleanPreferencesKey("onboarding_done")
        val theme = stringPreferencesKey("theme")
        val model = stringPreferencesKey("model")
        val language = stringPreferencesKey("language")
        val fillers = booleanPreferencesKey("remove_fillers")
        val punct = booleanPreferencesKey("auto_punct")
        val spoken = booleanPreferencesKey("spoken_punct")
        val lexicon = booleanPreferencesKey("lexicon_restore")
        val bias = booleanPreferencesKey("context_bias")
        val dual = booleanPreferencesKey("dual_pass")
        val ai = booleanPreferencesKey("ai_enabled")
        val aiUrl = stringPreferencesKey("ai_url")
        val aiModel = stringPreferencesKey("ai_model")
        val aiKey = stringPreferencesKey("ai_key")
        val aiTimeout = intPreferencesKey("ai_timeout")
        val history = booleanPreferencesKey("history_enabled")
        val excluded = stringSetPreferencesKey("excluded_apps")
        val banking = booleanPreferencesKey("banking_preset")
        val bubbleSize = intPreferencesKey("bubble_size")
        val bubbleX = intPreferencesKey("bubble_x")
        val bubbleY = intPreferencesKey("bubble_y")
        val snooze = longPreferencesKey("snooze_until")
        val idle = intPreferencesKey("idle_release")
        val beam = intPreferencesKey("beam")
        val lowCpu = booleanPreferencesKey("low_cpu")
        val biasScore = floatPreferencesKey("bias_score")
        val autoStop = booleanPreferencesKey("auto_stop")
        val sWords = longPreferencesKey("stat_words")
        val sMs = longPreferencesKey("stat_ms")
        val sSessions = longPreferencesKey("stat_sessions")
    }

    val flow: Flow<AppSettings> = context.dataStore.data.map { p -> p.toSettings() }

    suspend fun current(): AppSettings = flow.first()

    private fun Preferences.toSettings() = AppSettings(
        onboardingDone = this[K.onboarding] ?: false,
        theme = ThemeMode.from(this[K.theme]),
        model = this[K.model] ?: "en-fa",
        language = this[K.language] ?: "fa",
        removeFillers = this[K.fillers] ?: true,
        autoPunctuation = this[K.punct] ?: true,
        spokenPunctuation = this[K.spoken] ?: false,
        lexiconRestore = this[K.lexicon] ?: true,
        contextBiasing = this[K.bias] ?: true,
        dualPass = this[K.dual] ?: false,
        aiEnabled = this[K.ai] ?: false,
        aiBaseUrl = this[K.aiUrl] ?: "https://api.openai.com/v1",
        aiModel = this[K.aiModel] ?: "gpt-4o-mini",
        aiKey = this[K.aiKey] ?: "",
        aiTimeoutMs = this[K.aiTimeout] ?: 6000,
        historyEnabled = this[K.history] ?: true,
        excludedApps = this[K.excluded] ?: emptySet(),
        bankingPreset = this[K.banking] ?: true,
        bubbleSizeDp = this[K.bubbleSize] ?: 56,
        bubbleX = this[K.bubbleX] ?: -1,
        bubbleY = this[K.bubbleY] ?: -1,
        snoozeUntil = this[K.snooze] ?: 0,
        idleReleaseSec = this[K.idle] ?: 60,
        beam = this[K.beam] ?: 0,
        lowCpu = this[K.lowCpu] ?: false,
        biasScore = this[K.biasScore] ?: 0f,
        autoStopOnPause = this[K.autoStop] ?: false,
        statWords = this[K.sWords] ?: 0,
        statSpeakingMs = this[K.sMs] ?: 0,
        statSessions = this[K.sSessions] ?: 0,
    )

    suspend fun update(block: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val s = block(p.toSettings())
            p[K.onboarding] = s.onboardingDone
            p[K.theme] = s.theme.id
            p[K.model] = s.model
            p[K.language] = s.language
            p[K.fillers] = s.removeFillers
            p[K.punct] = s.autoPunctuation
            p[K.spoken] = s.spokenPunctuation
            p[K.lexicon] = s.lexiconRestore
            p[K.bias] = s.contextBiasing
            p[K.dual] = s.dualPass
            p[K.ai] = s.aiEnabled
            p[K.aiUrl] = s.aiBaseUrl
            p[K.aiModel] = s.aiModel
            p[K.aiKey] = s.aiKey
            p[K.aiTimeout] = s.aiTimeoutMs
            p[K.history] = s.historyEnabled
            p[K.excluded] = s.excludedApps
            p[K.banking] = s.bankingPreset
            p[K.bubbleSize] = s.bubbleSizeDp
            p[K.bubbleX] = s.bubbleX
            p[K.bubbleY] = s.bubbleY
            p[K.snooze] = s.snoozeUntil
            p[K.idle] = s.idleReleaseSec
            p[K.beam] = s.beam
            p[K.lowCpu] = s.lowCpu
            p[K.biasScore] = s.biasScore
            p[K.autoStop] = s.autoStopOnPause
            p[K.sWords] = s.statWords
            p[K.sMs] = s.statSpeakingMs
            p[K.sSessions] = s.statSessions
        }
    }
}

/** Banking and payment apps where the bubble never appears (on top of the user's own list). */
object BankingPreset {
    val packages = setOf(
        // Iran
        "ir.mci.ecareapp", "com.bpm.sekeh", "ir.tejaratbank.tata.mobile.android.tejarat", "com.isc.bsinew", "ir.bmi.bam.nativeweb",
        "com.mellat.mobilebanking", "ir.mellat.mellatbank", "com.sibche.aspardproject.app", "ir.bankmaskan.mobilebank",
        "com.farazpardazan.enbank", "com.pasargad.mobile", "com.parsian.mobilebanking", "ir.resalat.mobilebank",
        "com.saman.mobilebanking", "ir.ayandeh.mobilebank", "com.refah.mobilebank", "ir.sb24.sb24", "com.adpdigital.mbs.ayande",
        "com.myirancell", "ir.asanpardakht.android", "com.top.topapplication", "ir.blu.bank", "com.kishware.blubank",
        "ir.wepod.app", "com.dotin.wepod", "ir.hamrahcard.app", "com.sadad.vadin",
        // International
        "com.paypal.android.p2pmobile", "com.venmo", "com.squareup.cash", "com.chase.sig.android", "com.wf.wellsfargomobile",
        "com.bankofamerica.cashpromobile", "com.infonow.bofa", "com.citi.citimobile", "com.usaa.mobile.android.usaa",
        "com.revolut.revolut", "com.transferwise.android", "de.number26.android", "com.monzo.android", "com.starlingbank.android",
        "com.barclays.android.barclaysmobilebanking", "uk.co.hsbc.hsbcukmobilebanking", "com.google.android.apps.walletnfcrel",
        "com.samsung.android.spay", "com.coinbase.android", "com.binance.dev", "com.kraken.trade", "piuk.blockchain.android",
        "io.metamask", "com.wallet.crypto.trustapp", "com.x8bit.bitwarden", "com.lastpass.lpandroid", "com.agilebits.onepassword",
        "com.google.android.apps.authenticator2", "com.azure.authenticator", "com.authy.authy",
    )
}

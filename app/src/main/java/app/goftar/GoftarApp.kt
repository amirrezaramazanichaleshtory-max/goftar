package app.goftar

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.goftar.asr.AsrEngine
import app.goftar.asr.Dictation
import app.goftar.asr.ModelManager
import app.goftar.data.GoftarDatabase
import app.goftar.data.SettingsRepository

class GoftarApp : Application() {
    lateinit var models: ModelManager; private set
    lateinit var engine: AsrEngine; private set
    lateinit var settings: SettingsRepository; private set
    lateinit var dictation: Dictation; private set
    val db: GoftarDatabase get() = GoftarDatabase.get(this)

    override fun onCreate() {
        super.onCreate()
        instance = this
        app.goftar.diag.Diag.init(this)
        models = ModelManager(this)
        engine = AsrEngine(models)
        settings = SettingsRepository(this)
        dictation = Dictation(this, engine, settings)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_MIC, getString(R.string.channel_mic), NotificationManager.IMPORTANCE_LOW))
    }

    companion object {
        const val CHANNEL_MIC = "mic"
        lateinit var instance: GoftarApp; private set
    }
}

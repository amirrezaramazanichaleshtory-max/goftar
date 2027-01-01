package app.goftar.asr

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

/**
 * Model files. They ship uncompressed in the APK under assets/models/ (the Gradle task gunzips the .gz files from the
 * repository's models/ folder and aaptOptions keep them stored, not deflated) and are copied once to filesDir so
 * tinyasr_load_file can stream them from disk. Everything works offline.
 */
class ModelManager(private val context: Context) {

    enum class Model(val id: String, val asset: String?) {
        EN_FA("en-fa", "models/en-fa.tzf"),
        FA("fa", "models/fa.tzf"),
        CUSTOM("custom", null);

        companion object {
            fun from(id: String?): Model = entries.firstOrNull { it.id == id } ?: EN_FA
        }
    }

    val dir: File = File(context.filesDir, "models").apply { mkdirs() }
    val vadFile: File get() = File(dir, "silero_vad.onnx")
    val parFile: File get() = File(dir, "tinypar.tpar")
    val customFile: File get() = File(dir, "custom.tzf")

    fun fileFor(model: Model): File = when (model) {
        Model.EN_FA -> File(dir, "en-fa.tzf")
        Model.FA -> File(dir, "fa.tzf")
        Model.CUSTOM -> customFile
    }

    fun isBundled(model: Model): Boolean = model.asset != null && assetExists(model.asset)

    fun isAvailable(model: Model): Boolean = when (model) {
        Model.CUSTOM -> customFile.length() > 0
        else -> isBundled(model) || fileFor(model).length() > 0
    }

    /** Copies bundled models to filesDir if missing or if the APK's copy changed size (an app update). */
    @Synchronized
    fun ensureInstalled(model: Model) {
        copyAssetIfNeeded("models/silero_vad.onnx", vadFile)
        if (assetExists("models/tinypar.tpar")) copyAssetIfNeeded("models/tinypar.tpar", parFile)
        val asset = model.asset
        if (asset != null) copyAssetIfNeeded(asset, fileFor(model))
        if (!fileFor(model).exists() || fileFor(model).length() == 0L) {
            throw IOException("Model ${model.id} is not installed")
        }
    }

    /** Imports a user-chosen .tzf (validated later by loading it). */
    fun importCustom(uri: Uri): File {
        val tmp = File(dir, "custom.tzf.tmp")
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Cannot open $uri" }
            tmp.outputStream().use { input.copyTo(it, 1 shl 16) }
        }
        val header = tmp.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
        if (header[0] == 0x1f.toByte() && header[1] == 0x8b.toByte()) {
            // A .tzf.gz: unpack it, tinyasr wants the raw file.
            val raw = File(dir, "custom.tzf.raw")
            java.util.zip.GZIPInputStream(tmp.inputStream().buffered()).use { gz -> raw.outputStream().use { gz.copyTo(it, 1 shl 16) } }
            tmp.delete()
            raw.renameTo(customFile)
        } else {
            tmp.renameTo(customFile)
        }
        return customFile
    }

    private fun assetExists(path: String): Boolean = try {
        context.assets.openFd(path).use { true }
    } catch (_: IOException) {
        // openFd fails for compressed assets; fall back to open.
        try { context.assets.open(path).use { true } } catch (_: IOException) { false }
    }

    private fun assetLength(path: String): Long = try {
        context.assets.openFd(path).use { it.length }
    } catch (_: IOException) { -1L }

    private fun copyAssetIfNeeded(asset: String, dest: File) {
        val len = assetLength(asset)
        if (dest.exists() && (len < 0 || dest.length() == len)) return
        val tmp = File(dest.parentFile, dest.name + ".part")
        context.assets.open(asset).use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 16) } }
        if (!tmp.renameTo(dest)) throw IOException("Cannot install $asset")
    }
}

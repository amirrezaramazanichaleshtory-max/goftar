package app.goftar.asr

/**
 * Thin JNI surface over tinyasr's C API (include/tinyasr.h at the pinned commit). Strings returned by tinyasr are
 * copied in C into UTF-8 byte arrays right away; decode them with [utf8].
 *
 * Not thread-safe: call only from [AsrEngine]'s dedicated engine thread.
 */
object TinyAsrNative {
    @Volatile
    var loaded: Boolean = false
        private set
    var loadError: String? = null
        private set

    init {
        try {
            System.loadLibrary("goftar_jni")
            loaded = true
        } catch (t: Throwable) {
            loadError = t.message
        }
    }

    fun utf8(b: ByteArray?): String? = b?.toString(Charsets.UTF_8)

    @JvmStatic external fun version(): Int
    @JvmStatic external fun load(asrPath: String, vadPath: String, errOut: Array<String?>): Long
    @JvmStatic external fun setPara(models: Long, parPath: String, errOut: Array<String?>): Boolean
    @JvmStatic external fun pinAndSetThreads(models: Long, maxThreads: Int): Int
    @JvmStatic external fun free(models: Long)
    @JvmStatic external fun chunkMs(models: Long): Int
    @JvmStatic external fun langs(models: Long): Array<String>

    @JvmStatic external fun sessionNew(models: Long, lang: String, beam: Int, lowCpu: Boolean, errOut: Array<String?>): Long
    @JvmStatic external fun sessionSetContext(session: Long, title: String?, description: String?, caption: String?, score: Float)
    @JvmStatic external fun sessionPush(session: Long, pcm: FloatArray, n: Int): ByteArray?
    @JvmStatic external fun sessionFinish(session: Long): ByteArray?
    @JvmStatic external fun sessionFree(session: Long)

    @JvmStatic external fun fileNew(models: Long, lang: String, beam: Int, errOut: Array<String?>): Long
    @JvmStatic external fun fileSetContext(file: Long, title: String?, description: String?, caption: String?, score: Float)
    @JvmStatic external fun filePush(file: Long, pcm: FloatArray, n: Int)
    @JvmStatic external fun fileFinish(file: Long)
    @JvmStatic external fun fileNext(file: Long): ByteArray?
    @JvmStatic external fun fileFree(file: Long)
}

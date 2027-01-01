package app.goftar.diag

import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory diagnostics log for bug reports: bubble decisions, dictation states, engine timing and crashes.
 * It never holds dictated text or audio; callers log only lengths, timings and reasons. Nothing leaves the phone
 * unless the user shares the report from Settings.
 */
object Diag {
    private const val TAG = "GoftarDiag"
    private const val MAX = 800
    private val lines = ArrayDeque<String>(MAX)
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var crashFile: File? = null
    private var lastKey: String? = null
    private var lastKeyCount = 0

    fun init(context: Context) {
        crashFile = File(context.filesDir, "last_crash.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                crashFile?.writeText("${fmt.format(Date())} thread=${t.name}\n${Log.getStackTraceString(e)}\n\nRecent log:\n${snapshot()}")
            } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }
        log("app", "start pid=${Process.myPid()} sdk=${Build.VERSION.SDK_INT} device=${Build.MANUFACTURER} ${Build.MODEL}")
    }

    /** Logs one line; identical consecutive lines are folded into a count so event storms stay readable. */
    fun log(area: String, msg: String) {
        val key = "$area|$msg"
        synchronized(lines) {
            if (key == lastKey) {
                lastKeyCount++
                if (lines.isNotEmpty()) lines[lines.size - 1] = "${fmt.format(Date())} [$area] $msg (x${lastKeyCount + 1})"
                return
            }
            lastKey = key; lastKeyCount = 0
            if (lines.size >= MAX) lines.removeFirst()
            lines.addLast("${fmt.format(Date())} [$area] $msg")
        }
        Log.d(TAG, "[$area] $msg")
    }

    /** Measures [block] and logs it when it takes longer than [warnMs] (work on the main thread, mostly). */
    inline fun <T> timed(area: String, what: String, warnMs: Long = 16, block: () -> T): T {
        val t0 = SystemClock.elapsedRealtime()
        try { return block() } finally {
            val ms = SystemClock.elapsedRealtime() - t0
            if (ms >= warnMs) log(area, "SLOW $what ${ms}ms")
        }
    }

    fun snapshot(): String = synchronized(lines) { lines.joinToString("\n") }

    /** The full report: device, recent log, last crash and this process's own logcat. */
    fun report(context: Context, extra: String): String = buildString {
        val pi = try { context.packageManager.getPackageInfo(context.packageName, 0) } catch (_: Throwable) { null }
        appendLine("Goftar ${pi?.versionName} (${pi?.longVersionCode})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}, ABI ${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("CPU capacity: ${cpuCapacities()}")
        appendLine(extra)
        appendLine()
        appendLine("== Recent events ==")
        appendLine(snapshot())
        crashFile?.takeIf { it.exists() }?.let { appendLine(); appendLine("== Last crash =="); appendLine(it.readText().take(20_000)) }
        appendLine()
        appendLine("== logcat (this app only) ==")
        append(ownLogcat())
    }

    private fun cpuCapacities(): String = (0 until 16).mapNotNull { i ->
        File("/sys/devices/system/cpu/cpu$i/cpu_capacity").takeIf { it.exists() }?.let { f -> try { f.readText().trim() } catch (_: Throwable) { "?" } }
    }.joinToString(",")

    private fun ownLogcat(): String = try {
        val p = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=${Process.myPid()}", "-t", "1500").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        // Drop lines of other tags that could carry text from other apps; keep ours, the runtime's and crashes.
        out.lineSequence().filter { l ->
            l.contains("Goftar") || l.contains("AndroidRuntime") || l.contains("ActivityManager") || l.contains(" F ") ||
                l.contains("tinyasr") || l.contains("libc") || l.contains("Choreographer") || l.contains("AudioRecord")
        }.joinToString("\n").takeLast(120_000)
    } catch (t: Throwable) { "logcat unavailable: ${t.message}" }
}

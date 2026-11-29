package com.aegis.chat.log

import android.content.Context
import android.os.Build
import android.util.Log
import com.aegis.chat.AppInfo
import com.aegis.chat.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

/**
 * In-memory diagnostic log (ring buffer, last 500 entries) for "帮助与反馈 →
 * 导出日志".
 *
 * Privacy: message text, attachment bytes, passwords and tokens are never
 * logged. Network entries contain only method/path (query values stripped)/
 * status/duration; WS entries only the event type; exceptions only class name +
 * message after [redact].
 */
object AppLog {

    data class Entry(
        val timestampMillis: Long,
        val category: String,
        val message: String,
    )

    private const val MAX_ENTRIES = 500
    private const val CRASH_FILE = "aegis-last-crash.txt"
    private val buffer = Collections.synchronizedList(ArrayDeque<Entry>())

    @Volatile
    private var crashHandlerInstalled = false

    /** Extra context filled by the host (server address/version, account state). */
    @Volatile
    var serverLabel: String = ""

    @Volatile
    var serverVersion: String = ""

    fun event(category: String, message: String) {
        // 诊断用：debug 构建额外镜像一份到 logcat，便于用 adb 直接观察
        // （发版不受影响：只有 DEBUG 才打）。
        if (BuildConfig.DEBUG) {
            runCatching { Log.d("Aegis/$category", redact(message)) }
        }
        buffer.add(
            Entry(
                timestampMillis = System.currentTimeMillis(),
                category = category,
                message = redact(message),
            ),
        )
        trim()
    }

    fun network(method: String, path: String, status: Int, durationMs: Long) {
        event("NET", "$method ${stripQuery(path)} -> $status (${durationMs}ms)")
    }

    fun networkFailed(method: String, path: String, durationMs: Long, error: String?) {
        event("NET", "$method ${stripQuery(path)} -> FAILED (${durationMs}ms) ${error.orEmpty()}")
    }

    fun ws(type: String) {
        event("WS", type)
    }

    fun exception(tag: String, error: Throwable) {
        event("ERR", "$tag: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    /**
     * Exception plus its top stack frames (class/method/file:line only). Used
     * for the call media path, where "會閃退" reports need the exact line.
     */
    fun throwable(tag: String, error: Throwable) {
        event("ERR", "$tag: ${error.javaClass.name}: ${error.message.orEmpty()}")
        stackFrames(error).forEach { frame -> event("ERR", "    at $frame") }
        error.cause?.let { cause ->
            event("ERR", "$tag caused by ${cause.javaClass.name}: ${cause.message.orEmpty()}")
        }
    }

    /** One step of the 1:1 call lifecycle (start / permission / service / engine). */
    fun call(step: String) {
        event("CALL", step)
    }

    /**
     * Installs the process-wide last-resort handler used by "导出日志".
     *
     * A fatal error is written to the ring buffer *and* to
     * `filesDir/aegis-last-crash.txt` (the ring buffer dies with the process),
     * then handed to the handler the runtime installed before us: logcat keeps
     * logging and the process is still killed as usual. Idempotent.
     */
    fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                event("CRASH", "fatal thread=${thread.name} ${error.javaClass.name}: ${error.message.orEmpty()}")
                stackFrames(error).forEach { frame -> event("CRASH", "    at $frame") }
                error.cause?.let { cause ->
                    event("CRASH", "caused by ${cause.javaClass.name}: ${cause.message.orEmpty()}")
                }
                persistCrash(appContext)
            }
            if (previous != null) {
                // Never swallow: the default handler logs to logcat, runs the
                // crash dialog and kills the process — exactly as before.
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    /** Crash text saved by [installCrashHandler]; survives the process death. */
    fun lastCrash(context: Context): String? = runCatching {
        val file = File(context.applicationContext.filesDir, CRASH_FILE)
        if (file.exists() && file.length() > 0L) file.readText() else null
    }.getOrNull()

    fun clearLastCrash(context: Context) {
        runCatching { File(context.applicationContext.filesDir, CRASH_FILE).delete() }
    }

    /** Lets a unit test install the handler twice in the same JVM. */
    internal fun resetCrashHandlerForTest() {
        crashHandlerInstalled = false
    }

    private fun persistCrash(context: Context) {
        runCatching {
            val text = snapshot()
                .filter { it.category == "CRASH" }
                .joinToString(separator = "\n") { entry ->
                    "${Date(entry.timestampMillis)} ${entry.message}"
                }
            val file = File(context.filesDir, CRASH_FILE)
            FileOutputStream(file, false).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                // The process is about to die: make sure the bytes hit the disk.
                out.fd.sync()
            }
        }
    }

    private fun stackFrames(error: Throwable, limit: Int = 12): List<String> =
        error.stackTrace.take(limit).map { frame ->
            "${frame.className}.${frame.methodName}(${frame.fileName ?: "?"}:${frame.lineNumber})"
        }

    fun snapshot(): List<Entry> = synchronized(buffer) { buffer.toList() }

    fun clear() = synchronized(buffer) { buffer.clear() }

    /** Redacts credentials and message-like payloads from free text. */
    fun redact(text: String): String {
        var result = text
        result = result.replace(Regex("(?i)(token|password|authorization)\\s*[=:]\\s*[^,;\\s]+"), "$1=<redacted>")
        result = result.replace(Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+"), "Bearer <redacted>")
        result = result.replace(Regex("(token|code)=([^&\\s]+)"), "$1=<redacted>")
        return result
    }

    /** Renders the exportable text file (never contains message plaintext). */
    fun exportText(context: Context): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val builder = StringBuilder()
        builder.appendLine("Aegis diagnostic log")
        builder.appendLine("app=${AppInfo.versionName}")
        builder.appendLine("android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        builder.appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
        builder.appendLine("server=${serverLabel.ifBlank { "-" }} version=${serverVersion.ifBlank { "-" }}")
        builder.appendLine("exportedAt=$time")
        builder.appendLine("entries=${snapshot().size} (ring buffer max 500; no messages/tokens/passwords)")
        builder.appendLine("------------------------------------------------------------")
        val format = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        snapshot().forEach { entry ->
            builder.append(format.format(Date(entry.timestampMillis)))
            builder.append(' ')
            builder.append(entry.category)
            builder.append(' ')
            builder.append(entry.message)
            builder.appendLine()
        }
        // The ring buffer is in memory only, so a fatal crash is additionally
        // persisted to disk by installCrashHandler(). Surface it here (the
        // 1:1 call crashes are the reason this exists).
        builder.appendLine("------------------------------------------------------------")
        builder.appendLine("--- last persisted crash (aegis-last-crash.txt) ---")
        val crash = lastCrash(context)
        builder.append(if (crash != null) redact(crash) else "(none)")
        builder.appendLine()
        return builder.toString()
    }

    private fun trim() {
        synchronized(buffer) {
            while (buffer.size > MAX_ENTRIES) buffer.removeAt(0)
        }
    }

    private fun stripQuery(path: String): String = path.substringBefore('?')
}

package com.aegis.chat.log

import android.content.Context
import android.os.Build
import com.aegis.chat.AppInfo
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
    private val buffer = Collections.synchronizedList(ArrayDeque<Entry>())

    /** Extra context filled by the host (server address/version, account state). */
    @Volatile
    var serverLabel: String = ""

    @Volatile
    var serverVersion: String = ""

    fun event(category: String, message: String) {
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
        return builder.toString()
    }

    private fun trim() {
        synchronized(buffer) {
            while (buffer.size > MAX_ENTRIES) buffer.removeAt(0)
        }
    }

    private fun stripQuery(path: String): String = path.substringBefore('?')
}

package com.heaven.editor.studio.android.io

import java.util.ArrayDeque

enum class IoLogLevel { INFO, WARN, ERROR }

data class IoLogEntry(
    val timestampMs: Long,
    val level: IoLogLevel,
    val tag: String,
    val message: String,
    val details: String? = null
)

/**
 * Thread-safe bounded diagnostic logger for tracking import/export detection, parsing,
 * missing dependencies, zip-slip rejections, and export failures.
 */
object StudioIoLogger {
    private const val MAX_ENTRIES = 250
    private val buffer = ArrayDeque<IoLogEntry>(MAX_ENTRIES)

    @Synchronized
    fun info(tag: String, message: String, details: String? = null) {
        append(IoLogLevel.INFO, tag, message, details)
    }

    @Synchronized
    fun warn(tag: String, message: String, details: String? = null) {
        append(IoLogLevel.WARN, tag, message, details)
    }

    @Synchronized
    fun error(tag: String, message: String, details: String? = null) {
        append(IoLogLevel.ERROR, tag, message, details)
    }

    @Synchronized
    fun recentEntries(limit: Int = 50): List<IoLogEntry> {
        val list = buffer.toList()
        return if (list.size <= limit) list else list.takeLast(limit)
    }

    @Synchronized
    fun clear() {
        buffer.clear()
    }

    @Synchronized
    fun formatSummary(limit: Int = 25): String {
        val entries = recentEntries(limit)
        if (entries.isEmpty()) return "No I/O events logged yet."
        return entries.joinToString("\n") { entry ->
            val extra = entry.details?.let { " | $it" } ?: ""
            "[${entry.level.name}] ${entry.tag}: ${entry.message}$extra"
        }
    }

    private fun append(level: IoLogLevel, tag: String, message: String, details: String?) {
        if (buffer.size >= MAX_ENTRIES) {
            buffer.removeFirst()
        }
        buffer.addLast(IoLogEntry(System.currentTimeMillis(), level, tag, message, details))
    }
}

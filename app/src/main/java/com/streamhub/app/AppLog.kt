package com.streamhub.app

import android.content.Context
import android.util.Log
import java.io.File
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val LOG_TAG = "StreamHub"
private const val MAX_ENTRIES = 300
private const val MAX_MEMORY_CHARS = 64 * 1024
private const val MAX_FILE_BYTES = 128 * 1024L
private const val MAX_MESSAGE_CHARS = 1400
private const val MAX_COMMAND_ERROR_CHARS = 900

private val AnsiPattern = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
private val UrlPattern = Regex("(?i)\\bhttps?://[^\\s\"'<>\\\\]+")
private val SensitiveAssignmentPattern = Regex(
    "(?i)\\b(access_token|token|signature|sig|lsig|expire|expires|key|secret|password|passwd|authorization|cookie|set-cookie)\\s*=\\s*([^\\s&\"']+)",
)
private val BearerPattern = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/-]+=*")
private val SensitiveHeaderPattern = Regex("(?i)\\b(cookie|set-cookie|authorization)\\s*:\\s*[^\\r\\n]+")
private val WhitespacePattern = Regex("\\s+")
private val DownloadProgressPattern = Regex("^\\[download\\]\\s+\\d+(?:\\.\\d+)?%")
private val ErrorLinePattern = Regex(
    "(?i)error|exception|traceback|failed|failure|unable|unsupported|not found|denied|forbidden|refused|timed out|invalid|conversion failed|no such file",
)
private val TimestampFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.US).withZone(ZoneId.systemDefault())

internal fun redactLogText(raw: String, maxLength: Int = MAX_MESSAGE_CHARS): String {
    if (raw.isEmpty()) return ""
    var text = AnsiPattern.replace(raw, "")
    text = UrlPattern.replace(text) { match -> redactUrl(match.value) }
    text = SensitiveAssignmentPattern.replace(text) { match ->
        "${match.groupValues[1]}=***"
    }
    text = BearerPattern.replace(text, "Bearer ***")
    text = SensitiveHeaderPattern.replace(text) { match ->
        "${match.groupValues[1]}: ***"
    }
    val cleaned = StringBuilder(text.length)
    var lastSpace = false
    for (char in text) {
        if (char == '\r' || char == '\n' || char == '\t' || char.isWhitespace()) {
            if (!lastSpace && cleaned.isNotEmpty()) cleaned.append(' ')
            lastSpace = true
        } else if (!Character.isISOControl(char)) {
            cleaned.append(char)
            lastSpace = false
        }
    }
    val normalized = WhitespacePattern.replace(cleaned.toString(), " ").trim()
    if (normalized.length <= maxLength) return normalized
    if (maxLength <= 1) return normalized.take(maxLength.coerceAtLeast(0))
    return normalized.take(maxLength - 1).trimEnd() + "…"
}

private fun redactUrl(url: String): String {
    val trailing = url.takeLastWhile { it in ").,;:]}" }
    val core = if (trailing.isEmpty()) url else url.dropLast(trailing.length)
    val uri = runCatching { URI(core) }.getOrNull()
    val host = uri?.host
    if (host.isNullOrBlank()) return "[tautan]$trailing"
    val scheme = uri.scheme?.lowercase(Locale.US) ?: "https"
    val path = uri.rawPath.orEmpty().take(80)
    return "$scheme://$host$path$trailing"
}

// Ringkas keluaran yt-dlp/FFmpeg: buang progres dan baris kosong, ambil baris
// yang paling mungkin menjelaskan kegagalan, lalu redaksi URL/token.
internal fun summarizeCommandError(
    raw: String,
    maxLines: Int = 6,
    maxChars: Int = MAX_COMMAND_ERROR_CHARS,
): String {
    if (raw.isBlank() || maxLines <= 0) return "<tanpa keluaran>"
    val lines = raw
        .replace(AnsiPattern, "")
        .replace('\u0000', ' ')
        .split('\n', '\r')
        .map { it.trim() }
        .filter { it.isNotEmpty() && !DownloadProgressPattern.containsMatchIn(it) }
    if (lines.isEmpty()) return "<tanpa keluaran>"
    val interesting = lines.filter { ErrorLinePattern.containsMatchIn(it) }
    val selected = (if (interesting.isNotEmpty()) interesting else lines).takeLast(maxLines)
    return redactLogText(selected.joinToString(" | "), maxChars)
}

internal fun describeThrowable(error: Throwable, maxFrames: Int = 3): String {
    val builder = StringBuilder()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 4) {
        if (depth > 0) builder.append(" <- ")
        builder.append(current.javaClass.name)
        val detail = current.message.orEmpty().trim()
        if (detail.isNotEmpty()) builder.append(": ").append(detail)
        if (depth == 0 && maxFrames > 0) {
            val frames = current.stackTrace.take(maxFrames).joinToString(" <- ") { frame ->
                val className = frame.className.substringAfterLast('.')
                "$className.${frame.methodName}:${frame.lineNumber}"
            }
            if (frames.isNotEmpty()) builder.append(" [").append(frames).append(']')
        }
        val next = current.cause
        if (next === current) break
        current = next
        depth++
    }
    return builder.toString()
}

internal object AppLog {
    private val lock = Any()
    private val entries = ArrayDeque<String>()
    private var totalChars = 0
    private var logFile: File? = null
    private val installed = AtomicBoolean(false)

    fun init(context: Context) {
        if (installed.get()) return
        val appContext = context.applicationContext
        synchronized(lock) {
            runCatching {
                val dir = File(appContext.filesDir, "diagnostics").apply { mkdirs() }
                val file = File(dir, "streamhub.log")
                logFile = file
                loadLocked(file)
            }
            installed.set(true)
        }
        installCrashHandler()
    }

    fun info(category: String, message: String, error: Throwable? = null) {
        append(Log.INFO, "I", category, message, error)
    }

    fun warn(category: String, message: String, error: Throwable? = null) {
        append(Log.WARN, "W", category, message, error)
    }

    fun error(category: String, message: String, error: Throwable? = null) {
        append(Log.ERROR, "E", category, message, error)
    }

    fun snapshot(): String = synchronized(lock) {
        if (entries.isEmpty()) "Belum ada log diagnostik." else entries.joinToString("\n")
    }

    fun count(): Int = synchronized(lock) { entries.size }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            totalChars = 0
            runCatching { logFile?.writeText("") }
        }
    }

    private fun append(
        priority: Int,
        level: String,
        category: String,
        message: String,
        error: Throwable?,
    ) {
        val raw = buildString {
            append(message)
            if (error != null) {
                if (isNotEmpty()) append(" | ")
                append(describeThrowable(error))
            }
        }
        val cleanCategory = category.lowercase(Locale.US).filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            .ifBlank { "app" }
        val cleanMessage = redactLogText(raw, MAX_MESSAGE_CHARS)
        val line = "${TimestampFormatter.format(Instant.now())} $level/$cleanCategory $cleanMessage"
        synchronized(lock) {
            addEntryLocked(line)
            logFile?.let { persistLocked(it, line) }
        }
        runCatching { Log.println(priority, LOG_TAG, line) }
    }

    private fun addEntryLocked(line: String) {
        entries.addLast(line)
        totalChars += line.length + 1
        while (entries.size > MAX_ENTRIES || (totalChars > MAX_MEMORY_CHARS && entries.size > 1)) {
            val removed = entries.removeFirst()
            totalChars -= removed.length + 1
        }
    }

    private fun persistLocked(file: File, line: String) {
        runCatching {
            file.parentFile?.mkdirs()
            if (file.length() + line.length + 1 > MAX_FILE_BYTES) {
                rewriteFileLocked(file)
            } else {
                file.appendText(line + "\n")
            }
        }
    }

    private fun rewriteFileLocked(file: File) {
        val kept = StringBuilder()
        for (index in entries.indices.reversed()) {
            val entry = entries[index]
            if (kept.length + entry.length + 1 > MAX_FILE_BYTES / 2) break
            if (kept.isNotEmpty()) kept.insert(0, '\n')
            kept.insert(0, entry)
        }
        file.writeText(kept.toString())
    }

    private fun loadLocked(file: File) {
        if (!file.isFile || file.length() == 0L) return
        val lines = runCatching { file.readLines().takeLast(MAX_ENTRIES) }.getOrDefault(emptyList())
        lines.forEach { line ->
            if (line.isNotBlank()) {
                val trimmed = line.take(MAX_MESSAGE_CHARS + 80)
                addEntryLocked(trimmed)
            }
        }
        if (file.length() > MAX_FILE_BYTES) {
            runCatching { rewriteFileLocked(file) }
        }
    }

    private fun installCrashHandler() {
        val wrapped = AtomicBoolean(false)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            if (wrapped.compareAndSet(false, true)) {
                runCatching {
                    error(
                        "crash",
                        "thread=${thread.name}",
                        error,
                    )
                }
            }
            previous?.uncaughtException(thread, error)
        }
    }
}

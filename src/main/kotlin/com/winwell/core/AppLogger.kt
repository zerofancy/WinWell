package com.winwell.core

import java.io.PrintWriter
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object AppLogger {
    private const val MAX_LOG_BYTES = 2L * 1024 * 1024 // 2 MB
    private val timeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val lock = Any()
    private val pid: Long = runCatching { ProcessHandle.current().pid() }.getOrDefault(-1L)

    @Volatile
    private var logFile: Path? = null

    fun init(file: Path, installUncaughtHandler: Boolean = true) {
        synchronized(lock) {
            logFile = file
            runCatching {
                file.parent?.let { Files.createDirectories(it) }
                rotateIfNeeded(file)
            }
        }
        if (installUncaughtHandler) {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                error("Uncaught exception on thread '${thread.name}'", throwable)
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    fun info(message: String) = write("INFO", message, null)

    fun warn(message: String, throwable: Throwable? = null) = write("WARN", message, throwable)

    fun error(message: String, throwable: Throwable? = null) = write("ERROR", message, throwable)

    private fun write(level: String, message: String, throwable: Throwable?) {
        val target = logFile ?: return
        val timestamp = LocalDateTime.now().format(timeFormatter)
        val threadName = Thread.currentThread().name
        val entry = buildString {
            append(timestamp)
            append(" [PID:")
            append(pid)
            append("] [")
            append(level)
            append("] [")
            append(threadName)
            append("] ")
            append(message)
            append('\n')
            if (throwable != null) {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                append(sw.toString())
                if (!endsWith('\n')) append('\n')
            }
        }
        synchronized(lock) {
            runCatching {
                target.parent?.let { Files.createDirectories(it) }
                rotateIfNeeded(target)
                Files.writeString(
                    target,
                    entry,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.APPEND,
                )
            }
        }
    }

    private fun rotateIfNeeded(file: Path) {
        if (Files.exists(file) && Files.size(file) >= MAX_LOG_BYTES) {
            val backup = file.resolveSibling("${file.fileName}.1")
            runCatching {
                Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}

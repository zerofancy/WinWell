package com.winwell.linux

import com.winwell.core.AppLogger
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class CommandResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
) {
    val isSuccess: Boolean
        get() = exitCode == 0
}

object LinuxProcessRunner {
    private val commandAvailability = ConcurrentHashMap<String, Boolean>()

    fun isCommandAvailable(executable: String): Boolean {
        return commandAvailability.computeIfAbsent(executable) { cmd ->
            if (cmd.contains('/')) {
                val f = File(cmd)
                f.exists() && f.canExecute()
            } else {
                val pathEnv = System.getenv("PATH").orEmpty()
                pathEnv.split(File.pathSeparatorChar)
                    .filter { it.isNotBlank() }
                    .any { dir ->
                        val f = File(dir, cmd)
                        f.isFile && f.canExecute()
                    }
            }
        }
    }

    fun run(command: List<String>, timeoutSeconds: Long = 8): CommandResult {
        return try {
            val process = ProcessBuilder(command).start()
            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()

            val outThread = Thread {
                runCatching {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        stdoutBuf.append(reader.readText())
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
            val errThread = Thread {
                runCatching {
                    process.errorStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        stderrBuf.append(reader.readText())
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                outThread.join(500)
                errThread.join(500)
                AppLogger.warn("Command timed out after ${timeoutSeconds}s: ${command.firstOrNull()}")
                return CommandResult(-1, stdoutBuf.toString(), "Timed out after ${timeoutSeconds}s")
            }

            outThread.join(1000)
            errThread.join(1000)
            CommandResult(process.exitValue(), stdoutBuf.toString(), stderrBuf.toString())
        } catch (e: Exception) {
            CommandResult(-1, "", e.message ?: e.javaClass.simpleName)
        }
    }

    fun launchDetached(command: List<String>): Boolean {
        return runCatching {
            ProcessBuilder(command)
                .redirectInput(ProcessBuilder.Redirect.DISCARD)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            true
        }.getOrDefault(false)
    }
}

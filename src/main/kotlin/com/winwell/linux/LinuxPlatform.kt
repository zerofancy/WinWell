package com.winwell.linux

import com.winwell.core.AppLogger
import com.winwell.ui.WinWellIconPainter
import java.awt.Desktop
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.UIManager

object LinuxPlatform {
    private const val DESKTOP_ENTRY_NAME = "winwell.desktop"

    fun openInFileManager(path: Path): Boolean {
        val abs = path.toAbsolutePath().normalize()
        if (!Files.exists(abs)) return false

        // 1. Prefer Freedesktop FileManager1 D-Bus ShowItems to highlight the exact file
        if (Files.isRegularFile(abs) && LinuxProcessRunner.isCommandAvailable("dbus-send")) {
            val uri = abs.toUri().toASCIIString()
            val res = LinuxProcessRunner.run(
                listOf(
                    "dbus-send",
                    "--session",
                    "--dest=org.freedesktop.FileManager1",
                    "--type=method_call",
                    "--print-reply",
                    "/org/freedesktop/FileManager1",
                    "org.freedesktop.FileManager1.ShowItems",
                    "array:string:$uri",
                    "string:",
                ),
                timeoutSeconds = 3,
            )
            if (res.isSuccess) return true
        }

        // 2. Fallback to xdg-open on the directory
        val targetDir = if (Files.isDirectory(abs)) abs else abs.parent ?: abs
        if (LinuxProcessRunner.isCommandAvailable("xdg-open")) {
            if (LinuxProcessRunner.launchDetached(listOf("xdg-open", targetDir.toString()))) {
                return true
            }
        }

        // 3. Last-resort AWT Desktop
        return runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(targetDir.toFile())
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun defaultAutostartFile(
        xdgConfigHome: String? = System.getenv("XDG_CONFIG_HOME"),
        userHome: String = System.getProperty("user.home"),
    ): Path {
        val configBase = if (!xdgConfigHome.isNullOrBlank()) {
            Paths.get(xdgConfigHome)
        } else {
            Paths.get(userHome, ".config")
        }
        return configBase.resolve("autostart").resolve(DESKTOP_ENTRY_NAME)
    }

    fun isStartupEnabled(autostartFile: Path = defaultAutostartFile()): Boolean {
        if (!Files.isRegularFile(autostartFile)) return false
        return runCatching {
            val lines = Files.readAllLines(autostartFile, Charsets.UTF_8)
            var hidden = false
            var gnomeEnabled = true
            for (raw in lines) {
                val line = raw.trim()
                if (line.equals("Hidden=true", ignoreCase = true)) hidden = true
                if (line.equals("X-GNOME-Autostart-enabled=false", ignoreCase = true)) gnomeEnabled = false
            }
            !hidden && gnomeEnabled
        }.getOrDefault(false)
    }

    fun setStartupEnabled(
        enabled: Boolean,
        autostartFile: Path = defaultAutostartFile(),
        execOverride: String? = null,
    ): Boolean {
        return runCatching {
            if (enabled) {
                val execLine = execOverride ?: resolveStartupExecLine() ?: return false
                val iconValue = ensureUserIconInstalled() ?: "winwell"
                autostartFile.parent?.let { Files.createDirectories(it) }
                val content = buildDesktopEntryContent(execLine = execLine, icon = iconValue)
                Files.writeString(autostartFile, content, Charsets.UTF_8)
                true
            } else {
                Files.deleteIfExists(autostartFile)
                true
            }
        }.onFailure { e ->
            AppLogger.error("Failed to update Linux autostart file $autostartFile", e)
        }.getOrDefault(false)
    }

    internal fun buildDesktopEntryContent(execLine: String, icon: String = "winwell"): String {
        return buildString {
            appendLine("[Desktop Entry]")
            appendLine("Type=Application")
            appendLine("Version=1.0")
            appendLine("Name=WinWell")
            appendLine("Comment=Random wallpaper switcher with blurred background fill")
            appendLine("Exec=$execLine")
            appendLine("Icon=$icon")
            appendLine("Terminal=false")
            appendLine("Categories=Utility;")
            appendLine("X-GNOME-Autostart-enabled=true")
        }
    }

    internal fun escapeDesktopExecArg(arg: String): String {
        if (arg.isEmpty()) return "\"\""
        val needsQuotes = arg.any { it.isWhitespace() || it in "\"'`\\$><~|&;*?#()" }
        if (!needsQuotes) return arg
        val escaped = buildString {
            for (ch in arg) {
                when (ch) {
                    '"', '`', '$', '\\' -> {
                        append('\\')
                        append(ch)
                    }
                    else -> append(ch)
                }
            }
        }
        return "\"$escaped\""
    }

    private fun resolveStartupExecLine(): String? {
        val appImage = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() && Files.exists(Paths.get(it)) }
        if (appImage != null) {
            return escapeDesktopExecArg(appImage)
        }

        val exePath = ProcessHandle.current().info().command().orElse(null) ?: return null
        val fileName = runCatching { Paths.get(exePath).fileName?.toString().orEmpty().lowercase() }.getOrDefault("")
        if (fileName == "winwell") {
            return escapeDesktopExecArg(exePath)
        }

        val classpath = System.getProperty("java.class.path")
        if (!classpath.isNullOrBlank()) {
            return listOf(exePath, "-cp", classpath, "com.winwell.MainKt")
                .joinToString(" ") { escapeDesktopExecArg(it) }
        }

        return escapeDesktopExecArg(exePath)
    }

    private fun ensureUserIconInstalled(): String? {
        return runCatching {
            val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
                ?.let { Paths.get(it) }
                ?: Paths.get(System.getProperty("user.home"), ".local", "share")
            val iconPath = dataHome.resolve("icons").resolve("hicolor").resolve("256x256").resolve("apps").resolve("winwell.png")
            if (!Files.exists(iconPath)) {
                Files.createDirectories(iconPath.parent)
                val img = WinWellIconPainter.renderAwtImage(256)
                ImageIO.write(img, "png", iconPath.toFile())
            }
            "winwell"
        }.getOrNull()
    }

    fun pickFolderDialog(title: String = "选择壁纸文件夹", initialDir: Path? = null): Path? {
        val startDir = initialDir?.takeIf { Files.isDirectory(it) }
            ?: runCatching { Paths.get(System.getProperty("user.home")) }.getOrNull()
        val de = LinuxDesktopEnvironment.detect()

        val pickers: List<() -> PickerOutcome> = if (de == LinuxDesktopEnvironment.KDE_PLASMA) {
            listOf(
                { pickWithKdialog(title, startDir) },
                { pickWithZenity(title, startDir) },
            )
        } else {
            listOf(
                { pickWithZenity(title, startDir) },
                { pickWithKdialog(title, startDir) },
            )
        }

        for (picker in pickers) {
            when (val outcome = picker()) {
                is PickerOutcome.Selected -> return outcome.path
                PickerOutcome.Cancelled -> return null
                PickerOutcome.Unavailable -> continue
            }
        }

        return pickFolderSwingFallback(title, startDir)
    }

    private sealed interface PickerOutcome {
        data class Selected(val path: Path) : PickerOutcome
        data object Cancelled : PickerOutcome
        data object Unavailable : PickerOutcome
    }

    private fun pickWithKdialog(title: String, initialDir: Path?): PickerOutcome {
        if (!LinuxProcessRunner.isCommandAvailable("kdialog")) return PickerOutcome.Unavailable
        val cmd = buildList {
            add("kdialog")
            add("--getexistingdirectory")
            add(initialDir?.toAbsolutePath()?.toString() ?: ".")
            add("--title")
            add(title)
        }
        val res = LinuxProcessRunner.run(cmd, timeoutSeconds = 300)
        return when (res.exitCode) {
            0 -> {
                val chosen = res.stdout.trim()
                if (chosen.isNotEmpty()) PickerOutcome.Selected(Paths.get(chosen)) else PickerOutcome.Cancelled
            }
            1 -> PickerOutcome.Cancelled
            else -> PickerOutcome.Unavailable
        }
    }

    private fun pickWithZenity(title: String, initialDir: Path?): PickerOutcome {
        if (!LinuxProcessRunner.isCommandAvailable("zenity")) return PickerOutcome.Unavailable
        val cmd = buildList {
            add("zenity")
            add("--file-selection")
            add("--directory")
            add("--title=$title")
            if (initialDir != null) {
                val dirStr = initialDir.toAbsolutePath().toString()
                add("--filename=${if (dirStr.endsWith("/")) dirStr else "$dirStr/"}")
            }
        }
        val res = LinuxProcessRunner.run(cmd, timeoutSeconds = 300)
        return when (res.exitCode) {
            0 -> {
                val chosen = res.stdout.trim()
                if (chosen.isNotEmpty()) PickerOutcome.Selected(Paths.get(chosen)) else PickerOutcome.Cancelled
            }
            1, 5 -> PickerOutcome.Cancelled
            else -> PickerOutcome.Unavailable
        }
    }

    private fun pickFolderSwingFallback(title: String, initialDir: Path?): Path? {
        val resultRef = AtomicReference<Path?>(null)
        val task = Runnable {
            runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
            val chooser = JFileChooser(initialDir?.toFile()).apply {
                dialogTitle = title
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                isAcceptAllFileFilterUsed = false
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                resultRef.set(chooser.selectedFile?.toPath())
            }
        }
        if (SwingUtilities.isEventDispatchThread()) {
            task.run()
        } else {
            runCatching { SwingUtilities.invokeAndWait(task) }
        }
        return resultRef.get()
    }
}

package com.winwell.linux

import com.winwell.core.AppLogger
import com.winwell.win32.DesktopWallpaperService
import com.winwell.win32.MonitorInfo
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

class LinuxDesktopWallpaperService(
    private val cacheDir: Path,
    private val desktopEnvironment: LinuxDesktopEnvironment = LinuxDesktopEnvironment.detect(),
    private val isWayland: Boolean = LinuxDesktopEnvironment.isWayland(),
) : DesktopWallpaperService {

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WinWell-Linux-Wallpaper").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val spannedSlotToggle = AtomicBoolean(false)

    @Volatile
    private var swaybgProcess: Process? = null

    init {
        AppLogger.info("LinuxDesktopWallpaperService initialized: de=$desktopEnvironment, wayland=$isWayland")
    }

    override suspend fun getMonitors(): List<MonitorInfo> = withContext(dispatcher) {
        LinuxMonitorDetector.detectMonitors(desktopEnvironment, isWayland)
    }

    override suspend fun setPositionFill(): Boolean = true

    override suspend fun setWallpaper(monitorId: String?, imagePath: Path): Boolean = withContext(dispatcher) {
        val monitors = LinuxMonitorDetector.detectMonitors(desktopEnvironment, isWayland)
        val matched = monitors.firstOrNull { it.devicePath == monitorId }
            ?: monitors.firstOrNull()
            ?: MonitorInfo(monitorId ?: "primary", 0, 0, 0, 1920, 1080)
        applyAssignments(listOf(matched to imagePath))
    }

    override suspend fun setWallpapers(assignments: List<Pair<MonitorInfo, Path>>): Boolean = withContext(dispatcher) {
        if (assignments.isEmpty()) return@withContext false
        applyAssignments(assignments)
    }

    private fun applyAssignments(assignments: List<Pair<MonitorInfo, Path>>): Boolean {
        val primarySuccess = when (desktopEnvironment) {
            LinuxDesktopEnvironment.KDE_PLASMA -> applyKdePlasma(assignments)
            LinuxDesktopEnvironment.GNOME -> applyGnomeFamily(
                assignments = assignments,
                schema = "org.gnome.desktop.background",
                uriKey = "picture-uri",
                darkUriKey = "picture-uri-dark",
                optionsKey = "picture-options",
                useUri = true,
            )
            LinuxDesktopEnvironment.CINNAMON -> applyGnomeFamily(
                assignments = assignments,
                schema = "org.cinnamon.desktop.background",
                uriKey = "picture-uri",
                darkUriKey = null,
                optionsKey = "picture-options",
                useUri = true,
            )
            LinuxDesktopEnvironment.MATE -> applyGnomeFamily(
                assignments = assignments,
                schema = "org.mate.background",
                uriKey = "picture-filename",
                darkUriKey = null,
                optionsKey = "picture-options",
                useUri = false,
            )
            LinuxDesktopEnvironment.XFCE -> applyXfce(assignments)
            LinuxDesktopEnvironment.LXQT -> applyLxqt(assignments)
            LinuxDesktopEnvironment.LXDE -> applyLxde(assignments)
            LinuxDesktopEnvironment.HYPRLAND,
            LinuxDesktopEnvironment.SWAY,
            LinuxDesktopEnvironment.WLROOTS,
            -> applyWayland(assignments)
            LinuxDesktopEnvironment.X11_GENERIC,
            LinuxDesktopEnvironment.UNKNOWN,
            -> applyX11Fallback(assignments)
        }

        if (primarySuccess) return true

        // Secondary fallback if the primary DE tool isn't installed or failed
        AppLogger.warn("Primary Linux wallpaper backend ($desktopEnvironment) failed, attempting fallback")
        return if (isWayland) {
            applyWayland(assignments)
        } else {
            applyX11Fallback(assignments)
        }
    }

    private fun applyKdePlasma(assignments: List<Pair<MonitorInfo, Path>>): Boolean {
        val script = buildKdePlasmaScript(assignments)
        val qdbusCommands = listOf("qdbus6", "qdbus", "qdbus-qt5")
        for (qdbus in qdbusCommands) {
            if (!LinuxProcessRunner.isCommandAvailable(qdbus)) continue
            val res = LinuxProcessRunner.run(
                listOf(
                    qdbus,
                    "org.kde.plasmashell",
                    "/PlasmaShell",
                    "org.kde.PlasmaShell.evaluateScript",
                    script,
                ),
            )
            if (res.isSuccess) return true
            AppLogger.warn("$qdbus evaluateScript failed (code=${res.exitCode}): ${res.stderr.trim()}")
        }

        if (LinuxProcessRunner.isCommandAvailable("dbus-send")) {
            val res = LinuxProcessRunner.run(
                listOf(
                    "dbus-send",
                    "--session",
                    "--dest=org.kde.plasmashell",
                    "--type=method_call",
                    "--print-reply",
                    "/PlasmaShell",
                    "org.kde.PlasmaShell.evaluateScript",
                    "string:$script",
                ),
            )
            if (res.isSuccess) return true
            AppLogger.warn("dbus-send PlasmaShell evaluateScript failed (code=${res.exitCode}): ${res.stderr.trim()}")
        }

        if (LinuxProcessRunner.isCommandAvailable("plasma-apply-wallpaperimage")) {
            val firstPath = assignments.first().second.toAbsolutePath().toString()
            val res = LinuxProcessRunner.run(listOf("plasma-apply-wallpaperimage", firstPath))
            if (res.isSuccess) return true
            AppLogger.warn("plasma-apply-wallpaperimage failed (code=${res.exitCode}): ${res.stderr.trim()}")
        }

        return false
    }

    private fun applyGnomeFamily(
        assignments: List<Pair<MonitorInfo, Path>>,
        schema: String,
        uriKey: String,
        darkUriKey: String?,
        optionsKey: String,
        useUri: Boolean,
    ): Boolean {
        if (!LinuxProcessRunner.isCommandAvailable("gsettings")) return false

        val (targetPath, optionValue) = if (assignments.size > 1) {
            val spanned = runCatching { compositeSpannedWallpaper(assignments) }
                .onFailure { AppLogger.warn("Failed to composite spanned multi-monitor wallpaper", it) }
                .getOrNull()
            if (spanned != null) {
                spanned to "spanned"
            } else {
                assignments.first().second to "zoom"
            }
        } else {
            assignments.first().second to "zoom"
        }

        val value = if (useUri) {
            targetPath.toAbsolutePath().toUri().toASCIIString()
        } else {
            targetPath.toAbsolutePath().toString()
        }

        LinuxProcessRunner.run(listOf("gsettings", "set", schema, optionsKey, optionValue))
        val resPrimary = LinuxProcessRunner.run(listOf("gsettings", "set", schema, uriKey, value))
        if (darkUriKey != null) {
            // Best-effort for GNOME 42+ dark mode (older GNOME versions may not have this key)
            LinuxProcessRunner.run(listOf("gsettings", "set", schema, darkUriKey, value))
        }
        return resPrimary.isSuccess
    }

    private fun applyXfce(assignments: List<Pair<MonitorInfo, Path>>): Boolean {
        if (!LinuxProcessRunner.isCommandAvailable("xfconf-query")) return false
        val listRes = LinuxProcessRunner.run(listOf("xfconf-query", "-c", "xfce4-desktop", "-l"))
        if (!listRes.isSuccess) return false

        val imageProps = listRes.stdout.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("/backdrop/") && it.endsWith("/last-image") }
            .toList()

        if (imageProps.isEmpty()) return false

        var anyApplied = false
        for (prop in imageProps) {
            val matched = assignments.firstOrNull { (mon, _) ->
                prop.contains("/monitor${mon.devicePath}/", ignoreCase = true) ||
                    prop.contains("/monitor${mon.index}/", ignoreCase = true)
            } ?: assignments.first()

            val absPath = matched.second.toAbsolutePath().toString()
            val setRes = LinuxProcessRunner.run(
                listOf("xfconf-query", "-c", "xfce4-desktop", "-p", prop, "-s", absPath),
            )
            if (setRes.isSuccess) {
                anyApplied = true
                val styleProp = prop.removeSuffix("last-image") + "image-style"
                LinuxProcessRunner.run(
                    listOf("xfconf-query", "-c", "xfce4-desktop", "-p", styleProp, "-n", "-t", "int", "-s", "5"),
                )
            }
        }
        return anyApplied
    }

    private fun applyLxqt(assignments: List<Pair<MonitorInfo, Path>>): Boolean {
        if (!LinuxProcessRunner.isCommandAvailable("pcmanfm-qt")) return false
        val absPath = assignments.first().second.toAbsolutePath().toString()
        return LinuxProcessRunner.run(
            listOf("pcmanfm-qt", "--set-wallpaper=$absPath", "--wallpaper-mode=zoom"),
        ).isSuccess
    }

    private fun applyLxde(assignments: List<Pair<MonitorInfo, Path>>): Boolean {
        if (!LinuxProcessRunner.isCommandAvailable("pcmanfm")) return false
        val absPath = assignments.first().second.toAbsolutePath().toString()
        return LinuxProcessRunner.run(
            listOf("pcmanfm", "--set-wallpaper=$absPath", "--wallpaper-mode=crop"),
        ).isSuccess
    }

    private fun applyWayland(assignments: List<Pair<MonitorInfo, Path>>): Boolean {
        // 1. swww (works across Hyprland, Sway, River, Niri, etc. with smooth fade transition)
        if (LinuxProcessRunner.isCommandAvailable("swww")) {
            val query = LinuxProcessRunner.run(listOf("swww", "query"), timeoutSeconds = 2)
            if (query.isSuccess) {
                var allOk = true
                for ((mon, path) in assignments) {
                    val res = LinuxProcessRunner.run(
                        listOf(
                            "swww",
                            "img",
                            "-o",
                            mon.devicePath,
                            "--transition-type",
                            "fade",
                            "--transition-duration",
                            "0.5",
                            path.toAbsolutePath().toString(),
                        ),
                    )
                    if (!res.isSuccess) allOk = false
                }
                if (allOk) return true
            }
        }

        // 2. Hyprland hyprpaper
        if (desktopEnvironment == LinuxDesktopEnvironment.HYPRLAND && LinuxProcessRunner.isCommandAvailable("hyprctl")) {
            var allOk = true
            for ((mon, path) in assignments) {
                val abs = path.toAbsolutePath().toString()
                LinuxProcessRunner.run(listOf("hyprctl", "hyprpaper", "preload", abs))
                val setRes = LinuxProcessRunner.run(
                    listOf("hyprctl", "hyprpaper", "wallpaper", "${mon.devicePath},$abs"),
                )
                if (!setRes.isSuccess) allOk = false
            }
            if (allOk) {
                LinuxProcessRunner.run(listOf("hyprctl", "hyprpaper", "unload", "unused"))
                return true
            }
        }

        // 3. Sway native output bg
        if (desktopEnvironment == LinuxDesktopEnvironment.SWAY && LinuxProcessRunner.isCommandAvailable("swaymsg")) {
            var allOk = true
            for ((mon, path) in assignments) {
                val abs = path.toAbsolutePath().toString()
                val res = LinuxProcessRunner.run(
                    listOf("swaymsg", "output", mon.devicePath, "bg", abs, "fill"),
                )
                if (!res.isSuccess) allOk = false
            }
            if (allOk) return true
        }

        // 4. swaybg daemon swap (generic wlroots fallback)
        if (LinuxProcessRunner.isCommandAvailable("swaybg")) {
            val cmd = mutableListOf("swaybg")
            for ((mon, path) in assignments) {
                cmd += listOf("-o", mon.devicePath, "-i", path.toAbsolutePath().toString(), "-m", "fill")
            }
            return runCatching {
                val nextProc = ProcessBuilder(cmd)
                    .redirectInput(ProcessBuilder.Redirect.DISCARD)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                Thread.sleep(150)
                if (!nextProc.isAlive) return false
                val prev = swaybgProcess
                swaybgProcess = nextProc
                runCatching { prev?.destroy() }
                true
            }.getOrDefault(false)
        }

        return false
    }

    private fun applyX11Fallback(assignments: List<Pair<MonitorInfo, Path>>): Boolean {
        if (LinuxProcessRunner.isCommandAvailable("feh")) {
            val cmd = mutableListOf("feh", "--no-fehbg", "--bg-fill")
            for ((_, path) in assignments) {
                cmd += path.toAbsolutePath().toString()
            }
            if (LinuxProcessRunner.run(cmd).isSuccess) return true
        }

        if (LinuxProcessRunner.isCommandAvailable("xwallpaper")) {
            var allOk = true
            for ((mon, path) in assignments) {
                val res = LinuxProcessRunner.run(
                    listOf("xwallpaper", "--output", mon.devicePath, "--zoom", path.toAbsolutePath().toString()),
                )
                if (!res.isSuccess) allOk = false
            }
            if (allOk) return true
        }

        if (LinuxProcessRunner.isCommandAvailable("nitrogen")) {
            var allOk = true
            for ((mon, path) in assignments) {
                val res = LinuxProcessRunner.run(
                    listOf("nitrogen", "--set-zoom-fill", "--head=${mon.index}", path.toAbsolutePath().toString()),
                )
                if (!res.isSuccess) allOk = false
            }
            if (allOk) return true
        }

        if (LinuxProcessRunner.isCommandAvailable("hsetroot")) {
            val abs = assignments.first().second.toAbsolutePath().toString()
            if (LinuxProcessRunner.run(listOf("hsetroot", "-cover", abs)).isSuccess) return true
        }

        return false
    }

    /**
     * Composites per-monitor rendered wallpapers into a single virtual desktop PNG for DEs
     * (GNOME, Cinnamon, MATE) that support multi-monitor independent images via "spanned" mode.
     */
    internal fun compositeSpannedWallpaper(assignments: List<Pair<MonitorInfo, Path>>): Path {
        val minLeft = assignments.minOf { it.first.left }
        val minTop = assignments.minOf { it.first.top }
        val maxRight = assignments.maxOf { it.first.left + it.first.width }
        val maxBottom = assignments.maxOf { it.first.top + it.first.height }
        val totalW = max(1, maxRight - minLeft)
        val totalH = max(1, maxBottom - minTop)

        val pngBytes = Surface.makeRasterN32Premul(totalW, totalH).use { surf ->
            val canvas = surf.canvas
            canvas.clear(Color.BLACK)
            for ((mon, path) in assignments) {
                val bytes = Files.readAllBytes(path)
                Image.makeFromEncoded(bytes).use { img ->
                    val dst = Rect.makeXYWH(
                        (mon.left - minLeft).toFloat(),
                        (mon.top - minTop).toFloat(),
                        mon.width.toFloat(),
                        mon.height.toFloat(),
                    )
                    canvas.drawImageRect(
                        img,
                        Rect.makeWH(img.width.toFloat(), img.height.toFloat()),
                        dst,
                        SamplingMode.LINEAR,
                        null,
                        true,
                    )
                }
            }
            surf.makeImageSnapshot().use { snapshot ->
                snapshot.encodeToData(EncodedImageFormat.PNG)?.bytes
                    ?: error("Failed to encode spanned wallpaper PNG")
            }
        }

        val suffix = if (spannedSlotToggle.getAndSet(!spannedSlotToggle.get())) "b" else "a"
        Files.createDirectories(cacheDir)
        val outputPath = cacheDir.resolve("wp_spanned_$suffix.png")
        val tmpPath = outputPath.resolveSibling("${outputPath.fileName}.tmp")
        Files.write(tmpPath, pngBytes)
        try {
            Files.move(tmpPath, outputPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmpPath, outputPath, StandardCopyOption.REPLACE_EXISTING)
        }
        return outputPath
    }

    override fun close() {
        runCatching { swaybgProcess?.destroy() }
        swaybgProcess = null
        executor.shutdownNow()
    }

    companion object {
        internal fun buildKdePlasmaScript(assignments: List<Pair<MonitorInfo, Path>>): String {
            val entriesJs = assignments.joinToString(",") { (mon, path) ->
                val uri = escapeJsString(path.toAbsolutePath().toUri().toASCIIString())
                "{index:${mon.index},left:${mon.left},top:${mon.top},uri:\"$uri\"}"
            }
            return """
                var items = [$entriesJs];
                var allDesktops = desktops();
                for (var i = 0; i < allDesktops.length; i++) {
                    var d = allDesktops[i];
                    var chosen = null;
                    if (typeof screenGeometry === "function") {
                        var g = screenGeometry(d.screen);
                        if (g) {
                            for (var j = 0; j < items.length; j++) {
                                if (items[j].left === g.x && items[j].top === g.y) {
                                    chosen = items[j];
                                    break;
                                }
                            }
                        }
                    }
                    if (!chosen) {
                        for (var k = 0; k < items.length; k++) {
                            if (items[k].index === d.screen) {
                                chosen = items[k];
                                break;
                            }
                        }
                    }
                    if (!chosen && items.length > 0) {
                        chosen = items[i % items.length];
                    }
                    if (chosen) {
                        d.wallpaperPlugin = "org.kde.image";
                        d.currentConfigGroup = ["Wallpaper", "org.kde.image", "General"];
                        d.writeConfig("Image", chosen.uri);
                        d.writeConfig("FillMode", 2);
                    }
                }
            """.trimIndent()
        }

        private fun escapeJsString(value: String): String {
            return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
        }
    }
}

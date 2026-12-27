package com.winwell.linux

import com.winwell.core.AppLogger
import com.winwell.win32.MonitorInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.awt.GraphicsEnvironment
import kotlin.math.roundToInt

object LinuxMonitorDetector {
    private val ansiEscapeRegex = Regex("""\u001B\[[0-9;]*[A-Za-z]""")
    private val xrandrConnectedRegex = Regex("""^(\S+)\s+connected\s+(primary\s+)?(\d+)x(\d+)\+(-?\d+)\+(-?\d+)""")
    private val kscreenOutputHeaderRegex = Regex("""^Output:\s+\d+\s+(\S+)""")
    private val kscreenGeometryRegex = Regex("""Geometry:\s*(-?\d+),(-?\d+)\s+(\d+)x(\d+)""")
    private val kscreenScaleRegex = Regex("""Scale:\s*([0-9]+(?:\.[0-9]+)?)""")
    private val kscreenPriorityRegex = Regex("""priority\s+(\d+)""")
    private val kscreenRotationRegex = Regex("""Rotation:\s*(\d+)""")
    private val kscreenActiveModeRegex = Regex("""\d+:(\d+)x(\d+)@[^\s]*\*""")

    fun detectMonitors(
        de: LinuxDesktopEnvironment = LinuxDesktopEnvironment.detect(),
        isWayland: Boolean = LinuxDesktopEnvironment.isWayland(),
    ): List<MonitorInfo> {
        // 1. Compositor-native Wayland monitor queries
        if (de == LinuxDesktopEnvironment.HYPRLAND && LinuxProcessRunner.isCommandAvailable("hyprctl")) {
            val res = LinuxProcessRunner.run(listOf("hyprctl", "monitors", "-j"))
            if (res.isSuccess) {
                val parsed = parseHyprctlMonitorsJson(res.stdout)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        if (de == LinuxDesktopEnvironment.SWAY && LinuxProcessRunner.isCommandAvailable("swaymsg")) {
            val res = LinuxProcessRunner.run(listOf("swaymsg", "-t", "get_outputs"))
            if (res.isSuccess) {
                val parsed = parseSwayOutputsJson(res.stdout)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        if (isWayland && de == LinuxDesktopEnvironment.KDE_PLASMA && LinuxProcessRunner.isCommandAvailable("kscreen-doctor")) {
            val res = LinuxProcessRunner.run(listOf("kscreen-doctor", "-o"))
            if (res.isSuccess) {
                val parsed = parseKscreenDoctorOutput(res.stdout)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        // 2. XRandR (accurate physical resolution on X11 and often available via XWayland)
        if (LinuxProcessRunner.isCommandAvailable("xrandr")) {
            val res = LinuxProcessRunner.run(listOf("xrandr", "--query"))
            if (res.isSuccess) {
                val parsed = parseXrandrOutput(res.stdout)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        // 3. kscreen-doctor fallback (if xrandr was unavailable)
        if (LinuxProcessRunner.isCommandAvailable("kscreen-doctor")) {
            val res = LinuxProcessRunner.run(listOf("kscreen-doctor", "-o"))
            if (res.isSuccess) {
                val parsed = parseKscreenDoctorOutput(res.stdout)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        // 4. Java AWT fallback
        return fallbackMonitorsFromAwt()
    }

    internal fun parseXrandrOutput(output: String): List<MonitorInfo> {
        data class RawXrandrMonitor(
            val name: String,
            val isPrimary: Boolean,
            val left: Int,
            val top: Int,
            val width: Int,
            val height: Int,
        )

        val raw = mutableListOf<RawXrandrMonitor>()
        for (line in output.lineSequence()) {
            val match = xrandrConnectedRegex.find(line.trim()) ?: continue
            val name = match.groupValues[1]
            val isPrimary = match.groupValues[2].isNotBlank()
            val width = match.groupValues[3].toIntOrNull() ?: continue
            val height = match.groupValues[4].toIntOrNull() ?: continue
            val left = match.groupValues[5].toIntOrNull() ?: 0
            val top = match.groupValues[6].toIntOrNull() ?: 0
            if (width > 0 && height > 0) {
                raw += RawXrandrMonitor(name, isPrimary, left, top, width, height)
            }
        }

        // Keep primary monitor first for consistent UX and screen-0 alignment
        val ordered = raw.sortedByDescending { it.isPrimary }
        return ordered.mapIndexed { idx, item ->
            MonitorInfo(
                devicePath = item.name,
                index = idx,
                left = item.left,
                top = item.top,
                width = item.width,
                height = item.height,
            )
        }
    }

    internal fun parseKscreenDoctorOutput(output: String): List<MonitorInfo> {
        val clean = ansiEscapeRegex.replace(output, "")

        data class RawKscreenOutput(
            val name: String,
            val enabled: Boolean,
            val connected: Boolean,
            val priority: Int,
            val left: Int,
            val top: Int,
            val width: Int,
            val height: Int,
        )

        val blocks = mutableListOf<Pair<String, MutableList<String>>>()
        for (line in clean.lineSequence()) {
            val header = kscreenOutputHeaderRegex.find(line.trim())
            if (header != null) {
                blocks += header.groupValues[1] to mutableListOf()
            } else if (blocks.isNotEmpty()) {
                blocks.last().second += line.trim()
            }
        }

        val parsed = mutableListOf<RawKscreenOutput>()
        for ((name, lines) in blocks) {
            val enabled = lines.any { it.equals("enabled", ignoreCase = true) }
            val connected = lines.any { it.equals("connected", ignoreCase = true) }
            if (!enabled || !connected) continue

            val joined = lines.joinToString("\n")
            val geomMatch = kscreenGeometryRegex.find(joined) ?: continue
            val left = geomMatch.groupValues[1].toIntOrNull() ?: 0
            val top = geomMatch.groupValues[2].toIntOrNull() ?: 0
            val geomW = geomMatch.groupValues[3].toIntOrNull() ?: continue
            val geomH = geomMatch.groupValues[4].toIntOrNull() ?: continue
            if (geomW <= 0 || geomH <= 0) continue

            val scale = kscreenScaleRegex.find(joined)?.groupValues?.get(1)?.toDoubleOrNull() ?: 1.0
            val priority = kscreenPriorityRegex.find(joined)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
            val rotation = kscreenRotationRegex.find(joined)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val activeMode = kscreenActiveModeRegex.find(joined)

            val (physW, physH) = if (activeMode != null) {
                val modeW = activeMode.groupValues[1].toIntOrNull() ?: geomW
                val modeH = activeMode.groupValues[2].toIntOrNull() ?: geomH
                // Rotation 2 (left/90) or 8 (right/270) swaps width and height
                val rotated = rotation == 2 || rotation == 8
                if (rotated) modeH to modeW else modeW to modeH
            } else {
                (geomW * scale).roundToInt().coerceAtLeast(geomW) to
                    (geomH * scale).roundToInt().coerceAtLeast(geomH)
            }

            parsed += RawKscreenOutput(
                name = name,
                enabled = enabled,
                connected = connected,
                priority = if (priority > 0) priority else Int.MAX_VALUE,
                left = left,
                top = top,
                width = physW,
                height = physH,
            )
        }

        return parsed
            .sortedBy { it.priority }
            .mapIndexed { idx, item ->
                MonitorInfo(
                    devicePath = item.name,
                    index = idx,
                    left = item.left,
                    top = item.top,
                    width = item.width,
                    height = item.height,
                )
            }
    }

    internal fun parseHyprctlMonitorsJson(jsonText: String): List<MonitorInfo> {
        return runCatching {
            val array = Json.parseToJsonElement(jsonText).jsonArray
            val list = mutableListOf<MonitorInfo>()
            for (el in array) {
                val obj = el as? JsonObject ?: continue
                if (obj["disabled"]?.jsonPrimitive?.booleanOrNull == true) continue
                val name = obj["name"]?.jsonPrimitive?.content ?: continue
                val rawW = obj["width"]?.jsonPrimitive?.intOrNull ?: continue
                val rawH = obj["height"]?.jsonPrimitive?.intOrNull ?: continue
                val x = obj["x"]?.jsonPrimitive?.intOrNull ?: 0
                val y = obj["y"]?.jsonPrimitive?.intOrNull ?: 0
                val transform = obj["transform"]?.jsonPrimitive?.intOrNull ?: 0
                val swapped = transform % 2 == 1
                val width = if (swapped) rawH else rawW
                val height = if (swapped) rawW else rawH
                if (width > 0 && height > 0) {
                    list += MonitorInfo(
                        devicePath = name,
                        index = list.size,
                        left = x,
                        top = y,
                        width = width,
                        height = height,
                    )
                }
            }
            list
        }.onFailure {
            AppLogger.warn("Failed to parse hyprctl monitors JSON", it)
        }.getOrDefault(emptyList())
    }

    internal fun parseSwayOutputsJson(jsonText: String): List<MonitorInfo> {
        return runCatching {
            val array = Json.parseToJsonElement(jsonText).jsonArray
            val list = mutableListOf<MonitorInfo>()
            for (el in array) {
                val obj = el as? JsonObject ?: continue
                if (obj["active"]?.jsonPrimitive?.booleanOrNull != true) continue
                val name = obj["name"]?.jsonPrimitive?.content ?: continue
                val rect = obj["rect"]?.jsonObject
                val mode = obj["current_mode"]?.jsonObject
                val transform = obj["transform"]?.jsonPrimitive?.content.orEmpty()
                val swapped = "90" in transform || "270" in transform

                val rawW = mode?.get("width")?.jsonPrimitive?.intOrNull
                    ?: rect?.get("width")?.jsonPrimitive?.intOrNull ?: continue
                val rawH = mode?.get("height")?.jsonPrimitive?.intOrNull
                    ?: rect?.get("height")?.jsonPrimitive?.intOrNull ?: continue
                val width = if (swapped && mode != null) rawH else rawW
                val height = if (swapped && mode != null) rawW else rawH
                val x = rect?.get("x")?.jsonPrimitive?.intOrNull ?: 0
                val y = rect?.get("y")?.jsonPrimitive?.intOrNull ?: 0

                if (width > 0 && height > 0) {
                    list += MonitorInfo(
                        devicePath = name,
                        index = list.size,
                        left = x,
                        top = y,
                        width = width,
                        height = height,
                    )
                }
            }
            list
        }.onFailure {
            AppLogger.warn("Failed to parse swaymsg outputs JSON", it)
        }.getOrDefault(emptyList())
    }

    private fun fallbackMonitorsFromAwt(): List<MonitorInfo> {
        return try {
            val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            devices.mapIndexed { idx, device ->
                val dm = device.displayMode
                val cfg = device.defaultConfiguration
                val bounds = cfg.bounds
                val scaleX = cfg.defaultTransform.scaleX.takeIf { it > 0.0 } ?: 1.0
                val scaleY = cfg.defaultTransform.scaleY.takeIf { it > 0.0 } ?: 1.0
                val width = dm.width.takeIf { it > 0 } ?: (bounds.width * scaleX).roundToInt()
                val height = dm.height.takeIf { it > 0 } ?: (bounds.height * scaleY).roundToInt()
                MonitorInfo(
                    devicePath = device.iDstring?.takeIf { it.isNotBlank() } ?: "screen-$idx",
                    index = idx,
                    left = bounds.x,
                    top = bounds.y,
                    width = width.coerceAtLeast(800),
                    height = height.coerceAtLeast(600),
                )
            }
        } catch (_: Exception) {
            listOf(MonitorInfo("primary", 0, 0, 0, 1920, 1080))
        }
    }
}

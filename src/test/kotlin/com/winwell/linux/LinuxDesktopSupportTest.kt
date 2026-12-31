package com.winwell.linux

import com.winwell.platform.OperatingSystem
import com.winwell.win32.MonitorInfo
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinuxDesktopSupportTest {

    @Test
    fun `detects common Linux desktop environments from env vars`() {
        assertEquals(
            LinuxDesktopEnvironment.KDE_PLASMA,
            LinuxDesktopEnvironment.detect(mapOf("XDG_CURRENT_DESKTOP" to "KDE")),
        )
        assertEquals(
            LinuxDesktopEnvironment.GNOME,
            LinuxDesktopEnvironment.detect(mapOf("XDG_CURRENT_DESKTOP" to "ubuntu:GNOME")),
        )
        assertEquals(
            LinuxDesktopEnvironment.CINNAMON,
            LinuxDesktopEnvironment.detect(mapOf("XDG_CURRENT_DESKTOP" to "X-Cinnamon")),
        )
        assertEquals(
            LinuxDesktopEnvironment.XFCE,
            LinuxDesktopEnvironment.detect(mapOf("XDG_CURRENT_DESKTOP" to "XFCE")),
        )
        assertEquals(
            LinuxDesktopEnvironment.MATE,
            LinuxDesktopEnvironment.detect(mapOf("XDG_CURRENT_DESKTOP" to "MATE")),
        )
        assertEquals(
            LinuxDesktopEnvironment.HYPRLAND,
            LinuxDesktopEnvironment.detect(mapOf("HYPRLAND_INSTANCE_SIGNATURE" to "abc123")),
        )
        assertEquals(
            LinuxDesktopEnvironment.SWAY,
            LinuxDesktopEnvironment.detect(mapOf("SWAYSOCK" to "/run/user/1000/sway-ipc.sock")),
        )
        assertEquals(
            LinuxDesktopEnvironment.X11_GENERIC,
            LinuxDesktopEnvironment.detect(mapOf("DISPLAY" to ":0")),
        )
    }

    @Test
    fun `parses multi-monitor xrandr output with primary ordered first`() {
        val sample = """
            Screen 0: minimum 320 x 200, current 5760 x 2160, maximum 16384 x 16384
            HDMI-A-0 connected 1920x1080+3840+540 (normal left inverted right) 527mm x 296mm
               1920x1080     60.00*+
            DisplayPort-0 connected primary 3840x2160+0+0 (normal left inverted right) 597mm x 336mm
               3840x2160     60.00*+
            DisplayPort-1 disconnected (normal left inverted right)
        """.trimIndent()

        val monitors = LinuxMonitorDetector.parseXrandrOutput(sample)
        assertEquals(2, monitors.size)
        assertEquals("DisplayPort-0", monitors[0].devicePath)
        assertEquals(3840, monitors[0].width)
        assertEquals(2160, monitors[0].height)
        assertEquals(0, monitors[0].left)
        assertEquals("HDMI-A-0", monitors[1].devicePath)
        assertEquals(1920, monitors[1].width)
        assertEquals(1080, monitors[1].height)
        assertEquals(3840, monitors[1].left)
        assertEquals(540, monitors[1].top)
    }

    @Test
    fun `parses kscreen-doctor output with ANSI codes, scale, and rotation`() {
        val esc = "\u001B"
        val sample = """
            ${esc}[01;32mOutput: 82 DisplayPort-0${esc}[0;0m
            	enabled
            	connected
            	priority 1
            	Modes:  87:3840x2160@60*!  88:1920x1080@60
            	Geometry: 0,0 2560x1440
            	Scale: 1.5
            	Rotation: 1
            Output: 83 HDMI-A-0
            	enabled
            	connected
            	priority 2
            	Modes:  90:1920x1080@60*!
            	Geometry: 2560,0 1080x1920
            	Scale: 1
            	Rotation: 2
            Output: 84 DisplayPort-1
            	disabled
            	disconnected
            	priority 0
            	Geometry: 0,0 0x0
        """.trimIndent()

        val monitors = LinuxMonitorDetector.parseKscreenDoctorOutput(sample)
        assertEquals(2, monitors.size)
        assertEquals("DisplayPort-0", monitors[0].devicePath)
        assertEquals(3840, monitors[0].width)
        assertEquals(2160, monitors[0].height)
        assertEquals("HDMI-A-0", monitors[1].devicePath)
        assertEquals(1080, monitors[1].width)
        assertEquals(1920, monitors[1].height)
    }

    @Test
    fun `parses hyprctl and swaymsg JSON monitor lists`() {
        val hyprJson = """
            [
              {"id":0,"name":"DP-1","width":2560,"height":1440,"x":0,"y":0,"transform":0,"disabled":false},
              {"id":1,"name":"DP-2","width":1920,"height":1080,"x":2560,"y":0,"transform":1,"disabled":false},
              {"id":2,"name":"HDMI-1","width":1920,"height":1080,"x":0,"y":0,"transform":0,"disabled":true}
            ]
        """.trimIndent()
        val hyprMonitors = LinuxMonitorDetector.parseHyprctlMonitorsJson(hyprJson)
        assertEquals(2, hyprMonitors.size)
        assertEquals(2560, hyprMonitors[0].width)
        assertEquals(1080, hyprMonitors[1].width)
        assertEquals(1920, hyprMonitors[1].height)

        val swayJson = """
            [
              {"name":"eDP-1","active":true,"transform":"normal","rect":{"x":0,"y":0,"width":1920,"height":1080},"current_mode":{"width":2880,"height":1800}},
              {"name":"DP-1","active":false,"rect":{"x":0,"y":0,"width":0,"height":0}}
            ]
        """.trimIndent()
        val swayMonitors = LinuxMonitorDetector.parseSwayOutputsJson(swayJson)
        assertEquals(1, swayMonitors.size)
        assertEquals("eDP-1", swayMonitors[0].devicePath)
        assertEquals(2880, swayMonitors[0].width)
        assertEquals(1800, swayMonitors[0].height)
    }

    @Test
    fun `builds KDE Plasma script with escaped URIs and screen coordinates`() {
        val pathA = Paths.get("/tmp/my wall/a.png")
        val pathB = Paths.get("/tmp/my wall/b.png")
        val assignments = listOf(
            MonitorInfo("DisplayPort-0", 0, 0, 0, 3840, 2160) to pathA,
            MonitorInfo("HDMI-A-0", 1, 3840, 0, 1920, 1080) to pathB,
        )
        val script = LinuxDesktopWallpaperService.buildKdePlasmaScript(assignments)
        assertTrue(script.contains(pathA.toAbsolutePath().toUri().toASCIIString()))
        assertTrue(script.contains(pathB.toAbsolutePath().toUri().toASCIIString()))
        assertTrue(script.contains("my%20wall/a.png"))
        assertTrue(script.contains("my%20wall/b.png"))
        assertTrue(script.contains("org.kde.image"))
        assertTrue(script.contains("FillMode"))
    }

    @Test
    fun `composites multi-monitor spanned wallpaper accurately`() {
        val tempDir = Files.createTempDirectory("winwell-linux-spanned")
        try {
            val leftPng = tempDir.resolve("left.png")
            val rightPng = tempDir.resolve("right.png")
            writeSolidPng(leftPng, 200, 100, Color.makeRGB(220, 40, 40))
            writeSolidPng(rightPng, 100, 100, Color.makeRGB(40, 80, 230))

            LinuxDesktopWallpaperService(cacheDir = tempDir).use { service ->
                val spanned = service.compositeSpannedWallpaper(
                    listOf(
                        MonitorInfo("DP-1", 0, 0, 0, 200, 100) to leftPng,
                        MonitorInfo("HDMI-1", 1, 200, 0, 100, 100) to rightPng,
                    ),
                )
                assertTrue(Files.exists(spanned))
                Image.makeFromEncoded(Files.readAllBytes(spanned)).use { img ->
                    assertEquals(300, img.width)
                    assertEquals(100, img.height)

                    val bmp = Bitmap()
                    bmp.allocPixels(ImageInfo.makeN32Premul(img.width, img.height))
                    assertTrue(img.readPixels(bmp, 0, 0))
                    val leftPixel = bmp.getColor(50, 50)
                    val rightPixel = bmp.getColor(250, 50)
                    bmp.close()

                    assertTrue(Color.getR(leftPixel) > 200 && Color.getB(leftPixel) < 80)
                    assertTrue(Color.getB(rightPixel) > 200 && Color.getR(rightPixel) < 80)
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `manages XDG autostart desktop entry cleanly`() {
        val tempDir = Files.createTempDirectory("winwell-autostart-test")
        try {
            val desktopFile = tempDir.resolve("autostart").resolve("winwell.desktop")
            assertFalse(LinuxPlatform.isStartupEnabled(desktopFile))

            assertTrue(
                LinuxPlatform.setStartupEnabled(
                    enabled = true,
                    autostartFile = desktopFile,
                    execOverride = LinuxPlatform.escapeDesktopExecArg("/opt/WinWell App/bin/WinWell"),
                ),
            )
            assertTrue(Files.exists(desktopFile))
            assertTrue(LinuxPlatform.isStartupEnabled(desktopFile))
            val content = Files.readString(desktopFile)
            assertTrue(content.contains("Exec=\"/opt/WinWell App/bin/WinWell\""))

            assertTrue(LinuxPlatform.setStartupEnabled(enabled = false, autostartFile = desktopFile))
            assertFalse(Files.exists(desktopFile))
            assertFalse(LinuxPlatform.isStartupEnabled(desktopFile))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `enumerates active monitors on Linux desktop`() = runBlocking {
        if (!OperatingSystem.isLinux) return@runBlocking
        val tempDir = Files.createTempDirectory("winwell-linux-mon-test")
        try {
            LinuxDesktopWallpaperService(cacheDir = tempDir).use { service ->
                val monitors = service.getMonitors()
                println("[WinWell Linux Test] Detected monitors: $monitors")
                assertTrue(monitors.isNotEmpty(), "Expected at least one monitor on Linux")
                for (mon in monitors) {
                    assertTrue(mon.width >= 640 && mon.height >= 480, "Invalid resolution: $mon")
                    assertTrue(mon.devicePath.isNotBlank())
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    private fun writeSolidPng(path: java.nio.file.Path, width: Int, height: Int, rgb: Int) {
        val bytes = Surface.makeRasterN32Premul(width, height).use { surf ->
            Paint().use { p ->
                p.color = rgb
                surf.canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), p)
            }
            surf.makeImageSnapshot().use { it.encodeToData()!!.bytes }
        }
        Files.write(path, bytes)
    }
}

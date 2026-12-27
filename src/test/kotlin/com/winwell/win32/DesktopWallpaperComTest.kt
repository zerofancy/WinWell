package com.winwell.win32

import com.winwell.platform.OperatingSystem
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertTrue

class DesktopWallpaperComTest {

    @Test
    fun `enumerates at least one physical monitor via Windows IDesktopWallpaper COM`() = runBlocking {
        if (!OperatingSystem.isWindows) return@runBlocking
        WindowsDesktopWallpaperService().use { service ->
            val monitors = service.getMonitors()
            println("[WinWell Test] Detected monitors: $monitors")
            assertTrue(monitors.isNotEmpty(), "Expected at least one active monitor")
            for (mon in monitors) {
                assertTrue(mon.width >= 640 && mon.height >= 480, "Invalid monitor resolution: $mon")
                assertTrue(mon.devicePath.isNotBlank(), "Monitor devicePath must not be blank")
            }
        }
    }
}

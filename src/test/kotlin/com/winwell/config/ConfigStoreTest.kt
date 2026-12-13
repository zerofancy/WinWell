package com.winwell.config

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfigStoreTest {

    @Test
    fun `round-trip save and load sanitizes values`() {
        val tempDir = Files.createTempDirectory("winwell-config-test")
        try {
            val store = ConfigStore(tempDir)
            val input = AppConfig(
                folders = listOf("C:\\Wallpapers", "C:\\Wallpapers", "   "),
                includeSubfolders = false,
                intervalMinutes = 0, // should clamp to 1
                multiMonitorMode = MultiMonitorMode.SYNCHRONIZED,
                renderParams = RenderParams(
                    blurSigma = 500f, // should clamp to 120
                    backgroundDarken = -0.5f, // should clamp to 0
                ),
            )
            store.save(input)
            val loaded = store.load()

            assertEquals(listOf("C:\\Wallpapers"), loaded.folders)
            assertEquals(false, loaded.includeSubfolders)
            assertEquals(1, loaded.intervalMinutes)
            assertEquals(MultiMonitorMode.SYNCHRONIZED, loaded.multiMonitorMode)
            assertEquals(120f, loaded.renderParams.blurSigma)
            assertEquals(0f, loaded.renderParams.backgroundDarken)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `corrupt json falls back to default config`() {
        val tempDir = Files.createTempDirectory("winwell-config-corrupt")
        try {
            val store = ConfigStore(tempDir)
            Files.writeString(store.configFile, "{ not valid json")
            val loaded = store.load()
            assertEquals(AppConfig(), loaded)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}

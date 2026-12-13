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

    @Test
    fun `concurrent saves do not corrupt config file`() {
        val tempDir = Files.createTempDirectory("winwell-config-concurrent")
        try {
            val store = ConfigStore(tempDir)
            val threads = (1..8).map { idx ->
                Thread {
                    repeat(20) { step ->
                        store.save(
                            AppConfig(
                                folders = listOf("C:\\Pics\\Dir$idx"),
                                intervalMinutes = step + 1,
                                renderParams = RenderParams(blurSigma = (step * 5).toFloat()),
                            ),
                        )
                    }
                }
            }
            threads.forEach { it.start() }
            threads.forEach { it.join() }

            val loaded = store.load()
            assertEquals(1, loaded.folders.size)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}

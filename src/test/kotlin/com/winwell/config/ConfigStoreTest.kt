package com.winwell.config

import com.winwell.platform.OperatingSystem
import java.nio.file.Files
import java.nio.file.Paths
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
                themeMode = ThemeMode.LIGHT,
                renderParams = RenderParams(
                    backgroundStyle = BackgroundStyle.LOW_POLY,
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
            assertEquals(ThemeMode.LIGHT, loaded.themeMode)
            assertEquals(BackgroundStyle.LOW_POLY, loaded.renderParams.backgroundStyle)
            assertEquals(120f, loaded.renderParams.blurSigma)
            assertEquals(0f, loaded.renderParams.backgroundDarken)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `legacy config without themeMode defaults to SYSTEM`() {
        val tempDir = Files.createTempDirectory("winwell-config-legacy-theme")
        try {
            val store = ConfigStore(tempDir)
            Files.writeString(
                store.configFile,
                """{"folders":["/pics"],"intervalMinutes":30}""",
            )
            val loaded = store.load()
            assertEquals(listOf("/pics"), loaded.folders)
            assertEquals(30, loaded.intervalMinutes)
            assertEquals(ThemeMode.SYSTEM, loaded.themeMode)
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
    fun `legacy config without background style defaults to blurred photo`() {
        val tempDir = Files.createTempDirectory("winwell-config-legacy-background")
        try {
            val store = ConfigStore(tempDir)
            Files.writeString(
                store.configFile,
                """{"folders":["/pics"],"renderParams":{"blurSigma":30}}""",
            )
            val loaded = store.load()
            assertEquals(listOf("/pics"), loaded.folders)
            assertEquals(BackgroundStyle.BLURRED_PHOTO, loaded.renderParams.backgroundStyle)
            assertEquals(30f, loaded.renderParams.blurSigma)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `unknown background style value falls back to default`() {
        val tempDir = Files.createTempDirectory("winwell-config-unknown-background")
        try {
            val store = ConfigStore(tempDir)
            Files.writeString(
                store.configFile,
                """{"folders":["/pics"],"renderParams":{"backgroundStyle":"hologram"}}""",
            )
            val loaded = store.load()
            assertEquals(listOf("/pics"), loaded.folders)
            assertEquals(BackgroundStyle.BLURRED_PHOTO, loaded.renderParams.backgroundStyle)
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

    @Test
    fun `resolves Linux XDG config and cache directories`() {
        val defaultCfg = ConfigStore.resolveConfigDir(OperatingSystem.LINUX, emptyMap(), "/home/alice")
        val defaultCache = ConfigStore.resolveCacheDir(OperatingSystem.LINUX, emptyMap(), "/home/alice")
        assertEquals(Paths.get("/home/alice", ".config", "winwell"), defaultCfg)
        assertEquals(Paths.get("/home/alice", ".cache", "winwell"), defaultCache)

        val customEnv = mapOf(
            "XDG_CONFIG_HOME" to "/tmp/xdg-cfg",
            "XDG_CACHE_HOME" to "/tmp/xdg-cache",
        )
        assertEquals(
            Paths.get("/tmp/xdg-cfg", "winwell"),
            ConfigStore.resolveConfigDir(OperatingSystem.LINUX, customEnv, "/home/alice"),
        )
        assertEquals(
            Paths.get("/tmp/xdg-cache", "winwell"),
            ConfigStore.resolveCacheDir(OperatingSystem.LINUX, customEnv, "/home/alice"),
        )
    }
}

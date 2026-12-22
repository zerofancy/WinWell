package com.winwell.config

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

class ConfigStore(
    val configDir: Path = defaultConfigDir(),
    val cacheDir: Path = defaultCacheDir(),
) {
    /**
     * Convenience constructor for tests that isolate all files under a single temp directory.
     */
    constructor(baseDir: Path) : this(
        configDir = baseDir,
        cacheDir = baseDir.resolve("cache"),
    )

    val configFile: Path = configDir.resolve("config.json")
    val lockFile: Path = cacheDir.resolve("winwell.lock")
    val logFile: Path = cacheDir.resolve("winwell.log")
    val updatesDir: Path = cacheDir.resolve("updates")

    private val saveLock = Any()

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        Files.createDirectories(configDir)
        Files.createDirectories(cacheDir)
        migrateLegacyConfigIfNeeded()
    }

    fun load(): AppConfig = synchronized(saveLock) {
        if (!Files.exists(configFile)) {
            return AppConfig()
        }
        return try {
            val content = Files.readString(configFile)
            json.decodeFromString<AppConfig>(content).sanitized()
        } catch (e: Exception) {
            System.err.println("[WinWell] Failed to parse config.json, falling back to defaults: ${e.message}")
            com.winwell.core.AppLogger.error("Failed to parse config.json, falling back to defaults", e)
            runCatching {
                val backup = configDir.resolve("config.corrupt.${System.currentTimeMillis()}.json")
                Files.copy(configFile, backup, StandardCopyOption.REPLACE_EXISTING)
            }
            AppConfig()
        }
    }

    fun save(config: AppConfig) = synchronized(saveLock) {
        val sanitized = config.sanitized()
        Files.createDirectories(configDir)
        val tmpFile = configDir.resolve("config.json.tmp")
        Files.writeString(tmpFile, json.encodeToString(sanitized))
        try {
            Files.move(tmpFile, configFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmpFile, configFile, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun migrateLegacyConfigIfNeeded() {
        if (Files.exists(configFile)) return
        val localAppData = System.getenv("LOCALAPPDATA") ?: return
        val legacyFile = Paths.get(localAppData, "WinWell", "config.json")
        if (legacyFile != configFile && Files.exists(legacyFile)) {
            runCatching {
                Files.copy(legacyFile, configFile, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    companion object {
        /**
         * Stores persistent user configuration under %APPDATA%\WinWell (Roaming),
         * completely separate from the MSI install directory (%LOCALAPPDATA%\WinWell)
         * so uninstalling or upgrading never wipes user settings.
         */
        fun defaultConfigDir(): Path {
            val appData = System.getenv("APPDATA")
            return if (!appData.isNullOrBlank()) {
                Paths.get(appData, "WinWell")
            } else {
                Paths.get(System.getProperty("user.home"), ".winwell")
            }
        }

        /**
         * Stores ephemeral rendered wallpaper cache and instance lock under %LOCALAPPDATA%\WinWellCache,
         * also isolated from the MSI install directory.
         */
        fun defaultCacheDir(): Path {
            val localAppData = System.getenv("LOCALAPPDATA")
            return if (!localAppData.isNullOrBlank()) {
                Paths.get(localAppData, "WinWellCache")
            } else {
                Paths.get(System.getProperty("user.home"), ".winwell", "cache")
            }
        }
    }
}

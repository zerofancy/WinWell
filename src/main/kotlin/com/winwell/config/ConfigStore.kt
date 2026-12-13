package com.winwell.config

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

class ConfigStore(
    val appDataDir: Path = defaultAppDataDir(),
) {
    val configFile: Path = appDataDir.resolve("config.json")
    val cacheDir: Path = appDataDir.resolve("cache")
    val lockFile: Path = appDataDir.resolve("winwell.lock")

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        Files.createDirectories(appDataDir)
        Files.createDirectories(cacheDir)
    }

    fun load(): AppConfig {
        if (!Files.exists(configFile)) {
            return AppConfig()
        }
        return try {
            val content = Files.readString(configFile)
            json.decodeFromString<AppConfig>(content).sanitized()
        } catch (e: Exception) {
            System.err.println("[WinWell] Failed to parse config.json, falling back to defaults: ${e.message}")
            runCatching {
                val backup = appDataDir.resolve("config.corrupt.${System.currentTimeMillis()}.json")
                Files.copy(configFile, backup, StandardCopyOption.REPLACE_EXISTING)
            }
            AppConfig()
        }
    }

    fun save(config: AppConfig) {
        val sanitized = config.sanitized()
        Files.createDirectories(appDataDir)
        val tmpFile = appDataDir.resolve("config.json.tmp")
        Files.writeString(tmpFile, json.encodeToString(sanitized))
        try {
            Files.move(tmpFile, configFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmpFile, configFile, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        fun defaultAppDataDir(): Path {
            val localAppData = System.getenv("LOCALAPPDATA")
            return if (!localAppData.isNullOrBlank()) {
                Paths.get(localAppData, "WinWell")
            } else {
                Paths.get(System.getProperty("user.home"), ".winwell")
            }
        }
    }
}

package com.winwell.config

import com.winwell.platform.OperatingSystem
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
        // Unknown enum values (for example a background style written by a newer build)
        // fall back to the property default instead of discarding the whole config.
        coerceInputValues = true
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
        val legacyFile = if (OperatingSystem.isWindows) {
            val localAppData = System.getenv("LOCALAPPDATA") ?: return
            Paths.get(localAppData, "WinWell", "config.json")
        } else {
            Paths.get(System.getProperty("user.home"), ".winwell", "config.json")
        }
        if (legacyFile != configFile && Files.exists(legacyFile)) {
            runCatching {
                Files.copy(legacyFile, configFile, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    companion object {
        /**
         * Stores persistent user configuration:
         * - Windows: %APPDATA%\WinWell (Roaming), isolated from MSI install dir
         * - Linux: $XDG_CONFIG_HOME/winwell (default ~/.config/winwell)
         */
        fun defaultConfigDir(): Path = resolveConfigDir(
            os = OperatingSystem.current,
            env = System.getenv(),
            userHome = System.getProperty("user.home"),
        )

        /**
         * Stores ephemeral rendered wallpaper cache, logs, and instance lock:
         * - Windows: %LOCALAPPDATA%\WinWellCache
         * - Linux: $XDG_CACHE_HOME/winwell (default ~/.cache/winwell)
         */
        fun defaultCacheDir(): Path = resolveCacheDir(
            os = OperatingSystem.current,
            env = System.getenv(),
            userHome = System.getProperty("user.home"),
        )

        internal fun resolveConfigDir(
            os: OperatingSystem,
            env: Map<String, String>,
            userHome: String,
        ): Path {
            return when (os) {
                OperatingSystem.WINDOWS -> {
                    val appData = env["APPDATA"]
                    if (!appData.isNullOrBlank()) {
                        Paths.get(appData, "WinWell")
                    } else {
                        Paths.get(userHome, ".winwell")
                    }
                }
                OperatingSystem.LINUX -> {
                    val xdgConfig = env["XDG_CONFIG_HOME"]
                    if (!xdgConfig.isNullOrBlank()) {
                        Paths.get(xdgConfig, "winwell")
                    } else {
                        Paths.get(userHome, ".config", "winwell")
                    }
                }
                else -> Paths.get(userHome, ".winwell")
            }
        }

        internal fun resolveCacheDir(
            os: OperatingSystem,
            env: Map<String, String>,
            userHome: String,
        ): Path {
            return when (os) {
                OperatingSystem.WINDOWS -> {
                    val localAppData = env["LOCALAPPDATA"]
                    if (!localAppData.isNullOrBlank()) {
                        Paths.get(localAppData, "WinWellCache")
                    } else {
                        Paths.get(userHome, ".winwell", "cache")
                    }
                }
                OperatingSystem.LINUX -> {
                    val xdgCache = env["XDG_CACHE_HOME"]
                    if (!xdgCache.isNullOrBlank()) {
                        Paths.get(xdgCache, "winwell")
                    } else {
                        Paths.get(userHome, ".cache", "winwell")
                    }
                }
                else -> Paths.get(userHome, ".winwell", "cache")
            }
        }
    }
}

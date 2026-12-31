package com.winwell.linux

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Fallback system dark-theme detection on Linux when Skiko's Freedesktop Portal query
 * returns UNKNOWN (e.g. portal unavailable or `color-scheme` is set to 0 / no preference).
 */
object LinuxSystemTheme {

    fun detectDarkTheme(
        env: Map<String, String> = System.getenv(),
        userHome: String = System.getProperty("user.home"),
    ): Boolean? {
        val de = LinuxDesktopEnvironment.detect(env)

        // Explicit GTK_THEME override (e.g. "Adwaita:dark" or "Breeze-Dark")
        parseThemeNameDarkHint(env["GTK_THEME"].orEmpty())?.let { return it }

        if (de == LinuxDesktopEnvironment.KDE_PLASMA) {
            detectFromKdeGlobals(env, userHome)?.let { return it }
        }

        if (de == LinuxDesktopEnvironment.XFCE) {
            detectFromXfce()?.let { return it }
        }

        detectFromGsettingsColorScheme()?.let { return it }
        detectFromGsettingsGtkTheme()?.let { return it }

        if (de != LinuxDesktopEnvironment.KDE_PLASMA) {
            detectFromKdeGlobals(env, userHome)?.let { return it }
        }

        return null
    }

    private fun detectFromGsettingsColorScheme(): Boolean? {
        if (!LinuxProcessRunner.isCommandAvailable("gsettings")) return null
        val res = LinuxProcessRunner.run(
            listOf("gsettings", "get", "org.gnome.desktop.interface", "color-scheme"),
            timeoutSeconds = 2,
        )
        if (!res.isSuccess) return null
        return parseColorSchemeOutput(res.stdout)
    }

    private fun detectFromGsettingsGtkTheme(): Boolean? {
        if (!LinuxProcessRunner.isCommandAvailable("gsettings")) return null
        val res = LinuxProcessRunner.run(
            listOf("gsettings", "get", "org.gnome.desktop.interface", "gtk-theme"),
            timeoutSeconds = 2,
        )
        if (!res.isSuccess) return null
        val cleaned = res.stdout.trim().trim('\'', '"')
        if (cleaned.isEmpty()) return null
        return parseThemeNameDarkHint(cleaned) ?: false
    }

    private fun detectFromXfce(): Boolean? {
        if (!LinuxProcessRunner.isCommandAvailable("xfconf-query")) return null
        val res = LinuxProcessRunner.run(
            listOf("xfconf-query", "-c", "xsettings", "-p", "/Net/ThemeName"),
            timeoutSeconds = 2,
        )
        if (!res.isSuccess) return null
        val cleaned = res.stdout.trim()
        if (cleaned.isEmpty()) return null
        return parseThemeNameDarkHint(cleaned) ?: false
    }

    private fun detectFromKdeGlobals(env: Map<String, String>, userHome: String): Boolean? {
        val configHome = env["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() }?.let { Paths.get(it) }
            ?: Paths.get(userHome, ".config")
        val kdeGlobals: Path = configHome.resolve("kdeglobals")
        if (!Files.isRegularFile(kdeGlobals)) return null
        val content = runCatching { Files.readString(kdeGlobals, Charsets.UTF_8) }.getOrNull() ?: return null
        return parseKdeGlobalsDark(content)
    }

    internal fun parseColorSchemeOutput(stdout: String): Boolean? {
        val normalized = stdout.trim().trim('\'', '"').lowercase()
        return when {
            normalized.contains("prefer-dark") -> true
            normalized.contains("prefer-light") -> false
            else -> null
        }
    }

    internal fun parseThemeNameDarkHint(themeName: String): Boolean? {
        val normalized = themeName.trim().trim('\'', '"').lowercase()
        if (normalized.isEmpty()) return null
        return when {
            normalized.contains("dark") -> true
            normalized.contains("light") -> false
            else -> null
        }
    }

    internal fun parseKdeGlobalsDark(content: String): Boolean? {
        var currentSection = ""
        var colorScheme: String? = null
        var windowBgRgb: Triple<Int, Int, Int>? = null

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                currentSection = line.substring(1, line.length - 1).trim()
                continue
            }
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) continue
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()

            if (currentSection.equals("Colors:Window", ignoreCase = true) &&
                key.equals("BackgroundNormal", ignoreCase = true)
            ) {
                val parts = value.split(',').mapNotNull { it.trim().toIntOrNull() }
                if (parts.size >= 3 && parts.take(3).all { it in 0..255 }) {
                    windowBgRgb = Triple(parts[0], parts[1], parts[2])
                }
            } else if (currentSection.equals("General", ignoreCase = true) &&
                key.equals("ColorScheme", ignoreCase = true)
            ) {
                colorScheme = value
            }
        }

        // Prefer measured window background luminance so custom dark schemes without "Dark" in the name work too.
        windowBgRgb?.let { (r, g, b) ->
            val luminance = 0.299 * r + 0.587 * g + 0.114 * b
            return luminance < 128.0
        }

        return colorScheme?.let { parseThemeNameDarkHint(it) }
    }
}

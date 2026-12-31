package com.winwell.linux

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.platform.unix.X11
import com.winwell.config.ConfigStore
import com.winwell.core.AppLogger
import java.awt.Window
import java.nio.file.Files
import java.nio.file.Path

/**
 * Syncs the native Linux window title bar / decoration theme with WinWell's active dark or light theme.
 *
 * Supports:
 * - GNOME / Mutter / Cinnamon / XFCE / Elementary (X11 & XWayland): `_GTK_THEME_VARIANT` (`UTF8_STRING` = "dark" / "light")
 * - KDE Plasma 5 & 6 KWin (X11 & XWayland): `_KDE_NET_WM_COLOR_SCHEME` (`XA_STRING` = path to `.colors` scheme file)
 */
object LinuxWindowTheme {

    fun applyWindowTheme(
        window: Window,
        dark: Boolean,
        cacheDir: Path = ConfigStore.defaultCacheDir(),
    ) {
        if (!window.isDisplayable) return
        runCatching {
            val windowId = Native.getWindowID(window)
            if (windowId == 0L) return

            val schemePath = ensureKdeColorSchemeFile(dark = dark, cacheDir = cacheDir)
            val appliedViaX11 = applyViaX11(windowId, dark, schemePath)
            if (!appliedViaX11) {
                applyViaXpropFallback(windowId, dark, schemePath)
            }
        }.onFailure { e ->
            AppLogger.warn("Failed to apply Linux window title bar theme (dark=$dark)", e)
        }
    }

    private fun applyViaX11(windowId: Long, dark: Boolean, kdeSchemePath: Path?): Boolean {
        return runCatching {
            val x11 = X11.INSTANCE
            val display = x11.XOpenDisplay(null) ?: return false
            try {
                val xWindow = X11.Window(windowId)
                val utf8Atom = x11.XInternAtom(display, "UTF8_STRING", false)
                if (utf8Atom != null) {
                    setStringProperty(
                        x11 = x11,
                        display = display,
                        xWindow = xWindow,
                        propertyName = "_GTK_THEME_VARIANT",
                        typeAtom = utf8Atom,
                        value = if (dark) "dark" else "light",
                    )
                }
                if (kdeSchemePath != null) {
                    setStringProperty(
                        x11 = x11,
                        display = display,
                        xWindow = xWindow,
                        propertyName = "_KDE_NET_WM_COLOR_SCHEME",
                        typeAtom = X11.XA_STRING,
                        value = kdeSchemePath.toAbsolutePath().toString(),
                    )
                }
                x11.XFlush(display)
                true
            } finally {
                x11.XCloseDisplay(display)
            }
        }.getOrDefault(false)
    }

    private fun setStringProperty(
        x11: X11,
        display: X11.Display,
        xWindow: X11.Window,
        propertyName: String,
        typeAtom: X11.Atom,
        value: String,
    ) {
        val propAtom = x11.XInternAtom(display, propertyName, false) ?: return
        val bytes = value.toByteArray(Charsets.UTF_8)
        val mem = Memory(bytes.size.coerceAtLeast(1).toLong())
        if (bytes.isNotEmpty()) {
            mem.write(0, bytes, 0, bytes.size)
        }
        x11.XChangeProperty(
            display,
            xWindow,
            propAtom,
            typeAtom,
            8,
            X11.PropModeReplace,
            mem,
            bytes.size,
        )
    }

    private fun applyViaXpropFallback(windowId: Long, dark: Boolean, kdeSchemePath: Path?) {
        if (!LinuxProcessRunner.isCommandAvailable("xprop")) return
        val idArg = "0x${windowId.toString(16)}"
        LinuxProcessRunner.run(
            listOf(
                "xprop",
                "-id",
                idArg,
                "-f",
                "_GTK_THEME_VARIANT",
                "8u",
                "-set",
                "_GTK_THEME_VARIANT",
                if (dark) "dark" else "light",
            ),
            timeoutSeconds = 2,
        )
        if (kdeSchemePath != null) {
            LinuxProcessRunner.run(
                listOf(
                    "xprop",
                    "-id",
                    idArg,
                    "-f",
                    "_KDE_NET_WM_COLOR_SCHEME",
                    "8s",
                    "-set",
                    "_KDE_NET_WM_COLOR_SCHEME",
                    kdeSchemePath.toAbsolutePath().toString(),
                ),
                timeoutSeconds = 2,
            )
        }
    }

    internal fun ensureKdeColorSchemeFile(dark: Boolean, cacheDir: Path): Path? {
        return runCatching {
            Files.createDirectories(cacheDir)
            val fileName = if (dark) "kwin_winwell_dark.colors" else "kwin_winwell_light.colors"
            val target = cacheDir.resolve(fileName)
            val content = buildKdeColorSchemeContent(dark)
            val existing = if (Files.isRegularFile(target)) {
                runCatching { Files.readString(target, Charsets.UTF_8) }.getOrNull()
            } else {
                null
            }
            if (existing != content) {
                Files.writeString(target, content, Charsets.UTF_8)
            }
            target
        }.getOrNull()
    }

    internal fun buildKdeColorSchemeContent(dark: Boolean): String {
        return if (dark) {
            """
            [General]
            ColorScheme=WinWellDark
            Name=WinWell Dark
            shadeSortColumn=true

            [Colors:Header]
            BackgroundAlternate=16,19,24
            BackgroundNormal=22,26,34
            DecorationFocus=124,196,250
            DecorationHover=124,196,250
            ForegroundActive=124,196,250
            ForegroundInactive=160,174,192
            ForegroundLink=124,196,250
            ForegroundNegative=255,138,128
            ForegroundNeutral=246,185,96
            ForegroundNormal=231,236,243
            ForegroundPositive=102,217,154
            ForegroundVisited=186,154,240

            [Colors:Header][Inactive]
            BackgroundAlternate=22,26,34
            BackgroundNormal=16,19,24
            DecorationFocus=124,196,250
            DecorationHover=124,196,250
            ForegroundActive=124,196,250
            ForegroundInactive=126,140,160
            ForegroundLink=124,196,250
            ForegroundNegative=255,138,128
            ForegroundNeutral=246,185,96
            ForegroundNormal=160,174,192
            ForegroundPositive=102,217,154
            ForegroundVisited=186,154,240

            [Colors:Window]
            BackgroundAlternate=22,26,34
            BackgroundNormal=16,19,24
            DecorationFocus=124,196,250
            DecorationHover=124,196,250
            ForegroundActive=124,196,250
            ForegroundInactive=160,174,192
            ForegroundLink=124,196,250
            ForegroundNegative=255,138,128
            ForegroundNeutral=246,185,96
            ForegroundNormal=231,236,243
            ForegroundPositive=102,217,154
            ForegroundVisited=186,154,240

            [Colors:Button]
            BackgroundAlternate=35,48,66
            BackgroundNormal=31,37,48
            DecorationFocus=124,196,250
            DecorationHover=124,196,250
            ForegroundActive=124,196,250
            ForegroundInactive=160,174,192
            ForegroundLink=124,196,250
            ForegroundNegative=255,138,128
            ForegroundNeutral=246,185,96
            ForegroundNormal=231,236,243
            ForegroundPositive=102,217,154
            ForegroundVisited=186,154,240

            [WM]
            activeBackground=22,26,34
            activeBlend=231,236,243
            activeForeground=231,236,243
            inactiveBackground=16,19,24
            inactiveBlend=160,174,192
            inactiveForeground=160,174,192
            """.trimIndent() + "\n"
        } else {
            """
            [General]
            ColorScheme=WinWellLight
            Name=WinWell Light
            shadeSortColumn=true

            [Colors:Header]
            BackgroundAlternate=235,240,247
            BackgroundNormal=243,246,250
            DecorationFocus=30,111,184
            DecorationHover=30,111,184
            ForegroundActive=30,111,184
            ForegroundInactive=82,98,119
            ForegroundLink=30,111,184
            ForegroundNegative=201,59,54
            ForegroundNeutral=214,126,20
            ForegroundNormal=19,27,38
            ForegroundPositive=34,139,84
            ForegroundVisited=122,74,168

            [Colors:Header][Inactive]
            BackgroundAlternate=243,246,250
            BackgroundNormal=235,240,247
            DecorationFocus=30,111,184
            DecorationHover=30,111,184
            ForegroundActive=30,111,184
            ForegroundInactive=118,132,150
            ForegroundLink=30,111,184
            ForegroundNegative=201,59,54
            ForegroundNeutral=214,126,20
            ForegroundNormal=82,98,119
            ForegroundPositive=34,139,84
            ForegroundVisited=122,74,168

            [Colors:Window]
            BackgroundAlternate=255,255,255
            BackgroundNormal=243,246,250
            DecorationFocus=30,111,184
            DecorationHover=30,111,184
            ForegroundActive=30,111,184
            ForegroundInactive=82,98,119
            ForegroundLink=30,111,184
            ForegroundNegative=201,59,54
            ForegroundNeutral=214,126,20
            ForegroundNormal=19,27,38
            ForegroundPositive=34,139,84
            ForegroundVisited=122,74,168

            [Colors:Button]
            BackgroundAlternate=225,236,248
            BackgroundNormal=233,239,247
            DecorationFocus=30,111,184
            DecorationHover=30,111,184
            ForegroundActive=30,111,184
            ForegroundInactive=82,98,119
            ForegroundLink=30,111,184
            ForegroundNegative=201,59,54
            ForegroundNeutral=214,126,20
            ForegroundNormal=19,27,38
            ForegroundPositive=34,139,84
            ForegroundVisited=122,74,168

            [WM]
            activeBackground=243,246,250
            activeBlend=243,246,250
            activeForeground=19,27,38
            inactiveBackground=235,240,247
            inactiveBlend=235,240,247
            inactiveForeground=82,98,119
            """.trimIndent() + "\n"
        }
    }
}

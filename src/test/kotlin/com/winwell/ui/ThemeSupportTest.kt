package com.winwell.ui

import com.winwell.config.ThemeMode
import com.winwell.linux.LinuxSystemTheme
import com.winwell.linux.LinuxWindowTheme
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeSupportTest {

    @Test
    fun `resolveIsDarkTheme respects explicit and system modes`() {
        assertTrue(resolveIsDarkTheme(ThemeMode.DARK, systemIsDark = false))
        assertTrue(resolveIsDarkTheme(ThemeMode.DARK, systemIsDark = true))
        assertFalse(resolveIsDarkTheme(ThemeMode.LIGHT, systemIsDark = false))
        assertFalse(resolveIsDarkTheme(ThemeMode.LIGHT, systemIsDark = true))
        assertFalse(resolveIsDarkTheme(ThemeMode.SYSTEM, systemIsDark = false))
        assertTrue(resolveIsDarkTheme(ThemeMode.SYSTEM, systemIsDark = true))
    }

    @Test
    fun `parses gsettings color-scheme output`() {
        assertEquals(true, LinuxSystemTheme.parseColorSchemeOutput("'prefer-dark'\n"))
        assertEquals(false, LinuxSystemTheme.parseColorSchemeOutput("'prefer-light'\n"))
        assertNull(LinuxSystemTheme.parseColorSchemeOutput("'default'\n"))
        assertNull(LinuxSystemTheme.parseColorSchemeOutput(""))
    }

    @Test
    fun `parses gtk and desktop theme name dark hints`() {
        assertEquals(true, LinuxSystemTheme.parseThemeNameDarkHint("Adwaita-dark"))
        assertEquals(true, LinuxSystemTheme.parseThemeNameDarkHint("Yaru:dark"))
        assertEquals(true, LinuxSystemTheme.parseThemeNameDarkHint("BreezeDark"))
        assertEquals(false, LinuxSystemTheme.parseThemeNameDarkHint("BreezeLight"))
        assertNull(LinuxSystemTheme.parseThemeNameDarkHint("Adwaita"))
        assertNull(LinuxSystemTheme.parseThemeNameDarkHint("   "))
    }

    @Test
    fun `parses kdeglobals window background luminance and ColorScheme fallback`() {
        val breezeDark = """
            [General]
            ColorScheme=BreezeDark

            [Colors:Window]
            BackgroundNormal=35,38,41
        """.trimIndent()
        assertEquals(true, LinuxSystemTheme.parseKdeGlobalsDark(breezeDark))

        val breezeLight = """
            [General]
            ColorScheme=BreezeLight

            [Colors:Window]
            BackgroundNormal=239,240,241
        """.trimIndent()
        assertEquals(false, LinuxSystemTheme.parseKdeGlobalsDark(breezeLight))

        // Custom dark color scheme whose name does not include "dark"
        val customDark = """
            [General]
            ColorScheme=Nordic

            [Colors:Window]
            BackgroundNormal=46,52,64
        """.trimIndent()
        assertEquals(true, LinuxSystemTheme.parseKdeGlobalsDark(customDark))

        // Fallback to ColorScheme when [Colors:Window] is absent
        val schemeOnly = """
            [General]
            ColorScheme=BreezeDark
        """.trimIndent()
        assertEquals(true, LinuxSystemTheme.parseKdeGlobalsDark(schemeOnly))
    }

    @Test
    fun `generates distinct KDE color scheme files for dark and light title bars`() {
        val tempDir = Files.createTempDirectory("winwell-kde-scheme-test")
        try {
            val darkFile = LinuxWindowTheme.ensureKdeColorSchemeFile(dark = true, cacheDir = tempDir)
            val lightFile = LinuxWindowTheme.ensureKdeColorSchemeFile(dark = false, cacheDir = tempDir)

            assertNotNull(darkFile)
            assertNotNull(lightFile)
            assertTrue(Files.isRegularFile(darkFile))
            assertTrue(Files.isRegularFile(lightFile))
            assertTrue(darkFile != lightFile)

            val darkContent = Files.readString(darkFile)
            val lightContent = Files.readString(lightFile)
            assertTrue(darkContent.contains("[Colors:Header]"))
            assertTrue(darkContent.contains("[WM]"))
            assertTrue(lightContent.contains("[Colors:Header]"))
            assertTrue(lightContent.contains("[WM]"))
            assertEquals(true, LinuxSystemTheme.parseKdeGlobalsDark(darkContent))
            assertEquals(false, LinuxSystemTheme.parseKdeGlobalsDark(lightContent))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}

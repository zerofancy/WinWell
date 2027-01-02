package com.winwell.core

import top.ntutn.updater.UpdateArch
import top.ntutn.updater.UpdateOs
import top.ntutn.updater.UpdateTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

class AppBuildInfoTest {
    @Test
    fun `loads generated build info properties`() {
        val info = AppBuildInfo.load()
        assertEquals("https://zp.ntutn.top", info.updaterBaseUrl)
        assertEquals("winwell", info.updaterSoftware)
        assertEquals("msi", info.updaterPackageType)
        assertEquals(3L, info.versionCode)
        assertEquals("1.2.0", info.versionName)
    }

    @Test
    fun `builds valid UpdaterConfig for Windows target`() {
        val info = AppBuildInfo.load()
        val config = info.toUpdaterConfig(UpdateTarget(UpdateOs.Windows, UpdateArch.X86_64))
        assertNotNull(config)
        assertEquals("https://zp.ntutn.top", config.baseUrl)
        assertEquals("winwell", config.software)
        assertEquals("msi", config.packageType)
        assertEquals(info.versionCode, config.currentVersion.code)
        assertEquals(info.versionName, config.currentVersion.name)
        assertFalse(config.allowInsecureHttp)
    }

    @Test
    fun `builds valid UpdaterConfig for Linux target with deb packageType`() {
        val info = AppBuildInfo.load()
        val config = info.toUpdaterConfig(UpdateTarget(UpdateOs.Linux, UpdateArch.X86_64))
        assertNotNull(config)
        assertEquals("https://zp.ntutn.top", config.baseUrl)
        assertEquals("winwell", config.software)
        assertEquals("deb", config.packageType)
        assertEquals(info.versionCode, config.currentVersion.code)
        assertEquals(info.versionName, config.currentVersion.name)
        assertFalse(config.allowInsecureHttp)
    }
}

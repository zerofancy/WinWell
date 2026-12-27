package com.winwell.core

import top.ntutn.updater.TargetDetection
import top.ntutn.updater.UpdateOs
import top.ntutn.updater.UpdateTarget
import top.ntutn.updater.UpdateVersion
import top.ntutn.updater.UpdaterConfig
import top.ntutn.updater.detectUpdateTarget
import java.util.Properties

data class AppBuildInfo(
    val versionName: String,
    val versionCode: Long,
    val updaterBaseUrl: String,
    val updaterSoftware: String,
    val updaterPackageType: String,
    val updaterLinuxPackageType: String = "deb",
) {
    fun toUpdaterConfig(target: UpdateTarget? = null): UpdaterConfig? {
        val resolvedTarget = target ?: when (val detection = detectUpdateTarget()) {
            is TargetDetection.Supported -> detection.target
            TargetDetection.UnsupportedPlatform -> return null
        }
        val resolvedPackageType = when (resolvedTarget.os) {
            UpdateOs.Linux -> updaterLinuxPackageType
            else -> updaterPackageType
        }
        return UpdaterConfig(
            baseUrl = updaterBaseUrl,
            software = updaterSoftware,
            currentVersion = UpdateVersion(code = versionCode, name = versionName),
            target = resolvedTarget,
            packageType = resolvedPackageType,
            allowInsecureHttp = updaterBaseUrl.startsWith("http://"),
        )
    }

    companion object {
        private const val RESOURCE_NAME = "winwell-build.properties"

        val current: AppBuildInfo by lazy { load() }

        fun load(classLoader: ClassLoader = AppBuildInfo::class.java.classLoader): AppBuildInfo {
            val props = Properties()
            classLoader.getResourceAsStream(RESOURCE_NAME)?.use { stream ->
                stream.reader(Charsets.UTF_8).use { props.load(it) }
            }
            val versionName = props.getProperty("versionName")?.trim().takeUnless { it.isNullOrEmpty() } ?: "1.0.0"
            val versionCode = props.getProperty("versionCode")?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: 1L
            val baseUrl = props.getProperty("updaterBaseUrl")?.trim().takeUnless { it.isNullOrEmpty() }
                ?: "https://zp.ntutn.top"
            val software = props.getProperty("updaterSoftware")?.trim().takeUnless { it.isNullOrEmpty() } ?: "winwell"
            val packageType = props.getProperty("updaterPackageType")?.trim().takeUnless { it.isNullOrEmpty() } ?: "msi"
            val linuxPackageType = props.getProperty("updaterLinuxPackageType")?.trim().takeUnless { it.isNullOrEmpty() }
                ?: "deb"
            return AppBuildInfo(
                versionName = versionName,
                versionCode = versionCode,
                updaterBaseUrl = baseUrl,
                updaterSoftware = software,
                updaterPackageType = packageType,
                updaterLinuxPackageType = linuxPackageType,
            )
        }
    }
}

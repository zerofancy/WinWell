import org.jetbrains.compose.desktop.application.dsl.AotMode
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.jetbrains.compose)
}

val appVersionName = providers.gradleProperty("winwell.versionName").orElse("1.0.0").get()
val appVersionCode = providers.gradleProperty("winwell.versionCode").orElse("1").get().toLong().also {
    require(it > 0L) { "winwell.versionCode must be a positive integer, got: $it" }
}
val updaterBaseUrl = providers.gradleProperty("winwell.updater.baseUrl").orElse("https://zp.ntutn.top").get()
val updaterSoftware = providers.gradleProperty("winwell.updater.software").orElse("winwell").get()
val updaterPackageType = providers.gradleProperty("winwell.updater.packageType").orElse("msi").get()
val updaterLinuxPackageType = providers.gradleProperty("winwell.updater.linuxPackageType").orElse("deb").get()

group = "com.winwell"
version = appVersionName

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.jna)
    implementation(libs.jna.platform)
    implementation(libs.kmp.updater.compose)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.core)
}

val generateBuildInfo by tasks.registering {
    val outputDir = layout.buildDirectory.dir("generated/resources/buildInfo")
    inputs.property("versionName", appVersionName)
    inputs.property("versionCode", appVersionCode)
    inputs.property("updaterBaseUrl", updaterBaseUrl)
    inputs.property("updaterSoftware", updaterSoftware)
    inputs.property("updaterPackageType", updaterPackageType)
    inputs.property("updaterLinuxPackageType", updaterLinuxPackageType)
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.get().file("winwell-build.properties").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            versionName=$appVersionName
            versionCode=$appVersionCode
            updaterBaseUrl=$updaterBaseUrl
            updaterSoftware=$updaterSoftware
            updaterPackageType=$updaterPackageType
            updaterLinuxPackageType=$updaterLinuxPackageType
            """.trimIndent() + "\n",
            Charsets.UTF_8,
        )
    }
}

sourceSets.named("main") {
    resources.srcDir(generateBuildInfo)
}

tasks.test {
    useJUnitPlatform()
}

compose.desktop {
    application {
        mainClass = "com.winwell.MainKt"

        buildTypes.release {
            proguard {
                isEnabled.set(false)
            }
            aot {
                mode = AotMode.AppCdsAuto
            }
        }

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "WinWell"
            packageVersion = appVersionName
            description = "Cross-platform random wallpaper switcher with blurred and low-poly backgrounds"
            vendor = "WinWell"

            modules(
                "java.desktop",
                "java.logging",
                "java.management",
                "java.net.http",
                "jdk.crypto.ec",
                "jdk.unsupported",
                "jdk.charsets",
                "jdk.localedata",
            )

            windows {
                menu = true
                shortcut = true
                menuGroup = "WinWell"
                iconFile.set(project.file("icon.ico"))
                perUserInstall = true
                upgradeUuid = "8d3e4f2a-91b6-4c8d-a2e5-7f1b3c9e0d41"
            }

            linux {
                packageName = "winwell"
                menuGroup = "Utility"
                appCategory = "Utility"
                shortcut = true
                iconFile.set(project.file("icon.png"))
                debPackageVersion = appVersionName
                rpmPackageVersion = appVersionName
            }
        }
    }
}

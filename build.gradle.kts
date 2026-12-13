import org.jetbrains.compose.desktop.application.dsl.AotMode
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.jetbrains.compose)
}

group = "com.winwell"
version = "1.0.0"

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

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.core)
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
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "WinWell"
            packageVersion = "1.0.0"
            description = "Windows random wallpaper switcher with blurred background fill"
            vendor = "WinWell"

            modules("java.desktop", "java.logging", "java.management", "jdk.unsupported", "jdk.charsets", "jdk.localedata")

            windows {
                menu = true
                shortcut = true
                menuGroup = "WinWell"
                iconFile.set(project.file("icon.ico"))
                perUserInstall = true
                upgradeUuid = "8d3e4f2a-91b6-4c8d-a2e5-7f1b3c9e0d41"
            }
        }
    }
}

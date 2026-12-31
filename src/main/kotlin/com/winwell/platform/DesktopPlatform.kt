package com.winwell.platform

import com.winwell.linux.LinuxDesktopWallpaperService
import com.winwell.linux.LinuxPlatform
import com.winwell.linux.LinuxSystemTheme
import com.winwell.linux.LinuxTrayMenu
import com.winwell.linux.LinuxWindowTheme
import com.winwell.linux.resolveSessionBusPath
import com.winwell.win32.DesktopWallpaperService
import com.winwell.win32.TrayMenuEntry
import com.winwell.win32.WindowsDesktopWallpaperService
import com.winwell.win32.WindowsNativeMenu
import com.winwell.win32.WindowsPlatform
import org.jetbrains.skiko.SystemTheme as SkikoSystemTheme
import org.jetbrains.skiko.currentSystemTheme
import java.awt.Point
import java.awt.SystemTray
import java.awt.Window
import java.nio.file.Path

object DesktopPlatform {
    val fileManagerLabel: String
        get() = if (OperatingSystem.isWindows) "资源管理器" else "文件管理器"

    val startupErrorMessage: String
        get() = if (OperatingSystem.isWindows) {
            "写入开机自启注册表失败"
        } else {
            "写入开机自启配置 (~/.config/autostart) 失败"
        }

    fun createWallpaperService(cacheDir: Path): DesktopWallpaperService {
        return when {
            OperatingSystem.isWindows -> WindowsDesktopWallpaperService()
            OperatingSystem.isLinux -> LinuxDesktopWallpaperService(cacheDir = cacheDir)
            else -> LinuxDesktopWallpaperService(cacheDir = cacheDir)
        }
    }

    fun openInFileManager(path: Path): Boolean {
        return when {
            OperatingSystem.isWindows -> WindowsPlatform.openInExplorer(path)
            else -> LinuxPlatform.openInFileManager(path)
        }
    }

    fun isStartupEnabled(): Boolean {
        return when {
            OperatingSystem.isWindows -> WindowsPlatform.isStartupEnabled()
            OperatingSystem.isLinux -> LinuxPlatform.isStartupEnabled()
            else -> false
        }
    }

    fun setStartupEnabled(enabled: Boolean): Boolean {
        return when {
            OperatingSystem.isWindows -> WindowsPlatform.setStartupEnabled(enabled)
            OperatingSystem.isLinux -> LinuxPlatform.setStartupEnabled(enabled)
            else -> false
        }
    }

    fun pickFolderDialog(title: String = "选择壁纸文件夹", initialDir: Path? = null): Path? {
        return when {
            OperatingSystem.isWindows -> WindowsPlatform.pickFolderDialog(title, initialDir)
            else -> LinuxPlatform.pickFolderDialog(title, initialDir)
        }
    }

    fun isTrayLikelySupported(): Boolean {
        val awtSupported = runCatching { SystemTray.isSupported() }.getOrDefault(false)
        return when {
            OperatingSystem.isLinux -> awtSupported || resolveSessionBusPath() != null
            else -> awtSupported
        }
    }

    fun showTrayPopupMenu(
        entries: List<TrayMenuEntry>,
        anchorPoint: Point? = null,
        darkTheme: Boolean = isSystemDarkTheme(),
    ) {
        when {
            OperatingSystem.isWindows -> WindowsNativeMenu.showPopupMenu(entries)
            else -> LinuxTrayMenu.showPopupMenu(entries, anchorPoint, darkTheme)
        }
    }

    fun isSystemDarkTheme(): Boolean {
        val skikoTheme = runCatching { currentSystemTheme }.getOrDefault(SkikoSystemTheme.UNKNOWN)
        return when (skikoTheme) {
            SkikoSystemTheme.DARK -> true
            SkikoSystemTheme.LIGHT -> false
            SkikoSystemTheme.UNKNOWN -> detectOsDarkThemeFallback() ?: false
        }
    }

    private fun detectOsDarkThemeFallback(): Boolean? {
        return when {
            OperatingSystem.isWindows -> WindowsPlatform.isSystemDarkTheme()
            OperatingSystem.isLinux -> LinuxSystemTheme.detectDarkTheme()
            else -> null
        }
    }

    fun applyWindowTheme(window: Window, darkTheme: Boolean) {
        when {
            OperatingSystem.isWindows -> WindowsPlatform.applyWindowTitleBarTheme(window, darkTheme)
            OperatingSystem.isLinux -> LinuxWindowTheme.applyWindowTheme(window, darkTheme)
        }
    }
}

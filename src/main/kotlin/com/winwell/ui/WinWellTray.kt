package com.winwell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ApplicationScope
import com.winwell.config.ThemeMode
import com.winwell.core.AppLogger
import com.winwell.core.WinWellState
import com.winwell.linux.LinuxStatusNotifierTray
import com.winwell.platform.DesktopPlatform
import com.winwell.platform.OperatingSystem
import com.winwell.win32.TrayMenuEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.MouseInfo
import java.awt.Point
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

@Composable
fun ApplicationScope.WinWellTray(
    state: WinWellState,
    hasUpdateAvailable: Boolean = false,
    onTrayAvailabilityChanged: (Boolean) -> Unit = {},
    onOpenSettings: () -> Unit,
    onCheckUpdates: () -> Unit = {},
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePause: () -> Unit,
    onOpenCurrentInExplorer: () -> Unit,
    onExit: () -> Unit,
) {
    val latestState by rememberUpdatedState(state)
    val latestHasUpdate by rememberUpdatedState(hasUpdateAvailable)
    val latestOnAvailability by rememberUpdatedState(onTrayAvailabilityChanged)
    val latestOpenSettings by rememberUpdatedState(onOpenSettings)
    val latestCheckUpdates by rememberUpdatedState(onCheckUpdates)
    val latestNext by rememberUpdatedState(onNext)
    val latestPrevious by rememberUpdatedState(onPrevious)
    val latestTogglePause by rememberUpdatedState(onTogglePause)
    val latestOpenExplorer by rememberUpdatedState(onOpenCurrentInExplorer)
    val latestExit by rememberUpdatedState(onExit)

    val tooltip = buildString {
        append("WinWell 随机壁纸")
        val name = state.primaryCurrentImage?.fileName?.toString()
        if (!name.isNullOrBlank()) {
            append(" - ")
            append(name)
        }
    }

    fun showMenu(anchorPoint: Point? = null) {
        val s = latestState
        val darkTheme = when (s.config.themeMode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> DesktopPlatform.isSystemDarkTheme()
        }
        DesktopPlatform.showTrayPopupMenu(
            entries = listOf(
                TrayMenuEntry.Action(
                    label = "打开设置与预览",
                    onClick = { SwingUtilities.invokeLater { latestOpenSettings() } },
                ),
                TrayMenuEntry.Separator,
                TrayMenuEntry.Action(
                    label = "下一张壁纸",
                    enabled = s.totalImageCount > 0 && !s.isSwitching,
                    onClick = { latestNext() },
                ),
                TrayMenuEntry.Action(
                    label = "上一张壁纸",
                    enabled = s.canGoPrevious && !s.isSwitching,
                    onClick = { latestPrevious() },
                ),
                TrayMenuEntry.Action(
                    label = if (s.isPaused) "继续自动切换" else "暂停自动切换",
                    onClick = { latestTogglePause() },
                ),
                TrayMenuEntry.Separator,
                TrayMenuEntry.Action(
                    label = "在${DesktopPlatform.fileManagerLabel}中查看当前原图",
                    enabled = s.primaryCurrentImage != null,
                    onClick = { latestOpenExplorer() },
                ),
                TrayMenuEntry.Action(
                    label = if (latestHasUpdate) "检查更新（有新版本）" else "检查更新",
                    onClick = { SwingUtilities.invokeLater { latestCheckUpdates() } },
                ),
                TrayMenuEntry.Separator,
                TrayMenuEntry.Action(
                    label = "退出 WinWell",
                    onClick = { SwingUtilities.invokeLater { latestExit() } },
                ),
            ),
            anchorPoint = anchorPoint,
            darkTheme = darkTheme,
        )
    }

    val disposed = remember { AtomicBoolean(false) }
    var sniTray by remember { mutableStateOf<LinuxStatusNotifierTray?>(null) }
    var awtTrayIcon by remember { mutableStateOf<TrayIcon?>(null) }

    LaunchedEffect(Unit) {
        // On Linux, prefer native D-Bus StatusNotifierItem (transparent HiDPI icon, works on KDE/GNOME/XFCE/Wayland)
        // and only fall back to legacy AWT XEmbed SystemTray if no StatusNotifierWatcher is running.
        if (OperatingSystem.isLinux) {
            val installedSni = withContext(Dispatchers.IO) {
                LinuxStatusNotifierTray.install(
                    renderIcon = { sizePx -> WinWellIconPainter.renderAwtImage(sizePx) },
                    initialTooltip = tooltip,
                    onActivate = { SwingUtilities.invokeLater { latestOpenSettings() } },
                    onContextMenu = { point -> showMenu(point) },
                )
            }
            if (installedSni != null) {
                if (disposed.get()) {
                    installedSni.close()
                } else {
                    sniTray = installedSni
                    latestOnAvailability(true)
                }
                return@LaunchedEffect
            }
        }

        val supported = runCatching { SystemTray.isSupported() }.getOrDefault(false)
        AppLogger.info("SystemTray.isSupported() = $supported")
        if (!supported) {
            latestOnAvailability(false)
            return@LaunchedEffect
        }

        val tray = runCatching { SystemTray.getSystemTray() }.getOrNull()
        if (tray == null) {
            AppLogger.warn("SystemTray unavailable when adding tray icon")
            latestOnAvailability(false)
            return@LaunchedEffect
        }

        val imageSize = if (OperatingSystem.isLinux) {
            val traySize = runCatching { tray.trayIconSize }.getOrNull()
            maxOf(traySize?.width ?: 0, traySize?.height ?: 0).takeIf { it > 0 } ?: 24
        } else {
            64
        }

        val icon = TrayIcon(WinWellIconPainter.renderAwtImage(imageSize), tooltip).apply {
            isImageAutoSize = true
            addMouseListener(
                object : MouseAdapter() {
                    override fun mouseClicked(e: MouseEvent) {
                        if (SwingUtilities.isLeftMouseButton(e)) {
                            SwingUtilities.invokeLater { latestOpenSettings() }
                        }
                    }

                    override fun mousePressed(e: MouseEvent) {
                        if (!OperatingSystem.isWindows && (SwingUtilities.isRightMouseButton(e) || e.isPopupTrigger)) {
                            val pt = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                                ?: Point(e.xOnScreen, e.yOnScreen)
                            showMenu(pt)
                        }
                    }

                    override fun mouseReleased(e: MouseEvent) {
                        if (OperatingSystem.isWindows && (SwingUtilities.isRightMouseButton(e) || e.isPopupTrigger)) {
                            showMenu()
                        }
                    }
                },
            )
        }

        val maxAttempts = if (OperatingSystem.isWindows) 10 else 5
        val retryDelayMs = if (OperatingSystem.isWindows) 2000L else 1000L
        var added = false
        for (attempt in 1..maxAttempts) {
            val result = runCatching { tray.add(icon) }
            if (result.isSuccess) {
                AppLogger.info("Tray icon added to AWT SystemTray (attempt=$attempt, imageSize=${imageSize}px)")
                awtTrayIcon = icon
                added = true
                latestOnAvailability(true)
                break
            }
            AppLogger.warn("Failed to add tray icon (attempt=$attempt/$maxAttempts)", result.exceptionOrNull())
            delay(retryDelayMs)
        }
        if (!added) {
            AppLogger.error("Giving up adding tray icon after $maxAttempts attempts")
            latestOnAvailability(false)
        }
    }

    LaunchedEffect(tooltip, sniTray, awtTrayIcon) {
        sniTray?.updateTooltip(tooltip)
        awtTrayIcon?.toolTip = tooltip
    }

    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)
            sniTray?.let {
                AppLogger.info("Closing Linux StatusNotifierItem tray on dispose")
                runCatching { it.close() }
                sniTray = null
            }
            awtTrayIcon?.let { icon ->
                AppLogger.info("Removing AWT tray icon on dispose")
                runCatching {
                    if (SystemTray.isSupported()) {
                        SystemTray.getSystemTray().remove(icon)
                    }
                }
                awtTrayIcon = null
            }
        }
    }
}

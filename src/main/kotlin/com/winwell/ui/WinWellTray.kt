package com.winwell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.window.ApplicationScope
import com.winwell.core.AppLogger
import com.winwell.core.WinWellState
import com.winwell.win32.TrayMenuEntry
import com.winwell.win32.WindowsNativeMenu
import kotlinx.coroutines.delay
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

@Composable
fun ApplicationScope.WinWellTray(
    state: WinWellState,
    hasUpdateAvailable: Boolean = false,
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

    val trayIcon = remember {
        val supported = SystemTray.isSupported()
        AppLogger.info("SystemTray.isSupported() = $supported")
        if (!supported) {
            null
        } else {
            TrayIcon(WinWellIconPainter.renderAwtImage(64), "WinWell 随机壁纸").apply {
                isImageAutoSize = true
                addMouseListener(
                    object : MouseAdapter() {
                        override fun mouseClicked(e: MouseEvent) {
                            if (SwingUtilities.isLeftMouseButton(e)) {
                                SwingUtilities.invokeLater { latestOpenSettings() }
                            }
                        }

                        override fun mouseReleased(e: MouseEvent) {
                            if (SwingUtilities.isRightMouseButton(e) || e.isPopupTrigger) {
                                val s = latestState
                                WindowsNativeMenu.showPopupMenu(
                                    listOf(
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
                                            label = "在资源管理器中查看当前原图",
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
                                )
                            }
                        }
                    },
                )
            }
        }
    }

    LaunchedEffect(tooltip, trayIcon) {
        trayIcon?.toolTip = tooltip
    }

    LaunchedEffect(trayIcon) {
        val icon = trayIcon ?: return@LaunchedEffect
        val tray = if (SystemTray.isSupported()) SystemTray.getSystemTray() else null
        if (tray == null) {
            AppLogger.warn("SystemTray unavailable when adding tray icon")
            return@LaunchedEffect
        }
        var added = false
        for (attempt in 1..10) {
            val result = runCatching { tray.add(icon) }
            if (result.isSuccess) {
                AppLogger.info("Tray icon added to SystemTray (attempt=$attempt)")
                added = true
                break
            }
            AppLogger.warn("Failed to add tray icon (attempt=$attempt/10)", result.exceptionOrNull())
            delay(2000)
        }
        if (!added) {
            AppLogger.error("Giving up adding tray icon after 10 attempts")
        }
    }

    DisposableEffect(trayIcon) {
        val tray = if (trayIcon != null && SystemTray.isSupported()) SystemTray.getSystemTray() else null
        onDispose {
            if (tray != null && trayIcon != null) {
                AppLogger.info("Removing tray icon on dispose")
                runCatching { tray.remove(trayIcon) }
            }
        }
    }
}

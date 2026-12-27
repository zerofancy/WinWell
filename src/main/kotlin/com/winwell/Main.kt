package com.winwell

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.application
import com.winwell.config.ConfigStore
import com.winwell.config.RenderParams
import com.winwell.core.AppLogger
import com.winwell.core.WallpaperController
import com.winwell.platform.DesktopPlatform
import com.winwell.platform.OperatingSystem
import com.winwell.render.WallpaperRenderer
import com.winwell.ui.SettingsWindow
import com.winwell.ui.WinWellTray
import com.winwell.ui.rememberWinWellUpdater
import com.winwell.win32.SingleInstanceLock
import kotlinx.coroutines.delay
import top.ntutn.updater.compose.UpdateUiState
import org.jetbrains.skia.Color
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val isAotTraining = "--aot-train" in args || System.getProperty("winwell.aot.train") == "true"

    val configStore = ConfigStore()
    if (!isAotTraining) {
        AppLogger.init(configStore.logFile)
        val exePath = ProcessHandle.current().info().command().orElse("unknown")
        val cwd = System.getProperty("user.dir") ?: "unknown"
        AppLogger.info(
            "=== WinWell starting === exe=$exePath, cwd=$cwd, args=${args.joinToString(" ")}, " +
                "configDir=${configStore.configDir}, cacheDir=${configStore.cacheDir}",
        )
        Runtime.getRuntime().addShutdownHook(
            Thread({
                AppLogger.info("=== WinWell JVM shutdown hook triggered ===")
            }, "WinWell-ShutdownHook"),
        )
    }

    val instanceLock = if (isAotTraining) null else SingleInstanceLock.tryAcquire(configStore.lockFile)
    if (!isAotTraining && instanceLock == null) {
        System.err.println("[WinWell] Another instance is already running.")
        AppLogger.warn("Another instance holds lock ${configStore.lockFile}; exiting.")
        exitProcess(0)
    }
    if (!isAotTraining) {
        AppLogger.info("SingleInstanceLock acquired: ${configStore.lockFile}")
    }

    if (isAotTraining) {
        // Warm up Skia rendering hot paths for AppCDS / AOT cache generation
        runCatching {
            Surface.makeRasterN32Premul(320, 480).use { s ->
                Paint().use { p ->
                    p.color = Color.makeRGB(80, 140, 210)
                    s.canvas.drawRect(Rect.makeWH(320f, 480f), p)
                }
                s.makeImageSnapshot().use { sample ->
                    WallpaperRenderer.render(sample, 640, 360, RenderParams()).close()
                }
            }
        }
    }

    val wallpaperService = DesktopPlatform.createWallpaperService(configStore.cacheDir)
    val controller = WallpaperController(
        configStore = configStore,
        wallpaperService = wallpaperService,
    )

    if (!isAotTraining) {
        AppLogger.info("Platform: os=${OperatingSystem.current}")
        controller.start()
        AppLogger.info("Entering Compose application loop")
    }

    application(exitProcessOnExit = true) {
        val state by controller.state.collectAsState()
        var trayAvailable by remember {
            mutableStateOf(!isAotTraining && DesktopPlatform.isTrayLikelySupported())
        }
        // Show settings window on first launch when no folders are configured yet, during AOT training,
        // or when the desktop environment has no system tray to restore from.
        var settingsVisible by remember {
            mutableStateOf(isAotTraining || state.config.folders.isEmpty() || !trayAvailable)
        }
        val updater = if (isAotTraining) null else rememberWinWellUpdater(configStore.updatesDir)
        val updateState by updater?.controller?.state?.collectAsState()
            ?: remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }
        val hasUpdateAvailable = updateState is UpdateUiState.Available

        if (!isAotTraining) {
            LaunchedEffect(Unit) {
                AppLogger.info(
                    "Compose application started (settingsVisible=$settingsVisible, trayAvailable=$trayAvailable, folders=${state.config.folders.size})",
                )
            }
            LaunchedEffect(updater) {
                if (updater != null) {
                    delay(3_000)
                    updater.checkSilent()
                }
            }
        }

        if (isAotTraining) {
            LaunchedEffect(Unit) {
                delay(800)
                controller.close()
                exitApplication()
            }
        }

        fun exitApp(reason: String) {
            AppLogger.info("Exiting WinWell: $reason")
            controller.close()
            instanceLock?.close()
            exitApplication()
        }

        if (!isAotTraining) {
            WinWellTray(
                state = state,
                hasUpdateAvailable = hasUpdateAvailable,
                onTrayAvailabilityChanged = { available ->
                    trayAvailable = available
                    if (!available) {
                        settingsVisible = true
                    }
                },
                onOpenSettings = { settingsVisible = true },
                onCheckUpdates = {
                    settingsVisible = true
                    updater?.checkManual()
                },
                onNext = controller::nextWallpaper,
                onPrevious = controller::previousWallpaper,
                onTogglePause = controller::togglePause,
                onOpenCurrentInExplorer = controller::openCurrentInExplorer,
                onExit = { exitApp("user requested exit from tray") },
            )
        }

        SettingsWindow(
            visible = settingsVisible,
            state = state,
            controller = controller,
            updater = updater,
            onCloseRequest = {
                if (trayAvailable) {
                    settingsVisible = false
                } else {
                    exitApp("settings window closed with no system tray available")
                }
            },
        )
    }
}

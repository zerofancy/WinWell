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
import com.winwell.render.WallpaperRenderer
import com.winwell.ui.SettingsWindow
import com.winwell.ui.WinWellTray
import com.winwell.ui.rememberWinWellUpdater
import com.winwell.win32.SingleInstanceLock
import com.winwell.win32.WindowsDesktopWallpaperService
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

    val wallpaperService = WindowsDesktopWallpaperService()
    val controller = WallpaperController(
        configStore = configStore,
        wallpaperService = wallpaperService,
    )

    if (!isAotTraining) {
        controller.start()
        AppLogger.info("Entering Compose application loop")
    }

    application(exitProcessOnExit = true) {
        val state by controller.state.collectAsState()
        // Show settings window on first launch when no folders are configured yet (or during AOT training)
        var settingsVisible by remember {
            mutableStateOf(isAotTraining || state.config.folders.isEmpty())
        }
        val updater = if (isAotTraining) null else rememberWinWellUpdater(configStore.updatesDir)
        val updateState by updater?.controller?.state?.collectAsState()
            ?: remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }
        val hasUpdateAvailable = updateState is UpdateUiState.Available

        if (!isAotTraining) {
            LaunchedEffect(Unit) {
                AppLogger.info(
                    "Compose application started (settingsVisible=$settingsVisible, folders=${state.config.folders.size})",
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

        if (!isAotTraining) {
            WinWellTray(
                state = state,
                hasUpdateAvailable = hasUpdateAvailable,
                onOpenSettings = { settingsVisible = true },
                onCheckUpdates = {
                    settingsVisible = true
                    updater?.checkManual()
                },
                onNext = controller::nextWallpaper,
                onPrevious = controller::previousWallpaper,
                onTogglePause = controller::togglePause,
                onOpenCurrentInExplorer = controller::openCurrentInExplorer,
                onExit = {
                    AppLogger.info("User requested exit from tray")
                    controller.close()
                    instanceLock?.close()
                    exitApplication()
                },
            )
        }

        SettingsWindow(
            visible = settingsVisible,
            state = state,
            controller = controller,
            updater = updater,
            onCloseRequest = { settingsVisible = false },
        )
    }
}

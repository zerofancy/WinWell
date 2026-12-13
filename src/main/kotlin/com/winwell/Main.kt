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
import com.winwell.core.WallpaperController
import com.winwell.render.WallpaperRenderer
import com.winwell.ui.SettingsWindow
import com.winwell.ui.WinWellTray
import com.winwell.win32.SingleInstanceLock
import com.winwell.win32.WindowsDesktopWallpaperService
import kotlinx.coroutines.delay
import org.jetbrains.skia.Color
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val isAotTraining = "--aot-train" in args || System.getProperty("winwell.aot.train") == "true"

    val configStore = ConfigStore()
    val instanceLock = if (isAotTraining) null else SingleInstanceLock.tryAcquire(configStore.lockFile)
    if (!isAotTraining && instanceLock == null) {
        System.err.println("[WinWell] Another instance is already running.")
        exitProcess(0)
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
    }

    application(exitProcessOnExit = true) {
        val state by controller.state.collectAsState()
        // Show settings window on first launch when no folders are configured yet (or during AOT training)
        var settingsVisible by remember {
            mutableStateOf(isAotTraining || state.config.folders.isEmpty())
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
                onOpenSettings = { settingsVisible = true },
                onNext = controller::nextWallpaper,
                onPrevious = controller::previousWallpaper,
                onTogglePause = controller::togglePause,
                onOpenCurrentInExplorer = controller::openCurrentInExplorer,
                onExit = {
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
            onCloseRequest = { settingsVisible = false },
        )
    }
}

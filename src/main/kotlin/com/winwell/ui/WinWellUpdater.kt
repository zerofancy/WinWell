package com.winwell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.winwell.core.AppBuildInfo
import com.winwell.core.AppLogger
import com.winwell.platform.DesktopPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.ntutn.updater.DownloadOptions
import top.ntutn.updater.UpdateChecker
import top.ntutn.updater.UpdateDownloader
import top.ntutn.updater.createDesktopBrowserOpener
import top.ntutn.updater.createDesktopUpdateDownloader
import top.ntutn.updater.createUpdateChecker
import top.ntutn.updater.compose.CheckTrigger
import top.ntutn.updater.compose.CompletedDownloadAction
import top.ntutn.updater.compose.DownloadStrings
import top.ntutn.updater.compose.UpdateController
import top.ntutn.updater.compose.UpdateHost
import top.ntutn.updater.compose.UpdateStrings
import top.ntutn.updater.compose.rememberUpdateController
import java.nio.file.Files
import java.nio.file.Path

class WinWellUpdaterHandle(
    val buildInfo: AppBuildInfo,
    val controller: UpdateController,
    val completedAction: CompletedDownloadAction,
) {
    fun checkManual() {
        controller.check(CheckTrigger.Manual)
    }

    fun checkSilent() {
        controller.check(CheckTrigger.Silent)
    }
}

@Composable
fun rememberWinWellUpdater(
    updatesDir: Path,
    buildInfo: AppBuildInfo = AppBuildInfo.current,
): WinWellUpdaterHandle? {
    val config = remember(buildInfo) {
        buildInfo.toUpdaterConfig().also { cfg ->
            if (cfg == null) {
                AppLogger.warn("Updater disabled: current platform/architecture is unsupported")
            }
        }
    } ?: return null

    val checker: UpdateChecker = remember(config) { createUpdateChecker(config) }
    DisposableEffect(checker) {
        onDispose { checker.close() }
    }

    val browserOpener = remember(config.allowInsecureHttp) {
        createDesktopBrowserOpener(allowInsecureHttp = config.allowInsecureHttp)
    }

    val downloader: UpdateDownloader = remember(updatesDir, config.allowInsecureHttp) {
        runCatching { Files.createDirectories(updatesDir) }
        createDesktopUpdateDownloader(
            directory = updatesDir.toFile(),
            options = DownloadOptions(allowInsecureHttp = config.allowInsecureHttp),
        )
    }
    DisposableEffect(downloader) {
        onDispose { downloader.close() }
    }

    val controller = rememberUpdateController(
        checker = checker,
        browserOpener = browserOpener,
        downloader = downloader,
    )

    val completedAction = remember {
        CompletedDownloadAction("在${DesktopPlatform.fileManagerLabel}中定位") { file ->
            withContext(Dispatchers.IO) {
                DesktopPlatform.openInFileManager(Path.of(file.localPath))
            }
        }
    }

    return remember(buildInfo, controller, completedAction) {
        WinWellUpdaterHandle(
            buildInfo = buildInfo,
            controller = controller,
            completedAction = completedAction,
        )
    }
}

@Composable
fun WinWellUpdateHost(
    updater: WinWellUpdaterHandle?,
    foreground: Boolean,
) {
    if (updater == null || !foreground) return
    UpdateHost(
        controller = updater.controller,
        strings = UpdateStrings.Chinese,
        downloadStrings = DownloadStrings.Chinese,
        completedAction = updater.completedAction,
    )
}

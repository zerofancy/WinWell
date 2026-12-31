package com.winwell.core

import com.winwell.config.AppConfig
import com.winwell.config.ConfigStore
import com.winwell.config.MultiMonitorMode
import com.winwell.config.RenderParams
import com.winwell.config.ThemeMode
import com.winwell.platform.DesktopPlatform
import com.winwell.render.WallpaperRenderer
import com.winwell.win32.DesktopWallpaperService
import com.winwell.win32.MonitorInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

data class WinWellState(
    val config: AppConfig = AppConfig(),
    val monitors: List<MonitorInfo> = emptyList(),
    val totalImageCount: Int = 0,
    val currentWallpapers: Map<String, Path> = emptyMap(),
    val isPaused: Boolean = false,
    val isSwitching: Boolean = false,
    val canGoPrevious: Boolean = false,
    val statusMessage: String = "就绪",
    val lastError: String? = null,
    val nextSwitchEpochMs: Long? = null,
) {
    val primaryCurrentImage: Path?
        get() = monitors.firstOrNull()?.let { currentWallpapers[it.devicePath] }
            ?: currentWallpapers.values.firstOrNull()
}

class WallpaperController(
    private val configStore: ConfigStore,
    private val wallpaperService: DesktopWallpaperService,
    private val imageRepository: ImageRepository = ImageRepository(),
) : Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val switchMutex = Mutex()
    private val configSaveMutex = Mutex()
    private val queue = ShuffleQueue()

    // Per-monitor double-buffer toggle ("a" / "b") so Windows always detects a new file path and triggers fade animation.
    private val bufferSlot = ConcurrentHashMap<String, Boolean>()

    // Simple single-entry pre-render cache keyed by (source, width, height, params)
    private data class PreRenderKey(
        val source: Path,
        val width: Int,
        val height: Int,
        val params: RenderParams,
    )

    private val preRendered = ConcurrentHashMap<PreRenderKey, Path>()
    private var preRenderJob: Job? = null
    private var timerJob: Job? = null

    private val _state = MutableStateFlow(WinWellState(config = configStore.load()))
    val state: StateFlow<WinWellState> = _state.asStateFlow()

    fun start() {
        scope.launch {
            AppLogger.info("WallpaperController.start() begin")
            val loaded = configStore.load()
            val startupActual = DesktopPlatform.isStartupEnabled()
            AppLogger.info(
                "Config loaded: folders=${loaded.folders}, intervalMinutes=${loaded.intervalMinutes}, " +
                    "autoSwitch=${loaded.autoSwitchEnabled}, launchAtStartup=${loaded.launchAtStartup}, " +
                    "startupActual=$startupActual",
            )
            val syncedConfig = if (loaded.launchAtStartup != startupActual) {
                loaded.copy(launchAtStartup = startupActual).also { configStore.save(it) }
            } else {
                loaded
            }
            val monitors = wallpaperService.getMonitors()
            AppLogger.info(
                "Monitors detected (${monitors.size}): " +
                    monitors.joinToString { "${it.displayLabel}[${it.devicePath}]" },
            )
            _state.update {
                it.copy(
                    config = syncedConfig,
                    monitors = monitors,
                    isPaused = !syncedConfig.autoSwitchEnabled,
                )
            }

            reloadImagesAndWatch()
            AppLogger.info("Initial image scan complete: queueSize=${queue.size()}")
            if (queue.size() > 0) {
                nextWallpaper()
            }
            restartTimer()
        }
    }

    fun nextWallpaper() {
        scope.launch {
            switchMutex.withLock {
                performSwitch(direction = SwitchDirection.NEXT)
            }
            restartTimer()
        }
    }

    fun previousWallpaper() {
        scope.launch {
            switchMutex.withLock {
                performSwitch(direction = SwitchDirection.PREVIOUS)
            }
            restartTimer()
        }
    }

    fun reapplyCurrentWallpaper() {
        scope.launch {
            switchMutex.withLock {
                val currentMap = _state.value.currentWallpapers
                if (currentMap.isEmpty()) {
                    if (queue.size() > 0) {
                        performSwitch(SwitchDirection.NEXT)
                    }
                    return@withLock
                }
                val monitors = wallpaperService.getMonitors()
                _state.update { it.copy(monitors = monitors, isSwitching = true, lastError = null, statusMessage = "正在重新渲染壁纸...") }
                try {
                    wallpaperService.setPositionFill()
                    val params = _state.value.config.renderParams
                    val updatedMap = LinkedHashMap<String, Path>()
                    val renderedAssignments = mutableListOf<Pair<MonitorInfo, Path>>()
                    val fallbackSource = currentMap.values.first()
                    for (monitor in monitors) {
                        val source = currentMap[monitor.devicePath]?.takeIf { Files.exists(it) } ?: fallbackSource
                        if (Files.exists(source)) {
                            val rendered = renderForMonitor(monitor, source, params)
                            renderedAssignments += monitor to rendered
                            updatedMap[monitor.devicePath] = source
                        }
                    }
                    val applied = if (renderedAssignments.isNotEmpty()) {
                        wallpaperService.setWallpapers(renderedAssignments)
                    } else {
                        false
                    }
                    _state.update {
                        it.copy(
                            currentWallpapers = updatedMap,
                            isSwitching = false,
                            lastError = if (applied) null else "当前桌面环境未能应用壁纸，请查看日志了解详情",
                            statusMessage = if (applied) "已应用新效果 (${monitors.size} 块屏幕)" else "应用壁纸失败",
                        )
                    }
                    schedulePreRender()
                } catch (e: Exception) {
                    _state.update {
                        it.copy(
                            isSwitching = false,
                            lastError = "应用效果失败: ${e.message}",
                            statusMessage = "渲染失败",
                        )
                    }
                }
            }
        }
    }

    fun togglePause() {
        val nowPaused = !_state.value.isPaused
        val updatedConfig = _state.value.config.copy(autoSwitchEnabled = !nowPaused)
        persistConfig(updatedConfig)
        _state.update {
            it.copy(
                isPaused = nowPaused,
                statusMessage = if (nowPaused) "已暂停自动切换" else "已恢复自动切换",
            )
        }
        restartTimer()
    }

    fun addFolder(folderPath: String) {
        val normalized = folderPath.trim()
        if (normalized.isEmpty()) return
        val current = _state.value.config
        if (normalized in current.folders) return
        val updated = current.copy(folders = current.folders + normalized)
        updateConfig(updated, rescan = true, reapply = _state.value.currentWallpapers.isEmpty())
    }

    fun removeFolder(folderPath: String) {
        val current = _state.value.config
        val updated = current.copy(folders = current.folders.filterNot { it == folderPath })
        updateConfig(updated, rescan = true, reapply = false)
    }

    fun setIncludeSubfolders(include: Boolean) {
        val current = _state.value.config
        if (current.includeSubfolders == include) return
        updateConfig(current.copy(includeSubfolders = include), rescan = true, reapply = false)
    }

    fun setIntervalMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(1, 1440)
        val current = _state.value.config
        if (current.intervalMinutes == clamped) return
        persistConfig(current.copy(intervalMinutes = clamped))
        restartTimer()
    }

    fun setMultiMonitorMode(mode: MultiMonitorMode) {
        val current = _state.value.config
        if (current.multiMonitorMode == mode) return
        persistConfig(current.copy(multiMonitorMode = mode))
        nextWallpaper()
    }

    fun setThemeMode(mode: ThemeMode) {
        val current = _state.value.config
        if (current.themeMode == mode) return
        persistConfig(current.copy(themeMode = mode))
    }

    fun updateRenderParams(params: RenderParams, applyImmediately: Boolean = false) {
        val sanitized = params.sanitized()
        val current = _state.value.config
        if (current.renderParams == sanitized && !applyImmediately) return
        persistConfig(current.copy(renderParams = sanitized))
        preRendered.clear()
        if (applyImmediately) {
            reapplyCurrentWallpaper()
        }
    }

    fun setLaunchAtStartup(enabled: Boolean) {
        val ok = DesktopPlatform.setStartupEnabled(enabled)
        AppLogger.info("setLaunchAtStartup(enabled=$enabled) -> ok=$ok")
        if (ok) {
            persistConfig(_state.value.config.copy(launchAtStartup = enabled))
            _state.update {
                it.copy(
                    lastError = null,
                    statusMessage = if (enabled) "已开启开机自启" else "已关闭开机自启",
                )
            }
        } else {
            _state.update { it.copy(lastError = DesktopPlatform.startupErrorMessage) }
        }
    }

    fun refreshMonitors() {
        scope.launch {
            val monitors = wallpaperService.getMonitors()
            _state.update { it.copy(monitors = monitors) }
        }
    }

    fun openCurrentInExplorer() {
        val current = _state.value.primaryCurrentImage ?: return
        if (Files.exists(current)) {
            DesktopPlatform.openInFileManager(current)
        }
    }

    private fun updateConfig(newConfig: AppConfig, rescan: Boolean, reapply: Boolean) {
        persistConfig(newConfig)
        if (rescan) {
            scope.launch {
                reloadImagesAndWatch()
                if (reapply && queue.size() > 0) {
                    nextWallpaper()
                }
            }
        }
    }

    private fun persistConfig(newConfig: AppConfig) {
        val sanitized = newConfig.sanitized()
        _state.update { it.copy(config = sanitized) }
        scope.launch(Dispatchers.IO) {
            configSaveMutex.withLock {
                // Always write the latest state config so rapid slider updates never persist stale values out of order.
                val latest = _state.value.config.sanitized()
                runCatching { configStore.save(latest) }
                    .onFailure { e ->
                        System.err.println("[WinWell] Failed to save config.json: ${e.message}")
                        AppLogger.error("Failed to save config.json", e)
                    }
            }
        }
    }

    private suspend fun reloadImagesAndWatch() {
        val cfg = _state.value.config
        val images = imageRepository.scanFolders(cfg.folders, cfg.includeSubfolders)
        queue.updatePool(images)
        _state.update {
            it.copy(
                totalImageCount = images.size,
                canGoPrevious = queue.canGoPrevious(),
                statusMessage = if (images.isEmpty()) {
                    if (cfg.folders.isEmpty()) "请先添加壁纸文件夹" else "所选目录暂无支持的图片"
                } else {
                    "已加载 ${images.size} 张壁纸"
                },
            )
        }
        imageRepository.watchFolders(scope, cfg.folders, cfg.includeSubfolders) {
            val refreshed = imageRepository.scanFolders(_state.value.config.folders, _state.value.config.includeSubfolders)
            queue.updatePool(refreshed)
            _state.update { state ->
                state.copy(
                    totalImageCount = refreshed.size,
                    canGoPrevious = queue.canGoPrevious(),
                )
            }
        }
    }

    private enum class SwitchDirection { NEXT, PREVIOUS }

    private suspend fun performSwitch(direction: SwitchDirection) {
        if (queue.size() == 0) {
            _state.update { it.copy(statusMessage = "没有可用的壁纸，请添加图片目录") }
            return
        }

        val monitors = wallpaperService.getMonitors()
        if (monitors.isEmpty()) {
            _state.update { it.copy(lastError = "未检测到可用显示器") }
            return
        }

        _state.update {
            it.copy(
                monitors = monitors,
                isSwitching = true,
                lastError = null,
                statusMessage = "正在合成壁纸...",
            )
        }

        try {
            wallpaperService.setPositionFill()
            val cfg = _state.value.config
            val assigned = LinkedHashMap<String, Path>()
            val renderedAssignments = mutableListOf<Pair<MonitorInfo, Path>>()

            when {
                direction == SwitchDirection.PREVIOUS -> {
                    val prev = queue.previous()
                    if (prev == null) {
                        _state.update { it.copy(isSwitching = false, canGoPrevious = false) }
                        return
                    }
                    for (monitor in monitors) {
                        renderedAssignments += monitor to renderForMonitor(monitor, prev, cfg.renderParams)
                        assigned[monitor.devicePath] = prev
                    }
                }

                cfg.multiMonitorMode == MultiMonitorMode.SYNCHRONIZED || monitors.size == 1 -> {
                    val next = pickValidNext() ?: run {
                        _state.update { it.copy(isSwitching = false, statusMessage = "图片文件不可用") }
                        return
                    }
                    for (monitor in monitors) {
                        renderedAssignments += monitor to renderForMonitor(monitor, next, cfg.renderParams)
                        assigned[monitor.devicePath] = next
                    }
                }

                else -> {
                    for (monitor in monitors) {
                        val next = pickValidNext() ?: continue
                        renderedAssignments += monitor to renderForMonitor(monitor, next, cfg.renderParams)
                        assigned[monitor.devicePath] = next
                    }
                }
            }

            val applied = if (renderedAssignments.isNotEmpty()) {
                wallpaperService.setWallpapers(renderedAssignments)
            } else {
                false
            }

            val primaryName = assigned.values.firstOrNull()?.fileName?.toString().orEmpty()
            AppLogger.info(
                "Wallpaper switched ($direction, applied=$applied): " +
                    assigned.values.joinToString { it.fileName.toString() },
            )
            _state.update {
                it.copy(
                    currentWallpapers = assigned,
                    isSwitching = false,
                    canGoPrevious = queue.canGoPrevious(),
                    lastError = if (applied) null else "当前桌面环境未能应用壁纸，请查看日志了解详情",
                    statusMessage = when {
                        !applied -> "应用壁纸失败"
                        primaryName.isNotEmpty() -> "当前：$primaryName"
                        else -> "壁纸已更新"
                    },
                )
            }
            schedulePreRender()
        } catch (e: Exception) {
            AppLogger.error("Wallpaper switch failed ($direction)", e)
            _state.update {
                it.copy(
                    isSwitching = false,
                    lastError = "切换壁纸失败: ${e.message}",
                    statusMessage = "切换失败",
                )
            }
        }
    }

    private fun pickValidNext(): Path? {
        val maxAttempts = queue.size().coerceAtLeast(1)
        repeat(maxAttempts) {
            val candidate = queue.next() ?: return null
            if (Files.exists(candidate) && Files.isRegularFile(candidate)) {
                return candidate
            }
        }
        return null
    }

    private suspend fun renderForMonitor(monitor: MonitorInfo, source: Path, params: RenderParams): Path {
        return withContext(Dispatchers.Default) {
            val cacheKey = PreRenderKey(source, monitor.width, monitor.height, params)
            val preRenderedFile = preRendered.remove(cacheKey)
            val targetPath = nextBufferPath(monitor)

            if (preRenderedFile != null && Files.exists(preRenderedFile)) {
                try {
                    Files.move(
                        preRenderedFile,
                        targetPath,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                    targetPath
                } catch (_: Exception) {
                    WallpaperRenderer.renderToFile(source, monitor.width, monitor.height, params, targetPath)
                }
            } else {
                WallpaperRenderer.renderToFile(source, monitor.width, monitor.height, params, targetPath)
            }
        }
    }

    private fun nextBufferPath(monitor: MonitorInfo): Path {
        val useB = bufferSlot.compute(monitor.devicePath) { _, prev -> !(prev ?: false) } ?: false
        val suffix = if (useB) "b" else "a"
        return configStore.cacheDir.resolve("wp_${monitor.idHash}_$suffix.png")
    }

    private fun schedulePreRender() {
        preRenderJob?.cancel()
        val nextSource = queue.peekNext() ?: return
        if (!Files.exists(nextSource)) return
        val monitors = _state.value.monitors
        val params = _state.value.config.renderParams
        if (monitors.isEmpty()) return

        preRenderJob = scope.launch(Dispatchers.Default) {
            // Only pre-render primary monitor (or all in synchronized mode) to keep background work light.
            val targetMonitors = if (_state.value.config.multiMonitorMode == MultiMonitorMode.SYNCHRONIZED) {
                monitors
            } else {
                monitors.take(1)
            }
            for (monitor in targetMonitors) {
                if (!isActive) break
                val key = PreRenderKey(nextSource, monitor.width, monitor.height, params)
                if (preRendered.containsKey(key)) continue
                val prePath = configStore.cacheDir.resolve("prerender_${monitor.idHash}.png")
                runCatching {
                    WallpaperRenderer.renderToFile(nextSource, monitor.width, monitor.height, params, prePath)
                    preRendered[key] = prePath
                }
            }
        }
    }

    private fun restartTimer() {
        timerJob?.cancel()
        val s = _state.value
        if (s.isPaused || !s.config.autoSwitchEnabled) {
            _state.update { it.copy(nextSwitchEpochMs = null) }
            return
        }
        val intervalMs = s.config.intervalMinutes.coerceAtLeast(1) * 60_000L
        timerJob = scope.launch {
            while (isActive) {
                val targetTime = System.currentTimeMillis() + intervalMs
                _state.update { it.copy(nextSwitchEpochMs = targetTime) }
                delay(intervalMs)
                if (!_state.value.isPaused && queue.size() > 0) {
                    switchMutex.withLock {
                        performSwitch(SwitchDirection.NEXT)
                    }
                }
            }
        }
    }

    override fun close() {
        AppLogger.info("WallpaperController.close() called")
        runCatching { configStore.save(_state.value.config.sanitized()) }
        imageRepository.stopWatching()
        timerJob?.cancel()
        preRenderJob?.cancel()
        scope.cancel()
        wallpaperService.close()
    }
}

package com.winwell.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.winwell.config.BackgroundStyle
import com.winwell.config.MultiMonitorMode
import com.winwell.config.RenderParams
import com.winwell.config.ThemeMode
import com.winwell.core.AppBuildInfo
import com.winwell.core.WallpaperController
import com.winwell.core.WinWellState
import com.winwell.platform.DesktopPlatform
import com.winwell.render.WallpaperRenderer
import com.winwell.win32.MonitorInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Color as SkiaColor
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.Surface as SkiaSurface
import top.ntutn.updater.UpdateCheckResult
import top.ntutn.updater.compose.UpdateUiState
import java.awt.KeyboardFocusManager
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.SwingUtilities
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun SettingsWindow(
    visible: Boolean,
    state: WinWellState,
    controller: WallpaperController,
    updater: WinWellUpdaterHandle? = null,
    onCloseRequest: () -> Unit,
) {
    if (!visible) return

    val windowState = rememberWindowState(
        size = DpSize(1080.dp, 700.dp),
        position = WindowPosition(Alignment.Center),
    )
    val windowIconPainter = remember {
        BitmapPainter(WinWellIconPainter.renderAwtImage(256).toComposeImageBitmap())
    }

    Window(
        onCloseRequest = onCloseRequest,
        state = windowState,
        title = "WinWell · 随机壁纸与视觉合成",
        icon = windowIconPainter,
    ) {
        var foreground by remember { mutableStateOf(true) }
        DisposableEffect(window) {
            val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            val listener = PropertyChangeListener {
                SwingUtilities.invokeLater {
                    foreground = generateSequence(manager.activeWindow) { it.owner }.any { it == window }
                }
            }
            manager.addPropertyChangeListener("activeWindow", listener)
            onDispose { manager.removePropertyChangeListener("activeWindow", listener) }
        }

        val isDarkTheme = rememberIsDarkTheme(state.config.themeMode)
        val latestDarkTheme by rememberUpdatedState(isDarkTheme)

        DisposableEffect(window) {
            val applyTitleBarTheme = {
                SwingUtilities.invokeLater {
                    DesktopPlatform.applyWindowTheme(window, latestDarkTheme)
                }
            }
            val windowListener = object : WindowAdapter() {
                override fun windowOpened(e: WindowEvent?) = applyTitleBarTheme()
            }
            window.addWindowListener(windowListener)
            applyTitleBarTheme()
            onDispose { window.removeWindowListener(windowListener) }
        }

        LaunchedEffect(window) {
            window.iconImages = listOf(16, 24, 32, 48, 64, 128, 256).map {
                WinWellIconPainter.renderAwtImage(it)
            }
        }
        LaunchedEffect(window, isDarkTheme) {
            SwingUtilities.invokeLater {
                DesktopPlatform.applyWindowTheme(window, isDarkTheme)
            }
        }
        WinWellTheme(darkTheme = isDarkTheme) {
            SettingsContent(state = state, controller = controller, updater = updater)
            WinWellUpdateHost(updater = updater, foreground = foreground)
        }
    }
}

@Composable
private fun SettingsContent(
    state: WinWellState,
    controller: WallpaperController,
    updater: WinWellUpdaterHandle?,
) {
    val coroutineScope = rememberCoroutineScope()
    var draftParams by remember { mutableStateOf(state.config.renderParams) }
    var selectedMonitorIdx by remember { mutableStateOf(0) }

    LaunchedEffect(state.config.renderParams) {
        draftParams = state.config.renderParams
    }

    val monitors = state.monitors.ifEmpty { listOf(MonitorInfo("default", 0, 0, 0, 1920, 1080)) }
    val selectedMonitor = monitors.getOrElse(selectedMonitorIdx.coerceIn(0, monitors.lastIndex)) { monitors.first() }
    val previewSourcePath = state.currentWallpapers[selectedMonitor.devicePath] ?: state.primaryCurrentImage

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Left control sidebar
            Column(
                modifier = Modifier
                    .width(420.dp)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FoldersSection(
                    folders = state.config.folders,
                    includeSubfolders = state.config.includeSubfolders,
                    totalImages = state.totalImageCount,
                    onAddFolder = {
                        coroutineScope.launch(Dispatchers.IO) {
                            val picked = DesktopPlatform.pickFolderDialog()
                            if (picked != null) {
                                controller.addFolder(picked.toString())
                            }
                        }
                    },
                    onRemoveFolder = controller::removeFolder,
                    onToggleSubfolders = controller::setIncludeSubfolders,
                )

                RenderParamsSection(
                    params = draftParams,
                    hasUnsavedChanges = draftParams != state.config.renderParams,
                    onChange = { updated ->
                        draftParams = updated
                        controller.updateRenderParams(updated, applyImmediately = false)
                    },
                    onReset = {
                        val defaults = RenderParams()
                        draftParams = defaults
                        controller.updateRenderParams(defaults, applyImmediately = true)
                    },
                    onApplyToDesktop = {
                        controller.updateRenderParams(draftParams, applyImmediately = true)
                    },
                )

                ScheduleAndSystemSection(
                    intervalMinutes = state.config.intervalMinutes,
                    multiMonitorMode = state.config.multiMonitorMode,
                    monitorCount = monitors.size,
                    themeMode = state.config.themeMode,
                    launchAtStartup = state.config.launchAtStartup,
                    onIntervalChange = controller::setIntervalMinutes,
                    onMultiMonitorModeChange = controller::setMultiMonitorMode,
                    onThemeModeChange = controller::setThemeMode,
                    onStartupChange = controller::setLaunchAtStartup,
                )

                AppUpdateSection(updater = updater)
            }

            // Right live preview & quick controls panel
            PreviewAndControlPane(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                state = state,
                monitors = monitors,
                selectedMonitorIndex = selectedMonitorIdx.coerceIn(0, monitors.lastIndex),
                onSelectMonitor = { selectedMonitorIdx = it },
                previewSourcePath = previewSourcePath,
                previewMonitor = selectedMonitor,
                renderParams = draftParams,
                onPrevious = controller::previousWallpaper,
                onNext = controller::nextWallpaper,
                onTogglePause = controller::togglePause,
                onOpenInExplorer = controller::openCurrentInExplorer,
                onApplyEffect = { controller.updateRenderParams(draftParams, applyImmediately = true) },
            )
        }
    }
}

@Composable
private fun WinWellFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    leadingIcon: @Composable (() -> Unit)? = null,
) {
    // Material 3's default FilterChip combines a transparent unselected container with a 1.dp hover
    // shadowElevation, which causes Skia's opaque-occluder shadow cutout to bleed through on light cards.
    // Disable chip shadow elevation and use an opaque container color so hover only draws a clean state layer.
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        leadingIcon = leadingIcon,
        elevation = null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = MaterialTheme.colorScheme.surface,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            iconColor = MaterialTheme.colorScheme.primary,
            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
            selectedLeadingIconColor = MaterialTheme.colorScheme.primary,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.75f),
            selectedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        ),
    )
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun FoldersSection(
    folders: List<String>,
    includeSubfolders: Boolean,
    totalImages: Int,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onToggleSubfolders: (Boolean) -> Unit,
) {
    SectionCard(
        title = "壁纸目录",
        subtitle = if (folders.isEmpty()) "支持 JPG / PNG / WebP / BMP" else "已扫描 $totalImages 张可用壁纸",
    ) {
        if (folders.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(12.dp),
            ) {
                Text(
                    text = "尚未添加壁纸文件夹，点击下方按钮选择图片目录即可开始。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (folder in folders) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = folder,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onRemoveFolder(folder) },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "移除目录",
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalButton(onClick = onAddFolder) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加文件夹")
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "包含子目录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = includeSubfolders,
                    onCheckedChange = onToggleSubfolders,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenderParamsSection(
    params: RenderParams,
    hasUnsavedChanges: Boolean,
    onChange: (RenderParams) -> Unit,
    onReset: () -> Unit,
    onApplyToDesktop: () -> Unit,
) {
    SectionCard(
        title = "视觉合成效果",
        subtitle = "选择背景效果并拖动滑块实时预览，点击「应用到桌面」立即更新",
    ) {
        Text(
            text = "背景效果",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (style in BackgroundStyle.entries) {
                WinWellFilterChip(
                    selected = params.backgroundStyle == style,
                    onClick = {
                        if (params.backgroundStyle != style) {
                            onChange(params.copy(backgroundStyle = style))
                        }
                    },
                    label = { Text(style.displayLabel()) },
                )
            }
        }
        Text(
            text = params.backgroundStyle.description(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (params.backgroundStyle == BackgroundStyle.BLURRED_PHOTO) {
            ParamSlider(
                label = "背景模糊强度",
                valueText = "${params.blurSigma.roundToInt()}",
                value = params.blurSigma,
                valueRange = 0f..120f,
                onValueChange = { onChange(params.copy(blurSigma = it)) },
            )

            ParamSlider(
                label = "背景压暗程度",
                valueText = "${(params.backgroundDarken * 100).roundToInt()}%",
                value = params.backgroundDarken,
                valueRange = 0f..0.75f,
                onValueChange = { onChange(params.copy(backgroundDarken = it)) },
            )
        }

        ParamSlider(
            label = "主图四周留白",
            valueText = "${params.foregroundPaddingPercent.roundToInt()}%",
            value = params.foregroundPaddingPercent,
            valueRange = 0f..12f,
            onValueChange = { onChange(params.copy(foregroundPaddingPercent = it)) },
        )

        ParamSlider(
            label = "主图圆角",
            valueText = "${params.foregroundCornerRadius.roundToInt()} px",
            value = params.foregroundCornerRadius,
            valueRange = 0f..36f,
            onValueChange = { onChange(params.copy(foregroundCornerRadius = it)) },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "主图柔和投影",
                style = MaterialTheme.typography.bodyMedium,
            )
            Switch(
                checked = params.enableDropShadow,
                onCheckedChange = { onChange(params.copy(enableDropShadow = it)) },
            )
        }

        if (params.enableDropShadow) {
            ParamSlider(
                label = "投影浓度",
                valueText = "${(params.shadowOpacity * 100).roundToInt()}%",
                value = params.shadowOpacity,
                valueRange = 0.05f..0.85f,
                onValueChange = { onChange(params.copy(shadowOpacity = it)) },
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onReset) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("恢复默认")
            }

            Button(onClick = onApplyToDesktop) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (hasUnsavedChanges) "应用新效果到桌面" else "立即应用到桌面")
            }
        }
    }
}

private fun BackgroundStyle.displayLabel(): String = when (this) {
    BackgroundStyle.BLURRED_PHOTO -> "模糊铺底"
    BackgroundStyle.LOW_POLY -> "低多边形拼贴"
}

private fun BackgroundStyle.description(): String = when (this) {
    BackgroundStyle.BLURRED_PHOTO -> "同图等比铺满并高斯模糊压暗，保留原图氛围的经典铺底。"
    BackgroundStyle.LOW_POLY -> "按照片主色生成低多边形三角形拼贴色块。"
}

@Composable
private fun ParamSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.height(26.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleAndSystemSection(
    intervalMinutes: Int,
    multiMonitorMode: MultiMonitorMode,
    monitorCount: Int,
    themeMode: ThemeMode,
    launchAtStartup: Boolean,
    onIntervalChange: (Int) -> Unit,
    onMultiMonitorModeChange: (MultiMonitorMode) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onStartupChange: (Boolean) -> Unit,
) {
    val presets = listOf(5, 15, 30, 60, 120)

    SectionCard(
        title = "切换频率与系统设置",
        subtitle = "检测到 $monitorCount 块显示器",
    ) {
        Text(
            text = "自动切换间隔",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (mins in presets) {
                val label = if (mins >= 60) "${mins / 60} 小时" else "$mins 分钟"
                WinWellFilterChip(
                    selected = intervalMinutes == mins,
                    onClick = { onIntervalChange(mins) },
                    label = { Text(label) },
                )
            }
        }

        if (monitorCount > 1) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
            Text(
                text = "多显示器策略",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WinWellFilterChip(
                    selected = multiMonitorMode == MultiMonitorMode.INDEPENDENT,
                    onClick = { onMultiMonitorModeChange(MultiMonitorMode.INDEPENDENT) },
                    label = { Text("每屏独立不同图") },
                )
                WinWellFilterChip(
                    selected = multiMonitorMode == MultiMonitorMode.SYNCHRONIZED,
                    onClick = { onMultiMonitorModeChange(MultiMonitorMode.SYNCHRONIZED) },
                    label = { Text("多屏同步同一原图") },
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
        Text(
            text = "外观主题",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val themeOptions = listOf(
                Triple(ThemeMode.SYSTEM, "跟随系统", Icons.Rounded.BrightnessAuto),
                Triple(ThemeMode.LIGHT, "浅色", Icons.Rounded.LightMode),
                Triple(ThemeMode.DARK, "深色", Icons.Rounded.DarkMode),
            )
            for ((mode, label, icon) in themeOptions) {
                WinWellFilterChip(
                    selected = themeMode == mode,
                    onClick = { onThemeModeChange(mode) },
                    leadingIcon = {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(label) },
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("开机自动启动", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "启动后自动常驻系统托盘",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = launchAtStartup,
                onCheckedChange = onStartupChange,
            )
        }
    }
}

@Composable
private fun AppUpdateSection(
    updater: WinWellUpdaterHandle?,
) {
    val buildInfo = updater?.buildInfo ?: AppBuildInfo.current
    val updateState by updater?.controller?.state?.collectAsState()
        ?: remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }
    val lastResult by updater?.controller?.lastResult?.collectAsState()
        ?: remember { mutableStateOf<UpdateCheckResult?>(null) }

    val statusText = when {
        updater == null -> "当前平台不支持自动更新"
        updateState is UpdateUiState.Checking -> "正在检查更新…"
        updateState is UpdateUiState.Available -> "发现新版本，点击检查更新查看详情"
        lastResult is UpdateCheckResult.UpToDate -> "当前已是最新版本"
        else -> "更新源：${buildInfo.updaterBaseUrl.removePrefix("https://")}"
    }

    SectionCard(
        title = "应用更新",
        subtitle = "当前版本 v${buildInfo.versionName} (${buildInfo.versionCode})",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(
                onClick = { updater?.checkManual() },
                enabled = updater != null && updateState !is UpdateUiState.Checking,
            ) {
                Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (updateState is UpdateUiState.Checking) "检查中…" else "检查更新")
            }
        }
    }
}

@Composable
private fun PreviewAndControlPane(
    modifier: Modifier,
    state: WinWellState,
    monitors: List<MonitorInfo>,
    selectedMonitorIndex: Int,
    onSelectMonitor: (Int) -> Unit,
    previewSourcePath: Path?,
    previewMonitor: MonitorInfo,
    renderParams: RenderParams,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onTogglePause: () -> Unit,
    onOpenInExplorer: () -> Unit,
    onApplyEffect: () -> Unit,
) {
    // Keep a decoded preview-sized source Skia image in memory so dragging sliders feels instantaneous.
    var cachedSource by remember { mutableStateOf<Pair<Path?, SkiaImage>?>(null) }
    var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { cachedSource?.second?.close() }
        }
    }

    LaunchedEffect(previewSourcePath) {
        val loaded = withContext(Dispatchers.IO) {
            if (previewSourcePath != null && Files.exists(previewSourcePath)) {
                runCatching { WallpaperRenderer.loadOrientedImage(previewSourcePath) }.getOrNull()
            } else {
                null
            }
        } ?: createSamplePortraitSkiaImage()

        val previous = cachedSource?.second
        cachedSource = previewSourcePath to loaded
        runCatching { previous?.close() }
    }

    LaunchedEffect(cachedSource, renderParams, previewMonitor.width, previewMonitor.height) {
        val src = cachedSource?.second ?: return@LaunchedEffect
        // Slight debounce only to coalesce high-frequency slider drags while keeping 30fps+ feel
        delay(25)
        val aspect = previewMonitor.width.toFloat() / max(1, previewMonitor.height).toFloat()
        val previewW = if (aspect >= 1f) 768 else (512 * aspect).roundToInt().coerceAtLeast(240)
        val previewH = if (aspect >= 1f) (768 / aspect).roundToInt().coerceAtLeast(240) else 512

        val bitmap = withContext(Dispatchers.Default) {
            runCatching {
                WallpaperRenderer.render(src, previewW, previewH, renderParams).use { rendered ->
                    rendered.toComposeImageBitmap()
                }
            }.getOrNull()
        }
        if (bitmap != null) {
            previewBitmap = bitmap
        }
    }

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top bar: monitor switcher + status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    monitors.forEachIndexed { idx, mon ->
                        WinWellFilterChip(
                            selected = idx == selectedMonitorIndex,
                            onClick = { onSelectMonitor(idx) },
                            label = { Text(mon.displayLabel) },
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.isSwitching) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                    Text(
                        text = state.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Live preview canvas
            val extendedColors = LocalWinWellColors.current
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(extendedColors.previewCanvasBackground)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = previewBitmap
                val monitorAspect = (previewMonitor.width.toFloat() / max(1, previewMonitor.height).toFloat())
                    .coerceIn(0.4f, 3.2f)

                if (bmp != null) {
                    Box(
                        modifier = Modifier
                            .aspectRatio(monitorAspect)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, extendedColors.previewFrameBorder, RoundedCornerShape(8.dp)),
                    ) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "壁纸效果实时预览",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    CircularProgressIndicator()
                }

                if (previewSourcePath == null) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = extendedColors.previewBadgeContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    ) {
                        Text(
                            text = "示例竖图预览 · 添加壁纸目录后将展示真实壁纸",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Error banner if any
            val error = state.lastError
            if (error != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // Bottom playback & file bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = previewSourcePath?.fileName?.toString() ?: "未选择壁纸",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (previewSourcePath != null) {
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = onOpenInExplorer,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = "在${DesktopPlatform.fileManagerLabel}中查看原图",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onPrevious,
                        enabled = state.canGoPrevious && !state.isSwitching,
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("上一张")
                    }

                    FilledTonalButton(onClick = onTogglePause) {
                        Icon(
                            imageVector = if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (state.isPaused) "继续" else "暂停")
                    }

                    Button(
                        onClick = onNext,
                        enabled = state.totalImageCount > 0 && !state.isSwitching,
                    ) {
                        Text("下一张")
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

/**
 * Generates a colorful portrait sample illustration (900x1400) so users can immediately preview
 * the blurred-backdrop + centered-fit + shadow effect even before adding a wallpaper folder.
 */
private fun createSamplePortraitSkiaImage(): SkiaImage {
    val w = 900
    val h = 1400
    return SkiaSurface.makeRasterN32Premul(w, h).use { surf ->
        val canvas = surf.canvas
        // Smooth twilight sky gradient drawn with interpolated bands
        val stops = arrayOf(
            intArrayOf(28, 37, 89),
            intArrayOf(122, 62, 138),
            intArrayOf(238, 128, 102),
            intArrayOf(252, 209, 138),
        )
        val bands = 80
        val bandH = h.toFloat() / bands
        SkiaPaint().use { skyPaint ->
            for (i in 0 until bands) {
                val t = i.toFloat() / (bands - 1) * (stops.size - 1)
                val idx = t.toInt().coerceIn(0, stops.size - 2)
                val frac = t - idx
                val c0 = stops[idx]
                val c1 = stops[idx + 1]
                val r = (c0[0] + (c1[0] - c0[0]) * frac).roundToInt()
                val g = (c0[1] + (c1[1] - c0[1]) * frac).roundToInt()
                val b = (c0[2] + (c1[2] - c0[2]) * frac).roundToInt()
                skyPaint.color = SkiaColor.makeRGB(r, g, b)
                canvas.drawRect(SkiaRect.makeXYWH(0f, i * bandH, w.toFloat(), bandH + 1f), skyPaint)
            }
        }
        // Sun glow
        SkiaPaint().use { sunPaint ->
            sunPaint.isAntiAlias = true
            sunPaint.color = SkiaColor.makeARGB(230, 255, 240, 200)
            canvas.drawCircle(w * 0.56f, h * 0.42f, 130f, sunPaint)
        }
        // Layered silhouettes
        SkiaPaint().use { m1 ->
            m1.isAntiAlias = true
            m1.color = SkiaColor.makeRGB(48, 36, 74)
            canvas.drawOval(SkiaRect.makeXYWH(-180f, h * 0.62f, w * 1.1f, h * 0.5f), m1)
        }
        SkiaPaint().use { m2 ->
            m2.isAntiAlias = true
            m2.color = SkiaColor.makeRGB(22, 24, 44)
            canvas.drawOval(SkiaRect.makeXYWH(w * 0.25f, h * 0.70f, w * 1.1f, h * 0.5f), m2)
        }
        surf.makeImageSnapshot()
    }
}

package com.winwell.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.rememberTrayState
import com.winwell.core.WinWellState

@Composable
fun ApplicationScope.WinWellTray(
    state: WinWellState,
    onOpenSettings: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onTogglePause: () -> Unit,
    onOpenCurrentInExplorer: () -> Unit,
    onExit: () -> Unit,
) {
    val trayState = rememberTrayState()
    val tooltip = buildString {
        append("WinWell 随机壁纸")
        val name = state.primaryCurrentImage?.fileName?.toString()
        if (!name.isNullOrBlank()) {
            append(" - ")
            append(name)
        }
    }

    Tray(
        state = trayState,
        icon = WinWellIconPainter,
        tooltip = tooltip,
        onAction = onOpenSettings,
    ) {
        Item(text = "打开设置与预览", onClick = onOpenSettings)
        Separator()
        Item(
            text = "下一张壁纸",
            enabled = state.totalImageCount > 0 && !state.isSwitching,
            onClick = onNext,
        )
        Item(
            text = "上一张壁纸",
            enabled = state.canGoPrevious && !state.isSwitching,
            onClick = onPrevious,
        )
        Item(
            text = if (state.isPaused) "继续自动切换" else "暂停自动切换",
            onClick = onTogglePause,
        )
        Separator()
        Item(
            text = "在资源管理器中查看当前原图",
            enabled = state.primaryCurrentImage != null,
            onClick = onOpenCurrentInExplorer,
        )
        Separator()
        Item(text = "退出 WinWell", onClick = onExit)
    }
}

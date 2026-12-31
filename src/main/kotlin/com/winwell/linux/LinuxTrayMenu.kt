package com.winwell.linux

import com.winwell.win32.TrayMenuEntry
import java.awt.Color
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BorderFactory
import javax.swing.JDialog
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.JSeparator
import javax.swing.SwingUtilities
import javax.swing.event.PopupMenuEvent
import javax.swing.event.PopupMenuListener

/**
 * Displays a theme-aware Swing JPopupMenu at the current pointer position on Linux desktops.
 * Avoids legacy AWT PopupMenu X11/Motif font issues (CJK tofu boxes) and clamps cleanly to screen bounds.
 */
object LinuxTrayMenu {
    private val menuOpen = AtomicBoolean(false)

    @Volatile
    private var activeCleanup: (() -> Unit)? = null

    private data class MenuPalette(
        val bg: Color,
        val hoverBg: Color,
        val fg: Color,
        val disabledFg: Color,
        val border: Color,
        val separator: Color,
    )

    private val darkPalette = MenuPalette(
        bg = Color(0x1B, 0x20, 0x2A),
        hoverBg = Color(0x28, 0x35, 0x48),
        fg = Color(0xE7, 0xEC, 0xF3),
        disabledFg = Color(0x6E, 0x7A, 0x8D),
        border = Color(0x32, 0x3C, 0x4E),
        separator = Color(0x2D, 0x35, 0x45),
    )

    private val lightPalette = MenuPalette(
        bg = Color(0xFF, 0xFF, 0xFF),
        hoverBg = Color(0xE1, 0xEC, 0xF8),
        fg = Color(0x13, 0x1B, 0x26),
        disabledFg = Color(0x8A, 0x98, 0xAB),
        border = Color(0xCB, 0xD6, 0xE5),
        separator = Color(0xDC, 0xE4, 0xEF),
    )

    fun showPopupMenu(
        entries: List<TrayMenuEntry>,
        anchorPoint: Point? = null,
        darkTheme: Boolean = true,
    ) {
        if (!menuOpen.compareAndSet(false, true)) {
            // Clicking tray again while menu is visible toggles it closed cleanly
            SwingUtilities.invokeLater { activeCleanup?.invoke() }
            return
        }

        val palette = if (darkTheme) darkPalette else lightPalette

        SwingUtilities.invokeLater {
            val pointer = anchorPoint ?: runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull() ?: Point(200, 200)
            val hostDialog = JDialog(null as Window?).apply {
                isUndecorated = true
                isAlwaysOnTop = true
                type = Window.Type.UTILITY
                setSize(1, 1)
                setLocation(pointer.x, pointer.y)
            }

            var cleanedUp = false
            fun cleanup() {
                if (cleanedUp) return
                cleanedUp = true
                activeCleanup = null
                runCatching { hostDialog.isVisible = false }
                runCatching { hostDialog.dispose() }
                menuOpen.set(false)
            }
            activeCleanup = ::cleanup

            val popup = JPopupMenu().apply {
                background = palette.bg
                border = BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(palette.border, 1),
                    BorderFactory.createEmptyBorder(4, 0, 4, 0),
                )
            }

            val menuFont = Font(Font.SANS_SERIF, Font.PLAIN, 13)
            for (entry in entries) {
                when (entry) {
                    is TrayMenuEntry.Separator -> {
                        val sep = JSeparator().apply {
                            foreground = palette.separator
                            background = palette.bg
                        }
                        popup.add(sep)
                    }
                    is TrayMenuEntry.Action -> {
                        val item = JMenuItem(entry.label).apply {
                            font = menuFont
                            isEnabled = entry.enabled
                            isOpaque = true
                            background = palette.bg
                            foreground = if (entry.enabled) palette.fg else palette.disabledFg
                            border = BorderFactory.createEmptyBorder(6, 14, 6, 18)
                            addMouseListener(
                                object : MouseAdapter() {
                                    override fun mouseEntered(e: MouseEvent) {
                                        if (isEnabled) background = palette.hoverBg
                                    }

                                    override fun mouseExited(e: MouseEvent) {
                                        background = palette.bg
                                    }
                                },
                            )
                            addActionListener {
                                cleanup()
                                runCatching { entry.onClick() }
                            }
                        }
                        popup.add(item)
                    }
                }
            }

            popup.addPopupMenuListener(
                object : PopupMenuListener {
                    override fun popupMenuWillBecomeVisible(e: PopupMenuEvent?) = Unit
                    override fun popupMenuWillBecomeInvisible(e: PopupMenuEvent?) {
                        SwingUtilities.invokeLater { cleanup() }
                    }
                    override fun popupMenuCanceled(e: PopupMenuEvent?) {
                        SwingUtilities.invokeLater { cleanup() }
                    }
                },
            )

            hostDialog.addWindowFocusListener(
                object : WindowFocusListener {
                    override fun windowGainedFocus(e: WindowEvent?) = Unit
                    override fun windowLostFocus(e: WindowEvent?) {
                        popup.isVisible = false
                        cleanup()
                    }
                },
            )

            val prefSize = popup.preferredSize
            val screenBounds = screenBoundsContaining(pointer)
            val clampedX = pointer.x.coerceIn(
                screenBounds.x + 4,
                (screenBounds.x + screenBounds.width - prefSize.width - 4).coerceAtLeast(screenBounds.x + 4),
            )
            // Prefer opening upward above a bottom taskbar when near the bottom edge
            val openAbove = pointer.y + prefSize.height > screenBounds.y + screenBounds.height - 4
            val rawY = if (openAbove) pointer.y - prefSize.height else pointer.y
            val clampedY = rawY.coerceIn(
                screenBounds.y + 4,
                (screenBounds.y + screenBounds.height - prefSize.height - 4).coerceAtLeast(screenBounds.y + 4),
            )

            hostDialog.setLocation(clampedX, clampedY)
            hostDialog.isVisible = true
            hostDialog.toFront()
            hostDialog.requestFocus()
            popup.show(hostDialog, 0, 0)
        }
    }

    private fun screenBoundsContaining(point: Point): Rectangle {
        return runCatching {
            val ge = GraphicsEnvironment.getLocalGraphicsEnvironment()
            for (device in ge.screenDevices) {
                val bounds = device.defaultConfiguration.bounds
                if (bounds.contains(point)) return bounds
            }
            ge.defaultScreenDevice.defaultConfiguration.bounds
        }.getOrElse {
            Rectangle(0, 0, 1920, 1080)
        }
    }
}

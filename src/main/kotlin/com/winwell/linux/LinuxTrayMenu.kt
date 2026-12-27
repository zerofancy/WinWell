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
 * Displays a dark-styled Swing JPopupMenu at the current pointer position on Linux desktops.
 * Avoids legacy AWT PopupMenu X11/Motif font issues (CJK tofu boxes) and clamps cleanly to screen bounds.
 */
object LinuxTrayMenu {
    private val menuOpen = AtomicBoolean(false)

    @Volatile
    private var activeCleanup: (() -> Unit)? = null

    private val bgColor = Color(0x1B, 0x20, 0x2A)
    private val hoverBgColor = Color(0x28, 0x35, 0x48)
    private val fgColor = Color(0xE7, 0xEC, 0xF3)
    private val disabledFgColor = Color(0x6E, 0x7A, 0x8D)
    private val borderColor = Color(0x32, 0x3C, 0x4E)
    private val separatorColor = Color(0x2D, 0x35, 0x45)

    fun showPopupMenu(entries: List<TrayMenuEntry>, anchorPoint: Point? = null) {
        if (!menuOpen.compareAndSet(false, true)) {
            // Clicking tray again while menu is visible toggles it closed cleanly
            SwingUtilities.invokeLater { activeCleanup?.invoke() }
            return
        }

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
                background = bgColor
                border = BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(borderColor, 1),
                    BorderFactory.createEmptyBorder(4, 0, 4, 0),
                )
            }

            val menuFont = Font(Font.SANS_SERIF, Font.PLAIN, 13)
            for (entry in entries) {
                when (entry) {
                    is TrayMenuEntry.Separator -> {
                        val sep = JSeparator().apply {
                            foreground = separatorColor
                            background = bgColor
                        }
                        popup.add(sep)
                    }
                    is TrayMenuEntry.Action -> {
                        val item = JMenuItem(entry.label).apply {
                            font = menuFont
                            isEnabled = entry.enabled
                            isOpaque = true
                            background = bgColor
                            foreground = if (entry.enabled) fgColor else disabledFgColor
                            border = BorderFactory.createEmptyBorder(6, 14, 6, 18)
                            addMouseListener(
                                object : MouseAdapter() {
                                    override fun mouseEntered(e: MouseEvent) {
                                        if (isEnabled) background = hoverBgColor
                                    }

                                    override fun mouseExited(e: MouseEvent) {
                                        background = bgColor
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

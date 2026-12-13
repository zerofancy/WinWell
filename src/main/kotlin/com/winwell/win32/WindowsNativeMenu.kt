package com.winwell.win32

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.BaseTSD
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

sealed interface TrayMenuEntry {
    data class Action(
        val label: String,
        val enabled: Boolean = true,
        val onClick: () -> Unit,
    ) : TrayMenuEntry

    data object Separator : TrayMenuEntry
}

/**
 * Displays a genuine Windows native UTF-16 popup menu (CreatePopupMenu + AppendMenuW + TrackPopupMenuEx)
 * at the current physical cursor position. Completely avoids Java AWT PopupMenu CJK tofu-box issues
 * and HiDPI coordinate mismatches on Windows 10/11.
 */
object WindowsNativeMenu {
    private val menuOpen = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "WinWell-NativeMenu").apply { isDaemon = true }
    }

    private interface User32Menu : StdCallLibrary {
        fun CreatePopupMenu(): WinDef.HMENU?
        fun AppendMenuW(
            hMenu: WinDef.HMENU,
            uFlags: Int,
            uIDNewItem: BaseTSD.ULONG_PTR,
            lpNewItem: WString?,
        ): Boolean

        fun TrackPopupMenuEx(
            hMenu: WinDef.HMENU,
            uFlags: Int,
            x: Int,
            y: Int,
            hWnd: WinDef.HWND,
            lptpm: Pointer?,
        ): Int

        fun DestroyMenu(hMenu: WinDef.HMENU): Boolean

        companion object {
            val INSTANCE: User32Menu = Native.load("user32", User32Menu::class.java, W32APIOptions.UNICODE_OPTIONS)
        }
    }

    private const val MF_ENABLED = 0x0000
    private const val MF_GRAYED = 0x0001
    private const val MF_DISABLED = 0x0002
    private const val MF_STRING = 0x0000
    private const val MF_SEPARATOR = 0x0800

    private const val TPM_LEFTALIGN = 0x0000
    private const val TPM_RIGHTBUTTON = 0x0002
    private const val TPM_BOTTOMALIGN = 0x0020
    private const val TPM_NONOTIFY = 0x0080
    private const val TPM_RETURNCMD = 0x0100

    private const val WM_NULL = 0x0000
    private const val WS_EX_TOOLWINDOW = 0x00000080

    fun showPopupMenu(entries: List<TrayMenuEntry>) {
        if (!menuOpen.compareAndSet(false, true)) return
        executor.execute {
            var chosenAction: (() -> Unit)? = null
            try {
                val hMenu = User32Menu.INSTANCE.CreatePopupMenu() ?: return@execute
                val actionsById = HashMap<Int, () -> Unit>()
                var nextId = 1001

                try {
                    for (entry in entries) {
                        when (entry) {
                            is TrayMenuEntry.Separator -> {
                                User32Menu.INSTANCE.AppendMenuW(
                                    hMenu,
                                    MF_SEPARATOR,
                                    BaseTSD.ULONG_PTR(0),
                                    null,
                                )
                            }

                            is TrayMenuEntry.Action -> {
                                val id = nextId++
                                val flags = MF_STRING or if (entry.enabled) MF_ENABLED else (MF_GRAYED or MF_DISABLED)
                                User32Menu.INSTANCE.AppendMenuW(
                                    hMenu,
                                    flags,
                                    BaseTSD.ULONG_PTR(id.toLong()),
                                    WString(entry.label),
                                )
                                if (entry.enabled) {
                                    actionsById[id] = entry.onClick
                                }
                            }
                        }
                    }

                    val hwnd = User32.INSTANCE.CreateWindowEx(
                        WS_EX_TOOLWINDOW,
                        "STATIC",
                        "WinWellTrayMenuHost",
                        WinUser.WS_POPUP,
                        0,
                        0,
                        0,
                        0,
                        null,
                        null,
                        null,
                        null,
                    ) ?: return@execute

                    try {
                        val cursor = WinDef.POINT()
                        User32.INSTANCE.GetCursorPos(cursor)

                        // Per MSDN TrackPopupMenu docs: must set foreground before showing and post WM_NULL after
                        // so clicking outside the menu always dismisses it cleanly.
                        User32.INSTANCE.SetForegroundWindow(hwnd)
                        val selectedId = User32Menu.INSTANCE.TrackPopupMenuEx(
                            hMenu,
                            TPM_LEFTALIGN or TPM_BOTTOMALIGN or TPM_RIGHTBUTTON or TPM_NONOTIFY or TPM_RETURNCMD,
                            cursor.x,
                            cursor.y,
                            hwnd,
                            null,
                        )
                        User32.INSTANCE.PostMessage(hwnd, WM_NULL, WinDef.WPARAM(0), WinDef.LPARAM(0))
                        if (selectedId != 0) {
                            chosenAction = actionsById[selectedId]
                        }
                    } finally {
                        User32.INSTANCE.DestroyWindow(hwnd)
                    }
                } finally {
                    User32Menu.INSTANCE.DestroyMenu(hMenu)
                }
            } catch (e: Exception) {
                System.err.println("[WinWell] Native tray menu error: ${e.message}")
            } finally {
                menuOpen.set(false)
            }

            chosenAction?.let { action ->
                runCatching { action() }
            }
        }
    }
}

package com.winwell.win32

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window
import java.io.Closeable
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import javax.swing.JFileChooser
import javax.swing.UIManager

object WindowsPlatform {
    private const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val PERSONALIZE_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
    private const val APPS_USE_LIGHT_THEME = "AppsUseLightTheme"
    private const val APP_NAME = "WinWell"
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1 = 19

    private interface Dwmapi : StdCallLibrary {
        fun DwmSetWindowAttribute(
            hwnd: WinDef.HWND,
            dwAttribute: Int,
            pvAttribute: Pointer,
            cbAttribute: Int,
        ): WinNT.HRESULT

        companion object {
            val INSTANCE: Dwmapi by lazy { Native.load("dwmapi", Dwmapi::class.java) }
        }
    }

    private val CLSID_FILE_OPEN_DIALOG = Guid.CLSID("{DC1C5A9C-E88A-4dde-A5A1-60F82A20AEF7}")
    private val IID_IFILE_OPEN_DIALOG = Guid.IID("{d57c7288-d4ad-4768-be02-9d969532d960}")
    private const val FOS_PICKFOLDERS = 0x00000020
    private const val FOS_FORCEFILESYSTEM = 0x00000040
    private const val FOS_PATHMUSTEXIST = 0x00000800
    private const val SIGDN_FILESYSPATH = 0x80058000.toInt()
    private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()

    fun openInExplorer(path: Path): Boolean {
        val abs = path.toAbsolutePath()
        if (!Files.exists(abs)) return false
        return runCatching {
            if (Files.isDirectory(abs)) {
                ProcessBuilder("explorer.exe", abs.toString()).start()
            } else {
                ProcessBuilder("explorer.exe", "/select,$abs").start()
            }
            true
        }.getOrDefault(false)
    }

    fun isStartupEnabled(): Boolean = runCatching {
        Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, APP_NAME)
    }.getOrDefault(false)

    /**
     * Reads Windows 10/11 AppsUseLightTheme registry DWORD (0 = dark, 1 = light).
     */
    fun isSystemDarkTheme(): Boolean? = runCatching {
        if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, PERSONALIZE_KEY, APPS_USE_LIGHT_THEME)) {
            return@runCatching null
        }
        Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, PERSONALIZE_KEY, APPS_USE_LIGHT_THEME) == 0
    }.getOrNull()

    /**
     * Syncs the native Windows 10/11 window title bar dark/light chrome with the active app theme.
     */
    fun applyWindowTitleBarTheme(window: Window, dark: Boolean) {
        if (!window.isDisplayable) return
        runCatching {
            val hwndPtr = Native.getWindowPointer(window) ?: return
            val hwnd = WinDef.HWND(hwndPtr)
            val flag = IntByReference(if (dark) 1 else 0)
            val hr = Dwmapi.INSTANCE.DwmSetWindowAttribute(
                hwnd,
                DWMWA_USE_IMMERSIVE_DARK_MODE,
                flag.pointer,
                4,
            )
            if (COMUtils.FAILED(hr)) {
                Dwmapi.INSTANCE.DwmSetWindowAttribute(
                    hwnd,
                    DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1,
                    flag.pointer,
                    4,
                )
            }
            User32.INSTANCE.SetWindowPos(
                hwnd,
                null,
                0,
                0,
                0,
                0,
                WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE or WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE or WinUser.SWP_FRAMECHANGED,
            )
        }
    }

    /**
     * Enables or disables Windows startup registration under HKCU\...\Run.
     * Returns true if the registry operation succeeded.
     */
    fun setStartupEnabled(enabled: Boolean): Boolean = runCatching {
        if (enabled) {
            val command = resolveStartupCommand() ?: return false
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, APP_NAME, command)
            true
        } else {
            if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, APP_NAME)) {
                Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, APP_NAME)
            }
            true
        }
    }.getOrDefault(false)

    private fun resolveStartupCommand(): String? {
        val exePath = ProcessHandle.current().info().command().orElse(null) ?: return null
        val lower = exePath.lowercase()
        // When packaged via Compose jpackage, the process executable is WinWell.exe
        if (lower.endsWith("winwell.exe")) {
            return "\"$exePath\""
        }
        // Fallback for running from a fat jar or dev launcher
        val classpath = System.getProperty("java.class.path")
        if (!classpath.isNullOrBlank()) {
            val javaw = exePath.replace("java.exe", "javaw.exe", ignoreCase = true)
            val targetExe = if (Files.exists(Paths.get(javaw))) javaw else exePath
            return "\"$targetExe\" -cp \"$classpath\" com.winwell.MainKt"
        }
        return "\"$exePath\""
    }

    /**
     * Opens the native Windows 11 Explorer folder picker via IFileOpenDialog (COM),
     * falling back to a Windows-styled JFileChooser if COM fails.
     */
    fun pickFolderDialog(title: String = "选择壁纸文件夹", initialDir: Path? = null): Path? {
        val nativeResult = runCatching { pickFolderNativeCom(title) }
        if (nativeResult.isSuccess) {
            return nativeResult.getOrNull()
        }
        return pickFolderSwingFallback(title, initialDir)
    }

    private fun pickFolderNativeCom(title: String): Path? {
        var didInit = false
        val hrInit = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_APARTMENTTHREADED)
        if (COMUtils.SUCCEEDED(hrInit)) {
            didInit = true
        } else if (hrInit.toInt() != RPC_E_CHANGED_MODE) {
            error("CoInitializeEx failed: ${hrInit.toInt()}")
        }

        try {
            val ppv = PointerByReference()
            val hrCreate = Ole32.INSTANCE.CoCreateInstance(
                CLSID_FILE_OPEN_DIALOG,
                null,
                WTypes.CLSCTX_ALL,
                IID_IFILE_OPEN_DIALOG,
                ppv,
            )
            if (COMUtils.FAILED(hrCreate) || ppv.value == null) {
                error("CoCreateInstance(IFileOpenDialog) failed: ${hrCreate.toInt()}")
            }

            val dialog = IFileOpenDialog(ppv.value)
            try {
                val optionsRef = IntByReference()
                if (COMUtils.SUCCEEDED(dialog.getOptions(optionsRef))) {
                    dialog.setOptions(
                        optionsRef.value or FOS_PICKFOLDERS or FOS_FORCEFILESYSTEM or FOS_PATHMUSTEXIST,
                    )
                }
                dialog.setTitle(title)

                val hrShow = dialog.show(null)
                if (COMUtils.FAILED(hrShow)) {
                    // User cancelled (HRESULT_FROM_WIN32(ERROR_CANCELLED) == 0x800704C7)
                    return null
                }

                val itemPtrRef = PointerByReference()
                val hrResult = dialog.getResult(itemPtrRef)
                if (COMUtils.FAILED(hrResult) || itemPtrRef.value == null) {
                    return null
                }
                val shellItem = IShellItem(itemPtrRef.value)
                try {
                    val strPtrRef = PointerByReference()
                    val hrName = shellItem.getDisplayName(SIGDN_FILESYSPATH, strPtrRef)
                    if (COMUtils.SUCCEEDED(hrName) && strPtrRef.value != null) {
                        val selectedPath = try {
                            strPtrRef.value.getWideString(0)
                        } finally {
                            Ole32.INSTANCE.CoTaskMemFree(strPtrRef.value)
                        }
                        return Paths.get(selectedPath)
                    }
                } finally {
                    shellItem.Release()
                }
            } finally {
                dialog.Release()
            }
            return null
        } finally {
            if (didInit) {
                Ole32.INSTANCE.CoUninitialize()
            }
        }
    }

    private fun pickFolderSwingFallback(title: String, initialDir: Path?): Path? {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        val chooser = JFileChooser(initialDir?.toFile()).apply {
            dialogTitle = title
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            isAcceptAllFileFilterUsed = false
        }
        return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            chooser.selectedFile?.toPath()
        } else {
            null
        }
    }

    // IFileOpenDialog inherits IFileDialog -> IModalWindow -> IUnknown
    // Vtable: 0-2 IUnknown, 3 IModalWindow::Show, 9 SetOptions, 10 GetOptions, 17 SetTitle, 20 GetResult
    private class IFileOpenDialog(pvInstance: Pointer) : Unknown(pvInstance) {
        fun show(hwndOwner: Pointer?): WinNT.HRESULT =
            WinNT.HRESULT(_invokeNativeInt(3, arrayOf(pointer, hwndOwner)))

        fun setOptions(fos: Int): WinNT.HRESULT =
            WinNT.HRESULT(_invokeNativeInt(9, arrayOf(pointer, fos)))

        fun getOptions(outFos: IntByReference): WinNT.HRESULT =
            WinNT.HRESULT(_invokeNativeInt(10, arrayOf(pointer, outFos)))

        fun setTitle(title: String): WinNT.HRESULT =
            WinNT.HRESULT(_invokeNativeInt(17, arrayOf(pointer, WString(title))))

        fun getResult(outShellItem: PointerByReference): WinNT.HRESULT =
            WinNT.HRESULT(_invokeNativeInt(20, arrayOf(pointer, outShellItem)))
    }

    // IShellItem inherits IUnknown: 0-2 IUnknown, 3 BindToHandler, 4 GetParent, 5 GetDisplayName
    private class IShellItem(pvInstance: Pointer) : Unknown(pvInstance) {
        fun getDisplayName(sigdnName: Int, outName: PointerByReference): WinNT.HRESULT =
            WinNT.HRESULT(_invokeNativeInt(5, arrayOf(pointer, sigdnName, outName)))
    }
}

class SingleInstanceLock private constructor(
    private val channel: FileChannel,
    private val lock: FileLock,
) : Closeable {
    override fun close() {
        runCatching { lock.release() }
        runCatching { channel.close() }
    }

    companion object {
        fun tryAcquire(lockFile: Path): SingleInstanceLock? {
            return try {
                Files.createDirectories(lockFile.parent)
                val channel = FileChannel.open(
                    lockFile,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                )
                val lock = channel.tryLock()
                if (lock != null) {
                    SingleInstanceLock(channel, lock)
                } else {
                    channel.close()
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}

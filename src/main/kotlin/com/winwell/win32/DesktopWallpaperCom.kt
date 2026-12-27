package com.winwell.win32

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import com.winwell.core.AppLogger
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.io.Closeable
import java.nio.file.Path
import java.util.concurrent.Executors

interface DesktopWallpaperService : Closeable {
    suspend fun getMonitors(): List<MonitorInfo>
    suspend fun setPositionFill(): Boolean
    suspend fun setWallpaper(monitorId: String?, imagePath: Path): Boolean

    /**
     * Applies wallpapers for all monitors together.
     * Backends that support atomic multi-monitor updates (e.g. KDE Plasma, feh) or spanned
     * compositing (e.g. GNOME/Cinnamon/MATE) override this; others default to per-monitor calls.
     */
    suspend fun setWallpapers(assignments: List<Pair<MonitorInfo, Path>>): Boolean {
        if (assignments.isEmpty()) return false
        var allOk = true
        for ((monitor, path) in assignments) {
            if (!setWallpaper(monitor.devicePath, path)) {
                allOk = false
            }
        }
        return allOk
    }
}

class WindowsDesktopWallpaperService : DesktopWallpaperService {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WinWell-COM-STA").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile
    private var comInitialized = false
    private var wallpaperCom: IDesktopWallpaper? = null

    private fun ensureCom(): IDesktopWallpaper? {
        if (!comInitialized) {
            val hr = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_APARTMENTTHREADED)
            if (COMUtils.SUCCEEDED(hr) || hr.toInt() == RPC_E_CHANGED_MODE) {
                comInitialized = true
            } else {
                System.err.println("[WinWell] CoInitializeEx failed: 0x${Integer.toHexString(hr.toInt())}")
                AppLogger.warn("CoInitializeEx failed: 0x${Integer.toHexString(hr.toInt())}")
                return null
            }
        }
        wallpaperCom?.let { return it }

        val ppv = PointerByReference()
        val hr = Ole32.INSTANCE.CoCreateInstance(
            CLSID_DESKTOP_WALLPAPER,
            null,
            WTypes.CLSCTX_ALL,
            IID_IDESKTOP_WALLPAPER,
            ppv,
        )
        if (COMUtils.FAILED(hr) || ppv.value == null) {
            System.err.println("[WinWell] CoCreateInstance(IDesktopWallpaper) failed: 0x${Integer.toHexString(hr.toInt())}")
            AppLogger.warn("CoCreateInstance(IDesktopWallpaper) failed: 0x${Integer.toHexString(hr.toInt())}")
            return null
        }
        return IDesktopWallpaper(ppv.value).also { wallpaperCom = it }
    }

    override suspend fun getMonitors(): List<MonitorInfo> = withContext(dispatcher) {
        val com = ensureCom()
        if (com != null) {
            val result = mutableListOf<MonitorInfo>()
            val countRef = IntByReference()
            if (COMUtils.SUCCEEDED(com.getMonitorDevicePathCount(countRef))) {
                val count = countRef.value
                for (i in 0 until count) {
                    val pathPtrRef = PointerByReference()
                    val hrPath = com.getMonitorDevicePathAt(i, pathPtrRef)
                    if (COMUtils.SUCCEEDED(hrPath) && pathPtrRef.value != null) {
                        val devicePath = try {
                            pathPtrRef.value.getWideString(0)
                        } finally {
                            Ole32.INSTANCE.CoTaskMemFree(pathPtrRef.value)
                        }
                        if (devicePath.isNotBlank()) {
                            val rect = WinDef.RECT()
                            val hrRect = com.getMonitorRect(devicePath, rect)
                            if (COMUtils.SUCCEEDED(hrRect)) {
                                val width = rect.right - rect.left
                                val height = rect.bottom - rect.top
                                if (width > 0 && height > 0) {
                                    result += MonitorInfo(
                                        devicePath = devicePath,
                                        index = result.size,
                                        left = rect.left,
                                        top = rect.top,
                                        width = width,
                                        height = height,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (result.isNotEmpty()) {
                return@withContext result
            }
        }
        fallbackMonitorsFromAwt()
    }

    override suspend fun setPositionFill(): Boolean = withContext(dispatcher) {
        val com = ensureCom() ?: return@withContext false
        val hr = com.setPosition(DWPOS_FILL)
        COMUtils.SUCCEEDED(hr)
    }

    override suspend fun setWallpaper(monitorId: String?, imagePath: Path): Boolean = withContext(dispatcher) {
        val absPath = imagePath.toAbsolutePath().toString()
        val com = ensureCom()
        if (com != null) {
            val hr = com.setWallpaper(monitorId, absPath)
            if (COMUtils.SUCCEEDED(hr)) {
                return@withContext true
            }
            System.err.println(
                "[WinWell] IDesktopWallpaper.SetWallpaper failed (0x${Integer.toHexString(hr.toInt())}), trying fallback",
            )
            AppLogger.warn("IDesktopWallpaper.SetWallpaper failed (0x${Integer.toHexString(hr.toInt())}), trying fallback")
            // Recreate COM proxy next time in case explorer restarted
            runCatching { com.Release() }
            wallpaperCom = null
        }

        // Graceful fallback via SystemParametersInfoW
        User32Spi.INSTANCE.SystemParametersInfoW(
            SPI_SETDESKWALLPAPER,
            0,
            WString(absPath),
            SPIF_UPDATEINIFILE or SPIF_SENDCHANGE,
        )
    }

    override fun close() {
        runCatching {
            executor.submit {
                runCatching { wallpaperCom?.Release() }
                wallpaperCom = null
                if (comInitialized) {
                    runCatching { Ole32.INSTANCE.CoUninitialize() }
                    comInitialized = false
                }
            }.get()
        }
        executor.shutdownNow()
    }

    private fun fallbackMonitorsFromAwt(): List<MonitorInfo> {
        return try {
            val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            devices.mapIndexed { idx, device ->
                val dm = device.displayMode
                val bounds = device.defaultConfiguration.bounds
                MonitorInfo(
                    devicePath = "awt-screen-$idx",
                    index = idx,
                    left = bounds.x,
                    top = bounds.y,
                    width = dm.width.coerceAtLeast(800),
                    height = dm.height.coerceAtLeast(600),
                )
            }
        } catch (_: Exception) {
            listOf(MonitorInfo("primary", 0, 0, 0, 1920, 1080))
        }
    }

    private class IDesktopWallpaper(pvInstance: Pointer) : Unknown(pvInstance) {
        // Vtable index 3: HRESULT SetWallpaper([in] LPCWSTR monitorID, [in] LPCWSTR wallpaper)
        fun setWallpaper(monitorId: String?, wallpaperPath: String): WinNT.HRESULT {
            val monitorArg: Any? = monitorId?.let { WString(it) }
            val hr = _invokeNativeInt(3, arrayOf(pointer, monitorArg, WString(wallpaperPath)))
            return WinNT.HRESULT(hr)
        }

        // Vtable index 5: HRESULT GetMonitorDevicePathAt([in] UINT monitorIndex, [out] LPWSTR *monitorID)
        fun getMonitorDevicePathAt(monitorIndex: Int, outMonitorId: PointerByReference): WinNT.HRESULT {
            val hr = _invokeNativeInt(5, arrayOf(pointer, monitorIndex, outMonitorId))
            return WinNT.HRESULT(hr)
        }

        // Vtable index 6: HRESULT GetMonitorDevicePathCount([out] UINT *count)
        fun getMonitorDevicePathCount(outCount: IntByReference): WinNT.HRESULT {
            val hr = _invokeNativeInt(6, arrayOf(pointer, outCount))
            return WinNT.HRESULT(hr)
        }

        // Vtable index 7: HRESULT GetMonitorRECT([in] LPCWSTR monitorID, [out] RECT *displayRect)
        fun getMonitorRect(monitorId: String, outRect: WinDef.RECT): WinNT.HRESULT {
            val hr = _invokeNativeInt(7, arrayOf(pointer, WString(monitorId), outRect))
            return WinNT.HRESULT(hr)
        }

        // Vtable index 10: HRESULT SetPosition([in] DESKTOP_WALLPAPER_POSITION position)
        fun setPosition(position: Int): WinNT.HRESULT {
            val hr = _invokeNativeInt(10, arrayOf(pointer, position))
            return WinNT.HRESULT(hr)
        }
    }

    private interface User32Spi : StdCallLibrary {
        fun SystemParametersInfoW(uiAction: Int, uiParam: Int, pvParam: WString, fWinIni: Int): Boolean

        companion object {
            val INSTANCE: User32Spi = Native.load("user32", User32Spi::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    companion object {
        private val CLSID_DESKTOP_WALLPAPER = Guid.CLSID("{C2CF3110-460E-4fc1-B9D0-8A1C0C9CC4BD}")
        private val IID_IDESKTOP_WALLPAPER = Guid.IID("{B92B56A9-8B55-4E14-9A89-0199BBB6F93B}")
        private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
        private const val DWPOS_FILL = 4
        private const val SPI_SETDESKWALLPAPER = 0x0014
        private const val SPIF_UPDATEINIFILE = 0x01
        private const val SPIF_SENDCHANGE = 0x02
    }
}

package com.winwell.linux

import com.winwell.platform.OperatingSystem
import com.winwell.ui.WinWellIconPainter
import java.awt.image.BufferedImage
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DBusWireTest {
    @Test
    fun `resolveSessionBusPath parses env address and percent encoding`() {
        assertEquals(
            Path.of("/run/user/1000/bus"),
            resolveSessionBusPath(envAddress = "unix:path=/run/user/1000/bus", xdgRuntimeDir = null),
        )
        assertEquals(
            Path.of("/tmp/my bus/socket"),
            resolveSessionBusPath(
                envAddress = "unix:abstract=/tmp/ignored;unix:path=/tmp/my%20bus/socket,guid=abc",
                xdgRuntimeDir = null,
            ),
        )
    }

    @Test
    fun `dbusWriter aligns empty struct arrays to eight bytes`() {
        val writer = DBusWriter().apply {
            writeByte(1)
            writeArray(elementAlignment = 8) {}
            writeByte(2)
            writeArray(elementAlignment = 8) {}
            writeUInt32(0x11223344)
            writeArray(elementAlignment = 8) {}
        }
        assertEquals(24, writer.toByteArray().size)

        val padded = DBusWriter().apply {
            writeArray(elementAlignment = 8) {}
        }.toByteArray()
        assertEquals(8, padded.size)
        assertContentEquals(byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0), padded)
    }

    @Test
    fun `encodeDBusMessage produces eight-byte aligned header`() {
        val body = DBusWriter().apply { writeString("/StatusNotifierItem") }.toByteArray()
        val encoded = encodeDBusMessage(
            DBusMessage(
                type = DBUS_TYPE_METHOD_CALL,
                flags = 0,
                serial = 7,
                path = "/StatusNotifierWatcher",
                interfaceName = "org.kde.StatusNotifierWatcher",
                member = "RegisterStatusNotifierItem",
                destination = "org.kde.StatusNotifierWatcher",
                signature = "s",
                body = body,
            ),
        )
        val headerLength = encoded.size - body.size
        assertEquals(0, headerLength % 8)
        assertEquals('l'.code.toByte(), encoded[0])
        assertEquals(DBUS_TYPE_METHOD_CALL, encoded[1])
    }

    @Test
    fun `bufferedImageToSniPixmap encodes network-order ARGB with alpha`() {
        val image = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 0x00000000)
        image.setRGB(1, 0, 0x809C9BA3.toInt())

        val pixmap = bufferedImageToSniPixmap(image)
        assertEquals(2, pixmap.width)
        assertEquals(1, pixmap.height)
        assertContentEquals(
            byteArrayOf(
                0x00, 0x00, 0x00, 0x00,
                0x80.toByte(), 0x9C.toByte(), 0x9B.toByte(), 0xA3.toByte(),
            ),
            pixmap.argbNetworkBytes,
        )
    }

    @Test
    fun `registers and cleanly closes StatusNotifierItem on active Linux desktop bus`() {
        if (!OperatingSystem.isLinux || resolveSessionBusPath() == null) return
        val tray = LinuxStatusNotifierTray.install(
            renderIcon = { size -> WinWellIconPainter.renderAwtImage(size) },
            initialTooltip = "WinWell Test",
            onActivate = {},
            onContextMenu = {},
        )
        // Skip assertion if running in a headless/CI container without a StatusNotifierWatcher
        if (System.getenv("XDG_CURRENT_DESKTOP").isNullOrBlank()) {
            tray?.close()
            return
        }
        assertNotNull(tray, "Expected native SNI tray registration to succeed on Linux desktop")
        try {
            tray.updateTooltip("WinWell Test Updated")
            // Give KDE StatusNotifierHost a moment to query GetAll/IconPixmap over D-Bus
            Thread.sleep(200)
        } finally {
            tray.close()
        }
    }
}

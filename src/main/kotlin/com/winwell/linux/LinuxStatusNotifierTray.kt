package com.winwell.linux

import com.winwell.core.AppLogger
import java.awt.MouseInfo
import java.awt.Point
import java.awt.image.BufferedImage
import java.nio.channels.SocketChannel
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val DBUS_SERVICE = "org.freedesktop.DBus"
private const val DBUS_PATH = "/org/freedesktop/DBus"
private const val DBUS_IFACE = "org.freedesktop.DBus"
private const val PROPERTIES_IFACE = "org.freedesktop.DBus.Properties"
private const val INTROSPECTABLE_IFACE = "org.freedesktop.DBus.Introspectable"
private const val PEER_IFACE = "org.freedesktop.DBus.Peer"

/**
 * Native Linux D-Bus `org.kde.StatusNotifierItem` tray icon implementation.
 * Bypasses OpenJDK's legacy XEmbed SystemTray (gray background, icon clipping, xembedsniproxy issues)
 * to deliver crisp transparent multi-resolution tray icons across KDE, GNOME AppIndicator, XFCE,
 * and Wayland/X11 panels.
 */
class LinuxStatusNotifierTray private constructor(
    private val channel: SocketChannel,
    private val serviceName: String,
    initialTooltip: String,
    private val pixmaps: List<SniPixmap>,
    initialSerial: Int,
    private val onActivate: () -> Unit,
    private val onContextMenu: (Point) -> Unit,
) {
    private val closed = AtomicBoolean(false)
    private val serialCounter = AtomicInteger(initialSerial)
    private val writeLock = Any()
    private val readerThread: Thread

    @Volatile
    private var currentTooltip: String = initialTooltip

    init {
        readerThread = Thread(::runEventLoop, "WinWell-SNI-DBus").apply {
            isDaemon = true
            start()
        }
    }

    fun updateTooltip(tooltip: String) {
        if (closed.get() || tooltip == currentTooltip) return
        currentTooltip = tooltip
        runCatching {
            send(
                DBusMessage(
                    type = DBUS_TYPE_SIGNAL,
                    flags = 0,
                    serial = nextSerial(),
                    path = SNI_ITEM_PATH,
                    interfaceName = SNI_ITEM_IFACE,
                    member = "NewToolTip",
                ),
            )
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { channel.close() }
        readerThread.interrupt()
        AppLogger.info("Closed Linux StatusNotifierItem tray connection ($serviceName)")
    }

    private fun nextSerial(): Int = serialCounter.getAndIncrement()

    private fun send(message: DBusMessage) {
        val bytes = encodeDBusMessage(message)
        synchronized(writeLock) {
            if (!closed.get()) {
                writeAll(channel, bytes)
            }
        }
    }

    private fun runEventLoop() {
        try {
            while (!closed.get()) {
                val message = readDBusMessage(channel)
                when (message.type) {
                    DBUS_TYPE_METHOD_CALL -> handleMethodCall(message)
                    DBUS_TYPE_SIGNAL -> handleSignal(message)
                }
            }
        } catch (exception: Exception) {
            if (!closed.get()) {
                AppLogger.warn("Linux StatusNotifierItem D-Bus loop ended", exception)
            }
        }
    }

    private fun handleSignal(message: DBusMessage) {
        if (message.interfaceName == DBUS_IFACE && message.member == "NameOwnerChanged") {
            val reader = DBusReader(message.body, message.littleEndian)
            val name = runCatching { reader.readString() }.getOrNull() ?: return
            runCatching { reader.readString() }.getOrNull() ?: return
            val newOwner = runCatching { reader.readString() }.getOrNull() ?: return
            if (name == SNI_WATCHER_SERVICE && newOwner.isNotEmpty()) {
                AppLogger.info("StatusNotifierWatcher appeared; re-registering $serviceName")
                registerWithWatcherAsync()
            }
        }
    }

    private fun registerWithWatcherAsync() {
        val body = DBusWriter().apply { writeString(serviceName) }.toByteArray()
        send(
            DBusMessage(
                type = DBUS_TYPE_METHOD_CALL,
                flags = 0,
                serial = nextSerial(),
                path = SNI_WATCHER_PATH,
                interfaceName = SNI_WATCHER_IFACE,
                member = "RegisterStatusNotifierItem",
                destination = SNI_WATCHER_SERVICE,
                signature = "s",
                body = body,
            ),
        )
    }

    private fun handleMethodCall(message: DBusMessage) {
        when {
            message.interfaceName == PEER_IFACE && message.member == "Ping" -> {
                reply(message)
            }
            message.interfaceName == INTROSPECTABLE_IFACE && message.member == "Introspect" -> {
                val xml = if (message.path == "/") ROOT_INTROSPECTION_XML else SNI_INTROSPECTION_XML
                val body = DBusWriter().apply { writeString(xml) }.toByteArray()
                reply(message, signature = "s", body = body)
            }
            message.path != SNI_ITEM_PATH -> {
                replyError(
                    request = message,
                    errorName = "org.freedesktop.DBus.Error.UnknownObject",
                    errorText = "Unknown object path: ${message.path.orEmpty()}",
                )
            }
            message.interfaceName == PROPERTIES_IFACE && message.member == "Get" -> {
                handlePropertyGet(message)
            }
            message.interfaceName == PROPERTIES_IFACE && message.member == "GetAll" -> {
                handlePropertyGetAll(message)
            }
            message.interfaceName == SNI_ITEM_IFACE && message.member == "Activate" -> {
                reply(message)
                runCatching { onActivate() }
            }
            message.interfaceName == SNI_ITEM_IFACE && message.member == "ContextMenu" -> {
                val point = parseClickPoint(message)
                reply(message)
                runCatching { onContextMenu(point) }
            }
            message.interfaceName == SNI_ITEM_IFACE &&
                (message.member == "SecondaryActivate" || message.member == "Scroll") -> {
                reply(message)
            }
            else -> {
                replyError(
                    request = message,
                    errorName = "org.freedesktop.DBus.Error.UnknownMethod",
                    errorText = "Unknown method: ${message.interfaceName.orEmpty()}.${message.member.orEmpty()}",
                )
            }
        }
    }

    private fun handlePropertyGet(message: DBusMessage) {
        val reader = DBusReader(message.body, message.littleEndian)
        val iface = reader.readString()
        val property = reader.readString()
        if (iface.isNotEmpty() && iface != SNI_ITEM_IFACE) {
            replyError(message, "org.freedesktop.DBus.Error.InvalidArgs", "Unknown interface: $iface")
            return
        }
        val writer = DBusWriter()
        if (!writeSniPropertyVariant(writer, property)) {
            replyError(message, "org.freedesktop.DBus.Error.UnknownProperty", "Unknown property: $property")
            return
        }
        reply(message, signature = "v", body = writer.toByteArray())
    }

    private fun handlePropertyGetAll(message: DBusMessage) {
        val writer = DBusWriter().apply {
            writeArray(elementAlignment = 8) {
                for (name in SNI_PROPERTY_NAMES) {
                    writeStruct {
                        writeString(name)
                        writeSniPropertyVariant(this, name)
                    }
                }
            }
        }
        reply(message, signature = "a{sv}", body = writer.toByteArray())
    }

    private fun writeSniPropertyVariant(writer: DBusWriter, name: String): Boolean {
        val tooltipText = currentTooltip
        when (name) {
            "Category" -> writer.writeVariant("s") { writeString("ApplicationStatus") }
            "Id" -> writer.writeVariant("s") { writeString("winwell") }
            "Title" -> writer.writeVariant("s") { writeString("WinWell 随机壁纸") }
            "Status" -> writer.writeVariant("s") { writeString("Active") }
            "WindowId" -> writer.writeVariant("u") { writeUInt32(0) }
            "IconName" -> writer.writeVariant("s") { writeString("") }
            "IconPixmap" -> writer.writeVariant("a(iiay)") { writePixmapArray(pixmaps) }
            "OverlayIconName" -> writer.writeVariant("s") { writeString("") }
            "OverlayIconPixmap" -> writer.writeVariant("a(iiay)") { writePixmapArray(emptyList()) }
            "AttentionIconName" -> writer.writeVariant("s") { writeString("") }
            "AttentionIconPixmap" -> writer.writeVariant("a(iiay)") { writePixmapArray(emptyList()) }
            "IconThemePath" -> writer.writeVariant("s") { writeString("") }
            "ToolTip" -> writer.writeVariant("(sa(iiay)ss)") {
                writeStruct {
                    writeString("")
                    writePixmapArray(emptyList())
                    writeString(tooltipText)
                    writeString("")
                }
            }
            "ItemIsMenu" -> writer.writeVariant("b") { writeBoolean(false) }
            else -> return false
        }
        return true
    }

    private fun parseClickPoint(message: DBusMessage): Point {
        // Prefer AWT pointer coordinates so they match Swing/AWT DPI scaling; fall back to D-Bus (x, y).
        runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()?.let { return it }
        return runCatching {
            val reader = DBusReader(message.body, message.littleEndian)
            Point(reader.readInt32(), reader.readInt32())
        }.getOrDefault(Point(0, 0))
    }

    private fun reply(request: DBusMessage, signature: String = "", body: ByteArray = ByteArray(0)) {
        if ((request.flags.toInt() and 0x01) != 0) return
        send(
            DBusMessage(
                type = DBUS_TYPE_METHOD_RETURN,
                flags = 0,
                serial = nextSerial(),
                replySerial = request.serial,
                destination = request.sender,
                signature = signature,
                body = body,
            ),
        )
    }

    private fun replyError(request: DBusMessage, errorName: String, errorText: String) {
        if ((request.flags.toInt() and 0x01) != 0) return
        val body = DBusWriter().apply { writeString(errorText) }.toByteArray()
        send(
            DBusMessage(
                type = DBUS_TYPE_ERROR,
                flags = 0,
                serial = nextSerial(),
                errorName = errorName,
                replySerial = request.serial,
                destination = request.sender,
                signature = "s",
                body = body,
            ),
        )
    }

    companion object {
        /**
         * Registers a native D-Bus StatusNotifierItem on a background thread.
         * Returns null if no StatusNotifierWatcher is running on the session bus so callers can fall back to AWT tray.
         */
        fun install(
            renderIcon: (Int) -> BufferedImage,
            initialTooltip: String,
            onActivate: () -> Unit,
            onContextMenu: (Point) -> Unit,
        ): LinuxStatusNotifierTray? {
            val channel = runCatching { openAuthenticatedSessionBus() }
                .onFailure { AppLogger.warn("Unable to connect to Linux session D-Bus for SNI", it) }
                .getOrNull() ?: return null

            return runCatching {
                var serial = 1
                val helloReply = callSync(
                    channel = channel,
                    message = DBusMessage(
                        type = DBUS_TYPE_METHOD_CALL,
                        flags = 0,
                        serial = serial++,
                        path = DBUS_PATH,
                        interfaceName = DBUS_IFACE,
                        member = "Hello",
                        destination = DBUS_SERVICE,
                    ),
                )
                if (helloReply.type != DBUS_TYPE_METHOD_RETURN) {
                    error("D-Bus Hello failed: ${helloReply.errorName.orEmpty()}")
                }
                val uniqueName = DBusReader(helloReply.body, helloReply.littleEndian).readString()

                val hasWatcherReply = callSync(
                    channel = channel,
                    message = DBusMessage(
                        type = DBUS_TYPE_METHOD_CALL,
                        flags = 0,
                        serial = serial++,
                        path = DBUS_PATH,
                        interfaceName = DBUS_IFACE,
                        member = "NameHasOwner",
                        destination = DBUS_SERVICE,
                        signature = "s",
                        body = DBusWriter().apply { writeString(SNI_WATCHER_SERVICE) }.toByteArray(),
                    ),
                )
                val hasWatcher = hasWatcherReply.type == DBUS_TYPE_METHOD_RETURN &&
                    DBusReader(hasWatcherReply.body, hasWatcherReply.littleEndian).readUInt32() != 0
                if (!hasWatcher) {
                    runCatching { channel.close() }
                    AppLogger.info("org.kde.StatusNotifierWatcher not found; falling back to AWT tray")
                    return@runCatching null
                }

                val requestedName = "org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1"
                val requestNameBody = DBusWriter().apply {
                    writeString(requestedName)
                    writeUInt32(0)
                }.toByteArray()
                val nameReply = callSync(
                    channel = channel,
                    message = DBusMessage(
                        type = DBUS_TYPE_METHOD_CALL,
                        flags = 0,
                        serial = serial++,
                        path = DBUS_PATH,
                        interfaceName = DBUS_IFACE,
                        member = "RequestName",
                        destination = DBUS_SERVICE,
                        signature = "su",
                        body = requestNameBody,
                    ),
                )
                val serviceName = if (nameReply.type == DBUS_TYPE_METHOD_RETURN) requestedName else uniqueName

                val matchRule =
                    "type='signal',sender='$DBUS_SERVICE',interface='$DBUS_IFACE'," +
                        "member='NameOwnerChanged',arg0='$SNI_WATCHER_SERVICE'"
                callSync(
                    channel = channel,
                    message = DBusMessage(
                        type = DBUS_TYPE_METHOD_CALL,
                        flags = 0,
                        serial = serial++,
                        path = DBUS_PATH,
                        interfaceName = DBUS_IFACE,
                        member = "AddMatch",
                        destination = DBUS_SERVICE,
                        signature = "s",
                        body = DBusWriter().apply { writeString(matchRule) }.toByteArray(),
                    ),
                )

                val pixmaps = SNI_PIXMAP_SIZES.map { size ->
                    bufferedImageToSniPixmap(renderIcon(size))
                }
                val tray = LinuxStatusNotifierTray(
                    channel = channel,
                    serviceName = serviceName,
                    initialTooltip = initialTooltip,
                    pixmaps = pixmaps,
                    initialSerial = serial,
                    onActivate = onActivate,
                    onContextMenu = onContextMenu,
                )
                tray.registerWithWatcherAsync()
                AppLogger.info("Installed native Linux StatusNotifierItem tray icon ($serviceName)")
                tray
            }.onFailure { exception ->
                runCatching { channel.close() }
                AppLogger.warn("Failed to install Linux StatusNotifierItem tray icon", exception)
            }.getOrNull()
        }

        private fun callSync(channel: SocketChannel, message: DBusMessage): DBusMessage {
            writeAll(channel, encodeDBusMessage(message))
            while (true) {
                val incoming = readDBusMessage(channel)
                if ((incoming.type == DBUS_TYPE_METHOD_RETURN || incoming.type == DBUS_TYPE_ERROR) &&
                    incoming.replySerial == message.serial
                ) {
                    return incoming
                }
            }
        }
    }
}

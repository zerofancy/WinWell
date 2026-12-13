package com.winwell.win32

import java.security.MessageDigest

data class MonitorInfo(
    val devicePath: String,
    val index: Int,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
) {
    val idHash: String by lazy {
        val digest = MessageDigest.getInstance("SHA-256").digest(devicePath.toByteArray())
        digest.take(6).joinToString("") { "%02x".format(it) }
    }

    val displayLabel: String
        get() = "显示器 ${index + 1} (${width}×${height})"
}

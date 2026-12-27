package com.winwell.platform

enum class OperatingSystem {
    WINDOWS,
    LINUX,
    MACOS,
    OTHER,
    ;

    companion object {
        val current: OperatingSystem by lazy {
            detect(System.getProperty("os.name").orEmpty())
        }

        val isWindows: Boolean
            get() = current == WINDOWS

        val isLinux: Boolean
            get() = current == LINUX

        val isMacOs: Boolean
            get() = current == MACOS

        internal fun detect(osName: String): OperatingSystem {
            val lower = osName.lowercase()
            return when {
                "win" in lower -> WINDOWS
                "linux" in lower || "nux" in lower || "nix" in lower -> LINUX
                "mac" in lower || "darwin" in lower -> MACOS
                else -> OTHER
            }
        }
    }
}

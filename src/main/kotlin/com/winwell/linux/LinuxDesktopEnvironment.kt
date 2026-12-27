package com.winwell.linux

enum class LinuxDesktopEnvironment {
    KDE_PLASMA,
    GNOME,
    CINNAMON,
    MATE,
    XFCE,
    LXQT,
    LXDE,
    HYPRLAND,
    SWAY,
    WLROOTS,
    X11_GENERIC,
    UNKNOWN,
    ;

    companion object {
        fun detect(env: Map<String, String> = System.getenv()): LinuxDesktopEnvironment {
            val currentDesktop = env["XDG_CURRENT_DESKTOP"].orEmpty().uppercase()
            val desktopSession = env["DESKTOP_SESSION"].orEmpty().uppercase()
            val tokens = (currentDesktop.split(':', ';', ',') + desktopSession.split(':', ';', ','))
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            fun hasAny(vararg names: String): Boolean =
                tokens.any { token -> names.any { name -> token == name || token.contains(name) } }

            return when {
                !env["HYPRLAND_INSTANCE_SIGNATURE"].isNullOrBlank() || hasAny("HYPRLAND") -> HYPRLAND
                !env["SWAYSOCK"].isNullOrBlank() || hasAny("SWAY") -> SWAY
                env["KDE_FULL_SESSION"].equals("true", ignoreCase = true) || hasAny("KDE", "PLASMA") -> KDE_PLASMA
                hasAny("CINNAMON", "X-CINNAMON") -> CINNAMON
                hasAny("MATE") -> MATE
                hasAny("XFCE") -> XFCE
                hasAny("LXQT") -> LXQT
                hasAny("LXDE") -> LXDE
                hasAny("GNOME", "UBUNTU", "BUDGIE", "UNITY", "POP", "ZORIN", "PANTHEON") -> GNOME
                !env["WAYLAND_DISPLAY"].isNullOrBlank() || env["XDG_SESSION_TYPE"].equals("wayland", ignoreCase = true) -> WLROOTS
                !env["DISPLAY"].isNullOrBlank() || env["XDG_SESSION_TYPE"].equals("x11", ignoreCase = true) -> X11_GENERIC
                else -> UNKNOWN
            }
        }

        fun isWayland(env: Map<String, String> = System.getenv()): Boolean {
            return env["XDG_SESSION_TYPE"].equals("wayland", ignoreCase = true) ||
                !env["WAYLAND_DISPLAY"].isNullOrBlank()
        }
    }
}

package com.winwell.config

import kotlinx.serialization.Serializable

@Serializable
enum class MultiMonitorMode {
    /** Each monitor receives its own distinct wallpaper from the shuffle queue. */
    INDEPENDENT,

    /** All monitors share the same source image, individually rendered for each monitor's resolution. */
    SYNCHRONIZED,
}

@Serializable
enum class ThemeMode {
    /** Follow the operating system's light/dark theme automatically. */
    SYSTEM,

    /** Always use the light theme. */
    LIGHT,

    /** Always use the dark theme. */
    DARK,
}

@Serializable
enum class BackgroundStyle {
    /** Same-image cover + Gaussian blur + darken overlay (the original WinWell backdrop). */
    BLURRED_PHOTO,

    /** Photo-palette low-poly triangle mosaic (AWell "low-poly collage"). */
    LOW_POLY,
}

@Serializable
data class RenderParams(
    /** Background effect drawn behind the centered foreground image. */
    val backgroundStyle: BackgroundStyle = BackgroundStyle.BLURRED_PHOTO,
    /** Gaussian blur strength for the blurred-photo background layer (in full-res pixels, 0..120). */
    val blurSigma: Float = 45f,
    /** Black overlay opacity applied over the blurred-photo background (0.0..0.75). */
    val backgroundDarken: Float = 0.22f,
    /** Optional padding around the centered foreground image as a % of the shorter monitor edge (0..12). */
    val foregroundPaddingPercent: Float = 0f,
    /** Optional rounded corner radius for the centered foreground image in pixels (0..36). */
    val foregroundCornerRadius: Float = 0f,
    /** Whether to draw a soft drop shadow behind the centered foreground image. */
    val enableDropShadow: Boolean = true,
    /** Drop shadow opacity (0.0..0.85). */
    val shadowOpacity: Float = 0.45f,
    /** If |imgAspect - screenAspect| / screenAspect <= threshold, fill directly without blur. */
    val skipBlurThreshold: Float = 0.015f,
) {
    fun sanitized(): RenderParams = copy(
        blurSigma = blurSigma.coerceIn(0f, 120f),
        backgroundDarken = backgroundDarken.coerceIn(0f, 0.75f),
        foregroundPaddingPercent = foregroundPaddingPercent.coerceIn(0f, 12f),
        foregroundCornerRadius = foregroundCornerRadius.coerceIn(0f, 36f),
        shadowOpacity = shadowOpacity.coerceIn(0f, 0.85f),
        skipBlurThreshold = skipBlurThreshold.coerceIn(0f, 0.1f),
    )
}

@Serializable
data class AppConfig(
    val folders: List<String> = emptyList(),
    val includeSubfolders: Boolean = true,
    val intervalMinutes: Int = 15,
    val autoSwitchEnabled: Boolean = true,
    val launchAtStartup: Boolean = false,
    val multiMonitorMode: MultiMonitorMode = MultiMonitorMode.INDEPENDENT,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val renderParams: RenderParams = RenderParams(),
) {
    fun sanitized(): AppConfig = copy(
        folders = folders.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        intervalMinutes = intervalMinutes.coerceIn(1, 1440),
        renderParams = renderParams.sanitized(),
    )
}

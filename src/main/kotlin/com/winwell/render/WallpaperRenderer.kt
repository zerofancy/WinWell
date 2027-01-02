package com.winwell.render

import com.winwell.config.BackgroundStyle
import com.winwell.config.RenderParams
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Color
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object WallpaperRenderer {

    /**
     * Loads an image from disk and normalizes its EXIF orientation so the returned [Image]
     * is always upright regardless of Skia/Skiko auto-orientation behavior.
     */
    fun loadOrientedImage(path: Path): Image {
        val bytes = Files.readAllBytes(path)
        return loadOrientedImage(bytes)
    }

    fun loadOrientedImage(bytes: ByteArray): Image {
        Data.makeFromBytes(bytes).use { data ->
            val codec = try {
                Codec.makeFromData(data)
            } catch (_: Exception) {
                null
            }
            if (codec != null) {
                codec.use { c ->
                    val origin = c.encodedOrigin
                    val bitmap = Bitmap()
                    bitmap.allocPixels(c.imageInfo)
                    c.readPixels(bitmap)
                    val rawImage = Image.makeFromBitmap(bitmap)
                    bitmap.close()
                    if (origin == EncodedOrigin.TOP_LEFT) {
                        return rawImage
                    }
                    return rawImage.use { img -> applyOriginTransform(img, origin) }
                }
            }
        }
        return Image.makeFromEncoded(bytes)
    }

    /**
     * Renders [source] onto a canvas of [targetWidth] x [targetHeight] using [params].
     * Caller owns the returned [Image] and should close it when finished.
     */
    fun render(
        source: Image,
        targetWidth: Int,
        targetHeight: Int,
        params: RenderParams,
    ): Image {
        require(targetWidth > 0 && targetHeight > 0) { "Target dimensions must be positive" }
        val p = params.sanitized()
        val srcW = source.width.toFloat()
        val srcH = source.height.toFloat()
        val dstW = targetWidth.toFloat()
        val dstH = targetHeight.toFloat()

        val srcAspect = srcW / srcH
        val dstAspect = dstW / dstH
        val aspectDiff = abs(srcAspect - dstAspect) / dstAspect

        val surface = Surface.makeRasterN32Premul(targetWidth, targetHeight)
        return surface.use { surf ->
            val canvas = surf.canvas
            canvas.clear(Color.BLACK)

            val fullBleedForeground = aspectDiff <= p.skipBlurThreshold &&
                p.foregroundPaddingPercent <= 0.01f &&
                p.foregroundCornerRadius <= 0.5f

            if (fullBleedForeground) {
                val coverSrc = computeCoverSourceRect(srcW, srcH, dstAspect)
                canvas.drawImageRect(
                    source,
                    coverSrc,
                    Rect.makeWH(dstW, dstH),
                    SamplingMode.MITCHELL,
                    null,
                    true,
                )
            } else {
                // Reference scale relative to 1080p so 4K, 1080p, and preview canvases look visually consistent.
                val resScale = min(dstW, dstH) / 1080f

                drawBackground(canvas, source, targetWidth, targetHeight, p, resScale)
                drawForeground(canvas, source, srcW, srcH, targetWidth, targetHeight, p, resScale)
            }

            surf.makeImageSnapshot()
        }
    }

    private fun drawBackground(
        canvas: org.jetbrains.skia.Canvas,
        source: Image,
        targetWidth: Int,
        targetHeight: Int,
        p: RenderParams,
        resScale: Float,
    ) {
        val dstW = targetWidth.toFloat()
        val dstH = targetHeight.toFloat()
        when (p.backgroundStyle) {
            BackgroundStyle.BLURRED_PHOTO -> {
                // 1. Background layer: cover crop + downsampled Gaussian blur + upsample
                drawBlurredBackground(canvas, source, targetWidth, targetHeight, p.blurSigma * resScale)

                // 2. Background darken overlay
                if (p.backgroundDarken > 0.001f) {
                    Paint().use { darkenPaint ->
                        darkenPaint.color = Color.makeARGB((p.backgroundDarken * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0)
                        canvas.drawRect(Rect.makeWH(dstW, dstH), darkenPaint)
                    }
                }
            }

            BackgroundStyle.LOW_POLY -> {
                BackgroundEffects.drawLowPoly(
                    canvas,
                    targetWidth,
                    targetHeight,
                    BackgroundEffects.paletteFor(source),
                )
            }
        }
    }

    private fun drawForeground(
        canvas: org.jetbrains.skia.Canvas,
        source: Image,
        srcW: Float,
        srcH: Float,
        targetWidth: Int,
        targetHeight: Int,
        p: RenderParams,
        resScale: Float,
    ) {
        val dstW = targetWidth.toFloat()
        val dstH = targetHeight.toFloat()
        // Foreground layer: aspect-fit centered with optional padding, drop shadow, and corner radius
        val padPx = min(dstW, dstH) * (p.foregroundPaddingPercent / 100f)
        val availW = (dstW - padPx * 2f).coerceAtLeast(1f)
        val availH = (dstH - padPx * 2f).coerceAtLeast(1f)
        val fitScale = min(availW / srcW, availH / srcH)
        val fgW = srcW * fitScale
        val fgH = srcH * fitScale
        val fgLeft = (dstW - fgW) / 2f
        val fgTop = (dstH - fgH) / 2f
        val fgRect = Rect.makeXYWH(fgLeft, fgTop, fgW, fgH)
        val cornerRadius = (p.foregroundCornerRadius * resScale).coerceAtMost(min(fgW, fgH) / 2f)

        if (p.enableDropShadow && p.shadowOpacity > 0.01f) {
            val shadowBlur = (26f * resScale).coerceAtLeast(2f)
            val shadowOffsetY = 6f * resScale
            val shadowRect = Rect.makeXYWH(fgLeft, fgTop + shadowOffsetY, fgW, fgH)
            Paint().use { shadowPaint ->
                shadowPaint.isAntiAlias = true
                shadowPaint.color = Color.makeARGB(
                    (p.shadowOpacity * 255f).roundToInt().coerceIn(0, 255),
                    0,
                    0,
                    0,
                )
                ImageFilter.makeBlur(shadowBlur, shadowBlur, FilterTileMode.DECAL).use { blurFilter ->
                    shadowPaint.imageFilter = blurFilter
                    if (cornerRadius > 0.5f) {
                        canvas.drawRRect(
                            RRect.makeXYWH(
                                shadowRect.left,
                                shadowRect.top,
                                shadowRect.width,
                                shadowRect.height,
                                cornerRadius,
                            ),
                            shadowPaint,
                        )
                    } else {
                        canvas.drawRect(shadowRect, shadowPaint)
                    }
                }
            }
        }

        if (cornerRadius > 0.5f) {
            canvas.save()
            canvas.clipRRect(
                RRect.makeXYWH(fgLeft, fgTop, fgW, fgH, cornerRadius),
                ClipMode.INTERSECT,
                true,
            )
            canvas.drawImageRect(
                source,
                Rect.makeWH(srcW, srcH),
                fgRect,
                SamplingMode.MITCHELL,
                null,
                true,
            )
            canvas.restore()
        } else {
            canvas.drawImageRect(
                source,
                Rect.makeWH(srcW, srcH),
                fgRect,
                SamplingMode.MITCHELL,
                null,
                true,
            )
        }
    }

    /**
     * Renders [sourcePath] to [outputPath] as lossless PNG using atomic temp-file replacement.
     */
    fun renderToFile(
        sourcePath: Path,
        targetWidth: Int,
        targetHeight: Int,
        params: RenderParams,
        outputPath: Path,
    ): Path {
        Files.createDirectories(outputPath.parent)
        val pngBytes = loadOrientedImage(sourcePath).use { source ->
            render(source, targetWidth, targetHeight, params).use { rendered ->
                rendered.encodeToData(EncodedImageFormat.PNG)?.bytes
                    ?: error("Failed to encode rendered wallpaper to PNG")
            }
        }
        val tmpPath = outputPath.resolveSibling("${outputPath.fileName}.tmp")
        Files.write(tmpPath, pngBytes)
        try {
            Files.move(tmpPath, outputPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmpPath, outputPath, StandardCopyOption.REPLACE_EXISTING)
        }
        return outputPath
    }

    /**
     * Renders a lightweight preview PNG byte array for the Settings window.
     */
    fun renderPreviewBytes(
        source: Image,
        previewWidth: Int,
        previewHeight: Int,
        params: RenderParams,
    ): ByteArray {
        return render(source, previewWidth, previewHeight, params).use { rendered ->
            rendered.encodeToData(EncodedImageFormat.PNG)?.bytes
                ?: error("Failed to encode preview image")
        }
    }

    private fun drawBlurredBackground(
        canvas: org.jetbrains.skia.Canvas,
        source: Image,
        targetWidth: Int,
        targetHeight: Int,
        scaledSigma: Float,
    ) {
        val dstW = targetWidth.toFloat()
        val dstH = targetHeight.toFloat()
        val coverSrc = computeCoverSourceRect(source.width.toFloat(), source.height.toFloat(), dstW / dstH)

        if (scaledSigma <= 0.5f) {
            canvas.drawImageRect(source, coverSrc, Rect.makeWH(dstW, dstH), SamplingMode.LINEAR, null, true)
            return
        }

        // Downscale by up to 4x for fast, ultra-smooth bokeh blur while keeping at least 160px on the shorter side.
        val minEdge = min(targetWidth, targetHeight)
        val downscale = min(4f, max(1f, minEdge / 160f))
        val bgW = max(1, (dstW / downscale).roundToInt())
        val bgH = max(1, (dstH / downscale).roundToInt())
        val effectiveSigma = (scaledSigma / downscale).coerceAtLeast(0.5f)

        val smallCropped = Surface.makeRasterN32Premul(bgW, bgH).use { smallSurf ->
            smallSurf.canvas.drawImageRect(
                source,
                coverSrc,
                Rect.makeWH(bgW.toFloat(), bgH.toFloat()),
                SamplingMode.LINEAR,
                null,
                true,
            )
            smallSurf.makeImageSnapshot()
        }

        val smallBlurred = smallCropped.use { cropped ->
            Surface.makeRasterN32Premul(bgW, bgH).use { blurSurf ->
                Paint().use { blurPaint ->
                    ImageFilter.makeBlur(effectiveSigma, effectiveSigma, FilterTileMode.CLAMP).use { filter ->
                        blurPaint.imageFilter = filter
                        blurSurf.canvas.drawImage(cropped, 0f, 0f, blurPaint)
                    }
                }
                blurSurf.makeImageSnapshot()
            }
        }

        smallBlurred.use { blurred ->
            canvas.drawImageRect(
                blurred,
                Rect.makeWH(bgW.toFloat(), bgH.toFloat()),
                Rect.makeWH(dstW, dstH),
                SamplingMode.LINEAR,
                null,
                true,
            )
        }
    }

    internal fun computeCoverSourceRect(srcW: Float, srcH: Float, targetAspect: Float): Rect {
        val srcAspect = srcW / srcH
        return if (srcAspect > targetAspect) {
            // Source is wider than target: crop left/right
            val cropW = srcH * targetAspect
            val left = (srcW - cropW) / 2f
            Rect.makeXYWH(left, 0f, cropW, srcH)
        } else {
            // Source is taller than target: crop top/bottom
            val cropH = srcW / targetAspect
            val top = (srcH - cropH) / 2f
            Rect.makeXYWH(0f, top, srcW, cropH)
        }
    }

    private fun applyOriginTransform(source: Image, origin: EncodedOrigin): Image {
        val w = source.width
        val h = source.height
        val swapDimensions = origin == EncodedOrigin.LEFT_TOP ||
            origin == EncodedOrigin.RIGHT_TOP ||
            origin == EncodedOrigin.RIGHT_BOTTOM ||
            origin == EncodedOrigin.LEFT_BOTTOM

        val outW = if (swapDimensions) h else w
        val outH = if (swapDimensions) w else h

        return Surface.makeRasterN32Premul(outW, outH).use { surf ->
            val canvas = surf.canvas
            canvas.save()
            when (origin) {
                EncodedOrigin.UNUSED,
                EncodedOrigin.TOP_LEFT,
                -> Unit
                EncodedOrigin.TOP_RIGHT -> {
                    canvas.translate(outW.toFloat(), 0f)
                    canvas.scale(-1f, 1f)
                }
                EncodedOrigin.BOTTOM_RIGHT -> {
                    canvas.translate(outW.toFloat(), outH.toFloat())
                    canvas.rotate(180f)
                }
                EncodedOrigin.BOTTOM_LEFT -> {
                    canvas.translate(0f, outH.toFloat())
                    canvas.scale(1f, -1f)
                }
                EncodedOrigin.LEFT_TOP -> {
                    canvas.rotate(90f)
                    canvas.scale(1f, -1f)
                }
                EncodedOrigin.RIGHT_TOP -> {
                    canvas.translate(outW.toFloat(), 0f)
                    canvas.rotate(90f)
                }
                EncodedOrigin.RIGHT_BOTTOM -> {
                    canvas.translate(outW.toFloat(), outH.toFloat())
                    canvas.rotate(270f)
                    canvas.scale(1f, -1f)
                }
                EncodedOrigin.LEFT_BOTTOM -> {
                    canvas.translate(0f, outH.toFloat())
                    canvas.rotate(270f)
                }
            }
            canvas.drawImage(source, 0f, 0f)
            canvas.restore()
            surf.makeImageSnapshot()
        }
    }
}

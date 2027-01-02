package com.winwell.render

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Path
import org.jetbrains.skia.Point
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Low-poly collage backdrop ported from AWell (https://github.com/zerofancy/awell).
 *
 * The effect is deterministic: the same photo and target size always produce the same
 * backdrop, so live preview redraws while dragging sliders do not make the background flicker.
 */
internal object BackgroundEffects {

    private const val SAMPLE_SIZE = 64
    private const val LOW_POLY_SEED = 123
    private const val FALLBACK_COLOR = 0xFF53646B.toInt()
    private const val DARK_TONE = 0xFF161E22.toInt()
    private const val LIGHT_TONE = 0xFFD3D0C3.toInt()

    /** Aspect-aware grid of irregular triangles colored from the photo palette. */
    fun drawLowPoly(canvas: Canvas, targetWidth: Int, targetHeight: Int, palette: List<Int>) {
        val width = targetWidth.toFloat()
        val height = targetHeight.toFloat()
        val random = Random(LOW_POLY_SEED)
        val columns = if (targetWidth >= targetHeight) {
            6
        } else {
            (6f * targetWidth / targetHeight).roundToInt().coerceIn(2, 6)
        }
        val rows = if (targetHeight >= targetWidth) {
            6
        } else {
            (6f * targetHeight / targetWidth).roundToInt().coerceIn(2, 6)
        }
        val cellWidth = width / columns
        val cellHeight = height / rows
        val points = List(rows + 1) { y ->
            List(columns + 1) { x ->
                val px = x * cellWidth +
                    if (x in 1 until columns) (random.nextFloat() - 0.5f) * cellWidth * 0.55f else 0f
                val py = y * cellHeight +
                    if (y in 1 until rows) (random.nextFloat() - 0.5f) * cellHeight * 0.55f else 0f
                px to py
            }
        }
        Paint().use { base ->
            base.color = palette[0]
            canvas.drawRect(Rect.makeWH(width, height), base)
        }
        for (y in 0 until rows) {
            for (x in 0 until columns) {
                val a = points[y][x]
                val b = points[y][x + 1]
                val c = points[y + 1][x]
                val d = points[y + 1][x + 1]
                val triangles = if (random.nextBoolean()) {
                    listOf(listOf(a, b, c), listOf(b, d, c))
                } else {
                    listOf(listOf(a, b, d), listOf(a, d, c))
                }
                for (triangle in triangles) {
                    val color = mix(palette[random.nextInt(palette.size)], palette[0], 0.35f)
                    val path = Path.Polygon(
                        arrayOf(
                            Point(triangle[0].first, triangle[0].second),
                            Point(triangle[1].first, triangle[1].second),
                            Point(triangle[2].first, triangle[2].second),
                        ),
                        isClosed = true,
                    )
                    path.use { trianglePath ->
                        Paint().use { paint ->
                            paint.isAntiAlias = true
                            paint.color = color
                            // Sub-pixel overlap prevents hairline gaps without outlining the triangles.
                            paint.mode = PaintMode.STROKE_AND_FILL
                            paint.strokeWidth = 1f
                            canvas.drawPath(trianglePath, paint)
                        }
                    }
                }
            }
        }
    }

    /** Bounded sample of the whole photo, preserving alpha for palette weighting. */
    internal fun samplePixels(source: Image, size: Int = SAMPLE_SIZE): IntArray {
        val pixels = IntArray(size * size)
        Surface.makeRasterN32Premul(size, size).use { surface ->
            surface.canvas.clear(Color.TRANSPARENT)
            surface.canvas.drawImageRect(
                source,
                Rect.makeWH(source.width.toFloat(), source.height.toFloat()),
                Rect.makeWH(size.toFloat(), size.toFloat()),
                SamplingMode.LINEAR,
                null,
                true,
            )
            surface.makeImageSnapshot().use { snapshot ->
                val bitmap = Bitmap.makeFromImage(snapshot)
                try {
                    for (y in 0 until size) {
                        for (x in 0 until size) {
                            pixels[y * size + x] = bitmap.getColor(x, y)
                        }
                    }
                } finally {
                    bitmap.close()
                }
            }
        }
        return pixels
    }

    /** Four muted palette colors derived from the whole photo. */
    internal fun paletteFor(source: Image): List<Int> =
        extractPalette(samplePixels(source)).map(::muted)

    internal fun extractPalette(pixels: IntArray): List<Int> {
        // Three bits per channel. Alpha weights avoid transparent RGB polluting the palette.
        val weight = IntArray(512)
        val red = LongArray(512)
        val green = LongArray(512)
        val blue = LongArray(512)
        for (pixel in pixels) {
            val alpha = pixel ushr 24
            if (alpha < 32) continue
            val r = pixel ushr 16 and 255
            val g = pixel ushr 8 and 255
            val b = pixel and 255
            val bucket = ((r shr 5) shl 6) or ((g shr 5) shl 3) or (b shr 5)
            weight[bucket] += alpha
            red[bucket] += r.toLong() * alpha
            green[bucket] += g.toLong() * alpha
            blue[bucket] += b.toLong() * alpha
        }
        val result = mutableListOf<Int>()
        val buckets = weight.indices.filter { weight[it] > 0 }
            .sortedWith(compareByDescending<Int> { weight[it] }.thenBy { it })
        for (bucket in buckets) {
            val color = rgb(
                (red[bucket] / weight[bucket]).toInt(),
                (green[bucket] / weight[bucket]).toInt(),
                (blue[bucket] / weight[bucket]).toInt(),
            )
            if (result.all { distance(it, color) > 48 * 48 }) result.add(color)
            if (result.size == 4) break
        }
        if (result.isEmpty()) result.add(FALLBACK_COLOR)
        // Gentle tonal variants keep monochrome photos from producing a flat geometric background.
        val dominant = result.first()
        while (result.size < 4) {
            result.add(mix(dominant, if (result.size % 2 == 0) DARK_TONE else LIGHT_TONE, 0.18f))
        }
        return result.toList()
    }

    /** Desaturate and slightly darken a palette color without touching the foreground image. */
    internal fun muted(color: Int): Int {
        val r = color ushr 16 and 255
        val g = color ushr 8 and 255
        val b = color and 255
        val luminance = 0.2126f * r + 0.7152f * g + 0.0722f * b
        fun channel(value: Int): Int =
            ((luminance + (value - luminance) * 0.75f) * 0.76f).roundToInt().coerceIn(0, 255)
        return rgb(channel(r), channel(g), channel(b))
    }

    internal fun mix(first: Int, second: Int, amount: Float): Int {
        fun channel(shift: Int): Int = (
            (first ushr shift and 255) * (1f - amount) +
                (second ushr shift and 255) * amount
            ).roundToInt().coerceIn(0, 255)
        return rgb(channel(16), channel(8), channel(0))
    }

    private fun distance(first: Int, second: Int): Int {
        var total = 0
        for (shift in intArrayOf(16, 8, 0)) {
            val delta = (first ushr shift and 255) - (second ushr shift and 255)
            total += delta * delta
        }
        return total
    }

    private fun rgb(red: Int, green: Int, blue: Int): Int =
        (255 shl 24) or (red.coerceIn(0, 255) shl 16) or (green.coerceIn(0, 255) shl 8) or blue.coerceIn(0, 255)
}

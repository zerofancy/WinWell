package com.winwell.render

import com.winwell.config.BackgroundStyle
import com.winwell.config.RenderParams
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WallpaperRendererTest {

    private fun solidTestImage(width: Int, height: Int, rgb: Int): Image {
        return Surface.makeRasterN32Premul(width, height).use { surf ->
            Paint().use { paint ->
                paint.color = rgb
                surf.canvas.drawRect(Rect.makeWH(width.toFloat(), height.toFloat()), paint)
            }
            surf.makeImageSnapshot()
        }
    }

    private fun readPixel(image: Image, x: Int, y: Int): Int {
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo.makeN32Premul(image.width, image.height))
        assertTrue(image.readPixels(bitmap, 0, 0))
        val color = bitmap.getColor(x, y)
        bitmap.close()
        return color
    }

    /** Reads the whole image once as ARGB pixels so margin scans stay fast. */
    private fun imagePixels(image: Image): IntArray {
        val bitmap = Bitmap.makeFromImage(image)
        try {
            val info = ImageInfo(image.width, image.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
            val bytes = bitmap.readPixels(info, image.width * 4) ?: error("Failed to read rendered pixels")
            val pixels = IntArray(image.width * image.height)
            var index = 0
            for (p in pixels.indices) {
                val r = bytes[index].toInt() and 255
                val g = bytes[index + 1].toInt() and 255
                val b = bytes[index + 2].toInt() and 255
                val a = bytes[index + 3].toInt() and 255
                pixels[p] = (a shl 24) or (r shl 16) or (g shl 8) or b
                index += 4
            }
            return pixels
        } finally {
            bitmap.close()
        }
    }

    @Test
    fun `portrait image renders centered with non-black darkened blurred backdrop`() {
        val brightBlue = Color.makeRGB(60, 140, 230)
        val portrait = solidTestImage(600, 1000, brightBlue)
        val params = RenderParams(
            blurSigma = 45f,
            backgroundDarken = 0.30f,
            foregroundPaddingPercent = 0f,
            enableDropShadow = true,
        )

        val output = portrait.use { WallpaperRenderer.render(it, 1920, 1080, params) }
        output.use { img ->
            assertEquals(1920, img.width)
            assertEquals(1080, img.height)

            // Center pixel should be the original bright blue foreground
            val centerPixel = readPixel(img, 960, 540)
            val centerBlue = Color.getB(centerPixel)
            assertTrue(centerBlue > 210, "Expected bright blue center foreground, got B=$centerBlue")

            // Left margin pixel (x=80) is outside the centered portrait (~648px wide -> left ~636px)
            // It must carry the blurred+darkened blue backdrop, NOT pure black!
            val sidePixel = readPixel(img, 80, 540)
            val sideBlue = Color.getB(sidePixel)
            assertTrue(sideBlue in 100..190, "Expected darkened blurred blue backdrop on side margin, got B=$sideBlue")
            assertTrue(sideBlue < centerBlue, "Backdrop should be visibly darkened compared to foreground")
        }
    }

    @Test
    fun `ultrawide image fills top and bottom margins with blurred backdrop`() {
        val warmOrange = Color.makeRGB(230, 120, 40)
        val ultraWide = solidTestImage(2400, 600, warmOrange)
        val params = RenderParams(blurSigma = 35f, backgroundDarken = 0.25f)

        val output = ultraWide.use { WallpaperRenderer.render(it, 1280, 720, params) }
        output.use { img ->
            assertEquals(1280, img.width)
            assertEquals(720, img.height)

            val topMarginPixel = readPixel(img, 640, 30)
            val topRed = Color.getR(topMarginPixel)
            assertTrue(topRed > 110, "Top margin should contain blurred orange backdrop, got R=$topRed")
        }
    }

    @Test
    fun `renderToFile writes valid PNG with exact target dimensions`() {
        val tempDir = Files.createTempDirectory("winwell-render-test")
        try {
            val sourcePath = tempDir.resolve("src.png")
            val outputPath = tempDir.resolve("out.png")

            val srcBytes = solidTestImage(400, 800, Color.makeRGB(90, 180, 120)).use { img ->
                img.encodeToData()!!.bytes
            }
            Files.write(sourcePath, srcBytes)

            WallpaperRenderer.renderToFile(sourcePath, 1280, 720, RenderParams(), outputPath)
            assertTrue(Files.exists(outputPath))
            assertTrue(Files.size(outputPath) > 0)

            WallpaperRenderer.loadOrientedImage(outputPath).use { decoded ->
                assertEquals(1280, decoded.width)
                assertEquals(720, decoded.height)
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `computeCoverSourceRect centers crop accurately`() {
        // 16:9 image cropped to 1:1 square should crop left & right equally
        val squareFromWide = WallpaperRenderer.computeCoverSourceRect(1600f, 900f, 1f)
        assertEquals(350f, squareFromWide.left, 0.5f)
        assertEquals(900f, squareFromWide.width, 0.5f)
        assertEquals(900f, squareFromWide.height, 0.5f)

        // 9:16 image cropped to 16:9 should crop top & bottom equally
        val wideFromTall = WallpaperRenderer.computeCoverSourceRect(900f, 1600f, 16f / 9f)
        assertEquals(0f, wideFromTall.left, 0.5f)
        assertEquals(900f, wideFromTall.width, 0.5f)
        assertEquals(506.25f, wideFromTall.height, 0.5f)
    }

    @Test
    fun `low poly background produces varied palette triangles in margins`() {
        val portrait = solidTestImage(600, 1000, Color.makeRGB(60, 140, 230))
        val params = RenderParams(backgroundStyle = BackgroundStyle.LOW_POLY, enableDropShadow = false)
        portrait.use { source ->
            WallpaperRenderer.render(source, 1920, 1080, params).use { output ->
                val pixels = imagePixels(output)
                val center = pixels[540 * 1920 + 960]
                assertTrue(Color.getB(center) > 210, "Foreground should stay intact")

                val colors = mutableSetOf<Int>()
                for (y in 10 until 1080 step 12) {
                    for (x in 10 until 620 step 12) {
                        colors.add(pixels[y * 1920 + x])
                    }
                }
                assertTrue(colors.size > 1, "Low-poly background should use multiple palette colors")
                assertTrue(Color.BLACK !in colors, "Low-poly background should cover the canvas without black gaps")
            }
        }
    }

    @Test
    fun `low poly background renders deterministically`() {
        val portrait = solidTestImage(600, 1000, Color.makeRGB(60, 140, 230))
        portrait.use { source ->
            val params = RenderParams(backgroundStyle = BackgroundStyle.LOW_POLY)
            val first = WallpaperRenderer.renderPreviewBytes(source, 640, 360, params)
            val second = WallpaperRenderer.renderPreviewBytes(source, 640, 360, params)
            assertContentEquals(first, second, "Low-poly background should render deterministically")
        }
    }

    @Test
    fun `palette extraction ignores transparent pixels and falls back deterministically`() {
        val transparent = IntArray(64 * 64) { 0x00FFFFFF }
        val fallback = BackgroundEffects.extractPalette(transparent)
        assertEquals(4, fallback.size)
        assertEquals(0xFF53646B.toInt(), fallback.first())

        val opaque = IntArray(64 * 64) { Color.makeARGB(255, 60, 140, 230) }
        val palette = BackgroundEffects.extractPalette(opaque)
        assertEquals(4, palette.size)
        assertEquals(palette, BackgroundEffects.extractPalette(opaque))
    }
}

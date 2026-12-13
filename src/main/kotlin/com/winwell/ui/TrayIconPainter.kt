package com.winwell.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import java.awt.BasicStroke
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.awt.Color as AwtColor

/**
 * Vector-drawn application & tray icon representing a centered framed wallpaper over a soft blurred backdrop.
 */
object WinWellIconPainter : Painter() {
    override val intrinsicSize: Size = Size(64f, 64f)

    override fun DrawScope.onDraw() {
        val w = size.width
        val h = size.height
        val radius = w * 0.22f

        // Outer blurred-backdrop gradient
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF264E86), Color(0xFF4F8FC0), Color(0xFF1A2942)),
                start = Offset(0f, 0f),
                end = Offset(w, h),
            ),
            size = size,
            cornerRadius = CornerRadius(radius, radius),
        )

        // Centered portrait card
        val cardW = w * 0.50f
        val cardH = h * 0.68f
        val cardLeft = (w - cardW) / 2f
        val cardTop = (h - cardH) / 2f
        val cardRadius = w * 0.08f

        // Subtle card shadow
        drawRoundRect(
            color = Color(0x66000000),
            topLeft = Offset(cardLeft + w * 0.02f, cardTop + h * 0.04f),
            size = Size(cardW, cardH),
            cornerRadius = CornerRadius(cardRadius, cardRadius),
        )

        // Card sky
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF8FD3FE), Color(0xFF478ED1)),
                startY = cardTop,
                endY = cardTop + cardH,
            ),
            topLeft = Offset(cardLeft, cardTop),
            size = Size(cardW, cardH),
            cornerRadius = CornerRadius(cardRadius, cardRadius),
        )

        // Sun dot
        drawCircle(
            color = Color(0xFFFFE599),
            radius = cardW * 0.16f,
            center = Offset(cardLeft + cardW * 0.70f, cardTop + cardH * 0.28f),
        )

        // Minimal mountain silhouette
        val mountain = Path().apply {
            moveTo(cardLeft, cardTop + cardH)
            lineTo(cardLeft, cardTop + cardH * 0.72f)
            lineTo(cardLeft + cardW * 0.38f, cardTop + cardH * 0.48f)
            lineTo(cardLeft + cardW * 0.68f, cardTop + cardH * 0.70f)
            lineTo(cardLeft + cardW * 0.85f, cardTop + cardH * 0.58f)
            lineTo(cardLeft + cardW, cardTop + cardH * 0.74f)
            lineTo(cardLeft + cardW, cardTop + cardH)
            close()
        }
        drawPath(mountain, color = Color(0xFF1B3452))
    }

    /**
     * Renders a crisp anti-aliased ARGB BufferedImage for java.awt.TrayIcon on HiDPI displays.
     */
    fun renderAwtImage(sizePx: Int = 64): BufferedImage {
        val img = BufferedImage(sizePx, sizePx, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)

            val w = sizePx.toFloat()
            val h = sizePx.toFloat()
            val radius = w * 0.44f

            // Outer backdrop gradient
            g.paint = GradientPaint(0f, 0f, AwtColor(0x26, 0x4E, 0x86), w, h, AwtColor(0x1A, 0x29, 0x42))
            g.fill(RoundRectangle2D.Float(0f, 0f, w, h, radius, radius))

            // Centered portrait card
            val cardW = w * 0.50f
            val cardH = h * 0.68f
            val cardLeft = (w - cardW) / 2f
            val cardTop = (h - cardH) / 2f
            val cardArc = w * 0.16f

            // Shadow
            g.color = AwtColor(0, 0, 0, 100)
            g.fill(RoundRectangle2D.Float(cardLeft + w * 0.02f, cardTop + h * 0.04f, cardW, cardH, cardArc, cardArc))

            // Card sky
            val cardShape = RoundRectangle2D.Float(cardLeft, cardTop, cardW, cardH, cardArc, cardArc)
            g.paint = GradientPaint(
                cardLeft,
                cardTop,
                AwtColor(0x8F, 0xD3, 0xFE),
                cardLeft,
                cardTop + cardH,
                AwtColor(0x47, 0x8E, 0xD1),
            )
            g.fill(cardShape)

            // Clip inside card for sun and mountain
            val oldClip = g.clip
            g.clip = cardShape

            val sunR = cardW * 0.16f
            val sunCx = cardLeft + cardW * 0.70f
            val sunCy = cardTop + cardH * 0.28f
            g.color = AwtColor(0xFF, 0xE5, 0x99)
            g.fill(Ellipse2D.Float(sunCx - sunR, sunCy - sunR, sunR * 2f, sunR * 2f))

            val mountain = Path2D.Float().apply {
                moveTo(cardLeft, cardTop + cardH)
                lineTo(cardLeft, cardTop + cardH * 0.72f)
                lineTo(cardLeft + cardW * 0.38f, cardTop + cardH * 0.48f)
                lineTo(cardLeft + cardW * 0.68f, cardTop + cardH * 0.70f)
                lineTo(cardLeft + cardW * 0.85f, cardTop + cardH * 0.58f)
                lineTo(cardLeft + cardW, cardTop + cardH * 0.74f)
                lineTo(cardLeft + cardW, cardTop + cardH)
                closePath()
            }
            g.color = AwtColor(0x1B, 0x34, 0x52)
            g.fill(mountain)

            g.clip = oldClip
            g.stroke = BasicStroke(1f)
        } finally {
            g.dispose()
        }
        return img
    }
}

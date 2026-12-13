package com.winwell.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter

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
}

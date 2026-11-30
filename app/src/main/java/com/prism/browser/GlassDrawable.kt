package com.prism.browser

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Liquid-glass surface: frosted tint, bright diagonal rim light and a soft top sheen.
 * Shaders are built once when the bounds change, so draw() allocates nothing.
 */
class GlassDrawable(private val density: Float, private val radiusDp: Float = 30f) : Drawable() {
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(34, 28, 30, 40) }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
    }
    private val outer = RectF()
    private val rimBox = RectF()
    private val sheenBox = RectF()
    private var r = 0f

    override fun onBoundsChange(b: Rect) {
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        r = minOf(radiusDp * density, h / 2f, w / 2f)
        val half = rim.strokeWidth / 2f
        val lift = 2.5f * density
        outer.set(b)
        rimBox.set(b.left + half, b.top + half, b.right - half, b.bottom - half)
        sheenBox.set(b.left + lift, b.top + lift * 0.6f, b.right - lift, b.top + h * 0.52f)
        val white = Color.argb(255, 255, 255, 255)
        val clear = Color.argb(0, 255, 255, 255)
        body.shader = LinearGradient(
            0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
            Color.argb(46, 255, 255, 255), Color.argb(10, 255, 255, 255), Shader.TileMode.CLAMP
        )
        sheen.shader = LinearGradient(
            0f, sheenBox.top, 0f, sheenBox.bottom,
            Color.argb(72, 255, 255, 255), clear, Shader.TileMode.CLAMP
        )
        rim.shader = LinearGradient(
            b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(),
            intArrayOf(white and 0xEBFFFFFF.toInt(), Color.argb(28, 255, 255, 255), Color.argb(28, 255, 255, 255), Color.argb(150, 255, 255, 255)),
            floatArrayOf(0f, 0.32f, 0.68f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRoundRect(outer, r, r, tint)
        canvas.drawRoundRect(outer, r, r, body)
        canvas.drawRoundRect(sheenBox, r * 0.8f, r * 0.8f, sheen)
        val rr = r - rim.strokeWidth / 2f
        canvas.drawRoundRect(rimBox, rr, rr, rim)
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, r)
        outline.setAlpha(0.45f)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

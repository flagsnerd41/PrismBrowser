package com.prism.browser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.Interpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import kotlin.math.abs

/** Enable AGSL edge-refraction lens on the glass backdrop layer (Android 13+ only). */
internal const val LENS_EFFECT = true

/** Backdrop blur radius for glass pills / popups. Lower = clearer liquid glass, higher = frostier. */
internal const val GLASS_BLUR_RADIUS = 8f

/** Refined obsidian-violet liquid glass tints. */
internal val GLASS_TINT_BAR = Color.argb(92, 68, 56, 152)
internal val GLASS_TINT_HEADER = Color.argb(72, 128, 112, 224)
internal val GLASS_TINT_POPUP = Color.argb(182, 22, 20, 44)
internal val GLASS_TINT_ACTIVE = Color.argb(128, 142, 116, 255)

/** Palette tokens. */
internal val PRISM_BG = Color.rgb(10, 11, 20)
internal val PRISM_MUTED = Color.rgb(162, 166, 186)
internal val PRISM_ACCENT = Color.rgb(196, 181, 253)     // soft violet
internal val PRISM_CYAN = Color.rgb(125, 211, 252)       // crystal cyan
internal val PRISM_ROSE = Color.rgb(240, 171, 252)       // prism rose

/** Damped spring curve for fluid liquid-glass morphing. */
internal class SpringInterpolator : Interpolator {
    override fun getInterpolation(t: Float): Float {
        if (t >= 1f) return 1f
        return (1.0 - Math.exp(-7.0 * t) * Math.cos(10.0 * t)).toFloat()
    }
}

/**
 * Upgraded liquid-glass surface with:
 * - translucent colored glass body
 * - soft vertical inner sheen
 * - top specular meniscus highlight
 * - iridescent prismatic rim (pearl white → soft violet → crystal cyan → rose)
 */
internal class LiquidGlassDrawable(
    context: Context,
    tintColor: Int,
    private val cornerDp: Float = -1f,
    private val iridescent: Boolean = true,
    private val rimWidthDp: Float = 1.25f
) : android.graphics.drawable.Drawable() {
    private val d = context.resources.displayMetrics.density
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tintColor }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = rimWidthDp * d
    }
    private val innerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * d
    }
    private val rect = RectF()
    private val sheenRect = RectF()
    private val rimRect = RectF()
    private val innerRect = RectF()
    private var radius = 0f

    fun setTintColor(color: Int) {
        tint.color = color
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        radius = if (cornerDp >= 0f) cornerDp * d else minOf(w, h) / 2f
        val l = bounds.left.toFloat()
        val t = bounds.top.toFloat()
        val r = bounds.right.toFloat()
        val b = bounds.bottom.toFloat()
        rect.set(l, t, r, b)

        body.shader = LinearGradient(
            0f, t, 0f, b,
            Color.argb(66, 255, 255, 255),
            Color.argb(10, 196, 181, 253),
            Shader.TileMode.CLAMP
        )
        sheen.shader = LinearGradient(
            0f, t, 0f, t + h * 0.46f,
            Color.argb(92, 255, 255, 255),
            Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP
        )
        rim.shader = if (iridescent) {
            LinearGradient(
                l, t, r, b,
                intArrayOf(
                    Color.argb(245, 255, 255, 255),
                    Color.argb(135, 196, 181, 253),
                    Color.argb(56, 125, 211, 252),
                    Color.argb(120, 240, 171, 252),
                    Color.argb(200, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.24f, 0.52f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            LinearGradient(
                l, t, r, b,
                intArrayOf(
                    Color.argb(230, 255, 255, 255),
                    Color.argb(40, 255, 255, 255),
                    Color.argb(40, 255, 255, 255),
                    Color.argb(165, 255, 255, 255)
                ),
                floatArrayOf(0f, 0.35f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        innerGlow.shader = LinearGradient(
            0f, t, 0f, b,
            Color.argb(52, 255, 255, 255),
            Color.argb(26, 125, 211, 252),
            Shader.TileMode.CLAMP
        )

        val inset = 1.6f * d
        sheenRect.set(l + inset, t + inset, r - inset, t + h * 0.46f)
        val half = rim.strokeWidth / 2f
        rimRect.set(l + half, t + half, r - half, b - half)
        val innerInset = rim.strokeWidth + 1.0f * d
        innerRect.set(l + innerInset, t + innerInset, r - innerInset, b - innerInset)
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        canvas.drawRoundRect(rect, radius, radius, tint)
        canvas.drawRoundRect(rect, radius, radius, body)
        val sheenR = (radius - 1.6f * d).coerceAtLeast(0f)
        canvas.drawRoundRect(sheenRect, sheenR, sheenR, sheen)
        val innerR = (radius - rim.strokeWidth - 1.0f * d).coerceAtLeast(0f)
        canvas.drawRoundRect(innerRect, innerR, innerR, innerGlow)
        val rimR = (radius - rim.strokeWidth / 2f).coerceAtLeast(0f)
        canvas.drawRoundRect(rimRect, rimR, rimR, rim)
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radius)
        outline.alpha = 0.55f
    }

    override fun setAlpha(alpha: Int) {
        tint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

private const val LENS_AGSL = """
uniform shader content;
uniform float2 viewSize;
uniform float cornerR;
half4 main(float2 fc) {
    float2 c = viewSize * 0.5;
    float2 p = fc - c;
    float2 q = abs(p) - (c - float2(cornerR));
    float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - cornerR;
    float t = clamp(-d / 18.0, 0.0, 1.0);
    float bend = 8.5 * 4.0 * t * (1.0 - t);
    float2 dir = normalize(-p + float2(0.001));
    float2 uv = fc + dir * bend;
    half4 r = content.eval(uv + dir * 1.1);
    half4 g = content.eval(uv);
    half4 b = content.eval(uv - dir * 1.1);
    return half4(r.r, g.g, b.b, g.a);
}
"""

/**
 * Liquid-glass container that keeps foreground content (text, icons, lists) razor sharp:
 * - Child 0 is the backdrop [BlurView], which alone receives the Android 13+ AGSL refraction lens.
 * - All views added by callers are placed in [contentContainer] on top of the blurred backdrop.
 * - Also supports horizontal swipe gestures for Safari-style tab switching.
 */
internal class GlassPillLayout(
    context: Context,
    tintColor: Int = GLASS_TINT_BAR,
    private val cornerDp: Float = -1f,
    iridescent: Boolean = true
) : FrameLayout(context) {
    val backdrop = BlurView(context)
    val contentContainer = FrameLayout(context)
    val glassDrawable = LiquidGlassDrawable(context, tintColor, cornerDp, iridescent)

    var onSwipe: ((Int) -> Unit)? = null
    var swipeEnabled: () -> Boolean = { false }

    private var lensShader: Any? = null
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val d = context.resources.displayMetrics.density

    init {
        background = glassDrawable
        clipToOutline = true
        elevation = 10f * d
        super.addView(backdrop, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        super.addView(contentContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun bindBlur(target: BlurTarget, clearDrawable: android.graphics.drawable.Drawable?, radius: Float = GLASS_BLUR_RADIUS) {
        backdrop.setupWith(target)
            .setFrameClearDrawable(clearDrawable)
            .setBlurRadius(radius.coerceIn(1f, 25f))
            .setOverlayColor(Color.argb(46, 54, 44, 128))
    }

    override fun addView(child: View?) {
        if (child != null && child !== backdrop && child !== contentContainer) {
            contentContainer.addView(child)
        } else {
            super.addView(child)
        }
    }

    override fun addView(child: View?, params: android.view.ViewGroup.LayoutParams?) {
        if (child != null && child !== backdrop && child !== contentContainer) {
            contentContainer.addView(child, params)
        } else {
            super.addView(child, params)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateBackdropLens(w, h)
    }

    private fun updateBackdropLens(w: Int, h: Int) {
        if (!LENS_EFFECT || Build.VERSION.SDK_INT < 33 || w <= 0 || h <= 0) return
        try {
            val shader = (lensShader as? RuntimeShader) ?: RuntimeShader(LENS_AGSL).also { lensShader = it }
            shader.setFloatUniform("viewSize", w.toFloat(), h.toFloat())
            val cornerPx = if (cornerDp >= 0f) cornerDp * d else minOf(w, h) / 2f
            shader.setFloatUniform("cornerR", cornerPx)
            backdrop.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
        } catch (_: Throwable) {
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (onSwipe == null) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (swipeEnabled() && abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> translationX = (ev.rawX - downX) * 0.48f
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dx = ev.rawX - downX
                dragging = false
                animate().translationX(0f).setDuration(420)
                    .setInterpolator(OvershootInterpolator(2f)).start()
                if (ev.actionMasked == MotionEvent.ACTION_UP && abs(dx) > width * 0.25f) {
                    onSwipe?.invoke(if (dx < 0) 1 else -1)
                }
            }
        }
        return true
    }
}

/** Crisp vector icon view drawn in code, with live tab count badge and filled states. */
internal class IconButtonView(context: Context, var icon: String) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.9f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val path = Path()
    private var badgeCount: Int = 1

    fun setInkColor(color: Int) {
        paint.color = color
        textPaint.color = color
        invalidate()
    }

    fun setIconName(name: String) {
        if (icon != name) {
            icon = name
            invalidate()
        }
    }

    fun setTabCount(count: Int) {
        if (badgeCount != count) {
            badgeCount = count
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val save = canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        paint.strokeWidth = 1.85f
        paint.style = Paint.Style.STROKE
        path.reset()
        when (icon) {
            "back" -> {
                path.moveTo(4f, 0f); path.lineTo(-4f, 0f)
                path.moveTo(-4f, 0f); path.lineTo(0.2f, -4.2f)
                path.moveTo(-4f, 0f); path.lineTo(0.2f, 4.2f)
                canvas.drawPath(path, paint)
            }
            "forward" -> {
                path.moveTo(-4f, 0f); path.lineTo(4f, 0f)
                path.moveTo(4f, 0f); path.lineTo(-0.2f, -4.2f)
                path.moveTo(4f, 0f); path.lineTo(-0.2f, 4.2f)
                canvas.drawPath(path, paint)
            }
            "bookmark" -> {
                path.moveTo(-4.2f, -6.2f); path.lineTo(4.2f, -6.2f)
                path.lineTo(4.2f, 6.2f); path.lineTo(0f, 3.2f)
                path.lineTo(-4.2f, 6.2f); path.close()
                canvas.drawPath(path, paint)
            }
            "bookmark_filled" -> {
                val oldColor = paint.color
                paint.style = Paint.Style.FILL
                paint.color = PRISM_ACCENT
                path.moveTo(-4.2f, -6.2f); path.lineTo(4.2f, -6.2f)
                path.lineTo(4.2f, 6.2f); path.lineTo(0f, 3.2f)
                path.lineTo(-4.2f, 6.2f); path.close()
                canvas.drawPath(path, paint)
                paint.color = oldColor
                paint.style = Paint.Style.STROKE
            }
            "reload" -> {
                val oval = RectF(-5.5f, -5.5f, 5.5f, 5.5f)
                canvas.drawArc(oval, 42f, 285f, false, paint)
                path.moveTo(2.4f, -5.3f); path.lineTo(6.1f, -5.3f); path.lineTo(5.4f, -1.7f)
                canvas.drawPath(path, paint)
            }
            "stop" -> {
                path.moveTo(-4.5f, -4.5f); path.lineTo(4.5f, 4.5f)
                path.moveTo(4.5f, -4.5f); path.lineTo(-4.5f, 4.5f)
                canvas.drawPath(path, paint)
            }
            "tabs" -> {
                canvas.drawRoundRect(RectF(-6.2f, -5.8f, 6.2f, 5.8f), 2.8f, 2.8f, paint)
                val label = if (badgeCount > 99) "∞" else badgeCount.toString()
                textPaint.textSize = if (label.length > 1) 6.6f else 7.6f
                val yOffset = -(textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, 0f, yOffset, textPaint)
            }
            "more" -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(-5f, 0f, 1.35f, paint)
                canvas.drawCircle(0f, 0f, 1.35f, paint)
                canvas.drawCircle(5f, 0f, 1.35f, paint)
                paint.style = Paint.Style.STROKE
            }
            "plus" -> {
                path.moveTo(-5.5f, 0f); path.lineTo(5.5f, 0f)
                path.moveTo(0f, -5.5f); path.lineTo(0f, 5.5f)
                canvas.drawPath(path, paint)
            }
            "share" -> {
                canvas.drawRoundRect(RectF(-5.5f, -1.5f, 5.5f, 6.2f), 2f, 2f, paint)
                path.moveTo(0f, 2.2f); path.lineTo(0f, -6.2f)
                path.moveTo(-3.2f, -3.2f); path.lineTo(0f, -6.4f); path.lineTo(3.2f, -3.2f)
                canvas.drawPath(path, paint)
            }
            "desktop" -> {
                canvas.drawRoundRect(RectF(-6.8f, -5.2f, 6.8f, 3.2f), 1.8f, 1.8f, paint)
                path.moveTo(-2.8f, 6.0f); path.lineTo(2.8f, 6.0f)
                path.moveTo(0f, 3.2f); path.lineTo(0f, 6.0f)
                canvas.drawPath(path, paint)
            }
            "history" -> {
                canvas.drawCircle(0f, 0f, 6.0f, paint)
                path.moveTo(0f, -3.2f); path.lineTo(0f, 0.3f); path.lineTo(2.6f, 1.8f)
                canvas.drawPath(path, paint)
            }
            "trash" -> {
                path.moveTo(-5.5f, -4f); path.lineTo(5.5f, -4f)
                path.moveTo(-2.2f, -4f); path.lineTo(-1.6f, -6f); path.lineTo(1.6f, -6f); path.lineTo(2.2f, -4f)
                path.moveTo(-4f, -4f); path.lineTo(-3.2f, 5.8f); path.lineTo(3.2f, 5.8f); path.lineTo(4f, -4f)
                canvas.drawPath(path, paint)
            }
            "lock" -> {
                canvas.drawRoundRect(RectF(-4.2f, -0.5f, 4.2f, 5.6f), 1.6f, 1.6f, paint)
                path.moveTo(-2.6f, -0.5f); path.lineTo(-2.6f, -2.8f)
                path.quadTo(0f, -6.2f, 2.6f, -2.8f)
                path.lineTo(2.6f, -0.5f)
                canvas.drawPath(path, paint)
            }
            "search" -> {
                canvas.drawCircle(-1.2f, -1.2f, 4.8f, paint)
                path.moveTo(2.4f, 2.4f); path.lineTo(6f, 6f)
                canvas.drawPath(path, paint)
            }
        }
        canvas.restoreToCount(save)
    }
}

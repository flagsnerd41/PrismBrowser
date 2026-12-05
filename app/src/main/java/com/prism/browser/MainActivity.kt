package com.prism.browser

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import kotlin.math.abs

/** Set to false to disable the AGSL edge-refraction "lens" on glass pills (Android 13+ only). */
private const val LENS_EFFECT = true

/** Backdrop blur radius for glass pills / popups. Lower = clearer glass, higher = frostier. */
private const val GLASS_BLUR_RADIUS = 4f

/** Colored tint applied to the glass bars (ARGB). Raise alpha for stronger color. */
private val GLASS_TINT = Color.argb(90, 100, 82, 200)
private val GLASS_TINT_POPUP = Color.argb(170, 44, 36, 92)

/** Soft fade behind the top header and bottom toolbar. Raise alpha to make it darker. */
private const val TOP_SHADE_ALPHA = 55      // darkening over the header bar
private const val TOP_FADE_ALPHA = 110      // fade that melts the header into the page
private const val BOTTOM_FADE_ALPHA = 140   // fade behind the bottom toolbar

/** Progressive edge blur (page content blurs more the closer it gets to the screen edge). */
private const val EDGE_BLUR_STRIPS = 7      // more strips = smoother ramp
private const val EDGE_BLUR_MAX_RADIUS = 20f // blur radius at the very edge (max ~25)
private const val EDGE_BLUR_DARKEN = 70     // extra darkening (alpha) of the blur at the very edge

class MainActivity : Activity() {
    private enum class Bar { EXPANDED, COMPACT, EDITING }

    private class TabInfo(var url: String? = null, var title: String? = null, var thumb: Bitmap? = null)

    private lateinit var rootView: FrameLayout
    private lateinit var webView: WebView
    private lateinit var blurTarget: BlurTarget
    private lateinit var addressBar: EditText
    private lateinit var progressTrack: View
    private lateinit var progressFill: View
    private lateinit var progressHost: FrameLayout
    private lateinit var backButton: View
    private lateinit var forwardButton: View
    private lateinit var bookmarkButton: View
    private lateinit var toolbarBlur: BlurView
    private lateinit var navBlur: BlurView
    private lateinit var reloadBlur: BlurView
    private lateinit var toolbar: LinearLayout
    private lateinit var header: FrameLayout
    private lateinit var headerBg: View
    private lateinit var headerShade: View
    private lateinit var topFade: View
    private lateinit var bottomFade: View
    private lateinit var topBlurStack: LinearLayout
    private lateinit var bottomBlurStack: LinearLayout
    private val pendingStrips = mutableListOf<Triple<BlurView, Float, Int>>()
    private lateinit var headerTitle: TextView
    private lateinit var pullBlob: FrameLayout
    private lateinit var pullIcon: View
    private val headerGlass = mutableListOf<LiquidGlassDrawable>()
    private val headerIcons = mutableListOf<View>()
    private val tabs = mutableListOf(TabInfo())
    private var currentTab = 0
    private var desktopMode = false
    private val desktopUserAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private lateinit var toolbarParams: FrameLayout.LayoutParams
    private val prefs by lazy { getSharedPreferences("prism_browser", Context.MODE_PRIVATE) }
    private val ink = Color.rgb(20, 21, 27)
    private val muted = Color.rgb(157, 160, 175)
    private val accent = Color.rgb(190, 174, 255)
    private val baseUiFlags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

    private var statusInsetPx = 0
    private var navInsetPx = 0

    // Morphing toolbar state.
    private var barState = Bar.EXPANDED
    private var sideProgress = 0f
    private var shrinkProgress = 0f
    private var morphAnimator: ValueAnimator? = null
    private var scrollAccum = 0
    private var currentUrl = ""

    // Adaptive header tint.
    private var headerColor = Color.rgb(20, 21, 27)
    private var headerAnim: ValueAnimator? = null

    // Pull to refresh.
    private var pullStartY = -1f
    private var pullProgress = 0f
    private var pulling = false

    // Overlays (tab overview, menu, bookmarks sheet).
    private var activeDismiss: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = baseUiFlags
        buildInterface()
        configureWebView()
        if (savedInstanceState != null) webView.restoreState(savedInstanceState) else loadHome()
    }

    // ---------------------------------------------------------------------------------------
    // Glass building blocks
    // ---------------------------------------------------------------------------------------

    /** Blurred glass pill that samples the webpage behind it (used over page content). */
    private fun glassBlur(tint: Int = GLASS_TINT, cornerDp: Float = -1f): GlassBlurView =
        GlassBlurView(this, if (cornerDp >= 0f) dp(cornerDp.toInt()).toFloat() else -1f).apply {
            background = LiquidGlassDrawable(this@MainActivity, tint, cornerDp)
            clipToOutline = true
            elevation = dp(10).toFloat()
        }

    /** Flat glass pill (no backdrop blur) used on the solid header bar and in overlays. */
    private fun glassFlat(themed: Boolean = true, cornerDp: Float = -1f, tint: Int = Color.argb(70, 160, 140, 255)): FrameLayout {
        val drawable = LiquidGlassDrawable(this, tint, cornerDp)
        if (themed) headerGlass.add(drawable)
        return FrameLayout(this).apply {
            background = drawable
            clipToOutline = true
        }
    }

    private fun bindBlur(pill: BlurView, radius: Float = GLASS_BLUR_RADIUS) {
        pill.setupWith(blurTarget)
            .setFrameClearDrawable(rootView.background)
            .setBlurRadius(radius)
            .setOverlayColor(Color.argb(60, 96, 78, 190))
    }

    /**
     * A stack of stacked BlurViews that fakes a progressive blur: the strip nearest the screen
     * edge is blurred the most, the strip nearest the content is barely blurred, so the blur
     * fades smoothly into the page. Strips are bound to the page after the layout is attached.
     */
    private fun edgeBlurStack(edgeAtTop: Boolean): LinearLayout {
        val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until EDGE_BLUR_STRIPS) {
            // t = 1 at the strip touching the screen edge, ~0 at the strip touching the page.
            val t = if (edgeAtTop) (EDGE_BLUR_STRIPS - i).toFloat() / EDGE_BLUR_STRIPS
            else (i + 1).toFloat() / EDGE_BLUR_STRIPS
            val strip = BlurView(this)
            stack.addView(strip, LinearLayout.LayoutParams(-1, 0, 1f))
            pendingStrips.add(Triple(strip, EDGE_BLUR_MAX_RADIUS * t, (EDGE_BLUR_DARKEN * t).toInt()))
        }
        return stack
    }

    /** Vertical black gradient; [fromAlpha] at the top edge, [toAlpha] at the bottom edge. */
    private fun fadeDrawable(fromAlpha: Int, toAlpha: Int): GradientDrawable {
        val mid = (fromAlpha + toAlpha) / 2
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(fromAlpha, 6, 6, 14),
                Color.argb((mid * 0.55f).toInt(), 6, 6, 14),
                Color.argb(toAlpha, 6, 6, 14)
            )
        )
    }

    private fun addSquish(v: View) {
        v.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    view.animate().scaleX(0.84f).scaleY(0.84f).setDuration(120)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(460)
                        .setInterpolator(OvershootInterpolator(3.2f)).start()
                }
            }
            false
        }
    }

    private fun tick() {
        window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun buildInterface() {
        val root = FrameLayout(this).apply { setBackgroundColor(ink) }
        rootView = root

        // The page. Content starts below the header so nothing collides with it.
        blurTarget = BlurTarget(this)
        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        blurTarget.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(blurTarget, FrameLayout.LayoutParams(-1, -1))

        // ---- Header: solid bar tinted from the page, with glass controls ----
        headerBg = View(this).apply { setBackgroundColor(headerColor) }
        root.addView(headerBg, FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP))

        // Slightly darkens the header bar, and a soft progressive blur + fade melts its lower
        // edge into the page.
        headerShade = View(this).apply { setBackgroundColor(Color.argb(TOP_SHADE_ALPHA, 6, 6, 14)) }
        root.addView(headerShade, FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP))
        topBlurStack = edgeBlurStack(edgeAtTop = true)
        root.addView(topBlurStack, FrameLayout.LayoutParams(-1, dp(50), Gravity.TOP).apply { topMargin = dp(58) })
        topFade = View(this).apply { background = fadeDrawable(TOP_FADE_ALPHA, 0) }
        root.addView(topFade, FrameLayout.LayoutParams(-1, dp(50), Gravity.TOP).apply { topMargin = dp(58) })

        header = FrameLayout(this).apply { setPadding(dp(14), dp(8), dp(14), dp(8)) }

        val markPill = glassFlat()
        val mark = ImageView(this).apply {
            setImageResource(R.drawable.ic_prism_mark)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
        }
        markPill.addView(mark, FrameLayout.LayoutParams(-1, -1))
        markPill.isClickable = true
        markPill.setOnClickListener { goHome() }
        addSquish(markPill)
        header.addView(markPill, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.START or Gravity.CENTER_VERTICAL))

        val titlePill = glassFlat()
        headerTitle = TextView(this).apply {
            text = "Start Page"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(150)
            setPadding(dp(14), 0, dp(14), 0)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        titlePill.addView(headerTitle, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        header.addView(titlePill, FrameLayout.LayoutParams(-2, dp(38), Gravity.CENTER))

        val menuPill = glassFlat()
        val menuButton = makeIconButton("more", Color.TRANSPARENT) { showMenu() }
        headerIcons.add(menuButton)
        menuPill.addView(menuButton, FrameLayout.LayoutParams(-1, -1))
        header.addView(menuPill, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(50)
        })

        val tabsPill = glassFlat()
        val tabsButton = makeIconButton("tabs", Color.TRANSPARENT) { showTabOverview() }
        headerIcons.add(tabsButton)
        tabsPill.addView(tabsButton, FrameLayout.LayoutParams(-1, -1))
        header.addView(tabsPill, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(header, FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP))

        progressTrack = View(this).apply { setBackgroundColor(Color.TRANSPARENT) }
        progressFill = View(this).apply {
            setBackgroundColor(accent)
            visibility = View.GONE
        }
        progressHost = FrameLayout(this)
        progressHost.addView(progressTrack, FrameLayout.LayoutParams(-1, dp(2)))
        progressHost.addView(progressFill, FrameLayout.LayoutParams(0, dp(2)))
        root.addView(progressHost, FrameLayout.LayoutParams(-1, dp(2), Gravity.TOP).apply {
            topMargin = dp(58)
        })

        // ---- Pull to refresh blob ----
        pullBlob = glassFlat()
        pullIcon = IconButtonView(this, "reload")
        headerIcons.add(pullIcon)
        pullBlob.addView(pullIcon, FrameLayout.LayoutParams(-1, -1))
        pullBlob.alpha = 0f
        root.addView(pullBlob, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // ---- Progressive blur + soft dark fade behind the bottom toolbar (under the pills) ----
        bottomBlurStack = edgeBlurStack(edgeAtTop = false)
        root.addView(bottomBlurStack, FrameLayout.LayoutParams(-1, dp(150), Gravity.BOTTOM))
        bottomFade = View(this).apply { background = fadeDrawable(0, BOTTOM_FADE_ALPHA) }
        root.addView(bottomFade, FrameLayout.LayoutParams(-1, dp(150), Gravity.BOTTOM))

        // ---- Floating liquid-glass toolbar ----
        val navPill = glassBlur()
        val addressPill = glassBlur()
        val reloadPill = glassBlur()
        navBlur = navPill
        toolbarBlur = addressPill
        reloadBlur = reloadPill

        val navGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(4), dp(3), dp(4))
        }
        backButton = makeIconButton("back", Color.TRANSPARENT) {
            if (webView.canGoBack()) webView.goBack()
        }
        forwardButton = makeIconButton("forward", Color.TRANSPARENT) {
            if (webView.canGoForward()) webView.goForward()
        }
        navGroup.addView(backButton, LinearLayout.LayoutParams(dp(38), dp(42)))
        navGroup.addView(forwardButton, LinearLayout.LayoutParams(dp(34), dp(42)))
        navPill.addView(navGroup, FrameLayout.LayoutParams(dp(80), -1, Gravity.CENTER))

        val addressGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(4), dp(5), dp(4))
        }
        addressBar = EditText(this).apply {
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
            hint = "Search or enter address"
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(4), 0)
            background = null
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    navigate(addressBar.text.toString())
                    true
                } else false
            }
            setOnFocusChangeListener { _, hasFocus -> onAddressFocusChanged(hasFocus) }
        }
        bookmarkButton = makeIconButton("bookmark", Color.TRANSPARENT) { saveBookmark() }
        bookmarkButton.setOnLongClickListener { showBookmarksSheet(); true }
        addressGroup.addView(addressBar, LinearLayout.LayoutParams(0, dp(42), 1f))
        addressGroup.addView(bookmarkButton, LinearLayout.LayoutParams(dp(38), dp(42)))
        addressPill.addView(addressGroup, FrameLayout.LayoutParams(-1, -1))

        // Swipe the address pill left / right to switch tabs (Safari style).
        addressPill.swipeEnabled = { !addressBar.hasFocus() && barState != Bar.EDITING }
        addressPill.onSwipe = { dir -> swipeTab(dir) }

        val reload = makeIconButton("reload", Color.TRANSPARENT) { webView.reload() }
        reloadPill.addView(reload, FrameLayout.LayoutParams(dp(54), -1, Gravity.CENTER))

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        toolbar.addView(navPill, LinearLayout.LayoutParams(dp(80), dp(54)))
        toolbar.addView(addressPill, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
        toolbar.addView(reloadPill, LinearLayout.LayoutParams(dp(54), dp(54)))

        toolbarParams = FrameLayout.LayoutParams(-1, dp(58), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(14)
            rightMargin = dp(14)
            bottomMargin = dp(22)
        }
        root.addView(toolbar, toolbarParams)

        setContentView(root)

        listOf(navPill, addressPill, reloadPill).forEach { bindBlur(it) }
        pendingStrips.forEach { (strip, radius, darken) ->
            strip.setupWith(blurTarget)
                .setFrameClearDrawable(rootView.background)
                .setBlurRadius(radius.coerceIn(1f, 25f))
                .setOverlayColor(Color.argb(darken, 6, 6, 14))
        }

        root.setOnApplyWindowInsetsListener { _, insets ->
            statusInsetPx = insets.systemWindowInsetTop
            navInsetPx = insets.systemWindowInsetBottom
            val headerBottom = statusInsetPx + dp(58)

            (headerBg.layoutParams as FrameLayout.LayoutParams).also { it.height = headerBottom }
                .let { headerBg.layoutParams = it }
            (headerShade.layoutParams as FrameLayout.LayoutParams).also { it.height = headerBottom }
                .let { headerShade.layoutParams = it }
            (topBlurStack.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = headerBottom }
                .let { topBlurStack.layoutParams = it }
            (topFade.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = headerBottom }
                .let { topFade.layoutParams = it }
            (bottomBlurStack.layoutParams as FrameLayout.LayoutParams).also { it.height = navInsetPx + dp(150) }
                .let { bottomBlurStack.layoutParams = it }
            (bottomFade.layoutParams as FrameLayout.LayoutParams).also { it.height = navInsetPx + dp(150) }
                .let { bottomFade.layoutParams = it }
            (header.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = statusInsetPx }
                .let { header.layoutParams = it }
            (blurTarget.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = headerBottom }
                .let { blurTarget.layoutParams = it }
            (progressHost.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = headerBottom }
                .let { progressHost.layoutParams = it }
            (pullBlob.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = headerBottom + dp(8) }
                .let { pullBlob.layoutParams = it }
            pullBlob.translationY = -dp(46).toFloat()

            toolbarParams.bottomMargin = navInsetPx + dp(14)
            toolbar.layoutParams = toolbarParams
            insets
        }
        root.requestApplyInsets()
        applyHeaderTheme(headerColor)
        applyMorph(0f, 0f)
        updateNavigationButtons()
    }

    // ---------------------------------------------------------------------------------------
    // Adaptive header tint (samples the top edge of the page)
    // ---------------------------------------------------------------------------------------

    private fun applyHeaderTheme(bg: Int) {
        val lum = (0.299f * Color.red(bg) + 0.587f * Color.green(bg) + 0.114f * Color.blue(bg)) / 255f
        val dark = lum < 0.55f
        val inkColor = if (dark) Color.WHITE else Color.rgb(28, 28, 32)
        headerTitle.setTextColor(inkColor)
        headerIcons.forEach { (it as IconButtonView).setInkColor(inkColor) }
        headerGlass.forEach {
            it.setTintColor(if (dark) Color.argb(70, 160, 140, 255) else Color.argb(50, 90, 70, 200))
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            baseUiFlags or (if (dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR)
    }

    private fun animateHeaderTo(target: Int) {
        if (target == headerColor) return
        applyHeaderTheme(target)
        headerAnim?.cancel()
        headerAnim = ValueAnimator.ofArgb(headerColor, target).apply {
            duration = 380
            addUpdateListener {
                val c = it.animatedValue as Int
                headerColor = c
                headerBg.setBackgroundColor(c)
            }
            start()
        }
    }

    private fun sampleTopColor() {
        if (!::webView.isInitialized || webView.width <= 0 || Build.VERSION.SDK_INT < 26) return
        val loc = IntArray(2)
        webView.getLocationInWindow(loc)
        val rect = Rect(loc[0], loc[1], loc[0] + webView.width, loc[1] + dp(8))
        val bmp = Bitmap.createBitmap(24, 3, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(window, rect, bmp, PixelCopy.OnPixelCopyFinishedListener { result ->
                if (result != PixelCopy.SUCCESS) return@OnPixelCopyFinishedListener
                var r = 0
                var g = 0
                var b = 0
                for (x in 0 until bmp.width) {
                    for (y in 0 until bmp.height) {
                        val p = bmp.getPixel(x, y)
                        r += Color.red(p)
                        g += Color.green(p)
                        b += Color.blue(p)
                    }
                }
                val n = bmp.width * bmp.height
                animateHeaderTo(Color.rgb(r / n, g / n, b / n))
            }, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------------------------------
    // Morph animation: the toolbar fluidly merges into a minimized address pill and back.
    // ---------------------------------------------------------------------------------------

    private fun setBarState(state: Bar) {
        if (state == barState) return
        if (state != Bar.EDITING && barState != Bar.EDITING) tick()
        barState = state
        val fromSide = sideProgress
        val fromShrink = shrinkProgress
        val toSide = if (state == Bar.EXPANDED) 0f else 1f
        val toShrink = if (state == Bar.COMPACT) 1f else 0f
        morphAnimator?.cancel()
        morphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 560
            interpolator = SpringInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                applyMorph(fromSide + (toSide - fromSide) * f, fromShrink + (toShrink - fromShrink) * f)
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) applyMorph(toSide, toShrink)
                }
            })
            start()
        }
    }

    private fun applyMorph(side: Float, shrink: Float) {
        sideProgress = side
        shrinkProgress = shrink
        val keep = (1f - side).coerceIn(0f, 1f)
        val barH = (dp(54) - dp(12) * shrink).toInt().coerceAtLeast(dp(36))
        val gap = (dp(8) * keep).toInt()

        resizeInToolbar(navBlur, (dp(80) * keep).toInt(), barH, 0, 0)
        resizeInToolbar(toolbarBlur, 0, barH, gap, gap)
        resizeInToolbar(reloadBlur, (dp(54) * keep).toInt(), barH, 0, 0)

        val sideVisibility = if (keep < 0.02f) View.GONE else View.VISIBLE
        navBlur.visibility = sideVisibility
        reloadBlur.visibility = sideVisibility
        navBlur.alpha = keep
        reloadBlur.alpha = keep

        val bookmarkAlpha = if (barState == Bar.COMPACT) keep else 1f
        bookmarkButton.alpha = bookmarkAlpha
        bookmarkButton.isEnabled = bookmarkAlpha > 0.5f

        val newHeight = barH + dp(4)
        if (toolbarParams.height != newHeight) {
            toolbarParams.height = newHeight
            toolbar.layoutParams = toolbarParams
        }
    }

    private fun resizeInToolbar(v: View, w: Int, h: Int, lm: Int, rm: Int) {
        val lp = v.layoutParams as LinearLayout.LayoutParams
        if (lp.width != w || lp.height != h || lp.leftMargin != lm || lp.rightMargin != rm) {
            lp.width = w
            lp.height = h
            lp.leftMargin = lm
            lp.rightMargin = rm
            v.layoutParams = lp
        }
    }

    private fun onAddressFocusChanged(hasFocus: Boolean) {
        addressBar.gravity = if (hasFocus) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
        updateAddressText()
        if (hasFocus) {
            setBarState(Bar.EDITING)
            addressBar.post { addressBar.selectAll() }
        } else {
            scrollAccum = 0
            setBarState(Bar.EXPANDED)
        }
    }

    private fun onWebScrolled(scrollY: Int, oldScrollY: Int) {
        if (barState == Bar.EDITING) return
        val dy = scrollY - oldScrollY
        if (scrollY <= dp(24)) {
            scrollAccum = 0
            setBarState(Bar.EXPANDED)
            return
        }
        if (dy == 0) return
        if ((dy > 0) != (scrollAccum > 0)) scrollAccum = 0
        scrollAccum += dy
        if (scrollAccum > dp(28)) setBarState(Bar.COMPACT)
        else if (scrollAccum < -dp(18)) setBarState(Bar.EXPANDED)
    }

    // ---------------------------------------------------------------------------------------
    // Pull to refresh: a glass blob stretches down and snaps back
    // ---------------------------------------------------------------------------------------

    private fun handlePullTouch(event: MotionEvent) {
        // Never start a pull-to-refresh while pinching with two fingers.
        if (event.pointerCount > 1) {
            if (pulling) releasePull()
            pullStartY = -1f
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pullStartY = if (webView.scrollY == 0) event.rawY else -1f
            }
            MotionEvent.ACTION_MOVE -> {
                if (pullStartY >= 0f) {
                    val dy = event.rawY - pullStartY
                    if (dy > dp(8)) updatePull(dy)
                    else if (dy < -dp(4)) pullStartY = -1f
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pulling) releasePull()
                pullStartY = -1f
            }
        }
    }

    private fun updatePull(dy: Float) {
        if (!pulling) {
            pullBlob.animate().cancel()
            pullIcon.animate().cancel()
        }
        pulling = true
        val p = (dy * 0.5f / dp(90)).coerceIn(0f, 1.3f)
        pullProgress = p
        pullBlob.alpha = (p * 1.6f).coerceIn(0f, 1f)
        pullBlob.translationY = -dp(46) + p * dp(96)
        pullBlob.scaleY = 1f + 0.28f * p
        pullBlob.scaleX = 1f - 0.1f * p
        pullIcon.rotation = p * 260f
    }

    private fun releasePull() {
        pulling = false
        val trigger = pullProgress >= 0.85f
        pullProgress = 0f
        if (trigger) {
            tick()
            webView.reload()
            pullIcon.animate().rotationBy(540f).setDuration(700).start()
            pullBlob.animate()
                .translationY(dp(50).toFloat())
                .scaleX(1f).scaleY(1f)
                .setStartDelay(0)
                .setDuration(260)
                .setInterpolator(OvershootInterpolator(2.5f))
                .withEndAction { retractPull(700) }
                .start()
        } else {
            retractPull(0)
        }
    }

    private fun retractPull(delay: Long) {
        pullBlob.animate()
            .alpha(0f)
            .translationY(-dp(46).toFloat())
            .scaleX(1f).scaleY(1f)
            .setStartDelay(delay)
            .setDuration(380)
            .setInterpolator(OvershootInterpolator(1.6f))
            .withEndAction { pullIcon.rotation = 0f; pullBlob.animate().setStartDelay(0) }
            .start()
    }

    // ---------------------------------------------------------------------------------------
    // Address + header text
    // ---------------------------------------------------------------------------------------

    private fun cleanUrl(url: String?): String =
        if (url.isNullOrBlank() || url.startsWith("https://prism.local/")) "" else url

    private fun displayHost(url: String): String {
        if (url.isBlank()) return ""
        return Uri.parse(url).host?.removePrefix("www.") ?: url
    }

    private fun updateAddressText() {
        if (!::addressBar.isInitialized) return
        val text = if (addressBar.hasFocus()) currentUrl else displayHost(currentUrl)
        if (addressBar.text.toString() != text) addressBar.setText(text)
    }

    private fun updateHeaderTitle() {
        if (!::headerTitle.isInitialized) return
        val title = displayHost(currentUrl).ifEmpty { "Start Page" }
        if (headerTitle.text.toString() == title) return
        headerTitle.animate().cancel()
        headerTitle.animate()
            .alpha(0f)
            .translationY(-dp(4).toFloat())
            .setDuration(110)
            .withEndAction {
                headerTitle.text = title
                headerTitle.translationY = dp(4).toFloat()
                headerTitle.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(260)
                    .setInterpolator(OvershootInterpolator(1.4f))
                    .start()
            }
            .start()
    }

    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            // Two-finger pinch zoom (on-screen +/- controls stay hidden).
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        webView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            onWebScrolled(scrollY, oldScrollY)
        }
        webView.setOnTouchListener { _, event ->
            handlePullTouch(event)
            false
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                return uri.scheme !in listOf("http", "https", "about")
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                currentUrl = cleanUrl(url)
                updateAddressText()
                updateHeaderTitle()
                progressFill.visibility = View.VISIBLE
                progressFill.layoutParams = progressFill.layoutParams.apply { width = 0 }
                scrollAccum = 0
                if (barState == Bar.COMPACT) setBarState(Bar.EXPANDED)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                currentUrl = cleanUrl(url)
                updateAddressText()
                updateHeaderTitle()
                progressFill.visibility = View.GONE
                updateNavigationButtons()
                if (url != null && !url.startsWith("https://prism.local/")) {
                    tabs[currentTab].url = url
                    tabs[currentTab].title = view?.title
                    prefs.edit().putString("last_page", url).apply()
                }
                webView.postDelayed({ sampleTopColor() }, 450)
                webView.postDelayed({ sampleTopColor() }, 1600)
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val parentWidth = (progressTrack.parent as? View)?.width ?: 0
                progressFill.layoutParams = progressFill.layoutParams.apply {
                    width = (parentWidth * newProgress / 100f).toInt()
                }
                progressFill.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }
        }
        webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val filename = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
                val request = DownloadManager.Request(Uri.parse(url))
                    .setMimeType(mimeType)
                    .addRequestHeader("User-Agent", userAgent)
                    .setTitle(filename)
                    .setDescription("Downloading with PrismBrowser")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                Toast.makeText(this, "Download started", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, "Couldn't start download", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun navigate(raw: String) {
        val input = raw.trim()
        if (input.isEmpty()) return
        val destination = when {
            input.startsWith("http://") || input.startsWith("https://") -> input
            input.contains(" ") || !input.contains(".") -> "https://www.google.com/search?q=" + Uri.encode(input)
            else -> "https://$input"
        }
        webView.loadUrl(destination)
        addressBar.clearFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(addressBar.windowToken, 0)
    }

    private fun goHome() {
        tabs[currentTab].url = null
        tabs[currentTab].title = null
        loadHome()
    }

    private fun loadHome() {
        currentUrl = ""
        updateAddressText()
        updateHeaderTitle()
        val html = """
            <!doctype html>
            <html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <link rel="preconnect" href="https://fonts.googleapis.com">
            <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
            <link href="https://fonts.googleapis.com/css2?family=DM+Sans:wght@400;500;600;700&family=Space+Grotesk:wght@500;600;700&display=swap" rel="stylesheet">
            <style>
            *{box-sizing:border-box}html,body{margin:0;min-height:100%;font-family:'DM Sans',sans-serif;color:#fff}
            body{min-height:100vh;background:#11131b;background-size:cover;background-position:center;background-attachment:fixed;transition:background-image .35s ease}
            body:before{content:'';position:fixed;inset:0;background:linear-gradient(180deg,rgba(8,10,17,.34),rgba(8,10,17,.56) 42%,rgba(8,10,17,.88));z-index:0}
            .page{position:relative;z-index:1;max-width:680px;margin:auto;padding:9vh 25px 44px}
            .topline{display:flex;align-items:center;justify-content:flex-start;margin-bottom:34px}
            .date{font-size:12px;color:#ffffffb8;letter-spacing:.4px}
            .greeting{font:600 clamp(27px,7vw,39px) 'Space Grotesk',sans-serif;letter-spacing:-1.3px;margin:0 0 7px}
            .sub{margin:0 0 25px;color:#ffffffb8;font-size:14px}
            @keyframes rise{from{opacity:0;transform:translateY(20px) scale(.95)}to{opacity:1;transform:none}}
            .search{display:flex;align-items:center;gap:12px;padding:0 19px;height:58px;border:1px solid #ffffff3d;border-radius:29px;background:linear-gradient(180deg,#ffffff30,#ffffff10);backdrop-filter:blur(26px) saturate(1.8);-webkit-backdrop-filter:blur(26px) saturate(1.8);box-shadow:inset 0 1px 0 #ffffff70,inset 0 -1px 0 #ffffff18,0 14px 38px #0003;animation:rise .75s cubic-bezier(.34,1.56,.64,1) both;transition:transform .5s cubic-bezier(.34,1.56,.64,1)}
            .search:focus-within{transform:scale(1.025)}
            .search svg{width:19px;height:19px;opacity:.8;flex:none}.search input{width:100%;border:0;outline:0;background:transparent;color:white;font:500 15px 'DM Sans',sans-serif}.search input::placeholder{color:#ffffffa8}
            .section{display:flex;align-items:center;justify-content:space-between;margin:31px 2px 13px}.section strong{font:600 14px 'Space Grotesk',sans-serif;letter-spacing:.2px}.section span{font-size:11px;color:#ffffffa0}
            .sites{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px}
            .site{min-height:91px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:9px;text-decoration:none;color:#fff;border:1px solid #ffffff2a;border-radius:26px;background:linear-gradient(180deg,#ffffff2a,#ffffff0e);backdrop-filter:blur(22px) saturate(1.8);-webkit-backdrop-filter:blur(22px) saturate(1.8);box-shadow:inset 0 1px 0 #ffffff5c,inset 0 -1px 0 #ffffff12,0 10px 26px #0002;animation:rise .7s cubic-bezier(.34,1.56,.64,1) both;transition:transform .5s cubic-bezier(.34,1.56,.64,1),background .25s}
            .site:nth-child(2){animation-delay:.04s}.site:nth-child(3){animation-delay:.08s}.site:nth-child(4){animation-delay:.12s}.site:nth-child(5){animation-delay:.16s}.site:nth-child(6){animation-delay:.2s}.site:nth-child(7){animation-delay:.24s}.site:nth-child(8){animation-delay:.28s}
            .site:active{transform:scale(.92);background:#ffffff30}.site img{width:27px;height:27px;border-radius:9px;background:#fff;padding:3px;object-fit:contain}.site span{font-size:11px;font-weight:600}
            .wallpapers{display:flex;gap:10px;overflow-x:auto;padding:2px 1px 8px;scrollbar-width:none}.wallpapers::-webkit-scrollbar{display:none}
            .wall{flex:none;width:88px;height:58px;border:2px solid #ffffff50;border-radius:20px;background-size:cover;background-position:center;position:relative;overflow:hidden;transition:transform .5s cubic-bezier(.34,1.56,.64,1),border-color .25s}.wall:active{transform:scale(.92)}.wall.active{border-color:#d3c5ff;box-shadow:0 0 0 2px #bdaaff55}.wall:after{content:attr(data-name);position:absolute;inset:auto 0 0;padding:13px 5px 5px;text-align:center;font-size:10px;font-weight:600;background:linear-gradient(transparent,#0009)}
            .foot{margin-top:28px;text-align:center;color:#ffffff80;font-size:11px;letter-spacing:.3px}
            @media(min-width:600px){.page{padding-top:12vh}.sites{gap:13px}.site{min-height:105px}.site span{font-size:12px}}
            </style></head>
            <body><main class="page">
            <div class="topline"><div class="date" id="clock">YOUR SPACE</div></div>
            <h1 class="greeting">A little space to explore.</h1><p class="sub">Search the web, pick up where you left off.</p>
            <form class="search" action="https://www.google.com/search" method="get">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="11" cy="11" r="7.2"/><path d="m16.5 16.5 4 4"/></svg>
            <input name="q" autocomplete="off" placeholder="Search anything..." aria-label="Search the web"></form>
            <div class="section"><strong>Quick access</strong><span>YOUR FAVOURITES</span></div>
            <div class="sites">
            <a class="site" href="https://www.google.com"><img src="https://www.google.com/s2/favicons?domain=google.com&sz=64"><span>Google</span></a>
            <a class="site" href="https://www.youtube.com"><img src="https://www.google.com/s2/favicons?domain=youtube.com&sz=64"><span>YouTube</span></a>
            <a class="site" href="https://www.github.com"><img src="https://www.google.com/s2/favicons?domain=github.com&sz=64"><span>GitHub</span></a>
            <a class="site" href="https://www.wikipedia.org"><img src="https://www.google.com/s2/favicons?domain=wikipedia.org&sz=64"><span>Wikipedia</span></a>
            <a class="site" href="https://www.reddit.com"><img src="https://www.google.com/s2/favicons?domain=reddit.com&sz=64"><span>Reddit</span></a>
            <a class="site" href="https://www.instagram.com"><img src="https://www.google.com/s2/favicons?domain=instagram.com&sz=64"><span>Instagram</span></a>
            <a class="site" href="https://www.chatgpt.com"><img src="https://www.google.com/s2/favicons?domain=chatgpt.com&sz=64"><span>ChatGPT</span></a>
            <a class="site" href="https://www.x.com"><img src="https://www.google.com/s2/favicons?domain=x.com&sz=64"><span>X</span></a>
            </div>
            <div class="section"><strong>Wallpapers</strong><span>TAP TO CHANGE</span></div>
            <div class="wallpapers" id="wallpapers">
            <button class="wall active" data-name="Alpine" data-bg="https://images.unsplash.com/photo-1470770841072-f978cf4d019e?auto=format&fit=crop&w=1400&q=85" style="background-image:url('https://images.unsplash.com/photo-1470770841072-f978cf4d019e?auto=format&fit=crop&w=240&q=65')"></button>
            <button class="wall" data-name="Golden" data-bg="https://images.unsplash.com/photo-1470252649378-9c29740c9fa8?auto=format&fit=crop&w=1400&q=85" style="background-image:url('https://images.unsplash.com/photo-1470252649378-9c29740c9fa8?auto=format&fit=crop&w=240&q=65')"></button>
            <button class="wall" data-name="Coast" data-bg="https://images.unsplash.com/photo-1500375592092-40eb2168fd21?auto=format&fit=crop&w=1400&q=85" style="background-image:url('https://images.unsplash.com/photo-1500375592092-40eb2168fd21?auto=format&fit=crop&w=240&q=65')"></button>
            <button class="wall" data-name="Forest" data-bg="https://images.unsplash.com/photo-1448375240586-882707db888b?auto=format&fit=crop&w=1400&q=85" style="background-image:url('https://images.unsplash.com/photo-1448375240586-882707db888b?auto=format&fit=crop&w=240&q=65')"></button>
            <button class="wall" data-name="Night" data-bg="https://images.unsplash.com/photo-1519681393784-d120267933ba?auto=format&fit=crop&w=1400&q=85" style="background-image:url('https://images.unsplash.com/photo-1519681393784-d120267933ba?auto=format&fit=crop&w=240&q=65')"></button>
            </div><div class="foot">MADE FOR THE WAY YOU BROWSE</div>
            </main><script>
            const walls=[...document.querySelectorAll('.wall')];
            function setWall(button){document.body.style.backgroundImage='url("'+button.dataset.bg+'")';walls.forEach(w=>w.classList.toggle('active',w===button));try{localStorage.setItem('prism-wallpaper',button.dataset.name)}catch(e){}}
            walls.forEach(w=>w.addEventListener('click',()=>setWall(w)));
            try{const saved=localStorage.getItem('prism-wallpaper');const chosen=walls.find(w=>w.dataset.name===saved);setWall(chosen||walls[0])}catch(e){setWall(walls[0])}
            const clock=document.getElementById('clock');const updateClock=()=>{const d=new Date();clock.textContent=d.toLocaleDateString(undefined,{weekday:'short',month:'short',day:'numeric'}).toUpperCase()};updateClock();
            </script></body></html>
        """.trimIndent()
        webView.loadDataWithBaseURL("https://prism.local/", html, "text/html", "UTF-8", null)
    }

    // ---------------------------------------------------------------------------------------
    // Tabs: model, swipe switching, and the card-grid overview
    // ---------------------------------------------------------------------------------------

    private fun openNewTab() {
        tabs.add(TabInfo())
        currentTab = tabs.lastIndex
        loadHome()
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        currentTab = index
        val url = tabs[index].url
        if (url.isNullOrBlank()) loadHome() else webView.loadUrl(url)
    }

    private fun closeTab(index: Int) {
        if (tabs.size <= 1) {
            tabs[0] = TabInfo()
            currentTab = 0
            loadHome()
            return
        }
        val wasCurrent = index == currentTab
        tabs.removeAt(index)
        if (index < currentTab) currentTab-- else if (wasCurrent) currentTab = currentTab.coerceAtMost(tabs.lastIndex)
        if (wasCurrent) {
            val url = tabs[currentTab].url
            if (url.isNullOrBlank()) loadHome() else webView.loadUrl(url)
        }
    }

    private fun swipeTab(dir: Int) {
        val target = currentTab + dir
        if (target < 0) return
        tick()
        if (target >= tabs.size) openNewTab() else switchToTab(target)
    }

    private fun captureThumbnail(done: () -> Unit) {
        val w = webView.width
        val h = webView.height
        if (w <= 0 || h <= 0 || Build.VERSION.SDK_INT < 26) {
            done()
            return
        }
        val index = currentTab
        val bmp = Bitmap.createBitmap(360, (360f * h / w).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val loc = IntArray(2)
        webView.getLocationInWindow(loc)
        val rect = Rect(loc[0], loc[1], loc[0] + w, loc[1] + h)
        try {
            PixelCopy.request(window, rect, bmp, PixelCopy.OnPixelCopyFinishedListener { result ->
                if (result == PixelCopy.SUCCESS && index in tabs.indices) tabs[index].thumb = bmp
                done()
            }, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
            done()
        }
    }

    private fun showTabOverview() {
        if (activeDismiss != null) dismissOverlay()
        tick()
        captureThumbnail { buildTabOverview() }
    }

    private fun buildTabOverview() {
        if (activeDismiss != null) return
        val panel = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(246, 12, 13, 18))
            isClickable = true
        }
        val title = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(grid, FrameLayout.LayoutParams(-1, -2))
        panel.addView(scroll, FrameLayout.LayoutParams(-1, -1).apply {
            topMargin = statusInsetPx + dp(56)
            bottomMargin = navInsetPx + dp(100)
        })
        panel.addView(title, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = statusInsetPx + dp(16)
            leftMargin = dp(20)
        })

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val plusPill = glassFlat(themed = false)
        plusPill.addView(TextView(this).apply {
            text = "+"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }, FrameLayout.LayoutParams(-1, -1))
        plusPill.isClickable = true
        plusPill.setOnClickListener { dismissOverlay(); openNewTab() }
        addSquish(plusPill)
        val donePill = glassFlat(themed = false)
        donePill.addView(TextView(this).apply {
            text = "Done"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, FrameLayout.LayoutParams(-1, -1))
        donePill.isClickable = true
        donePill.setOnClickListener { dismissOverlay() }
        addSquish(donePill)
        bar.addView(plusPill, LinearLayout.LayoutParams(dp(56), dp(56)))
        bar.addView(donePill, LinearLayout.LayoutParams(dp(110), dp(56)).apply { leftMargin = dp(14) })
        panel.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = navInsetPx + dp(24)
        })

        fun populate(animate: Boolean) {
            grid.removeAllViews()
            title.text = "Tabs · " + tabs.size
            val side = dp(16)
            val gap = dp(12)
            val cardW = (resources.displayMetrics.widthPixels - side * 2 - gap) / 2
            val ratio = if (webView.width > 0) webView.height.toFloat() / webView.width else 1.7f
            val thumbH = (cardW * ratio * 0.8f).toInt().coerceAtMost(dp(300))
            var currentRow: LinearLayout? = null
            tabs.forEachIndexed { i, info ->
                if (i % 2 == 0) {
                    currentRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(side, 0, side, gap)
                    }
                    grid.addView(currentRow)
                }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = LiquidGlassDrawable(
                        this@MainActivity,
                        if (i == currentTab) Color.argb(110, 190, 174, 255) else Color.argb(70, 160, 140, 255),
                        22f
                    )
                    clipToOutline = true
                    setPadding(dp(8), dp(6), dp(8), dp(8))
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(TextView(this).apply {
                    text = if (info.url.isNullOrBlank()) "Start Page" else displayHost(info.url ?: "")
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                top.addView(TextView(this).apply {
                    text = "\u2715"
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    setPadding(dp(10), dp(6), dp(4), dp(6))
                    isClickable = true
                    setOnClickListener { closeTab(i); populate(false) }
                })
                card.addView(top)
                val thumb = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(Color.rgb(30, 32, 40), 14)
                    clipToOutline = true
                    if (info.thumb != null) setImageBitmap(info.thumb)
                }
                card.addView(thumb, LinearLayout.LayoutParams(-1, thumbH))
                card.isClickable = true
                card.setOnClickListener {
                    dismissOverlay()
                    if (i != currentTab) switchToTab(i)
                }
                addSquish(card)
                currentRow!!.addView(card, LinearLayout.LayoutParams(cardW, -2).apply {
                    rightMargin = if (i % 2 == 0) gap else 0
                })
                if (animate) {
                    card.alpha = 0f
                    card.scaleX = 0.85f
                    card.scaleY = 0.85f
                    card.translationY = dp(24).toFloat()
                    card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                        .setStartDelay(i * 45L)
                        .setDuration(460)
                        .setInterpolator(OvershootInterpolator(1.1f))
                        .start()
                }
            }
        }
        populate(true)

        rootView.addView(panel, FrameLayout.LayoutParams(-1, -1))
        panel.alpha = 0f
        panel.scaleX = 1.08f
        panel.scaleY = 1.08f
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(340)
            .setInterpolator(DecelerateInterpolator()).start()
        activeDismiss = {
            activeDismiss = null
            panel.animate().alpha(0f).scaleX(1.06f).scaleY(1.06f).setDuration(220)
                .withEndAction { rootView.removeView(panel) }.start()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Menu popup (morphs out of the header button)
    // ---------------------------------------------------------------------------------------

    private fun dismissOverlay() {
        activeDismiss?.invoke()
    }

    private fun showMenu() {
        if (activeDismiss != null) {
            dismissOverlay()
            return
        }
        tick()
        val scrim = View(this).apply {
            isClickable = true
            setOnClickListener { dismissOverlay() }
        }
        rootView.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val popup = glassBlur(GLASS_TINT_POPUP, 24f)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val items = listOf<Pair<String, () -> Unit>>(
            Pair("New tab") { openNewTab() },
            Pair("Add bookmark") { saveBookmark() },
            Pair("Bookmarks") { showBookmarksSheet() },
            Pair("Desktop site: " + if (desktopMode) "On" else "Off") { toggleDesktopMode() },
            Pair("Share page") { sharePage() },
            Pair("Reload") { webView.reload() }
        )
        items.forEach { (label, action) ->
            list.addView(TextView(this).apply {
                text = label
                textSize = 16f
                setTextColor(Color.WHITE)
                setPadding(dp(20), dp(13), dp(20), dp(13))
                isClickable = true
                setOnClickListener {
                    dismissOverlay()
                    postDelayed({ action() }, 160)
                }
                addSquish(this)
            })
        }
        popup.addView(list, FrameLayout.LayoutParams(-1, -2))
        rootView.addView(popup, FrameLayout.LayoutParams(dp(230), -2, Gravity.TOP or Gravity.END).apply {
            topMargin = statusInsetPx + dp(58) + dp(6)
            rightMargin = dp(14)
        })
        bindBlur(popup)

        popup.pivotX = dp(159).toFloat()
        popup.pivotY = 0f
        popup.scaleX = 0.3f
        popup.scaleY = 0.3f
        popup.alpha = 0f
        popup.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420)
            .setInterpolator(OvershootInterpolator(1.1f)).start()

        activeDismiss = {
            activeDismiss = null
            rootView.removeView(scrim)
            popup.animate().scaleX(0.6f).scaleY(0.6f).alpha(0f).setDuration(180)
                .withEndAction { rootView.removeView(popup) }.start()
        }
    }

    private fun sharePage() {
        val u = webView.url
        if (!u.isNullOrBlank() && !u.startsWith("https://prism.local/")) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, u)
            }
            startActivity(Intent.createChooser(send, "Share page"))
        } else {
            Toast.makeText(this, "Nothing to share yet", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleDesktopMode() {
        desktopMode = !desktopMode
        prefs.edit().putBoolean("desktop_mode", desktopMode).apply()
        webView.settings.apply {
            userAgentString = if (desktopMode) desktopUserAgent else android.webkit.WebSettings.getDefaultUserAgent(this@MainActivity)
            useWideViewPort = desktopMode
            loadWithOverviewMode = desktopMode
        }
        Toast.makeText(this, if (desktopMode) "Desktop site enabled" else "Mobile site enabled", Toast.LENGTH_SHORT).show()
        val u = webView.url
        if (u.isNullOrBlank() || u.startsWith("https://prism.local/")) loadHome()
        else webView.reload()
    }

    // ---------------------------------------------------------------------------------------
    // Bookmarks: save + glass bottom sheet
    // ---------------------------------------------------------------------------------------

    private fun loadBookmarks(): List<String> =
        prefs.getStringSet("bookmarks", emptySet())?.toList()?.sorted() ?: emptyList()

    private fun removeBookmark(entry: String) {
        val saved = prefs.getStringSet("bookmarks", emptySet())?.toMutableSet() ?: mutableSetOf()
        saved.remove(entry)
        prefs.edit().putStringSet("bookmarks", saved).apply()
    }

    private fun saveBookmark() {
        val url = webView.url ?: return
        if (url.startsWith("https://prism.local/")) {
            Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show()
            return
        }
        val title = webView.title?.takeIf { it.isNotBlank() } ?: url
        val saved = prefs.getStringSet("bookmarks", emptySet())?.toMutableSet() ?: mutableSetOf()
        saved.add(title + "|" + url)
        prefs.edit().putStringSet("bookmarks", saved).apply()
        tick()
        Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarksSheet() {
        dismissOverlay()
        tick()
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(110, 0, 0, 0))
            isClickable = true
            alpha = 0f
            setOnClickListener { dismissOverlay() }
        }
        rootView.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val maxH = (resources.displayMetrics.heightPixels * 0.62f).toInt()
        val sheet = glassBlur(GLASS_TINT_POPUP, 30f)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(12))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            text = "Bookmarks"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(TextView(this).apply {
            text = "Done"
            textSize = 16f
            setTextColor(accent)
            setPadding(dp(12), dp(8), dp(4), dp(8))
            isClickable = true
            setOnClickListener { dismissOverlay() }
        })
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
        }
        content.addView(head)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        sheet.addView(content, FrameLayout.LayoutParams(-1, -1))
        rootView.addView(sheet, FrameLayout.LayoutParams(-1, maxH, Gravity.BOTTOM).apply {
            leftMargin = dp(10)
            rightMargin = dp(10)
            bottomMargin = navInsetPx + dp(10)
        })
        bindBlur(sheet)

        fun render() {
            listBox.removeAllViews()
            val items = loadBookmarks()
            if (items.isEmpty()) {
                listBox.addView(TextView(this).apply {
                    text = "No bookmarks yet"
                    textSize = 15f
                    setTextColor(muted)
                    setPadding(0, dp(24), 0, 0)
                })
                return
            }
            items.forEach { entry ->
                val title = entry.substringBefore("|")
                val url = entry.substringAfter("|", "")
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(10), 0, dp(10))
                    isClickable = true
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = title
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(this).apply {
                    text = displayHost(url)
                    textSize = 12f
                    setTextColor(muted)
                    setSingleLine(true)
                })
                val del = TextView(this).apply {
                    text = "\u2715"
                    textSize = 15f
                    setTextColor(muted)
                    setPadding(dp(14), dp(6), dp(4), dp(6))
                    isClickable = true
                    setOnClickListener { removeBookmark(entry); render() }
                }
                row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(del)
                row.setOnClickListener {
                    dismissOverlay()
                    navigate(url)
                }
                listBox.addView(row)
            }
        }
        render()

        val offscreen = (maxH + dp(60)).toFloat()
        sheet.translationY = offscreen
        sheet.animate().translationY(0f).setDuration(480)
            .setInterpolator(OvershootInterpolator(0.9f)).start()
        scrim.animate().alpha(1f).setDuration(260).start()

        activeDismiss = {
            activeDismiss = null
            scrim.animate().alpha(0f).setDuration(240).start()
            sheet.animate().translationY(offscreen).setDuration(260)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    rootView.removeView(sheet)
                    rootView.removeView(scrim)
                }.start()
        }
    }

    private fun updateNavigationButtons() {
        if (!::backButton.isInitialized) return
        backButton.alpha = if (webView.canGoBack()) 1f else 0.45f
        forwardButton.alpha = if (webView.canGoForward()) 1f else 0.45f
    }

    private fun makeIconButton(icon: String, color: Int, action: () -> Unit): View =
        IconButtonView(this, icon).apply {
            background = rounded(color, 24)
            isClickable = true
            isFocusable = true
            contentDescription = icon.replaceFirstChar { it.uppercase() }
            setOnClickListener { action() }
        }.also { addSquish(it) }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (activeDismiss != null) {
            dismissOverlay()
            return
        }
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        morphAnimator?.cancel()
        headerAnim?.cancel()
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }
}

/** Damped spring curve: overshoots the target slightly, then settles. Drives the morph animations. */
internal class SpringInterpolator : Interpolator {
    override fun getInterpolation(t: Float): Float {
        if (t >= 1f) return 1f
        return (1.0 - Math.exp(-7.0 * t) * Math.cos(10.0 * t)).toFloat()
    }
}

/**
 * Liquid-glass surface: translucent tint, soft vertical body gradient, a top specular sheen
 * and a diagonal rim light that is bright on the leading corners and dim in the middle.
 * Pill-shaped by default (radius follows the height).
 */
internal class LiquidGlassDrawable(
    context: Context,
    tintColor: Int,
    private val cornerDp: Float = -1f
) : Drawable() {
    private val d = context.resources.displayMetrics.density
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tintColor }
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * d
    }
    private val rect = RectF()
    private val sheenRect = RectF()
    private val rimRect = RectF()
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
            Color.argb(60, 255, 255, 255), Color.argb(12, 255, 255, 255),
            Shader.TileMode.CLAMP
        )
        sheen.shader = LinearGradient(
            0f, t, 0f, t + h * 0.5f,
            Color.argb(80, 255, 255, 255), Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP
        )
        rim.shader = LinearGradient(
            l, t, r, b,
            intArrayOf(
                Color.argb(235, 255, 255, 255),
                Color.argb(36, 255, 255, 255),
                Color.argb(36, 255, 255, 255),
                Color.argb(160, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.35f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        val inset = 1.5f * d
        sheenRect.set(l + inset, t + inset, r - inset, t + h * 0.5f)
        val half = rim.strokeWidth / 2f
        rimRect.set(l + half, t + half, r - half, b - half)
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        canvas.drawRoundRect(rect, radius, radius, tint)
        canvas.drawRoundRect(rect, radius, radius, body)
        val sheenRadius = (radius - 1.5f * d).coerceAtLeast(0f)
        canvas.drawRoundRect(sheenRect, sheenRadius, sheenRadius, sheen)
        val rimRadius = (radius - rim.strokeWidth / 2f).coerceAtLeast(0f)
        canvas.drawRoundRect(rimRect, rimRadius, rimRadius, rim)
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radius)
        outline.alpha = 0.5f
    }

    override fun setAlpha(alpha: Int) {}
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
    float t = clamp(-d / 16.0, 0.0, 1.0);
    float bend = 9.0 * 4.0 * t * (1.0 - t);
    float2 dir = normalize(-p + float2(0.001));
    float2 uv = fc + dir * bend;
    half4 r = content.eval(uv + dir * 1.0);
    half4 g = content.eval(uv);
    half4 b = content.eval(uv - dir * 1.0);
    return half4(r.r, g.g, b.b, g.a);
}
"""

/**
 * BlurView with (a) a horizontal swipe gesture used for switching tabs and
 * (b) on Android 13+, an AGSL lens that refracts the backdrop near the glass edge.
 */
internal class GlassBlurView(context: Context, private val cornerPx: Float = -1f) : BlurView(context) {
    var onSwipe: ((Int) -> Unit)? = null
    var swipeEnabled: () -> Boolean = { false }
    private var lensShader: Any? = null
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateLens(w, h)
    }

    private fun updateLens(w: Int, h: Int) {
        if (!LENS_EFFECT || Build.VERSION.SDK_INT < 33 || w <= 0 || h <= 0) return
        try {
            val shader = (lensShader as? RuntimeShader) ?: RuntimeShader(LENS_AGSL).also { lensShader = it }
            shader.setFloatUniform("viewSize", w.toFloat(), h.toFloat())
            shader.setFloatUniform("cornerR", if (cornerPx >= 0f) cornerPx else minOf(w, h) / 2f)
            setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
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
            MotionEvent.ACTION_MOVE -> translationX = (ev.rawX - downX) * 0.5f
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

internal class IconButtonView(context: Context, private val icon: String) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val density = resources.displayMetrics.density

    fun setInkColor(color: Int) {
        paint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val save = canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        paint.strokeWidth = 1.9f
        paint.style = Paint.Style.STROKE
        path.reset()
        when (icon) {
            "back" -> {
                path.moveTo(3.5f, 0f); path.lineTo(-3.5f, 0f)
                path.moveTo(-3.5f, 0f); path.lineTo(0.5f, -4f)
                path.moveTo(-3.5f, 0f); path.lineTo(0.5f, 4f)
                canvas.drawPath(path, paint)
            }
            "forward" -> {
                path.moveTo(-3.5f, 0f); path.lineTo(3.5f, 0f)
                path.moveTo(3.5f, 0f); path.lineTo(-0.5f, -4f)
                path.moveTo(3.5f, 0f); path.lineTo(-0.5f, 4f)
                canvas.drawPath(path, paint)
            }
            "bookmark" -> {
                path.moveTo(-4f, -6f); path.lineTo(4f, -6f)
                path.lineTo(4f, 6f); path.lineTo(0f, 3.2f)
                path.lineTo(-4f, 6f); path.close()
                canvas.drawPath(path, paint)
            }
            "reload" -> {
                val oval = RectF(-5.5f, -5.5f, 5.5f, 5.5f)
                canvas.drawArc(oval, 42f, 285f, false, paint)
                path.moveTo(2.5f, -5.2f); path.lineTo(6f, -5.2f); path.lineTo(5.4f, -1.8f)
                canvas.drawPath(path, paint)
            }
            "tabs" -> {
                canvas.drawRoundRect(RectF(-5.5f, -4.5f, 3.5f, 6f), 2f, 2f, paint)
                canvas.drawRoundRect(RectF(-2.5f, -6f, 5.5f, 4.5f), 2f, 2f, paint)
            }
            "more" -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(-5f, 0f, 1.3f, paint)
                canvas.drawCircle(0f, 0f, 1.3f, paint)
                canvas.drawCircle(5f, 0f, 1.3f, paint)
                paint.style = Paint.Style.STROKE
            }
        }
        canvas.restoreToCount(save)
    }
}

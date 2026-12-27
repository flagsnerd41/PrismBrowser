package com.prism.browser

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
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

/** Progressive edge blur: page content blurs softly as it meets the screen edge. */
private const val EDGE_BLUR_STRIPS = 5
private const val EDGE_BLUR_MAX_RADIUS = 18f
private const val EDGE_BLUR_DARKEN = 64

private const val TOP_SHADE_ALPHA = 50
private const val TOP_FADE_ALPHA = 104
private const val BOTTOM_FADE_ALPHA = 136

class MainActivity : Activity() {
    private enum class Bar { EXPANDED, COMPACT, EDITING }

    private class TabInfo(var url: String? = null, var title: String? = null, var thumb: Bitmap? = null)

    private lateinit var rootView: FrameLayout
    private lateinit var webView: WebView
    private lateinit var blurTarget: BlurTarget
    private lateinit var addressBar: EditText
    private lateinit var progressFill: View
    private lateinit var progressHost: FrameLayout
    private lateinit var backButton: View
    private lateinit var forwardButton: View
    private lateinit var bookmarkIcon: IconButtonView
    private lateinit var reloadIcon: IconButtonView
    private lateinit var tabsIcon: IconButtonView
    private lateinit var navBlur: GlassPillLayout
    private lateinit var toolbarBlur: GlassPillLayout
    private lateinit var reloadBlur: GlassPillLayout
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
    private lateinit var pullIcon: IconButtonView
    private val headerGlass = mutableListOf<LiquidGlassDrawable>()
    private val headerIcons = mutableListOf<IconButtonView>()

    private val tabs = mutableListOf(TabInfo())
    private var currentTab = 0
    private var desktopMode = false
    private val desktopUserAgent =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private lateinit var toolbarParams: FrameLayout.LayoutParams
    private val prefs by lazy { getSharedPreferences("prism_browser", Context.MODE_PRIVATE) }
    private val bookmarksStore by lazy { BookmarksStore(prefs) }
    private val historyStore by lazy { HistoryStore(prefs) }
    private val mainHandler = Handler(Looper.getMainLooper())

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
    private var isLoading = false

    // Adaptive header tint.
    private var headerColor = PRISM_BG
    private var headerAnim: ValueAnimator? = null
    private val sampleColorRunnable = Runnable { samplePageThemeColor() }

    // Pull to refresh.
    private var pullStartY = -1f
    private var pullProgress = 0f
    private var pulling = false

    // Active modal overlay (tab overview, control center, bookmarks/history sheet).
    private var activeDismiss: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = baseUiFlags

        desktopMode = prefs.getBoolean("desktop_mode", false)

        buildInterface()
        configureWebView()

        val incoming = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString
        when {
            !incoming.isNullOrBlank() -> navigate(incoming)
            savedInstanceState != null -> webView.restoreState(savedInstanceState)
            else -> loadHome()
        }
        updateTabBadge()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val incoming = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString
        if (!incoming.isNullOrBlank()) {
            dismissOverlay()
            openNewTab()
            navigate(incoming)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Glass helpers
    // ---------------------------------------------------------------------------------------

    private fun glassFlat(
        themed: Boolean = true,
        cornerDp: Float = -1f,
        tint: Int = GLASS_TINT_HEADER,
        iridescent: Boolean = true
    ): FrameLayout {
        val drawable = LiquidGlassDrawable(this, tint, cornerDp, iridescent)
        if (themed) headerGlass.add(drawable)
        return FrameLayout(this).apply {
            background = drawable
            clipToOutline = true
        }
    }

    private fun edgeBlurStack(edgeAtTop: Boolean): LinearLayout {
        val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (i in 0 until EDGE_BLUR_STRIPS) {
            val t = if (edgeAtTop) (EDGE_BLUR_STRIPS - i).toFloat() / EDGE_BLUR_STRIPS
            else (i + 1).toFloat() / EDGE_BLUR_STRIPS
            val strip = BlurView(this)
            stack.addView(strip, LinearLayout.LayoutParams(-1, 0, 1f))
            pendingStrips.add(Triple(strip, EDGE_BLUR_MAX_RADIUS * t, (EDGE_BLUR_DARKEN * t).toInt()))
        }
        return stack
    }

    private fun fadeDrawable(fromAlpha: Int, toAlpha: Int): GradientDrawable {
        val mid = (fromAlpha + toAlpha) / 2
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(fromAlpha, 8, 9, 18),
                Color.argb((mid * 0.55f).toInt(), 8, 9, 18),
                Color.argb(toAlpha, 8, 9, 18)
            )
        )
    }

    private fun addSquish(v: View) {
        v.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    view.animate().scaleX(0.86f).scaleY(0.86f).setDuration(110)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(440)
                        .setInterpolator(OvershootInterpolator(2.8f)).start()
                }
            }
            false
        }
    }

    private fun tick() {
        window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    // ---------------------------------------------------------------------------------------
    // Interface construction
    // ---------------------------------------------------------------------------------------

    private fun buildInterface() {
        val root = FrameLayout(this).apply { setBackgroundColor(PRISM_BG) }
        rootView = root

        blurTarget = BlurTarget(this)
        webView = WebView(this).apply {
            setBackgroundColor(PRISM_BG)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        blurTarget.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(blurTarget, FrameLayout.LayoutParams(-1, -1))

        // Adaptive header backdrop + progressive melted edge.
        headerBg = View(this).apply { setBackgroundColor(headerColor) }
        root.addView(headerBg, FrameLayout.LayoutParams(-1, dp(60), Gravity.TOP))

        headerShade = View(this).apply { setBackgroundColor(Color.argb(TOP_SHADE_ALPHA, 8, 9, 18)) }
        root.addView(headerShade, FrameLayout.LayoutParams(-1, dp(60), Gravity.TOP))

        topBlurStack = edgeBlurStack(edgeAtTop = true)
        root.addView(topBlurStack, FrameLayout.LayoutParams(-1, dp(42), Gravity.TOP).apply { topMargin = dp(60) })
        topFade = View(this).apply { background = fadeDrawable(TOP_FADE_ALPHA, 0) }
        root.addView(topFade, FrameLayout.LayoutParams(-1, dp(42), Gravity.TOP).apply { topMargin = dp(60) })

        header = FrameLayout(this).apply { setPadding(dp(14), dp(8), dp(14), dp(8)) }

        // Prismatic brand mark pill (returns home).
        val markPill = glassFlat()
        val mark = ImageView(this).apply {
            setImageResource(R.drawable.ic_prism_mark)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        markPill.addView(mark, FrameLayout.LayoutParams(-1, -1))
        markPill.isClickable = true
        markPill.contentDescription = "Home"
        markPill.setOnClickListener { goHome() }
        addSquish(markPill)
        header.addView(markPill, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.START or Gravity.CENTER_VERTICAL))

        // Center site pill.
        val titlePill = glassFlat()
        headerTitle = TextView(this).apply {
            text = "Prism"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(156)
            setPadding(dp(16), 0, dp(16), 0)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        titlePill.addView(headerTitle, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        titlePill.isClickable = true
        titlePill.setOnClickListener {
            addressBar.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(addressBar, InputMethodManager.SHOW_IMPLICIT)
        }
        addSquish(titlePill)
        header.addView(titlePill, FrameLayout.LayoutParams(-2, dp(38), Gravity.CENTER))

        // Control Center menu pill.
        val menuPill = glassFlat()
        val menuIcon = IconButtonView(this, "more").apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Menu"
            setOnClickListener { showControlCenter() }
        }.also { addSquish(it) }
        headerIcons.add(menuIcon)
        menuPill.addView(menuIcon, FrameLayout.LayoutParams(-1, -1))
        header.addView(menuPill, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(50)
        })

        // Tabs overview pill with live count badge.
        val tabsPill = glassFlat()
        tabsIcon = IconButtonView(this, "tabs").apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Tabs"
            setOnClickListener { showTabOverview() }
        }.also { addSquish(it) }
        headerIcons.add(tabsIcon)
        tabsPill.addView(tabsIcon, FrameLayout.LayoutParams(-1, -1))
        header.addView(tabsPill, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.END or Gravity.CENTER_VERTICAL))

        root.addView(header, FrameLayout.LayoutParams(-1, dp(60), Gravity.TOP))

        // Prismatic loading progress bar.
        progressFill = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(PRISM_ACCENT, PRISM_CYAN, PRISM_ROSE)
            )
            visibility = View.GONE
        }
        progressHost = FrameLayout(this)
        progressHost.addView(progressFill, FrameLayout.LayoutParams(0, dp(2.5f.toInt().coerceAtLeast(2))))
        root.addView(progressHost, FrameLayout.LayoutParams(-1, dp(3), Gravity.TOP).apply {
            topMargin = dp(60)
        })

        // Pull-to-refresh liquid-glass blob.
        pullBlob = glassFlat()
        pullIcon = IconButtonView(this, "reload")
        headerIcons.add(pullIcon)
        pullBlob.addView(pullIcon, FrameLayout.LayoutParams(-1, -1))
        pullBlob.alpha = 0f
        root.addView(pullBlob, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // Bottom progressive blur + fade.
        bottomBlurStack = edgeBlurStack(edgeAtTop = false)
        root.addView(bottomBlurStack, FrameLayout.LayoutParams(-1, dp(138), Gravity.BOTTOM))
        bottomFade = View(this).apply { background = fadeDrawable(0, BOTTOM_FADE_ALPHA) }
        root.addView(bottomFade, FrameLayout.LayoutParams(-1, dp(138), Gravity.BOTTOM))

        // Floating liquid-glass bottom toolbar.
        navBlur = GlassPillLayout(this, GLASS_TINT_BAR)
        toolbarBlur = GlassPillLayout(this, GLASS_TINT_BAR)
        reloadBlur = GlassPillLayout(this, GLASS_TINT_BAR)

        val navGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(4), dp(3), dp(4))
        }
        backButton = makeIconButton("back") { if (webView.canGoBack()) webView.goBack() }
        forwardButton = makeIconButton("forward") { if (webView.canGoForward()) webView.goForward() }
        navGroup.addView(backButton, LinearLayout.LayoutParams(dp(38), dp(42)))
        navGroup.addView(forwardButton, LinearLayout.LayoutParams(dp(36), dp(42)))
        navBlur.addView(navGroup, FrameLayout.LayoutParams(dp(82), -1, Gravity.CENTER))

        val addressGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(6), dp(4))
        }
        addressBar = EditText(this).apply {
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(PRISM_MUTED)
            hint = "Search or enter address"
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(4), 0)
            background = null
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    navigate(addressBar.text.toString())
                    true
                } else false
            }
            setOnFocusChangeListener { _, hasFocus -> onAddressFocusChanged(hasFocus) }
        }
        bookmarkIcon = IconButtonView(this, "bookmark").apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Bookmark"
            setOnClickListener { toggleCurrentBookmark() }
            setOnLongClickListener { showSavedSheet(showHistory = false); true }
        }.also { addSquish(it) }
        addressGroup.addView(addressBar, LinearLayout.LayoutParams(0, dp(42), 1f))
        addressGroup.addView(bookmarkIcon, LinearLayout.LayoutParams(dp(38), dp(42)))
        toolbarBlur.addView(addressGroup, FrameLayout.LayoutParams(-1, -1))

        toolbarBlur.swipeEnabled = { !addressBar.hasFocus() && barState != Bar.EDITING }
        toolbarBlur.onSwipe = { dir -> swipeTab(dir) }

        reloadIcon = IconButtonView(this, "reload").apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Reload"
            setOnClickListener {
                if (isLoading) webView.stopLoading() else webView.reload()
            }
        }.also { addSquish(it) }
        reloadBlur.addView(reloadIcon, FrameLayout.LayoutParams(dp(54), -1, Gravity.CENTER))

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        toolbar.addView(navBlur, LinearLayout.LayoutParams(dp(82), dp(54)))
        toolbar.addView(toolbarBlur, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
        toolbar.addView(reloadBlur, LinearLayout.LayoutParams(dp(54), dp(54)))

        toolbarParams = FrameLayout.LayoutParams(-1, dp(58), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(14)
            rightMargin = dp(14)
            bottomMargin = dp(20)
        }
        root.addView(toolbar, toolbarParams)

        setContentView(root)

        listOf(navBlur, toolbarBlur, reloadBlur).forEach {
            it.bindBlur(blurTarget, rootView.background)
        }
        pendingStrips.forEach { (strip, radius, darken) ->
            strip.setupWith(blurTarget)
                .setFrameClearDrawable(rootView.background)
                .setBlurRadius(radius.coerceIn(1f, 25f))
                .setOverlayColor(Color.argb(darken, 8, 9, 18))
        }

        root.setOnApplyWindowInsetsListener { _, insets ->
            statusInsetPx = insets.systemWindowInsetTop
            navInsetPx = insets.systemWindowInsetBottom
            val headerBottom = statusInsetPx + dp(60)

            (headerBg.layoutParams as FrameLayout.LayoutParams).also { it.height = headerBottom }
                .let { headerBg.layoutParams = it }
            (headerShade.layoutParams as FrameLayout.LayoutParams).also { it.height = headerBottom }
                .let { headerShade.layoutParams = it }
            (topBlurStack.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = headerBottom }
                .let { topBlurStack.layoutParams = it }
            (topFade.layoutParams as FrameLayout.LayoutParams).also { it.topMargin = headerBottom }
                .let { topFade.layoutParams = it }
            (bottomBlurStack.layoutParams as FrameLayout.LayoutParams).also { it.height = navInsetPx + dp(138) }
                .let { bottomBlurStack.layoutParams = it }
            (bottomFade.layoutParams as FrameLayout.LayoutParams).also { it.height = navInsetPx + dp(138) }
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
    // Adaptive header tint (reads page theme-color / computed background via JS)
    // ---------------------------------------------------------------------------------------

    private fun applyHeaderTheme(bg: Int) {
        val lum = (0.299f * Color.red(bg) + 0.587f * Color.green(bg) + 0.114f * Color.blue(bg)) / 255f
        val dark = lum < 0.58f
        val inkColor = if (dark) Color.WHITE else Color.rgb(24, 24, 32)
        headerTitle.setTextColor(inkColor)
        headerIcons.forEach { it.setInkColor(inkColor) }
        headerGlass.forEach {
            it.setTintColor(if (dark) GLASS_TINT_HEADER else Color.argb(54, 110, 90, 210))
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

    private fun samplePageThemeColor() {
        if (!::webView.isInitialized) return
        if (currentUrl.isBlank()) {
            animateHeaderTo(PRISM_BG)
            return
        }
        val js = """
            (function(){
              var m=document.querySelector('meta[name="theme-color"]');
              if(m && m.content) return m.content.trim();
              var b=getComputedStyle(document.body||document.documentElement).backgroundColor;
              if(b && b!=='rgba(0, 0, 0, 0)' && b!=='transparent') return b;
              return getComputedStyle(document.documentElement).backgroundColor || '';
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { raw ->
            val cleaned = raw?.trim()?.trim('"') ?: return@evaluateJavascript
            parseCssColor(cleaned)?.let { animateHeaderTo(it) }
        }
    }

    private fun parseCssColor(raw: String): Int? {
        if (raw.isBlank() || raw == "null" || raw == "transparent") return null
        if (raw.startsWith("#")) {
            return runCatching { Color.parseColor(raw) }.getOrNull()
        }
        if (raw.startsWith("rgb")) {
            val nums = Regex("[0-9.]+").findAll(raw).map { it.value.toFloat() }.toList()
            if (nums.size >= 3) {
                val alpha = if (nums.size >= 4) nums[3] else 1f
                if (alpha < 0.25f) return null
                return Color.rgb(
                    nums[0].toInt().coerceIn(0, 255),
                    nums[1].toInt().coerceIn(0, 255),
                    nums[2].toInt().coerceIn(0, 255)
                )
            }
        }
        return null
    }

    // ---------------------------------------------------------------------------------------
    // Morphing toolbar animation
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

        resizeInToolbar(navBlur, (dp(82) * keep).toInt(), barH, 0, 0)
        resizeInToolbar(toolbarBlur, 0, barH, gap, gap)
        resizeInToolbar(reloadBlur, (dp(54) * keep).toInt(), barH, 0, 0)

        val sideVisibility = if (keep < 0.02f) View.GONE else View.VISIBLE
        navBlur.visibility = sideVisibility
        reloadBlur.visibility = sideVisibility
        navBlur.alpha = keep
        reloadBlur.alpha = keep

        val bookmarkAlpha = if (barState == Bar.COMPACT) keep else 1f
        bookmarkIcon.alpha = bookmarkAlpha
        bookmarkIcon.isEnabled = bookmarkAlpha > 0.5f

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
        updateAddressText(force = true)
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
    // Pull to refresh
    // ---------------------------------------------------------------------------------------

    private fun handlePullTouch(event: MotionEvent) {
        if (event.pointerCount > 1) {
            if (pulling) releasePull()
            pullStartY = -1f
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> pullStartY = if (webView.scrollY == 0) event.rawY else -1f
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
            .withEndAction {
                pullIcon.rotation = 0f
                pullBlob.animate().setStartDelay(0)
            }
            .start()
    }

    // ---------------------------------------------------------------------------------------
    // Address bar, header, and WebView wiring
    // ---------------------------------------------------------------------------------------

    private fun cleanUrl(url: String?): String =
        if (url.isNullOrBlank() || url.startsWith(StartPage.BASE_URL)) "" else url

    private fun displayHost(url: String): String {
        if (url.isBlank()) return ""
        return Uri.parse(url).host?.removePrefix("www.") ?: url
    }

    private fun updateAddressText(force: Boolean = false) {
        if (!::addressBar.isInitialized) return
        // Do not clobber user input while actively editing the address bar.
        if (!force && addressBar.hasFocus()) return
        val text = if (addressBar.hasFocus()) currentUrl else displayHost(currentUrl)
        if (addressBar.text.toString() != text) addressBar.setText(text)
    }

    private fun updateBookmarkIcon() {
        if (!::bookmarkIcon.isInitialized) return
        val filled = currentUrl.isNotBlank() && bookmarksStore.contains(currentUrl)
        bookmarkIcon.setIconName(if (filled) "bookmark_filled" else "bookmark")
    }

    private fun updateTabBadge() {
        if (::tabsIcon.isInitialized) tabsIcon.setTabCount(tabs.size)
    }

    private fun updateHeaderTitle() {
        if (!::headerTitle.isInitialized) return
        val title = displayHost(currentUrl).ifEmpty { "Prism" }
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

    private fun applyDesktopUserAgent() {
        webView.settings.apply {
            userAgentString = if (desktopMode) desktopUserAgent else WebSettings.getDefaultUserAgent(this@MainActivity)
            useWideViewPort = true
            loadWithOverviewMode = true
        }
    }

    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        applyDesktopUserAgent()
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
                if (uri.scheme in listOf("http", "https", "about")) return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                isLoading = true
                reloadIcon.setIconName("stop")
                currentUrl = cleanUrl(url)
                updateAddressText()
                updateHeaderTitle()
                updateBookmarkIcon()
                progressFill.visibility = View.VISIBLE
                progressFill.layoutParams = progressFill.layoutParams.apply { width = 0 }
                scrollAccum = 0
                if (barState == Bar.COMPACT) setBarState(Bar.EXPANDED)
                mainHandler.removeCallbacks(sampleColorRunnable)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                isLoading = false
                reloadIcon.setIconName("reload")
                currentUrl = cleanUrl(url)
                updateAddressText()
                updateHeaderTitle()
                updateBookmarkIcon()
                progressFill.visibility = View.GONE
                updateNavigationButtons()
                if (url != null && !url.startsWith(StartPage.BASE_URL)) {
                    val pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: displayHost(url)
                    tabs[currentTab].url = url
                    tabs[currentTab].title = pageTitle
                    historyStore.record(pageTitle, url)
                    prefs.edit().putString("last_page", url).apply()
                }
                mainHandler.removeCallbacks(sampleColorRunnable)
                mainHandler.postDelayed(sampleColorRunnable, 320)
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                val parentWidth = progressHost.width
                progressFill.layoutParams = progressFill.layoutParams.apply {
                    width = (parentWidth * newProgress / 100f).toInt()
                }
                progressFill.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
            }
        }
        webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val filename = URLUtil.guessFileName(url, contentDisposition, mimeType)
                val request = DownloadManager.Request(Uri.parse(url))
                    .setMimeType(mimeType)
                    .addRequestHeader("User-Agent", userAgent)
                    .setTitle(filename)
                    .setDescription("Downloading with Prism")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                Toast.makeText(this, "Downloading $filename", Toast.LENGTH_SHORT).show()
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
        isLoading = false
        reloadIcon.setIconName("reload")
        updateAddressText(force = true)
        updateHeaderTitle()
        updateBookmarkIcon()
        animateHeaderTo(PRISM_BG)
        webView.loadDataWithBaseURL(StartPage.BASE_URL, StartPage.html(), "text/html", "UTF-8", null)
    }

    // ---------------------------------------------------------------------------------------
    // Tabs: switching, swipe gesture, and frosted glass deck overview
    // ---------------------------------------------------------------------------------------

    private fun openNewTab() {
        tabs.add(TabInfo())
        currentTab = tabs.lastIndex
        updateTabBadge()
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
            updateTabBadge()
            loadHome()
            return
        }
        val wasCurrent = index == currentTab
        tabs.removeAt(index)
        if (index < currentTab) currentTab-- else if (wasCurrent) currentTab = currentTab.coerceAtMost(tabs.lastIndex)
        updateTabBadge()
        if (wasCurrent) {
            val url = tabs[currentTab].url
            if (url.isNullOrBlank()) loadHome() else webView.loadUrl(url)
        }
    }

    private fun closeAllTabs() {
        tabs.clear()
        tabs.add(TabInfo())
        currentTab = 0
        updateTabBadge()
        loadHome()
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
                else bmp.recycle()
                done()
            }, mainHandler)
        } catch (_: Exception) {
            bmp.recycle()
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
            setBackgroundColor(Color.argb(242, 8, 9, 18))
            isClickable = true
        }
        val title = TextView(this).apply {
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        val subtitle = TextView(this).apply {
            text = "LIQUID GLASS DECK"
            textSize = 10.5f
            letterSpacing = 0.14f
            setTextColor(PRISM_ACCENT)
        }
        val headerStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(subtitle)
        }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(grid, FrameLayout.LayoutParams(-1, -2))
        panel.addView(scroll, FrameLayout.LayoutParams(-1, -1).apply {
            topMargin = statusInsetPx + dp(74)
            bottomMargin = navInsetPx + dp(104)
        })
        panel.addView(headerStack, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = statusInsetPx + dp(16)
            leftMargin = dp(20)
        })

        // Floating glass bottom dock.
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val clearPill = glassFlat(themed = false, tint = Color.argb(72, 240, 171, 252))
        clearPill.addView(IconButtonView(this, "trash"), FrameLayout.LayoutParams(-1, -1))
        clearPill.isClickable = true
        clearPill.contentDescription = "Close all tabs"
        clearPill.setOnClickListener {
            tick()
            closeAllTabs()
            dismissOverlay()
        }
        addSquish(clearPill)

        val plusPill = glassFlat(themed = false, tint = GLASS_TINT_ACTIVE)
        plusPill.addView(IconButtonView(this, "plus"), FrameLayout.LayoutParams(-1, -1))
        plusPill.isClickable = true
        plusPill.contentDescription = "New tab"
        plusPill.setOnClickListener { dismissOverlay(); openNewTab() }
        addSquish(plusPill)

        val donePill = glassFlat(themed = false, tint = Color.argb(88, 125, 211, 252))
        donePill.addView(TextView(this).apply {
            text = "Done"
            textSize = 15.5f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, FrameLayout.LayoutParams(-1, -1))
        donePill.isClickable = true
        donePill.setOnClickListener { dismissOverlay() }
        addSquish(donePill)

        bar.addView(clearPill, LinearLayout.LayoutParams(dp(54), dp(54)))
        bar.addView(plusPill, LinearLayout.LayoutParams(dp(58), dp(58)).apply { leftMargin = dp(12); rightMargin = dp(12) })
        bar.addView(donePill, LinearLayout.LayoutParams(dp(106), dp(54)))
        panel.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = navInsetPx + dp(24)
        })

        fun populate(animate: Boolean) {
            grid.removeAllViews()
            title.text = "Tabs · ${tabs.size}"
            val side = dp(16)
            val gap = dp(12)
            val cardW = (resources.displayMetrics.widthPixels - side * 2 - gap) / 2
            val ratio = if (webView.width > 0) webView.height.toFloat() / webView.width else 1.7f
            val thumbH = (cardW * ratio * 0.78f).toInt().coerceAtMost(dp(290))
            var currentRow: LinearLayout? = null
            tabs.forEachIndexed { i, info ->
                if (i % 2 == 0) {
                    currentRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(side, 0, side, gap)
                    }
                    grid.addView(currentRow)
                }
                val isActive = i == currentTab
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = LiquidGlassDrawable(
                        this@MainActivity,
                        if (isActive) Color.argb(122, 142, 116, 255) else Color.argb(66, 98, 92, 168),
                        22f,
                        iridescent = isActive,
                        rimWidthDp = if (isActive) 1.8f else 1.1f
                    )
                    clipToOutline = true
                    setPadding(dp(8), dp(6), dp(8), dp(8))
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                top.addView(TextView(this).apply {
                    text = if (info.url.isNullOrBlank()) "Start Page" else (info.title?.takeIf { it.isNotBlank() } ?: displayHost(info.url ?: ""))
                    textSize = 12f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.create("sans-serif-medium", if (isActive) Typeface.BOLD else Typeface.NORMAL)
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                top.addView(TextView(this).apply {
                    text = "\u2715"
                    textSize = 14f
                    setTextColor(Color.argb(215, 255, 255, 255))
                    setPadding(dp(10), dp(6), dp(4), dp(6))
                    isClickable = true
                    setOnClickListener { closeTab(i); populate(false) }
                })
                card.addView(top)
                val thumb = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(Color.rgb(18, 20, 32), 14)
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
                    card.scaleX = 0.86f
                    card.scaleY = 0.86f
                    card.translationY = dp(24).toFloat()
                    card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                        .setStartDelay(i * 42L)
                        .setDuration(440)
                        .setInterpolator(OvershootInterpolator(1.08f))
                        .start()
                }
            }
        }
        populate(true)

        rootView.addView(panel, FrameLayout.LayoutParams(-1, -1))
        panel.alpha = 0f
        panel.scaleX = 1.07f
        panel.scaleY = 1.07f
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320)
            .setInterpolator(DecelerateInterpolator()).start()
        activeDismiss = {
            activeDismiss = null
            panel.animate().alpha(0f).scaleX(1.05f).scaleY(1.05f).setDuration(210)
                .withEndAction { rootView.removeView(panel) }.start()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Liquid-Glass Control Center (morphing menu popup)
    // ---------------------------------------------------------------------------------------

    private fun dismissOverlay() {
        activeDismiss?.invoke()
    }

    private fun showControlCenter() {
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

        val popup = GlassPillLayout(this, GLASS_TINT_POPUP, cornerDp = 28f)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(10))
        }

        // Top site identity pill.
        val siteBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.argb(44, 255, 255, 255), 16)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val isHttps = currentUrl.startsWith("https://")
        siteBanner.addView(IconButtonView(this, if (isHttps) "lock" else "search").apply {
            setInkColor(if (isHttps) PRISM_CYAN else PRISM_ACCENT)
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        siteBanner.addView(TextView(this).apply {
            text = if (currentUrl.isBlank()) "Prism Start Page" else displayHost(currentUrl)
            textSize = 13.5f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        container.addView(siteBanner, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // Quick-action glass tile grid.
        fun quickTile(icon: String, label: String, active: Boolean = false, action: () -> Unit): LinearLayout {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = rounded(
                    if (active) Color.argb(115, 139, 92, 246) else Color.argb(38, 255, 255, 255),
                    16
                )
                setPadding(dp(6), dp(10), dp(6), dp(9))
                isClickable = true
                setOnClickListener {
                    dismissOverlay()
                    rootView.postDelayed({ action() }, 160)
                }
            }
            tile.addView(IconButtonView(this, icon).apply {
                setInkColor(if (active) Color.WHITE else Color.argb(235, 255, 255, 255))
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            tile.addView(TextView(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.argb(235, 255, 255, 255))
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
                setSingleLine(true)
            })
            addSquish(tile)
            return tile
        }

        val gridRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        gridRow.addView(quickTile("plus", "New Tab") { openNewTab() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        val isSaved = currentUrl.isNotBlank() && bookmarksStore.contains(currentUrl)
        gridRow.addView(
            quickTile(if (isSaved) "bookmark_filled" else "bookmark", if (isSaved) "Saved" else "Save", active = isSaved) { toggleCurrentBookmark() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) }
        )
        gridRow.addView(quickTile("share", "Share") { sharePage() }, LinearLayout.LayoutParams(0, -2, 1f))
        container.addView(gridRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        val gridRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        gridRow2.addView(
            quickTile("desktop", if (desktopMode) "Desktop" else "Mobile", active = desktopMode) { toggleDesktopMode() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) }
        )
        gridRow2.addView(quickTile("reload", "Reload") { webView.reload() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        gridRow2.addView(quickTile("trash", "Cache") { clearBrowserCache() }, LinearLayout.LayoutParams(0, -2, 1f))
        container.addView(gridRow2, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        // Divider.
        container.addView(View(this).apply {
            setBackgroundColor(Color.argb(38, 255, 255, 255))
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(6) })

        fun menuRow(icon: String, label: String, count: String? = null, action: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(11), dp(10), dp(11))
                background = rounded(Color.TRANSPARENT, 14)
                isClickable = true
                setOnClickListener {
                    dismissOverlay()
                    rootView.postDelayed({ action() }, 160)
                }
            }
            row.addView(IconButtonView(this, icon), LinearLayout.LayoutParams(dp(22), dp(22)))
            row.addView(TextView(this).apply {
                text = label
                textSize = 14.5f
                setTextColor(Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (count != null) {
                row.addView(TextView(this).apply {
                    text = count
                    textSize = 12f
                    setTextColor(PRISM_ACCENT)
                })
            }
            addSquish(row)
            container.addView(row)
        }

        menuRow("bookmark", "Bookmarks", bookmarksStore.list().size.toString()) { showSavedSheet(showHistory = false) }
        menuRow("history", "History", historyStore.list().size.toString()) { showSavedSheet(showHistory = true) }

        popup.addView(container, FrameLayout.LayoutParams(-1, -2))
        rootView.addView(popup, FrameLayout.LayoutParams(dp(268), -2, Gravity.TOP or Gravity.END).apply {
            topMargin = statusInsetPx + dp(62)
            rightMargin = dp(14)
        })
        popup.bindBlur(blurTarget, rootView.background, radius = 14f)

        popup.pivotX = dp(200).toFloat()
        popup.pivotY = 0f
        popup.scaleX = 0.35f
        popup.scaleY = 0.35f
        popup.alpha = 0f
        popup.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420)
            .setInterpolator(OvershootInterpolator(1.08f)).start()

        activeDismiss = {
            activeDismiss = null
            rootView.removeView(scrim)
            popup.animate().scaleX(0.65f).scaleY(0.65f).alpha(0f).setDuration(180)
                .withEndAction { rootView.removeView(popup) }.start()
        }
    }

    private fun clearBrowserCache() {
        webView.clearCache(true)
        Toast.makeText(this, "Cache cleared", Toast.LENGTH_SHORT).show()
    }

    private fun sharePage() {
        val u = webView.url
        if (!u.isNullOrBlank() && !u.startsWith(StartPage.BASE_URL)) {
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
        applyDesktopUserAgent()
        Toast.makeText(this, if (desktopMode) "Desktop site enabled" else "Mobile site enabled", Toast.LENGTH_SHORT).show()
        val u = webView.url
        if (u.isNullOrBlank() || u.startsWith(StartPage.BASE_URL)) loadHome() else webView.reload()
    }

    // ---------------------------------------------------------------------------------------
    // Bookmarks & History liquid-glass bottom sheet
    // ---------------------------------------------------------------------------------------

    private fun toggleCurrentBookmark() {
        val url = webView.url ?: return
        if (url.startsWith(StartPage.BASE_URL)) {
            Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show()
            return
        }
        val title = webView.title?.takeIf { it.isNotBlank() } ?: displayHost(url)
        val added = bookmarksStore.toggle(title, url)
        updateBookmarkIcon()
        tick()
        Toast.makeText(this, if (added) "Bookmark saved" else "Bookmark removed", Toast.LENGTH_SHORT).show()
    }

    private fun showSavedSheet(showHistory: Boolean) {
        dismissOverlay()
        tick()
        var currentTabIsHistory = showHistory
        var query = ""

        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(120, 0, 0, 0))
            isClickable = true
            alpha = 0f
            setOnClickListener { dismissOverlay() }
        }
        rootView.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val maxH = (resources.displayMetrics.heightPixels * 0.68f).toInt()
        val sheet = GlassPillLayout(this, GLASS_TINT_POPUP, cornerDp = 30f)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(14))
        }

        // Grab handle.
        content.addView(View(this).apply {
            background = rounded(Color.argb(90, 255, 255, 255), 3)
        }, LinearLayout.LayoutParams(dp(40), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12)
        })

        // Header + Done.
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sheetTitle = TextView(this).apply {
            text = if (currentTabIsHistory) "History" else "Bookmarks"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        head.addView(sheetTitle, LinearLayout.LayoutParams(0, -2, 1f))
        val clearBtn = TextView(this).apply {
            text = "Clear"
            textSize = 14f
            setTextColor(PRISM_ROSE)
            setPadding(dp(12), dp(6), dp(8), dp(6))
            visibility = if (currentTabIsHistory) View.VISIBLE else View.GONE
            isClickable = true
        }
        head.addView(clearBtn)
        head.addView(TextView(this).apply {
            text = "Done"
            textSize = 15.5f
            setTextColor(PRISM_CYAN)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), dp(6), dp(2), dp(6))
            isClickable = true
            setOnClickListener { dismissOverlay() }
        })
        content.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // Segmented toggle pills.
        val segRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(Color.argb(40, 255, 255, 255), 14)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val tabBookmarks = TextView(this).apply {
            text = "Bookmarks"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(8))
            isClickable = true
        }
        val tabHistory = TextView(this).apply {
            text = "History"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(8), 0, dp(8))
            isClickable = true
        }
        segRow.addView(tabBookmarks, LinearLayout.LayoutParams(0, -2, 1f))
        segRow.addView(tabHistory, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(segRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // Search filter input.
        val searchBox = EditText(this).apply {
            hint = "Filter saved pages..."
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setHintTextColor(PRISM_MUTED)
            setSingleLine(true)
            background = rounded(Color.argb(38, 255, 255, 255), 14)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        content.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
        }
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        sheet.addView(content, FrameLayout.LayoutParams(-1, -1))
        rootView.addView(sheet, FrameLayout.LayoutParams(-1, maxH, Gravity.BOTTOM).apply {
            leftMargin = dp(10)
            rightMargin = dp(10)
            bottomMargin = navInsetPx + dp(10)
        })
        sheet.bindBlur(blurTarget, rootView.background, radius = 16f)

        val badgeColors = listOf(
            Color.rgb(99, 102, 241),
            Color.rgb(14, 165, 233),
            Color.rgb(168, 85, 247),
            Color.rgb(20, 184, 166),
            Color.rgb(244, 63, 94)
        )

        fun render() {
            sheetTitle.text = if (currentTabIsHistory) "History" else "Bookmarks"
            clearBtn.visibility = if (currentTabIsHistory) View.VISIBLE else View.GONE
            tabBookmarks.background = if (!currentTabIsHistory) rounded(Color.argb(120, 139, 92, 246), 11) else null
            tabBookmarks.setTextColor(if (!currentTabIsHistory) Color.WHITE else PRISM_MUTED)
            tabHistory.background = if (currentTabIsHistory) rounded(Color.argb(120, 14, 165, 233), 11) else null
            tabHistory.setTextColor(if (currentTabIsHistory) Color.WHITE else PRISM_MUTED)

            listBox.removeAllViews()
            val all = if (currentTabIsHistory) historyStore.list() else bookmarksStore.list()
            val q = query.trim().lowercase()
            val items = if (q.isEmpty()) all else all.filter {
                it.title.lowercase().contains(q) || it.url.lowercase().contains(q)
            }
            if (items.isEmpty()) {
                listBox.addView(TextView(this).apply {
                    text = if (q.isNotEmpty()) "No matches" else if (currentTabIsHistory) "No browsing history yet" else "No bookmarks saved yet"
                    textSize = 14.5f
                    setTextColor(PRISM_MUTED)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(32), 0, 0)
                })
                return
            }
            items.forEachIndexed { idx, item ->
                val host = displayHost(item.url)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(9), dp(2), dp(9))
                    isClickable = true
                }
                val avatar = TextView(this).apply {
                    text = host.firstOrNull()?.uppercase() ?: "P"
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    background = rounded(badgeColors[idx % badgeColors.size], 12)
                }
                row.addView(avatar, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(12) })

                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = item.title
                    textSize = 14.5f
                    setTextColor(Color.WHITE)
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(this).apply {
                    text = host
                    textSize = 12f
                    setTextColor(PRISM_MUTED)
                    setSingleLine(true)
                })
                val del = TextView(this).apply {
                    text = "\u2715"
                    textSize = 14.5f
                    setTextColor(PRISM_MUTED)
                    setPadding(dp(14), dp(8), dp(6), dp(8))
                    isClickable = true
                    setOnClickListener {
                        if (currentTabIsHistory) historyStore.remove(item.url)
                        else {
                            bookmarksStore.remove(item.url)
                            updateBookmarkIcon()
                        }
                        render()
                    }
                }
                row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(del)
                row.setOnClickListener {
                    dismissOverlay()
                    navigate(item.url)
                }
                addSquish(row)
                listBox.addView(row)
            }
        }

        tabBookmarks.setOnClickListener { currentTabIsHistory = false; tick(); render() }
        tabHistory.setOnClickListener { currentTabIsHistory = true; tick(); render() }
        clearBtn.setOnClickListener {
            historyStore.clear()
            tick()
            render()
        }
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString() ?: ""
                render()
            }
        })
        render()

        val offscreen = (maxH + dp(60)).toFloat()
        sheet.translationY = offscreen
        sheet.animate().translationY(0f).setDuration(460)
            .setInterpolator(OvershootInterpolator(0.9f)).start()
        scrim.animate().alpha(1f).setDuration(260).start()

        activeDismiss = {
            activeDismiss = null
            scrim.animate().alpha(0f).setDuration(220).start()
            sheet.animate().translationY(offscreen).setDuration(250)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    rootView.removeView(sheet)
                    rootView.removeView(scrim)
                }.start()
        }
    }

    private fun updateNavigationButtons() {
        if (!::backButton.isInitialized) return
        backButton.alpha = if (webView.canGoBack()) 1f else 0.4f
        forwardButton.alpha = if (webView.canGoForward()) 1f else 0.4f
    }

    private fun makeIconButton(icon: String, action: () -> Unit): View =
        IconButtonView(this, icon).apply {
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
        mainHandler.removeCallbacksAndMessages(null)
        morphAnimator?.cancel()
        headerAnim?.cancel()
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }
}

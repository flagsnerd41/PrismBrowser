package com.prism.browser

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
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
import android.widget.TextView
import android.widget.Toast
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView

class MainActivity : Activity() {
    private enum class Bar { EXPANDED, COMPACT, EDITING }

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
    private lateinit var headerTitle: TextView
    private val fadeBlurLayers = mutableListOf<BlurView>()
    private val tabs = mutableListOf<String?>(null)
    private var currentTab = 0
    private var desktopMode = false
    private val desktopUserAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private lateinit var toolbarParams: FrameLayout.LayoutParams
    private val prefs by lazy { getSharedPreferences("prism_browser", Context.MODE_PRIVATE) }
    private val ink = Color.rgb(20, 21, 27)
    private val muted = Color.rgb(157, 160, 175)
    private val accent = Color.rgb(190, 174, 255)

    // Safari-style morphing toolbar state.
    private var barState = Bar.EXPANDED
    private var sideProgress = 0f   // 0 = nav + reload pills visible, 1 = merged into the address pill
    private var shrinkProgress = 0f // 0 = full height, 1 = minimized pill
    private var morphAnimator: ValueAnimator? = null
    private var scrollAccum = 0
    private var currentUrl = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        buildInterface()
        configureWebView()
        if (savedInstanceState != null) webView.restoreState(savedInstanceState) else loadHome()
    }

    private fun glassPill(tint: Int = Color.argb(56, 30, 32, 42)): BlurView =
        BlurView(this).apply {
            background = LiquidGlassDrawable(this@MainActivity, tint)
            clipToOutline = true
            elevation = dp(10).toFloat()
        }

    private fun buildInterface() {
        val root = FrameLayout(this).apply { setBackgroundColor(ink) }

        // BlurTarget records the webpage once through BlurView's hardware RenderNode pipeline.
        blurTarget = BlurTarget(this)
        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        blurTarget.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(blurTarget, FrameLayout.LayoutParams(-1, -1))

        // Soft progressive blur behind the status bar and header.
        addFadeBlur(root, Gravity.TOP, 96, 1)

        // ---- Header: glass mark, centered title capsule, glass tabs button (no wordmark) ----
        header = FrameLayout(this).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val markBlur = glassPill()
        val mark = ImageView(this).apply {
            setImageResource(R.drawable.ic_prism_mark)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
        }
        markBlur.addView(mark, FrameLayout.LayoutParams(-1, -1))
        header.addView(markBlur, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.START or Gravity.CENTER_VERTICAL))

        val titleBlur = glassPill()
        headerTitle = TextView(this).apply {
            text = "Start Page"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(210)
            setPadding(dp(20), 0, dp(20), 0)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        titleBlur.addView(headerTitle, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        header.addView(titleBlur, FrameLayout.LayoutParams(-2, dp(38), Gravity.CENTER))

        val tabsBlur = glassPill()
        val tabsButton = makeIconButton("tabs", Color.TRANSPARENT) { showTabs() }
        tabsBlur.addView(tabsButton, FrameLayout.LayoutParams(-1, -1))
        header.addView(tabsBlur, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(header, FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP))

        progressTrack = View(this).apply { setBackgroundColor(Color.TRANSPARENT) }
        progressFill = View(this).apply {
            setBackgroundColor(accent)
            visibility = View.GONE
        }
        progressHost = FrameLayout(this)
        progressHost.addView(progressTrack, FrameLayout.LayoutParams(-1, dp(2)))
        progressHost.addView(progressFill, FrameLayout.LayoutParams(0, dp(2)))
        val progressParams = FrameLayout.LayoutParams(-1, dp(2), Gravity.TOP).apply {
            topMargin = dp(58)
        }
        root.addView(progressHost, progressParams)

        // ---- Liquid-glass floating toolbar: navigation, address, reload morph in and out ----
        navBlur = glassPill()
        toolbarBlur = glassPill()
        reloadBlur = glassPill()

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
        navBlur.addView(navGroup, FrameLayout.LayoutParams(dp(80), -1, Gravity.CENTER))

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
        addressGroup.addView(addressBar, LinearLayout.LayoutParams(0, dp(42), 1f))
        addressGroup.addView(bookmarkButton, LinearLayout.LayoutParams(dp(38), dp(42)))
        toolbarBlur.addView(addressGroup, FrameLayout.LayoutParams(-1, -1))

        val reload = makeIconButton("reload", Color.TRANSPARENT) { webView.reload() }
        reloadBlur.addView(reload, FrameLayout.LayoutParams(dp(54), -1, Gravity.CENTER))

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        toolbar.addView(navBlur, LinearLayout.LayoutParams(dp(80), dp(54)))
        toolbar.addView(toolbarBlur, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
        toolbar.addView(reloadBlur, LinearLayout.LayoutParams(dp(54), dp(54)))

        toolbarParams = FrameLayout.LayoutParams(-1, dp(58), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(14)
            rightMargin = dp(14)
            bottomMargin = dp(22)
        }
        root.addView(toolbar, toolbarParams)

        setContentView(root)

        fadeBlurLayers.forEach { blur ->
            blur.setupWith(blurTarget)
                .setFrameClearDrawable(root.background)
                .setBlurRadius(6f)
                .setOverlayColor(Color.TRANSPARENT)
        }

        listOf(markBlur, titleBlur, tabsBlur, navBlur, toolbarBlur, reloadBlur).forEach { pill ->
            pill.setupWith(blurTarget)
                .setFrameClearDrawable(root.background)
                .setBlurRadius(10f)
                .setOverlayColor(Color.argb(18, 35, 37, 46))
        }

        // Extend the fades behind system bars while keeping controls clear of them.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val statusInset = insets.systemWindowInsetTop
            val navInset = insets.systemWindowInsetBottom
            (header.layoutParams as FrameLayout.LayoutParams).apply {
                topMargin = statusInset
            }.also { header.layoutParams = it }
            (progressHost.layoutParams as FrameLayout.LayoutParams).apply {
                topMargin = statusInset + dp(58)
            }.also { progressHost.layoutParams = it }
            toolbarParams.bottomMargin = navInset + dp(14)
            toolbar.layoutParams = toolbarParams
            insets
        }
        root.requestApplyInsets()
        applyMorph(0f, 0f)
        updateNavigationButtons()
    }

    // ---------------------------------------------------------------------------------------
    // Morph animation: the toolbar fluidly merges into a minimized address pill and back.
    // ---------------------------------------------------------------------------------------

    private fun setBarState(state: Bar) {
        if (state == barState) return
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

    private fun addFadeBlur(
        root: FrameLayout,
        gravity: Int,
        totalHeightDp: Int,
        stripCount: Int
    ) {
        // A single full-width BlurView avoids the visible horizontal bands caused by strips.
        val blur = FadeBlurView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = false
            isFocusable = false
        }
        root.addView(
            blur,
            FrameLayout.LayoutParams(-1, dp(totalHeightDp), gravity)
        )
        fadeBlurLayers.add(blur)
    }

    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        webView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            onWebScrolled(scrollY, oldScrollY)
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
                    tabs[currentTab] = url
                    prefs.edit().putString("last_page", url).apply()
                }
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

    private fun loadHome() {
        currentUrl = ""
        updateAddressText()
        updateHeaderTitle()
        val html = """
            <!doctype html>
            <html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
            <link rel="preconnect" href="https://fonts.googleapis.com">
            <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
            <link href="https://fonts.googleapis.com/css2?family=DM+Sans:wght@400;500;600;700&family=Space+Grotesk:wght@500;600;700&display=swap" rel="stylesheet">
            <style>
            *{box-sizing:border-box}html,body{margin:0;min-height:100%;font-family:'DM Sans',sans-serif;color:#fff}
            body{min-height:100vh;background:#11131b;background-size:cover;background-position:center;background-attachment:fixed;transition:background-image .35s ease}
            body:before{content:'';position:fixed;inset:0;background:linear-gradient(180deg,rgba(8,10,17,.34),rgba(8,10,17,.56) 42%,rgba(8,10,17,.88));z-index:0}
            .page{position:relative;z-index:1;max-width:680px;margin:auto;padding:15vh 25px 44px}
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
    private fun showTabs() {
        val labels = mutableListOf("＋  New tab", "Desktop site: " + if (desktopMode) "On ✓" else "Off")
        tabs.forEachIndexed { index, url ->
            val title = if (url.isNullOrBlank()) "Start page" else Uri.parse(url).host ?: url
            labels.add((if (index == currentTab) "● " else "") + (index + 1) + ". " + title)
        }
        AlertDialog.Builder(this).setTitle("Tabs · ${tabs.size}")
            .setItems(labels.toTypedArray()) { _, which ->
                when (which) {
                    0 -> { tabs.add(null); currentTab = tabs.lastIndex; loadHome() }
                    1 -> toggleDesktopMode()
                    else -> {
                        currentTab = which - 2
                        val url = tabs[currentTab]
                        if (url.isNullOrBlank()) loadHome() else webView.loadUrl(url)
                    }
                }
            }
            .setNeutralButton("Close current tab") { _, _ ->
                if (tabs.size > 1) { tabs.removeAt(currentTab); currentTab = (currentTab - 1).coerceAtLeast(0) }
                else tabs[0] = null
                val url = tabs[currentTab]; if (url.isNullOrBlank()) loadHome() else webView.loadUrl(url)
            }.setNegativeButton("Done", null).show()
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
        val currentUrl = webView.url
        if (currentUrl.isNullOrBlank() || currentUrl.startsWith("https://prism.local/")) loadHome()
        else webView.reload()
    }

    private fun showBookmarks() {
        val saved = prefs.getStringSet("bookmarks", emptySet())?.toList()?.sorted() ?: emptyList()
        if (saved.isEmpty()) { Toast.makeText(this, "No bookmarks yet", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle("Bookmarks")
            .setItems(saved.map { it.substringBefore("|") }.toTypedArray()) { _, which -> navigate(saved[which].substringAfter("|", "")) }
            .setNegativeButton("Close", null).show()
    }

    private fun saveBookmark() {
        val url = webView.url ?: return
        val title = webView.title?.takeIf { it.isNotBlank() } ?: url
        val saved = prefs.getStringSet("bookmarks", emptySet())?.toMutableSet() ?: mutableSetOf()
        saved.add(title + "|" + url)
        prefs.edit().putStringSet("bookmarks", saved).apply()
        Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show()
        showBookmarks()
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
            // Liquid squish: shrink under the finger, spring back with an overshoot.
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.8f).scaleY(0.8f)
                        .setDuration(120).setInterpolator(DecelerateInterpolator()).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(460).setInterpolator(OvershootInterpolator(3.2f)).start()
                }
                false
            }
        }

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
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        morphAnimator?.cancel()
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }
}

/** Damped spring curve: overshoots the target slightly, then settles. Drives the morph animations. */
private class SpringInterpolator : Interpolator {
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
private class LiquidGlassDrawable(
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

private class FadeBlurView(context: Context) : BlurView(context) {
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    override fun draw(canvas: Canvas) {
        if (width == 0 || height == 0) {
            super.draw(canvas)
            return
        }
        val checkpoint = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        super.draw(canvas)
        maskPaint.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, 0.18f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), maskPaint)
        maskPaint.shader = null
        canvas.restoreToCount(checkpoint)
    }
}


private class IconButtonView(context: Context, private val icon: String) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val density = resources.displayMetrics.density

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
        }
        canvas.restoreToCount(save)
    }
}

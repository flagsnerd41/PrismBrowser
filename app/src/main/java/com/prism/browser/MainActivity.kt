package com.prism.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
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
    private lateinit var webView: WebView
    private lateinit var addressBar: EditText
    private lateinit var progressFill: View
    private lateinit var backButton: View
    private lateinit var forwardButton: View
    private val tabs = mutableListOf<String?>(null)
    private var currentTab = 0
    private var desktopMode = false
    private val homeUrl = "https://prism.local/"
    private val desktopUserAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val prefs by lazy { getSharedPreferences("prism_browser", Context.MODE_PRIVATE) }
    private val muted = Color.rgb(157, 160, 175)
    private val accent = Color.rgb(190, 174, 255)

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

    private fun buildInterface() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(20, 21, 27)) }

        // BlurTarget records the webpage once; the glass pills blur it through BlurView's RenderNode pipeline.
        val blurTarget = BlurTarget(this)
        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        blurTarget.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(blurTarget, FrameLayout.LayoutParams(-1, -1))

        // Cheap top scrim: a static gradient keeps the header legible with no blur pass or offscreen layer.
        val scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(170, 12, 13, 20), Color.TRANSPARENT)
            )
        }
        root.addView(scrim, FrameLayout.LayoutParams(-1, dp(110), Gravity.TOP))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(8), dp(14), dp(8))
        }
        val goHome = View.OnClickListener { loadHome() }
        val mark = ImageView(this).apply {
            setImageResource(R.drawable.ic_prism_mark)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener(goHome)
        }
        header.addView(mark, LinearLayout.LayoutParams(dp(25), dp(29)).apply { rightMargin = dp(9) })
        header.addView(TextView(this).apply {
            text = "prism"
            textSize = 23f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setOnClickListener(goHome)
        })
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(makeIconButton("list") { showBookmarks() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        header.addView(makeIconButton("tabs") { showTabs() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        root.addView(header, FrameLayout.LayoutParams(-1, dp(58), Gravity.TOP))

        // Progress bar is scaled, not resized, so loading never triggers a layout pass.
        progressFill = View(this).apply {
            setBackgroundColor(accent)
            pivotX = 0f
            scaleX = 0f
            visibility = View.GONE
        }
        root.addView(progressFill, FrameLayout.LayoutParams(-1, dp(2), Gravity.TOP).apply { topMargin = dp(58) })

        // Floating liquid-glass toolbar: navigation, address and reload are separate pills.
        val navPill = glassPill()
        val addressPill = glassPill()
        val reloadPill = glassPill()

        backButton = makeIconButton("back") { if (webView.canGoBack()) webView.goBack() }
        forwardButton = makeIconButton("forward") { if (webView.canGoForward()) webView.goForward() }
        navPill.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(4), dp(3), dp(4))
            addView(backButton, LinearLayout.LayoutParams(dp(38), dp(42)))
            addView(forwardButton, LinearLayout.LayoutParams(dp(34), dp(42)))
        }, FrameLayout.LayoutParams(-1, -1))

        addressBar = EditText(this).apply {
            setSingleLine(true)
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
            hint = "Search or enter address"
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
        }
        addressPill.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(4), dp(5), dp(4))
            addView(addressBar, LinearLayout.LayoutParams(0, dp(42), 1f))
            addView(makeIconButton("bookmark") { saveBookmark() }, LinearLayout.LayoutParams(dp(38), dp(42)))
        }, FrameLayout.LayoutParams(-1, -1))

        reloadPill.addView(makeIconButton("reload") { webView.reload() }, FrameLayout.LayoutParams(-1, -1))

        val toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER }
        toolbar.addView(navPill, LinearLayout.LayoutParams(dp(80), dp(54)))
        toolbar.addView(addressPill, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
        toolbar.addView(reloadPill, LinearLayout.LayoutParams(dp(54), dp(54)))
        val toolbarParams = FrameLayout.LayoutParams(-1, dp(58), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(14)
            rightMargin = dp(14)
            bottomMargin = dp(22)
        }
        root.addView(toolbar, toolbarParams)

        setContentView(root)

        listOf(navPill, addressPill, reloadPill).forEach { pill ->
            pill.setupWith(blurTarget)
                .setFrameClearDrawable(root.background)
                .setBlurRadius(8f)
                .setOverlayColor(Color.argb(18, 35, 37, 46))
        }

        // Keep controls clear of the system bars while the scrim and webpage extend behind them.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top = insets.systemWindowInsetTop
            val bottom = insets.systemWindowInsetBottom
            header.layoutParams = (header.layoutParams as FrameLayout.LayoutParams).apply { topMargin = top }
            scrim.layoutParams = (scrim.layoutParams as FrameLayout.LayoutParams).apply { height = top + dp(80) }
            progressFill.layoutParams = (progressFill.layoutParams as FrameLayout.LayoutParams).apply { topMargin = top + dp(58) }
            toolbar.layoutParams = toolbarParams.apply { bottomMargin = bottom + dp(14) }
            insets
        }
        root.requestApplyInsets()
        updateNavigationButtons()
    }

    private fun glassPill(): BlurView = BlurView(this).apply {
        background = GlassDrawable(resources.displayMetrics.density)
        clipToOutline = true
        elevation = dp(8).toFloat()
    }

    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                return uri.scheme !in listOf("http", "https", "about")
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                addressBar.setText(shown(url))
                progressFill.scaleX = 0f
                progressFill.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                addressBar.setText(shown(url))
                progressFill.visibility = View.GONE
                updateNavigationButtons()
                if (url != null && !url.startsWith(homeUrl)) {
                    tabs[currentTab] = url
                    prefs.edit().putString("last_page", url).apply()
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressFill.scaleX = newProgress / 100f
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

    private fun shown(url: String?): String = if (url == null || url.startsWith(homeUrl)) "" else url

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
        addressBar.setText("")
        val saved = prefs.getStringSet("bookmarks", emptySet())?.sorted().orEmpty()
            .map { it.substringBefore("|") to it.substringAfter("|", "") }
        webView.loadDataWithBaseURL(homeUrl, StartPage.html(saved), "text/html", "UTF-8", null)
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
        if (currentUrl.isNullOrBlank() || currentUrl.startsWith(homeUrl)) loadHome() else webView.reload()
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
        if (url.startsWith(homeUrl)) return
        val title = webView.title?.takeIf { it.isNotBlank() } ?: url
        val saved = prefs.getStringSet("bookmarks", emptySet())?.toMutableSet() ?: mutableSetOf()
        saved.add(title + "|" + url)
        prefs.edit().putStringSet("bookmarks", saved).apply()
        Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show()
    }

    private fun updateNavigationButtons() {
        if (!::backButton.isInitialized) return
        backButton.alpha = if (webView.canGoBack()) 1f else 0.45f
        forwardButton.alpha = if (webView.canGoForward()) 1f else 0.45f
    }

    private fun makeIconButton(icon: String, action: () -> Unit): View =
        IconButtonView(this, icon).apply {
            isClickable = true
            isFocusable = true
            contentDescription = when (icon) {
                "list" -> "Bookmarks"
                "bookmark" -> "Save bookmark"
                else -> icon.replaceFirstChar { it.uppercase() }
            }
            setOnClickListener { action() }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }
}

/** Vector-style icon that swells under the finger and settles back with a little overshoot, like a drop of liquid. */
private class IconButtonView(context: Context, private val icon: String) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val density = resources.displayMetrics.density

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        animate().cancel()
        if (pressed) {
            animate().scaleX(1.22f).scaleY(1.22f).setDuration(110).setInterpolator(DecelerateInterpolator()).start()
        } else {
            animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator(3f)).start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val save = canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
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
            "list" -> {
                path.moveTo(-5f, -4.5f); path.lineTo(5f, -4.5f)
                path.moveTo(-5f, 0f); path.lineTo(5f, 0f)
                path.moveTo(-5f, 4.5f); path.lineTo(1.5f, 4.5f)
                canvas.drawPath(path, paint)
            }
            "reload" -> {
                canvas.drawArc(RectF(-5.5f, -5.5f, 5.5f, 5.5f), 42f, 285f, false, paint)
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

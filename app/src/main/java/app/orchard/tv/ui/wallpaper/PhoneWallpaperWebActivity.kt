package app.orchard.tv.ui.wallpaper

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import app.orchard.tv.BuildConfig
import app.orchard.tv.R
import app.orchard.tv.policy.LockOwnedSurface
import app.orchard.tv.wallpaper.PhoneServer
import com.planyourtv.log.TvLog

private const val TAG = "AerialPhoneWallpaper"
private const val RETRY_MS = 10_000L
private const val REQUEST_FILE_CHOOSER = 0x574c

/** The page's embedded top-bar back button asks the host to close through this private scheme. */
private const val HOST_SCHEME = "planyourtv-wallpaper"

/**
 * The phone shell's parent-mode Personalize page: the Aerial phone page's wallpaper section,
 * served by [PhoneServer] over loopback and trimmed with `?embed=wallpaper`.
 *
 * The page is the phone-facing counterpart of the TV's Personalize sheet (the same page a TV's
 * QR opens); the TV sheet is a landscape, remote-first layout that does not fit the phone shell.
 * It runs in an activity of its own for the reason
 * [app.orchard.tv.ui.policy.KidsWallWebActivity] does: inside the desktop's Compose tree the
 * page's media-query viewport reads zero height on the phone build, collapsing its vh-sized
 * sheets.
 *
 * No LAN address and no code are needed: the link is the local service's loopback address.
 */
class PhoneWallpaperWebActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var statusView: TextView? = null
    private var pendingChoice: ValueCallback<Array<Uri>>? = null
    private var reloadScheduled = false

    /**
     * Holds the watchdog's own-surface marker while this page is visible. Without it the
     * no-guard lock watchdog reads the page as an app the child opened and brings the lock
     * desktop back about half a second after it opened.
     */
    private var holdsLockOwnedSurface = false

    @Volatile
    private var destroyed = false

    /** Asks the local service for the loopback link, then loads it. Retried until it opens. */
    private val pollForLink = object : Runnable {
        override fun run() {
            if (destroyed) return
            Thread({
                val url = PhoneServer.wallpaperLoopbackLink(this@PhoneWallpaperWebActivity)
                main.post {
                    if (destroyed) return@post
                    if (url != null) {
                        showPage(url)
                    } else {
                        showStatus(getString(R.string.cc_kidswall_unavailable))
                        main.postDelayed(this, RETRY_MS)
                    }
                }
            }, "phone-wallpaper-link").start()
        }
    }

    // The page picks its palette from prefers-color-scheme, which follows this activity's
    // uiMode; the phone may be in dark mode while the page is light. Wrap the base context in
    // light mode so the in-app door shows the same page as the parent app.
    override fun attachBaseContext(newBase: Context) {
        val light = Configuration(newBase.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                Configuration.UI_MODE_NIGHT_NO
        }
        super.attachBaseContext(newBase.createConfigurationContext(light))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        holdLockOwnedSurface()
        // Theme.Aerial (and the phone shell on top of it) is the TV's black; the page is light.
        window.setBackgroundDrawable(ColorDrawable(Color.WHITE))
        applyLightSystemBars()

        val root = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        val page = buildWallpaperWebView()
        root.addView(
            page,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        val status = TextView(this).apply {
            text = "…"
            setTextColor(Color.parseColor("#5A6B7A"))
            textSize = 15f
            gravity = Gravity.CENTER
        }
        root.addView(
            status,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        setContentView(root)
        webView = page
        statusView = status
        pollForLink.run()
    }

    private fun showPage(url: String) {
        val page = webView ?: return
        statusView?.visibility = View.GONE
        page.visibility = View.VISIBLE
        // Load only once this view has a real size: a WebView that starts loading at 0x0 keeps
        // that empty size as the page's media-query viewport (every vh-sized sheet collapses)
        // even though window.innerWidth/Height report the real screen. The link can arrive
        // before the first layout pass (the WebView is GONE until then), so wait for the layout
        // that the visibility change triggers instead of loading immediately.
        if (page.width > 0 && page.height > 0) {
            page.loadUrl(url)
            return
        }
        page.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int,
            ) {
                if (v.width <= 0 || v.height <= 0) return
                v.removeOnLayoutChangeListener(this)
                page.loadUrl(url)
            }
        })
    }

    private fun showStatus(message: CharSequence) {
        statusView?.apply {
            text = message
            visibility = View.VISIBLE
        }
    }

    private fun scheduleReload() {
        if (destroyed || reloadScheduled) return
        reloadScheduled = true
        main.postDelayed({
            if (!destroyed) {
                reloadScheduled = false
                webView?.reload()
            }
        }, RETRY_MS)
    }

    /** White system bars with dark icons, the way the parent app's light shell looks. */
    @Suppress("DEPRECATION")
    private fun applyLightSystemBars() {
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        var flags = window.decorView.systemUiVisibility
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
    }

    /**
     * The embedded top bar's back button is the only page affordance that needs the host; it
     * navigates to [HOST_SCHEME]. Everything else stays inside the WebView.
     */
    private fun handleHostUrl(uri: Uri): Boolean {
        if (uri.scheme != HOST_SCHEME) return false
        if (uri.host == "back") finish()
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_FILE_CHOOSER) {
            val callback = pendingChoice
            pendingChoice = null
            val uris = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            runCatching { callback?.onReceiveValue(uris) }
                .onFailure { TvLog.w(TAG, "could not answer the file chooser", it) }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        releaseLockOwnedSurface()
        super.onStop()
    }

    override fun onDestroy() {
        destroyed = true
        releaseLockOwnedSurface()
        main.removeCallbacksAndMessages(null)
        runCatching { pendingChoice?.onReceiveValue(null) }
        pendingChoice = null
        webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.clearHistory()
            view.removeAllViews()
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    /** Marks this page as the app's own front surface for the no-guard lock watchdog. */
    private fun holdLockOwnedSurface() {
        if (holdsLockOwnedSurface) return
        holdsLockOwnedSurface = true
        LockOwnedSurface.enter()
    }

    private fun releaseLockOwnedSurface() {
        if (!holdsLockOwnedSurface) return
        holdsLockOwnedSurface = false
        LockOwnedSurface.exit()
    }

    private fun buildWallpaperWebView(): WebView {
        if (BuildConfig.DEBUG_LOGS) WebView.setWebContentsDebuggingEnabled(true)
        return WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            visibility = View.GONE
            // The same settings the parent app uses to show this phone page over the LAN from a
            // scanned code; the page is built for that browser surface.
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                allowContentAccess = true
                useWideViewPort = true
                loadWithOverviewMode = false
                setSupportZoom(true)
                builtInZoomControls = false
                displayZoomControls = false
                mediaPlaybackRequiresUserGesture = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                setSupportMultipleWindows(false)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setForceDarkAllowed(false)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                settings.isAlgorithmicDarkeningAllowed = false
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                settings.forceDark = WebSettings.FORCE_DARK_OFF
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean = request?.url?.let(::handleHostUrl) ?: false

                // API 21 and 22 never call the request-based overload.
                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
                    url != null && handleHostUrl(Uri.parse(url))

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    reloadScheduled = false
                    super.onPageStarted(view, url, favicon)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    statusView?.visibility = View.GONE
                    super.onPageFinished(view, url)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    if (request?.isForMainFrame == true) {
                        showStatus(getString(R.string.cc_kidswall_unavailable))
                        scheduleReload()
                    }
                }

                // API 21 and 22 never call the request-based overload.
                @Deprecated("Deprecated in Java")
                override fun onReceivedError(
                    view: WebView?,
                    errorCode: Int,
                    description: String?,
                    failingUrl: String?,
                ) {
                    if (failingUrl != null && failingUrl == view?.url) {
                        showStatus(getString(R.string.cc_kidswall_unavailable))
                        scheduleReload()
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?,
                ): Boolean {
                    if (filePathCallback == null || fileChooserParams == null) return false
                    runCatching { pendingChoice?.onReceiveValue(null) }
                    pendingChoice = filePathCallback
                    return try {
                        startActivityForResult(fileChooserParams.createIntent(), REQUEST_FILE_CHOOSER)
                        true
                    } catch (e: Exception) {
                        pendingChoice = null
                        runCatching { filePathCallback.onReceiveValue(null) }
                        TvLog.w(TAG, "no system picker for the wallpaper upload", e)
                        false
                    }
                }

                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    val where = "${message.sourceId()}:${message.lineNumber()}"
                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        TvLog.w(TAG, "page console error: ${message.message()} ($where)")
                    } else {
                        TvLog.i(TAG, "page console: ${message.message()} ($where)")
                    }
                    return true
                }
            }
        }
    }
}

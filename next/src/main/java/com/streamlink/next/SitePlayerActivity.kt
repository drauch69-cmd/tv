package com.streamlink.next

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.KeyEvent
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.streamlink.core.PageRules
import com.streamlink.core.log.Area
import java.io.ByteArrayInputStream

/**
 * The site's own player, full screen (StreamLink Next). Only opened when the viewer picks "Use the site's player" on
 * "No working stream"; never by itself. Popups, off-site page moves and ad hosts are blocked.
 */
class SitePlayerActivity : Activity() {
    private var web: WebView? = null
    private var custom: View? = null
    private lateinit var frame: FrameLayout
    private var site = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL) ?: return finish()
        site = Uri.parse(url).host ?: ""
        Graph.mode = Mode.SitePlayer
        Graph.log(Area.PLAY, "Opened the site's own player")
        frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val w = try { WebView(this) } catch (_: Throwable) {
            Graph.log(Area.PLAY, "The TV's browser engine isn't available")
            android.widget.Toast.makeText(this, "The TV's browser isn't available right now", android.widget.Toast.LENGTH_LONG).show()
            return finish()
        }
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.setSupportMultipleWindows(true)
        w.settings.javaScriptCanOpenWindowsAutomatically = false
        w.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?) = false
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                custom = view
                frame.addView(view, FrameLayout.LayoutParams(-1, -1))
            }
            override fun onHideCustomView() {
                custom?.let { frame.removeView(it) }
                custom = null
            }
        }
        w.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                web = null
                Browser.dispose(view, detail, Area.PLAY)
                if (!isFinishing) {
                    android.widget.Toast.makeText(this@SitePlayerActivity, "The site's player closed. Try again.", android.widget.Toast.LENGTH_LONG).show()
                    finish()
                }
                return true
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val to = request.url.host ?: return true
                val stay = PageRules.baseDomain(to) == PageRules.baseDomain(site)
                if (!stay) Graph.log(Area.PLAY, "Blocked a move to another site")
                return !stay
            }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val h = request.url.host ?: return null
                return if (PageRules.isBlockedHost(h)) WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) else null
            }
        }
        frame.addView(w, FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)
        web = w
        w.loadUrl(url)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && custom != null) {
            web?.webChromeClient?.onHideCustomView()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Off the screen (Home, another app): the page would keep playing its sound, so it closes (as Sports). */
    override fun onStop() {
        super.onStop()
        finish()
    }

    override fun onDestroy() {
        web?.let { it.stopLoading(); it.destroy() }
        web = null
        if (Graph.mode == Mode.SitePlayer) Graph.mode = Mode.Idle
        super.onDestroy()
    }

    companion object { const val EXTRA_URL = "url" }
}

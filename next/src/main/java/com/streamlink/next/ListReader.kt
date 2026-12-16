package com.streamlink.next

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.streamlink.core.FeedRecipe
import com.streamlink.core.FramePick
import com.streamlink.core.ListParse
import com.streamlink.core.ListRecipe
import com.streamlink.core.ListResult
import com.streamlink.core.ListStatus
import com.streamlink.core.MiniJson
import com.streamlink.core.PageRules
import com.streamlink.core.UrlText
import com.streamlink.core.log.Area
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.time.ZoneId
import java.util.Locale

/**
 * Reads one list page (StreamLink Next). A site with a data-file recipe is downloaded with no browser; otherwise the
 * page is drawn in a hidden browser and list-extract.js reads its rows (structure only, never site words). Steps:
 * load -> wait until the page stops changing -> press "show more" once -> read; nothing found -> follow a big
 * embedded frame, or scroll once and read again. One read per reader; [Lists] runs them one at a time.
 */
class ListReader(private val holder: ViewGroup, private val recipes: List<ListRecipe>, private val onDone: (ListResult) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var url = ""
    private var page = ""
    private var t0 = 0L
    private var done = false
    private var loaded = false
    private var lastSig: String? = null
    private var same = 0
    private var expanded = false
    private var scrolled = false
    private var followed: String? = null
    private var extracting = false

    private fun secs() = String.format(Locale.US, "%.1f s", (SystemClock.elapsedRealtime() - t0) / 1000.0)

    fun read(listUrl: String) {
        url = listUrl
        page = listUrl
        t0 = SystemClock.elapsedRealtime()
        val host = Uri.parse(listUrl).host
        val recipe = ListRecipe.match(recipes, host)
        val feed = recipe?.feed
        if (feed != null) {
            val feedUrl = FeedRecipe.feedUrl(feed, listUrl)?.let { ListRecipe.followMove(it, recipe.host, host) }
            if (feedUrl != null) return readFeed(feedUrl, feed, recipe)
            Graph.log(Area.LIST, "Data file address needs a part this list's address doesn't have; reading the page")
        }
        readPage()
    }

    fun cancel() {
        done = true
        cleanup()
    }

    // ---- data file ----

    private fun readFeed(feedUrl: String, feed: FeedRecipe.Feed, recipe: ListRecipe) {
        Graph.log(Area.LIST, "Loading ${UrlText.host(url)} from the site's data file")
        Net.executor.execute {
            val items = try {
                val c = Net.open(feedUrl).apply {
                    setRequestProperty("Referer", this@ListReader.url)
                    setRequestProperty("Accept", "application/json,*/*")
                }
                val text = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                FeedRecipe.items(text, feed, url, System.currentTimeMillis())
            } catch (e: Exception) {
                Graph.log(Area.LIST, "Data file failed (${e.javaClass.simpleName}); reading the page")
                null
            }
            main.post {
                if (done) return@post
                if (items.isNullOrEmpty()) return@post readPage()
                Graph.log(Area.LIST, "Read ${items.size} events from the data file in ${secs()}")
                finish(ListResult(url, "", items, "recipe:${recipe.host}", null))
            }
        }
    }

    // ---- page ----

    @SuppressLint("SetJavaScriptEnabled")
    private fun readPage() {
        Graph.log(Area.LIST, "Loading ${UrlText.host(url)}")
        val w = try { WebView(holder.context) } catch (e: Throwable) {
            return finish(fail("The TV's browser engine isn't available"))
        }
        w.alpha = 0.01f
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.blockNetworkImage = true
        w.settings.mediaPlaybackRequiresUserGesture = true
        w.settings.setSupportMultipleWindows(true)
        w.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?) = false
        }
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) { if (u != null && u.startsWith("http")) page = u }
            override fun onPageFinished(view: WebView, u: String?) {
                if (!loaded && !done) {
                    loaded = true
                    Graph.log(Area.LIST, "Page loaded after ${secs()}")
                    main.postDelayed({ poll() }, POLL_MS)
                }
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && !PageRules.sameSite(page, request.url.toString())
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val h = request.url.host
                val path = (request.url.path ?: "").lowercase()
                val heavy = MEDIA_ENDINGS.any { path.endsWith(it) }
                return if (heavy || PageRules.isBlockedHost(h) || PageRules.isLocalHost(h, Net.localIp())) EMPTY() else null
            }
        }
        holder.addView(w, ViewGroup.LayoutParams(1280, 720))
        web = w
        main.postDelayed({ timeUp() }, TIMEOUT_MS)
        w.loadUrl(url)
    }

    /** Waits until the page's text and element count stop changing (two equal looks in a row). */
    private fun poll() {
        val w = web ?: return
        if (done || extracting) return
        w.evaluateJavascript(SIGNATURE_JS) { sig ->
            if (done || extracting) return@evaluateJavascript
            if (sig == lastSig) same++ else { same = 0; lastSig = sig }
            if (same >= 2) expandThenExtract() else main.postDelayed({ poll() }, POLL_MS)
        }
    }

    private fun expandThenExtract() {
        val w = web ?: return
        if (expanded) return extract()
        expanded = true
        val script = asset("list-expand.js") ?: return extract()
        w.evaluateJavascript("($script)()") { raw ->
            if (done) return@evaluateJavascript
            val pressed = try {
                val inner = MiniJson.parse(raw ?: "null") as? String
                ((MiniJson.parse(inner ?: "") as? Map<*, *>)?.get("pressed") as? Double)?.toInt() ?: 0
            } catch (_: Exception) { 0 }
            if (pressed <= 0) return@evaluateJavascript extract()
            Graph.log(Area.LIST, "Pressed $pressed 'show more' button(s)")
            main.postDelayed({ extract() }, EXPAND_SETTLE_MS)
        }
    }

    private fun extract() {
        val w = web ?: return
        if (done || extracting) return
        extracting = true
        val recipe = ListRecipe.match(recipes, Uri.parse(page).host) ?: ListRecipe.match(recipes, Uri.parse(url).host)
        val rowRecipe = recipe?.takeIf { it.item != null }
        val arg = if (rowRecipe != null) JSONObject.quote(rowRecipe.toJson()) else "null"
        val script = asset("list-extract.js") ?: return finish(fail("Reader script missing"))
        w.evaluateJavascript("($script)($arg, null)") { raw ->
            if (done) return@evaluateJavascript
            val ex = try {
                ListParse.extraction(MiniJson.parse(raw ?: "null") as? String ?: "", page, rowRecipe?.host, zone = recipe?.zone ?: ZoneId.systemDefault())
            } catch (_: Exception) { null }
            handle(ex)
        }
    }

    private fun handle(ex: ListParse.Extraction?) {
        if (ex == null) return finish(fail("The page could not be read"))
        val r = ex.result
        if (r.items.isEmpty()) {
            val pick = if (followed == null) FramePick.pick(ex.frames, page) else null
            if (pick != null && (pick.strong || scrolled)) return follow(pick.url)
            if (!scrolled) {
                scrolled = true
                extracting = false
                Graph.log(Area.LIST, "Nothing found; scrolling once and reading again")
                web?.evaluateJavascript("window.scrollTo(0, document.body ? document.body.scrollHeight : 0)", null)
                main.postDelayed({ extract() }, SCROLL_WAIT_MS)
                return
            }
        }
        val now = System.currentTimeMillis()
        Graph.log(Area.LIST, "Read ${r.items.size} events (${if (r.method.startsWith("recipe")) "recipe" else "automatic"}) in ${secs()}")
        if (ex.debug.isNotEmpty()) Graph.log(Area.LIST, ex.debug.take(300))
        if (r.items.isNotEmpty()) {
            val counts = r.items.groupingBy { ListStatus.byTime(it, now) }.eachCount()
            Graph.log(Area.LIST, "By status: " + counts.entries.joinToString(", ") { "${it.key} ${it.value}" })
        }
        val shown = r.copy(pageUrl = url)
        finish(if (shown.items.isEmpty()) shown.copy(error = ListResult.NO_EVENTS, noEvents = true) else shown)
    }

    private fun follow(frame: String) {
        Graph.log(Area.LIST, "The events seem to be inside an embedded frame; reading ${UrlText.host(frame)} directly")
        followed = frame
        page = frame
        loaded = false
        extracting = false
        expanded = false
        lastSig = null
        same = 0
        web?.loadUrl(frame)
    }

    private fun timeUp() {
        if (done) return
        if (loaded && !extracting) {
            Graph.log(Area.LIST, "Page still changing after ${secs()}; reading what is there")
            extract()
            main.postDelayed({ if (!done) finish(fail("Reading the page took too long")) }, 5_000)
        } else if (!extracting) finish(fail("The page did not load in time"))
    }

    private fun fail(msg: String): ListResult {
        Graph.log(Area.LIST, "Read failed: $msg")
        return ListResult(url, "", emptyList(), "automatic", msg)
    }

    private fun finish(r: ListResult) {
        if (done) return
        done = true
        cleanup()
        onDone(r)
    }

    private fun cleanup() {
        main.removeCallbacksAndMessages(null)
        web?.let { w -> try { w.stopLoading(); holder.removeView(w); w.destroy() } catch (_: Throwable) {} }
        web = null
    }

    private fun asset(name: String): String? = try { holder.context.assets.open(name).bufferedReader().use { it.readText() } } catch (_: Exception) { null }

    companion object {
        const val TIMEOUT_MS = 25_000L
        const val POLL_MS = 700L
        const val EXPAND_SETTLE_MS = 2_500L
        const val SCROLL_WAIT_MS = 2_500L
        private val MEDIA_ENDINGS = listOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".woff", ".woff2", ".ttf", ".mp4", ".m3u8", ".ts")
        private const val SIGNATURE_JS =
            "(function(){var r=document.readyState;var b=document.body;if(!b)return r+'|0:0';return r+'|'+b.innerText.length+':'+b.getElementsByTagName('*').length;})()"
        private fun EMPTY() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }
}

package com.streamlink.next

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.streamlink.core.ClickRef
import com.streamlink.core.MiniJson
import com.streamlink.core.PageRules
import com.streamlink.core.PageSources
import com.streamlink.core.Source
import com.streamlink.core.StreamCandidate
import com.streamlink.core.StreamCheck.Answer
import com.streamlink.core.StreamSet
import com.streamlink.core.StreamUrls
import com.streamlink.core.Timing
import com.streamlink.core.UrlText
import com.streamlink.core.log.Area
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Finds a page's stream (StreamLink Next, Phase 1): loads the page in a hidden, muted browser inside [holder], lets
 * the shared start helper press the player's start button, taps the player, blocks popups and off-site redirects,
 * and watches the page's requests for playlists. Each playlist found is checked ([Checker]); a checked adaptive
 * playlist ends the search at once, a single-quality one after a short wait for its siblings.
 *
 * One search per Finder. [onDone] runs once, on the main thread, with the verified streams (best first) or an empty
 * set and the reason. Ported in spirit from Sports' StreamSniffer; its later tricks (source-button presses, repeating
 * requests, learned taps, prewarm) come back one at a time in Phase 2/3, each when a TV report shows the need.
 */
class Finder(
    private val holder: ViewGroup,
    /** Extra pages of the same site the page offers (its own numbered sources), read just after [onDone]: label to address. */
    private val onPageSources: ((List<Pair<String, String>>) -> Unit)? = null,
    /** The page has loaded (for the loading screen's steps). */
    private val onLoaded: (() -> Unit)? = null,
    private val onDone: (StreamSet) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var pageUrl = ""
    private var t0 = 0L
    private var done = false
    private var loaded = false
    private var taps = 0
    private val seen = ArrayList<String>()
    private val passed = ArrayList<Source>()
    private val answers = ArrayList<Answer>()
    private var checking = 0
    private var siblingWait: Runnable? = null
    private val late = Handler(Looper.getMainLooper())
    private var lateWeb: WebView? = null

    private fun secs() = String.format(Locale.US, "%.1f s", (SystemClock.elapsedRealtime() - t0) / 1000.0)

    /** True for the foreground search of a play: its marks go to the "Timing:" line and its page to the sample. Quiet searches (head start, renew) leave it off. */
    var timed = false

    private fun mark(name: String) { if (timed) Timing.mark(name) }

    @SuppressLint("SetJavaScriptEnabled")
    fun find(url: String) {
        // A list row with no link of its own: load the list page, then click the row (assets/click-row.js).
        clickRef = ClickRef.parse(url)
        if (clickRef == null && ClickRef.isClickUrl(url)) Graph.log(Area.FIND, "The event's click mark is damaged; opening the list page")
        pageUrl = clickRef?.pageUrl ?: ClickRef.pagePart(url)
        t0 = SystemClock.elapsedRealtime()
        Graph.mode = Mode.Finding
        Graph.log(Area.FIND, "Opening ${UrlText.host(url)} in the hidden browser")
        tryRemembered(url)
        val tb = SystemClock.elapsedRealtime()
        val w = WebView(holder.context)
        web = w
        holder.addView(w, FrameLayout.LayoutParams(1280, 720))
        Timing.browserCreated(SystemClock.elapsedRealtime() - tb, timed)
        w.alpha = 0.01f
        with(w.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            userAgentString = userAgentString.replace("; wv", "")
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try { WebViewCompat.addDocumentStartJavaScript(w, asset("player-start.js"), setOf("*")) } catch (_: Exception) {}
        }
        w.webViewClient = Client()
        w.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                Graph.log(Area.FIND, "Blocked a popup window")
                return false
            }
        }
        w.loadUrl(pageUrl)
        main.postDelayed({ finish("no stream found in ${TIMEOUT_MS / 1000} s") }, TIMEOUT_MS + (if (clickRef != null) CLICK_EXTRA_MS else 0L))
    }

    /** Stops the search without an answer (the screen went away). */
    fun cancel() {
        done = true
        cleanup()
        dropLate()
    }

    private fun asset(name: String) = holder.context.assets.open(name).bufferedReader().use { it.readText() }

    /** The page's HTML as last read for the sample (capped at 2 MB). */
    @Volatile private var pageHtml = ""

    private fun snapHtml() {
        val w = web ?: return
        if (done) return
        try {
            w.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                try {
                    val text = org.json.JSONArray("[" + (raw ?: "null") + "]").optString(0, "")
                    if (text.isNotEmpty()) pageHtml = text.take(2_000_000)
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    private inner class Client : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {}

        override fun onPageFinished(view: WebView, url: String?) {
            if (loaded || done) return
            loaded = true
            Graph.log(Area.FIND, "Page loaded after ${secs()}")
            mark(Timing.LOADED)
            try { onLoaded?.invoke() } catch (_: Exception) {}
            // For Save sample: the page as it stands a few seconds in (after its player set up), read without waiting on it.
            if (timed) for (d in longArrayOf(4_000L, 12_000L)) main.postDelayed({ snapHtml() }, d)
            if (clickRef != null) return run { main.postDelayed({ clickRow() }, CLICK_SETTLE_MS) }
            for (d in TAP_AT_MS) main.postDelayed({ tap() }, d)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val to = request.url.toString()
            if (!request.isForMainFrame) return false
            if (PageRules.sameSite(pageUrl, to)) return false
            Graph.log(Area.FIND, "Blocked a redirect to ${UrlText.host(to)}")
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            val host = request.url.host
            if (PageRules.isBlockedHost(host) || PageRules.isLocalHost(host, Net.localIp())) return EMPTY()
            if (request.method.equals("GET", true) && !request.isForMainFrame) {
                val (stream, embedded) = StreamUrls.classify(url)
                val headers = request.requestHeaders ?: emptyMap()
                val carrier = headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                val referers = listOfNotNull(carrier, pageUrl).distinct()
                if (stream) found(StreamCandidate(url, headers, referers, rememberable = listOf(pageUrl)))
                for (e in embedded) found(StreamCandidate(e, emptyMap(), referers, embedded = true, rememberable = listOf(pageUrl)))
                if (!stream && StreamUrls.isPossiblePlaylist(url)) found(StreamCandidate(url, headers, referers, possible = true, rememberable = listOf(pageUrl)))
            }
            return null
        }
    }

    private var clickRef: ClickRef? = null
    private var clickTries = 0

    /** Finds the event's row on the (settled) list page and clicks it; a few tries while the list fills in. Then the usual taps. */
    private fun clickRow() {
        val w = web ?: return
        val ref = clickRef ?: return
        if (done) return
        val script = try { asset("click-row.js") } catch (_: Exception) { return finish("click script missing") }
        clickTries++
        w.evaluateJavascript("($script)(${JSONObject.quote(ClickRef.specJson(ref))})") { raw ->
            if (done || web !== w) return@evaluateJavascript
            val o = try { MiniJson.parse(MiniJson.parse(raw ?: "null") as? String ?: "") as? Map<*, *> } catch (_: Exception) { null }
            if (o == null || o["ok"] != true) {
                val why = (o?.get("why") as? String) ?: "no answer from the page"
                if (clickTries < CLICK_TRIES) return@evaluateJavascript run { main.postDelayed({ clickRow() }, 2_000) }
                Graph.log(Area.FIND, "Could not find the event's row on the list page ($why)")
                return@evaluateJavascript finish("the event's row was not found on the list page ($why)")
            }
            Graph.log(Area.FIND, "Opened the event by clicking its row on the list page (matched by ${o["how"]})")
            val iw = (o["iw"] as? Double) ?: 0.0
            val scale = if (iw > 0 && w.width > 0) w.width / iw.toFloat() else w.resources.displayMetrics.density
            val x = ((o["x"] as? Double) ?: 0.0).toFloat() * scale
            val y = ((o["y"] as? Double) ?: 0.0).toFloat() * scale
            // Nothing opened after 3 s (still on the list page, nothing seen): tap the row itself.
            main.postDelayed({
                if (!done && seen.isEmpty() && ClickRef.pagePart(w.url ?: "").trimEnd('/') == pageUrl.trimEnd('/')) {
                    Graph.log(Area.FIND, "The click did not open anything; tapping the row")
                    tapAt(x, y)
                }
            }, 3_000)
            for (d in TAP_AT_MS) main.postDelayed({ tap() }, d + 4_000)
        }
    }

    private fun tapAt(x: Float, y: Float) {
        val w = web ?: return
        mark(Timing.TAPPED)
        val t = SystemClock.uptimeMillis()
        w.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        w.dispatchTouchEvent(MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0))
    }

    /** Taps the middle of the page: most players start on a tap there. */
    private fun tap() {
        val w = web ?: return
        if (done || taps >= MAX_TAPS) return
        taps++
        mark(Timing.TAPPED)
        val x = w.width / 2f
        val y = w.height / 2f
        val t = SystemClock.uptimeMillis()
        w.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        w.dispatchTouchEvent(MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0))
    }

    /** Called on the browser's network thread. */
    private fun found(c: StreamCandidate) {
        synchronized(seen) {
            if (seen.size >= MAX_CANDIDATES || seen.any { StreamUrls.sameStream(it, c.url) }) return
            seen += c.url
        }
        main.post {
            if (done) return@post
            Graph.log(Area.FIND, (if (c.possible) "A possible playlist" else "Stream seen") + " after ${secs()}: ${UrlText.short(c.url)}")
            mark(Timing.SEEN)
            mark(Timing.CHECKING)
            checking++
            Net.executor.execute {
                val r = Checker.check(c)
                main.post { checked(r) }
            }
        }
    }

    private fun checked(r: Checker.Result) {
        checking--
        if (done) return
        answers += r.answer
        if (r.secureBroken) secureBroken++
        val src = r.source ?: return maybeFinishEmpty()
        passed += src
        mark(Timing.CHECKED)
        if (r.master) return finish("a checked adaptive stream; not waiting for more")
        if (siblingWait == null) {
            siblingWait = Runnable { finish("checked") }.also { main.postDelayed(it, SIBLING_WAIT_MS) }
        }
    }

    private var secureBroken = 0

    private fun maybeFinishEmpty() {
        // Nothing passed and nothing is being checked. Two streams whose servers' secure connections broke: the network
        // blocks them (VPN off), and waiting out the timeout would only delay the message. Otherwise keep looking.
        if (checking == 0 && passed.isEmpty() && secureBroken >= 2) finish(BLOCKED)
    }

    private fun tryRemembered(url: String) {
        val text = Graph.facts.get(Facts.LAST_ADDRESS, url) ?: return
        val src = try { sourceFrom(JSONObject(text)) } catch (_: Exception) { null } ?: return
        Graph.log(Area.FIND, "Trying the last address that worked on this page…")
        Net.executor.execute {
            val r = Checker.check(StreamCandidate(src.url, src.headers, src.referers, linkLabel = src.label))
            main.post {
                if (done) return@post
                if (r.source != null) {
                    Graph.log(Area.FIND, "The last address still works; playing it")
                    passed.add(0, r.source)
                    finish("remembered address")
                } else {
                    Graph.facts.forget(Facts.LAST_ADDRESS, url)
                    Graph.log(Area.FIND, "The last address no longer works; searching the page")
                }
            }
        }
    }

    private fun finish(why: String) {
        if (done) return
        done = true
        val set = StreamSet(
            pageUrl, passed.toList(),
            reason = if (passed.isEmpty()) why else "",
            requestedUrl = pageUrl,
            offline = passed.isEmpty() && answers.isNotEmpty() && answers.all { it == Answer.GONE || it == Answer.REFUSED },
        )
        Graph.log(Area.FIND, if (passed.isEmpty()) "No stream: $why" else "Found ${passed.size} stream(s) after ${secs()} ($why)")
        // The page's picture and HTML are not kept (they need the browser alive a moment longer); its address and result are.
        if (timed) try {
            SampleRecorder.streamPage(pageUrl, pageHtml, null, if (passed.isEmpty()) "no stream: $why" else "found ${passed.size} stream(s) ($why)")
        } catch (_: Throwable) {}
        val keep = if (onPageSources != null && loaded) web else null
        if (keep != null) web = null // the late read below owns it now
        cleanup()
        // Started first, so a cancel() from inside onDone (a switch to another page) also ends it.
        if (keep != null) readPageSources(keep, set)
        onDone(set)
    }

    /**
     * After the hand-over: runs page-sources.js on the still-loaded page (at most [PAGE_SOURCES_MAX_MS]), then destroys it.
     * The page's own sound is muted first so it never plays over the player. Any failure just means none.
     */
    private fun readPageSources(w: WebView, set: StreamSet) {
        lateWeb = w
        val script = try { asset("page-sources.js") } catch (_: Exception) { null }
        var ended = false
        fun end(found: List<PageSources.Found>) {
            if (ended || lateWeb !== w) return
            ended = true
            val extra = PageSources.pick(pageUrl, found, set.sources.map { it.url })
            Graph.log(Area.FIND, "Page sources: ${extra.size} numbered address(es) on this page")
            dropLate()
            if (extra.isNotEmpty()) onPageSources?.invoke(extra)
        }
        if (script == null) return end(emptyList())
        late.postDelayed({ end(emptyList()) }, PAGE_SOURCES_MAX_MS)
        fun read(left: Int) {
            if (ended || lateWeb !== w) return
            try {
                w.evaluateJavascript("($script)('read')") { raw ->
                    val f = PageSources.parse(raw)
                    if (f != null) end(f) else if (left > 0) late.postDelayed({ read(left - 1) }, PAGE_SOURCES_READ_MS)
                }
            } catch (_: Exception) { end(emptyList()) }
        }
        try {
            w.evaluateJavascript(MUTE, null)
            w.evaluateJavascript("($script)('start')") { raw ->
                val now = PageSources.parse(raw)
                if (now != null) end(now) else late.postDelayed({ read(PAGE_SOURCES_MAX_MS.toInt() / PAGE_SOURCES_READ_MS.toInt()) }, PAGE_SOURCES_READ_MS)
            }
        } catch (_: Exception) { end(emptyList()) }
    }

    private fun dropLate() {
        late.removeCallbacksAndMessages(null)
        lateWeb?.let { w -> try { w.stopLoading(); holder.removeView(w); w.destroy() } catch (_: Exception) {} }
        lateWeb = null
    }

    private fun cleanup() {
        main.removeCallbacksAndMessages(null)
        web?.let { w ->
            try { w.stopLoading(); holder.removeView(w); w.destroy() } catch (_: Exception) {}
        }
        web = null
    }

    companion object {
        const val TIMEOUT_MS = 25_000L
        const val SIBLING_WAIT_MS = 1_200L
        const val PAGE_SOURCES_MAX_MS = 3_000L
        /** The no-stream reason when the network blocks the stream servers (the player shows the VPN message). */
        const val BLOCKED = "the network is blocking the stream servers"
        const val CLICK_SETTLE_MS = 2_500L
        const val CLICK_TRIES = 5
        const val CLICK_EXTRA_MS = 15_000L
        const val PAGE_SOURCES_READ_MS = 250L
        private const val MUTE = "(function(){try{document.querySelectorAll('video,audio').forEach(function(m){m.muted=true;});}catch(e){}})()"
        const val MAX_CANDIDATES = 12
        const val MAX_TAPS = 4
        val TAP_AT_MS = listOf(2_500L, 6_000L, 10_000L, 15_000L)
        private fun EMPTY() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

        /** The remembered address, as saved by the player at the first picture. */
        fun sourceJson(s: Source): String = JSONObject()
            .put("url", s.url).put("label", s.label)
            .put("referers", JSONArray(s.referers))
            .put("headers", JSONObject(s.headers as Map<*, *>)).toString()

        fun sourceFrom(o: JSONObject): Source? {
            val url = o.optString("url").ifEmpty { return null }
            val refs = o.optJSONArray("referers")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            val h = o.optJSONObject("headers")
            val headers = h?.keys()?.asSequence()?.associateWith { h.optString(it) } ?: emptyMap()
            return Source(url, headers, refs, o.optString("label"))
        }
    }
}

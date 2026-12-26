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
import com.streamlink.core.LearnedShapes
import com.streamlink.core.ListParse
import com.streamlink.core.ListReadLogic
import com.streamlink.core.ListRecipe
import com.streamlink.core.ListResult
import com.streamlink.core.ListStatus
import com.streamlink.core.MiniJson
import com.streamlink.core.PageRules
import com.streamlink.core.QuickLogic
import com.streamlink.core.UrlText
import com.streamlink.core.log.Area
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.time.ZoneId
import java.util.Locale

/**
 * Reads one list page (StreamLink Next). A site with a data-file recipe is downloaded with no browser; otherwise the
 * page is drawn in a hidden browser and list-extract.js reads its rows (structure only, never site words). Steps:
 * load -> from the first paint on, look at the events until two looks agree, or the loaded page stops changing
 * ([ListReadLogic.step]) -> press "show more" once -> read; nothing found -> follow a big embedded frame, or scroll
 * once and read again. One read per reader; [Lists] runs them one at a time.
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
    /** A page of this read is on the screen (so there is something to read), and when its polling started. */
    private var painted = false
    private var pollFrom = 0L
    /** The last read of this page has begun: no more polls. */
    private var closing = false
    private var looks = 0
    private var lookKey: String? = null
    /** The page left for an embedded frame: its own late "finished" is not the frame's. */
    private var leftUrl: String? = null
    private val pollRun = Runnable { poll() }
    /** Where the list page itself ended up after its own redirects (never an embedded frame we followed). */
    var landed = ""
        private set
    /** Quick read (download only, scripts stripped): its mode for this read, and in TEST mode what it found. */
    private var quickMode = QuickLogic.Mode.FULL
    private var quickTried = false
    /** The site's saved verdict before this read, and how the quick half ended (null: still running, or none). */
    private var verdictBefore: QuickLogic.Verdict? = null
    private var quickEnd: QuickLogic.End? = null
    private var quickItems: List<com.streamlink.core.ListItem>? = null
    private var quickWeb: WebView? = null
    private var how = "automatic"
    private val quickTimeout = Runnable { quickOver(null, "no answer in ${QUICK_MS / 1000} s", QuickLogic.End.NO_ANSWER) }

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
        Net.lists.execute {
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

    private fun readPage() {
        verdictBefore = verdict(url)
        val mode = if (quickTried) QuickLogic.Mode.FULL else QuickLogic.mode(verdictBefore, System.currentTimeMillis())
        if (mode == QuickLogic.Mode.FULL) return readFull()
        quickTried = true
        quickMode = mode
        readQuick()
    }

    /** Downloads the page's HTML (the browser's name and cookies), strips its scripts and reads it in a page that loads nothing but style sheets. */
    private fun readQuick() {
        Graph.log(Area.LIST, if (quickMode == QuickLogic.Mode.QUICK) "Loading ${UrlText.host(url)} the quick way" else "Trying the quick way on ${UrlText.host(url)} (then the browser, to compare)")
        val agent = try { android.webkit.WebSettings.getDefaultUserAgent(holder.context).replace("; wv", "") } catch (_: Exception) { "Mozilla/5.0" }
        main.postDelayed(quickTimeout, QUICK_MS)
        val address = url
        Net.lists.execute {
            var why = ""
            var end = QuickLogic.End.NO_ANSWER
            val pg = try { download(address, agent) } catch (e: Exception) {
                why = e.message ?: e.javaClass.simpleName
                if (e is Refused) end = QuickLogic.End.NOTHING
                null
            }
            // An answer after the time ran out is too late: the browser is reading already.
            main.post { if (!done && quickEnd == null) { if (pg == null) quickOver(null, why, end) else loadQuick(pg.first, pg.second) } }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun loadQuick(base: String, html: String) {
        val w = try { WebView(holder.context) } catch (_: Throwable) { return quickOver(null, "no browser engine", QuickLogic.End.CLOSED) }
        w.alpha = 0.01f
        w.settings.javaScriptEnabled = true // for the reader script only; the page's own scripts are gone
        w.settings.blockNetworkImage = true
        var finished = false
        w.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                val current = view === quickWeb
                if (current) quickWeb = null
                Browser.dispose(view, detail, Area.LIST)
                finished = true
                if (!done && current) quickOver(null, "the browser closed", QuickLogic.End.CLOSED)
                return true
            }
            override fun onPageFinished(view: WebView, u: String?) {
                if (finished || done) return
                finished = true
                val script = asset("list-extract.js") ?: return quickOver(null, "reader script missing", QuickLogic.End.CLOSED)
                view.evaluateJavascript("($script)(${recipeArg(base).first}, ${shapesArg()})") { raw ->
                    if (done || quickWeb !== view) return@evaluateJavascript
                    val (_, recipe) = recipeArg(base)
                    val ex = try {
                        ListParse.extraction(MiniJson.parse(raw ?: "null") as? String ?: "", base, recipe?.takeIf { it.item != null }?.host, zone = recipe?.zone ?: ZoneId.systemDefault())
                    } catch (_: Exception) { null }
                    quickOver(ex, "nothing found", QuickLogic.End.NOTHING)
                }
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if ((request.url.path ?: "").lowercase().endsWith(".css")) null else EMPTY()
        }
        holder.addView(w, ViewGroup.LayoutParams(1280, 720))
        quickWeb = w
        landed = base
        w.loadDataWithBaseURL(base, QuickLogic.stripScripts(html), "text/html", "utf-8", null)
    }

    /**
     * The quick half ended ([ex] null: it failed for [why]). QUICK: use it, or fall back to the browser. TEST: keep it
     * aside for the comparison. [end]: how it ended when it found nothing usable.
     */
    private fun quickOver(ex: ListParse.Extraction?, why: String, end: QuickLogic.End) {
        if (done || quickEnd != null) return
        main.removeCallbacks(quickTimeout)
        quickWeb?.let { w -> try { holder.removeView(w); w.destroy() } catch (_: Throwable) {} }
        quickWeb = null
        val items = ex?.result?.items.orEmpty()
        val usable = items.isNotEmpty() && ex!!.clickRows < items.size
        quickEnd = if (usable) QuickLogic.End.FOUND else end
        if (quickMode == QuickLogic.Mode.QUICK) {
            if (usable) { how = "automatic, quick way"; return handle(ex) }
            Graph.log(Area.LIST, "The quick way didn't work on ${UrlText.host(url)} ($why); reading with the browser")
        } else {
            quickItems = if (usable) items else emptyList()
        }
        readFull()
    }

    /** The read is over: what it says about the quick way on this site ([QuickLogic.learn]). [full]: the events it ended with. */
    private fun learnQuick(full: List<com.streamlink.core.ListItem>) {
        val end = quickEnd ?: return
        val key = siteKey(url)
        val host = UrlText.host(url)
        val found = full.isNotEmpty()
        // Failed in a row while the browser found events; a page with nothing on it doesn't count either way.
        val missed = when {
            end == QuickLogic.End.FOUND -> { misses.remove(key); 0 }
            found && end != QuickLogic.End.CLOSED -> ((misses[key] ?: 0) + 1).also { misses[key] = it }
            else -> misses[key] ?: 0
        }
        val games = Scores.games()
        val q = quickItems.orEmpty()
        // A game ESPN knows only needs its link: its time and Live mark come from ESPN, not the site.
        val same = quickMode == QuickLogic.Mode.TEST && QuickLogic.matches(full, q) { com.streamlink.core.ScoreMatch.find(it.title, it.startMillis, games) != null }
        val v = QuickLogic.learn(quickMode, verdictBefore, end, found, same, missed, games.isNotEmpty(), System.currentTimeMillis()) ?: return
        Graph.facts.put(Facts.QUICK_READ, key, QuickLogic.encode(v))
        misses.remove(key)
        Graph.log(Area.LIST, when {
            same -> "The quick way finds the same events on $host; next reads use it"
            v.quick -> "The quick way couldn't be checked on $host this time; still using it"
            quickMode == QuickLogic.Mode.QUICK -> "The quick way failed $missed times in a row on $host; the browser reads it for now"
            end == QuickLogic.End.NO_ANSWER || end == QuickLogic.End.CLOSED -> "The quick way got no answer on $host; the browser for now, tested again in 2 h"
            else -> "The quick way misses events on $host (${q.size} vs ${full.size}); the browser stays"
        })
    }

    /** The shapes learned on this site (the list page's and the frame's host), as list-extract.js's second argument. */
    private fun shapesArg(): String {
        val shapes = listOf(Uri.parse(page).host, Uri.parse(url).host).mapNotNull { LearnedShapes.key(it) }.distinct()
            .flatMap { LearnedShapes.decode(Graph.facts.get(Facts.LIST_SHAPE, it)) }.distinct()
        return if (shapes.isEmpty()) "null" else JSONObject.quote(LearnedShapes.encode(shapes))
    }

    /** The row recipe argument for list-extract.js on [pageUrl], and the recipe it came from. */
    private fun recipeArg(pageUrl: String): Pair<String, ListRecipe?> {
        val recipe = ListRecipe.match(recipes, Uri.parse(pageUrl).host) ?: ListRecipe.match(recipes, Uri.parse(url).host)
        val rowRecipe = recipe?.takeIf { it.item != null }
        return (if (rowRecipe != null) JSONObject.quote(rowRecipe.toJson()) else "null") to recipe
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun readFull() {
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
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                if (view === web) web = null
                Browser.dispose(view, detail, Area.LIST)
                if (!done) finish(fail("The TV closed the browser while reading"))
                return true
            }
            /** The page itself can't be opened: end here (the browser's own error page would read as "no events" and empty the saved list). */
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (!request.isForMainFrame || done || painted || view !== web) return
                if (followed != null) return finish(ListResult(url, "", emptyList(), "automatic", ListResult.NO_EVENTS, true))
                finish(fail("Could not open the page (${error.description ?: "network error"})"))
            }
            /** First paint: start looking without waiting for slow ads and trackers. */
            override fun onPageCommitVisible(view: WebView, u: String?) {
                if (view === web && (u == null || u != leftUrl)) startPolling()
            }
            override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) {
                if (u != null && u.startsWith("http")) { page = u; if (followed == null) landed = u }
            }
            override fun onPageFinished(view: WebView, u: String?) {
                if (!loaded && !done && view === web && (u == null || u != leftUrl)) {
                    loaded = true
                    Graph.log(Area.LIST, "Page loaded after ${secs()}")
                    // The count of quiet polls starts again from the full load.
                    lastSig = null
                    same = 0
                    startPolling()
                }
            }
            // Another site is blocked (popups, ad redirects), except the list page's own server redirect before it
            // loads: a site that moved its address (suggested on the phone, never moved by itself).
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && !PageRules.sameSite(page, request.url.toString()) && !(request.isRedirect && !loaded && followed == null)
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
        main.postDelayed({ if (followed == null) startPolling() }, EARLY_POLL_MS)
        w.loadUrl(url)
    }

    private fun startPolling() {
        if (done || closing || pollFrom != 0L) return
        pollFrom = SystemClock.elapsedRealtime()
        main.postDelayed(pollRun, POLL_MS)
    }

    /** One poll: is the page still changing, and is it time to look at its events or to read it ([ListReadLogic.step])? */
    private fun poll() {
        val w = web ?: return
        if (done || extracting || closing) return
        w.evaluateJavascript(SIGNATURE_JS) { raw ->
            if (done || extracting || closing) return@evaluateJavascript
            val sig = (raw ?: "").trim('"')
            val state = sig.substringBefore('|')
            // No page yet, or its HTML is still coming in: nothing to go by.
            if (state != "interactive" && state != "complete") {
                lastSig = null
                same = 0
                main.postDelayed(pollRun, POLL_MS)
                return@evaluateJavascript
            }
            if (!painted) { painted = true; pollFrom = SystemClock.elapsedRealtime() }
            if (sig == lastSig) same++ else { same = 0; lastSig = sig }
            when (ListReadLogic.step(same, loaded || state == "complete", SystemClock.elapsedRealtime() - pollFrom, looks)) {
                ListReadLogic.Step.WAIT -> main.postDelayed(pollRun, POLL_MS)
                ListReadLogic.Step.LOOK -> look()
                ListReadLogic.Step.READ -> { closing = true; expandThenExtract() }
            }
        }
    }

    /** Looks at the events while the page may still be changing; two looks in a row with the same ones finish the read. */
    private fun look() = runExtractor { ex ->
        val key = ex?.result?.items?.let { ListReadLogic.eventsKey(it) } ?: ""
        if (key.isNotEmpty()) looks++
        if (ex != null && ListReadLogic.stable(lookKey, key)) {
            closing = true
            Graph.log(Area.LIST, "Events stopped changing after ${secs()}" + if (loaded) "" else " (page still loading)")
            extracting = false
            return@runExtractor press { handle(ex) }
        }
        lookKey = key.ifEmpty { null }
        extracting = false
        main.postDelayed(pollRun, LOOK_POLL_MS)
    }

    private fun expandThenExtract() = press { extract() }

    /** Presses the page's "show more" buttons (once per page), waits and reads; [otherwise]: there were none to press. */
    private fun press(otherwise: () -> Unit) {
        val w = web ?: return
        if (expanded) return otherwise()
        expanded = true
        val script = asset("list-expand.js") ?: return otherwise()
        w.evaluateJavascript("($script)()") { raw ->
            if (done) return@evaluateJavascript
            val pressed = try {
                val inner = MiniJson.parse(raw ?: "null") as? String
                ((MiniJson.parse(inner ?: "") as? Map<*, *>)?.get("pressed") as? Double)?.toInt() ?: 0
            } catch (_: Exception) { 0 }
            if (pressed <= 0) return@evaluateJavascript otherwise()
            Graph.log(Area.LIST, "Pressed $pressed 'show more' button(s)")
            main.postDelayed({ extract() }, EXPAND_SETTLE_MS)
        }
    }

    private fun extract() = runExtractor { handle(it) }

    /** Runs list-extract.js once and hands over what it found (null = unreadable). [extracting] stays set; [then] clears it to go on. */
    private fun runExtractor(then: (ListParse.Extraction?) -> Unit) {
        val w = web ?: return
        if (done || extracting) return
        extracting = true
        val recipe = ListRecipe.match(recipes, Uri.parse(page).host) ?: ListRecipe.match(recipes, Uri.parse(url).host)
        val rowRecipe = recipe?.takeIf { it.item != null }
        val arg = if (rowRecipe != null) JSONObject.quote(rowRecipe.toJson()) else "null"
        val script = asset("list-extract.js") ?: return finish(fail("Reader script missing"))
        w.evaluateJavascript("($script)($arg, ${shapesArg()})") { raw ->
            if (done) return@evaluateJavascript
            then(try {
                ListParse.extraction(MiniJson.parse(raw ?: "null") as? String ?: "", page, rowRecipe?.host, zone = recipe?.zone ?: ZoneId.systemDefault())
            } catch (_: Exception) { null })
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
        Graph.log(Area.LIST, "Read ${r.items.size} events (${if (r.method.startsWith("recipe")) "recipe" else how}) in ${secs()}")
        // A real list on this site: remember its row shape, so a sibling page with a single event can be read.
        if (LearnedShapes.worthKeeping(ex.shape, ex.shapeTimed, r.items.size, r.method.startsWith("recipe"))) {
            listOf(Uri.parse(page).host, Uri.parse(url).host).mapNotNull { LearnedShapes.key(it) }.distinct().forEach { h ->
                val now = LearnedShapes.decode(Graph.facts.get(Facts.LIST_SHAPE, h))
                val merged = LearnedShapes.merge(now, ex.shape)
                if (merged != now) Graph.facts.put(Facts.LIST_SHAPE, h, LearnedShapes.encode(merged))
            }
        }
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
        leftUrl = try { web?.url } catch (_: Throwable) { null }
        page = frame
        loaded = false
        extracting = false
        painted = false
        closing = false
        pollFrom = 0L
        looks = 0
        lookKey = null
        main.removeCallbacks(pollRun)
        expanded = false
        lastSig = null
        same = 0
        web?.loadUrl(frame)
    }

    private fun timeUp() {
        if (done) return
        // A page that no longer answers must not hold up the other lists.
        main.postDelayed({ if (!done) finish(fail("Reading the page took too long")) }, 5_000)
        if (extracting) return
        if (!painted) return finish(fail("The page did not load in time"))
        Graph.log(Area.LIST, "Page still changing after ${secs()}; reading what is there")
        closing = true
        extract()
    }

    private fun fail(msg: String): ListResult {
        Graph.log(Area.LIST, "Read failed: $msg")
        return ListResult(url, "", emptyList(), "automatic", msg)
    }

    private fun finish(r: ListResult) {
        if (done) return
        done = true
        cleanup()
        try { learnQuick(r.items) } catch (_: Exception) {} // never lose the read itself
        onDone(r)
    }

    private fun cleanup() {
        main.removeCallbacksAndMessages(null)
        web?.let { w -> try { w.stopLoading(); holder.removeView(w); w.destroy() } catch (_: Throwable) {} }
        web = null
        quickWeb?.let { w -> try { holder.removeView(w); w.destroy() } catch (_: Throwable) {} }
        quickWeb = null
    }

    /** The page's HTML ([final address] to text). Off the main thread. Throws with a short reason on anything but a web page. */
    private fun download(address: String, agent: String): Pair<String, String> {
        var u = address
        repeat(5) {
            val c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 6000
                c.readTimeout = 6000
                c.setRequestProperty("User-Agent", agent)
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                try { android.webkit.CookieManager.getInstance().getCookie(u) } catch (_: Exception) { null }?.let { c.setRequestProperty("Cookie", it) }
                val code = c.responseCode
                if (code in 300..399) {
                    u = java.net.URL(java.net.URL(u), c.getHeaderField("Location") ?: throw java.io.IOException("redirect without an address")).toString()
                    return@repeat
                }
                // A busy or broken server says nothing about the page; any other answer is the site's own "no".
                if (code >= 500 || code == 429 || code == 408) throw java.io.IOException("HTTP $code")
                if (code != 200) throw Refused("HTTP $code")
                val type = (c.contentType ?: "").lowercase()
                if (!type.contains("html")) throw Refused("not a web page")
                val charset = Regex("charset=([\\w-]+)").find(type)?.groupValues?.get(1) ?: "UTF-8"
                val buf = java.io.ByteArrayOutputStream()
                c.inputStream.use { ins ->
                    val tmp = ByteArray(16 * 1024)
                    while (true) {
                        val n = ins.read(tmp); if (n < 0) break
                        buf.write(tmp, 0, n)
                        if (buf.size() > 3 * 1024 * 1024) throw Refused("page too large")
                    }
                }
                return u to (try { buf.toString(charset) } catch (_: Exception) { buf.toString("UTF-8") })
            } finally { c.disconnect() }
        }
        throw Refused("too many redirects")
    }

    private fun asset(name: String): String? = try { holder.context.assets.open(name).bufferedReader().use { it.readText() } } catch (_: Exception) { null }

    /** The site itself won't give this page to a plain download (unlike a lost connection). */
    private class Refused(why: String) : java.io.IOException(why)

    companion object {
        /** Quick reads that failed in a row per site while the browser found events (this run of the app). Main thread. */
        private val misses = HashMap<String, Int>()

        private fun siteKey(listUrl: String) = (Uri.parse(listUrl).host ?: "").lowercase().removePrefix("www.")

        private fun verdict(listUrl: String) = QuickLogic.decode(Graph.facts.get(Facts.QUICK_READ, siteKey(listUrl)))

        /** Can this list be read without the page's own scripts (the site's data file, or the quick way)? Then it needn't wait for a head start. */
        fun light(listUrl: String, recipes: List<ListRecipe>): Boolean {
            val host = Uri.parse(listUrl).host
            val feed = ListRecipe.match(recipes, host)?.feed
            if (feed != null && FeedRecipe.feedUrl(feed, listUrl) != null) return true
            return QuickLogic.mode(verdict(listUrl), System.currentTimeMillis()) == QuickLogic.Mode.QUICK
        }

        const val TIMEOUT_MS = 25_000L
        const val QUICK_MS = 10_000L
        const val POLL_MS = 700L
        /** Polling starts this long after the load began when no first paint was reported by then. */
        const val EARLY_POLL_MS = 2_000L
        const val LOOK_POLL_MS = 1_500L
        const val EXPAND_SETTLE_MS = 2_500L
        const val SCROLL_WAIT_MS = 2_500L
        private val MEDIA_ENDINGS = listOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".woff", ".woff2", ".ttf", ".mp4", ".m3u8", ".ts")
        private const val SIGNATURE_JS =
            "(function(){var r=location.protocol.indexOf('http')===0?document.readyState:'none';var b=document.body;if(!b)return r+'|0:0';return r+'|'+b.innerText.length+':'+b.getElementsByTagName('*').length;})()"
        private fun EMPTY() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }
}

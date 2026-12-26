package com.streamlink.next

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cronet.CronetDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.streamlink.core.Source
import com.streamlink.core.StreamSet
import com.streamlink.core.StreamUrls
import com.streamlink.core.Timing
import com.streamlink.core.log.Area
import com.streamlink.core.rescue.ErrorGroup
import com.streamlink.core.rescue.Facts as RescueFacts
import com.streamlink.core.rescue.Failure
import com.streamlink.core.rescue.PlayerBrain
import com.streamlink.core.rescue.PlayerBrain.Effect
import com.streamlink.core.rescue.PlayerBrain.Event
import com.streamlink.core.rescue.RescueStep
import java.util.Locale
import javax.net.ssl.SSLException

/**
 * The one player (StreamLink Next). Finds the stream for a page ([Finder]), plays it, and hands every problem to
 * [PlayerBrain], which decides the rescue; this class only runs what the brain says. Phase 1 runs: jump to live,
 * next source, reload the page, back to Chrome's engine. Steps not built yet report "found nothing" so the ladder
 * moves on. Ends in "No working stream" with Try again / Pick a source / Use the site's player.
 */
@UnstableApi
class PlayerActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val brain = PlayerBrain()
    private var player: ExoPlayer? = null
    private var finder: Finder? = null
    private lateinit var view: PlayerView
    private lateinit var holder: FrameLayout
    private lateinit var status: TextView
    private lateinit var bar: FrameLayout
    private lateinit var buttons: LinearLayout
    private lateinit var barBadge: TextView
    private lateinit var barSub: TextView
    private lateinit var barTitle: TextView
    private lateinit var netLine: TextView
    private lateinit var barTrack: FrameLayout
    private lateinit var barFill: View
    private lateinit var barStatus: TextView
    private lateinit var btnPause: TextView
    private lateinit var btnLive: TextView
    private lateinit var btnSources: TextView
    private var title = ""
    private lateinit var tilesBox: LinearLayout
    private var tilesAt = 0L
    private var tilesShown: com.streamlink.core.TileSet? = null
    private lateinit var panel: LinearLayout

    private var pageUrl = ""
    private var sources: List<Source> = emptyList()
    private var index = 0
    private var standard = false
    private var t0 = 0L
    private var pictureSeen = false

    // ---- diagnostics for this play (report history, site scorecard, failure sample) ----
    private var playOpen = false
    private var playAt = 0L
    private var playClock = 0L
    private var playScored = false
    private var playOutcome = ""

    /** The play ends (a new one starts, or the screen goes): its report goes into the history. */
    private fun endPlay() {
        if (!playOpen) return
        playOpen = false
        Diagnostics.keepReport(playAt, playTitle(), playOutcome.ifEmpty { "Left before the picture" })
    }

    private fun playTitle() = title.ifBlank { Diagnostics.siteOf(startUrl) ?: "A page" }
    private var offline = false
    /** The address this play was opened with (an event's own page): its offline mark is kept under it. */
    private var startUrl = ""
    /** Phase 3: stalls in the last minute, the last fall behind live, broken secure connections this watch, the stall wait in use. */
    private val storm = com.streamlink.core.StallStorm()
    private var behindAt = 0L
    private var secureFails = 0
    private var stallWait = STALL_MS
    /** When the viewer last pressed Go live or Pause/Play: the loading that follows is no stall. */
    private var askedAt = -10_000L
    private var renewing: Finder? = null
    /** Live delay: the viewer's choice (setting "smooth_live", default smooth), dropped to smooth for this watch when low delay runs dry. */
    private var smoothForced = false
    private var dryStalls = ArrayList<Long>()
    private var windowChecked = false
    /** This play's time-stamp shift. */
    private var stamps = com.streamlink.core.LiveStamps()
    private fun smoothNow() = smoothForced || Graph.settings.bool("smooth_live", true)
    /** The playlist and the video pieces, watched apart (one per play), and which piece problems were already handled. */
    private val loads = com.streamlink.core.rescue.LoadWatch()
    private var loadHandled = HashSet<String>()

    /** Sources that had their fresh start lately (a failing source is started again once before a switch). */
    private val freshStarts = com.streamlink.core.rescue.FreshStarts()
    /** What was playing when the present trouble began: the player returns to it when its replacement shows no picture. */
    private class Home(
        val page: String, val sources: List<Source>, val index: Int, val standard: Boolean,
        val pageSources: List<Alt>, val sitePages: List<Alt>,
    )
    private var home: Home? = null
    /** When this rescue began replacing [home] (0 = it hasn't), and how to hand the replacement in progress back untried. */
    private var switchAt = 0L
    private var undoSwitch: (() -> Unit)? = null
    private val switchSlow: Runnable = Runnable { switchTooSlow() }

    private fun switchTooSlow() {
        if (away || isFinishing || switchAt == 0L) return
        // Its video is already coming in: a little longer, once, rather than leave just before the picture.
        if (now() - switchAt < SWITCH_PICTURE_MS + SWITCH_GRACE_MS && (player?.totalBufferedDuration ?: 0L) > 0L) {
            main.postDelayed(switchSlow, SWITCH_GRACE_MS)
            return
        }
        val list = brain.on(Event.SwitchSlow(now(), now() - switchAt), facts())
        if (list.isEmpty()) return
        undoSwitch?.invoke()
        effects(list)
    }

    /** The source that was playing when the viewer picked another one (until the picked one shows a picture). */
    private var backTo: Int? = null
    /** Other sites' pages for the same game (from your other lists), best first; [altAt] = the next one to try. */
    private var alts: List<Alt> = emptyList()
    private var altAt = 0

    data class Alt(val url: String, val label: String)

    private val stallCheck = Runnable { onStall() }
    /** Ready backups: a few of the page's other sources, re-checked quietly while the picture plays. */
    private val backups = com.streamlink.core.rescue.ReadyBackups()
    private var keepGen = 0
    private val keeper = Runnable { keepBackups() }
    private val hideBar = Runnable { bar.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ctx = this
        val root = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK) }
        holder = FrameLayout(ctx)
        root.addView(holder, FrameLayout.LayoutParams(-1, -1))
        view = PlayerView(ctx).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
        }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        status = Ui.text(ctx, "", Ui.Type.TITLE).apply { gravity = Gravity.CENTER; setShadowLayer(8f, 0f, 0f, Color.BLACK) }
        root.addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        buildCover(root)
        buildBar(root)
        pill = Ui.text(ctx, "", Ui.Type.LABEL).apply {
            visibility = View.GONE
            val p = Ui.dp(ctx, 10)
            setPadding(p * 2, p, p * 2, p)
        }
        root.addView(pill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = Ui.dp(ctx, 24); marginEnd = Ui.dp(ctx, 32) })
        panel = Ui.card(ctx).apply { visibility = View.GONE }
        root.addView(panel, FrameLayout.LayoutParams(Ui.dp(ctx, 560), -2, Gravity.CENTER))
        setContentView(root)
        start(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        start(intent)
    }

    override fun onResume() {
        super.onResume()
        startPinging()
        PhoneServer.remote = { key ->
            when (key) {
                "play_pause" -> playPause()
                "live" -> goLive()
                "sources" -> pickSource()
                "back" -> finish()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        PhoneServer.remote = null
        pinging = false
        pill.visibility = View.GONE
    }

    // ---- connection pill: shown only while the connection is shaky (yellow) or bad (red) ----

    private lateinit var pill: TextView
    private val ping = com.streamlink.core.PingStats()
    @Volatile private var pinging = false
    @Volatile private var pingGen = 0
    private var lastLevel: com.streamlink.core.PlayerStats.Level? = null

    /** A TCP handshake to a fast public server every 3 s while the player is on screen (a ping without root). */
    private fun startPinging() {
        if (pinging) return
        pinging = true
        ping.clear()
        pingCount = 0
        badStreak = 0
        val gen = ++pingGen
        connection.router.clear()
        connectionSaid = false
        val look = NetLook(this)
        Thread({
            while (pinging && gen == pingGen) {
                val ms = listOf("1.1.1.1", "8.8.8.8").firstNotNullOfOrNull { ip ->
                    try { java.net.Socket().use { s -> val t = System.nanoTime(); s.connect(java.net.InetSocketAddress(ip, 443), 2_000); (System.nanoTime() - t) / 1_000_000 } } catch (_: Exception) { null }
                }
                // The router right after it, and how the TV is connected: Wi-Fi trouble or the line behind it?
                val near = if (look.routerAnswers()) look.routerPing() else null
                val counts = near != null || look.routerKnown()
                val link = look.link()
                main.post {
                    if (pinging) {
                        connection.link = link
                        if (counts) connection.router.add(near)
                        showPing(ms)
                    }
                }
                try { Thread.sleep(3_000) } catch (_: InterruptedException) { break }
            }
        }, "ping").apply { isDaemon = true }.start()
    }

    private var pingCount = 0
    private var badStreak = 0
    /** Where stalls come from: how the TV is connected, router and internet pings, and how fast the video pieces arrive. */
    private val connection = com.streamlink.core.ConnectionCheck()
    private var connectionSaid = false

    private fun showPing(ms: Long?) {
        // The first check after opening is often slow (the connection is still waking up): it is not counted.
        if (pingCount++ == 0) return
        ping.add(ms)
        if (bar.visibility == View.VISIBLE) fillNet()
        if (!connectionSaid && ping.enough()) { connectionSaid = true; Graph.log(Area.NET, connection.summary(ping)) }
        val r = ping.reading()
        val poor = r.level == com.streamlink.core.PlayerStats.Level.SLOW || r.level == com.streamlink.core.PlayerStats.Level.TIGHT
        badStreak = if (poor) badStreak + 1 else 0
        // Shown (and logged) only after two poor readings in a row and enough of them to judge by, so one slow answer
        // (or the rush of the first video pieces) never flashes it.
        val bad = badStreak >= 2 && ping.enough()
        if (poor && !bad) return
        if (r.level != lastLevel && r.level != com.streamlink.core.PlayerStats.Level.MEASURING) {
            if (bad || lastLevel != null) Graph.log(Area.NET, "Connection ${r.level.name.lowercase()}: ${ping.summary()}; ${connection.pings(ping)}; ${com.streamlink.core.ConnectionCheck.linkText(connection.link)}")
            lastLevel = r.level
        }
        pill.visibility = if (bad) View.VISIBLE else View.GONE
        if (!bad) return
        pill.text = "Connection " + r.text
        pill.setTextColor(Color.BLACK)
        pill.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = Ui.dp(this@PlayerActivity, 20).toFloat()
            setColor(if (r.level == com.streamlink.core.PlayerStats.Level.SLOW) Ui.LIVE else Ui.WARN)
        }
    }

    override fun onStop() {
        super.onStop()
        // Nothing plays or searches behind another screen (the report, Home). Back on screen, it goes on.
        away = true
        if (isFinishing || panel.visibility == View.VISIBLE) return // "No working stream" stays as it is
        val rescuing = brain.state is PlayerBrain.State.Rescuing || brain.state is PlayerBrain.State.WaitingForNetwork
        if (player == null || !pictureSeen || rescuing) return stopForNow("Left the screen while the stream was being found or fixed; stopped until you come back")
        player?.playWhenReady = false
        for (r in listOf(keeper, stallCheck, pictureTick, firstFrameCheck)) main.removeCallbacks(r)
    }

    /** Off the screen (between onStop and onRestart): [play], [find] and rescues wait. */
    private var away = false
    /** Something was going on when the viewer left: the page is searched again on return. */
    private var searchOnReturn = false

    private fun stopForNow(why: String) {
        if (!searchOnReturn) Graph.log(Area.PLAY, why)
        searchOnReturn = true
        stopAll()
        pictureSeen = false // the loading screen and the other sites count again on return
        bar.visibility = View.GONE
        Graph.mode = Mode.Idle
    }

    override fun onRestart() {
        super.onRestart()
        away = false
        if (searchOnReturn) {
            searchOnReturn = false
            Graph.log(Area.PLAY, "Back on screen; finding the stream again")
            brain.on(Event.Start(now()))
            return find()
        }
        val p = player ?: return
        p.playWhenReady = true
        if (!pictureSeen) return
        startPictureWatch()
        if (p.playbackState == Player.STATE_BUFFERING) main.postDelayed(stallCheck, STALL_MS)
        main.postDelayed(keeper, com.streamlink.core.rescue.ReadyBackups.FIRST_AFTER_MS)
    }

    override fun onDestroy() {
        endPlay()
        brain.on(Event.Leave)
        stopAll()
        if (Graph.mode != Mode.SitePlayer) Graph.mode = Mode.Idle
        super.onDestroy()
    }

    // ---- finding ----

    private fun start(i: Intent) {
        val url = i.getStringExtra(EXTRA_URL) ?: return finish()
        endPlay() // the previous play (its title and address are replaced just below)
        stopAll()
        searchOnReturn = false
        title = i.getStringExtra(EXTRA_TITLE).orEmpty()
        pageUrl = url
        startUrl = url
        secureFails = 0
        behindAt = 0L
        smoothForced = false
        dryStalls.clear()
        freshStarts.clear()
        sources = emptyList()
        index = 0
        offline = false
        alts = altsOf(i)
        altAt = 0
        sitePages.clear()
        triedPages.clear()
        triedPages.add(pageKey(url))
        Graph.log.startPlay()
        playOpen = true
        playAt = System.currentTimeMillis()
        playClock = SystemClock.elapsedRealtime()
        playScored = false
        playOutcome = ""
        SampleRecorder.reset()
        Timing.start()
        Graph.log(Area.PLAY, "Opening ${Uri.parse(url).host ?: "a page"}")
        brain.on(Event.Start(now()))
        if (alts.isNotEmpty()) Graph.log(Area.PLAY, "${alts.size} other site(s) have this game")
        val warm = HeadStart.take(url)
        if (warm != null) {
            Graph.log(Area.FIND, "Head start: ${warm.sources.size} stream(s) already found and checked")
            Timing.path = Timing.PATH_HEAD_START
            found(warm, null)
        } else find()
    }

    private fun altsOf(i: Intent): List<Alt> {
        val urls = i.getStringArrayExtra(EXTRA_ALT_URLS) ?: return emptyList()
        val labels = i.getStringArrayExtra(EXTRA_ALT_LABELS) ?: emptyArray()
        return urls.mapIndexed { k, u -> Alt(u, labels.getOrNull(k) ?: "Other site") }
    }

    /** Moves to another site's page for the same game (the viewer's pick, or the rescue's "another site"). */
    private fun switchTo(alt: Alt, sameSite: Boolean = false, onEmpty: (() -> Unit)? = null) {
        Graph.log(Area.PLAY, (if (sameSite) "Opening another page on this site: " else "Switching to another site: ") + alt.label)
        // Another site's numbered pages are its own; this site's ones no longer apply there.
        if (!sameSite) sitePages.clear()
        triedPages.add(pageKey(alt.url))
        releasePlayer()
        pageUrl = alt.url
        sources = emptyList()
        pageSources = emptyList()
        index = 0
        find(onEmpty = onEmpty)
    }

    /** [fresh]: search the page itself, without the shortcut to the address that played last. */
    private fun find(fresh: Boolean = false, onEmpty: (() -> Unit)? = null) {
        if (away) return stopForNow("Off the screen; the search waits until you come back")
        Graph.mode = Mode.Finding
        panel.visibility = View.GONE
        status.text = "Finding the stream…"
        status.visibility = View.VISIBLE
        finder?.cancel()
        val page = pageUrl
        showCover(0)
        finder = Finder(holder, onPageSources = { extra -> pageSourcesFound(page, extra) }, onLoaded = { showCover(1) }) { set -> found(set, onEmpty) }.also { it.timed = true; it.find(pageUrl, useRemembered = !fresh) }
    }

    private fun found(set: StreamSet, onEmpty: (() -> Unit)?) {
        finder = null
        offline = set.offline
        if (set.reason == Finder.BLOCKED) secureFails = maxOf(secureFails, 2)
        if (set.sources.isEmpty()) {
            if (onEmpty != null) return onEmpty()
            val alt = alts.getOrNull(altAt)
            if (alt != null && !pictureSeen) {
                altAt++
                Graph.log(Area.PLAY, "Nothing playable on this page; trying another site")
                return switchTo(alt)
            }
            status.visibility = View.GONE
            hideCover()
            return showNoStream()
        }
        // Streams that kept stalling in the last 4 h are tried last.
        sources = set.sources.sortedBy { Graph.facts.get(Facts.BAD_SOURCE, badKey(it.url)) != null }
        if (sources.firstOrNull()?.let { Graph.facts.get(Facts.BAD_SOURCE, badKey(it.url)) } != null) Graph.log(Area.PLAY, "Every stream here stalled a lot recently; trying them anyway")
        backups.clear()
        keepGen++
        standard = false // a new page starts on Chrome's engine again
        play(0)
    }

    /** A stream's key for the "kept stalling" mark: its address without the query (signed parts change each time). */
    private fun badKey(url: String) = url.substringBefore('?').substringBefore('#')

    /**
     * A signed address that expired while playing: finds the page's streams again in the hidden browser while the
     * picture stays, then plays the same stream (same address without its query) on its fresh link.
     */
    private fun renewLink() {
        val old = sources.getOrNull(index)
        val page = pageUrl
        Graph.log(Area.PLAY, "Getting a fresh link without leaving the player")
        renewing?.cancel()
        renewing = Finder(holder) { set ->
            renewing = null
            if (page != pageUrl || isFinishing) return@Finder
            if (set.sources.isEmpty()) return@Finder effects(brain.on(Event.StepEmpty(now(), "no fresh link on the page"), facts()))
            val same = set.sources.indexOfFirst { old != null && badKey(it.url) == badKey(old.url) }
            sources = set.sources
            play(if (same >= 0) same else 0)
        }.also { it.find(page, useRemembered = false) }
    }

    /** Re-checks up to three other sources of this page off the main thread; again every 45 s while this page plays. */
    private fun keepBackups() {
        val playing = sources.getOrNull(index)?.url ?: return
        val gen = keepGen
        val todo = backups.toCheck(sources.map { it.url }, playing).mapNotNull { u -> sources.firstOrNull { it.url == u } }
        if (todo.isNotEmpty()) Net.executor.execute {
            val results = todo.map { it.url to Checker.stillPlayable(it) }
            main.post {
                if (gen != keepGen || isFinishing) return@post
                val t = now()
                results.forEach { (u, ok) -> backups.record(u, ok, t) }
                val ready = results.count { it.second }
                if (ready != lastReady) Graph.log(Area.PLAY, "Ready backups: $ready of ${results.size} other source(s) answer")
                lastReady = ready
            }
        }
        main.postDelayed(keeper, com.streamlink.core.rescue.ReadyBackups.EVERY_MS)
    }
    private var lastReady = -1

    private fun readyIndex(): Int? {
        val u = backups.pick(sources.map { it.url }, sources.getOrNull(index)?.url ?: "", now()) ?: return null
        return sources.indexOfFirst { it.url == u }.takeIf { it >= 0 }
    }

    // ---- playing ----

    private fun play(i: Int) {
        val src = sources.getOrNull(i) ?: return
        if (away) return stopForNow("Off the screen; the stream waits until you come back")
        index = i
        stormKept = false
        releasePlayer()
        storm.reset()
        loads.reset()
        connection.newPlay()
        loadHandled.clear()
        pictureSeen = false
        t0 = SystemClock.elapsedRealtime()
        Graph.mode = Mode.Playing
        panel.visibility = View.GONE
        status.text = "Starting…"
        status.visibility = View.VISIBLE
        showCover(2)
        Graph.log(Area.PLAY, "Playing source ${i + 1} of ${sources.size}" + (if (standard) " (standard networking)" else ""))
        // Tunneled playback (as in Sports, on by default): the video chip syncs sound and picture itself. If it
        // misbehaves it is off until the app restarts; it never turns itself off for good (the phone switch does).
        tunneling = Graph.settings.bool("tunneling", true) && !tunnelOffThisRun
        tunnelStalls.clear()
        if (tunneling != tunnelLogged) { tunnelLogged = tunneling; Graph.log(Area.PLAY, "Tunneled playback: " + if (tunneling) "on" else "off") }
        val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this).apply {
            setParameters(buildUponParameters().setTunnelingEnabled(tunneling))
        }
        // Playlist-site requests keep the page's headers; other sites (CDN pieces) get only a browser's cross-site ones.
        stamps = com.streamlink.core.LiveStamps()
        val data = FixingDataSource.Factory(HostSplitDataSource.Factory(src.url, network(src.headers), network(com.streamlink.core.HostHeaders.forOtherHost(src.headers))), stamps)
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(data))
            .setTrackSelector(selector)
            // Keeps the Wi-Fi (and the box) awake while video plays, released when it stops.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        p.addListener(Listen())
        p.addAnalyticsListener(Loads())
        view.player = p
        val item = MediaItem.Builder().setUri(src.url).apply {
            val path = Uri.parse(src.url).path?.lowercase() ?: ""
            when {
                src.mime.isNotEmpty() -> setMimeType(src.mime)
                path.endsWith(".m3u8") || src.url.contains("m3u8", true) -> setMimeType(MimeTypes.APPLICATION_M3U8)
                path.endsWith(".mpd") -> setMimeType(MimeTypes.APPLICATION_MPD)
            }
            // Live delay: smooth (~20 s behind, catches up at up to 1.02x) or low delay; on a short live playlist the
            // play point is set up front to stay clear of its oldest and newest pieces (LiveWindow; a seek broke starts).
            val offset = com.streamlink.core.LiveWindow.offsetFor(src.url, smoothNow()) ?: (if (smoothNow()) SMOOTH_MS else C.TIME_UNSET)
            setLiveConfiguration(MediaItem.LiveConfiguration.Builder()
                .setTargetOffsetMs(offset)
                .setMinPlaybackSpeed(0.97f)
                .setMaxPlaybackSpeed(if (smoothNow()) 1.02f else 1.03f)
                .build())
        }.build()
        windowChecked = false
        androidx.media3.extractor.ts.LenientLog.reset()
        if (item.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8) {
            // Forgiving readers (copied from Sports): start streams that never send the keyframe Android waits for, or
            // don't mark where frames begin, the way browsers do; and re-align audio and video stamped apart.
            val lenient = androidx.media3.exoplayer.hls.LenientHlsExtractorFactory(
                androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                    androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
                true,
            )
            p.setMediaSource(androidx.media3.exoplayer.hls.HlsMediaSource.Factory(data).setExtractorFactory(lenient).createMediaSource(item))
        } else {
            p.setMediaItem(item)
        }
        p.playWhenReady = true
        p.prepare()
        player = p
        Timing.mark(Timing.PLAYER)
        main.removeCallbacks(stallCheck)
        main.postDelayed(stallCheck, pictureLimit())
    }

    /** How long a rescue that keeps this player may load. */
    private fun rescueLimit() = if ((brain.state as? PlayerBrain.State.Rescuing)?.step == RescueStep.JUMP_TO_LIVE) AGAIN_PICTURE_MS else STALL_MS

    /** How long a start may take: less for a source that played a moment ago (a dead one must not hold up the switch). */
    private fun pictureLimit() = when ((brain.state as? PlayerBrain.State.Rescuing)?.step) {
        RescueStep.START_AGAIN, RescueStep.GO_BACK -> AGAIN_PICTURE_MS
        else -> FIRST_PICTURE_MS
    }

    private fun network(headers: Map<String, String>): DataSource.Factory {
        val engine = Net.engine
        return if (!standard && engine != null) {
            CronetDataSource.Factory(engine, Net.executor)
                .setConnectionTimeoutMs(8_000).setReadTimeoutMs(8_000)
                .setDefaultRequestProperties(headers)
        } else {
            DefaultHttpDataSource.Factory()
                .setConnectTimeoutMs(8_000).setReadTimeoutMs(8_000)
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(headers)
        }
    }

    /** Feeds [loads] with each finished download, and acts at once on a gone playlist or pieces that keep failing. */
    private inner class Loads : androidx.media3.exoplayer.analytics.AnalyticsListener {
        private fun kind(m: androidx.media3.exoplayer.source.MediaLoadData) = when (m.dataType) {
            C.DATA_TYPE_MANIFEST -> com.streamlink.core.rescue.LoadWatch.Kind.PLAYLIST
            C.DATA_TYPE_MEDIA -> com.streamlink.core.rescue.LoadWatch.Kind.PIECE
            else -> null
        }

        override fun onLoadStarted(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, info: androidx.media3.exoplayer.source.LoadEventInfo, m: androidx.media3.exoplayer.source.MediaLoadData, retryCount: Int) {
            if (m.dataType == C.DATA_TYPE_MEDIA) connection.pieceStarted(info.loadTaskId, now())
        }

        override fun onLoadCanceled(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, info: androidx.media3.exoplayer.source.LoadEventInfo, m: androidx.media3.exoplayer.source.MediaLoadData) {
            connection.pieceEnded(info.loadTaskId)
        }

        override fun onLoadCompleted(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, info: androidx.media3.exoplayer.source.LoadEventInfo, m: androidx.media3.exoplayer.source.MediaLoadData) {
            connection.pieceEnded(info.loadTaskId)
            if (m.dataType == C.DATA_TYPE_MEDIA) connection.pieceDone(info.bytesLoaded, info.loadDurationMs, m.mediaEndTimeMs - m.mediaStartTimeMs)
            val k = kind(m) ?: return
            loads.note(k, info.uri.host ?: "", ok = true, http = null, now = now())
        }

        override fun onLoadError(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, info: androidx.media3.exoplayer.source.LoadEventInfo, m: androidx.media3.exoplayer.source.MediaLoadData, error: java.io.IOException, wasCanceled: Boolean) {
            connection.pieceEnded(info.loadTaskId)
            if (wasCanceled) return
            val k = kind(m) ?: return
            val http = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
            val host = info.uri.host ?: ""
            loads.note(k, host, ok = false, http = http, now = now())
            fun once(key: String, f: Failure, detail: String) {
                if (!loadHandled.add(key)) return
                main.removeCallbacks(stallCheck)
                problem(f, detail, http)
            }
            when {
                pictureSeen && loads.playlistGone() -> once("gone", Failure.GONE, "the stream's playlist is gone (server said ${http ?: 404} twice)")
                loads.piecesRefused() -> once("refused", Failure.PIECES_REFUSED, "video pieces from $host refused (server said $http)")
                pictureSeen && loads.failingPieceHost(3) != null -> once("pieces", Failure.PIECES_FAILING, "video pieces from $host keep failing while the playlist is fine")
            }
        }
    }

    /** The first live playlist after each start: remember its length, and restart once if the play point is unsafe. */
    private fun checkWindow() {
        if (windowChecked) return
        val p = player ?: return
        val m = p.currentManifest as? androidx.media3.exoplayer.hls.HlsManifest ?: return
        val list = m.mediaPlaylist
        if (!list.hasEndTag && list.durationUs > 0 && list.targetDurationUs > 0 && p.isCurrentMediaItemLive) {
            windowChecked = true
            val url = sources.getOrNull(index)?.url
            val windowMs = list.durationUs / 1000
            // The longest piece as listed, rounded up (the list's own "target" is often a second more).
            val pieceMs = ((list.segments.maxOfOrNull { it.durationUs } ?: list.targetDurationUs) + 999) / 1000
            val set = com.streamlink.core.LiveWindow.offsetFor(url, smoothNow()) // what this play was started with
            com.streamlink.core.LiveWindow.remember(url, windowMs, pieceMs)
            // Behind the newest listed piece, by the playlist itself: works without time stamps and whatever they say.
            val current = windowMs - p.currentPosition
            val want = if (smoothNow()) SMOOTH_MS else 3 * pieceMs
            val fixed = com.streamlink.core.LiveWindow.correctedOffsetMs(windowMs, pieceMs, current, want, set) ?: return
            if (loadHandled.add("window")) {
                Graph.log(Area.PLAY, "Short live playlist (${windowMs / 1000} s); restarting ${fixed / 1000} s behind live so pieces aren't deleted under the player")
                val keep = loadHandled.toSet()
                play(index)
                loadHandled.addAll(keep)
            }
        }
    }

    private inner class Listen : Player.Listener {
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) { checkWindow() }

        override fun onRenderedFirstFrame() {
            status.visibility = View.GONE
            hideCover()
            main.removeCallbacks(stallCheck)
            endSwitchTimer()
            startPictureWatch()
            if (!pictureSeen) {
                pictureSeen = true
                backTo = null
                Graph.log(Area.PLAY, "Picture after " + secs(SystemClock.elapsedRealtime() - t0))
                Timing.mark(Timing.PICTURE)
                Timing.emit()
                if (!playScored) {
                    playScored = true
                    val ms = SystemClock.elapsedRealtime() - playClock
                    playOutcome = "Played (picture after ${secs(ms)})"
                    Diagnostics.score(pageUrl, playAt, ms)
                    Diagnostics.keepReport(playAt, playTitle(), playOutcome)
                }
                main.removeCallbacks(keeper)
                main.postDelayed(keeper, com.streamlink.core.rescue.ReadyBackups.FIRST_AFTER_MS)
                sources.getOrNull(index)?.let { Graph.facts.put(Facts.LAST_ADDRESS, pageUrl, com.streamlink.core.SavedSources.encode(sources, it)) }
                if (Graph.facts.get(Facts.OFFLINE, startUrl) != null) Graph.facts.forget(Facts.OFFLINE, startUrl)
            }
            effects(brain.on(Event.Picture(now())))
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (away && state != Player.STATE_ENDED) return
            if (!pictureSeen) {
                if (state == Player.STATE_READY && tunnelEngaged()) {
                    main.removeCallbacks(firstFrameCheck)
                    main.postDelayed(firstFrameCheck, TUNNEL_FIRST_FRAME_MS)
                }
                return
            }
            when (state) {
                Player.STATE_BUFFERING -> {
                    main.removeCallbacks(stallCheck)
                    // A rescue's own loading (the jump back to live) is not a stall: it gets its time, then the next step.
                    // Build 385 counted it, called it a stall storm and gave up within the same second.
                    if (brain.state is PlayerBrain.State.Rescuing) {
                        main.postDelayed(stallCheck, rescueLimit())
                        return
                    }
                    // Nor is the loading after the viewer's own Go live or Play.
                    if (now() - askedAt < 1_500) {
                        stallWait = STALL_MS
                        main.postDelayed(stallCheck, stallWait)
                        return
                    }
                    Graph.log(Area.NET, connection.stall(now(), ping, player?.let { it.bufferedPosition - it.currentPosition } ?: 0L))
                    // Stalling twice in 30 s with 6+ s of video already downloaded: the tunneled path, not the network.
                    player?.takeIf { tunnelEngaged() }?.let { pl ->
                        val ahead = pl.bufferedPosition - pl.currentPosition
                        if (ahead >= 6_000) {
                            val t = now()
                            tunnelStalls.removeAll { t - it > 30_000 }
                            tunnelStalls.add(t)
                            if (tunnelStalls.size >= 2) return retryWithoutTunneling("keeps stalling with ${ahead / 1000} s of video downloaded")
                        }
                    }
                    if (storm.note(now()) && (!stormKept || readyIndex() != null)) {
                        // Judged only once a fresh start didn't cure it.
                        val again = mayStartAgain()
                        if (!again) sources.getOrNull(index)?.let { Graph.facts.put(Facts.BAD_SOURCE, badKey(it.url), "1") }
                        return problem(Failure.STALL_STORM, "${com.streamlink.core.StallStorm.STALLS} stalls within a minute" + if (again) "" else "; this stream is tried last for 4 h")
                    }
                    // Low delay keeps running dry (2 stalls in 3 min): smooth delay for the rest of this watch.
                    if (!smoothNow()) {
                        val t = now()
                        dryStalls.removeAll { t - it > 180_000L }
                        dryStalls.add(t)
                        if (dryStalls.size >= 2) {
                            smoothForced = true
                            Graph.log(Area.PLAY, "Low delay ran out of video twice; switching to the smooth delay")
                            return play(index)
                        }
                    }
                    // With a ready backup, a server that has slowed down is left after 8 s, not 20.
                    stallWait = if (readyIndex() != null) READY_STALL_MS else STALL_MS
                    main.postDelayed(stallCheck, stallWait)
                }
                Player.STATE_READY -> {
                    main.removeCallbacks(stallCheck)
                    status.visibility = View.GONE
                    if (brain.state is PlayerBrain.State.Rescuing) effects(brain.on(Event.Picture(now())))
                }
                // Ended by the site: starting it again would only replay its last seconds.
                Player.STATE_ENDED -> problem(Failure.GONE, "the stream ended", steps = com.streamlink.core.rescue.Ladder.order(Failure.GONE) - RescueStep.START_AGAIN)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            main.removeCallbacks(stallCheck)
            // Decoder or sound errors before the first picture with tunneling on: try once more with it off.
            if (tunnelEngaged() && !pictureSeen && error.errorCode in TUNNEL_SUSPECTS) return retryWithoutTunneling(error.errorCodeName)
            val http = generateSequence<Throwable>(error) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
            val secure = generateSequence<Throwable>(error) { it.cause }.any { it is SSLException }
            val group = when (val c = error.errorCode) {
                PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> ErrorGroup.BEHIND_LIVE
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> ErrorGroup.NETWORK
                in 2000..2999 -> ErrorGroup.IO_OTHER
                in 3000..3999 -> ErrorGroup.PARSING
                in 4000..4999 -> ErrorGroup.DECODING
                in 5000..5999 -> ErrorGroup.AUDIO
                else -> ErrorGroup.OTHER
            }
            val url = sources.getOrNull(index)?.url ?: ""
            if (secure) secureFails++
            val f = Failure.of(group, http, secure, tunnelSuspect = false, playing = pictureSeen, signedAddress = StreamUrls.hasQuery(url))
            // The 2nd fall behind live within 2 minutes: jumping back again would only repeat it; a backup or another site first.
            val steps = if (f == Failure.BEHIND_LIVE) {
                val again = pictureSeen && behindAt > 0 && now() - behindAt < BEHIND_AGAIN_MS
                behindAt = now()
                com.streamlink.core.rescue.Ladder.order(f, behindLiveAgain = again)
            } else null
            problem(f, error.errorCodeName + (if (http != null) " $http" else ""), http, steps)
        }
    }

    // ---- tunneled playback safety net ----

    private var tunneling = false
    private var tunnelLogged: Boolean? = null
    private val tunnelStalls = ArrayList<Long>()

    private fun tunnelEngaged() = tunneling && player?.isTunnelingEnabled == true

    /** A picture that stopped while the player still says it plays (build 377: tunneled, first frame then nothing). */
    private val pictureWatch = com.streamlink.core.PictureWatch(PICTURE_FROZEN_MS)
    private val pictureTick = object : Runnable {
        override fun run() {
            val p = player ?: return
            val tunneled = tunnelEngaged()
            val v = p.videoDecoderCounters
            val a = p.audioDecoderCounters
            v?.ensureUpdated(); a?.ensureUpdated()
            // The sound check is tunneling's failure only (as in Sports); without tunneling, only a stuck position counts.
            val verdict = pictureWatch.sample(
                now(), p.isPlaying, p.currentPosition,
                if (tunneled) v?.queuedInputBufferCount?.toLong() else null,
                if (tunneled) a?.queuedInputBufferCount?.toLong() else null,
                p.isCurrentMediaItemLive,
            )
            when (verdict) {
                com.streamlink.core.PictureWatch.Verdict.AUDIO_STARVED -> return retryWithoutTunneling("the sound stopped while the video kept coming")
                com.streamlink.core.PictureWatch.Verdict.FROZEN -> {
                    if (tunneled) return retryWithoutTunneling("the picture stopped moving while playing")
                    return problem(Failure.STALLED, "the picture stopped moving for ${PICTURE_FROZEN_MS / 1000} s while playing")
                }
                com.streamlink.core.PictureWatch.Verdict.OK -> main.postDelayed(this, PICTURE_TICK_MS)
            }
        }
    }

    private fun startPictureWatch() {
        main.removeCallbacks(pictureTick)
        pictureWatch.reset()
        main.postDelayed(pictureTick, PICTURE_TICK_MS)
    }

    /** Playing, but no picture ever appeared: a known tunneling problem on some boxes. */
    private val firstFrameCheck = Runnable {
        if (tunnelEngaged() && !pictureSeen && player?.isPlaying == true) retryWithoutTunneling("no picture ${TUNNEL_FIRST_FRAME_MS / 1000} s after the video was ready")
    }

    private fun retryWithoutTunneling(why: String) {
        tunnelOffThisRun = true
        main.removeCallbacks(firstFrameCheck)
        Graph.log(Area.PLAY, "Tunneled playback misbehaved ($why); off until the app restarts, trying again")
        play(index)
    }

    private fun onStall() {
        if (away) return
        if (pictureSeen) problem(Failure.STALLED, "no new video for ${(if (brain.state is PlayerBrain.State.Rescuing) rescueLimit() else stallWait) / 1000} s")
        else problem(Failure.NO_VIDEO, "no picture after ${pictureLimit() / 1000} s")
    }

    // ---- the brain ----

    private fun facts(http: Int? = null) = RescueFacts(
        playing = pictureSeen,
        stillOn = pictureSeen && player != null && player?.playbackState != Player.STATE_IDLE && player?.playbackState != Player.STATE_ENDED,
        http = http,
        usingStandardNetworking = standard,
        hasNextSource = index + 1 < sources.size,
        hasReadyBackup = readyIndex() != null,
        signedAddress = StreamUrls.hasQuery(sources.getOrNull(index)?.url ?: ""),
        canRenew = pictureSeen && renewing == null,
        networkBlocked = secureFails >= 2,
        playlistSilent = loads.playlistSilent() && !standard && !loadHandled.contains("restart"),
        pieceOnlyProblem = loads.pieceOnlyProblem() && !loadHandled.contains("otherEngine"),
        pieceHostDiffers = loads.pieceHostDiffers(),
        pieceHostOnStandard = standard,
        hasOtherSite = altAt < alts.size,
        hasSitePage = nextSitePage() != null,
        reloadsLeft = true,
        canStartAgain = mayStartAgain(),
        canGoBack = home != null,
    )

    private fun mayStartAgain() = sources.getOrNull(index)?.let { freshStarts.allowed(badKey(it.url), now()) } ?: false

    private fun noteFreshStart() { sources.getOrNull(index)?.let { freshStarts.note(badKey(it.url), now()) } }

    private fun endSwitchTimer() {
        main.removeCallbacks(switchSlow)
        switchAt = 0L
        undoSwitch = null
    }

    private fun problem(f: Failure, detail: String, http: Int? = null, steps: List<RescueStep>? = null) {
        if (away) return stopForNow("The stream had a problem while off the screen (${f.label}); it is found again when you come back")
        Graph.tally(f.label)
        // A source the viewer picked over a working one fails before its picture: back to the one that worked.
        val back = backTo
        if (back != null && !pictureSeen) {
            backTo = null
            Graph.log(Area.PLAY, "The picked source didn't play (${f.label}); back to source ${back + 1}")
            return play(back)
        }
        // A problem while a rescue step runs means that step did not work: the brain moves to the next one.
        if (brain.state is PlayerBrain.State.Rescuing) {
            return effects(brain.on(Event.StepEmpty(now(), "${f.label}; $detail"), facts(http)))
        }
        endSwitchTimer()
        if (brain.state !is PlayerBrain.State.WaitingForNetwork) {
            home = if (pictureSeen && sources.getOrNull(index) != null) Home(pageUrl, sources, index, standard, pageSources, sitePages.toList()) else null
        }
        status.text = "Trying to fix the stream…"
        status.visibility = View.VISIBLE
        effects(brain.on(Event.Problem(f, now(), detail, steps = steps), facts(http)))
    }

    /** This play stays on a stream that keeps stalling (said once; asked again only when a backup is ready). */
    private var stormKept = false

    private fun effects(list: List<Effect>) {
        if (away) return
        for (e in list) when (e) {
            is Effect.Log -> Graph.log(Area.RESCUE, e.line)
            is Effect.Run -> run(e.step)
            Effect.CheckConnection -> Net.executor.execute {
                val up = Net.internetUp()
                main.postDelayed({ if (!isDestroyed) effects(brain.on(Event.Connection(up, now()), facts())) }, if (up) 0 else 5_000)
            }
            Effect.KeepPlaying -> {
                stormKept = true
                status.visibility = View.GONE
                android.widget.Toast.makeText(this, "This stream keeps stalling. Press OK, then Sources, to try another.", android.widget.Toast.LENGTH_LONG).show()
                // Still buffering right now: a real stop is caught as usual.
                main.removeCallbacks(stallCheck)
                stallWait = STALL_MS
                main.postDelayed(stallCheck, STALL_MS)
            }
            Effect.ShowNoWorkingStream -> { releasePlayer(); status.visibility = View.GONE; hideCover(); showNoStream() }
        }
    }

    private fun run(step: RescueStep) {
        // One clock for the whole time the first source is away, however many replacements are tried in it.
        if (step !in com.streamlink.core.rescue.Ladder.SWITCHES || home == null) endSwitchTimer()
        else if (switchAt == 0L) { switchAt = now(); main.postDelayed(switchSlow, SWITCH_PICTURE_MS) }
        undoSwitch = null
        when (step) {
            RescueStep.JUMP_TO_LIVE -> {
                val p = player
                if (p != null) {
                    // After an error the player opens the stream anew, so its stamps may be set anew too: the jump then
                    // lands where a start would, not on the oldest piece again.
                    if (p.playbackState == Player.STATE_IDLE) stamps.startOver()
                    p.seekToDefaultPosition()
                    p.prepare()
                    main.removeCallbacks(stallCheck)
                    main.postDelayed(stallCheck, AGAIN_PICTURE_MS)
                }
                else if (sources.getOrNull(index) != null) play(index) // a switch had already closed the player
                else main.post { effects(brain.on(Event.StepEmpty(now(), "no stream to jump in"), facts())) }
            }
            RescueStep.START_AGAIN -> {
                noteFreshStart()
                play(index)
                coverSub.text = "Starting this source again"
            }
            RescueStep.GO_BACK -> {
                val h = home
                finder?.cancel()
                finder = null
                releasePlayer()
                if (h == null) main.post { effects(brain.on(Event.StepEmpty(now(), "nothing to go back to"), facts())) }
                else {
                    // The page's other sources stay known when it never left the page (a slow one gets its turn again).
                    if (pageUrl != h.page) { backups.clear(); keepGen++ }
                    pageUrl = h.page
                    sources = h.sources
                    index = h.index
                    pageSources = h.pageSources
                    sitePages.clear()
                    sitePages.addAll(h.sitePages)
                    standard = h.standard
                    noteFreshStart()
                    play(h.index)
                    coverSub.text = "Going back to the first source"
                }
            }
            RescueStep.NEXT_SOURCE -> play(index + 1)
            RescueStep.READY_BACKUP -> {
                val i = readyIndex()
                if (i == null) main.post { effects(brain.on(Event.StepEmpty(now(), "no ready backup"), facts())) }
                else { Graph.log(Area.PLAY, "Switching to ready backup: source ${i + 1}"); play(i) }
            }
            RescueStep.RELOAD_PAGE, RescueStep.RELOAD_ONCE -> {
                releasePlayer()
                find(fresh = true, onEmpty = { effects(brain.on(Event.StepEmpty(now(), "the page has no stream now"), facts())) })
            }
            RescueStep.CHROME_ENGINE -> { standard = false; play(index) }
            RescueStep.RENEW_LINK -> renewLink()
            RescueStep.ENGINE_RESTART -> {
                loadHandled.add("restart")
                Graph.log(Area.PLAY, "The playlist gets no answer; restarting Chrome's network engine")
                Net.executor.execute {
                    val ok = Net.restartEngine()
                    main.post {
                        if (isFinishing || (brain.state as? PlayerBrain.State.Rescuing)?.step != RescueStep.ENGINE_RESTART) return@post
                        if (ok) { play(index); loadHandled.add("restart") } else effects(brain.on(Event.StepEmpty(now(), "the engine was restarted a moment ago"), facts()))
                    }
                }
            }
            RescueStep.PIECE_FIX, RescueStep.PIECE_ENGINE -> {
                standard = !standard
                Graph.log(Area.PLAY, "Video pieces fail but the playlist is fine; retrying with " + (if (standard) "standard networking" else "Chrome's network engine"))
                val keep = loadHandled.toSet()
                play(index)
                loadHandled.addAll(keep + "otherEngine")
            }
            RescueStep.OTHER_SITE -> {
                val alt = alts.getOrNull(altAt++)
                if (alt == null) main.post { effects(brain.on(Event.StepEmpty(now(), "no other site"), facts())) }
                else {
                    undoSwitch = { altAt-- }
                    switchTo(alt) { effects(brain.on(Event.StepEmpty(now(), "the other site has no stream now"), facts())) }
                }
            }
            RescueStep.SITE_PAGE -> {
                val page = nextSitePage()
                if (page == null) main.post { effects(brain.on(Event.StepEmpty(now(), "no other page on this site"), facts())) }
                else {
                    undoSwitch = { triedPages.remove(pageKey(page.url)) }
                    Graph.log(Area.PLAY, "Switching to this site's ${page.label} (stream trouble)")
                    switchTo(page, sameSite = true) { effects(brain.on(Event.StepEmpty(now(), "that page has no stream now"), facts())) }
                }
            }
            else -> main.post { effects(brain.on(Event.StepEmpty(now(), "not in this version yet"), facts())) }
        }
    }

    // ---- the viewer ----

    private fun showNoStream() {
        Graph.mode = Mode.Idle
        if (offline && startUrl.isNotEmpty()) Graph.facts.put(Facts.OFFLINE, startUrl, "1")
        panel.removeAllViews()
        val blocked = secureFails >= 2
        if (!playScored) {
            playScored = true
            playOutcome = when { blocked -> "Network blocked the stream"; offline -> "Stream offline"; else -> "No working stream" }
            // An offline game or a blocked network is not the site's fault: only a real "nothing played" counts against it.
            if (!blocked && !offline) Diagnostics.score(startUrl, playAt, null)
            Diagnostics.keepReport(playAt, playTitle(), playOutcome)
            Diagnostics.keepFailSample()
        }
        if (blocked) Graph.log(Area.NET, "The network seems to be blocking the stream servers (${secureFails} broken secure connections)")
        panel.addView(Ui.text(this, when { blocked -> "The network is blocking this stream"; offline -> "This stream looks offline"; else -> "No working stream" }, Ui.Type.TITLE))
        panel.addView(Ui.text(this,
            when {
                blocked -> "The stream servers' secure connections keep breaking. Turn on the VPN, then press Try again."
                offline -> "The page's stream servers say the stream is gone or not allowed."
                else -> "Nothing on this page played."
            },
            Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(this@PlayerActivity, 8), 0, Ui.dp(this@PlayerActivity, 8)) })
        val tryAgain = Ui.button(this, "Try again", primary = true) { brain.on(Event.Start(now())); find(fresh = true) }
        val buttons = mutableListOf<View>(tryAgain)
        if (sources.isNotEmpty() || alts.isNotEmpty()) buttons += Ui.button(this, "Pick a source") { pickSource() }
        buttons += Ui.button(this, "Use the site's player (may show ads)") {
            startActivity(Intent(this, SitePlayerActivity::class.java).putExtra(SitePlayerActivity.EXTRA_URL, pageUrl))
            finish()
        }
        panel.addView(Ui.row(this, 9, *buttons.toTypedArray()))
        panel.visibility = View.VISIBLE
        tryAgain.requestFocus()
    }

    /** The page's own numbered sources: offered in Sources as other pages of this site (each is searched like a sent link). */
    private var pageSources: List<Alt> = emptyList()

    private fun pageSourcesFound(page: String, extra: List<Pair<String, String>>) {
        if (page != pageUrl || isFinishing) return
        pageSources = extra.map { (label, url) -> Alt(url, label) }
        for (a in pageSources) if (sitePages.none { pageKey(it.url) == pageKey(a.url) }) sitePages.add(a)
    }

    /**
     * This site's numbered pages seen during this watch (kept across this site's pages, cleared on another site), and
     * every page played this watch: the automatic switch tries an untried one before reloading or other sites (as Sports).
     */
    private val sitePages = ArrayList<Alt>()
    private val triedPages = HashSet<String>()
    private fun pageKey(u: String) = u.substringBefore('#').trimEnd('/')
    private fun nextSitePage(): Alt? = sitePages.firstOrNull { pageKey(it.url) !in triedPages }

    /** One choice in the Audio & quality panel: a track of one group, or Auto (group null). */
    private class Choice(val label: String, val type: Int, val group: androidx.media3.common.Tracks.Group?, val track: Int, val current: Boolean)

    /** Audio & quality: Auto plus each picture size (biggest first), then the sound tracks when there is more than one. */
    private fun pickTracks() {
        val p = player ?: return
        val tracks = p.currentTracks
        val forced = p.trackSelectionParameters.overrides.keys
        val choices = ArrayList<Choice>()
        val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val sizes = video.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
            .sortedWith(compareByDescending<Pair<androidx.media3.common.Tracks.Group, Int>> { it.first.getTrackFormat(it.second).height }
                .thenByDescending { it.first.getTrackFormat(it.second).bitrate })
        val videoForced = video.any { it.mediaTrackGroup in forced }
        if (sizes.size > 1) {
            choices.add(Choice("Auto", C.TRACK_TYPE_VIDEO, null, -1, !videoForced))
            sizes.forEach { (g, i) ->
                val f = g.getTrackFormat(i)
                val res = if (f.height > 0) "${f.height}p" else "Video"
                val rate = if (f.bitrate > 0) " · " + String.format(Locale.US, "%.1f Mbps", f.bitrate / 1_000_000.0) else ""
                choices.add(Choice("$res$rate", C.TRACK_TYPE_VIDEO, g, i, videoForced && g.isTrackSelected(i)))
            }
        }
        val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
        if (audio.size > 1) {
            audio.forEachIndexed { n, (g, i) ->
                val f = g.getTrackFormat(i)
                val name = listOfNotNull(f.label, f.language?.let { java.util.Locale(it).displayLanguage.ifBlank { it } })
                    .distinct().joinToString(" · ").ifBlank { "Sound ${n + 1}" }
                val ch = when (f.channelCount) { 1 -> " (mono)"; 2 -> ""; in 3..16 -> " (surround)"; else -> "" }
                choices.add(Choice("$name$ch", C.TRACK_TYPE_AUDIO, g, i, g.isTrackSelected(i)))
            }
        }
        val live = p.isCurrentMediaItemLive
        if (live) choices.add(Choice(if (smoothNow()) "Live delay: smooth, about 20 s behind (switch to low delay)" else "Live delay: low delay (switch to smooth)", DELAY_CHOICE, null, -1, false))
        if (choices.isEmpty()) {
            status.text = "This stream has only one quality and one sound track"
            status.visibility = View.VISIBLE
            main.postDelayed({ if (pictureSeen) status.visibility = View.GONE }, 3000)
            return
        }
        val items = ArrayList<Ui.Pick>()
        var group = Int.MIN_VALUE
        for (c in choices) {
            if (c.type != group) {
                group = c.type
                items.add(Ui.Pick.Header(when (c.type) { C.TRACK_TYPE_VIDEO -> "Quality"; C.TRACK_TYPE_AUDIO -> "Sound"; else -> "Playback" }))
            }
            items.add(Ui.Pick.Row(c.label, c.current) { choose(c) })
        }
        Ui.picker(this, "Audio & quality", items)
    }

    private fun choose(c: Choice) {
        val p = player ?: return
        if (c.type == DELAY_CHOICE) {
            val smooth = !smoothNow()
            Graph.settings.set("smooth_live", smooth)
            smoothForced = false
            dryStalls.clear()
            Graph.log(Area.PLAY, "Viewer set the live delay to " + if (smooth) "smooth" else "low delay")
            return play(index)
        }
        val params = p.trackSelectionParameters.buildUpon()
        if (c.group == null) params.clearOverridesOfType(c.type)
        else params.setOverrideForType(TrackSelectionOverride(c.group.mediaTrackGroup, c.track))
        p.trackSelectionParameters = params.build()
        Graph.log(Area.PLAY, "Viewer set " + (if (c.type == C.TRACK_TYPE_AUDIO) "Sound: " else "Quality: ") + c.label)
    }

    /** Sources: the streams found on this page, then the same game on your other lists' sites. */
    private fun pickSource() {
        if (sources.isEmpty() && alts.isEmpty() && pageSources.isEmpty()) return
        val t = now()
        val shownPages = pageSources
        val shownAlts = alts
        val items = ArrayList<Ui.Pick>()
        if (sources.isNotEmpty()) {
            items.add(Ui.Pick.Header("This site"))
            sources.forEachIndexed { i, src ->
                val label = src.label.ifBlank { "Source ${i + 1}" } + (if (i != index && backups.isReady(src.url, t)) " · ready" else "")
                items.add(Ui.Pick.Row(label, i == index) {
                    effects(brain.on(Event.UserTookOver(now())))
                    Graph.log(Area.PLAY, "Viewer picked source ${i + 1}")
                    backTo = if (pictureSeen && i != index) index else null
                    play(i)
                })
            }
        }
        if (shownPages.isNotEmpty()) {
            items.add(Ui.Pick.Header("This site's other pages"))
            shownPages.forEachIndexed { n, alt ->
                items.add(Ui.Pick.Row(alt.label) {
                    effects(brain.on(Event.UserTookOver(now())))
                    // The page's own name for it ("Source 2"), as shown in the picker; not a count (build 377 said "source 1").
                    Graph.log(Area.PLAY, "Viewer picked this site's other page: ${alt.label}")
                    pageSources = emptyList()
                    switchTo(alt, sameSite = true)
                })
            }
        }
        if (shownAlts.isNotEmpty()) {
            items.add(Ui.Pick.Header("Other sites"))
            shownAlts.forEachIndexed { n, alt ->
                items.add(Ui.Pick.Row(alt.label, alt.url == pageUrl) {
                    effects(brain.on(Event.UserTookOver(now())))
                    altAt = maxOf(altAt, n + 1)
                    switchTo(alt)
                })
            }
        }
        Ui.picker(this, "Sources", items)
    }

    private fun playPause() {
        val p = player ?: return
        askedAt = now()
        p.playWhenReady = !p.playWhenReady
        showBar()
    }

    private fun goLive() {
        val p = player ?: return
        Graph.log(Area.PLAY, "Viewer pressed Go live")
        askedAt = now()
        p.seekToDefaultPosition()
        p.playWhenReady = true
        showBar()
    }

    // ---- the loading screen, as in Sports: the list or site, the game, three steps, Cancel / Show details ----

    private lateinit var cover: FrameLayout
    private lateinit var coverSub: TextView
    private lateinit var coverTitle: TextView
    private lateinit var coverSteps: LinearLayout
    private lateinit var coverText: TextView
    private lateinit var coverDetails: TextView
    private var coverStage = -1

    private fun buildCover(root: FrameLayout) {
        val ctx = this
        cover = FrameLayout(ctx).apply { setBackgroundColor(Ui.BG); visibility = View.GONE; isClickable = true }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        coverSub = Ui.text(ctx, "", Ui.Type.META, Ui.TEXT2).apply { gravity = Gravity.CENTER }
        coverTitle = Ui.text(ctx, "", Ui.Type.DISPLAY).apply { gravity = Gravity.CENTER; setPadding(Ui.dp(ctx, 40), 0, Ui.dp(ctx, 40), 0) }
        coverSteps = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val hint = Ui.text(ctx, "Usually ready in under 10 seconds", Ui.Type.META, Ui.TEXT3)
        coverText = Ui.text(ctx, "", Ui.Type.META, Ui.TEXT2).apply { gravity = Gravity.CENTER; visibility = View.GONE; setPadding(Ui.dp(ctx, 40), 0, Ui.dp(ctx, 40), 0) }
        coverDetails = Ui.button(ctx, "Show details") {
            val show = coverText.visibility != View.VISIBLE
            coverText.visibility = if (show) View.VISIBLE else View.GONE
            coverDetails.text = if (show) "Hide details" else "Show details"
            if (show) fillDetails()
        }
        val buttons = Ui.row(ctx, 12, Ui.button(ctx, "Cancel") { finish() }, coverDetails)
        fun gap(dp: Int) = LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(ctx, dp) }
        col.addView(coverSub)
        col.addView(coverTitle, gap(4))
        col.addView(coverSteps, gap(26))
        col.addView(hint, gap(26))
        col.addView(buttons, gap(26))
        col.addView(coverText, gap(18))
        cover.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        root.addView(cover, FrameLayout.LayoutParams(-1, -1))
    }

    /** Shows the loading screen at [stage] (0 opening the page, 1 finding the stream, 2 starting the video); only before the first picture. */
    private fun showCover(stage: Int) {
        if (pictureSeen) return
        val host = Uri.parse(pageUrl).host?.removePrefix("www.") ?: ""
        coverSub.text = host
        coverTitle.text = title.ifBlank { host.ifBlank { "StreamLink" } }
        status.visibility = View.GONE
        if (stage != coverStage) { coverStage = stage; drawSteps(stage) }
        if (coverText.visibility == View.VISIBLE) fillDetails()
        if (cover.visibility != View.VISIBLE) {
            cover.visibility = View.VISIBLE
            // OK lands on Show details, never Cancel: an impatient press must not stop the stream.
            coverDetails.requestFocus()
        }
    }

    private fun hideCover() {
        if (cover.visibility != View.VISIBLE) return
        cover.visibility = View.GONE
        coverText.visibility = View.GONE
        coverDetails.text = "Show details"
        coverStage = -1
    }

    /** The details: this play's last report lines. */
    private fun fillDetails() {
        coverText.text = Graph.log.currentPlay().takeLast(6).joinToString("\n") { it.text }
    }

    private fun drawSteps(active: Int) {
        val ctx = this
        coverSteps.removeAllViews()
        listOf("Opening page", "Finding the stream", "Starting video").forEachIndexed { i, n ->
            if (i > 0) coverSteps.addView(View(ctx).apply { setBackgroundColor(if (i <= active) Ui.ACCENT else Ui.BADGE) },
                LinearLayout.LayoutParams(Ui.dp(ctx, 52), Ui.dp(ctx, 2)).apply { bottomMargin = Ui.dp(ctx, 22) })
            val c = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val circle = Ui.text(ctx, if (i < active) "✓" else "", Ui.Type.LABEL, Ui.BG).apply {
                gravity = Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    when {
                        i < active -> setColor(Ui.ACCENT)
                        i == active -> setStroke(Ui.dp(ctx, 2), Ui.ACCENT)
                        else -> setStroke(Ui.dp(ctx, 2), Ui.BADGE)
                    }
                }
            }
            c.addView(circle, LinearLayout.LayoutParams(Ui.dp(ctx, 25), Ui.dp(ctx, 25)))
            c.addView(Ui.text(ctx, n, Ui.Type.META).apply { gravity = Gravity.CENTER; if (i == active) typeface = android.graphics.Typeface.DEFAULT_BOLD },
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(ctx, 7) })
            coverSteps.addView(c, LinearLayout.LayoutParams(Ui.dp(ctx, 128), -2))
        }
    }

    /**
     * The bottom bar exactly in Sports' look: a dark fade; LIVE badge and site; the game in large type; a thin live line
     * ("At live" / "12 s behind live"); compact buttons with the connection pill at the end of the same row. Buttons
     * that do nothing right now are hidden (Go live when at live or not live; Sources with nothing to pick).
     */
    private fun buildBar(root: FrameLayout) {
        val ctx = this
        bar = FrameLayout(ctx).apply { visibility = View.GONE }
        bar.addView(View(ctx).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xF50E1116.toInt(), 0x000E1116))
        }, FrameLayout.LayoutParams(-1, Ui.dp(ctx, 195), Gravity.BOTTOM))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        barBadge = Ui.badge(ctx, "Live", live = true)
        barSub = Ui.text(ctx, "", Ui.Type.META, Ui.TEXT_DIM)
        val meta = Ui.row(ctx, 9, barBadge, barSub).apply { gravity = Gravity.CENTER_VERTICAL }
        barTitle = Ui.text(ctx, "", Ui.Type.DISPLAY).apply { maxLines = 2 }
        // The live line: a thin track, filled up to where the picture is, and how far behind live it is.
        barTrack = FrameLayout(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { setColor(Ui.BADGE); cornerRadius = Ui.dp(ctx, 2).toFloat() } }
        barFill = View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { setColor(Ui.ACCENT); cornerRadius = Ui.dp(ctx, 2).toFloat() } }
        barTrack.addView(barFill, FrameLayout.LayoutParams(0, -1))
        barStatus = Ui.text(ctx, "", Ui.Type.META, Ui.TEXT_DIM)
        val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        line.addView(barTrack, LinearLayout.LayoutParams(0, Ui.dp(ctx, 4.5f), 1f))
        line.addView(barStatus, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 10) })
        btnPause = Ui.button(ctx, "Pause") { playPause() }
        btnLive = Ui.button(ctx, "Go live") { goLive() }
        btnSources = Ui.button(ctx, "Sources") { pickSource() }
        buttons = Ui.markRow(LinearLayout(ctx)).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for (b in listOf(btnPause, Ui.button(ctx, "Audio & quality") { pickTracks() }, btnSources, btnLive,
                Ui.button(ctx, "What happened?") { startActivity(Intent(ctx, ReportActivity::class.java)) })) {
            buttons.addView(b, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = Ui.dp(ctx, 9) })
        }
        buttons.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        // Connection pill, end of the button row as in Sports: same shape and padding as the buttons; not focusable.
        netLine = Ui.text(ctx, "", Ui.Type.LABEL).apply {
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 9), Ui.dp(ctx, 12), Ui.dp(ctx, 9))
            contentDescription = "Connection speed and what the stream needs"
        }
        buttons.addView(netLine)
        col.addView(meta)
        col.addView(barTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 12) })
        col.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 12) })
        col.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 12) })
        bar.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            marginStart = Ui.dp(ctx, 42); marginEnd = Ui.dp(ctx, 42); bottomMargin = Ui.dp(ctx, 30)
        })
        tilesBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        bar.addView(tilesBox, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = Ui.dp(ctx, 24); marginEnd = Ui.dp(ctx, 32)
        })
        root.addView(bar, FrameLayout.LayoutParams(-1, -1))
    }

    /** Refreshes the bar's words: paused or live, the site and which source, the game. */
    private fun fillBar() {
        val p = player
        val paused = p != null && !p.playWhenReady
        barBadge.text = if (paused) "PAUSED" else "LIVE"
        barBadge.background = Ui.badge(this, "", live = !paused).background
        val host = Uri.parse(pageUrl).host?.removePrefix("www.") ?: ""
        val which = if (sources.size > 1) "source ${index + 1} of ${sources.size}" else ""
        barSub.text = listOf(host, which).filter { it.isNotEmpty() }.joinToString(" · ")
        barTitle.text = title.ifBlank { host.ifBlank { "StreamLink" } }
        btnSources.visibility = if (sources.size > 1 || alts.isNotEmpty() || pageSources.isNotEmpty()) View.VISIBLE else View.GONE
        fillProgress()
        fillNet()
    }

    /** The live line, the Pause/Play label and Go live; every second while the bar shows (cheap: a few numbers). */
    private fun fillProgress() {
        val p = player
        btnPause.text = if (p != null && !p.playWhenReady) "Play" else "Pause"
        var fraction = 1f
        var words = ""
        var behind = false
        if (p != null && p.isCurrentMediaItemLive) {
            val off = p.currentLiveOffset
            words = if (off == C.TIME_UNSET) "Live" else if (off < 1000) "At live" else "${off / 1000} s behind live"
            behind = off != C.TIME_UNSET && off >= 5000
            val dur = p.duration
            fraction = if (dur != C.TIME_UNSET && dur > 0) p.currentPosition.toFloat() / dur
                else if (off != C.TIME_UNSET) 1f - off / 600_000f else 1f
        } else if (p != null) {
            val dur = p.duration
            words = if (dur != C.TIME_UNSET && dur > 0) "${clock(p.currentPosition)} / ${clock(dur)}" else clock(p.currentPosition)
            fraction = if (dur != C.TIME_UNSET && dur > 0) p.currentPosition.toFloat() / dur else 0f
        }
        barStatus.text = words
        btnLive.visibility = if (behind) View.VISIBLE else View.GONE
        val w = barTrack.width
        if (w > 0) (barFill.layoutParams as FrameLayout.LayoutParams).let { lp ->
            val px = (w * fraction.coerceIn(0f, 1f)).toInt()
            if (lp.width != px) { lp.width = px; barFill.layoutParams = lp }
        } else barTrack.post { if (barTrack.width > 0) fillProgress() }
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    private val barTick: Runnable = object : Runnable {
        override fun run() {
            if (bar.visibility != View.VISIBLE || isDestroyed) return
            fillProgress()
            main.postDelayed(this, 1_000)
        }
    }

    private fun fillNet() {
        val p = player
        val line = com.streamlink.core.PlayerStats.line(ping.reading(), (p?.videoFormat?.bitrate ?: -1).toLong(),
            p?.videoDecoderCounters?.droppedBufferCount ?: -1)
        val (fill, ink) = when (line.level) {
            com.streamlink.core.PlayerStats.Level.GOOD -> 0xFF1E2E28.toInt() to Ui.OK
            com.streamlink.core.PlayerStats.Level.TIGHT -> 0xFF302B1E.toInt() to Ui.WARN
            com.streamlink.core.PlayerStats.Level.SLOW -> 0xFF33212A.toInt() to Ui.LIVE_TEXT
            com.streamlink.core.PlayerStats.Level.MEASURING -> Ui.SURFACE to Ui.TEXT2
        }
        netLine.text = line.text
        netLine.setTextColor(ink)
        netLine.background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = Ui.dp(this@PlayerActivity, 8).toFloat(); setColor(fill) }
    }

    // ---- other live games: Sports' corner tiles (up to 6, two columns, "+N more"); picking one switches to it ----

    private fun loadTiles() {
        tilesAt = now()
        val inputs = Feed.inputs()
        val url = startUrl
        val name = title
        Net.executor.execute {
            val found = try {
                val m = com.streamlink.core.HomeModel.build(inputs.lists, inputs.cached, inputs.games, System.currentTimeMillis(), java.time.ZoneId.systemDefault())
                val cur = com.streamlink.core.GameTiles.current(m.folders, url, name, inputs.games)
                cur?.let { (league, id) ->
                    val ratings = com.streamlink.core.FeaturedPick.shared.ratings
                    com.streamlink.core.GameTiles.pick(m.folders, league, id,
                        rate = { ratings[it.game.id]?.score },
                        hot = { com.streamlink.core.FeaturedPick.heating(ratings[it.game.id]) })
                        ?.let { set -> set to m.folders.first { it.league == league } }
                }
            } catch (_: Exception) { null }
            main.post { if (!isFinishing) showTiles(found) }
        }
    }

    private fun showTiles(found: Pair<com.streamlink.core.TileSet, com.streamlink.core.SportFolders>?) {
        val set = found?.first
        if (com.streamlink.core.GameTiles.sameLook(tilesShown, set)) return
        tilesShown = set
        tilesBox.removeAllViews()
        if (set == null) return
        val ctx = this
        // Sports' corner tiles: see-through dark cards, no heading; ones without a stream are dimmed and not focusable.
        val cells = set.tiles.map { t ->
            val gf = found.second.games.firstOrNull { it.game.id == t.game.id }
            val can = gf != null && gf.streams.isNotEmpty()
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 7), Ui.dp(ctx, 12), Ui.dp(ctx, 8))
                if (can) {
                    Ui.focusCard(this, 0xD9171B22.toInt(), 0xF21B2230.toInt(), 7)
                    isFocusable = true; isClickable = true
                    setOnClickListener { Watch.game(ctx, gf!!, "Switched game from the player") }
                } else {
                    background = android.graphics.drawable.GradientDrawable().apply { setColor(0x99171B22.toInt()); cornerRadius = Ui.dp(ctx, 7).toFloat() }
                    alpha = 0.6f
                }
                val top = (if (t.hot) com.streamlink.core.FeaturedPick.FLAME + " " else "") + com.streamlink.core.GameTiles.scoreLine(t.game)
                addView(Ui.text(ctx, top, Ui.Type.BODY).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(Ui.text(ctx, com.streamlink.core.GameTiles.statusLine(t.game, can), Ui.Type.ROW, Ui.TEXT2).apply {
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, Ui.dp(ctx, 3), 0, 0)
                })
            }
        }.toMutableList<View>()
        if (set.more > 0) cells.add(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            alpha = 0.6f
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0x99171B22.toInt()); cornerRadius = Ui.dp(ctx, 7).toFloat() }
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 7), Ui.dp(ctx, 12), Ui.dp(ctx, 8))
            addView(Ui.text(ctx, "+${set.more}", Ui.Type.BODY).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD })
            addView(Ui.text(ctx, "more live", Ui.Type.ROW, Ui.TEXT2))
        })
        cells.chunked(2).forEachIndexed { n, pair ->
            val r = Ui.markRow(LinearLayout(ctx)).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, v ->
                r.addView(v, LinearLayout.LayoutParams(Ui.dp(ctx, 176), -2).apply { if (i > 0) marginStart = Ui.dp(ctx, 8) })
            }
            tilesBox.addView(r, LinearLayout.LayoutParams(-2, -2).apply { if (n > 0) topMargin = Ui.dp(ctx, 8) })
        }
    }

    private fun showBar() {
        if (panel.visibility == View.VISIBLE) return
        val first = bar.visibility != View.VISIBLE
        bar.visibility = View.VISIBLE
        fillBar()
        if (first) buttons.getChildAt(0)?.requestFocus()
        if (now() - tilesAt > 10_000) loadTiles()
        if (first) { main.removeCallbacks(barTick); main.postDelayed(barTick, 1_000) }
        main.removeCallbacks(hideBar)
        main.postDelayed(hideBar, 5_000)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // The loading screen has its own buttons (Cancel, Show details): keys go to them as usual.
        if (cover.visibility == View.VISIBLE) return super.dispatchKeyEvent(event)
        if (bar.visibility == View.VISIBLE && Ui.keepInRow(this, event)) { showBar(); return true }
        if (event.action == KeyEvent.ACTION_DOWN && panel.visibility != View.VISIBLE) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { playPause(); return true }
                KeyEvent.KEYCODE_BACK -> if (bar.visibility == View.VISIBLE) { bar.visibility = View.GONE; return true }
                else -> if (bar.visibility != View.VISIBLE) { showBar(); return true } else showBar()
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---- housekeeping ----

    private fun releasePlayer() {
        main.removeCallbacks(stallCheck)
        main.removeCallbacks(firstFrameCheck)
        main.removeCallbacks(keeper)
        main.removeCallbacks(pictureTick)
        player?.let { view.player = null; it.release() }
        player = null
    }

    private fun stopAll() {
        endSwitchTimer()
        home = null
        finder?.cancel()
        finder = null
        renewing?.cancel()
        renewing = null
        releasePlayer()
        main.removeCallbacksAndMessages(null)
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun secs(ms: Long) = String.format(Locale.US, "%.1f s", ms / 1000.0)

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_ALT_URLS = "alt_urls"
        const val EXTRA_ALT_LABELS = "alt_labels"
        const val EXTRA_TITLE = "title"
        const val FIRST_PICTURE_MS = 30_000L
        /** A source that was playing a moment ago: its fresh start, or the return to it. */
        const val AGAIN_PICTURE_MS = 10_000L
        /** A replacement (search included) has this long before the player goes back to the source that was playing. */
        const val SWITCH_PICTURE_MS = 15_000L
        const val SWITCH_GRACE_MS = 5_000L
        const val STALL_MS = 20_000L
        const val READY_STALL_MS = 8_000L
        const val SMOOTH_MS = 20_000L
        private const val DELAY_CHOICE = -100
        const val BEHIND_AGAIN_MS = 120_000L
        const val TUNNEL_FIRST_FRAME_MS = 8_000L
        const val PICTURE_TICK_MS = 2_000L
        const val PICTURE_FROZEN_MS = 6_000L
        /** Set when tunneled playback misbehaved; off until the app restarts (never saved). */
        @Volatile var tunnelOffThisRun = false
        private val TUNNEL_SUSPECTS = setOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        )
    }
}

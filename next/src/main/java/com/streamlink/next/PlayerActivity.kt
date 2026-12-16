package com.streamlink.next

import android.app.Activity
import android.app.AlertDialog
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
import androidx.media3.common.MediaItem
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
    private lateinit var bar: LinearLayout
    private lateinit var panel: LinearLayout

    private var pageUrl = ""
    private var sources: List<Source> = emptyList()
    private var index = 0
    private var standard = false
    private var t0 = 0L
    private var pictureSeen = false
    private var offline = false
    /** Other sites' pages for the same game (from your other lists), best first; [altAt] = the next one to try. */
    private var alts: List<Alt> = emptyList()
    private var altAt = 0

    data class Alt(val url: String, val label: String)

    private val stallCheck = Runnable { onStall() }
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
        bar = Ui.row(ctx, 16,
            Ui.button(ctx, "Play / Pause") { playPause() },
            Ui.button(ctx, "Go live") { goLive() },
            Ui.button(ctx, "Sources") { pickSource() },
            Ui.button(ctx, "What happened?") { startActivity(Intent(ctx, ReportActivity::class.java)) },
        ).apply {
            visibility = View.GONE
            val p = Ui.dp(ctx, 32)
            setPadding(p, p, p, p)
            setBackgroundColor(Color.argb(170, 0, 0, 0))
        }
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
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
    }

    override fun onStop() {
        super.onStop()
        // Nothing plays behind another screen (the report, Home). Back on screen, it plays on.
        player?.playWhenReady = false
    }

    override fun onRestart() {
        super.onRestart()
        player?.playWhenReady = true
    }

    override fun onDestroy() {
        brain.on(Event.Leave)
        stopAll()
        if (Graph.mode != Mode.SitePlayer) Graph.mode = Mode.Idle
        super.onDestroy()
    }

    // ---- finding ----

    private fun start(i: Intent) {
        val url = i.getStringExtra(EXTRA_URL) ?: return finish()
        stopAll()
        pageUrl = url
        sources = emptyList()
        index = 0
        offline = false
        alts = altsOf(i)
        altAt = 0
        Graph.log.startPlay()
        Graph.log(Area.PLAY, "Opening ${Uri.parse(url).host ?: "a page"}")
        brain.on(Event.Start(now()))
        if (alts.isNotEmpty()) Graph.log(Area.PLAY, "${alts.size} other site(s) have this game")
        val warm = HeadStart.take(url)
        if (warm != null) {
            Graph.log(Area.FIND, "Head start: ${warm.sources.size} stream(s) already found and checked")
            found(warm, null)
        } else find()
    }

    private fun altsOf(i: Intent): List<Alt> {
        val urls = i.getStringArrayExtra(EXTRA_ALT_URLS) ?: return emptyList()
        val labels = i.getStringArrayExtra(EXTRA_ALT_LABELS) ?: emptyArray()
        return urls.mapIndexed { k, u -> Alt(u, labels.getOrNull(k) ?: "Other site") }
    }

    /** Moves to another site's page for the same game (the viewer's pick, or the rescue's "another site"). */
    private fun switchTo(alt: Alt, onEmpty: (() -> Unit)?) {
        Graph.log(Area.PLAY, "Switching to another site: ${alt.label}")
        releasePlayer()
        pageUrl = alt.url
        sources = emptyList()
        index = 0
        find(onEmpty)
    }

    private fun find(onEmpty: (() -> Unit)? = null) {
        Graph.mode = Mode.Finding
        panel.visibility = View.GONE
        status.text = "Finding the stream…"
        status.visibility = View.VISIBLE
        finder?.cancel()
        finder = Finder(holder) { set -> found(set, onEmpty) }.also { it.find(pageUrl) }
    }

    private fun found(set: StreamSet, onEmpty: (() -> Unit)?) {
        finder = null
        offline = set.offline
        if (set.sources.isEmpty()) {
            if (onEmpty != null) return onEmpty()
            val alt = alts.getOrNull(altAt)
            if (alt != null && !pictureSeen) {
                altAt++
                Graph.log(Area.PLAY, "Nothing playable on this page; trying another site")
                return switchTo(alt, null)
            }
            status.visibility = View.GONE
            return showNoStream()
        }
        sources = set.sources
        play(0)
    }

    // ---- playing ----

    private fun play(i: Int) {
        val src = sources.getOrNull(i) ?: return
        index = i
        releasePlayer()
        pictureSeen = false
        t0 = SystemClock.elapsedRealtime()
        Graph.mode = Mode.Playing
        panel.visibility = View.GONE
        status.text = "Starting…"
        status.visibility = View.VISIBLE
        Graph.log(Area.PLAY, "Playing source ${i + 1} of ${sources.size}" + (if (standard) " (standard networking)" else ""))
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(FixingDataSource.Factory(network(src.headers))))
            .build()
        p.addListener(Listen())
        view.player = p
        val item = MediaItem.Builder().setUri(src.url).apply {
            val path = Uri.parse(src.url).path?.lowercase() ?: ""
            when {
                src.mime.isNotEmpty() -> setMimeType(src.mime)
                path.endsWith(".m3u8") || src.url.contains("m3u8", true) -> setMimeType(MimeTypes.APPLICATION_M3U8)
                path.endsWith(".mpd") -> setMimeType(MimeTypes.APPLICATION_MPD)
            }
        }.build()
        p.setMediaItem(item)
        p.playWhenReady = true
        p.prepare()
        player = p
        main.removeCallbacks(stallCheck)
        main.postDelayed(stallCheck, FIRST_PICTURE_MS)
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

    private inner class Listen : Player.Listener {
        override fun onRenderedFirstFrame() {
            status.visibility = View.GONE
            main.removeCallbacks(stallCheck)
            if (!pictureSeen) {
                pictureSeen = true
                Graph.log(Area.PLAY, "Picture after " + secs(SystemClock.elapsedRealtime() - t0))
                sources.getOrNull(index)?.let { Graph.facts.put(Facts.LAST_ADDRESS, pageUrl, Finder.sourceJson(it)) }
            }
            effects(brain.on(Event.Picture(now())))
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (!pictureSeen) return
            when (state) {
                Player.STATE_BUFFERING -> { main.removeCallbacks(stallCheck); main.postDelayed(stallCheck, STALL_MS) }
                Player.STATE_READY -> {
                    main.removeCallbacks(stallCheck)
                    status.visibility = View.GONE
                    if (brain.state is PlayerBrain.State.Rescuing) effects(brain.on(Event.Picture(now())))
                }
                Player.STATE_ENDED -> problem(Failure.GONE, "the stream ended")
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            main.removeCallbacks(stallCheck)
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
            val f = Failure.of(group, http, secure, tunnelSuspect = false, playing = pictureSeen, signedAddress = StreamUrls.hasQuery(url))
            problem(f, error.errorCodeName + (if (http != null) " $http" else ""), http)
        }
    }

    private fun onStall() {
        if (pictureSeen) problem(Failure.STALLED, "no new video for ${STALL_MS / 1000} s")
        else problem(Failure.NO_VIDEO, "no picture after ${FIRST_PICTURE_MS / 1000} s")
    }

    // ---- the brain ----

    private fun facts(http: Int? = null) = RescueFacts(
        playing = pictureSeen,
        http = http,
        usingStandardNetworking = standard,
        hasNextSource = index + 1 < sources.size,
        hasOtherSite = altAt < alts.size,
        reloadsLeft = true,
    )

    private fun problem(f: Failure, detail: String, http: Int? = null) {
        // A problem while a rescue step runs means that step did not work: the brain moves to the next one.
        if (brain.state is PlayerBrain.State.Rescuing) {
            return effects(brain.on(Event.StepEmpty(now(), "${f.label}; $detail"), facts(http)))
        }
        status.text = "Trying to fix the stream…"
        status.visibility = View.VISIBLE
        effects(brain.on(Event.Problem(f, now(), detail), facts(http)))
    }

    private fun effects(list: List<Effect>) {
        for (e in list) when (e) {
            is Effect.Log -> Graph.log(Area.RESCUE, e.line)
            is Effect.Run -> run(e.step)
            Effect.CheckConnection -> Net.executor.execute {
                val up = Net.internetUp()
                main.postDelayed({ if (!isDestroyed) effects(brain.on(Event.Connection(up, now()), facts())) }, if (up) 0 else 5_000)
            }
            Effect.ShowNoWorkingStream -> { releasePlayer(); status.visibility = View.GONE; showNoStream() }
        }
    }

    private fun run(step: RescueStep) {
        when (step) {
            RescueStep.JUMP_TO_LIVE -> player?.let { it.seekToDefaultPosition(); it.prepare(); main.postDelayed(stallCheck, STALL_MS) }
            RescueStep.NEXT_SOURCE -> play(index + 1)
            RescueStep.RELOAD_PAGE, RescueStep.RELOAD_ONCE -> {
                releasePlayer()
                find(onEmpty = { effects(brain.on(Event.StepEmpty(now(), "the page has no stream now"), facts())) })
            }
            RescueStep.CHROME_ENGINE -> { standard = false; play(index) }
            RescueStep.OTHER_SITE -> {
                val alt = alts.getOrNull(altAt++)
                if (alt == null) main.post { effects(brain.on(Event.StepEmpty(now(), "no other site"), facts())) }
                else switchTo(alt) { effects(brain.on(Event.StepEmpty(now(), "the other site has no stream now"), facts())) }
            }
            else -> main.post { effects(brain.on(Event.StepEmpty(now(), "not in this version yet"), facts())) }
        }
    }

    // ---- the viewer ----

    private fun showNoStream() {
        Graph.mode = Mode.Idle
        panel.removeAllViews()
        panel.addView(Ui.text(this, if (offline) "This stream looks offline" else "No working stream", Ui.Type.TITLE))
        panel.addView(Ui.text(this,
            if (offline) "The page's stream servers say the stream is gone or not allowed." else "Nothing on this page played.",
            Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(this@PlayerActivity, 8), 0, Ui.dp(this@PlayerActivity, 8)) })
        val tryAgain = Ui.button(this, "Try again", primary = true) { brain.on(Event.Start(now())); find() }
        val buttons = mutableListOf<View>(tryAgain)
        if (sources.isNotEmpty() || alts.isNotEmpty()) buttons += Ui.button(this, "Pick a source") { pickSource() }
        buttons += Ui.button(this, "Use the site's player") {
            startActivity(Intent(this, SitePlayerActivity::class.java).putExtra(SitePlayerActivity.EXTRA_URL, pageUrl))
            finish()
        }
        panel.addView(Ui.row(this, 16, *buttons.toTypedArray()))
        panel.visibility = View.VISIBLE
        tryAgain.requestFocus()
    }

    /** Sources: the streams found on this page, then the same game on your other lists' sites. */
    private fun pickSource() {
        if (sources.isEmpty() && alts.isEmpty()) return
        val here = sources.mapIndexed { i, s -> (if (i == index) "▶ " else "") + s.label.ifBlank { "Source ${i + 1}" } + "  · this site" }
        val other = alts.map { a -> (if (a.url == pageUrl) "▶ " else "") + a.label + "  · other site" }
        AlertDialog.Builder(this).setTitle("Sources").setItems((here + other).toTypedArray()) { _, which ->
            effects(brain.on(Event.UserTookOver(now())))
            if (which < here.size) {
                Graph.log(Area.PLAY, "Viewer picked source ${which + 1}")
                play(which)
            } else {
                val alt = alts[which - here.size]
                altAt = maxOf(altAt, which - here.size + 1)
                switchTo(alt, null)
            }
        }.show()
    }

    private fun playPause() {
        val p = player ?: return
        p.playWhenReady = !p.playWhenReady
        showBar()
    }

    private fun goLive() {
        val p = player ?: return
        Graph.log(Area.PLAY, "Viewer pressed Go live")
        p.seekToDefaultPosition()
        p.playWhenReady = true
        showBar()
    }

    private fun showBar() {
        if (panel.visibility == View.VISIBLE) return
        val first = bar.visibility != View.VISIBLE
        bar.visibility = View.VISIBLE
        if (first) bar.getChildAt(0)?.requestFocus()
        main.removeCallbacks(hideBar)
        main.postDelayed(hideBar, 5_000)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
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
        player?.let { view.player = null; it.release() }
        player = null
    }

    private fun stopAll() {
        finder?.cancel()
        finder = null
        releasePlayer()
        main.removeCallbacksAndMessages(null)
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun secs(ms: Long) = String.format(Locale.US, "%.1f s", ms / 1000.0)

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_ALT_URLS = "alt_urls"
        const val EXTRA_ALT_LABELS = "alt_labels"
        const val FIRST_PICTURE_MS = 30_000L
        const val STALL_MS = 20_000L
    }
}

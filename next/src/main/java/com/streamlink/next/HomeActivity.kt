package com.streamlink.next

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.streamlink.core.FeaturedPick
import com.streamlink.core.HomeFeed
import com.streamlink.core.HomeModel
import com.streamlink.core.ListStatus
import com.streamlink.core.LiveGames
import com.streamlink.core.ScoreText
import com.streamlink.core.Sports
import com.streamlink.core.SportsText
import com.streamlink.core.UpdateState
import com.streamlink.core.log.Area
import java.time.ZoneId

/**
 * Home (StreamLink Next): the featured card (the most exciting live game with a stream), then Live games, Leagues
 * and Your lists. "Send a link" shows the phone page's QR code and pairing code (also shown at first run, when there
 * are no lists). Everything is worked out by core's [HomeModel] and [FeaturedPick] off the main thread; the screen
 * redraws only when what it shows changed.
 */
class HomeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var holder: FrameLayout
    private lateinit var body: LinearLayout
    private lateinit var send: LinearLayout
    private lateinit var address: TextView
    private lateinit var qr: ImageView
    private lateinit var updateLine: TextView
    private lateinit var updateButton: TextView
    private var shownAddress: String? = null
    private var shownLook: String? = null
    private var model: HomeModel? = null
    private var building = false
    private val changed: () -> Unit = { rebuild() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = this
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 48)
            setPadding(p, Ui.dp(ctx, 28), p, p)
        }
        // Top bar
        val title = Ui.text(ctx, "StreamLink", Ui.Type.DISPLAY)
        updateButton = Ui.button(ctx, "Check for updates") { onUpdate() }
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(Ui.button(ctx, "Send a link") { toggleSend(true) })
        bar.addView(updateButton, gap())
        bar.addView(Ui.button(ctx, "Options") { showOptions() }, gap())
        root.addView(bar)
        updateLine = Ui.text(ctx, "", Ui.Type.META, Ui.WARN).apply { visibility = View.GONE; setPadding(0, Ui.dp(ctx, 8), 0, 0) }
        root.addView(updateLine)

        send = buildSend()
        root.addView(send, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 20) })
        body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(body)

        holder = FrameLayout(ctx)
        setContentView(FrameLayout(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(holder, FrameLayout.LayoutParams(-1, -1))
            addView(ScrollView(ctx).apply { addView(root); isFocusable = false }, FrameLayout.LayoutParams(-1, -1))
        })
    }

    override fun onResume() {
        super.onResume()
        Graph.mode = Mode.Idle
        Updater.listener = { main.post { drawUpdate() } }
        Lists.onChange(changed)
        Scores.onChange(changed)
        Lists.attach(holder)
        Lists.refreshStale()
        Scores.refreshIfOld()
        drawUpdate()
        rebuild()
        tick()
        Updater.checkIfDue(this)
    }

    override fun onPause() {
        super.onPause()
        Updater.listener = null
        Lists.offChange(changed)
        Scores.offChange(changed)
        Lists.detach(holder)
        HeadStart.stop()
        main.removeCallbacksAndMessages(null)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN && send.visibility == View.VISIBLE && Lists.all().isNotEmpty()) {
            toggleSend(false)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Every 3 s: the phone page's address (Wi-Fi can change); every 30 s the home is worked out again (times move on). */
    private var ticks = 0
    private fun tick() {
        val a = PhoneServer.address()
        if (a != shownAddress) {
            shownAddress = a
            address.text = a ?: "Waiting for the network…"
            qr.setImageBitmap(a?.let { qrBitmap(it, Ui.dp(this, 164)) })
        }
        if (++ticks % 10 == 0) rebuild()
        main.postDelayed({ tick() }, 3_000)
    }

    // ---- working it out ----

    private fun rebuild() {
        if (building) return
        building = true
        val inputs = Feed.inputs()
        val lists = inputs.lists
        val cached = inputs.cached
        val games = inputs.games
        val focusedFeatured = currentFocus?.tag == "featured"
        Net.executor.execute {
            val now = System.currentTimeMillis()
            val m = try { HomeModel.build(lists, cached, games, now, ZoneId.systemDefault()) } catch (e: Exception) {
                Graph.log(Area.HOME, "Home could not be worked out: ${e.javaClass.simpleName}"); null
            }
            val pick = m?.let { try { FeaturedPick.choose(it.folders, now, focusedFeatured, FeaturedPick.shared) } catch (_: Exception) { null } }
            main.post {
                building = false
                if (isFinishing || m == null) return@post
                val look = m.look + "|" + (pick?.folder?.game?.id ?: "") + "|" + (pick?.folder?.game?.let { ScoreText.rowLine(it) } ?: "") +
                    "|" + lists.joinToString { it.id + it.name + Lists.isReading(it.id) } + "|" + Recent.all().joinToString { it.url } + "|" + waitingForFirstScores()
                model = m
                if (look != shownLook) { shownLook = look; draw(m, pick) }
            }
        }
    }

    // ---- drawing ----

    private fun draw(m: HomeModel, pick: FeaturedPick.Pick?) {
        val ctx = this
        val keep = currentFocus?.tag as? String
        body.removeAllViews()
        if (m.lists.isEmpty()) {
            toggleSend(true)
            body.addView(Ui.text(ctx, "Add your first list on the phone page (Your lists), or send a single link.", Ui.Type.BODY, Ui.TEXT2).apply {
                setPadding(0, Ui.dp(ctx, 24), 0, 0)
            })
            return
        }
        // Loading: lists exist but nothing to show yet (first start, no saved scores): wait up to 15 s.
        if (waitingForFirstScores() && live(m) == 0) {
            body.addView(Ui.text(ctx, "Getting today's games…", Ui.Type.TITLE, Ui.TEXT2).apply {
                gravity = Gravity.CENTER; setPadding(0, Ui.dp(ctx, 96), 0, 0)
            }, LinearLayout.LayoutParams(-1, -2))
            main.postDelayed({ rebuild() }, 2_000)
            return
        }
        // Featured card
        if (pick != null) body.addView(featured(pick), LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 20) })

        // Live games (RedZone first while it airs)
        val live = LiveGames.sample(m.folders, 8, FeaturedPick.shared.ratings.mapValues { it.value.score }, m.finding)
            .filter { it.game.id != pick?.folder?.game?.id }
        if (live.isNotEmpty() || m.redZone != null) {
            section("LIVE GAMES")
            val (scroll, row) = GameTile.row(ctx)
            m.redZone?.let { rz -> row.addView(redZone(rz), tileSize()) }
            live.forEach { gf ->
                val t = GameTile.build(ctx, gf, wide = false) { Watch.game(ctx, gf, "Picked a live game") }
                warmOnFocus(t, Watch.bestUrl(gf))
                row.addView(t, tileSize())
            }
            body.addView(scroll)
        }

        // Leagues: only sports some list is tagged with
        val leagues = m.folders.filter { (m.taggedCounts[it.league] ?: 0) > 0 }
        var leagueRow: LinearLayout? = null
        if (leagues.isNotEmpty()) {
            section("LEAGUES")
            val (scroll, row) = GameTile.row(ctx)
            leagueRow = row
            leagues.forEach { f ->
                val t = Ui.tile(ctx) { startActivity(Intent(ctx, BrowseActivity::class.java).putExtra(BrowseActivity.EXTRA_LEAGUE, f.league)) }
                t.tag = "league:" + f.league
                t.addView(Ui.text(ctx, Sports.label(f.league), Ui.Type.TITLE))
                t.addView(Ui.text(ctx, SportsText.sportTileLine(m.taggedCounts[f.league] ?: 0, f), Ui.Type.META, Ui.TEXT2).apply { maxLines = 2 })
                row.addView(t, LinearLayout.LayoutParams(Ui.dp(ctx, 260), -1).apply { marginEnd = Ui.dp(ctx, 16) })
            }
            body.addView(scroll)
        }

        // 24/7 channels (always-on events of any list)
        if (m.alwaysOnCount > 0) {
            if (leagues.isEmpty()) section("LEAGUES")
            val t = Ui.tile(ctx) { startActivity(Intent(ctx, BrowseActivity::class.java).putExtra(BrowseActivity.EXTRA_LEAGUE, BrowseActivity.CHANNELS)) }
            t.tag = "league:247"
            t.addView(Ui.text(ctx, "24/7", Ui.Type.TITLE))
            t.addView(Ui.text(ctx, SportsText.alwaysOnLine(m.alwaysOnCount), Ui.Type.META, Ui.TEXT2).apply { maxLines = 2 })
            val row = leagueRow ?: GameTile.row(ctx).also { body.addView(it.first) }.second
            row.addView(t, LinearLayout.LayoutParams(Ui.dp(ctx, 260), -1).apply { marginEnd = Ui.dp(ctx, 16) })
        }

        // Your lists
        section("YOUR LISTS")
        val (scroll, row) = GameTile.row(ctx)
        m.lists.forEach { l ->
            val c = m.counts[l.id]
            val note = when {
                Lists.isReading(l.id) && c == null -> "reading…"
                c == null -> "not read yet"
                else -> HomeFeed.countsText(c).ifEmpty { "nothing on" }
            }
            val t = Ui.tile(ctx) { startActivity(Intent(ctx, ListActivity::class.java).putExtra(ListActivity.EXTRA_ID, l.id)) }
            t.tag = "list:" + l.id
            t.addView(Ui.text(ctx, l.name, Ui.Type.BODY).apply { maxLines = 1 })
            t.addView(Ui.text(ctx, note, Ui.Type.META, if (c != null && c.live > 0) Ui.LIVE else Ui.TEXT2).apply { maxLines = 1 })
            row.addView(t, LinearLayout.LayoutParams(Ui.dp(ctx, 240), -2).apply { marginEnd = Ui.dp(ctx, 16) })
        }
        body.addView(scroll)

        // Recent plays
        val recent = Recent.all()
        if (recent.isNotEmpty()) {
            section("RECENT")
            val (rs, rr) = GameTile.row(ctx)
            recent.forEach { p ->
                val t = Ui.tile(ctx) { Watch.page(ctx, p.url, "Picked a recent play", title = p.title) }
                t.tag = "recent:" + p.url
                t.addView(Ui.text(ctx, p.title, Ui.Type.BODY).apply { maxLines = 1 })
                t.addView(Ui.text(ctx, com.streamlink.core.ListText.ago(p.at, System.currentTimeMillis()), Ui.Type.META, Ui.TEXT2).apply { maxLines = 1 })
                rr.addView(t, LinearLayout.LayoutParams(Ui.dp(ctx, 240), -2).apply { marginEnd = Ui.dp(ctx, 16) })
            }
            body.addView(rs)
        }

        val target = keep?.let { findTag(body, it) } ?: if (send.visibility != View.VISIBLE && currentFocus == null) firstFocusable(body) else null
        target?.requestFocus()
    }

    private fun featured(pick: FeaturedPick.Pick): View {
        val ctx = this
        val gf = pick.folder
        val g = gf.game
        val card = Ui.tile(ctx, vertical = true) { Watch.game(ctx, gf, "Picked the featured game") }
        card.tag = "featured"
        warmOnFocus(card, Watch.bestUrl(gf))
        val p = Ui.dp(ctx, 28)
        card.setPadding(p, Ui.dp(ctx, 24), p, Ui.dp(ctx, 24))
        val why = pick.rating.why.take(2).joinToString(" · ")
        card.addView(Ui.text(ctx, "FEATURED · " + Sports.label(g.league).uppercase() + if (why.isNotEmpty()) " · " + why.uppercase() else "", Ui.Type.LABEL, Ui.LIVE))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun team(s: com.streamlink.core.TeamSide): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val img = ImageView(ctx)
            val px = Ui.dp(ctx, 72)
            addView(img, LinearLayout.LayoutParams(px, px))
            Logos.show(img, s.logo, px)
            addView(Ui.text(ctx, (s.rank?.let { "#$it " } ?: "") + s.shortName.ifBlank { s.displayName }, Ui.Type.BODY).apply { gravity = Gravity.CENTER })
            if (s.record.isNotBlank()) addView(Ui.text(ctx, s.record, Ui.Type.META, Ui.TEXT2))
        }
        row.addView(team(g.away), LinearLayout.LayoutParams(0, -2, 1f))
        val mid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        mid.addView(Ui.text(ctx, "${ScoreText.points(g.away)}  –  ${ScoreText.points(g.home)}", Ui.Type.DISPLAY).apply { textSize = 44f })
        mid.addView(Ui.text(ctx, ScoreText.status(g) ?: "", Ui.Type.BODY, Ui.LIVE))
        row.addView(mid, LinearLayout.LayoutParams(0, -2, 1.2f))
        row.addView(team(g.home), LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 12) })
        val best = gf.streams.firstOrNull()
        card.addView(Ui.text(ctx, "Press OK to watch" + (best?.let { " · from ${it.listName}" } ?: "") + " · " + SportsText.streamsText(gf.streams.size),
            Ui.Type.META, Ui.TEXT2).apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(ctx, 12), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
        return card
    }

    private fun redZone(rz: HomeFeed.Entry): View {
        val ctx = this
        val t = Ui.tile(ctx) { Watch.page(ctx, rz.item.url, "Picked RedZone from ${rz.list.name}") }
        t.tag = "redzone"
        warmOnFocus(t, Watch.open(rz.item.url))
        t.addView(Ui.text(ctx, "NFL", Ui.Type.LABEL, Ui.TEXT2))
        t.addView(Ui.text(ctx, "RedZone", Ui.Type.TITLE).apply { setPadding(0, Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12)) })
        t.addView(Ui.text(ctx, "LIVE  ·  ${rz.list.name}", Ui.Type.META, if (rz.status == ListStatus.LIVE) Ui.LIVE else Ui.TEXT2))
        return t
    }

    /** Head start: a card that keeps the focus for a moment has its stream found in the background. */
    private fun warmOnFocus(v: View, url: String?) {
        v.setOnFocusChangeListener { _, has -> if (has) HeadStart.focused(holder, url) }
    }

    private val createdAt = System.currentTimeMillis()

    /** First start: lists exist but no scores have arrived yet (none saved). The wait is capped at 15 s. */
    private fun waitingForFirstScores(): Boolean =
        Lists.all().isNotEmpty() && Scores.todayAt == 0L && System.currentTimeMillis() - createdAt < 15_000

    private fun live(m: HomeModel) = m.folders.sumOf { f -> f.games.count { it.game.state == "in" } }

    private fun section(label: String) {
        body.addView(Ui.text(this, label, Ui.Type.LABEL, Ui.TEXT2).apply { setPadding(0, Ui.dp(this@HomeActivity, 28), 0, Ui.dp(this@HomeActivity, 8)) })
    }

    private fun tileSize() = LinearLayout.LayoutParams(Ui.dp(this, 300), -1).apply { marginEnd = Ui.dp(this@HomeActivity, 16) }
    private fun gap() = LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(this@HomeActivity, 16) }

    private fun findTag(v: View, tag: String): View? {
        if (v.tag == tag && v.isFocusable) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findTag(v.getChildAt(i), tag)?.let { return it }
        return null
    }

    private fun firstFocusable(v: View): View? {
        if (v.isFocusable && v !is ScrollView && v !is android.widget.HorizontalScrollView) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) firstFocusable(v.getChildAt(i))?.let { return it }
        return null
    }

    // ---- sending a link ----

    private fun buildSend(): LinearLayout {
        val ctx = this
        val card = Ui.card(ctx)
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        qr = ImageView(ctx).apply { setBackgroundColor(Color.WHITE); val p = Ui.dp(ctx, 8); setPadding(p, p, p, p) }
        body.addView(qr, LinearLayout.LayoutParams(Ui.dp(ctx, 180), Ui.dp(ctx, 180)))
        val words = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(ctx, 32), 0, 0, 0) }
        words.addView(Ui.text(ctx, "Send a link from your phone", Ui.Type.TITLE))
        words.addView(Ui.text(ctx, "Scan the code, or open this address on a phone on the same Wi-Fi:", Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 8), 0, 0) })
        address = Ui.text(ctx, "Starting…", Ui.Type.TITLE, Ui.ACCENT).apply { setPadding(0, Ui.dp(ctx, 8), 0, 0) }
        words.addView(address)
        words.addView(Ui.text(ctx, "Pairing code: ${PhoneServer.pin}", Ui.Type.TITLE).apply { setPadding(0, Ui.dp(ctx, 16), 0, 0) })
        words.addView(Ui.text(ctx, "Back closes this.", Ui.Type.META, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 12), 0, 0) })
        body.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(body)
        card.visibility = View.GONE
        return card
    }

    private fun toggleSend(show: Boolean) {
        send.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) firstFocusable(body)?.requestFocus()
    }

    private fun qrBitmap(text: String, size: Int): Bitmap? = try {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 0))
        val px = IntArray(size * size) { i -> if (m.get(i % size, i / size)) Color.BLACK else Color.WHITE }
        Bitmap.createBitmap(px, size, size, Bitmap.Config.RGB_565)
    } catch (_: Exception) { null }

    // ---- options sheet ----

    /** Everything that isn't watching: send a link, the report, updates, switches, close. */
    private fun showOptions() {
        val headStart = Graph.settings.bool("head_start", true)
        val demo = com.streamlink.core.DemoGames.on
        val items = listOf<Pair<String, () -> Unit>>(
            "Send a link (QR code and pairing code)" to { toggleSend(true) },
            "What happened? (report)" to { startActivity(Intent(this, ReportActivity::class.java)) },
            (if (UpdateState.phase == UpdateState.Phase.READY) "Install update (build ${UpdateState.build})" else "Check for updates") to { onUpdate() },
            "Head start on focused games: ${if (headStart) "on" else "off"}" to {
                Graph.settings.set("head_start", !headStart)
                if (headStart) HeadStart.stop()
            },
            "Demo games: ${if (demo) "on" else "off"}" to { com.streamlink.core.DemoGames.on = !demo; Lists.poke() },
            "Close StreamLink" to { finishAffinity() },
        )
        android.app.AlertDialog.Builder(this).setTitle("Options")
            .setItems(items.map { it.first }.toTypedArray()) { _, which -> items[which].second() }
            .show()
    }

    // ---- updates ----

    private fun onUpdate() {
        if (UpdateState.phase != UpdateState.Phase.READY) Updater.check(this, manual = true)
        else if (Updater.canInstall(this)) Updater.install(this)
        else allowInstalls()
    }

    /** Android asks once whether this app may install apps; without it, Install can only explain. */
    private fun allowInstalls() {
        Updater.install(this) // writes the explanation shown under the bar
        try {
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "Use Settings → Apps → Security & restrictions → Unknown sources", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun drawUpdate() {
        val text = when (UpdateState.phase) {
            UpdateState.Phase.READY -> if (Updater.canInstall(this)) "Build ${UpdateState.build} is ready. Press Install to update."
                else "Build ${UpdateState.build} is ready. Press Install, then allow this app to install apps, then come back and press Install again."
            UpdateState.Phase.DOWNLOADING -> "Downloading build ${UpdateState.build}… ${UpdateState.percent.coerceAtLeast(0)}%"
            UpdateState.Phase.INSTALLING -> "Installing build ${UpdateState.build}…"
            UpdateState.Phase.NONE -> UpdateState.message
        }
        updateLine.text = text
        updateLine.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        updateButton.text = "Install update"
        // The bar shows the update button only when one is ready; checking lives in Options.
        updateButton.visibility = if (UpdateState.phase == UpdateState.Phase.READY) View.VISIBLE else View.GONE
    }
}

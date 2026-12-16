package com.streamlink.next

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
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
            val p = Ui.dp(ctx, SIDE)
            setPadding(p, Ui.dp(ctx, 28), p, p)
            clipToPadding = false
            clipChildren = false
        }
        // Top bar
        val title = Ui.text(ctx, "StreamLink", Ui.Type.DISPLAY)
        updateButton = Ui.button(ctx, "Check for updates") { onUpdate() }
        val bar = Ui.markRow(LinearLayout(ctx)).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(Ui.button(ctx, "Send a link") { toggleSend(true) })
        bar.addView(updateButton, gap())
        bar.addView(Ui.button(ctx, "Options") { showOptions() }, gap())
        root.addView(bar)
        updateLine = Ui.text(ctx, "", Ui.Type.META, Ui.WARN).apply { visibility = View.GONE; setPadding(0, Ui.dp(ctx, 8), 0, 0) }
        root.addView(updateLine)

        send = buildSend()
        root.addView(send, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 20) })
        body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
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
        if (Ui.keepInRow(this, event)) return true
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
        val favs = FavTeams.all()
        Net.executor.execute {
            val now = System.currentTimeMillis()
            val m = try { HomeModel.build(lists, cached, games, now, ZoneId.systemDefault()) } catch (e: Exception) {
                Graph.log(Area.HOME, "Home could not be worked out: ${e.javaClass.simpleName}"); null
            }
            val chosen = m?.let { try { FeaturedPick.choose(it.folders, now, focusedFeatured, FeaturedPick.shared, finding = it.finding, favs = favs) } catch (_: Exception) { null } }
            // Continue watching: the game last played from home, still live, leads with one-press resume.
            val resume = m?.let { com.streamlink.core.ContinueWatch.pick(it.folders, com.streamlink.core.ContinueWatch.decode(Graph.settings.string(Watch.LAST_GAME)), now) }
            val pick = resume?.let { r -> FeaturedPick.shared.ratings[r.game.id]?.let { FeaturedPick.Pick(r, it, "continue") } } ?: chosen
            main.post {
                building = false
                if (isFinishing || m == null) return@post
                val look = m.look + "|" + (pick?.folder?.game?.id ?: "") + (pick?.reason == "continue") + "|" + (pick?.folder?.game?.let { ScoreText.rowLine(it) } ?: "") +
                    "|" + lists.joinToString { it.id + it.name + Lists.isReading(it.id) } + "|" + Recent.all().joinToString { it.url } + "|" + waitingForFirstScores() + "|" + FavTeams.version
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
        val live = LiveGames.sample(m.folders, 8, FeaturedPick.shared.ratings.mapValues { it.value.score }, m.finding, FavTeams.all())
            .filter { it.game.id != pick?.folder?.game?.id }
        if (live.isNotEmpty() || m.redZone != null) {
            section("LIVE GAMES")
            val (scroll, row) = GameTile.row(ctx)
            m.redZone?.let { rz -> row.addView(redZone(rz), tileSize()) }
            live.forEach { gf ->
                val t = GameTile.live(ctx, gf, gf.game.league in m.finding) { Watch.game(ctx, gf, "Picked a live game") }
                warmOnFocus(t, Watch.bestUrl(gf))
                row.addView(t, tileSize())
            }
            addRow(scroll)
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
                val liveNow = f.games.count { it.game.state == "in" }
                t.minimumHeight = Ui.dp(ctx, 104)
                t.addView(Ui.text(ctx, Sports.label(f.league), Ui.Type.TITLE).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                t.addView(Ui.text(ctx, SportsText.sportTileLine(m.taggedCounts[f.league] ?: 0, f), Ui.Type.META, Ui.TEXT2).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, Ui.dp(ctx, 4), 0, 0)
                })
                t.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
                if (liveNow > 0) t.addView(Ui.badge(ctx, "$liveNow live", live = true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(ctx, 10) })
                row.addView(t, LinearLayout.LayoutParams(Ui.dp(ctx, 260), -1).apply { marginEnd = Ui.dp(ctx, 16) })
            }
            addRow(scroll)
        }

        // 24/7 channels (always-on events of any list)
        if (m.alwaysOnCount > 0) {
            if (leagues.isEmpty()) section("LEAGUES")
            val t = Ui.tile(ctx) { startActivity(Intent(ctx, BrowseActivity::class.java).putExtra(BrowseActivity.EXTRA_LEAGUE, BrowseActivity.CHANNELS)) }
            t.tag = "league:247"
            t.minimumHeight = Ui.dp(ctx, 104)
            t.addView(Ui.text(ctx, "24/7", Ui.Type.TITLE))
            t.addView(Ui.text(ctx, SportsText.alwaysOnLine(m.alwaysOnCount), Ui.Type.META, Ui.TEXT2).apply {
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, Ui.dp(ctx, 4), 0, 0)
            })
            val row = leagueRow ?: GameTile.row(ctx).also { addRow(it.first) }.second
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
            t.minimumHeight = Ui.dp(ctx, 88)
            t.addView(Ui.text(ctx, l.name, Ui.Type.BODY).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            t.addView(Ui.text(ctx, Uri.parse(l.url).host?.removePrefix("www.") ?: "", Ui.Type.META, Ui.TEXT3).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, Ui.dp(ctx, 4), 0, 0)
            })
            t.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
            t.addView(Ui.text(ctx, note, Ui.Type.META, if (c != null && c.live > 0) Ui.LIVE_TEXT else Ui.TEXT2).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, Ui.dp(ctx, 8), 0, 0)
            })
            row.addView(t, LinearLayout.LayoutParams(Ui.dp(ctx, 240), -2).apply { marginEnd = Ui.dp(ctx, 16) })
        }
        addRow(scroll)

        // Recent plays
        val recent = Recent.all()
        if (recent.isNotEmpty()) {
            section("RECENT")
            val (rs, rr) = GameTile.row(ctx)
            recent.forEach { p ->
                val t = Ui.tile(ctx) { Watch.page(ctx, p.url, "Picked a recent play", title = p.title) }
                t.tag = "recent:" + p.url
                t.minimumHeight = Ui.dp(ctx, 88)
                t.addView(Ui.text(ctx, p.title.trim().trimEnd('-', '–', '|', '·').trim(), Ui.Type.BODY).apply {
                    typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                t.addView(Ui.text(ctx, Uri.parse(p.url).host?.removePrefix("www.") ?: "", Ui.Type.META, Ui.TEXT3).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, Ui.dp(ctx, 4), 0, 0)
                })
                t.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
                t.addView(Ui.text(ctx, "▶  Play again · " + com.streamlink.core.ListText.ago(p.at, System.currentTimeMillis()), Ui.Type.META, Ui.TEXT2).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, Ui.dp(ctx, 8), 0, 0)
                })
                rr.addView(t, LinearLayout.LayoutParams(Ui.dp(ctx, 240), -2).apply { marginEnd = Ui.dp(ctx, 16) })
            }
            addRow(rs)
        }

        val target = keep?.let { findTag(body, it) } ?: if (send.visibility != View.VISIBLE && currentFocus == null) firstFocusable(body) else null
        target?.requestFocus()
    }

    /**
     * The featured card, as in Sports (user, 2026-12-16: "looking more similar to how it previously was"): the sport's
     * photo fills the card behind the text, placed by its focus point, with a dark fade from the left edge; LIVE,
     * league and network, the clock (with the flame when heating up), both teams with logo and big score, and a round
     * Watch button that holds the focus.
     */
    private fun featured(pick: FeaturedPick.Pick): View {
        val ctx = this
        val gf = pick.folder
        val g = gf.game
        val h = Ui.dp(ctx, FEAT_H)
        val card = android.widget.FrameLayout(ctx).apply {
            background = GradientDrawable().apply { cornerRadius = Ui.dp(ctx, 16).toFloat(); setColor(Ui.FADE) }
            clipToOutline = true
        }
        val photo = ImageView(ctx).apply { scaleType = ImageView.ScaleType.MATRIX }
        card.addView(photo, android.widget.FrameLayout.LayoutParams(-1, -1))
        val fade = View(ctx)
        card.addView(fade, android.widget.FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 28), Ui.dp(ctx, 22), Ui.dp(ctx, 28), Ui.dp(ctx, 22))
        }
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (g.state == "in") top.addView(Ui.badge(ctx, "LIVE", live = true))
        top.addView(Ui.text(ctx, Sports.label(g.league) + if (g.broadcast.isBlank()) "" else "  ·  ${g.broadcast.trim()}", Ui.Type.META, Ui.TEXT_DIM).apply { maxLines = 1; Ui.onPhoto(this) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 10) })
        val clock = (if (FeaturedPick.heating(pick.rating)) "${FeaturedPick.FLAME} " else "") + (ScoreText.status(g) ?: "")
        top.addView(Ui.text(ctx, clock, Ui.Type.LABEL, if (g.state == "in") Ui.LIVE_TEXT else Ui.TEXT2).apply { maxLines = 1; Ui.onPhoto(this) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 14) })
        col.addView(top)
        val away = g.away.score.toIntOrNull() ?: 0
        val home = g.home.score.toIntOrNull() ?: 0
        fun teamLine(t: com.streamlink.core.TeamSide, leading: Boolean): View = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val img = ImageView(ctx)
            val px = Ui.dp(ctx, 42)
            addView(img, LinearLayout.LayoutParams(px, px))
            Logos.show(img, t.logo, px)
            val c = if (leading) Ui.TEXT else Ui.TEXT_DIM
            addView(Ui.text(ctx, (t.rank?.let { "#$it " } ?: "") + t.shortName.ifBlank { t.displayName }, Ui.Type.TITLE, c).apply {
                textSize = 26f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; Ui.onPhoto(this)
            }, LinearLayout.LayoutParams(Ui.dp(ctx, 340), -2).apply { marginStart = Ui.dp(ctx, 14) })
            if (g.state != "pre") addView(Ui.text(ctx, ScoreText.points(t), Ui.Type.DISPLAY, c).apply { Ui.onPhoto(this) },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 26) })
        }
        col.addView(teamLine(g.away, away >= home), LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 12) })
        col.addView(teamLine(g.home, home >= away), LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 8) })
        col.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        val bottom = Ui.markRow(LinearLayout(ctx)).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val resume = pick.reason == "continue"
        val watch = Ui.pill(ctx, when { gf.streams.isEmpty() -> "Finding streams…"; resume -> "▶  Continue watching"; else -> "▶  Watch" }) {
            Watch.game(ctx, gf, if (resume) "Continued the last game" else "Picked the featured game")
        }
        watch.tag = "featured"
        warmOnFocus(watch, Watch.bestUrl(gf))
        bottom.addView(watch)
        val best = gf.streams.firstOrNull()
        bottom.addView(Ui.text(ctx, (best?.let { "from ${it.listName} · " } ?: "") + SportsText.streamsText(gf.streams.size), Ui.Type.META, Ui.TEXT_DIM).apply { maxLines = 1; Ui.onPhoto(this) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 18) })
        col.addView(bottom)
        card.addView(col, android.widget.FrameLayout.LayoutParams(-1, -1))
        val credit = Ui.text(ctx, "", Ui.Type.META, Ui.TEXT2).apply { textSize = 11f; visibility = View.GONE; alpha = 0.8f }
        card.addView(credit, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = Ui.dp(ctx, 16); bottomMargin = Ui.dp(ctx, 10)
        })
        loadPhoto(g, photo, fade, credit, h)
        return android.widget.FrameLayout(ctx).apply { addView(card, android.widget.FrameLayout.LayoutParams(-1, h)) }
    }

    private fun loadPhoto(g: com.streamlink.core.Game, photo: ImageView, fade: View, credit: TextView, h: Int) {
        val (fw, fd) = SportPhotos.fade(g.league)
        fade.background = Ui.photoFade(fw, fd)
        val w = resources.displayMetrics.widthPixels - Ui.dp(this, 96)
        SportPhotos.cardAspect = w.toFloat() / h
        PhotoCard.load(this, g, photo, credit, w, h)
    }

    private fun redZone(rz: HomeFeed.Entry): View {
        val ctx = this
        val t = Ui.tile(ctx) { Watch.page(ctx, rz.item.url, "Picked RedZone from ${rz.list.name}") }
        t.tag = "redzone"
        warmOnFocus(t, Watch.open(rz.item.url))
        t.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14), Ui.dp(ctx, 16), Ui.dp(ctx, 14))
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.badge(ctx, "Live", live = rz.status == ListStatus.LIVE))
        top.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(Ui.text(ctx, "NFL", Ui.Type.META, Ui.TEXT2))
        t.addView(top)
        t.addView(Ui.text(ctx, "RedZone", Ui.Type.TITLE).apply { setPadding(0, Ui.dp(ctx, 10), 0, 0) })
        t.addView(Ui.text(ctx, "Every game, live", Ui.Type.META, Ui.LIVE_TEXT).apply { setPadding(0, Ui.dp(ctx, 4), 0, 0) })
        t.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        t.addView(Ui.text(ctx, rz.list.name, Ui.Type.META, Ui.TEXT2).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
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
        body.addView(Ui.text(this, label, Ui.Type.SECTION, Ui.TEXT2).apply { setPadding(0, Ui.dp(this@HomeActivity, 28), 0, Ui.dp(this@HomeActivity, 8)) })
    }

    private fun tileSize() = LinearLayout.LayoutParams(Ui.dp(this, 240), Ui.dp(this, 148)).apply { marginEnd = Ui.dp(this@HomeActivity, 16) }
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
        Ui.picker(this, "Options", listOf(
            Ui.Pick.Header("Phone and help"),
            Ui.Pick.Row("Send a link (QR code and pairing code)") { toggleSend(true) },
            Ui.Pick.Row("What happened? (report)") { startActivity(Intent(this, ReportActivity::class.java)) },
            Ui.Pick.Header("App"),
            Ui.Pick.Row(if (UpdateState.phase == UpdateState.Phase.READY) "Install update (build ${UpdateState.build})" else "Check for updates") { onUpdate() },
            Ui.Pick.Row("Head start on focused games: ${if (headStart) "on" else "off"}") {
                Graph.settings.set("head_start", !headStart)
                if (headStart) HeadStart.stop()
            },
            Ui.Pick.Row("Demo games: ${if (demo) "on" else "off"}") { com.streamlink.core.DemoGames.on = !demo; Lists.poke() },
            Ui.Pick.Row("Close StreamLink") { finishAffinity() },
        ))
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
        // Good news ("latest version", "Checking…") is grey and goes away after 5 s; anything to act on stays, in amber.
        val calm = UpdateState.phase == UpdateState.Phase.NONE && (text.startsWith("You have the latest") || text.startsWith("Checking"))
        updateLine.setTextColor(if (calm) Ui.TEXT2 else Ui.WARN)
        main.removeCallbacks(hideUpdateLine)
        if (calm && text.startsWith("You have the latest")) main.postDelayed(hideUpdateLine, 5_000)
        updateButton.text = "Install update"
        // The bar shows the update button only when one is ready; checking lives in Options.
        updateButton.visibility = if (UpdateState.phase == UpdateState.Phase.READY) View.VISIBLE else View.GONE
    }

    private val hideUpdateLine = Runnable { if (UpdateState.phase == UpdateState.Phase.NONE) { UpdateState.message = ""; updateLine.visibility = View.GONE } }

    /** A row of cards: runs to the screen's right edge (the next card peeks in at the edge, not mid-screen), and the
     * last card still ends at the normal margin when scrolled to the end. */
    private fun addRow(scroll: View) {
        val m = Ui.dp(this, SIDE)
        ((scroll as android.view.ViewGroup).getChildAt(0)).let { it.setPaddingRelative(0, it.paddingTop, m, it.paddingBottom) }
        body.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { marginEnd = -m })
    }

    companion object { const val FEAT_H = 224; const val SIDE = 48 }
}

package com.streamlink.next

import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.streamlink.core.GameFolder
import com.streamlink.core.GamePick
import com.streamlink.core.ScoreText
import com.streamlink.core.SportsText
import com.streamlink.core.Sports
import com.streamlink.core.TeamSide
import com.streamlink.core.log.Area
import java.time.ZoneId

/** What the home and Browse work from: the saved lists, what they read, and the games (plus the demo games when on). */
object Feed {
    data class Inputs(val lists: List<com.streamlink.core.SavedList>, val cached: Map<String, com.streamlink.core.CachedList>, val games: List<com.streamlink.core.Game>)

    fun inputs(now: Long = System.currentTimeMillis()): Inputs {
        var lists = Lists.all()
        val cached = lists.mapNotNull { l -> Lists.cached(l.id)?.let { l.id to it } }.toMap().toMutableMap()
        var games = Scores.games()
        if (com.streamlink.core.DemoGames.on) {
            val demo = com.streamlink.core.DemoGames.games(now)
            games = games + demo
            lists = lists + com.streamlink.core.DemoGames.list()
            cached[com.streamlink.core.DemoGames.LIST_ID] = com.streamlink.core.DemoGames.cached(demo, now)
        }
        return Inputs(lists, cached, games)
    }
}

/** The last few things played, newest first (home's Recent row). */
object Recent {
    data class Play(val url: String, val title: String, val at: Long)
    private const val MAX = 4

    fun all(): List<Play> = try {
        val a = org.json.JSONArray(Graph.settings.string("recent", "[]"))
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Play(it.optString("url"), it.optString("title"), it.optLong("at")) } }
            .filter { it.url.isNotEmpty() }
    } catch (_: Exception) { emptyList() }

    fun add(url: String, title: String) {
        if (url.startsWith("https://demo.invalid/")) return
        val next = (listOf(Play(url, title, System.currentTimeMillis())) + all().filter { it.url != url }).take(MAX)
        val a = org.json.JSONArray()
        next.forEach { a.put(org.json.JSONObject().put("url", it.url).put("title", it.title).put("at", it.at)) }
        Graph.settings.set("recent", a.toString())
    }
}

/** Shared pieces for drawing games and starting a watch (home, Browse). */
object Watch {
    /** Plays a page. Rows with no address of their own open their list page for now (replaying the click comes later). */
    fun page(ctx: Context, url: String, why: String, alts: List<Pair<String, String>> = emptyList(), title: String = "") {
        Graph.log(Area.PLAY, why)
        Recent.add(open(url), title.ifBlank { com.streamlink.core.UrlText.host(url) })
        ctx.startActivity(Intent(ctx, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_URL, open(url))
            .putExtra(PlayerActivity.EXTRA_TITLE, title)
            .putExtra(PlayerActivity.EXTRA_ALT_URLS, alts.map { open(it.first) }.toTypedArray())
            .putExtra(PlayerActivity.EXTRA_ALT_LABELS, alts.map { it.second }.toTypedArray()))
    }

    /** The address the player opens. A row with no link of its own (a click on the list page) goes as it is: the finder replays the click. */
    fun open(url: String) = url

    /** Plays the best stream of a game (best-ranked list first); the game's other streams go along as other sites. */
    /** Settings key of the game last played from a game card (for continue watching). */
    const val LAST_GAME = "last_game"

    fun game(ctx: Context, gf: GameFolder, why: String) {
        val s = GamePick.best(gf.streams) ?: return
        Graph.settings.set(LAST_GAME, com.streamlink.core.ContinueWatch.encode(gf.game.id, System.currentTimeMillis()))
        val alts = gf.streams.filter { it !== s }.distinctBy { open(it.item.url) }.filter { open(it.item.url) != open(s.item.url) }
            .map { it.item.url to it.listName }
        page(ctx, s.item.url, "$why: ${SportsText.matchup(gf.game)} from ${s.listName}", alts, SportsText.matchup(gf.game))
    }

    /** The page a game would play (for the head start). */
    fun bestUrl(gf: GameFolder): String? = GamePick.best(gf.streams)?.item?.url?.let { open(it) }
}

object GameTile {
    /**
     * The home's small live card, as in Sports: LIVE badge (+ flame when heating up) and the sport; the two teams with
     * the trailing one dimmed; then the clock and the stream count (or "Finding streams…").
     */
    fun live(ctx: Context, gf: GameFolder, finding: Boolean, onClick: () -> Unit): LinearLayout {
        val g = gf.game
        val t = Ui.tile(ctx, onClick = onClick)
        t.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14), Ui.dp(ctx, 16), Ui.dp(ctx, 14))
        t.contentDescription = SportsText.matchup(g)
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(Ui.badge(ctx, "Live", live = true))
        if (com.streamlink.core.FeaturedPick.heating(com.streamlink.core.FeaturedPick.shared.ratings[g.id]))
            top.addView(Ui.text(ctx, com.streamlink.core.FeaturedPick.FLAME, Ui.Type.BODY), LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 6) })
        top.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(Ui.text(ctx, Sports.label(g.league), Ui.Type.META, Ui.TEXT2).apply { maxLines = 1 })
        t.addView(top)
        val away = g.away.score.toIntOrNull() ?: 0
        val home = g.home.score.toIntOrNull() ?: 0
        fun team(s: TeamSide, leading: Boolean): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val c = if (leading) Ui.TEXT else Ui.TEXT_DIM
            val size = Ui.dp(ctx, 26)
            val img = ImageView(ctx)
            addView(img, LinearLayout.LayoutParams(size, size))
            Logos.show(img, s.logo, size)
            addView(Ui.text(ctx, s.shortName.ifBlank { s.displayName }, Ui.Type.LABEL, c).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; letterSpacing = 0f
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = Ui.dp(ctx, 10) })
            addView(Ui.text(ctx, ScoreText.points(s), Ui.Type.TITLE, c))
        }
        t.addView(team(g.away, away >= home), LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 10) })
        t.addView(team(g.home, home >= away), LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 6) })
        t.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))
        val foot = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        foot.addView(Ui.text(ctx, ScoreText.status(g) ?: "Live", Ui.Type.LABEL, Ui.LIVE_TEXT).apply { maxLines = 1; letterSpacing = 0f },
            LinearLayout.LayoutParams(0, -2, 1f))
        val n = gf.streams.size
        foot.addView(Ui.text(ctx, if (n == 0 && finding) "Finding streams…" else SportsText.streamsText(n), Ui.Type.META,
            if (n == 0) Ui.TEXT2 else Ui.TEXT).apply { maxLines = 1 })
        t.addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 8) })
        t.tag = "game:" + g.id
        return t
    }

    /** One game: logos and score (or kickoff), status, and how many streams. [wide] for the Browse rows. */
    fun build(ctx: Context, gf: GameFolder, wide: Boolean, onClick: () -> Unit): LinearLayout {
        val g = gf.game
        val t = Ui.tile(ctx, vertical = !wide, onClick = onClick)
        val logo = Ui.dp(ctx, if (wide) 36 else 40)
        fun side(s: TeamSide): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val img = ImageView(ctx)
            addView(img, LinearLayout.LayoutParams(logo, logo).apply { marginEnd = Ui.dp(ctx, 12) })
            Logos.show(img, s.logo, logo)
            val rank = s.rank?.let { "#$it " } ?: ""
            addView(Ui.text(ctx, rank + s.shortName.ifBlank { s.displayName }, Ui.Type.BODY).apply { maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
            if (g.state == "in" || g.state == "post") addView(Ui.text(ctx, ScoreText.points(s), Ui.Type.TITLE).apply { setPadding(Ui.dp(ctx, 12), 0, 0, 0) })
        }
        val teams = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        teams.addView(side(g.away))
        teams.addView(side(g.home), LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 6) })
        val status = ScoreText.status(g) ?: SportsText.kickoff(g.startMillis, ZoneId.systemDefault())
        val meta = Ui.text(ctx, status + "  ·  " + SportsText.streamsText(gf.streams.size), Ui.Type.META,
            if (g.state == "in") Ui.LIVE else Ui.TEXT2).apply { maxLines = 1 }
        if (wide) {
            t.gravity = Gravity.CENTER_VERTICAL
            t.addView(teams, LinearLayout.LayoutParams(Ui.dp(ctx, 360), -2))
            t.addView(meta.apply { setPadding(Ui.dp(ctx, 32), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        } else {
            t.addView(Ui.text(ctx, Sports.label(g.league).uppercase(), Ui.Type.LABEL, Ui.TEXT2))
            t.addView(teams, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 8) })
            t.addView(meta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 8) })
        }
        t.tag = "game:" + g.id
        return t
    }

    /** A horizontal row that scrolls, for tiles of a fixed width. */
    fun row(ctx: Context): Pair<View, LinearLayout> {
        val inner = Ui.markRow(LinearLayout(ctx)).apply { orientation = LinearLayout.HORIZONTAL; clipToPadding = false; setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4)) }
        val scroll = android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(inner) }
        return scroll to inner
    }
}

/**
 * The photo behind a game card (home's featured card, a league's side card): the game's city photo (Unsplash, as in
 * Sports) when there is one, else the sport's photo from the phone page; placed by its focus point. [credit] shows the
 * city photo's credit. Decoding runs on Net.executor; a city photo that arrives later is drawn if the card is still up.
 */
object PhotoCard {
    fun load(act: android.app.Activity, g: com.streamlink.core.Game, photo: ImageView, credit: android.widget.TextView?, w: Int, h: Int) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Net.executor.execute {
            val city = try {
                if (CityPhotos.enabled()) CityPhotos.forGame(g, w, h) {
                    main.post { if (!act.isFinishing && !act.isDestroyed && photo.isAttachedToWindow) load(act, g, photo, credit, w, h) }
                } else null
            } catch (_: Throwable) { null }
            val b = city?.bitmap ?: try { SportPhotos.bitmap(g.league, w, h) } catch (_: Throwable) { null }
            val (fx, fy) = if (city != null) city.x to city.y else SportPhotos.focus(g.league)
            main.post {
                if (act.isFinishing || act.isDestroyed) return@post
                photo.setImageBitmap(b)
                credit?.text = city?.credit.orEmpty()
                credit?.visibility = if (city != null && city.credit.isNotBlank()) View.VISIBLE else View.GONE
                if (b == null) return@post
                fun place() {
                    if (photo.width <= 0) return
                    val p = com.streamlink.core.PhotoFrame.place(b.width, b.height, photo.width, photo.height, fx, fy)
                    photo.imageMatrix = android.graphics.Matrix().apply { setScale(p.scale, p.scale); postTranslate(p.dx, p.dy) }
                }
                if (photo.width > 0) place() else photo.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
            }
        }
    }
}

package com.streamlink.next

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.streamlink.core.GameFolders
import com.streamlink.core.GameSections
import com.streamlink.core.ListSections
import com.streamlink.core.ListText
import com.streamlink.core.Ranking
import com.streamlink.core.SportFolders
import com.streamlink.core.Sports
import com.streamlink.core.SportsText
import java.time.ZoneId
import android.view.Gravity
import android.view.KeyEvent
import android.widget.ImageView
import android.widget.TextView
import android.text.TextUtils
import com.streamlink.core.FeaturedPick
import com.streamlink.core.GameFolder
import com.streamlink.core.GamePick
import com.streamlink.core.ScoreStatus
import com.streamlink.core.ScoreText
import com.streamlink.core.TeamSide

/**
 * One league (StreamLink Next "Browse"), laid out as Sports' league page: a header ("Leagues", the sport, All games,
 * and "Re-reads your pages by itself" with when they were read; pressing it or Menu re-reads now); games in Live now /
 * Today / Tomorrow / the day after / Final as mirrored rows (away name + logo, score or kick-off in the middle, logo +
 * home name, stream count); pressing a game plays its best stream. "All games" also shows games no list carries.
 * Below: "Other", events of the league's lists that match no game. On the right, a photo card for the sport's best
 * live game (chosen as on home) or the next game up. The 24/7 screen uses the same page without the side card.
 */
class BrowseActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var league: String
    private lateinit var rows: LinearLayout
    private lateinit var holder: FrameLayout
    private lateinit var title: TextView
    private lateinit var allChip: TextView
    private lateinit var refresh: LinearLayout
    private lateinit var subtitle: TextView
    private lateinit var hint: TextView
    private lateinit var side: FrameLayout
    private lateinit var sidePhoto: ImageView
    private lateinit var sideBadges: LinearLayout
    private lateinit var sideTeams: LinearLayout
    private lateinit var sideWatch: TextView
    private var sideGame: GameFolder? = null
    private var sideShown = ""
    private var sidePhotoKey = ""
    @Volatile private var sideFocused = false
    private var allGames = false
    private var shown = ""
    private val changed: () -> Unit = { build() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        league = intent.getStringExtra(EXTRA_LEAGUE) ?: return finish()
        allGames = Graph.settings.bool("browse_all_games")
        val ctx = this
        holder = FrameLayout(ctx)
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 42), Ui.dp(ctx, 30), Ui.dp(ctx, 42), Ui.dp(ctx, 22))
        }
        // Header: "Leagues" over the sport's name; All games; the re-read box at the right.
        val top = Ui.markRow(LinearLayout(ctx)).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        val titles = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(Ui.text(ctx, if (league == CHANNELS) "Your lists" else "Leagues", Ui.Type.META, Ui.TEXT3))
        title = Ui.text(ctx, if (league == CHANNELS) "24/7 channels" else Sports.label(league).ifEmpty { league }, Ui.Type.DISPLAY).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, Ui.dp(ctx, 3), 0, 0)
        }
        titles.addView(title)
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        allChip = Ui.button(ctx, SportsText.allGamesChip(allGames)) {
            allGames = !allGames
            Graph.settings.set("browse_all_games", allGames)
            allChip.text = SportsText.allGamesChip(allGames)
            shown = ""
            build()
        }.apply { tag = "allgames"; visibility = if (league == CHANNELS) View.GONE else View.VISIBLE }
        top.addView(allChip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = Ui.dp(ctx, 14) })
        refresh = Ui.tile(ctx) { refreshNow() }.apply {
            gravity = Gravity.END
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 6), Ui.dp(ctx, 12), Ui.dp(ctx, 6))
            tag = "refresh"
        }
        refresh.addView(Ui.text(ctx, "↻  Re-reads your pages by itself", Ui.Type.META, Ui.TEXT2).apply { gravity = Gravity.END })
        subtitle = Ui.text(ctx, "", Ui.Type.META, Ui.TEXT3).apply { gravity = Gravity.END; textSize = 12f }
        refresh.addView(subtitle)
        top.addView(refresh)
        content.addView(top)
        // Body: the rows on the left, the side card on the right.
        val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(Ui.dp(ctx, 3), Ui.dp(ctx, 3), Ui.dp(ctx, 3), Ui.dp(ctx, 3)) }
        rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        rows.addView(Ui.text(ctx, "Loading games…", Ui.Type.BODY, Ui.TEXT3).apply { setPadding(0, Ui.dp(ctx, 10), 0, Ui.dp(ctx, 6)) })
        scroll.addView(rows, FrameLayout.LayoutParams(-1, -2))
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        body.addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
        buildSide()
        body.addView(side, LinearLayout.LayoutParams(Ui.dp(ctx, SIDE_W), -2).apply { marginStart = Ui.dp(ctx, 20); topMargin = Ui.dp(ctx, 3) })
        content.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = Ui.dp(ctx, 14) })
        hint = Ui.text(ctx, "OK  Play best stream   ·   Menu  Refresh now", Ui.Type.META, Ui.TEXT3).apply { textSize = 12f; setPadding(0, Ui.dp(ctx, 10), 0, 0) }
        content.addView(hint)
        setContentView(FrameLayout(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(holder, FrameLayout.LayoutParams(-1, -1))
            addView(content, FrameLayout.LayoutParams(-1, -1))
        })
    }

    override fun onResume() {
        super.onResume()
        Graph.mode = Mode.Idle
        Lists.onChange(changed)
        Scores.onChange(changed)
        Lists.refreshStale()
        Lists.attach(holder, Lists.all().filter { league == CHANNELS || it.has(league) }.map { it.id }.toSet())
        build()
        main.postDelayed(object : Runnable { override fun run() { build(); main.postDelayed(this, 30_000) } }, 30_000)
    }

    override fun onPause() {
        super.onPause()
        Lists.offChange(changed)
        Scores.offChange(changed)
        Lists.detach(holder)
        HeadStart.stop()
        main.removeCallbacksAndMessages(null)
    }

    private fun build() {
        val inputs = Feed.inputs()
        val lists = inputs.lists
        val pairs = lists.map { l -> l to (inputs.cached[l.id]?.result?.items ?: emptyList()) }
        val games = inputs.games
        updateHeader()
        if (league == CHANNELS) {
            val ch = com.streamlink.core.AlwaysOn.collect(pairs, System.currentTimeMillis(), Ranking.order(lists))
            return drawChannels(ch)
        }
        val favs = FavTeams.all()
        val focused = sideFocused
        Net.executor.execute {
            val now = System.currentTimeMillis()
            val f = try { GameFolders.build(league, games, pairs, now, ZoneId.systemDefault(), Ranking.order(lists)) } catch (_: Exception) { null }
            // The side card: the sport's best live game, chosen as on home (its own stickiness), else the next game up.
            val live = f?.let { try { FeaturedPick.choose(listOf(it), now, focused, sideState(league), favs = favs)?.folder } catch (_: Exception) { null } }
            val sideGf = live ?: f?.let { GamePick.nextUp(it.games, now, SIDE_AHEAD_MS) }
            main.post { if (f != null && !isFinishing) { draw(f, lists.count { it.has(league) }); drawSide(sideGf, live != null) } }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (Ui.keepInRow(this, event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) { refreshNow(); return true }
        return super.onKeyDown(keyCode, event)
    }

    /** Re-reads every list tagged with this sport now (all lists on the 24/7 page). */
    private fun refreshNow() {
        val ls = Lists.all().filter { league == CHANNELS || it.has(league) }
        Graph.log(com.streamlink.core.log.Area.LIST, "Viewer asked to re-read ${ls.size} list(s) now")
        ls.forEach { Lists.read(it.id, force = true) }
        updateHeader()
    }

    private fun updateHeader() {
        val now = System.currentTimeMillis()
        val tagged = Lists.all().filter { league == CHANNELS || it.has(league) }
        val oldest = tagged.map { Lists.cached(it.id)?.readAt ?: 0L }.minOrNull()
        val ago = when {
            tagged.isEmpty() -> "no pages tagged"
            oldest == null || oldest <= 0L -> "not read yet"
            else -> "updated ${ListText.ago(oldest, now)}"
        }
        val busy = tagged.count { Lists.isReading(it.id) }
        subtitle.text = if (busy > 0) "Reading pages… $busy left  ($ago)" else ago.replaceFirstChar { it.uppercase() }
    }

    private fun draw(f: SportFolders, tagged: Int) {
        val ctx = this
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val sections = GameSections.group(f, now, zone, withStreamsOnly = !allGames)
        val look = allGames.toString() + sections.joinToString { s -> s.key + s.games.joinToString { it.game.id + it.game.shortDetail + it.game.home.score + it.game.away.score + it.streams.size + hot(it, now) } } + f.other.size
        if (look == shown) return
        shown = look
        val keep = (currentFocus?.takeIf { it.parent === rows })?.tag as? String
        rows.removeAllViews()
        var first = true
        fun label(text: String, color: Int) {
            rows.addView(Ui.text(ctx, text, Ui.Type.SECTION, color), LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = Ui.dp(ctx, if (first) 4 else 22); bottomMargin = Ui.dp(ctx, 8)
            })
            first = false
        }
        if (sections.isEmpty()) {
            rows.addView(Ui.text(ctx, SportsText.emptyMessage(league, tagged, f, !allGames), Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 10), 0, Ui.dp(ctx, 6)) })
            first = false
        }
        for (s in sections) {
            label(s.label, if (s.key == "live") Ui.LIVE_TEXT else Ui.TEXT2)
            s.games.forEach { gf -> rows.addView(gameRow(gf, zone, now), rowParams()) }
        }
        if (f.other.isNotEmpty()) {
            label("Other", Ui.TEXT2)
            f.other.forEach { st ->
                val t = Ui.tile(ctx, vertical = true) { Watch.page(ctx, st.item.url, "Picked an event from ${st.listName}", title = ListText.displayTitle(st.item)) }
                t.tag = "other:" + st.item.url
                t.addView(Ui.text(ctx, ListText.displayTitle(st.item), Ui.Type.BODY).apply { maxLines = 1 })
                t.addView(Ui.text(ctx, (ListSections.meta(st.item, now).ifEmpty { "" } + "  ·  " + st.listName).trim(' ', '·'), Ui.Type.META, Ui.TEXT2).apply { maxLines = 1 })
                rows.addView(t, rowParams())
            }
        }
        val target = keep?.let { k -> all(rows).firstOrNull { it.tag == k } }
            ?: if (currentFocus == null || keep != null) all(rows).firstOrNull() ?: allChip else null
        target?.requestFocus()
    }

    private fun rowParams() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@BrowseActivity, 10) }

    private fun hot(gf: GameFolder, now: Long): Boolean =
        gf.streams.isNotEmpty() && gf.game.state == "in" && FeaturedPick.heating(FeaturedPick.shared.rateNow(gf, now))

    /** Sports' game row: "Away [logo]  21 – 17  [logo] Home", records under the names, stream count at the right. */
    private fun gameRow(gf: GameFolder, zone: ZoneId, now: Long): View {
        val ctx = this
        val g = gf.game
        val started = g.state == "in" || g.state == "post"
        val row = Ui.tile(ctx, vertical = false) {
            if (gf.streams.isEmpty()) android.widget.Toast.makeText(ctx, "None of your lists has this game yet", android.widget.Toast.LENGTH_SHORT).show()
            else Watch.game(ctx, gf, "Picked a game in ${Sports.label(league)}")
        }.apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 12), Ui.dp(ctx, 18), Ui.dp(ctx, 12))
            tag = "g:" + g.id
            contentDescription = SportsText.matchup(g)
        }
        if (gf.streams.isNotEmpty() && g.state != "post") row.setOnFocusChangeListener { _, has -> if (has) HeadStart.focused(holder, Watch.bestUrl(gf)) }
        fun team(t: TeamSide, mirrored: Boolean): LinearLayout {
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or if (mirrored) Gravity.END else Gravity.START }
            val align = if (mirrored) Gravity.END else Gravity.START
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = align }
            col.addView(Ui.text(ctx, (t.rank?.let { "#$it " } ?: "") + t.shortName.ifBlank { t.displayName }, Ui.Type.LABEL).apply {
                textSize = 16f; letterSpacing = 0f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = align
            })
            if (t.record.isNotBlank()) col.addView(Ui.text(ctx, t.record, Ui.Type.META, Ui.TEXT2).apply { textSize = 12f; setPadding(0, Ui.dp(ctx, 2), 0, 0); gravity = align })
            val size = Ui.dp(ctx, 32)
            val logo = ImageView(ctx)
            Logos.show(logo, t.logo, size)
            if (mirrored) {
                box.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(ctx, 12) })
                box.addView(logo, LinearLayout.LayoutParams(size, size).apply { marginEnd = Ui.dp(ctx, 16) })
            } else {
                box.addView(logo, LinearLayout.LayoutParams(size, size).apply { marginStart = Ui.dp(ctx, 16) })
                box.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = Ui.dp(ctx, 12) })
            }
            return box
        }
        // A spacer as wide as the stream count keeps the middle in the middle of the row.
        row.addView(View(ctx), LinearLayout.LayoutParams(Ui.dp(ctx, CHIP_W), 1))
        row.addView(team(g.away, mirrored = true), LinearLayout.LayoutParams(0, -2, 1f))
        val mid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        if (started && ScoreStatus.cancelLabel(g) == null) {
            mid.addView(Ui.text(ctx, "${ScoreText.points(g.away)} – ${ScoreText.points(g.home)}", Ui.Type.TITLE).apply { textSize = 22f; gravity = Gravity.CENTER_HORIZONTAL })
            mid.addView(Ui.text(ctx, (if (hot(gf, now)) "${FeaturedPick.FLAME} " else "") + (ScoreText.status(g) ?: ""), if (g.state == "in") Ui.Type.LABEL else Ui.Type.META,
                if (g.state == "in") Ui.LIVE_TEXT else Ui.TEXT2).apply { textSize = 12f; letterSpacing = 0f; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, Ui.dp(ctx, 3), 0, 0) })
        } else {
            mid.addView(Ui.badge(ctx, ScoreStatus.cancelLabel(g) ?: SportsText.kickoff(g.startMillis, zone), live = false), LinearLayout.LayoutParams(-1, -2))
        }
        row.addView(mid, LinearLayout.LayoutParams(Ui.dp(ctx, 140), -2))
        row.addView(team(g.home, mirrored = false), LinearLayout.LayoutParams(0, -2, 1f))
        val chip = LinearLayout(ctx).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        chip.addView(Ui.streamChip(ctx, gf.streams.size))
        row.addView(chip, LinearLayout.LayoutParams(Ui.dp(ctx, CHIP_W), -2))
        return row
    }

    // ---- the side card: photo, LIVE + clock (or NEXT UP + kick-off), both teams, Watch ----

    private fun buildSide() {
        val ctx = this
        side = FrameLayout(ctx).apply {
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = Ui.dp(ctx, 16).toFloat(); setColor(Ui.FADE) }
            clipToOutline = true
            minimumHeight = Ui.dp(ctx, SIDE_H)
            visibility = View.GONE
        }
        sidePhoto = ImageView(ctx).apply { scaleType = ImageView.ScaleType.MATRIX; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        side.addView(sidePhoto, FrameLayout.LayoutParams(-1, -1))
        side.addView(View(ctx).apply { background = Ui.photoFadeUp() }, FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; val p = Ui.dp(ctx, 18); setPadding(p, p, p, p) }
        sideBadges = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        col.addView(sideBadges)
        sideTeams = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(sideTeams, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 12) })
        sideWatch = Ui.pill(ctx, "▶  Watch") { sideGame?.let { gf ->
            if (gf.streams.isEmpty()) android.widget.Toast.makeText(ctx, "None of your lists has this game yet", android.widget.Toast.LENGTH_SHORT).show()
            else Watch.game(ctx, gf, "Picked ${Sports.label(league)}'s side card")
        } }.apply {
            tag = "side"
            setOnFocusChangeListener { _, has -> sideFocused = has; if (has) sideGame?.let { HeadStart.focused(holder, Watch.bestUrl(it)) } }
        }
        col.addView(sideWatch, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(ctx, 18) })
        side.addView(col, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    private fun drawSide(gf: GameFolder?, live: Boolean) {
        if (gf == null) {
            val had = sideWatch.hasFocus()
            side.visibility = View.GONE
            sideGame = null; sideShown = ""
            if (had) (all(rows).firstOrNull() ?: allChip).requestFocus()
            return
        }
        val g = gf.game
        val zone = ZoneId.systemDefault()
        val photoKey = g.id + "|" + CityPhotos.version.get() + "|" + SportPhotos.version.get()
        val look = photoKey + live + g.state + g.away.score + g.home.score + (ScoreText.status(g) ?: "") + gf.streams.size
        sideGame = gf
        side.visibility = View.VISIBLE
        if (look == sideShown) return
        sideShown = look
        val ctx = this
        sideBadges.removeAllViews()
        if (live) {
            sideBadges.addView(Ui.badge(ctx, "Live", live = true))
            val hot = FeaturedPick.heating(sideState(league).ratings[g.id])
            sideBadges.addView(Ui.text(ctx, (if (hot) "${FeaturedPick.FLAME} " else "") + (ScoreText.status(g) ?: ""), Ui.Type.LABEL, Ui.LIVE_TEXT).apply { letterSpacing = 0f; maxLines = 1 },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 10) })
        } else {
            sideBadges.addView(Ui.text(ctx, "NEXT UP", Ui.Type.SECTION, Ui.TEXT2))
            sideBadges.addView(Ui.text(ctx, SportsText.kickoff(g.startMillis, zone), Ui.Type.LABEL).apply { letterSpacing = 0f; maxLines = 1 },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 10) })
        }
        sideTeams.removeAllViews()
        val away = g.away.score.toIntOrNull() ?: 0
        val home = g.home.score.toIntOrNull() ?: 0
        sideTeams.addView(sideTeam(g.away, !live || away >= home, live))
        sideTeams.addView(sideTeam(g.home, !live || home >= away, live), LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(ctx, 8) })
        sideWatch.text = if (gf.streams.isEmpty()) "No streams yet" else "▶  Watch"
        sideWatch.contentDescription = "Watch ${SportsText.matchup(g)}"
        if (photoKey != sidePhotoKey) { sidePhotoKey = photoKey; PhotoCard.load(this, g, sidePhoto, null, Ui.dp(ctx, SIDE_W), Ui.dp(ctx, SIDE_H)) }
    }

    /** Logo, name, and the score just after the name. */
    private fun sideTeam(t: TeamSide, leading: Boolean, showScore: Boolean): View {
        val ctx = this
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val size = Ui.dp(ctx, 28)
        val logo = ImageView(ctx)
        Logos.show(logo, t.logo, size)
        row.addView(logo, LinearLayout.LayoutParams(size, size))
        val c = if (leading) Ui.TEXT else Ui.TEXT_DIM
        row.addView(Ui.text(ctx, t.shortName.ifBlank { t.displayName }, Ui.Type.LABEL, c).apply { textSize = 18f; letterSpacing = 0f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = Ui.dp(ctx, 10) })
        if (showScore) row.addView(Ui.text(ctx, ScoreText.points(t), Ui.Type.TITLE, c), LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 12) })
        return row
    }

    /** The 24/7 screen: every always-on channel of any list, best-ranked list first. */
    private fun drawChannels(ch: List<com.streamlink.core.GameStream>) {
        val ctx = this
        val look = ch.joinToString { it.item.url }
        if (look == shown) return
        shown = look
        val keep = currentFocus?.tag as? String
        rows.removeAllViews()
        hint.text = "OK  Play   ·   Menu  Refresh now"
        if (ch.isEmpty()) rows.addView(Ui.text(ctx, "None of your lists has an always-on channel right now.", Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 24), 0, 0) })
        ch.forEach { st ->
            val t = Ui.tile(ctx) { Watch.page(ctx, st.item.url, "Picked a 24/7 channel from ${st.listName}", title = ListText.displayTitle(st.item)) }
            t.tag = "ch:" + st.item.url
            t.addView(Ui.text(ctx, ListText.displayTitle(st.item), Ui.Type.BODY).apply { maxLines = 1 })
            t.addView(Ui.text(ctx, st.listName, Ui.Type.META, Ui.TEXT2).apply { maxLines = 1 })
            t.setOnFocusChangeListener { _, has -> if (has) HeadStart.focused(holder, Watch.open(st.item.url)) }
            rows.addView(t, rowParams())
        }
        (keep?.let { k -> all(rows).firstOrNull { it.tag == k } } ?: all(rows).firstOrNull())?.requestFocus()
    }

    private fun all(v: View): List<View> {
        val out = ArrayList<View>()
        fun walk(x: View) {
            if (x.isFocusable && x.tag != null) out += x
            if (x is android.view.ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i))
        }
        walk(v)
        return out
    }

    companion object {
        const val EXTRA_LEAGUE = "league"
        const val CHANNELS = "247"
        private const val CHIP_W = 56
        private const val SIDE_W = 300
        private const val SIDE_H = 300
        /** Next up looks a week ahead (as in Sports: Sunday's games show on Friday night). */
        private const val SIDE_AHEAD_MS = 7 * 24 * 3600_000L
        /** Each sport's side card keeps its own pick and stickiness while the app runs. */
        private val sideStates = HashMap<String, FeaturedPick.State>()
        @Synchronized private fun sideState(league: String) = sideStates.getOrPut(league) { FeaturedPick.State() }
    }
}

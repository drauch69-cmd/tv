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

/**
 * One league (StreamLink Next "Browse"): its games in Live now / Today / Tomorrow / the day after / Final, each with
 * the number of streams your lists have for it; pressing a game plays its best stream. "All games" also shows games
 * no list carries. Below: "Other", events of the league's lists that match no game.
 */
class BrowseActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var league: String
    private lateinit var col: LinearLayout
    private lateinit var holder: FrameLayout
    private var allGames = false
    private var shown = ""
    private val changed: () -> Unit = { build() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        league = intent.getStringExtra(EXTRA_LEAGUE) ?: return finish()
        allGames = Graph.settings.bool("browse_all_games")
        val ctx = this
        holder = FrameLayout(ctx)
        col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 48)
            setPadding(p, Ui.dp(ctx, 32), p, p)
        }
        setContentView(FrameLayout(ctx).apply {
            setBackgroundColor(Ui.BG)
            addView(holder, FrameLayout.LayoutParams(-1, -1))
            addView(ScrollView(ctx).apply { addView(col) }, FrameLayout.LayoutParams(-1, -1))
        })
    }

    override fun onResume() {
        super.onResume()
        Graph.mode = Mode.Idle
        Lists.onChange(changed)
        Scores.onChange(changed)
        Lists.attach(holder)
        Lists.refreshStale()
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
        if (league == CHANNELS) {
            val ch = com.streamlink.core.AlwaysOn.collect(pairs, System.currentTimeMillis(), Ranking.order(lists))
            return drawChannels(ch)
        }
        Net.executor.execute {
            val now = System.currentTimeMillis()
            val f = try { GameFolders.build(league, games, pairs, now, ZoneId.systemDefault(), Ranking.order(lists)) } catch (_: Exception) { null }
            main.post { if (f != null && !isFinishing) draw(f, lists.count { it.has(league) }) }
        }
    }

    private fun draw(f: SportFolders, tagged: Int) {
        val ctx = this
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val sections = GameSections.group(f, now, zone, withStreamsOnly = !allGames)
        val look = allGames.toString() + sections.joinToString { s -> s.key + s.games.joinToString { it.game.id + it.game.shortDetail + it.game.home.score + it.game.away.score + it.streams.size } } + f.other.size
        if (look == shown) return
        shown = look
        val keep = currentFocus?.tag as? String
        col.removeAllViews()
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(ctx, Sports.label(league).ifEmpty { league }, Ui.Type.DISPLAY), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(Ui.button(ctx, SportsText.allGamesChip(allGames)) {
            allGames = !allGames
            Graph.settings.set("browse_all_games", allGames)
            shown = ""
            build()
        }.apply { tag = "allgames" })
        col.addView(head)
        if (sections.isEmpty()) {
            col.addView(Ui.text(ctx, SportsText.emptyMessage(league, tagged, f, !allGames), Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 24), 0, 0) })
        }
        for (s in sections) {
            col.addView(Ui.text(ctx, s.label.uppercase(), Ui.Type.LABEL, if (s.key == "live") Ui.LIVE else Ui.TEXT2).apply {
                setPadding(0, Ui.dp(ctx, 28), 0, Ui.dp(ctx, 8))
            })
            s.games.forEach { gf ->
                val t = GameTile.build(ctx, gf, wide = true) {
                    if (gf.streams.isEmpty()) android.widget.Toast.makeText(ctx, "None of your lists has this game yet", android.widget.Toast.LENGTH_SHORT).show()
                    else Watch.game(ctx, gf, "Picked a game in ${Sports.label(league)}")
                }
                if (gf.streams.isNotEmpty() && gf.game.state != "post") t.setOnFocusChangeListener { _, has -> if (has) HeadStart.focused(holder, Watch.bestUrl(gf)) }
                col.addView(t, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(ctx, 8) })
            }
        }
        if (f.other.isNotEmpty()) {
            col.addView(Ui.text(ctx, "OTHER", Ui.Type.LABEL, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 28), 0, Ui.dp(ctx, 8)) })
            f.other.forEach { st ->
                val t = Ui.tile(ctx, vertical = true) { Watch.page(ctx, st.item.url, "Picked an event from ${st.listName}", title = ListText.displayTitle(st.item)) }
                t.tag = "other:" + st.item.url
                t.addView(Ui.text(ctx, ListText.displayTitle(st.item), Ui.Type.BODY).apply { maxLines = 1 })
                t.addView(Ui.text(ctx, (ListSections.meta(st.item, now).ifEmpty { "" } + "  ·  " + st.listName).trim(' ', '·'), Ui.Type.META, Ui.TEXT2).apply { maxLines = 1 })
                col.addView(t, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(ctx, 8) })
            }
        }
        val target = keep?.let { k -> all(col).firstOrNull { it.tag == k } } ?: all(col).firstOrNull { it.tag != "allgames" } ?: all(col).firstOrNull()
        target?.requestFocus()
    }

    /** The 24/7 screen: every always-on channel of any list, best-ranked list first. */
    private fun drawChannels(ch: List<com.streamlink.core.GameStream>) {
        val ctx = this
        val look = ch.joinToString { it.item.url }
        if (look == shown) return
        shown = look
        val keep = currentFocus?.tag as? String
        col.removeAllViews()
        col.addView(Ui.text(ctx, "24/7 channels", Ui.Type.DISPLAY))
        if (ch.isEmpty()) col.addView(Ui.text(ctx, "None of your lists has an always-on channel right now.", Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 24), 0, 0) })
        ch.forEach { st ->
            val t = Ui.tile(ctx) { Watch.page(ctx, st.item.url, "Picked a 24/7 channel from ${st.listName}", title = ListText.displayTitle(st.item)) }
            t.tag = "ch:" + st.item.url
            t.addView(Ui.text(ctx, ListText.displayTitle(st.item), Ui.Type.BODY).apply { maxLines = 1 })
            t.addView(Ui.text(ctx, st.listName, Ui.Type.META, Ui.TEXT2).apply { maxLines = 1 })
            t.setOnFocusChangeListener { _, has -> if (has) HeadStart.focused(holder, Watch.open(st.item.url)) }
            col.addView(t, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(ctx, 8) })
        }
        (keep?.let { k -> all(col).firstOrNull { it.tag == k } } ?: all(col).firstOrNull())?.requestFocus()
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
    }
}

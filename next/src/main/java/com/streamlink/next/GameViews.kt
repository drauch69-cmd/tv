package com.streamlink.next

import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.streamlink.core.ClickRef
import com.streamlink.core.GameFolder
import com.streamlink.core.GamePick
import com.streamlink.core.ScoreText
import com.streamlink.core.SportsText
import com.streamlink.core.Sports
import com.streamlink.core.TeamSide
import com.streamlink.core.log.Area
import java.time.ZoneId

/** Shared pieces for drawing games and starting a watch (home, Browse). */
object Watch {
    /** Plays a page. Rows with no address of their own open their list page for now (replaying the click comes later). */
    fun page(ctx: Context, url: String, why: String, alts: List<Pair<String, String>> = emptyList()) {
        Graph.log(Area.PLAY, why)
        ctx.startActivity(Intent(ctx, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_URL, open(url))
            .putExtra(PlayerActivity.EXTRA_ALT_URLS, alts.map { open(it.first) }.toTypedArray())
            .putExtra(PlayerActivity.EXTRA_ALT_LABELS, alts.map { it.second }.toTypedArray()))
    }

    fun open(url: String) = if (ClickRef.isClickUrl(url)) ClickRef.pagePart(url) else url

    /** Plays the best stream of a game (best-ranked list first); the game's other streams go along as other sites. */
    fun game(ctx: Context, gf: GameFolder, why: String) {
        val s = GamePick.best(gf.streams) ?: return
        val alts = gf.streams.filter { it !== s }.distinctBy { open(it.item.url) }.filter { open(it.item.url) != open(s.item.url) }
            .map { it.item.url to it.listName }
        page(ctx, s.item.url, "$why: ${SportsText.matchup(gf.game)} from ${s.listName}", alts)
    }

    /** The page a game would play (for the head start). */
    fun bestUrl(gf: GameFolder): String? = GamePick.best(gf.streams)?.item?.url?.let { open(it) }
}

object GameTile {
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
        val inner = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; clipToPadding = false; setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4)) }
        val scroll = android.widget.HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(inner) }
        return scroll to inner
    }
}

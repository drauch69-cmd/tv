package com.streamlink.next

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.streamlink.core.ClickRef
import com.streamlink.core.ListItem
import com.streamlink.core.ListSections
import com.streamlink.core.ListStatus
import com.streamlink.core.ListText

/**
 * One saved list (StreamLink Next, Phase 2 first slice): its events in Live now / Starting soon / Later / No time
 * given / Maybe ended, from the last read; a fresh read runs in the background and the screen redraws when it lands.
 * Pressing an event plays it.
 */
class ListActivity : Activity() {
    private lateinit var id: String
    private lateinit var col: LinearLayout
    private lateinit var holder: FrameLayout
    private lateinit var scroll: ScrollView
    private var focusedUrl: String? = null
    private val redraw: () -> Unit = { draw() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getStringExtra(EXTRA_ID) ?: return finish()
        val ctx = this
        val root = FrameLayout(ctx).apply { setBackgroundColor(Ui.BG) }
        holder = FrameLayout(ctx)
        root.addView(holder, FrameLayout.LayoutParams(-1, -1))
        col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 48)
            setPadding(p, Ui.dp(ctx, 32), p, p)
        }
        scroll = ScrollView(ctx).apply { addView(col) }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        Graph.mode = Mode.Idle
        Lists.onChange(redraw)
        Scores.onChange(redraw)
        Lists.attach(holder)
        Lists.read(id)
        draw()
    }

    override fun onPause() {
        super.onPause()
        Lists.offChange(redraw)
        Scores.offChange(redraw)
        Lists.detach(holder)
    }

    private fun draw() {
        val ctx = this
        val list = Lists.get(id) ?: return finish()
        val c = Lists.cached(id)
        val now = System.currentTimeMillis()
        focusedUrl = (currentFocus?.tag as? String) ?: focusedUrl
        col.removeAllViews()
        col.addView(Ui.text(ctx, list.name, Ui.Type.DISPLAY))
        val state = when {
            Lists.isReading(id) && c == null -> "Reading the list…"
            Lists.isReading(id) -> "Updated ${ListText.ago(c!!.readAt, now)} · updating…"
            c == null -> "Not read yet"
            c.result.error != null && !c.result.noEvents -> "Couldn't read it: ${c.result.error}"
            else -> "Updated ${ListText.ago(c.readAt, now)}"
        }
        col.addView(Ui.text(ctx, state, Ui.Type.META, Ui.TEXT2))
        val items = c?.result?.items.orEmpty()
        if (items.isEmpty()) {
            if (c != null && !Lists.isReading(id)) col.addView(Ui.text(ctx, "Nothing on this list right now.", Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 24), 0, 0) })
            col.addView(Ui.button(ctx, "Read again") { Lists.read(id, force = true) }.apply { tag = "again" }, wrap().apply { topMargin = Ui.dp(ctx, 24) })
            restoreFocus()
            return
        }
        val games = Scores.games()
        for (section in ListSections.group(ListStatus.sorted(items, now, games), now, games)) {
            col.addView(Ui.text(ctx, section.label, Ui.Type.LABEL, if (section.status == ListStatus.LIVE) Ui.LIVE else Ui.TEXT2).apply {
                setPadding(0, Ui.dp(ctx, 28), 0, Ui.dp(ctx, 8))
            })
            // An event whose stream was offline in the last 15 min goes to the end of its section.
            section.items.sortedBy { isOffline(it) }.forEach { col.addView(row(it, now, games), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(ctx, 8) }) }
        }
        restoreFocus()
    }

    private fun row(item: ListItem, now: Long, games: List<com.streamlink.core.Game>): View {
        val ctx = this
        val r = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            tag = item.url
            val p = Ui.dp(ctx, 16)
            setPadding(Ui.dp(ctx, 20), p, Ui.dp(ctx, 20), p)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(Ui.SURFACE_HI, Ui.ACCENT))
                addState(intArrayOf(), shape(Ui.SURFACE, null))
            }
            setOnClickListener { play(item) }
        }
        val words = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        words.addView(Ui.text(ctx, ListText.displayTitle(item), Ui.Type.BODY).apply { maxLines = 2 })
        ListSections.meta(item, now, games = games).takeIf { it.isNotEmpty() }?.let { words.addView(Ui.text(ctx, it, Ui.Type.META, Ui.TEXT2).apply { maxLines = 1 }) }
        r.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        val b = ListSections.badge(item, now, games)
        val off = isOffline(item)
        r.addView(Ui.text(ctx, if (off) "Offline" else b.text, Ui.Type.LABEL, if (b.live && !off) Ui.LIVE else Ui.TEXT2).apply { setPadding(Ui.dp(ctx, 16), 0, 0, 0) })
        return r
    }

    private fun isOffline(item: ListItem) = Graph.facts.get(Facts.OFFLINE, item.url) != null

    private fun shape(fill: Int, ring: Int?) = GradientDrawable().apply {
        cornerRadius = Ui.dp(this@ListActivity, 12).toFloat()
        setColor(fill)
        if (ring != null) setStroke(Ui.dp(this@ListActivity, 3), ring)
    }

    private fun restoreFocus() {
        val want = focusedUrl
        val target = (0 until col.childCount).map { col.getChildAt(it) }.firstOrNull { it.isFocusable && (want == null || it.tag == want) }
            ?: (0 until col.childCount).map { col.getChildAt(it) }.firstOrNull { it.isFocusable }
        target?.requestFocus()
    }

    private fun play(item: ListItem) {
        // A row with no address of its own: open its list page for now (replaying the click comes later).
        val url = if (ClickRef.isClickUrl(item.url)) ClickRef.pagePart(item.url) else item.url
        Graph.log(com.streamlink.core.log.Area.PLAY, "Picked an event from a list")
        Recent.add(url, ListText.displayTitle(item))
        startActivity(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_URL, url))
    }

    private fun wrap() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)

    companion object { const val EXTRA_ID = "id" }
}

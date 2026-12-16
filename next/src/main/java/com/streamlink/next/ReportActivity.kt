package com.streamlink.next

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import com.streamlink.core.log.Redact

/**
 * "What happened?" on the TV: the report of the last play, addresses replaced. The phone page's "Copy for Claude"
 * gives the same text to paste.
 */
class ReportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = this
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            val p = Ui.dp(ctx, 48)
            setPadding(p, Ui.dp(ctx, 32), p, p)
        }
        col.addView(Ui.text(ctx, "What happened?", Ui.Type.TITLE))
        col.addView(Ui.text(ctx, "To share this: on your phone page press \"Copy for Claude\", then paste it to Claude.", Ui.Type.META, Ui.TEXT2))
        val text = Ui.text(ctx, Redact.addresses(Graph.report()), Ui.Type.META).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(0, Ui.dp(ctx, 16), 0, 0)
        }
        col.addView(text)
        val scroll = ScrollView(ctx).apply { setBackgroundColor(Ui.BG); isFocusable = true; addView(col) }
        setContentView(scroll)
        scroll.requestFocus()
    }
}

package com.streamlink.next

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The look of StreamLink Next in one place (docs/rebuild/PLAN.md "Look"). Sizes, buttons and panels follow Sports'
 * polished look (user, 2026-12-16: "Sports is extremely polished"): compact untracked button labels, small upper-case
 * section labels, one options panel ([picker]) for every menu. Focus = brighter fill + accent ring drawn on top, never a
 * size change (cheap on the Onn). Screens use these sizes and colours, not their own.
 */
object Ui {
    val BG = Color.parseColor("#0E1116")
    val SURFACE = Color.parseColor("#171B22")
    val SURFACE_HI = Color.parseColor("#1F2632")
    val LINE = Color.parseColor("#2A303A")
    val TEXT = Color.parseColor("#E8EAED")
    val TEXT2 = Color.parseColor("#A3ABB7")
    val ACCENT = Color.parseColor("#4DA3FF")
    val LIVE = Color.parseColor("#D93A40")
    val WARN = Color.parseColor("#FFC66B")
    val OK = Color.parseColor("#8EE3B5")
    /** From Sports' look: the featured card's base, live text, the trailing team, the neutral badge. */
    val FADE = Color.parseColor("#14181E")
    val LIVE_TEXT = Color.parseColor("#FF8A8E")
    val TEXT_DIM = Color.parseColor("#C4CAD3")
    val BADGE = Color.parseColor("#2E3A4D")
    /** Sports' button fill and focused fill. */
    val CHIP = Color.parseColor("#232A35")
    val SURFACE_FOCUS = Color.parseColor("#1B2230")

    /** Sports' sizes. SECTION is drawn upper case and spaced ("LIVE NOW"); ROW is an options-panel line. */
    enum class Type(val sp: Float, val bold: Boolean) {
        DISPLAY(30f, true), TITLE(18f, true), BODY(15f, false), LABEL(13f, true), META(12.5f, false), ROW(13f, false), SECTION(11f, true)
    }

    fun dp(ctx: Context, v: Number): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun text(ctx: Context, s: String, type: Type = Type.BODY, color: Int = TEXT): TextView = TextView(ctx).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, type.sp)
        if (type.bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        if (type == Type.SECTION) { text = s.uppercase(); letterSpacing = 0.08f }
    }

    private fun shape(ctx: Context, fill: Int, ring: Int?, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(ctx, radiusDp).toFloat()
        setColor(fill)
        if (ring != null) setStroke(dp(ctx, 3), ring)
    }

    /** Ring drawn on top of the content when focused (Sports): the view never changes size and nothing can clip it. */
    private fun ring(ctx: Context, color: Int, radiusDp: Int): StateListDrawable {
        val r = GradientDrawable().apply { setColor(0); cornerRadius = dp(ctx, radiusDp).toFloat(); setStroke(dp(ctx, 3), color) }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), r)
            addState(intArrayOf(android.R.attr.state_pressed), r)
            addState(intArrayOf(), android.graphics.drawable.ColorDrawable(0))
        }
    }

    /** Sports' focus look for buttons and panel rows: [normal] fill, brighter [focused] fill, accent ring on top. */
    fun focusCard(v: View, normal: Int = CHIP, focused: Int = SURFACE_FOCUS, radiusDp: Int = 8) {
        val ctx = v.context
        v.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(ctx, focused, null, radiusDp))
            addState(intArrayOf(android.R.attr.state_pressed), shape(ctx, focused, null, radiusDp))
            addState(intArrayOf(), shape(ctx, normal, null, radiusDp))
        }
        v.foreground = ring(ctx, ACCENT, radiusDp)
        v.defaultFocusHighlightEnabled = false
    }

    /** A focusable button in Sports' look: compact, 12 sp bold, chip fill. [primary] is accent-filled with a white ring. */
    fun button(ctx: Context, label: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            setTextColor(if (primary) BG else TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9))
            isFocusable = true
            isClickable = true
            if (primary) {
                background = shape(ctx, ACCENT, null, 8)
                foreground = ring(ctx, Color.WHITE, 8)
                defaultFocusHighlightEnabled = false
            } else focusCard(this)
            setOnClickListener { onClick() }
        }

    /** One line of an options panel: a small section heading, or a choice (✓ marks the current one). */
    sealed class Pick {
        class Header(val text: String) : Pick()
        class Row(val text: String, val current: Boolean = false, val onPick: () -> Unit) : Pick()
    }

    /**
     * The options panel, as Sports' Audio & quality panel: a dark rounded panel with a thin border, a title, section
     * headings and compact rows. Every menu uses it (never Android's own pop-up list). Back closes it.
     */
    fun picker(act: android.app.Activity, title: String, items: List<Pick>): android.app.Dialog {
        val d = android.app.Dialog(act)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xF2171B22.toInt()); cornerRadius = dp(act, 14).toFloat(); setStroke(dp(act, 1), LINE)
            }
            setPadding(dp(act, 18), dp(act, 16), dp(act, 18), dp(act, 16))
        }
        panel.addView(text(act, title, Type.TITLE))
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var focus: View? = null
        var first: View? = null
        for (p in items) when (p) {
            is Pick.Header -> list.addView(text(act, p.text, Type.SECTION, TEXT2), LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = dp(act, 12); bottomMargin = dp(act, 2)
            })
            is Pick.Row -> {
                val v = text(act, (if (p.current) "✓  " else "") + p.text, Type.ROW).apply {
                    if (p.current) typeface = Typeface.DEFAULT_BOLD
                    focusCard(this)
                    setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10))
                    isFocusable = true
                    isClickable = true
                    setOnClickListener { _ -> d.dismiss(); p.onPick() }
                }
                list.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 5) })
                if (first == null) first = v
                if (p.current && focus == null) focus = v
            }
        }
        val scroll = android.widget.ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(list) }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(act, 6) })
        d.setContentView(panel)
        d.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            setLayout(dp(act, 420), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            setDimAmount(0.45f)
        }
        d.setOnShowListener { (focus ?: first)?.requestFocus() }
        d.show()
        return d
    }

    /** Sports' card fill: a soft diagonal gradient; focused = a little brighter. */
    private fun fadeFill(ctx: Context, top: Int, bottom: Int, ring: Int?, radiusDp: Int) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(top, bottom)).apply {
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (ring != null) setStroke(dp(ctx, 3), ring)
        }

    /** The focus look for any focusable panel, as in Sports: dark gradient; focused = brighter gradient + accent ring (no scaling). */
    fun focusBox(ctx: Context, radiusDp: Int = 14): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), fadeFill(ctx, 0xFF26303D.toInt(), 0xFF1A2029.toInt(), ACCENT, radiusDp))
        addState(intArrayOf(android.R.attr.state_pressed), fadeFill(ctx, 0xFF26303D.toInt(), 0xFF1A2029.toInt(), null, radiusDp))
        addState(intArrayOf(), fadeFill(ctx, 0xFF1E242E.toInt(), FADE, null, radiusDp))
    }

    /** A focusable, clickable panel. */
    fun tile(ctx: Context, vertical: Boolean = true, onClick: () -> Unit): LinearLayout = LinearLayout(ctx).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        isFocusable = true
        isClickable = true
        background = focusBox(ctx)
        val p = dp(ctx, 16)
        setPadding(dp(ctx, 20), p, dp(ctx, 20), p)
        setOnClickListener { onClick() }
    }

    /** A panel in Sports' look (as [picker]): nearly opaque dark fill, thin border, 14 dp corners. */
    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(0xF2171B22.toInt()); cornerRadius = dp(ctx, 14).toFloat(); setStroke(dp(ctx, 1), LINE) }
        setPadding(dp(ctx, 22), dp(ctx, 20), dp(ctx, 22), dp(ctx, 20))
    }

    fun row(ctx: Context, gapDp: Int = 16, vararg views: View): LinearLayout = markRow(LinearLayout(ctx)).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) marginStart = dp(ctx, gapDp)
            })
        }
    }

    /** Text laid over a photo (the featured card): a soft dark shadow keeps it readable on bright parts. */
    fun onPhoto(v: TextView) { v.setShadowLayer(10f, 0f, 1f, 0xD9000000.toInt()) }

    /** A small upper-case badge ("LIVE" on red, else neutral). */
    fun badge(ctx: Context, label: String, live: Boolean): TextView = text(ctx, label.uppercase(), Type.SECTION, Color.WHITE).apply {
        letterSpacing = 0.06f
        background = shape(ctx, if (live) LIVE else BADGE, null, 5)
        setPadding(dp(ctx, 7), dp(ctx, 3), dp(ctx, 7), dp(ctx, 3))
        gravity = Gravity.CENTER
    }

    /** The round accent button of the featured card ("Watch"); focused = white ring. */
    fun pill(ctx: Context, label: String, onClick: () -> Unit): TextView = text(ctx, label, Type.BODY, BG).apply {
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(ctx, 22), dp(ctx, 10), dp(ctx, 24), dp(ctx, 10))
        isFocusable = true
        isClickable = true
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(ctx, ACCENT, Color.WHITE, 99))
            addState(intArrayOf(), shape(ctx, ACCENT, null, 99))
        }
        setOnClickListener { onClick() }
    }

    /** Laid over a featured card's photo: the card colour at the left edge fading out ([width], [dark] from the phone page). */
    fun photoFade(width: Float = com.streamlink.core.PhotoFade.DEFAULT_WIDTH, dark: Float = com.streamlink.core.PhotoFade.DEFAULT_DARK): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            com.streamlink.core.PhotoFade.alphas(width, dark).map { (it shl 24) or (FADE and 0xFFFFFF) }.toIntArray())

    val TEXT3 = Color.parseColor("#8A93A0") // Sports' hint grey

    /** Sports' stream count pill: a small broadcast mark and the number; grey "0" when there are none. */
    fun streamChip(ctx: Context, n: Int): TextView {
        val color = if (n > 0) Color.parseColor("#9CCBFF") else TEXT3
        return text(ctx, "$n", Type.LABEL, color).apply {
            letterSpacing = 0f
            val dot = android.graphics.drawable.LayerDrawable(arrayOf<android.graphics.drawable.Drawable>(
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0); setStroke(dp(ctx, 1.5f), color); setSize(dp(ctx, 11), dp(ctx, 11)) },
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setSize(dp(ctx, 4), dp(ctx, 4)) },
            )).apply { val k = dp(ctx, 3.5f); setLayerInset(1, k, k, k, k) }
            setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null)
            compoundDrawablePadding = dp(ctx, 5)
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(ctx, 99).toFloat()
                if (n > 0) setColor(0x244DA3FF) else { setColor(0); setStroke(dp(ctx, 1), Color.parseColor("#3A4250")) }
            }
            setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
            contentDescription = if (n == 1) "1 stream" else "$n streams"
        }
    }

    /** The side card's fade: dark at the bottom (under the text), clear at the top. */
    fun photoFadeUp(): GradientDrawable = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(
        FADE, 0xF014181E.toInt(), 0xD814181E.toInt(), 0xA014181E.toInt(), 0x5014181E, 0x1014181E, 0x0014181E))

    // ---- rows keep the focus: left/right at either end of a row stays put (user, 2026-12-16) ----

    private val rows: MutableSet<View> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    /** Marks [v] as a row of cards or buttons: left/right never leaves it for another row's card. */
    fun <T : View> markRow(v: T): T { synchronized(rows) { rows.add(v) }; return v }

    /**
     * Call first in an Activity's dispatchKeyEvent. True (the key is used up) when left/right would move the focus
     * out of the marked row it is in, so it stays on the last card instead of landing in another row.
     */
    fun keepInRow(act: android.app.Activity, e: android.view.KeyEvent): Boolean {
        val dir = when (e.keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> return false
        }
        if (e.action != android.view.KeyEvent.ACTION_DOWN) return false
        val f = act.currentFocus ?: return false
        var row: View? = null
        var p = f.parent
        while (p is View) {
            if (synchronized(rows) { p in rows }) { row = p; break }
            p = p.parent
        }
        val r = row ?: return false
        val root = act.window.decorView as? android.view.ViewGroup ?: return false
        val next = android.view.FocusFinder.getInstance().findNextFocus(root, f, dir) ?: return true
        var q: android.view.ViewParent? = next.parent
        while (q is View) { if (q === r) return false; q = q.parent }
        return true
    }
}

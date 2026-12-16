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
 * The look of StreamLink Next in one place (docs/rebuild/PLAN.md "Look"): ten colours, five text sizes (nothing under
 * 14 sp), one button and one card style. Focus = brighter fill + accent ring, never a size change (cheap on the Onn).
 * No other file may use a raw colour or text size.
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

    enum class Type(val sp: Float, val bold: Boolean) { DISPLAY(28f, true), TITLE(20f, true), BODY(16f, false), LABEL(14f, true), META(14f, false) }

    fun dp(ctx: Context, v: Number): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun text(ctx: Context, s: String, type: Type = Type.BODY, color: Int = TEXT): TextView = TextView(ctx).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, type.sp)
        if (type.bold) typeface = Typeface.DEFAULT_BOLD
        if (type == Type.LABEL) letterSpacing = 0.06f
    }

    private fun shape(ctx: Context, fill: Int, ring: Int?, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(ctx, radiusDp).toFloat()
        setColor(fill)
        if (ring != null) setStroke(dp(ctx, 3), ring)
    }

    /** A focusable button, 48 dp tall. [primary] is accent-filled. */
    fun button(ctx: Context, label: String, primary: Boolean = false, onClick: () -> Unit): TextView =
        text(ctx, label, Type.LABEL, if (primary) BG else TEXT).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 48)
            setPadding(dp(ctx, 20), 0, dp(ctx, 20), 0)
            isFocusable = true
            isClickable = true
            val normal = if (primary) ACCENT else SURFACE
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(ctx, if (primary) ACCENT else SURFACE_HI, if (primary) TEXT else ACCENT, 12))
                addState(intArrayOf(), shape(ctx, normal, null, 12))
            }
            setOnClickListener { onClick() }
        }

    /** The focus look for any focusable panel: surface fill; focused = brighter fill + accent ring (no scaling). */
    fun focusBox(ctx: Context, radiusDp: Int = 12): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(ctx, SURFACE_HI, ACCENT, radiusDp))
        addState(intArrayOf(), shape(ctx, SURFACE, null, radiusDp))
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

    /** A rounded panel in the surface colour. */
    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(ctx, SURFACE, null, 12)
        val p = dp(ctx, 24)
        setPadding(p, p, p, p)
    }

    fun row(ctx: Context, gapDp: Int = 16, vararg views: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (i > 0) marginStart = dp(ctx, gapDp)
            })
        }
    }
}

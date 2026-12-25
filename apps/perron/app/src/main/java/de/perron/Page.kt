package de.perron

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

val BOLD: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/** A full-screen page beside the home screen. It works only while it is on the screen: between [enter] and [leave]. */
@SuppressLint("ViewConstructor")
abstract class Page(protected val act: Activity) : FrameLayout(act) {
    protected val look = Look.now
    protected val prefs = Prefs(act)
    protected var active = false
        private set

    init { background = look.listBack(); isClickable = true; visibility = View.INVISIBLE }

    fun enter() { if (!active) { active = true; onEnter() } }
    /** It is gone, or something covers it: nothing goes on. */
    fun leave() { if (active) { active = false; onLeave() } }
    protected abstract fun onEnter()
    protected abstract fun onLeave()
    /** Back to its beginning before it comes again. */
    abstract fun top()
    /** Next frame of the moving light. */
    fun shimmer() { if (visibility == VISIBLE && alpha > 0) { background.invalidateSelf(); onShimmer() } }
    protected abstract fun onShimmer()
    /** True when something under the finger can still move that way by itself. */
    open fun ownSwipe(x: Float, y: Float, dx: Float) = false

    // ---- parts

    protected fun text(size: Float, color: Int = look.text) = TextView(act).apply { textSize = size; setTextColor(color) }
    protected fun gap() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    /** A row as large as the card, so that the glow in it is not cut off at the card's padding. */
    protected fun LinearLayout.shine() { setPadding(dp(14), dp(14), dp(14), dp(14)); clipToPadding = false }
    protected fun shineRow() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(-dp(14), -dp(14), -dp(14), -dp(14)) }
    protected fun card(pad: Int = 14) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL; clipToPadding = false; setPadding(dp(16), dp(pad), dp(16), dp(pad))
        background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(Look.alpha(look.text, if (look.light) 0x0F else 0x12)); if (look.neon) setStroke(dp(1), Look.alpha(look.accent, 0x38)) }
    }
    protected fun button(s: String, f: () -> Unit) = text(15f, ACCENT).apply {
        text = s; typeface = BOLD; gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0); background = round(Look.alpha(look.accent, 0x24), 22f); setOnClickListener { f() }
    }
}

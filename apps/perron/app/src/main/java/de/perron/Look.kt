package de.perron

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.widget.TextView

/** A colour theme of the lists, the menus and the settings. The home screen itself shows the wallpaper. */
class Look(
    val id: String, private val ru: String, private val en: String,
    val accent: Int,
    /** List background from top to bottom; slightly transparent there, solid in the settings. */
    val back: IntArray,
    /** Bars and drop fields above the home screen. */
    val surface: Int,
    /** Dialogs and pop-up menus. */
    val overlay: Int,
    val light: Boolean = false,
    /** Second colour of a glowing theme; 0 = no glow. */
    val second: Int = 0,
) {
    val name get() = tr(ru, en)
    val neon get() = second != 0
    val text = if (light) 0xFF1B2026.toInt() else -1
    val muted get() = alpha(text, 0x99)

    /** From the second colour (0) to the main one (1); just the main one in themes without glow. */
    fun mix(f: Float) = if (neon) blend(second, accent, f.coerceIn(0f, 1f)) else accent

    fun listBack(): Drawable = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, back.map { alpha(it, if (neon) 0xFA else 0xF5) }.toIntArray()).let { if (neon) Aurora(it) else it }
    fun screenBack(): Drawable = if (neon) Aurora(solidBack()) else solidBack()
    fun solidBack() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, back)

    /** A field: plain in most themes, a glowing outline in neon. */
    fun field(radius: Float): Drawable = if (neon) GlowBox(accent, dp(radius).toFloat()) else round(alpha(text, if (light) 0x14 else 0x26), radius)

    fun glow(v: TextView, color: Int, radius: Int = 10) { if (neon) v.setShadowLayer(dp(radius).toFloat(), 0f, 0f, color) }

    companion object {
        private const val BLACK = 0xFF000000.toInt()
        var now = evening(); private set

        fun alpha(c: Int, a: Int) = (c and 0xFFFFFF) or (a shl 24)
        fun blend(a: Int, b: Int, f: Float): Int {
            fun ch(s: Int) = ((a ushr s and 255) + ((b ushr s and 255) - (a ushr s and 255)) * f).toInt() shl s
            return ch(24) or ch(16) or ch(8) or ch(0)
        }
        private fun hex(vararg c: Long) = IntArray(c.size) { c[it].toInt() }

        private fun evening() = Look("evening", "Вечер", "Evening", 0xFFFFC94A.toInt(), hex(0xFF141C24, 0xFF0B0F13), 0xE6303A44.toInt(), R.style.Look_Evening)

        fun all(ctx: Context): List<Look> = listOfNotNull(
            evening(),
            Look("neon", "Неон", "Neon", 0xFF22F0FF.toInt(), hex(0xFF07030C, 0xFF020104, 0xFF01050A), 0xF008040F.toInt(), R.style.Look_Neon, second = 0xFFFF2BD6.toInt()),
            if (Build.VERSION.SDK_INT >= 31) Look("wallpaper", "По обоям", "Wallpaper", ctx.getColor(android.R.color.system_accent1_200),
                // some phones make the "neutral" shades quite bright: darken them
                intArrayOf(blend(ctx.getColor(android.R.color.system_neutral2_800), BLACK, 0.55f), blend(ctx.getColor(android.R.color.system_neutral1_900), BLACK, 0.6f)),
                alpha(blend(ctx.getColor(android.R.color.system_neutral2_700), BLACK, 0.4f), 0xE6), R.style.Look_Evening) else null,
            Look("black", "Чёрная", "Black", -1, hex(0xFF000000, 0xFF000000), 0xE6262626.toInt(), R.style.Look_Black),
            Look("forest", "Лес", "Forest", 0xFF7BE0A4.toInt(), hex(0xFF12261D, 0xFF08130E), 0xE6244034.toInt(), R.style.Look_Forest),
            Look("sunset", "Закат", "Sunset", 0xFFFF9466.toInt(), hex(0xFF3A1733, 0xFF1C0D1E), 0xE64A2440.toInt(), R.style.Look_Sunset),
            Look("light", "Светлая", "Light", 0xFF2F62C9.toInt(), hex(0xFFF6F7FA, 0xFFE9ECF1), 0xF0F6F7FA.toInt(), R.style.Look_Light, light = true),
        )

        /** Reads the choice again; the wallpaper colours may have changed too. */
        fun load(ctx: Context) { val id = Prefs(ctx).theme; now = all(ctx).firstOrNull { it.id == id } ?: evening() }

        /** Before super.onCreate: [lightTheme] replaces the manifest theme when the look is light. */
        fun apply(a: Activity, lightTheme: Int) {
            load(a); Flow.load(a)
            if (now.light) a.setTheme(lightTheme)
            a.theme.applyStyle(now.overlay, true)
        }

        /** Dark status and navigation icons over a light background. */
        @Suppress("DEPRECATION")
        fun darkIcons(v: View, on: Boolean) {
            val f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val s = if (on) v.systemUiVisibility or f else v.systemUiVisibility and f.inv()
            if (s != v.systemUiVisibility) v.systemUiVisibility = s
        }
    }
}

/** Rounded outline that glows like a neon tube; its colours run around it. */
class GlowBox(private val color: Int, private val radius: Float) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.alpha(this@GlowBox.color, 0x14) }
    private val tube = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(1.5f).toFloat(); color = Look.blend(this@GlowBox.color, -1, 0.35f)
        setShadowLayer(dp(9).toFloat(), 0f, 0f, this@GlowBox.color)
    }
    private val m = Matrix()
    private var sweep: SweepGradient? = null
    override fun draw(c: Canvas) {
        if (Flow.on) {
            val s = sweep ?: SweepGradient(0f, 0f, Flow.closedRing.map { Look.blend(it, -1, 0.25f) }.toIntArray(), null).also { sweep = it; tube.shader = it }
            m.setRotate(Flow.t * 50 % 360); m.postTranslate(bounds.exactCenterX(), bounds.exactCenterY()); s.setLocalMatrix(m)
            tube.setShadowLayer(dp(9).toFloat(), 0f, 0f, Flow.color(Flow.t / 7))
        }
        val r = RectF(bounds).apply { inset(tube.strokeWidth, tube.strokeWidth) }
        c.drawRoundRect(r, radius, radius, fill); c.drawRoundRect(r, radius, radius, tube)
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

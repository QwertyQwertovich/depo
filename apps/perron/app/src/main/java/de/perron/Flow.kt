package de.perron

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The clock of the moving neon light. Everything reads the same time, so the light runs over the whole screen as one. */
object Flow {
    /** Off in other themes, by the switch in the settings and when the phone has animations turned off. */
    var on = false; private set
    /** Power saving: the live wallpapers read it too, they are not a part of the theme. */
    var saver = false; private set
    val onSaver = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    fun load(ctx: Context) {
        val p = Prefs(ctx); val was = saver
        saver = p.saver; on = Look.now.neon && p.motion && !saver && ValueAnimator.areAnimatorsEnabled()
        if (was != saver) onSaver.forEach { it() }
    }

    /** Seconds; starts again every hour to stay exact as a float. */
    val t get() = if (on) time() else 0f
    fun time() = SystemClock.uptimeMillis() % 3_600_000 / 1000f

    fun fract(x: Float) = x - kotlin.math.floor(x)
    fun sin1(x: Float) = sin(x * 2 * PI.toFloat())

    private val ring = intArrayOf(0xFFFF2BD6.toInt(), 0xFF8C5BFF.toInt(), 0xFF22F0FF.toInt(), 0xFF8C5BFF.toInt())
    /** Pink, violet, cyan, violet and back to pink while [x] grows by 1. */
    fun color(x: Float): Int {
        val p = fract(x) * ring.size; val i = p.toInt() % ring.size
        return Look.blend(ring[i], ring[(i + 1) % ring.size], p - i)
    }
    val closedRing = ring + ring[0]
}

/** Calls [frame] about 30 times a second between [start] and [stop]. */
class Ticker(private val frame: () -> Unit) : Runnable {
    private val ui = Handler(Looper.getMainLooper())
    fun start() { ui.removeCallbacks(this); if (Flow.on) ui.post(this) }
    fun stop() = ui.removeCallbacks(this)
    override fun run() {
        val a = SystemClock.uptimeMillis()
        frame()
        ui.postAtTime(this, a + 33)
    }
}

/** A neon icon with a band of light that runs along its lines. */
class Shine(private val icon: Bitmap) : Drawable() {
    /** Place on the screen, 0..1: icons further down light up later. */
    var phase = 0f
    private val w = icon.width.toFloat()
    private val base = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = LightingColorFilter(0xFFC4C4C4.toInt(), 0) }
    private val plain = Paint(Paint.FILTER_BITMAP_FLAG)
    private val m = Matrix()
    private val band = LinearGradient(0f, 0f, w * 0.75f, w * 0.75f,
        intArrayOf(0x00FF2BD6, 0xE6FF5CE0.toInt(), -1, 0xE65CF4FF.toInt(), 0x0022F0FF), floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f), Shader.TileMode.CLAMP)
    private val light = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        // only the bright lines of the icon pass the light on, its dark tile stays dark
        shader = ComposeShader(BitmapShader(icon, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP), band, PorterDuff.Mode.MULTIPLY)
        blendMode = BlendMode.PLUS
    }

    override fun draw(c: Canvas) {
        c.save(); c.translate(bounds.left.toFloat(), bounds.top.toFloat()); c.scale(bounds.width() / w, bounds.height() / icon.height.toFloat())
        if (Flow.on) {
            c.drawBitmap(icon, 0f, 0f, base)
            val d = w * (-0.8f + 1.9f * Flow.fract(Flow.t / 4.5f - phase))
            m.setTranslate(d, d); band.setLocalMatrix(m)
            c.drawRect(0f, 0f, w, icon.height.toFloat(), light)
        } else c.drawBitmap(icon, 0f, 0f, plain)
        c.restore()
    }
    override fun getIntrinsicWidth() = icon.width
    override fun getIntrinsicHeight() = icon.height
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Nearly black background with slow neon clouds near the edges. */
class Aurora(private val ground: Drawable) : Drawable() {
    private class Cloud(val color: Int, val x: Float, val y: Float, val r: Float, val speed: Float, val shift: Float)
    private val clouds = listOf(
        Cloud(0xFFFF2BD6.toInt(), 0.02f, 0.06f, 0.75f, 1 / 19f, 0f),
        Cloud(0xFF22F0FF.toInt(), 1.0f, 0.9f, 0.85f, 1 / 23f, 0.3f),
        Cloud(0xFF7A3BFF.toInt(), 0.95f, 0.38f, 0.65f, 1 / 29f, 0.6f))
    private val paints = clouds.map { k -> Paint().apply {
        isDither = true
        shader = RadialGradient(0f, 0f, 1f, intArrayOf(Look.alpha(k.color, 0x40), Look.alpha(k.color, 0x16), Look.alpha(k.color, 0)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    } }
    override fun onBoundsChange(b: Rect) { ground.bounds = b }
    override fun draw(c: Canvas) {
        ground.draw(c)
        val w = bounds.width(); val h = bounds.height(); val t = Flow.t
        clouds.forEachIndexed { i, k ->
            val a = t * k.speed + k.shift
            c.save()
            c.translate(bounds.left + w * (k.x + 0.22f * Flow.sin1(a)), bounds.top + h * (k.y + 0.1f * Flow.sin1(a * 1.3f + 0.25f)))
            val r = w * k.r * (1 + 0.15f * Flow.sin1(a * 1.7f)); c.scale(r, r)
            paints[i].alpha = (190 + 65 * Flow.sin1(a * 2.1f)).toInt()
            c.drawCircle(0f, 0f, 1f, paints[i])
            c.restore()
        }
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

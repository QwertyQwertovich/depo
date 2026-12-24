package de.perron

import android.app.WallpaperColors
import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import android.view.View
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** A moving picture, drawn in the coordinates of a 1260 x 2800 sheet. [sample] > 1 saves memory for small copies. */
abstract class Scene(private val ctx: Context, private val sample: Int) {
    protected fun load(res: Int): Bitmap = BitmapFactory.decodeResource(ctx.resources, res, BitmapFactory.Options().apply {
        inScaled = false; inSampleSize = sample; inPreferredConfig = Bitmap.Config.HARDWARE
    })
    protected val soft = Paint(Paint.FILTER_BITMAP_FLAG)
    /** A soft round light, tinted by the paint colour. */
    private val spark = Bitmap.createBitmap(64, 64, Bitmap.Config.ALPHA_8).also {
        Canvas(it).drawCircle(32f, 32f, 32f, Paint().apply { shader = RadialGradient(32f, 32f, 32f, intArrayOf(-1, 0x59FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP) })
    }
    private val glow = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.PLUS }
    private val box = RectF()

    protected fun light(c: Canvas, x: Float, y: Float, r: Float, color: Int, a: Float) {
        glow.color = Look.alpha(color, (255 * a.coerceIn(0f, 1f)).toInt())
        box.set(x - r, y - r, x + r, y + r); c.drawBitmap(spark, null, box, glow)
    }
    protected fun sheet(c: Canvas, b: Bitmap, x: Float, y: Float, w: Float, h: Float, p: Paint = soft) { box.set(x, y, x + w, y + h); c.drawBitmap(b, null, box, p) }

    /** Fills w x h and keeps the proportions. */
    fun draw(c: Canvas, w: Int, h: Int, t: Float) {
        val k = maxOf(w / W, h / H)
        c.save(); c.translate((w - W * k) / 2, (h - H * k) / 2); c.scale(k, k)
        paint(c, t)
        c.restore()
    }
    protected abstract fun paint(c: Canvas, t: Float)
    companion object { const val W = 1260f; const val H = 2800f }
}

/** Night city: a tram arrives, waits and leaves; windows go on and off. */
class TramScene(ctx: Context, sample: Int = 1) : Scene(ctx, sample) {
    private val back = load(R.drawable.live_city)
    private val tram = load(R.drawable.live_tram)
    private val mirror = load(R.drawable.live_tramref)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val add = Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = BlendMode.PLUS }
    private val m = Matrix()
    private val shine = LinearGradient(0f, 0f, 700f, 260f, intArrayOf(0, 0x99FF5CE0.toInt(), 0xB3FFFFFF.toInt(), 0x995CF4FF.toInt(), 0), null, Shader.TileMode.CLAMP)
    private val sweep = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        val pic = BitmapShader(back, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { it.setLocalMatrix(Matrix().apply { setScale(W / back.width, H / back.height) }) }
        shader = ComposeShader(pic, shine, PorterDuff.Mode.MULTIPLY); blendMode = BlendMode.PLUS
    }
    private val rail = LinearGradient(0f, 0f, 420f, 0f, intArrayOf(0, 0xFFFFC2F4.toInt(), 0), null, Shader.TileMode.CLAMP)
    private val beam = LinearGradient(0f, 0f, 420f, 0f, 0x55FFD08A, 0x00FFD08A, Shader.TileMode.CLAMP)
    private val cone = Path().apply { moveTo(0f, -6f); lineTo(420f, -40f); lineTo(420f, 120f); lineTo(0f, 8f); close() }

    /** Left edge of the tram picture; it arrives in 5 s, stands 4 s, leaves in 5 s and the street is empty for 3 s. */
    private fun place(s: Float): Float? = when {
        s < 5 -> { val u = 1 - s / 5; STOP - (STOP + 960) * u * u }
        s < 9 -> STOP
        s < 14 -> { val u = (s - 9) / 5; STOP + (W + 440 - STOP) * u * u }
        else -> null
    }

    override fun paint(c: Canvas, t: Float) {
        sheet(c, back, 0f, 0f, W, H)
        // light passes over the houses
        m.setTranslate(-900 + 3000 * Flow.fract(t / 9), 1150f); shine.setLocalMatrix(m)
        c.drawRect(0f, 0f, W, H, sweep) // the whole sheet: a cut would show as an edge in the sky
        // moon ring in changing colours
        val moon = Flow.color(t / 14)
        for (i in 0..2) { p.style = Paint.Style.STROKE; p.strokeWidth = floatArrayOf(34f, 16f, 5f)[i]; p.color = Look.alpha(moon, intArrayOf(0x1C, 0x38, 0xFF)[i]); c.drawCircle(930f, 560f, 150f, p) }
        p.style = Paint.Style.FILL
        for (i in 0 until 16) { // stars
            val a = 0.5f + 0.5f * sin(t * (0.7f + i % 5 * 0.3f) + i * 2.1f)
            light(c, (i * 397 + 90) % 1240f, (i * i * 53 + 70) % 1080f, 7f + i % 3 * 3, 0xFFDDE6FF.toInt(), a * 0.9f)
        }
        var i = 0
        while (i < WINDOWS.size) { // each window has its own rhythm
            val on = ((sin(t * (0.16f + i % 7 * 0.035f) + i * 1.7f) + 0.15f) * 6).coerceIn(0f, 1f)
            if (on > 0) {
                p.color = Look.alpha(if (WINDOWS[i + 2] > 0) 0xFF4FE3F0.toInt() else 0xFFF04FCB.toInt(), (225 * on).toInt())
                c.drawRect(WINDOWS[i], WINDOWS[i + 1], WINDOWS[i] + 9, WINDOWS[i + 1] + 14, p)
            }
            i += 3
        }
        // light runs along the rails
        for ((y, s) in RAILS) {
            m.setTranslate(-420 + 1700 * Flow.fract(t / 3.2f + s), 0f); rail.setLocalMatrix(m); add.shader = rail
            c.drawRect(0f, y - 3, W, y + 3, add)
        }
        add.shader = null
        val s = Flow.fract(t / 17) * 17
        val x = place(s) ?: return
        val front = x + 842; val lamp = 2302.6f
        sheet(c, mirror, x, 2430f, 940f, 270f)
        c.save(); c.translate(front, lamp); add.shader = beam; c.drawPath(cone, add); add.shader = null; c.restore()
        sheet(c, tram, x, 2012f, 940f, 430f)
        light(c, front, lamp, 46f + 5 * sin(t * 5), 0xFFFFC27A.toInt(), 0.9f)
        // sparks on the wire while it moves
        val moving = s < 4.4f || s > 9.5f
        val n = (t * 12).toInt()
        if (moving && (n * 7919 % 23) < 4) light(c, x + 409, 2074f, 40f + n * 31 % 40, 0xFFBFF6FF.toInt(), 1f)
    }

    private companion object {
        const val STOP = 160f
        val RAILS = listOf(2382f to 0f, 2414f to 0.45f)
        /** x, y, 1 = cyan / 0 = pink */
        val WINDOWS = floatArrayOf(108f, 1716f, 1f, 86f, 1746f, 0f, 42f, 1836f, 0f, 20f, 1866f, 0f, -24f, 1896f, 1f, -2f, 1896f, 0f, 42f, 1926f, 1f, 20f, 1956f, 1f, 42f, 2046f, 0f, -24f, 2166f, 1f, 86f, 2166f, 0f, 20f, 2226f, 1f, 42f, 2256f, 0f, -2f, 2286f, 0f, 201f, 1817f, 1f, 179f, 1937f, 1f, 201f, 1937f, 1f, 223f, 1997f, 0f, 179f, 2117f, 1f, 245f, 2117f, 1f, 157f, 2147f, 0f, 367f, 2003f, 1f, 367f, 2063f, 1f, 389f, 2063f, 0f, 411f, 2093f, 1f, 411f, 2153f, 1f, 389f, 2213f, 1f, 433f, 2213f, 0f, 493f, 2095f, 0f, 537f, 2185f, 1f, 493f, 2275f, 1f, 581f, 2275f, 1f, 768f, 2117f, 0f, 746f, 2267f, 0f, 1036f, 1825f, 0f, 1080f, 1825f, 1f, 1058f, 1885f, 0f, 1146f, 1915f, 1f, 1146f, 2005f, 0f, 1190f, 2005f, 1f, 1124f, 2095f, 0f, 1146f, 2095f, 1f, 1080f, 2155f, 0f, 1146f, 2155f, 1f, 1102f, 2185f, 1f, 1345f, 1631f, 0f, 1389f, 1631f, 0f, 1279f, 1751f, 1f, 1257f, 1841f, 1f, 1367f, 1991f, 1f, 1389f, 2141f, 0f, 1345f, 2171f, 0f, 1301f, 2291f, 1f)
    }
}

/** A map of lines with trains that draw a fading tail behind them. */
class LinesScene(ctx: Context, sample: Int = 1) : Scene(ctx, sample) {
    private val back = load(R.drawable.live_lines)
    private class Route(val color: Int, points: FloatArray, vararg val trains: Float) {
        /** x, y every [STEP] units along the line. */
        val at: FloatArray
        val n: Int
        init {
            val path = Path(); val r = 70f
            path.moveTo(points[0], points[1])
            for (i in 2 until points.size - 2 step 2) {
                val x = points[i]; val y = points[i + 1]
                val ax = points[i - 2] - x; val ay = points[i - 1] - y; val bx = points[i + 2] - x; val by = points[i + 3] - y
                val a = r / hypot(ax, ay); val b = r / hypot(bx, by)
                path.lineTo(x + ax * a, y + ay * a); path.quadTo(x, y, x + bx * b, y + by * b)
            }
            path.lineTo(points[points.size - 2], points[points.size - 1])
            val pm = PathMeasure(path, false); val p = FloatArray(2)
            n = (pm.length / STEP).toInt() + 1; at = FloatArray(n * 2)
            for (i in 0 until n) { pm.getPosTan(i * STEP, p, null); at[2 * i] = p[0]; at[2 * i + 1] = p[1] }
        }
    }
    // each number is a train: its start as a part of the round, negative = runs the other way
    private val routes = listOf(
        Route(0xFFFF4FDD.toInt(), floatArrayOf(-20f, 2250f, 330f, 2250f, 630f, 1950f, 630f, 1500f, 990f, 1140f, 990f, 560f, 1290f, 260f), 0.05f, 0.55f, -0.3f),
        Route(0xFF3DF3FF.toInt(), floatArrayOf(180f, 2820f, 180f, 2430f, 540f, 2070f, 1080f, 2070f, 1290f, 1860f), 0.2f, -0.7f),
        Route(0xFF9A66FF.toInt(), floatArrayOf(-20f, 900f, 270f, 900f, 540f, 1170f, 540f, 1590f, 810f, 1860f, 810f, 2430f, 1080f, 2700f, 1080f, 2820f), 0.4f, 0.9f, -0.65f),
        Route(0xFFFFAA55.toInt(), floatArrayOf(-20f, 2610f, 450f, 2610f, 720f, 2340f, 1290f, 2340f), 0.1f, -0.5f),
        Route(0xFF4DFFA0.toInt(), floatArrayOf(1290f, 1500f, 900f, 1500f, 630f, 1230f, 360f, 1230f, 90f, 1500f, 90f, 1950f, -20f, 2060f), 0.3f, -0.8f))
    private val stops = floatArrayOf(180f, 2250f, 480f, 2100f, 880f, 1250f, 990f, 900f, 990f, 640f, 180f, 2560f, 720f, 2070f, 980f, 2070f, 270f, 900f, 540f, 1420f,
        300f, 2610f, 1000f, 2340f, 220f, 1370f, 90f, 1720f, 1080f, 1500f, 540f, 1230f, 630f, 1680f, 765f, 1365f, 810f, 2070f, 810f, 2340f)
    private val runs = routes.map { r -> listOf(Run(r, false), Run(r, true)) }

    /** The timetable of a route in one direction: trains brake before each station and speed up after it. */
    private inner class Run(r: Route, back: Boolean) {
        val round = r.n + TAIL + 25 // the tail leaves the screen too
        /** Speed at each place, 1 = full. */
        val speed = FloatArray(round + 1) { 1f }
        /** Seconds from the start to each place. */
        val time = FloatArray(round + 1)
        /** Stations on this route: number in [stops] and the second when a train is there. */
        val calls = ArrayList<Pair<Int, Float>>()
        init {
            val places = ArrayList<Pair<Int, Int>>()
            for (s in stops.indices step 2) {
                val q = (0 until r.n).minBy { hypot(r.at[2 * it] - stops[s], r.at[2 * it + 1] - stops[s + 1]) }
                if (hypot(r.at[2 * q] - stops[s], r.at[2 * q + 1] - stops[s + 1]) < 22f) places += s to if (back) r.n - 1 - q else q
            }
            for (q in 0..round) for ((_, at) in places) { val d = (q - at) / 7f; speed[q] = minOf(speed[q], 1 - 0.88f * exp(-d * d)) }
            for (q in 1..round) time[q] = time[q - 1] + STEP / (SPEED * (speed[q] + speed[q - 1]) / 2)
            places.forEach { (s, at) -> calls += s to time[at] }
        }
        val total get() = time[round]
        fun place(sec: Float): Float {
            var a = 0; var b = round
            while (b - a > 1) { val m = (a + b) / 2; if (time[m] <= sec) a = m else b = m }
            return a + ((sec - time[a]) / (time[b] - time[a])).coerceIn(0f, 1f)
        }
        fun speedAt(q: Float): Float { val i = q.toInt().coerceIn(0, round - 1); return speed[i] + (speed[i + 1] - speed[i]) * (q - i) }
    }
    private val heads = FloatArray(2 * routes.sumOf { it.trains.size })
    private val headColor = IntArray(heads.size / 2)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun paint(c: Canvas, t: Float) {
        sheet(c, back, 0f, 0f, W, H)
        var k = 0
        for ((n, r) in routes.withIndex()) for (start in r.trains) {
            val dir = if (start < 0) -1 else 1
            val run = runs[n][if (dir > 0) 0 else 1]
            val sec = Flow.fract(kotlin.math.abs(start) + t / run.total) * run.total
            val pos = run.place(sec)
            // fading circles spread from the station a train has come to
            for ((s, at) in run.calls) {
                val age = Flow.fract((sec - at + 0.35f) / run.total) * run.total
                for (j in 0 until RINGS) {
                    val u = (age - j * 0.5f) / 2.2f
                    if (u <= 0 || u >= 1) continue
                    val big = s >= 30; val fade = (1 - u) * (1 - u) * minOf(1f, u * 8)
                    val rad = (if (big) 30f else 17f) + (if (big) 150f else 105f) * (1 - (1 - u) * (1 - u))
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 14f; p.color = Look.alpha(r.color, (50 * fade).toInt()); c.drawCircle(stops[s], stops[s + 1], rad, p)
                    p.strokeWidth = 4f; p.color = Look.alpha(r.color, (220 * fade).toInt()); c.drawCircle(stops[s], stops[s + 1], rad, p)
                }
            }
            val tail = TAIL * (0.3f + 0.7f * run.speedAt(pos)) // a slow train leaves a short trace
            fun x(q: Float) = spot(r, if (dir > 0) q else r.n - 1 - q, 0)
            fun y(q: Float) = spot(r, if (dir > 0) q else r.n - 1 - q, 1)
            for (i in tail.toInt() downTo 0) {
                val q = pos - i
                if (q < 0 || q > r.n - 1) continue
                val f = 1 - i / (tail + 1f); val f2 = f * f
                val px = x(q); val py = y(q)
                if (i % 2 == 0) light(c, px, py, 20 + 30 * f, r.color, 0.28f * f2)
                if (q >= 1) {
                    line.strokeWidth = 5 + 5 * f; line.color = Look.blend(r.color, -1, f2 * f2 * 0.8f).let { Look.alpha(it, (255 * f2).toInt()) }
                    line.strokeCap = if (i == 0) Paint.Cap.ROUND else Paint.Cap.BUTT
                    c.drawLine(x(q - 1), y(q - 1), px, py, line)
                }
            }
            val shown = pos <= r.n - 1
            heads[2 * k] = if (shown) x(pos) else -9999f; heads[2 * k + 1] = if (shown) y(pos) else -9999f; headColor[k] = r.color
            if (shown) light(c, heads[2 * k], heads[2 * k + 1], 58f, r.color, 0.85f)
            k++
        }
        // stations light up when a train comes by
        for (i in stops.indices step 2) {
            val sx = stops[i]; val sy = stops[i + 1]; val big = i >= 30
            var near = 0f; var col = -1
            for (h in 0 until k) { val dx = heads[2 * h] - sx; val dy = heads[2 * h + 1] - sy; val g = exp(-(dx * dx + dy * dy) / 16000f); if (g > near) { near = g; col = headColor[h] } }
            val dim = 0.62f + 0.38f * ((sy - 300) / 1500).coerceIn(0f, 1f)
            if (near > 0.02f) light(c, sx, sy, (if (big) 120f else 80f), col, near * 0.8f)
            p.style = Paint.Style.FILL; p.color = 0xFF080412.toInt(); c.drawCircle(sx, sy, if (big) 31f else 17f, p)
            p.color = Look.alpha(Look.blend(0xFFE6EBFF.toInt(), Look.blend(col, -1, 0.4f), near), (255 * (dim * 0.8f + near * 0.4f).coerceAtMost(1f)).toInt())
            if (big) c.drawCircle(sx, sy, 10f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = if (big) 6f else 5f; c.drawCircle(sx, sy, if (big) 28f else 15f, p)
        }
    }

    private fun spot(r: Route, q: Float, o: Int): Float {
        val i = q.toInt().coerceIn(0, r.n - 2); val f = (q - i).coerceIn(0f, 1f)
        return r.at[2 * i + o] + (r.at[2 * i + 2 + o] - r.at[2 * i + o]) * f
    }

    private companion object { const val STEP = 14f; const val TAIL = 42; const val SPEED = 340f; const val RINGS = 3 }
}

/** Small live copy for the settings. */
class SceneView(ctx: Context, private val scene: Scene) : View(ctx) {
    override fun onDraw(c: Canvas) = scene.draw(c, width, height, Flow.time())
}

/** The live wallpapers. They stand still when the screen is off or another app covers them. */
abstract class Wall : WallpaperService() {
    protected abstract fun scene(): Scene
    override fun onCreateEngine(): Engine = Moving()

    private inner class Moving : Engine() {
        private val ui = Handler(Looper.getMainLooper())
        private var scene: Scene? = null
        private var w = 0; private var h = 0
        private val step = object : Runnable {
            override fun run() {
                val a = SystemClock.uptimeMillis()
                frame()
                if (isVisible && !Flow.saver) ui.postAtTime(this, a + 33) // saving power: one still picture
            }
        }
        private val saver: () -> Unit = { ui.removeCallbacks(step); if (isVisible) ui.post(step) }
        override fun onCreate(s: SurfaceHolder) { super.onCreate(s); Flow.onSaver += saver }
        override fun onVisibilityChanged(v: Boolean) { ui.removeCallbacks(step); if (v) ui.post(step) }
        override fun onSurfaceChanged(s: SurfaceHolder, f: Int, width: Int, height: Int) { w = width; h = height; frame() }
        override fun onSurfaceRedrawNeeded(s: SurfaceHolder) = frame()
        override fun onSurfaceDestroyed(s: SurfaceHolder) { ui.removeCallbacks(step); w = 0 }
        override fun onDestroy() { Flow.onSaver -= saver; ui.removeCallbacks(step); scene = null; super.onDestroy() }
        override fun onComputeColors() = WallpaperColors(Color.valueOf(0xFF0A0418.toInt()), Color.valueOf(0xFFFF2BD6.toInt()), Color.valueOf(0xFF22F0FF.toInt()))

        private fun frame() {
            if (w == 0 || !surfaceHolder.surface.isValid) return
            val s = scene ?: scene().also { scene = it }
            val c = runCatching { surfaceHolder.lockHardwareCanvas() }.getOrNull() ?: return
            try { s.draw(c, w, h, Flow.time()) } finally { runCatching { surfaceHolder.unlockCanvasAndPost(c) } }
        }
    }
}
class TramWall : Wall() { override fun scene() = TramScene(this) }
class LinesWall : Wall() { override fun scene() = LinesScene(this) }

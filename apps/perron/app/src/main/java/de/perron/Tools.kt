package de.perron

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.*
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Two swipes right: speed, noise and power saving. */
@SuppressLint("ViewConstructor")
class Tools(act: Activity, private val onSaver: () -> Unit) : Page(act) {
    private val ui = Handler(Looper.getMainLooper())
    private val lm = act.getSystemService(LocationManager::class.java)
    private val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(dp(16), dp(8), dp(16), dp(24)) }

    private val speed = number()
    private val speedNote = text(14f, look.muted)
    private val graph = Graph(act, speeds, SPAN, 0, listOf(10, 20, 40, 60, 80, 120, 160, 200, 300, 400, 1200), 8000)
    private val measure = button(tr("Измерить", "Measure")) { if (may(Manifest.permission.ACCESS_FINE_LOCATION)) { byHand = true; gps() } else act.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), Board.REQ_PLACE) }
    private var byHand = false
    private var gpsOn = false
    private var lastFix = 0L

    private val noise = number()
    private val noiseNote = text(14f, look.muted)
    private val noiseGraph = Graph(act, noises, 60_000, 20, listOf(70, 90, 110, 140), 1500)
    private val listen = button(tr("Измерить", "Measure")) { if (may(Manifest.permission.RECORD_AUDIO)) { byEar = true; mic() } else act.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC) }
    private var byEar = false
    private var meter: Meter? = null
    private var micFailed = false
    private var level = 0.0; private var energy = 0.0; private var parts = 0; private var loudest = 0.0

    private val saverNote = text(13f, look.muted).apply { setPadding(0, 0, 0, dp(8)) }

    init {
        col.addView(meterCard(tr("Скорость", "Speed"), speed, tr("км/ч", "km/h"), speedNote, graph, measure, null), gap())
        col.addView(meterCard(tr("Шум", "Noise"), noise, tr("дБ", "dB"), noiseNote, noiseGraph, listen) { correction() }, gap())
        col.addView(card(4).apply {
            addView(Switch(context).apply {
                text = tr("Энергосбережение", "Power saving"); textSize = 17f; setTextColor(look.text); minHeight = dp(48); isChecked = prefs.saver
                fun tint(on: Int, off: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(on, off))
                thumbTintList = tint(ACCENT, 0xFFA7B0B9.toInt()); trackTintList = tint(Look.alpha(ACCENT, 0x80), 0x80808A94.toInt())
                setOnCheckedChangeListener { _, on ->
                    prefs.saver = on; onSaver(); saverText()
                    if (on) { if (!byHand) stopGps(); if (!byEar) stopMic() } else if (active) start()
                }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(saverNote)
        }, gap())
        scroll.addView(col); addView(scroll, LayoutParams(-1, -1))
        saverText(); showSpeed(); showNoise()
    }

    private fun number() = text(60f).apply { typeface = BOLD; text = "—"; includeFontPadding = false; look.glow(this, look.accent, 14); setPadding(dp(22), dp(16), dp(22), dp(16)) } // room for the glow

    private fun meterCard(title: String, value: TextView, unit: String, note: TextView, g: Graph, b: View, more: (() -> Unit)?) = card().apply {
        clipChildren = false
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(15f, look.muted).apply { text = title }, LinearLayout.LayoutParams(0, -2, 1f))
            if (more != null) addView(text(22f, look.muted).apply { text = "⋮"; gravity = Gravity.CENTER; contentDescription = tr("Поправка", "Correction"); setOnClickListener { more() } }, LinearLayout.LayoutParams(dp(40), dp(32)))
        }, LinearLayout.LayoutParams(-1, dp(32)))
        addView(LinearLayout(context).apply {
            gravity = Gravity.BOTTOM; clipChildren = false
            addView(value, LinearLayout.LayoutParams(-2, -2).apply { setMargins(-dp(22), -dp(12), -dp(22), -dp(12)) })
            addView(text(17f, look.muted).apply { text = unit; setPadding(dp(8), 0, 0, dp(9)) })
        })
        addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        addView(FrameLayout(context).apply { addView(g, LayoutParams(-1, -1)); addView(b, LayoutParams(-2, dp(44), Gravity.CENTER)) }, LinearLayout.LayoutParams(-1, dp(120)).apply { topMargin = dp(8) })
    }

    private fun saverText() { saverNote.text = if (prefs.saver) tr("Переливы и живые обои замерли, GPS и микрофон только по кнопке", "Moving light and live wallpapers stand still, GPS and microphone only on request") else tr("Остановить переливы, живые обои, GPS и микрофон", "Stop moving light, live wallpapers, GPS and microphone") }

    override fun onEnter() { start(); ui.removeCallbacks(beat); ui.post(beat) }
    override fun onLeave() { byHand = false; byEar = false; stopGps(); stopMic(); ui.removeCallbacks(beat) }
    override fun top() = scroll.scrollTo(0, 0)
    override fun onShimmer() { graph.invalidate(); noiseGraph.invalidate(); Flow.color(Flow.t / 7).let { look.glow(speed, it, 14); look.glow(noise, it, 14) } }

    private fun may(p: String) = act.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun start() {
        if (may(Manifest.permission.ACCESS_FINE_LOCATION) && (!prefs.saver || byHand)) gps()
        if (may(Manifest.permission.RECORD_AUDIO) && (!prefs.saver || byEar)) mic()
        showSpeed(); showNoise()
    }
    private val beat = object : Runnable { override fun run() { if (!active) return; showSpeed(); graph.invalidate(); ui.postDelayed(this, 1000) } }

    // ------------------------------------------------------------------ speed

    private val onGps = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            lastFix = SystemClock.elapsedRealtime()
            val v = if (l.hasSpeed()) l.speed * 3.6f else 0f
            graph.add(lastFix, if (v < 1.5f) 0f else v) // a phone at rest drifts a little
            showSpeed()
        }
        // abstract before Android 11
        @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    @SuppressLint("MissingPermission")
    private fun gps() {
        if (gpsOn || !active) return
        gpsOn = runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, onGps); true }.getOrDefault(false)
        showSpeed()
    }
    private fun stopGps() { lm.removeUpdates(onGps); gpsOn = false; if (active) showSpeed() }

    private fun showSpeed() {
        val fresh = gpsOn && lastFix > 0 && SystemClock.elapsedRealtime() - lastFix < 5000
        speed.text = if (fresh) "${graph.last().roundToInt()}" else "—"
        measure.visibility = if (gpsOn) GONE else VISIBLE
        graph.visibility = if (gpsOn || graph.any()) VISIBLE else INVISIBLE
        speedNote.text = when {
            !may(Manifest.permission.ACCESS_FINE_LOCATION) -> tr("Нужно точное местоположение", "Needs the precise location")
            !gpsOn -> tr("GPS выключен", "GPS is off")
            !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> tr("Местоположение выключено", "Location is turned off")
            !fresh -> tr("Ищу спутники…", "Looking for satellites…")
            else -> tr("макс. ${graph.top().roundToInt()} за 5 минут", "max ${graph.top().roundToInt()} in 5 minutes")
        }
    }

    // ------------------------------------------------------------------ noise

    private fun mic() {
        if (meter != null || !active) return
        energy = 0.0; parts = 0; loudest = 0.0; level = 0.0; micFailed = false
        lateinit var m: Meter
        m = Meter { p -> ui.post { if (meter === m) { if (p == null) { stopMic(); micFailed = true } else heard(p) ; showNoise() } } }
        meter = m; m.start(); showNoise()
    }
    private fun stopMic() { meter?.quit(); meter = null; if (active) showNoise() }

    private fun db(p: Double) = 10 * log10(p) + 90 + prefs.noiseShift

    /** [p]: power of an eighth of a second, 1 = 90 dB. */
    private fun heard(p: Double) {
        energy += p; parts++
        level = if (parts == 1) p else level * 0.7 + p * 0.3
        loudest = maxOf(loudest, level)
        if (parts % 2 == 0) noiseGraph.add(SystemClock.elapsedRealtime(), db(level).toFloat())
    }

    private fun showNoise() {
        val on = meter != null && parts > 0
        // two decimals of a second are enough for the eye
        if (!on || parts % 3 == 1) noise.text = if (on) "${db(level).roundToInt()}" else "—"
        listen.visibility = if (meter != null) GONE else VISIBLE
        noiseGraph.visibility = if (meter != null || noiseGraph.any()) VISIBLE else INVISIBLE
        noiseNote.text = when {
            !may(Manifest.permission.RECORD_AUDIO) -> tr("Нужен микрофон. Звук не записывается", "Needs the microphone. Nothing is recorded")
            micFailed -> tr("Микрофон занят или выключен", "The microphone is busy or turned off")
            meter == null -> tr("Микрофон выключен", "The microphone is off")
            !on -> tr("Слушаю…", "Listening…")
            else -> (db(energy / parts).roundToInt() to db(loudest).roundToInt()).let { (a, m) -> tr("${words(db(level))} · среднее $a · макс. $m", "${words(db(level))} · average $a · max $m") }
        }
    }

    private fun words(d: Double) = when {
        d < 30 -> tr("очень тихо", "very quiet"); d < 45 -> tr("тихо", "quiet"); d < 60 -> tr("как разговор", "like a talk")
        d < 75 -> tr("шумно", "noisy"); d < 85 -> tr("громко", "loud"); else -> tr("вредно для слуха", "harmful to hearing")
    }

    /** Phones hear differently: the reading can be moved to that of a real meter. */
    private fun correction() {
        val p = NumberPicker(act).apply { minValue = 0; maxValue = 60; displayedValues = Array(61) { (it - 30).let { d -> if (d > 0) "+$d" else if (d < 0) "−${-d}" else "0" } }; value = prefs.noiseShift + 30; wrapSelectorWheel = false }
        AlertDialog.Builder(act).setTitle(tr("Поправка, дБ", "Correction, dB")).setMessage(tr("Телефон измеряет приблизительно. Если есть прибор, сравни и подправь", "A phone measures roughly. If you have a real meter, compare and correct"))
            .setView(p).setPositiveButton(tr("Готово", "Done")) { _, _ -> prefs.noiseShift = p.value - 30; noises.clear(); showNoise() }.setNegativeButton(tr("Отмена", "Cancel"), null).show()
    }

    companion object {
        const val REQ_MIC = 9
        private const val SPAN = 5 * 60_000L
        // they outlive a change of the theme
        private val speeds = ArrayList<Pair<Long, Float>>()
        private val noises = ArrayList<Pair<Long, Float>>()
    }
}

/** Measures the loudness as the ear hears it (A-weighting). The sound itself is thrown away at once. [onPower] gets null when the microphone gives nothing. */
class Meter(private val onPower: (Double?) -> Unit) : Thread("noise") {
    @Volatile private var going = true
    fun quit() { going = false }

    @SuppressLint("MissingPermission")
    override fun run() {
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), BLOCK * 4)
        // Android asks phones to give this source without automatic gain, and 90 dB as an RMS of 2500
        val r = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull()
        try {
            if (r == null || r.state != AudioRecord.STATE_INITIALIZED) return onPower(null)
            r.startRecording()
            val buf = ShortArray(BLOCK); val w = Weighting(); var n = 0; var silent = 0
            while (going) {
                val got = r.read(buf, 0, BLOCK)
                if (got <= 0) return onPower(null)
                var sum = 0.0; var any = false
                for (i in 0 until got) { if (buf[i].toInt() != 0) any = true; val v = w.next(buf[i].toDouble()); sum += v * v }
                silent = if (any) 0 else silent + 1
                if (silent > 16) return onPower(null) // only zeros: another app or the privacy switch holds the microphone
                if (n++ > 2 && any) onPower((sqrt(sum / got) / 2500).pow(2).coerceAtLeast(1e-9)) // the first moments hold a click
            }
        } catch (_: RuntimeException) { onPower(null) } finally { runCatching { r?.stop() }; r?.release() }
    }

    /** The A curve as a digital filter for 48 kHz. */
    class Weighting {
        private val z = DoubleArray(6)
        fun next(x: Double): Double {
            val y = B[0] * x + z[0]
            for (i in 0 until 5) z[i] = B[i + 1] * x - A[i + 1] * y + z[i + 1]
            z[5] = B[6] * x - A[6] * y
            return y
        }
        private companion object {
            val B = doubleArrayOf(0.2343017922995132, -0.4686035845990264, -0.2343017922995132, 0.9372071691980528, -0.2343017922995132, -0.4686035845990264, 0.2343017922995132)
            val A = doubleArrayOf(1.0, -4.113043408775872, 6.553121752655049, -4.990849294163383, 1.7857373029375754, -0.24619059531948789, 0.011224250033231334)
        }
    }
    private companion object { const val RATE = 48_000; const val BLOCK = 6000 }
}

/** The last minutes of a measurement; the scale begins at [low] and ends at the first of [tops] that is high enough. */
@SuppressLint("ViewConstructor")
class Graph(ctx: Context, private val points: ArrayList<Pair<Long, Float>>, private val span: Long, private val low: Int, private val tops: List<Int>, private val pause: Long) : View(ctx) {
    private val look = Look.now
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.5f).toFloat(); strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND; color = look.accent }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.alpha(look.text, 0x22); strokeWidth = 1f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.muted; textSize = dp(11).toFloat() }
    fun add(t: Long, v: Float) { points += t to v; while (points.isNotEmpty() && points[0].first < t - span) points.removeAt(0); invalidate() }
    fun last() = points.lastOrNull()?.second ?: 0f
    fun top() = points.maxOfOrNull { it.second } ?: 0f
    fun any() = points.isNotEmpty() && points.last().first > SystemClock.elapsedRealtime() - span
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Look.alpha(look.accent, 0x50), Look.alpha(look.accent, 0), Shader.TileMode.CLAMP) }
    override fun onDraw(c: Canvas) {
        val now = SystemClock.elapsedRealtime(); val pad = dp(6).toFloat(); val h = height - 2 * pad
        val most = tops.firstOrNull { it >= top() } ?: tops.last()
        for (i in 0..2) (pad + h * i / 2).let { c.drawLine(0f, it, width.toFloat(), it, grid) }
        c.drawText("$most", 0f, pad + label.textSize + 2, label)
        c.drawText("${(most + low) / 2}", 0f, pad + h / 2 + label.textSize + 2, label)
        if (look.neon) line.apply { val k = if (Flow.on) Flow.color(Flow.t / 7) else look.accent; color = Look.blend(k, -1, 0.25f); setShadowLayer(dp(6).toFloat(), 0f, 0f, k) }
        fun x(t: Long) = width * (1 - (now - t) / span.toFloat())
        fun y(v: Float) = pad + h * (1 - ((v - low) / (most - low)).coerceIn(0f, 1f))
        var i = 0
        while (i < points.size) { // a pause in the measurement leaves a gap
            var j = i; while (j + 1 < points.size && points[j + 1].first - points[j].first < pause) j++
            val p = Path().apply { moveTo(x(points[i].first), y(points[i].second)); for (n in i + 1..j) lineTo(x(points[n].first), y(points[n].second)) }
            if (j > i) { c.drawPath(Path(p).apply { lineTo(x(points[j].first), pad + h); lineTo(x(points[i].first), pad + h); close() }, fill); c.drawPath(p, line) }
            i = j + 1
        }
    }
}

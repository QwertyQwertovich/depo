package de.perron

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val BOLD: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/** Swipe right: speed, power saving, weather and departures. Works only while it is on the screen. */
@SuppressLint("ViewConstructor")
class Board(private val act: Activity, private val onSaver: () -> Unit) : FrameLayout(act) {
    private val look = Look.now
    private val prefs = Prefs(act)
    private val ui = Handler(Looper.getMainLooper())
    private val lm = act.getSystemService(LocationManager::class.java)
    private var active = false
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(dp(16), dp(8), dp(16), dp(24)) }
    private val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

    private val speed = text(44f).apply { typeface = BOLD; text = "—"; look.glow(this, look.accent, 14); setPadding(dp(22), 0, dp(22), 0) } // room for the glow
    private val speedNote = text(13f, look.muted)
    private val graph = SpeedGraph(act)
    private val measure = button(tr("Измерить", "Measure")) { if (allowed(true)) { byHand = true; gps() } else ask() }
    private var byHand = false
    private var gpsOn = false
    private var lastFix = 0L

    private val now = text(30f).apply { typeface = BOLD }
    private val nowIcon = Sky(act)
    private val nowNote = text(14f, look.muted)
    private val hours = Hours(act)
    private val hoursRow = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(hours, LayoutParams(-2, -1)) }
    private val days = Days(act)
    private val askPlace = button(tr("Разрешить местоположение", "Allow location")) { ask() }
    private var weather = Weather.load(prefs.weather)
    private var weatherBusy = false
    private var weatherError = false

    private val boards = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private var stops = Stop.load(prefs.stops)
    private class Got(val at: Long, val list: List<Departure>?, val failed: Boolean)
    private val got = HashMap<String, Got>()
    private val busy = HashSet<String>()
    private var tick = 0
    private var retryAt = 0L
    private val saverNote = text(13f, look.muted).apply { setPadding(0, 0, 0, dp(8)) }

    init {
        background = look.listBack(); isClickable = true; visibility = View.INVISIBLE
        col.addView(card().apply {
            val left = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                addView(LinearLayout(context).apply { gravity = Gravity.BOTTOM; clipChildren = false; addView(speed, LinearLayout.LayoutParams(-2, -2).apply { marginStart = -dp(22); marginEnd = -dp(22) }); addView(text(15f, look.muted).apply { text = tr("км/ч", "km/h"); setPadding(dp(6), 0, 0, dp(9)) }) })
                addView(speedNote)
            }
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; clipChildren = false; shine()
                addView(left, LinearLayout.LayoutParams(dp(150), -2))
                addView(FrameLayout(context).apply { addView(graph, LayoutParams(-1, -1)); addView(measure, LayoutParams(-2, dp(44), Gravity.CENTER)) }, LinearLayout.LayoutParams(0, dp(92), 1f))
            }, shineRow())
        }, gap())
        col.addView(card(4).apply {
            addView(Switch(context).apply {
                text = tr("Энергосбережение", "Power saving"); textSize = 17f; setTextColor(look.text); minHeight = dp(48); isChecked = prefs.saver
                fun tint(on: Int, off: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(on, off))
                thumbTintList = tint(ACCENT, 0xFFA7B0B9.toInt()); trackTintList = tint(Look.alpha(ACCENT, 0x80), 0x80808A94.toInt())
                setOnCheckedChangeListener { _, on -> prefs.saver = on; onSaver(); saverText(); if (on && !byHand) stopGps() else if (active) start() }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(saverNote)
        }, gap())
        col.addView(card().apply {
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; shine()
                addView(nowIcon, LinearLayout.LayoutParams(dp(70), dp(70)).apply { setMargins(-dp(12), -dp(12), -dp(12), -dp(12)) }); addView(now.apply { setPadding(dp(12), 0, dp(14), 0) }); addView(nowNote, LinearLayout.LayoutParams(0, -2, 1f))
            }, shineRow())
            addView(askPlace, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            addView(hoursRow, LinearLayout.LayoutParams(-1, dp(118)).apply { topMargin = dp(8) })
            addView(days, LinearLayout.LayoutParams(-1, dp(104)).apply { topMargin = dp(8) })
        }, gap())
        col.addView(boards)
        col.addView(button(tr("+ Остановка", "+ Stop")) { findStop() }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(2) })
        col.addView(text(12f, look.muted).apply { text = tr("Данные: Transitous, Open-Meteo.com", "Data: Transitous, Open-Meteo.com"); gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) })
        scroll.addView(col); addView(scroll, LayoutParams(-1, -1))
        saverText(); showWeather(); showSpeed(); showStops()
    }

    // ------------------------------------------------------------------ parts

    private fun saverText() { saverNote.text = if (prefs.saver) tr("Переливы и живые обои замерли, GPS только по кнопке", "Moving light and live wallpapers stand still, GPS only on request") else tr("Остановить переливы, живые обои и GPS", "Stop moving light, live wallpapers and GPS") }

    private fun text(size: Float, color: Int = look.text) = TextView(act).apply { textSize = size; setTextColor(color) }
    private fun gap() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    /** A row as large as the card, so that the glow in it is not cut off at the card's padding. */
    private fun LinearLayout.shine() { setPadding(dp(14), dp(14), dp(14), dp(14)); clipToPadding = false }
    private fun shineRow() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(-dp(14), -dp(14), -dp(14), -dp(14)) }
    private fun card(pad: Int = 14) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL; clipToPadding = false; setPadding(dp(16), dp(pad), dp(16), dp(pad))
        background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(Look.alpha(look.text, if (look.light) 0x0F else 0x12)); if (look.neon) setStroke(dp(1), Look.alpha(look.accent, 0x38)) }
    }
    private fun button(s: String, f: () -> Unit) = text(15f, ACCENT).apply {
        text = s; typeface = BOLD; gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0); background = round(Look.alpha(look.accent, 0x24), 22f); setOnClickListener { f() }
    }

    // ------------------------------------------------------------------ life

    /** The panel comes on the screen. */
    fun enter() {
        if (active) return
        active = true; tick = 0
        start(); ui.removeCallbacks(beat); ui.post(beat)
    }
    /** It is gone, or the launcher is covered: nothing goes on. */
    fun leave() { if (!active) return; active = false; byHand = false; stopGps(); ui.removeCallbacks(beat) }
    fun top() = scroll.scrollTo(0, 0)

    private fun start() {
        showSpeed()
        if (allowed(true) && (!prefs.saver || byHand)) gps()
        loadWeather(); stops.forEach { loadStop(it) }
    }

    private val beat = object : Runnable {
        override fun run() {
            if (!active) return
            showSpeed()
            if (tick % 10 == 0) showStops()
            if (tick > 0 && tick % 60 == 0 && !prefs.saver) { stops.forEach { loadStop(it) }; loadWeather() }
            tick++
            ui.postDelayed(this, 1000)
        }
    }

    fun shimmer() {
        if (visibility != VISIBLE || alpha <= 0) return
        background.invalidateSelf(); graph.invalidate(); hours.invalidate()
        look.glow(speed, Flow.color(Flow.t / 7), 14)
    }

    /** True when the finger is on the hours and they can still move that way. */
    fun ownSwipe(x: Float, y: Float, dx: Float): Boolean {
        if (hoursRow.visibility != VISIBLE) return false
        val at = IntArray(2); val me = IntArray(2); hoursRow.getLocationInWindow(at); getLocationInWindow(me)
        val top = at[1] - me[1]
        return y >= top && y < top + hoursRow.height && hoursRow.canScrollHorizontally(if (dx < 0) 1 else -1)
    }

    // ------------------------------------------------------------------ place and speed

    private fun allowed(fine: Boolean) = act.checkSelfPermission(if (fine) Manifest.permission.ACCESS_FINE_LOCATION else Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun ask() = act.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_PLACE)

    private val onGps = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            lastFix = SystemClock.elapsedRealtime()
            val v = if (l.hasSpeed()) l.speed * 3.6f else 0f
            graph.add(lastFix, if (v < 1.5f) 0f else v) // a phone at rest drifts a little
            showSpeed(); place(l)
        }
        // abstract before Android 11
        @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }
    private val onPlace = object : LocationListener {
        override fun onLocationChanged(l: Location) { lm.removeUpdates(this); place(l) }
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
    private fun stopGps() { lm.removeUpdates(onGps); lm.removeUpdates(onPlace); gpsOn = false; if (active) showSpeed() }

    private fun showSpeed() {
        val fresh = gpsOn && lastFix > 0 && SystemClock.elapsedRealtime() - lastFix < 5000
        speed.text = if (fresh) "${graph.last().roundToInt()}" else "—"
        measure.visibility = if (gpsOn) GONE else VISIBLE
        graph.visibility = if (gpsOn || graph.any()) VISIBLE else INVISIBLE
        speedNote.text = when {
            !allowed(true) -> tr("Нужно точное местоположение", "Needs the precise location")
            !gpsOn -> tr("GPS выключен", "GPS is off")
            !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> tr("Местоположение выключено", "Location is turned off")
            !fresh -> tr("Ищу спутники…", "Looking for satellites…")
            else -> tr("макс. ${graph.top().roundToInt()} за 5 мин", "max ${graph.top().roundToInt()} in 5 min")
        }
    }

    // ------------------------------------------------------------------ weather

    @SuppressLint("MissingPermission")
    private fun loadWeather() {
        askPlace.visibility = if (allowed(false)) GONE else VISIBLE
        if (!allowed(false)) return showWeather()
        val best = lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.elapsedRealtimeNanos }
        if (best != null) place(best)
        if (best == null || SystemClock.elapsedRealtimeNanos() - best.elapsedRealtimeNanos > 3600_000_000_000L)
            runCatching { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 0f, onPlace) }
        showWeather()
    }

    private fun place(l: Location) {
        val w = weather; val far = FloatArray(1)
        if (w != null) Location.distanceBetween(w.lat, w.lon, l.latitude, l.longitude, far)
        if (weatherBusy || SystemClock.elapsedRealtime() < retryAt || w != null && System.currentTimeMillis() - w.at < 30 * 60_000 && far[0] < 10_000) return
        weatherBusy = true
        val la = l.latitude; val lo = l.longitude
        io.execute {
            val r = runCatching { Weather.fetch(la, lo) }
            ui.post {
                weatherBusy = false; weatherError = r.isFailure
                r.onSuccess { weather = it; prefs.weather = it.save() }.onFailure { retryAt = SystemClock.elapsedRealtime() + 60_000 }
                showWeather()
            }
        }
    }

    private fun showWeather() {
        val w = weather?.takeIf { System.currentTimeMillis() - it.at < 12 * 3600_000 }
        for (v in listOf(hoursRow, days, now, nowIcon)) v.visibility = if (w == null) GONE else VISIBLE
        if (w == null) { nowNote.text = if (weatherError) tr("Погода: нет связи", "Weather: no connection") else if (allowed(false)) tr("Узнаю погоду…", "Getting the weather…") else tr("Для погоды нужно местоположение", "The weather needs your location"); return }
        // an older forecast still knows this hour
        val t = System.currentTimeMillis(); val old = t - w.at > 3600_000
        val h = w.hours.lastOrNull { it.time <= t }
        now.text = degrees(if (old && h != null) h.temp else w.temp)
        nowIcon.set(if (old && h != null) h.code else w.code, if (old && h != null) h.day else w.isDay)
        nowNote.text = Weather.words(if (old && h != null) h.code else w.code) + if (old) tr("\nПрогноз от ", "\nForecast of ") + clock(w.at, w.zone) else
            tr("\nОщущается ${degrees(w.feels)}, ветер ${(w.wind / 3.6).roundToInt()} м/с", "\nFeels like ${degrees(w.feels)}, wind ${w.wind.roundToInt()} km/h")
        hours.set(w.hours.filter { it.time > t - 3600_000 }.take(25), w.zone)
        days.set(w.days.filter { it.time > t - 24 * 3600_000 }, w.zone)
    }

    // ------------------------------------------------------------------ departures

    private fun loadStop(s: Stop) {
        if (got[s.id]?.let { SystemClock.elapsedRealtime() - it.at < 25_000 } == true || !busy.add(s.id)) return
        io.execute {
            val r = runCatching { Departure.fetch(s, if (s.ways.isEmpty()) 20 else 90) }
            ui.post { busy -= s.id; got[s.id] = Got(SystemClock.elapsedRealtime(), r.getOrNull() ?: got[s.id]?.list, r.isFailure); showStops() }
        }
    }

    private fun showStops() {
        boards.removeAllViews()
        for (s in stops) boards.addView(card().apply {
            val g = got[s.id]
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(17f).apply { text = s.name; typeface = BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; if (look.neon) setTextColor(look.accent) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(text(22f, look.muted).apply { text = "⋮"; gravity = Gravity.CENTER; contentDescription = tr("Настроить остановку", "Stop settings"); setOnClickListener { stopMenu(s, it) } }, LinearLayout.LayoutParams(dp(40), dp(36)))
            })
            val t = System.currentTimeMillis()
            val l = g?.list?.filter { it.time > t - 30_000 && (s.ways.isEmpty() || it.way in s.ways) }?.take(6)
            if (l.isNullOrEmpty()) addView(text(14f, look.muted).apply {
                text = when { g == null -> tr("Загружаю…", "Loading…"); g.failed -> tr("Нет связи", "No connection"); else -> tr("В ближайшее время отправлений нет", "No departures soon") }
            }) else {
                l.forEach { addView(row(it, t), LinearLayout.LayoutParams(-1, dp(36))) }
                if (g.failed) addView(text(12f, look.muted).apply { text = tr("Нет связи, показано последнее", "No connection, showing the last data") })
            }
        }, gap())
    }

    private fun row(d: Departure, t: Long) = LinearLayout(act).apply {
        gravity = Gravity.CENTER_VERTICAL
        val c = if (d.color == 0 || d.color == Color.BLACK) look.mix(0.5f) else d.color
        addView(text(14f, if (Color.luminance(c) > 0.45f) Color.BLACK else -1).apply { text = d.line; typeface = BOLD; gravity = Gravity.CENTER; maxLines = 1; setPadding(dp(6), 0, dp(6), 0); background = round(c or (0xFF shl 24), 7f); minWidth = dp(40) }, LinearLayout.LayoutParams(-2, dp(24)))
        addView(text(15f).apply { text = d.head; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(10), 0, dp(8), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (d.live && d.late != 0 && !d.cancelled) addView(text(13f, if (d.late > 1) 0xFFFF7A5C.toInt() else 0xFF5FD08A.toInt()).apply { text = if (d.late > 0) "+${d.late}" else "−${-d.late}"; setPadding(0, 0, dp(8), 0) })
        val m = ((d.time - t) / 60_000).toInt()
        addView(text(16f, if (d.live) ACCENT else look.text).apply {
            typeface = BOLD; gravity = Gravity.END; minWidth = dp(56)
            text = when { d.cancelled -> tr("отменён", "cancelled"); m < 1 -> tr("сейчас", "now"); m < 60 -> tr("$m мин", "$m min"); else -> clock(d.time, ZoneId.systemDefault()) }
            if (d.cancelled) setTextColor(0xFFFF7A5C.toInt())
        })
        if (d.cancelled) alpha = 0.6f
        contentDescription = "${d.line} ${d.head}, ${clock(d.time, ZoneId.systemDefault())}"
    }

    private fun keep(l: List<Stop>) { stops = l; prefs.stops = Stop.save(l); showStops() }

    private fun stopMenu(s: Stop, v: View) = PopupMenu(act, v, Gravity.END).apply {
        menu.add(tr("Направления", "Directions")).setOnMenuItemClickListener { ways(s); true }
        if (stops.firstOrNull() !== s) menu.add(tr("Выше", "Move up")).setOnMenuItemClickListener { val i = stops.indexOf(s); keep(stops.toMutableList().apply { removeAt(i); add(i - 1, s) }); true }
        menu.add(tr("Убрать", "Remove")).setOnMenuItemClickListener { keep(stops.filter { it.id != s.id }); true }
    }.show()

    /** Lines and directions of the next hours, to tick the wanted ones. */
    private fun ways(s: Stop) {
        Toast.makeText(act, tr("Загружаю направления…", "Loading directions…"), Toast.LENGTH_SHORT).show()
        io.execute {
            val r = runCatching { Departure.fetch(s, 150) }
            ui.post {
                if (act.isFinishing || act.isDestroyed) return@post
                val l = r.getOrNull() ?: return@post Toast.makeText(act, tr("Нет связи", "No connection"), Toast.LENGTH_SHORT).show()
                // chosen ones stay in the list even if they do not run right now
                val all = (l.map { it.way } + s.ways).distinct().sortedWith(compareBy({ it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 9999 }, { it }))
                val on = BooleanArray(all.size) { all[it] in s.ways }
                AlertDialog.Builder(act).setTitle(s.name).setMultiChoiceItems(all.toTypedArray(), on) { _, i, v -> on[i] = v }
                    .setPositiveButton(tr("Готово", "Done")) { _, _ ->
                        val n = Stop(s.id, s.name, all.filterIndexed { i, _ -> on[i] }.toSet())
                        got -= s.id; keep(stops.map { if (it.id == s.id) n else it }); loadStop(n)
                    }
                    .setNeutralButton(tr("Показывать все", "Show all")) { _, _ -> val n = Stop(s.id, s.name, emptySet()); got -= s.id; keep(stops.map { if (it.id == s.id) n else it }); loadStop(n) }.show()
            }
        }
    }

    private fun findStop() {
        val found = ArrayList<Stop.Companion.Found>()
        val names = ArrayAdapter<String>(act, android.R.layout.simple_list_item_1)
        val note = text(14f, look.muted).apply { setPadding(dp(24), dp(4), dp(24), dp(8)); text = tr("Название остановки, лучше с городом", "Name of the stop, best with the city") }
        val field = EditText(act).apply { isSingleLine = true; textSize = 17f; hint = tr("Остановка", "Stop"); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; imeOptions = EditorInfo.IME_ACTION_SEARCH }
        val list = ListView(act).apply { adapter = names }
        val dialog = AlertDialog.Builder(act).setTitle(tr("Добавить остановку", "Add a stop")).setView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(field, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(20), dp(8), dp(20), 0) }); addView(note); addView(list, LinearLayout.LayoutParams(-1, dp(300)))
        }).create()
        var asked = ""
        val go = Runnable {
            val q = field.text.toString().trim()
            if (q.length < 3 || q == asked) return@Runnable
            asked = q; note.text = tr("Ищу…", "Searching…")
            io.execute {
                val r = runCatching { Stop.search(q, weather) }
                ui.post {
                    if (q != asked) return@post // a newer search is running
                    found.clear(); names.clear()
                    r.onSuccess { found += it; names.addAll(it.map { f -> if (f.area.isEmpty() || f.area in f.name) f.name else "${f.name} (${f.area})" }) }.onFailure { asked = "" }
                    note.text = if (r.isFailure) tr("Нет связи", "No connection") else if (found.isEmpty()) tr("Ничего не нашлось", "Nothing found") else tr("Выбери остановку", "Choose a stop")
                }
            }
        }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable) { ui.removeCallbacks(go); ui.postDelayed(go, 700) }
        })
        field.setOnEditorActionListener { _, _, _ -> ui.removeCallbacks(go); go.run(); true }
        list.setOnItemClickListener { _, _, p, _ ->
            val f = found.getOrNull(p) ?: return@setOnItemClickListener
            dialog.dismiss()
            if (stops.any { it.id == f.id }) return@setOnItemClickListener
            val s = Stop(f.id, f.name, emptySet())
            keep(stops + s); loadStop(s); ways(s)
        }
        dialog.setOnDismissListener { ui.removeCallbacks(go) }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show(); field.requestFocus()
    }

    companion object {
        const val REQ_PLACE = 7
        private val io = Executors.newFixedThreadPool(2)
        fun degrees(t: Double) = t.roundToInt().let { if (it < 0) "−${-it}°" else "$it°" }
        fun clock(t: Long, z: ZoneId): String = Instant.ofEpochMilli(t).atZone(z).let { "%d:%02d".format(it.hour, it.minute) }
    }
}

/** The speed of the last five minutes. */
class SpeedGraph(ctx: android.content.Context) : View(ctx) {
    private val look = Look.now
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.5f).toFloat(); strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND; color = look.accent }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.alpha(look.text, 0x22); strokeWidth = 1f }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.muted; textSize = dp(11).toFloat() }
    fun add(t: Long, v: Float) { points += t to v; while (points.isNotEmpty() && points[0].first < t - SPAN) points.removeAt(0); invalidate() }
    fun last() = points.lastOrNull()?.second ?: 0f
    fun top() = points.maxOfOrNull { it.second } ?: 0f
    fun any() = points.isNotEmpty() && points.last().first > SystemClock.elapsedRealtime() - SPAN
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Look.alpha(look.accent, 0x50), Look.alpha(look.accent, 0), Shader.TileMode.CLAMP) }
    override fun onDraw(c: Canvas) {
        val now = SystemClock.elapsedRealtime(); val pad = dp(6).toFloat(); val h = height - 2 * pad
        val most = listOf(10, 20, 40, 60, 80, 120, 160, 200, 300, 400, 1200).first { it >= top() }
        for (i in 0..2) (pad + h * i / 2).let { c.drawLine(0f, it, width.toFloat(), it, grid) }
        c.drawText("$most", 0f, pad + label.textSize + 2, label)
        if (look.neon) line.apply { val k = if (Flow.on) Flow.color(Flow.t / 7) else look.accent; color = Look.blend(k, -1, 0.25f); setShadowLayer(dp(6).toFloat(), 0f, 0f, k) }
        fun x(t: Long) = width * (1 - (now - t) / SPAN.toFloat())
        fun y(v: Float) = pad + h * (1 - v / most)
        var i = 0
        while (i < points.size) { // a pause in the measurement leaves a gap
            var j = i; while (j + 1 < points.size && points[j + 1].first - points[j].first < 8000) j++
            val p = Path().apply { moveTo(x(points[i].first), y(points[i].second)); for (n in i + 1..j) lineTo(x(points[n].first), y(points[n].second)) }
            if (j > i) { c.drawPath(Path(p).apply { lineTo(x(points[j].first), pad + h); lineTo(x(points[i].first), pad + h); close() }, fill); c.drawPath(p, line) }
            i = j + 1
        }
    }
    private companion object { const val SPAN = 5 * 60_000L; val points = ArrayList<Pair<Long, Float>>() }
}

/** Weather signs drawn with thin lines, like the neon icons. */
object Sign {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private const val SUN = 0xFFFFC94A.toInt(); private const val MOON = 0xFFB9A6FF.toInt(); private const val RAIN = 0xFF45B8FF.toInt(); private const val SNOW = 0xFFBFEFFF.toInt()
    fun draw(c: Canvas, x: Float, y: Float, s: Float, code: Int, day: Boolean) {
        val look = Look.now; val u = s / 24f
        fun pen(col: Int) { p.color = if (look.light) Look.blend(col, Color.BLACK, 0.3f) else col; p.strokeWidth = 1.7f * u; if (look.neon) p.setShadowLayer(3.5f * u, 0f, 0f, col) else p.clearShadowLayer() }
        c.save(); c.translate(x, y)
        fun orb(cx: Float, cy: Float, r: Float) {
            if (day) {
                pen(SUN); c.drawCircle(cx * u, cy * u, r * u, p)
                for (k in 0 until 8) { val a = k * Math.PI / 4; val f = cos(a).toFloat(); val g = sin(a).toFloat(); c.drawLine((cx + f * (r + 2)) * u, (cy + g * (r + 2)) * u, (cx + f * (r + 3.7f)) * u, (cy + g * (r + 3.7f)) * u, p) }
            } else {
                pen(MOON); val q = r + 1.5f
                c.drawPath(Path().apply { arcTo(RectF((cx - q) * u, (cy - q) * u, (cx + q) * u, (cy + q) * u), -60f, -240f, true); quadTo((cx + 0.2f * q) * u, (cy + 0.1f * q) * u, (cx + q * 0.5f) * u, (cy - q * 0.866f) * u); close() }, p)
            }
        }
        fun cloud(dy: Float) {
            pen(if (look.light) 0xFF66727E.toInt() else 0xFFCFD8E6.toInt())
            c.drawPath(Path().apply {
                moveTo(7f * u, (17 + dy) * u); arcTo(RectF(3f * u, (10 + dy) * u, 10f * u, (17 + dy) * u), 90f, 170f); arcTo(RectF(7f * u, (5 + dy) * u, 16.5f * u, (14.5f + dy) * u), 195f, 140f)
                arcTo(RectF(13.5f * u, (9 + dy) * u, 21.5f * u, (17 + dy) * u), -80f, 170f); close()
            }, p)
        }
        fun drops(col: Int, slant: Float, len: Float) { pen(col); for (k in 0..2) { val a = 8f + 4 * k; c.drawLine(a * u, 18f * u, (a - slant) * u, (18 + len) * u, p) } }
        when (code) {
            0 -> orb(12f, 12f, 4.5f)
            1, 2 -> { orb(16f, 7f, 2.8f); cloud(3f) }
            45, 48 -> { cloud(-3f); for (k in 0..1) c.drawLine((5 + k * 2) * u, (17.5f + 3 * k) * u, (19 - k * 2) * u, (17.5f + 3 * k) * u, p) }
            in 51..57 -> { cloud(-2f); drops(RAIN, 0.6f, 1.6f) }
            in 61..67, in 80..82 -> { cloud(-2f); drops(RAIN, 1.6f, 4f) }
            in 71..77, 85, 86 -> { cloud(-2f); pen(SNOW); for (k in 0..2) c.drawCircle((8 + 4 * k) * u, (if (k == 1) 21f else 18.8f) * u, 0.6f * u, p) }
            in 95..99 -> { cloud(-2f); pen(SUN); c.drawPath(Path().apply { moveTo(13f * u, 15f * u); lineTo(10.5f * u, 18.8f * u); lineTo(13.5f * u, 18.8f * u); lineTo(11f * u, 22.5f * u) }, p) }
            else -> cloud(1f)
        }
        c.restore()
    }
}

class Sky(ctx: android.content.Context) : View(ctx) {
    private var code = 3; private var day = true
    init { setLayerType(LAYER_TYPE_HARDWARE, null) }
    fun set(c: Int, d: Boolean) { code = c; day = d; invalidate() }
    override fun onDraw(c: Canvas) = (width * 12 / 70f).let { Sign.draw(c, it, it, width - 2 * it, code, day) } // the edge is room for the glow
}

/** The next 24 hours: time, sign, temperature curve and chance of rain. */
class Hours(ctx: android.content.Context) : View(ctx) {
    private val look = Look.now
    private var list = emptyList<Weather.Hour>(); private var zone: ZoneId = ZoneId.systemDefault()
    private val step = dp(50)
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = dp(12).toFloat() }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = dp(15).toFloat(); typeface = BOLD; color = look.text }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); color = look.accent }
    private val m = Matrix()
    private val run = if (look.neon) LinearGradient(0f, 0f, dp(400).toFloat(), 0f, Flow.closedRing, null, Shader.TileMode.REPEAT) else null
    init { line.shader = run }
    fun set(l: List<Weather.Hour>, z: ZoneId) { list = l; zone = z; requestLayout(); invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(step * list.size, MeasureSpec.getSize(h))
    override fun onDraw(c: Canvas) {
        if (list.isEmpty()) return
        val lo = list.minOf { it.temp }; val hi = list.maxOf { it.temp }.coerceAtLeast(lo + 4)
        fun x(i: Int) = step * (i + 0.5f)
        fun y(t: Double) = dp(88) - ((t - lo) / (hi - lo) * dp(16)).toFloat()
        run?.let { m.setTranslate(if (Flow.on) dp(400) * Flow.fract(Flow.t / 8) else 0f, 0f); it.setLocalMatrix(m) }
        val p = Path().apply { moveTo(x(0), y(list[0].temp)); for (i in 1 until list.size) { val a = x(i - 1); val b = x(i); cubicTo((a + b) / 2, y(list[i - 1].temp), (a + b) / 2, y(list[i].temp), b, y(list[i].temp)) } }
        c.drawPath(p, line)
        list.forEachIndexed { i, h ->
            small.color = look.muted
            c.drawText(if (i == 0) tr("сейчас", "now") else Board.clock(h.time, zone), x(i), dp(13).toFloat(), small)
            Sign.draw(c, x(i) - dp(13), dp(18).toFloat(), dp(26).toFloat(), h.code, h.day)
            c.drawText(Board.degrees(h.temp), x(i) + dp(2), y(h.temp) - dp(7), big)
            if (h.rain >= 10) { small.color = if (look.light) 0xFF1F78C8.toInt() else 0xFF62C4FF.toInt(); c.drawText("${h.rain}%", x(i), dp(110).toFloat(), small) }
        }
    }
}

/** The coming days side by side. */
class Days(ctx: android.content.Context) : View(ctx) {
    private val look = Look.now
    private var list = emptyList<Weather.Day>(); private var zone: ZoneId = ZoneId.systemDefault()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    fun set(l: List<Weather.Day>, z: ZoneId) { list = l; zone = z; invalidate() }
    override fun onDraw(c: Canvas) {
        if (list.isEmpty()) return
        val w = width / list.size.toFloat()
        list.forEachIndexed { i, d ->
            val x = w * (i + 0.5f); val at = Instant.ofEpochMilli(d.time).atZone(zone)
            fun t(s: String, y: Int, size: Int, col: Int, bold: Boolean = false) { text.textSize = dp(size).toFloat(); text.color = col; text.typeface = if (bold) BOLD else Typeface.DEFAULT; c.drawText(s, x, dp(y).toFloat(), text) }
            t(at.dayOfWeek.getDisplayName(TextStyle.SHORT, UI_LOCALE).replaceFirstChar { it.uppercase() }, 13, 13, if (at.dayOfWeek.value > 5) look.accent else look.muted)
            Sign.draw(c, x - dp(13), dp(18).toFloat(), dp(26).toFloat(), d.code, true)
            t(Board.degrees(d.max), 62, 15, look.text, true); t(Board.degrees(d.min), 80, 14, look.muted)
            if (d.rain >= 10) t("${d.rain}%", 98, 12, if (look.light) 0xFF1F78C8.toInt() else 0xFF62C4FF.toInt())
        }
    }
}

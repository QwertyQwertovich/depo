package de.perron

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.*
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Swipe right: weather and departures. */
@SuppressLint("ViewConstructor")
class Board(act: Activity) : Page(act) {
    private val ui = Handler(Looper.getMainLooper())
    private val lm = act.getSystemService(LocationManager::class.java)
    private val scroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(dp(16), dp(8), dp(16), dp(24)) }
    private val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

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
    private var sets = StopSet.load(prefs)
    private var set = prefs.set.coerceIn(0, sets.size - 1)
    private val stops get() = sets[set].stops
    private val chips = LinearLayout(act)
    private val chipsRow = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
    private class Got<T>(val at: Long, val list: List<T>?, val failed: Boolean)
    private val got = HashMap<String, Got<Departure>>()
    private val trips = HashMap<String, Got<Trip>>()
    private val busy = HashSet<String>()
    private var tick = 0
    private var retryAt = 0L
    /** Timetables of the coming days, for chosen directions that do not run soon. */
    private val far = HashMap<String, Got<Departure>>()

    init {
        col.addView(card().apply {
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; shine()
                addView(nowIcon, LinearLayout.LayoutParams(dp(70), dp(70)).apply { setMargins(-dp(12), -dp(12), -dp(12), -dp(12)) }); addView(now.apply { setPadding(dp(12), 0, dp(14), 0) }); addView(nowNote, LinearLayout.LayoutParams(0, -2, 1f))
            }, shineRow())
            addView(askPlace, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            addView(hoursRow, LinearLayout.LayoutParams(-1, dp(118)).apply { topMargin = dp(8) })
            addView(days, LinearLayout.LayoutParams(-1, dp(104)).apply { topMargin = dp(8) })
        }, gap())
        col.addView(chipsRow, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(12) })
        col.addView(boards)
        col.addView(button(tr("+ Добавить", "+ Add")) { add() }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(2) })
        col.addView(text(12f, look.muted).apply { text = tr("Данные: Transitous, Open-Meteo.com", "Data: Transitous, Open-Meteo.com"); gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) })
        scroll.addView(col); addView(scroll, LayoutParams(-1, -1))
        showWeather(); showSets(); showStops()
    }

    // ------------------------------------------------------------------ life

    override fun onEnter() { tick = 0; loadWeather(); stops.forEach { loadStop(it) }; ui.removeCallbacks(beat); ui.post(beat) }
    override fun onLeave() { lm.removeUpdates(onPlace); ui.removeCallbacks(beat) }
    override fun top() { scroll.scrollTo(0, 0); hoursRow.scrollTo(0, 0) } // the hours start with this one again
    override fun onShimmer() = hours.invalidate()

    private val beat = object : Runnable {
        override fun run() {
            if (!active) return
            if (tick % 10 == 0) showStops()
            if (tick > 0 && tick % 60 == 0 && !prefs.saver) { stops.forEach { loadStop(it) }; loadWeather() }
            tick++
            ui.postDelayed(this, 1000)
        }
    }

    /** True when the finger is on a row that can still move that way: the sets or the hours. */
    override fun ownSwipe(x: Float, y: Float, dx: Float): Boolean {
        val at = IntArray(2); val me = IntArray(2); getLocationInWindow(me)
        return listOf(chipsRow, hoursRow).any { v ->
            v.getLocationInWindow(at); val top = at[1] - me[1]
            v.visibility == VISIBLE && y >= top && y < top + v.height && v.canScrollHorizontally(if (dx < 0) 1 else -1)
        }
    }

    // ------------------------------------------------------------------ sets of stops

    private fun showSets() {
        chips.removeAllViews()
        fun chip(s: String, on: Boolean, f: (View) -> Unit) = text(15f, if (on) (if (Color.luminance(look.accent or (0xFF shl 24)) > 0.35f) 0xFF10141A.toInt() else -1) else look.text).apply {
            text = s; typeface = if (on) BOLD else Typeface.DEFAULT; gravity = Gravity.CENTER; maxLines = 1; isSelected = on; minWidth = dp(48); setPadding(dp(16), 0, dp(16), 0)
            background = round(if (on) look.accent else Look.alpha(look.text, 0x1A), 22f); setOnClickListener { f(it) }
        }
        sets.forEachIndexed { i, x ->
            val on = i == set
            val v = chip(x.name, on) { if (on) setMenu(it) else pickSet(i) }.apply { setOnLongClickListener { if (!on) pickSet(i); setMenu(chips.getChildAt(i)); true } }
            chips.addView(v, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(8) })
            if (on) chipsRow.post { if (v.left < chipsRow.scrollX || v.right > chipsRow.scrollX + chipsRow.width - dp(24)) chipsRow.scrollTo(v.left - dp(24), 0) }
        }
        chips.addView(chip("+", false) { nameSet(tr("Новый набор остановок", "New set of stops"), "") { n -> keepSets(sets + StopSet(n, emptyList()), sets.size); add() } }.apply { contentDescription = tr("Новый набор", "New set") }, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(8) })
    }

    private fun keepSets(l: List<StopSet>, now: Int) { sets = l; set = now.coerceIn(0, l.size - 1); StopSet.save(prefs, l); prefs.set = set; showSets(); showStops(); if (active) stops.forEach { loadStop(it) } }
    private fun pickSet(i: Int) = keepSets(sets, i)

    private fun setMenu(v: View) {
        val i = set; val x = sets[i]
        fun swap(n: Int) = keepSets(sets.toMutableList().apply { removeAt(i); add(n, x) }, n)
        PopupMenu(act, v).apply {
            menu.add(tr("Переименовать", "Rename")).setOnMenuItemClickListener { nameSet(tr("Название набора", "Name of the set"), x.name) { n -> keepSets(sets.mapIndexed { k, o -> if (k == i) StopSet(n, o.stops) else o }, i) }; true }
            if (i > 0) menu.add(tr("Левее", "Move left")).setOnMenuItemClickListener { swap(i - 1); true }
            if (i < sets.size - 1) menu.add(tr("Правее", "Move right")).setOnMenuItemClickListener { swap(i + 1); true }
            if (sets.size > 1) menu.add(tr("Удалить", "Delete")).setOnMenuItemClickListener {
                fun go() = keepSets(sets.filterIndexed { k, _ -> k != i }, i - 1)
                if (x.stops.isEmpty()) go() else AlertDialog.Builder(act).setTitle(tr("Удалить набор «${x.name}»?", "Delete the set “${x.name}”?")).setMessage(x.stops.joinToString("\n") { it.title })
                    .setPositiveButton(tr("Удалить", "Delete")) { _, _ -> go() }.setNegativeButton(tr("Отмена", "Cancel"), null).show()
                true
            }
        }.show()
    }

    private fun nameSet(title: String, old: String, f: (String) -> Unit) {
        val e = EditText(act).apply { isSingleLine = true; textSize = 18f; hint = tr("Например, Дом или Работа", "Home or Work, for example"); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; filters = arrayOf(android.text.InputFilter.LengthFilter(24)); setText(old); selectAll() }
        val d = AlertDialog.Builder(act).setTitle(title).setView(FrameLayout(act).apply { addView(e, LayoutParams(-1, -2).apply { setMargins(dp(20), dp(8), dp(20), 0) }) })
            .setPositiveButton(tr("Готово", "Done")) { _, _ -> f(e.text.toString().trim().ifEmpty { old.ifEmpty { tr("Набор ${sets.size + 1}", "Set ${sets.size + 1}") } }) }.setNegativeButton(tr("Отмена", "Cancel"), null).create()
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); e.requestFocus()
    }

    // ------------------------------------------------------------------ place

    private fun allowed(fine: Boolean) = act.checkSelfPermission(if (fine) Manifest.permission.ACCESS_FINE_LOCATION else Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun ask() = act.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_PLACE)

    private val onPlace = object : LocationListener {
        override fun onLocationChanged(l: Location) { lm.removeUpdates(this); place(l) }
        @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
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
        if (s.isRoute) return loadTrips(s)
        if (got[s.key]?.let { SystemClock.elapsedRealtime() - it.at < 25_000 } == true || !busy.add(s.key)) return
        io.execute {
            val r = runCatching { Departure.next(s, if (s.ways.isEmpty()) 40 else 90) }
            ui.post {
                busy -= s.key
                got[s.key] = Got(SystemClock.elapsedRealtime(), r.getOrNull() ?: got[s.key]?.list, r.isFailure); showStops()
                r.getOrNull()?.let { l -> if (s.ways.any { w -> l.none { it.way == w } }) loadFar(s) }
            }
        }
    }

    /** Some chosen direction is not among the next departures: look further ahead, but not every minute. */
    private fun loadFar(s: Stop) {
        if (far[s.key]?.let { SystemClock.elapsedRealtime() - it.at < 3 * 3600_000 } == true || !busy.add("far " + s.key)) return
        io.execute {
            val r = runCatching { Departure.ahead(s).filter { it.way in s.ways } }
            ui.post { busy -= "far " + s.key; r.onSuccess { far[s.key] = Got(SystemClock.elapsedRealtime(), it, false); showStops() } }
        }
    }

    private fun showStops() {
        boards.removeAllViews()
        for (s in stops) boards.addView(if (s.isRoute) routeCard(s) else card().apply {
            val g = got[s.key]
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(17f).apply { text = s.name; typeface = BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; if (look.neon) setTextColor(look.accent) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(text(22f, look.muted).apply { text = "⋮"; gravity = Gravity.CENTER; contentDescription = tr("Настроить остановку", "Stop settings"); setOnClickListener { stopMenu(s, it) } }, LinearLayout.LayoutParams(dp(40), dp(36)))
            })
            val t = System.currentTimeMillis()
            val near = g?.list.orEmpty(); val end = near.lastOrNull()?.time ?: 0L
            val soon = near.filter { it.time > t - 30_000 && s.shows(it) }
            val later = far[s.key]?.list.orEmpty().filter { it.time > end && it.time > t && it.way in s.ways }
            // one row for each line and direction, or one for each departure; those of other days only fill up a short list
            val rows = if (s.merge) (soon + later).groupBy { it.way }.values.map { it.take(3) }.take(if (s.rows > 0) s.rows else soon.distinctBy { it.way }.size.coerceIn(6, 12))
                else (soon + later).take(if (s.rows > 0) s.rows else 6).map { listOf(it) }
            if (rows.isEmpty()) addView(text(14f, look.muted).apply {
                text = when { g == null || "far " + s.key in busy -> tr("Загружаю…", "Loading…"); g.failed -> tr("Нет связи", "No connection"); else -> tr("В ближайшее время отправлений нет", "No departures soon") }
            }) else {
                rows.forEach { addView(row(it, t), LinearLayout.LayoutParams(-1, dp(36))) }
                if (g?.failed == true) addView(text(12f, look.muted).apply { text = tr("Нет связи, показано последнее", "No connection, showing the last data") })
            }
        }, gap())
    }

    /** Departures of one line in one direction: the first one large, up to two more after it. */
    private fun row(l: List<Departure>, t: Long) = LinearLayout(act).apply {
        gravity = Gravity.CENTER_VERTICAL
        val d = l[0]; val zone = ZoneId.systemDefault()
        addView(badge(if (l.size > 1) d.group else d.line, d.color, 40), LinearLayout.LayoutParams(-2, dp(24)))
        addView(text(15f).apply { text = d.head; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(10), 0, dp(8), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (d.live && d.late != 0 && !d.cancelled) addView(text(13f, if (d.late > 1) LATE else 0xFF5FD08A.toInt()).apply { text = if (d.late > 0) "+${d.late}" else "−${-d.late}"; setPadding(0, 0, dp(8), 0) })
        fun minutes(x: Departure) = ((x.time - t) / 60_000).toInt()
        val s = SpannableStringBuilder()
        l.forEachIndexed { i, x ->
            val m = minutes(x); val from = s.length
            if (i > 0) s.append(" · ")
            val a = s.length
            s.append(when {
                x.cancelled && l.size == 1 -> tr("отменён", "cancelled")
                m < 1 -> tr("сейчас", "now")
                m < 60 -> "$m"
                else -> soon(x.time, t, zone)
            })
            // the word once after the last of the minutes
            if (!(x.cancelled && l.size == 1) && m in 1..59 && l.getOrNull(i + 1)?.let { minutes(it) < 60 } != true) s.append(tr(" мин", " min"))
            if (i > 0) { s.setSpan(ForegroundColorSpan(look.muted), from, a, 0); s.setSpan(RelativeSizeSpan(0.88f), from, s.length, 0) }
            s.setSpan(ForegroundColorSpan(if (x.cancelled) LATE else if (x.live) ACCENT else look.text), a, s.length, 0)
            if (x.cancelled && l.size > 1) s.setSpan(StrikethroughSpan(), a, s.length, 0)
        }
        addView(text(16f).apply { typeface = BOLD; gravity = Gravity.END; minWidth = dp(56); maxLines = 1; text = s })
        if (l.all { it.cancelled }) alpha = 0.6f
        contentDescription = "${d.line} ${d.head}, " + l.joinToString { clock(it.time, zone) + if (it.cancelled) tr(" отменён", " cancelled") else "" }
    }

    private fun badge(line: String, color: Int, least: Int): TextView {
        val c = if (color == 0 || color == Color.BLACK) look.mix(0.5f) else color
        return text(14f, if (Color.luminance(c) > 0.45f) Color.BLACK else -1).apply { text = line; typeface = BOLD; gravity = Gravity.CENTER; maxLines = 1; setPadding(dp(6), 0, dp(6), 0); background = round(c or (0xFF shl 24), 7f); minWidth = dp(least) }
    }

    /** The clock, with the day if it is not today. */
    private fun soon(time: Long, t: Long, z: ZoneId): String {
        val a = Instant.ofEpochMilli(time).atZone(z)
        return if (time - t < 12 * 3600_000 || a.toLocalDate() == Instant.ofEpochMilli(t).atZone(z).toLocalDate()) clock(time, z) else a.dayOfWeek.getDisplayName(TextStyle.SHORT, UI_LOCALE) + " " + clock(time, z)
    }

    private fun keep(l: List<Stop>) { sets = sets.mapIndexed { i, x -> if (i == set) StopSet(x.name, l) else x }; StopSet.save(prefs, sets); showStops() }

    /** A changed stop loads anew. */
    private fun change(s: Stop, n: Stop) { keep(stops.map { if (it.same(s)) n else it }); loadStop(n) }

    private fun stopMenu(s: Stop, v: View) = PopupMenu(act, v, Gravity.END).apply {
        if (!s.isRoute) menu.add(tr("Что показывать", "What to show")).setOnMenuItemClickListener { ways(s); true }
        if (!s.isRoute) menu.add(tr("Одной строкой", "One row per direction")).apply { isCheckable = true; isChecked = s.merge }.setOnMenuItemClickListener { keep(stops.map { if (it.same(s)) it.with(merge = !s.merge) else it }); true }
        menu.add(if (s.rows > 0) tr("Строк: ${s.rows}", "Rows: ${s.rows}") else tr("Строк: авто", "Rows: auto")).setOnMenuItemClickListener { rowCount(s); true }
        if (stops.firstOrNull() !== s) menu.add(tr("Выше", "Move up")).setOnMenuItemClickListener { val i = stops.indexOf(s); keep(stops.toMutableList().apply { removeAt(i); add(i - 1, s) }); true }
        if (sets.size > 1) menu.add(tr("В другой набор", "To another set")).setOnMenuItemClickListener {
            val to = sets.indices.filter { it != set }
            AlertDialog.Builder(act).setTitle(s.title).setItems(to.map { sets[it].name }.toTypedArray()) { _, n ->
                keepSets(sets.mapIndexed { i, x -> when (i) { set -> StopSet(x.name, x.stops.filter { !it.same(s) }); to[n] -> StopSet(x.name, x.stops.filter { !it.same(s) } + s); else -> x } }, set)
            }.show(); true
        }
        menu.add(tr("Убрать", "Remove")).setOnMenuItemClickListener { keep(stops.filter { !it.same(s) }); true }
    }.show()

    private fun rowCount(s: Stop) {
        val p = NumberPicker(act).apply { minValue = 0; maxValue = 20; displayedValues = Array(21) { if (it == 0) tr("Авто", "Auto") else "$it" }; value = s.rows; wrapSelectorWheel = false; descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS }
        AlertDialog.Builder(act).setTitle(tr("Сколько строк показывать", "How many rows to show")).setView(p)
            .setPositiveButton(tr("Готово", "Done")) { _, _ -> keep(stops.map { if (it.same(s)) it.with(rows = p.value) else it }); trips -= s.key; stops.forEach { loadStop(it) } }.setNegativeButton(tr("Отмена", "Cancel"), null).show()
    }

    /** Everything that runs here within a week, by kind of transport: whole kinds or single directions can be ticked. */
    private fun ways(s: Stop) {
        Toast.makeText(act, tr("Загружаю направления…", "Loading directions…"), Toast.LENGTH_SHORT).show()
        io.execute {
            val r = runCatching { Departure.ahead(s) }
            ui.post {
                if (act.isFinishing || act.isDestroyed) return@post
                val l = r.getOrNull() ?: return@post Toast.makeText(act, tr("Нет связи", "No connection"), Toast.LENGTH_SHORT).show()
                choose(s, l)
            }
        }
    }

    private fun choose(s: Stop, l: List<Departure>) {
        val byLine = compareBy<String>({ it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 9999 }, { it })
        val groups = LinkedHashMap<String, List<String>>()
        l.groupBy({ it.kind }, { it.way }).toSortedMap(compareBy { Departure.order.indexOf(it) }).forEach { (k, v) -> groups[k] = v.distinct().sortedWith(byLine) }
        val lost = s.ways - groups.values.flatten().toSet() // chosen before, but gone from the timetable
        val real = groups.keys.toSet()
        if (lost.isNotEmpty()) groups[""] = lost.sortedWith(byLine)
        val on = HashSet<String>().apply { for ((k, v) in groups) if (s.all || k in s.kinds) addAll(v); addAll(s.ways) }
        val items = groups.flatMap { (k, v) -> listOf(k to null) + v.map { k to it } }
        val adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(p: Int) = items[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, old: View?, parent: ViewGroup): View {
                val (k, w) = items[p]
                val v = old as? CheckBox ?: CheckBox(act).apply { isClickable = false; isFocusable = false; maxLines = 2 }
                v.text = w ?: if (k.isEmpty()) tr("Сейчас не ходят", "Not running now") else Departure.kindName(k)
                v.isChecked = if (w == null) groups[k]!!.all { it in on } else w in on
                v.textSize = if (w == null) 17f else 16f; v.typeface = if (w == null) BOLD else Typeface.DEFAULT
                v.setTextColor(if (w == null) ACCENT else look.text)
                v.layoutParams = AbsListView.LayoutParams(-1, dp(if (w == null) 52 else 46)); v.setPadding(dp(8), 0, dp(20), 0)
                v.translationX = dp(if (w == null) 16 else 34).toFloat()
                return v
            }
        }
        val list = ListView(act).apply { this.adapter = adapter; divider = null; setOnItemClickListener { _, _, p, _ ->
            val (k, w) = items[p]
            if (w == null) groups[k]!!.let { if (on.containsAll(it)) on.removeAll(it.toSet()) else on.addAll(it) } else if (!on.remove(w)) on += w
            adapter.notifyDataSetChanged()
        } }
        AlertDialog.Builder(act).setTitle(s.name).setView(list)
            .setPositiveButton(tr("Готово", "Done")) { _, _ ->
                val full = real.filter { on.containsAll(groups[it]!!) }.toSet()
                val some = groups.filterKeys { it !in full }.mapValues { (_, v) -> v.filter { it in on } }.filterValues { it.isNotEmpty() }
                // everything ticked, or nothing: no filter at all
                change(s, if (full == real && some.isEmpty() || on.isEmpty()) s.with(emptySet(), emptySet(), emptySet())
                    else s.with(some.values.flatten().toSet(), full, some.keys.filter { it.isNotEmpty() }.toSet().let { if ("" in some) emptySet() else it }))
            }
            .setNeutralButton(tr("Показывать все", "Show all")) { _, _ -> change(s, s.with(emptySet(), emptySet(), emptySet())) }
            .setNegativeButton(tr("Отмена", "Cancel"), null).show()
    }

    // ------------------------------------------------------------------ the way between two stops

    private fun loadTrips(s: Stop) {
        if (trips[s.key]?.let { SystemClock.elapsedRealtime() - it.at < 25_000 } == true || !busy.add(s.key)) return
        io.execute {
            val r = runCatching { Trip.fetch(s, maxOf(6, s.rows + 1)) } // one more: the first may leave before the next look
            ui.post { busy -= s.key; trips[s.key] = Got(SystemClock.elapsedRealtime(), r.getOrNull() ?: trips[s.key]?.list, r.isFailure); showStops() }
        }
    }

    private fun routeCard(s: Stop) = card().apply {
        val g = trips[s.key]; val t = System.currentTimeMillis()
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(17f).apply { text = s.title; typeface = BOLD; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; if (look.neon) setTextColor(look.accent) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text(20f, ACCENT).apply { text = "⇄"; gravity = Gravity.CENTER; contentDescription = tr("Обратно", "The other way"); setOnClickListener { turn(s) } }, LinearLayout.LayoutParams(dp(44), dp(40)))
            addView(text(22f, look.muted).apply { text = "⋮"; gravity = Gravity.CENTER; contentDescription = tr("Настроить маршрут", "Route settings"); setOnClickListener { stopMenu(s, it) } }, LinearLayout.LayoutParams(dp(40), dp(40)))
        })
        val l = g?.list.orEmpty().filter { it.start > t - 30_000 }.take(if (s.rows > 0) s.rows else 4)
        l.forEach { addView(tripRow(it, t)) }
        val note = when { l.isEmpty() -> if (g == null) tr("Ищу маршруты…", "Looking for ways…") else if (g.failed) tr("Нет связи", "No connection") else tr("Маршрутов не нашлось", "No way found"); g?.failed == true -> tr("Нет связи, показано последнее", "No connection, showing the last data"); else -> null }
        if (note != null) addView(text(14f, look.muted).apply { text = note })
    }

    private fun turn(s: Stop) { val b = s.back(); if (stops.none { it.same(b) }) { keep(stops.map { if (it.same(s)) b else it }); loadStop(b) } }

    /** Leaving and arriving, the lines on the way, how long it takes; a tap shows all parts. */
    private fun tripRow(x: Trip, t: Long) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(6)); setOnClickListener { details(x) }
        val z = ZoneId.systemDefault(); val first = x.rides.firstOrNull(); val off = x.rides.any { it.cancelled }; val m = ((x.start - t) / 60_000).toInt()
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(18f).apply { typeface = BOLD; text = "${soon(x.start, t, z)} → ${clock(x.end, z)}" }, LinearLayout.LayoutParams(0, -2, 1f))
            if (first != null && first.live && first.late != 0) addView(text(13f, if (first.late > 1) LATE else 0xFF5FD08A.toInt()).apply { text = if (first.late > 0) "+${first.late}" else "−${-first.late}"; setPadding(0, 0, dp(8), 0) })
            addView(text(16f, if (off) LATE else if (first?.live == true) ACCENT else look.text).apply { typeface = BOLD; text = when { off -> tr("отменён", "cancelled"); m < 1 -> tr("сейчас", "now"); m < 60 -> tr("$m мин", "$m min"); else -> tr("${m / 60} ч ${m % 60} мин", "${m / 60} h ${m % 60} min") } })
        })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, 0)
            fun small(s: String, end: Int = 6) = addView(text(13f, look.muted).apply { text = s; maxLines = 1; setPadding(0, 0, dp(end), 0) })
            fun long(l: Trip.Leg?) = l != null && l.walk && l.end - l.start >= 60_000
            fun minutes(l: Trip.Leg) = (l.end - l.start) / 60_000
            if (first == null) small(tr("пешком", "on foot")) else {
                if (long(x.legs.first())) small(tr("пешком ${minutes(x.legs.first())}", "walk ${minutes(x.legs.first())}"))
                x.rides.forEach { addView(badge(it.line, it.color, 32).apply { textSize = 13f }, LinearLayout.LayoutParams(-2, dp(21)).apply { marginEnd = dp(5) }) }
                if (long(x.legs.last())) small(tr("пешком ${minutes(x.legs.last())}", "walk ${minutes(x.legs.last())}"))
            }
            addView(text(13f, look.muted).apply {
                gravity = Gravity.END; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                val d = (x.end - x.start) / 60_000
                text = (if (d < 60) tr("$d мин", "$d min") else tr("${d / 60} ч ${d % 60} мин", "${d / 60} h ${d % 60} min")) + tr(" в пути", "") + if (first == null) "" else ", " + changes(x.transfers)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        if (off) alpha = 0.6f
        contentDescription = "${clock(x.start, z)} → ${clock(x.end, z)}, " + x.rides.joinToString { it.line } + ", " + changes(x.transfers)
    }

    private fun changes(n: Int) = if (n == 0) tr("прямой", "direct") else tr("$n пересад" + when { n % 10 == 1 && n % 100 != 11 -> "ка"; n % 10 in 2..4 && n % 100 !in 12..14 -> "ки"; else -> "ок" }, "$n change" + if (n == 1) "" else "s")

    private fun details(x: Trip) {
        val z = ZoneId.systemDefault(); val s = SpannableStringBuilder()
        fun bold(a: String) { val i = s.length; s.append(a); s.setSpan(android.text.style.StyleSpan(Typeface.BOLD), i, s.length, 0) }
        x.legs.forEachIndexed { i, l ->
            if (i > 0) s.append("\n\n")
            val m = (l.end - l.start) / 60_000
            if (l.walk) s.append(if (l.from == l.to) tr("Пересадка, $m мин", "Change, $m min") else tr("Пешком $m мин до ${l.to}", "Walk $m min to ${l.to}")) else {
                bold(clock(l.start, z)); s.append("  ${l.from}" + if (l.track.isEmpty()) "" else " · ${l.track}")
                s.append("\n"); bold(l.line); s.append(" → ${l.head}, " + tr("$m мин", "$m min") + if (l.cancelled) tr(", отменён", ", cancelled") else if (l.live && l.late > 0) tr(", опаздывает на ${l.late}", ", ${l.late} late") else "")
                s.append("\n"); bold(clock(l.end, z)); s.append("  ${l.to}")
            }
        }
        AlertDialog.Builder(act).setTitle("${clock(x.start, z)} → ${clock(x.end, z)}").setMessage(s).setPositiveButton("OK", null).show()
    }

    // ------------------------------------------------------------------ adding

    @SuppressLint("MissingPermission")
    private fun add() {
        val here = if (allowed(false)) lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.elapsedRealtimeNanos }?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 2 * 3600_000_000_000L } else null
        val mine = sets.flatMap { it.stops }.flatMap { s -> listOf(Found(s.id, s.name)) + if (s.isRoute) listOf(Found(s.to, s.toName)) else emptyList() }.distinctBy { it.name }
        fun put(s: Stop) {
            if (stops.any { it.same(s) }) return Toast.makeText(act, tr("Уже есть в этом наборе", "Already in this set"), Toast.LENGTH_SHORT).show()
            keep(stops + s); loadStop(s)
            boards.post { boards.getChildAt(boards.childCount - 1)?.let { scroll.smoothScrollTo(0, boards.top + it.top - dp(60)) } }
        }
        Adder(act, here, weather, mine, { put(Stop(it.id, it.name)) }, { a, b -> put(Stop(a.id, a.name, to = b.id, toName = b.name)) }).show()
    }

    companion object {
        const val REQ_PLACE = 7
        private const val LATE = 0xFFFF7A5C.toInt()
        private val io = Executors.newFixedThreadPool(2)
        fun degrees(t: Double) = t.roundToInt().let { if (it < 0) "−${-it}°" else "$it°" }
        fun clock(t: Long, z: ZoneId): String = Instant.ofEpochMilli(t).atZone(z).let { "%d:%02d".format(it.hour, it.minute) }
    }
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

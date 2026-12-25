package de.perron

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId

/** What the board reads from the network: weather from Open-Meteo, departures from Transitous. */
object Net {
    fun get(url: String): String = open(url) { it.readText() }
    fun <T> open(url: String, read: (java.io.Reader) -> T): T {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "android-launcher/0.5")
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use(read)
        } finally { c.disconnect() }
    }
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

class Weather(val at: Long, val lat: Double, val lon: Double, private val raw: String) {
    class Hour(val time: Long, val temp: Double, val rain: Int, val code: Int, val day: Boolean)
    class Day(val time: Long, val min: Double, val max: Double, val rain: Int, val code: Int)
    val zone: ZoneId; val temp: Double; val feels: Double; val wind: Double; val code: Int; val isDay: Boolean
    val hours: List<Hour>; val days: List<Day>

    init {
        val o = JSONObject(raw); val now = o.getJSONObject("current")
        zone = ZoneId.of(o.getString("timezone"))
        temp = now.getDouble("temperature_2m"); feels = now.getDouble("apparent_temperature"); wind = now.getDouble("wind_speed_10m")
        code = now.getInt("weather_code"); isDay = now.getInt("is_day") == 1
        val h = o.getJSONObject("hourly"); val d = o.getJSONObject("daily")
        fun n(a: JSONArray, i: Int) = a.optDouble(i, 0.0)
        hours = h.getJSONArray("time").let { t -> List(t.length()) { i -> Hour(t.getLong(i) * 1000, n(h.getJSONArray("temperature_2m"), i), n(h.getJSONArray("precipitation_probability"), i).toInt(), n(h.getJSONArray("weather_code"), i).toInt(), h.getJSONArray("is_day").optInt(i) == 1) } }
        days = d.getJSONArray("time").let { t -> List(t.length()) { i -> Day(t.getLong(i) * 1000, n(d.getJSONArray("temperature_2m_min"), i), n(d.getJSONArray("temperature_2m_max"), i), n(d.getJSONArray("precipitation_probability_max"), i).toInt(), n(d.getJSONArray("weather_code"), i).toInt()) } }
    }

    fun save() = JSONObject().put("at", at).put("lat", lat).put("lon", lon).put("raw", raw).toString()

    companion object {
        fun load(s: String?): Weather? = runCatching { JSONObject(s!!).let { Weather(it.getLong("at"), it.getDouble("lat"), it.getDouble("lon"), it.getString("raw")) } }.getOrNull()

        /** The place is rounded to about a kilometre before it leaves the phone. */
        fun fetch(lat: Double, lon: Double): Weather {
            val la = Math.round(lat * 100) / 100.0; val lo = Math.round(lon * 100) / 100.0
            return Weather(System.currentTimeMillis(), la, lo, Net.get("https://api.open-meteo.com/v1/forecast?latitude=$la&longitude=$lo" +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,is_day&hourly=temperature_2m,precipitation_probability,weather_code,is_day" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=7&timeformat=unixtime"))
        }

        fun words(code: Int) = when (code) {
            0 -> tr("Ясно", "Clear"); 1, 2 -> tr("Переменная облачность", "Partly cloudy"); 3 -> tr("Пасмурно", "Overcast")
            45, 48 -> tr("Туман", "Fog"); in 51..57 -> tr("Морось", "Drizzle"); in 61..67 -> tr("Дождь", "Rain")
            in 71..77 -> tr("Снег", "Snow"); in 80..82 -> tr("Ливень", "Showers"); 85, 86 -> tr("Снегопад", "Snow showers")
            in 95..99 -> tr("Гроза", "Thunderstorm"); else -> ""
        }
    }
}

/**
 * A stop on the board. It shows whole kinds of transport ([kinds]) and single directions ([ways]); both empty = everything.
 * [wayKinds]: the kinds the single directions belong to, so that only these are asked for. [merge]: one row per line and direction. [rows]: how many rows, 0 = as many as fit well.
 * With [to] it is not a stop but the way from here to there.
 */
class Stop(val id: String, val name: String, val ways: Set<String> = emptySet(), val kinds: Set<String> = emptySet(), val wayKinds: Set<String> = emptySet(), val merge: Boolean = true, val rows: Int = 0, val to: String = "", val toName: String = "") {
    val all get() = ways.isEmpty() && kinds.isEmpty()
    /** The same stop may be in several sets with different directions: what is loaded belongs to this. */
    val key = "$id>$to ${ways.hashCode()} ${kinds.hashCode()} ${wayKinds.hashCode()}"
    val isRoute get() = to.isNotEmpty()
    fun same(o: Stop) = id == o.id && to == o.to
    fun back() = Stop(to, toName, rows = rows, to = id, toName = name)
    /** "A → B", without the city if it is the same one. */
    val title get() = if (isRoute) plain(name, toName) + " → " + plain(toName, name) else name
    fun shows(d: Departure) = all || d.kind in kinds || d.way in ways
    fun with(ways: Set<String> = this.ways, kinds: Set<String> = this.kinds, wayKinds: Set<String> = this.wayKinds, merge: Boolean = this.merge, rows: Int = this.rows) = Stop(id, name, ways, kinds, wayKinds, merge, rows, to, toName)

    companion object {
        private fun set(o: JSONObject, k: String) = o.optJSONArray(k)?.let { w -> List(w.length()) { w.getString(it) } }.orEmpty().toSet()
        fun load(s: String?): List<Stop> = runCatching { JSONArray(s!!).let { a -> List(a.length()) { i -> a.getJSONObject(i).let { o -> Stop(o.getString("id"), o.getString("name"), set(o, "ways"), set(o, "kinds"), set(o, "wayKinds"), o.optBoolean("merge", true), o.optInt("rows"), o.optString("to"), o.optString("toName")) } } } }.getOrDefault(emptyList())
        fun save(l: List<Stop>) = JSONArray(l.map { JSONObject().put("id", it.id).put("name", it.name).put("ways", JSONArray(it.ways.toList())).put("kinds", JSONArray(it.kinds.toList())).put("wayKinds", JSONArray(it.wayKinds.toList())).put("merge", it.merge).put("rows", it.rows).put("to", it.to).put("toName", it.toName) }).toString()

        fun plain(a: String, b: String): String { val c = a.substringBefore(", ", ""); return if (c.isNotEmpty() && b.startsWith("$c, ")) a.removePrefix("$c, ") else a }
    }
}

/** A stop that can be put on the board. */
class Found(val id: String, val name: String, val area: String = "", val kinds: List<String> = emptyList(), val lat: Double = 0.0, val lon: Double = 0.0) {
    companion object {
        private fun kinds(o: JSONObject) = o.optJSONArray("modes")?.let { m -> List(m.length()) { m.getString(it) } }.orEmpty().filter { it != "ODM" }.map { Departure.kindOf(it) }.distinct().sortedBy { Departure.order.indexOf(it) }

        fun search(q: String, near: Weather?): List<Found> {
            // one decimal is some kilometres: enough to put the own city first
            val bias = near?.let { "&place=${Math.round(it.lat * 10) / 10.0},${Math.round(it.lon * 10) / 10.0}&placeBias=5" } ?: ""
            val a = JSONArray(Net.get("https://api.transitous.org/api/v1/geocode?type=STOP&text=${Net.enc(q)}$bias"))
            return List(a.length()) { a.getJSONObject(it) }.map { o ->
                val areas = o.optJSONArray("areas") ?: JSONArray()
                Found(o.getString("id"), o.getString("name"), List(areas.length()) { areas.getJSONObject(it) }.firstOrNull { it.optBoolean("default") }?.optString("name") ?: "", kinds(o), o.optDouble("lat", 0.0), o.optDouble("lon", 0.0))
            }.distinctBy { it.name to it.area }
        }

        /** Stops of the square around a place rounded to a kilometre; the exact place stays in the phone. */
        fun near(l: android.location.Location): List<Found> {
            val la = Math.round(l.latitude * 100); val lo = Math.round(l.longitude * 100)
            val a = JSONArray(Net.get("https://api.transitous.org/api/v1/map/stops?min=${(la - 1.5) / 100},${(lo - 2.5) / 100}&max=${(la + 1.5) / 100},${(lo + 2.5) / 100}"))
            // every platform is there by itself
            return List(a.length()) { a.getJSONObject(it) }.filter { it.optString("stopId").isNotEmpty() }.groupBy { it.getString("name") }.map { (n, p) ->
                val d = FloatArray(1)
                val o = p.minByOrNull { android.location.Location.distanceBetween(l.latitude, l.longitude, it.getDouble("lat"), it.getDouble("lon"), d); d[0] }!!
                Found(o.getString("stopId"), n, "", p.flatMap { kinds(it) }.distinct().sortedBy { Departure.order.indexOf(it) }, o.getDouble("lat"), o.getDouble("lon"))
            }
        }
    }
}

/** One way from stop to stop, in parts. */
class Trip(val start: Long, val end: Long, val transfers: Int, val legs: List<Leg>) {
    class Leg(val walk: Boolean, val line: String, val color: Int, val head: String, val from: String, val to: String, val track: String, val start: Long, val end: Long, val late: Int, val live: Boolean, val cancelled: Boolean)
    val rides get() = legs.filter { !it.walk }

    companion object {
        fun fetch(s: Stop, n: Int): List<Trip> {
            val o = JSONObject(Net.get("https://api.transitous.org/api/v5/plan?fromPlace=${Net.enc(s.id)}&toPlace=${Net.enc(s.to)}&numItineraries=$n&detailedTransfers=false&withFares=false"))
            fun all(k: String) = o.optJSONArray(k)?.let { a -> List(a.length()) { trip(a.getJSONObject(it), s) } }.orEmpty()
            return all("itineraries").sortedBy { it.start }.ifEmpty { all("direct") } // so near that one walks
        }
        private fun time(o: JSONObject, k: String) = Instant.parse(o.getString(k)).toEpochMilli()
        private fun trip(o: JSONObject, s: Stop) = Trip(time(o, "startTime"), time(o, "endTime"), o.optInt("transfers"), o.getJSONArray("legs").let { a -> List(a.length()) { a.getJSONObject(it) }.map { l ->
            val start = time(l, "startTime"); val f = l.getJSONObject("from"); val mode = l.getString("mode")
            // the ends of the way carry no name of their own when they are walked to
            fun name(p: JSONObject) = when (val n = p.optString("name")) { "START" -> s.name; "END" -> s.toName; else -> n }.let { Stop.plain(it, s.name) }
            Leg(mode == "WALK", Departure.lineName(l.optString("displayName").ifEmpty { l.optString("routeShortName") }), runCatching { android.graphics.Color.parseColor("#" + l.getString("routeColor")) }.getOrDefault(0), Stop.plain(l.optString("headsign"), s.name),
                name(f), name(l.getJSONObject("to")), f.optString("track").ifEmpty { f.optString("description") }, start, time(l, "endTime"),
                if (l.has("scheduledStartTime")) ((start - time(l, "scheduledStartTime")) / 60000).toInt() else 0, l.optBoolean("realTime"), l.optBoolean("cancelled"))
        } })
    }
}

/** Stops behind one button of the board. */
class StopSet(val name: String, val stops: List<Stop>) {
    companion object {
        fun load(p: Prefs): List<StopSet> = runCatching { JSONArray(p.sets!!).let { a -> List(a.length()) { i -> a.getJSONObject(i).let { StopSet(it.getString("name"), Stop.load(it.getString("stops"))) } } } }.getOrNull()?.ifEmpty { null }
            ?: listOf(StopSet(tr("Остановки", "Stops"), Stop.load(p.stops)))
        fun save(p: Prefs, l: List<StopSet>) { p.sets = JSONArray(l.map { JSONObject().put("name", it.name).put("stops", Stop.save(it.stops)) }).toString() }
    }
}

class Departure(val line: String, val color: Int, val head: String, val time: Long, val late: Int, val live: Boolean, val cancelled: Boolean, val kind: String) {
    /** What a chosen direction is remembered by. */
    val way get() = "$group → $head"
    /** Long-distance trains have a number each, "ICE 1004": together they are just "ICE". */
    val group get() = if (kind == "long") line.replace(NUMBER, "") else line

    companion object {
        /** Kinds of transport as the user sees them, with the names of the service. */
        private val KINDS = linkedMapOf(
            "tram" to "TRAM", "subway" to "SUBWAY", "bus" to "BUS", "suburban" to "SUBURBAN", "regional" to "REGIONAL_RAIL,REGIONAL_FAST_RAIL",
            "long" to "HIGHSPEED_RAIL,LONG_DISTANCE,NIGHT_RAIL", "coach" to "COACH", "ferry" to "FERRY", "cable" to "FUNICULAR,AERIAL_LIFT", "other" to "AIRPLANE,ODM,RIDE_SHARING,OTHER")
        /** "RB25 (74692)": the number of the single train would tear its line apart. */
        private val NUMBER = Regex(" \\d+$")
        private val TRAIN = Regex(" \\(\\d+\\)$")
        private val byMode = KINDS.flatMap { (k, v) -> v.split(',').map { it to k } }.toMap()
        val order = KINDS.keys.toList()
        fun kindOf(mode: String) = byMode[mode] ?: "other"
        fun lineName(s: String) = s.replace(TRAIN, "")
        fun kindName(k: String) = when (k) {
            "tram" -> tr("Трамвай", "Tram"); "subway" -> tr("Метро", "Metro"); "bus" -> tr("Автобус", "Bus"); "suburban" -> tr("S-Bahn, электрички", "Suburban trains")
            "regional" -> tr("Региональные поезда", "Regional trains"); "long" -> tr("Дальние поезда", "Long-distance trains"); "coach" -> tr("Междугородные автобусы", "Coaches")
            "ferry" -> tr("Паромы", "Ferries"); "cable" -> tr("Фуникулёр, канатная дорога", "Funicular, cable car"); else -> tr("Другое", "Other")
        }

        private fun url(stop: Stop, what: String) = "https://api.transitous.org/api/v5/stoptimes?stopId=${Net.enc(stop.id)}&withAlerts=false&$what"

        /** The next [n] departures of the kinds the stop shows. */
        fun next(stop: Stop, n: Int): List<Departure> {
            val k = if (stop.ways.isNotEmpty() && stop.wayKinds.isEmpty()) emptySet() else stop.kinds + stop.wayKinds
            return Net.open(url(stop, "n=$n" + if (k.isEmpty()) "" else "&mode=" + k.mapNotNull { KINDS[it] }.joinToString(","))) { read(it, stop) }
        }

        /** The whole timetable of a week; the service refuses that for large stations, a day must do there. */
        fun ahead(stop: Stop): List<Departure> =
            try { Net.open(url(stop, "n=1&window=604800")) { read(it, stop) } } catch (e: IllegalStateException) { Net.open(url(stop, "n=1&window=86400")) { read(it, stop) } }

        /** A week can be some megabytes: read piece by piece, only the needed parts are kept. */
        private fun read(r: java.io.Reader, stop: Stop): List<Departure> {
            val city = stop.name.substringBefore(", ", ""); val out = ArrayList<Departure>()
            val j = android.util.JsonReader(r)
            fun str(): String = if (j.peek() == android.util.JsonToken.NULL) { j.nextNull(); "" } else j.nextString()
            fun flag(): Boolean = if (j.peek() == android.util.JsonToken.BOOLEAN) j.nextBoolean() else { j.skipValue(); false }
            fun obj(f: (String) -> Unit) { j.beginObject(); while (j.hasNext()) f(j.nextName()); j.endObject() }
            obj { top ->
                if (top != "stopTimes") return@obj j.skipValue()
                j.beginArray()
                while (j.hasNext()) {
                    var plan = ""; var real = ""; var head = ""; var to = ""; var name = ""; var short = ""; var color = ""; var mode = ""; var live = false; var off = false
                    obj { k ->
                        when (k) {
                            "place" -> obj { when (it) { "scheduledDeparture" -> plan = str(); "departure" -> real = str(); else -> j.skipValue() } }
                            "tripTo" -> obj { if (it == "name") to = str() else j.skipValue() }
                            "headsign" -> head = str(); "displayName" -> name = str(); "routeShortName" -> short = str(); "routeColor" -> color = str(); "mode" -> mode = str()
                            "realTime" -> live = flag(); "cancelled", "tripCancelled" -> if (flag()) off = true
                            else -> j.skipValue()
                        }
                    }
                    if (real.isEmpty()) real = plan
                    if (real.isEmpty()) continue // the last stop of this trip
                    val t = Instant.parse(real).toEpochMilli(); val s = if (plan.isEmpty()) t else Instant.parse(plan).toEpochMilli()
                    if (head.isEmpty()) head = to
                    if (city.isNotEmpty()) head = head.removePrefix("$city, ") // the own city goes without saying
                    out += Departure(name.ifEmpty { short }.replace(TRAIN, ""), runCatching { android.graphics.Color.parseColor("#$color") }.getOrDefault(0), head, t, ((t - s) / 60000).toInt(), live, off, byMode[mode] ?: "other")
                }
                j.endArray()
            }
            return out.sortedBy { it.time }
        }
    }
}

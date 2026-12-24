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
    fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "android-launcher/0.4")
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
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

/** A stop on the board; no [ways] = all lines and directions. */
class Stop(val id: String, val name: String, val ways: Set<String>) {
    companion object {
        fun load(s: String?): List<Stop> = runCatching { JSONArray(s!!).let { a -> List(a.length()) { i -> a.getJSONObject(i).let { o -> Stop(o.getString("id"), o.getString("name"), o.getJSONArray("ways").let { w -> List(w.length()) { w.getString(it) } }.toSet()) } } } }.getOrDefault(emptyList())
        fun save(l: List<Stop>) = JSONArray(l.map { JSONObject().put("id", it.id).put("name", it.name).put("ways", JSONArray(it.ways.toList())) }).toString()

        class Found(val id: String, val name: String, val area: String)
        fun search(q: String, near: Weather?): List<Found> {
            // one decimal is some kilometres: enough to put the own city first
            val bias = near?.let { "&place=${Math.round(it.lat * 10) / 10.0},${Math.round(it.lon * 10) / 10.0}&placeBias=5" } ?: ""
            val a = JSONArray(Net.get("https://api.transitous.org/api/v1/geocode?type=STOP&text=${Net.enc(q)}$bias"))
            return List(a.length()) { a.getJSONObject(it) }.map { o ->
                val areas = o.optJSONArray("areas") ?: JSONArray()
                Found(o.getString("id"), o.getString("name"), List(areas.length()) { areas.getJSONObject(it) }.firstOrNull { it.optBoolean("default") }?.optString("name") ?: "")
            }.distinctBy { it.name to it.area }
        }
    }
}

class Departure(val line: String, val color: Int, val head: String, val time: Long, val late: Int, val live: Boolean, val cancelled: Boolean, val from: String) {
    /** What a chosen direction is remembered by. */
    val way get() = "$line → $head"

    companion object {
        fun fetch(stop: Stop, n: Int): List<Departure> {
            val a = JSONObject(Net.get("https://api.transitous.org/api/v5/stoptimes?stopId=${Net.enc(stop.id)}&n=$n")).getJSONArray("stopTimes")
            val city = stop.name.substringBefore(", ", "")
            return List(a.length()) { a.getJSONObject(it) }.mapNotNull { o ->
                val p = o.getJSONObject("place")
                val plan = p.optString("scheduledDeparture"); val real = p.optString("departure").ifEmpty { plan }
                if (real.isEmpty()) return@mapNotNull null // the last stop of this trip
                val t = Instant.parse(real).toEpochMilli(); val s = if (plan.isEmpty()) t else Instant.parse(plan).toEpochMilli()
                var head = o.optString("headsign").ifEmpty { o.optJSONObject("tripTo")?.optString("name") ?: "" }
                if (city.isNotEmpty()) head = head.removePrefix("$city, ") // the own city goes without saying
                Departure(o.optString("displayName").ifEmpty { o.optString("routeShortName") }, runCatching { android.graphics.Color.parseColor("#" + o.getString("routeColor")) }.getOrDefault(0),
                    head, t, ((t - s) / 60000).toInt(), o.optBoolean("realTime"), o.optBoolean("cancelled") || o.optBoolean("tripCancelled"),
                    p.optString("track").ifEmpty { p.optString("description") })
            }.sortedBy { it.time }
        }
    }
}

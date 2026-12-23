package de.telemetry

import java.util.Locale
import kotlin.math.*

object Geo {
    fun distance(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = PI / 180
        val a = sin((la2 - la1) * r / 2).pow(2) + cos(la1 * r) * cos(la2 * r) * sin((lo2 - lo1) * r / 2).pow(2)
        return 2 * 6371008.8 * asin(min(1.0, sqrt(a)))
    }

    fun dms(v: Double, pos: String, neg: String): String {
        val tenths = (abs(v) * 36000).roundToLong()
        return String.format(Locale.US, "%d° %02d′ %04.1f″ %s", tenths / 36000, tenths / 600 % 60, tenths % 600 / 10.0, if (v < 0) neg else pos)
    }

    fun utm(lat: Double, lon: Double): String? {
        if (lat < -80 || lat > 84) return null
        val zone = min(60, floor((lon + 180) / 6).toInt() + 1)
        val r = PI / 180
        val a = 6378137.0; val f = 1 / 298.257223563; val e2 = f * (2 - f); val ep = e2 / (1 - e2)
        val p = lat * r
        val n = a / sqrt(1 - e2 * sin(p).pow(2)); val t = tan(p).pow(2); val c = ep * cos(p).pow(2)
        val x = (lon - (zone * 6 - 183)) * r * cos(p)
        val m = a * ((1 - e2 / 4 - 3 * e2 * e2 / 64 - 5 * e2.pow(3) / 256) * p -
            (3 * e2 / 8 + 3 * e2 * e2 / 32 + 45 * e2.pow(3) / 1024) * sin(2 * p) +
            (15 * e2 * e2 / 256 + 45 * e2.pow(3) / 1024) * sin(4 * p) - 35 * e2.pow(3) / 3072 * sin(6 * p))
        val k = 0.9996
        val east = k * n * (x + (1 - t + c) * x.pow(3) / 6 + (5 - 18 * t + t * t + 72 * c - 58 * ep) * x.pow(5) / 120) + 500000
        var north = k * (m + n * tan(p) * (x * x / 2 + (5 - t + 9 * c + 4 * c * c) * x.pow(4) / 24 +
            (61 - 58 * t + t * t + 600 * c - 330 * ep) * x.pow(6) / 720))
        if (lat < 0) north += 10000000
        val band = "CDEFGHJKLMNPQRSTUVWXX"[floor((lat + 80) / 8).toInt()]
        return String.format(Locale.US, "%d%s %.0f %.0f", zone, band, east, north)
    }

    /** Локатор Мейденхеда (радиолюбительский квадрат). */
    fun locator(lat: Double, lon: Double): String {
        val x = (lon + 180).coerceIn(0.0, 359.99999); val y = (lat + 90).coerceIn(0.0, 179.99999)
        return "" + ('A' + (x / 20).toInt()) + ('A' + (y / 10).toInt()) + (x % 20 / 2).toInt() + (y % 10).toInt() +
            ('a' + (x % 2 * 12).toInt()) + ('a' + (y % 1 * 24).toInt())
    }

    private val WIND = listOf(tr("С", "N"), tr("ССВ", "NNE"), tr("СВ", "NE"), tr("ВСВ", "ENE"), tr("В", "E"), tr("ВЮВ", "ESE"), tr("ЮВ", "SE"), tr("ЮЮВ", "SSE"), tr("Ю", "S"), tr("ЮЮЗ", "SSW"), tr("ЮЗ", "SW"), tr("ЗЮЗ", "WSW"), tr("З", "W"), tr("ЗСЗ", "WNW"), tr("СЗ", "NW"), tr("ССЗ", "NNW"))
    fun rose(deg: Double) = WIND[((deg / 22.5).roundToInt() % 16 + 16) % 16]
}

/** Счётчик пути: скорость берётся доплеровская, поэтому стоящий телефон километры не накручивает. */
class Trip {
    @Volatile var distance = 0.0; private set
    @Volatile var maxSpeed = 0.0; private set
    @Volatile var movingMs = 0L; private set
    @Volatile var climb = 0.0; private set
    @Volatile var descent = 0.0; private set
    @Volatile var acceleration = 0.0; private set
    @Volatile var startedAt = 0L; private set
    @Volatile var lastAt = 0L; private set
    private var lastLat = 0.0; private var lastLon = 0.0; private var lastV = 0.0
    private var refAlt = Double.NaN
    val totalMs get() = lastAt - startedAt
    val avgMoving get() = if (movingMs > 0) distance / (movingMs / 1000.0) else 0.0
    val avgTotal get() = if (totalMs > 0) distance / (totalMs / 1000.0) else 0.0

    /** [t] — монотонное время в мс. */
    @Synchronized fun add(t: Long, lat: Double, lon: Double, speed: Double, alt: Double?, acc: Double) {
        if (acc > 50) return
        if (startedAt == 0L) { startedAt = t; lastAt = t; lastLat = lat; lastLon = lon; lastV = speed; if (alt != null) refAlt = alt; return }
        val dt = t - lastAt
        if (dt <= 0) return
        val moving = speed > 0.5 || lastV > 0.5
        if (dt <= 5000) {
            if (moving) { distance += (speed + lastV) / 2 * dt / 1000; movingMs += dt }
            acceleration = (speed - lastV) / (dt / 1000.0)
        } else {
            val d = Geo.distance(lastLat, lastLon, lat, lon)
            if (d > max(20.0, 2 * acc)) { distance += d; movingMs += dt }
            acceleration = 0.0
        }
        if (speed > maxSpeed) maxSpeed = speed
        if (alt != null) {
            if (refAlt.isNaN()) refAlt = alt
            val dh = alt - refAlt
            if (abs(dh) >= 5) { if (dh > 0) climb += dh else descent -= dh; refAlt = alt }
        }
        lastAt = t; lastLat = lat; lastLon = lon; lastV = speed
    }
}

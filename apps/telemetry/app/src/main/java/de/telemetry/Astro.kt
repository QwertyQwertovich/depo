package de.telemetry

import kotlin.math.*

/** Положение Солнца и Луны (точность порядка 0,01° и 0,3°) и поиск восходов. */
object Astro {
    data class Pos(val azimuth: Double, val elevation: Double)
    data class Crossing(val time: Long, val rising: Boolean)

    private const val R = PI / 180
    private fun s(d: Double) = sin(d * R)
    private fun c(d: Double) = cos(d * R)
    private fun norm(d: Double) = ((d % 360) + 360) % 360
    private fun days(ms: Long) = ms / 86400000.0 + 2440587.5 - 2451545.0

    private fun sunLon(d: Double): Double {
        val g = 357.529 + 0.98560028 * d
        return norm(280.459 + 0.98564736 * d + 1.915 * s(g) + 0.020 * s(2 * g))
    }

    private fun moonLon(d: Double): Double {
        val t = d / 36525
        return norm(
            218.32 + 481267.881 * t + 6.29 * s(135.0 + 477198.87 * t) - 1.27 * s(259.3 - 413335.36 * t) +
                0.66 * s(235.7 + 890534.22 * t) + 0.21 * s(269.9 + 954397.74 * t) -
                0.19 * s(357.5 + 35999.05 * t) - 0.11 * s(186.5 + 966404.03 * t)
        )
    }

    private fun moonLat(d: Double): Double {
        val t = d / 36525
        return 5.13 * s(93.3 + 483202.02 * t) + 0.28 * s(228.2 + 960400.89 * t) -
            0.28 * s(318.3 + 6003.15 * t) - 0.17 * s(217.6 - 407332.21 * t)
    }

    /** Эклиптические координаты → азимут и высота над горизонтом. */
    private fun horizontal(d: Double, l: Double, b: Double, lat: Double, lon: Double): Pos {
        val e = 23.439 - 0.00000036 * d
        val ra = atan2(s(l) * c(e) - tan(b * R) * s(e), c(l)) / R
        val dec = asin(s(b) * c(e) + c(b) * s(e) * s(l)) / R
        val h = norm(280.46061837 + 360.98564736629 * d + lon - ra)
        val el = asin(s(lat) * s(dec) + c(lat) * c(dec) * c(h)) / R
        val az = atan2(-s(h), tan(dec * R) * c(lat) - s(lat) * c(h)) / R
        return Pos(norm(az), el)
    }

    fun sun(ms: Long, lat: Double, lon: Double): Pos = days(ms).let { horizontal(it, sunLon(it), 0.0, lat, lon) }
    fun moon(ms: Long, lat: Double, lon: Double): Pos = days(ms).let { horizontal(it, moonLon(it), moonLat(it), lat, lon) }

    /** Фаза 0..360: 0 — новолуние, 180 — полнолуние. */
    fun moonPhase(ms: Long): Double = days(ms).let { norm(moonLon(it) - sunLon(it)) }
    fun moonIllumination(ms: Long): Double =
        days(ms).let { (1 - c(moonLat(it)) * c(moonLon(it) - sunLon(it))) / 2 }

    fun moonDistanceKm(ms: Long): Double {
        val t = days(ms) / 36525
        val p = 0.9508 + 0.0518 * c(135.0 + 477198.87 * t) + 0.0095 * c(259.3 - 413335.36 * t) +
            0.0078 * c(235.7 + 890534.22 * t) + 0.0028 * c(269.9 + 954397.74 * t)
        return 6378.14 / s(p)
    }

    fun phaseName(p: Double) = when {
        p < 10 || p >= 350 -> tr("Новолуние", "New Moon")
        p < 80 -> tr("Растущий серп", "Waxing crescent")
        p < 100 -> tr("Первая четверть", "First quarter")
        p < 170 -> tr("Растущая Луна", "Waxing gibbous")
        p < 190 -> tr("Полнолуние", "Full Moon")
        p < 260 -> tr("Убывающая Луна", "Waning gibbous")
        p < 280 -> tr("Последняя четверть", "Last quarter")
        else -> tr("Убывающий серп", "Waning crescent")
    }

    /** Все пересечения высоты [level] за промежуток [from, to). */
    fun crossings(from: Long, to: Long, level: Double, elevation: (Long) -> Double): List<Crossing> {
        val out = ArrayList<Crossing>()
        val step = 300_000L
        var t = from
        var a = elevation(t) - level
        while (t < to) {
            val n = min(t + step, to)
            val b = elevation(n) - level
            if ((a < 0) != (b < 0)) {
                var lo = t; var hi = n
                while (hi - lo > 500) {
                    val m = (lo + hi) / 2
                    if ((elevation(m) - level < 0) == (a < 0)) lo = m else hi = m
                }
                out += Crossing(hi, b >= 0)
            }
            t = n; a = b
        }
        return out
    }

    const val SUN_HORIZON = -0.833
    const val MOON_HORIZON = 0.125

    /** Верхняя кульминация — максимум высоты за сутки. */
    fun noon(from: Long, to: Long, elevation: (Long) -> Double): Long {
        var lo = (from..to step 600_000L).maxByOrNull(elevation)!! - 600_000L
        var hi = lo + 1_200_000L
        while (hi - lo > 1000) {
            val a = lo + (hi - lo) / 3; val b = hi - (hi - lo) / 3
            if (elevation(a) < elevation(b)) lo = a else hi = b
        }
        return (lo + hi) / 2
    }
}

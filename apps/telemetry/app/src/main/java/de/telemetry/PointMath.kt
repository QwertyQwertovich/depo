package de.telemetry

import kotlin.math.*

/** Один замер места; координаты в градусах, высота над эллипсоидом. */
class Fix(val t: Long, val lat: Double, val lon: Double, val alt: Double?, val hacc: Double, val vacc: Double?)

class Estimate(
    val lat: Double, val lon: Double, val alt: Double?, val n: Int, val used: Int,
    /** Радиус вокруг результата, в который попало 68 и 95 % замеров, м. */
    val r68: Double, val r95: Double, val altSd: Double?, val hacc: Double,
)

/** Один подход к точке. */
data class Session(
    val start: Long, val durMs: Long, val n: Int, val used: Int, val lat: Double, val lon: Double, val alt: Double?, val geoid: Double?,
    val r68: Double, val r95: Double, val altSd: Double?, val hacc: Double, val sats: Double,
) {
    /** Долгий подход ценнее, но после 15 минут прибавка мала: оставшиеся ошибки меняются часами. */
    val weight get() = min(1.0, durMs / 900_000.0).coerceAtLeast(0.02) / max(1.0, hacc).pow(2)
}

data class GeoPoint(val id: Long, val name: String, val poleM: Double, val sessions: List<Session>) {
    val result: Combined? get() = PointMath.combine(sessions)
}

class Combined(val lat: Double, val lon: Double, val alt: Double?, val geoid: Double?,
               /** Наибольшее расстояние подхода от общего результата, м; null, если подход один. */
               val spread: Double?, val altSpread: Double?)

object PointMath {
    private const val M = 111_195.0
    private fun median(a: DoubleArray): Double { val s = a.sortedArray(); val m = s.size / 2; return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2 }
    private fun quantile(sorted: DoubleArray, q: Double) = sorted[((sorted.size - 1) * q).roundToInt()]

    /** Середина по медиане, отсев выбросов, затем среднее с весом по заявленной точности. */
    fun estimate(f: List<Fix>): Estimate? {
        if (f.isEmpty()) return null
        val la0 = f[0].lat; val lo0 = f[0].lon; val k = cos(la0 * PI / 180)
        val x = DoubleArray(f.size) { (f[it].lon - lo0) * M * k }; val y = DoubleArray(f.size) { (f[it].lat - la0) * M }
        val mx = median(x); val my = median(y)
        val d = DoubleArray(f.size) { hypot(x[it] - mx, y[it] - my) }
        // медиана расстояния = 1,177σ; граница — 4σ, но не ближе метра
        val limit = max(1.0, 3.4 * median(d))
        var sw = 0.0; var sx = 0.0; var sy = 0.0; var used = 0
        for (i in f.indices) if (d[i] <= limit) { val w = 1 / max(1.0, f[i].hacc).pow(2); sw += w; sx += w * x[i]; sy += w * y[i]; used++ }
        val cx = sx / sw; val cy = sy / sw
        val r = DoubleArray(f.size) { hypot(x[it] - cx, y[it] - cy) }.sortedArray()
        val h = f.filter { it.alt != null }
        var alt: Double? = null; var sd: Double? = null
        if (h.isNotEmpty()) {
            val a = DoubleArray(h.size) { h[it].alt!! }; val m = median(a)
            val lim = max(1.0, 4 * 1.4826 * median(DoubleArray(a.size) { abs(a[it] - m) }))
            var w = 0.0; var s = 0.0
            for (i in a.indices) if (abs(a[i] - m) <= lim) { val q = 1 / max(1.0, h[i].vacc ?: 5.0).pow(2); w += q; s += q * a[i] }
            alt = s / w; sd = sqrt(a.sumOf { (it - alt).pow(2) } / a.size)
        }
        return Estimate(la0 + cy / M, lo0 + cx / M / k, alt, f.size, used, quantile(r, 0.68), quantile(r, 0.95), sd, median(DoubleArray(f.size) { f[it].hacc }))
    }

    fun combine(s: List<Session>): Combined? {
        if (s.isEmpty()) return null
        fun mean(l: List<Session>, v: (Session) -> Double) = l.sumOf { it.weight * v(it) } / l.sumOf { it.weight }
        val la = mean(s) { it.lat }; val lo = mean(s) { it.lon }
        val h = s.filter { it.alt != null }; val g = s.filter { it.geoid != null }
        val alt = if (h.isEmpty()) null else mean(h) { it.alt!! }
        return Combined(la, lo, alt, if (g.isEmpty()) null else mean(g) { it.geoid!! },
            if (s.size > 1) s.maxOf { Geo.distance(la, lo, it.lat, it.lon) } else null,
            if (h.size > 1) h.maxOf { abs(it.alt!! - alt!!) } else null)
    }

    // --- хранение: по строке на точку и на подход
    fun write(p: List<GeoPoint>): String = buildString {
        for (g in p) {
            append("P\t").append(g.id).append('\t').append(g.poleM).append('\t').append(g.name.replace(Regex("[\\t\\n\\r]"), " ")).append('\n')
            for (s in g.sessions) append(listOf("S", s.start, s.durMs, s.n, s.used, s.lat, s.lon, s.alt ?: "", s.geoid ?: "", s.r68, s.r95, s.altSd ?: "", s.hacc, s.sats).joinToString("\t")).append('\n')
        }
    }

    fun read(text: String): List<GeoPoint> {
        val out = ArrayList<GeoPoint>()
        for (l in text.lineSequence()) runCatching {
            val f = l.split('\t')
            when (f[0]) {
                "P" -> out += GeoPoint(f[1].toLong(), f[3], f[2].toDouble(), emptyList())
                "S" -> { val s = Session(f[1].toLong(), f[2].toLong(), f[3].toInt(), f[4].toInt(), f[5].toDouble(), f[6].toDouble(), f[7].toDoubleOrNull(), f[8].toDoubleOrNull(),
                    f[9].toDouble(), f[10].toDouble(), f[11].toDoubleOrNull(), f[12].toDouble(), f[13].toDouble()); out[out.size - 1] = out.last().let { it.copy(sessions = it.sessions + s) } }
            }
        }
        return out
    }
}

package de.telemetry

/** Номер канала → частота и диапазон. */
object Radio {
    data class Ch(val band: String?, val mhz: Double?)
    private class B(val n: Int, val low: Double, val from: Int, val to: Int)

    private val LTE = listOf(
        B(1, 2110.0, 0, 599), B(2, 1930.0, 600, 1199), B(3, 1805.0, 1200, 1949), B(4, 2110.0, 1950, 2399),
        B(5, 869.0, 2400, 2649), B(7, 2620.0, 2750, 3449), B(8, 925.0, 3450, 3799), B(12, 729.0, 5010, 5179),
        B(13, 746.0, 5180, 5279), B(17, 734.0, 5730, 5849), B(18, 860.0, 5850, 5999), B(19, 875.0, 6000, 6149),
        B(20, 791.0, 6150, 6449), B(21, 1495.9, 6450, 6599), B(25, 1930.0, 8040, 8689), B(26, 859.0, 8690, 9039),
        B(28, 758.0, 9210, 9659), B(31, 462.5, 9870, 9919), B(32, 1452.0, 9920, 10359), B(34, 2010.0, 36200, 36349),
        B(38, 2570.0, 37750, 38249), B(39, 1880.0, 38250, 38649), B(40, 2300.0, 38650, 39649), B(41, 2496.0, 39650, 41589),
        B(42, 3400.0, 41590, 43589), B(43, 3600.0, 43590, 45589), B(66, 2110.0, 66436, 67335), B(71, 617.0, 68586, 68935),
    )

    fun lte(earfcn: Int): Ch = LTE.firstOrNull { earfcn in it.from..it.to }
        ?.let { Ch("B${it.n}", it.low + 0.1 * (earfcn - it.from)) } ?: Ch(null, null)

    fun nr(n: Int, band: Int? = null): Ch = Ch(band?.let { "n$it" }, when {
        n <= 0 -> null
        n < 600000 -> 0.005 * n
        n < 2016667 -> 3000 + 0.015 * (n - 600000)
        else -> 24250.08 + 0.06 * (n - 2016667)
    })

    fun umts(uarfcn: Int): Ch {
        val f = uarfcn / 5.0
        return Ch(when (f) { in 2110.0..2170.0 -> "B1"; in 925.0..960.0 -> "B8"; in 1805.0..1880.0 -> "B3"; in 869.0..894.0 -> "B5"; else -> null }, f)
    }

    fun gsm(n: Int): Ch = when (n) {
        in 0..124 -> Ch("GSM 900", 935 + 0.2 * n)
        in 975..1023 -> Ch("E-GSM 900", 935 + 0.2 * (n - 1024))
        in 512..885 -> Ch("GSM 1800", 1805.2 + 0.2 * (n - 512))
        else -> Ch(null, null)
    }

    fun wifiChannel(mhz: Int): Int = when (mhz) {
        2484 -> 14
        in 2412..2472 -> (mhz - 2407) / 5
        in 5160..5885 -> (mhz - 5000) / 5
        in 5955..7115 -> (mhz - 5950) / 5
        else -> 0
    }
}

/** DOP и поправка геоида — их Android отдаёт только через NMEA. */
class Nmea {
    @Volatile var pdop: Double? = null; private set
    @Volatile var hdop: Double? = null; private set
    @Volatile var vdop: Double? = null; private set
    @Volatile var msl: Double? = null; private set
    @Volatile var geoid: Double? = null; private set
    @Volatile var quality: Int? = null; private set
    @Volatile var fixDim: Int? = null; private set

    fun feed(line: String) {
        val s = line.trim()
        if (s.length < 7 || s[0] != '$' || !checksumOk(s)) return
        val f = s.substringBefore('*').split(',')
        when (f[0].takeLast(3)) {
            "GSA" -> if (f.size > 17) {
                fixDim = f[2].toIntOrNull()
                pdop = f[15].dop(); hdop = f[16].dop(); vdop = f[17].dop()
            }
            "GGA" -> if (f.size > 11) {
                quality = f[6].toIntOrNull(); msl = f[9].toDoubleOrNull(); geoid = f[11].toDoubleOrNull()
            }
        }
    }

    private fun String.dop() = toDoubleOrNull()?.takeIf { it > 0 && it < 99 }

    companion object {
        fun checksumOk(s: String): Boolean {
            val i = s.lastIndexOf('*')
            if (i < 0) return true
            val want = s.substring(i + 1).take(2).toIntOrNull(16) ?: return false
            return s.substring(1, i).fold(0) { a, ch -> a xor ch.code } == want
        }
    }
}

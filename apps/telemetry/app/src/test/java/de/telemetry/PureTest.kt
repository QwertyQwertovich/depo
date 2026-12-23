package de.telemetry

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class PureTest {
    private fun ms(z: String, y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ZoneId.of(z)).toInstant().toEpochMilli()

    private fun near(want: Long, got: Long, min: Int) =
        assertTrue("want ${Instant.ofEpochMilli(want)} got ${Instant.ofEpochMilli(got)}", Math.abs(want - got) <= min * 60000L)

    @Test fun londonSolstice() {
        val a = ms("Europe/London", 2024, 6, 21); val b = a + 86400000
        val e = { t: Long -> Astro.sun(t, 51.5074, -0.1278).elevation }
        val x = Astro.crossings(a, b, Astro.SUN_HORIZON, e)
        assertEquals(2, x.size)
        near(ms("Europe/London", 2024, 6, 21, 4, 43), x[0].time, 2); assertTrue(x[0].rising)
        near(ms("Europe/London", 2024, 6, 21, 21, 21), x[1].time, 2); assertFalse(x[1].rising)
        val noon = Astro.noon(a, b, e)
        near(ms("Europe/London", 2024, 6, 21, 13, 2), noon, 2)
        assertEquals(180.0, Astro.sun(noon, 51.5074, -0.1278).azimuth, 1.0)
    }

    @Test fun polarNight() {
        val a = ms("Europe/Oslo", 2026, 12, 23)
        assertTrue(Astro.crossings(a, a + 86400000, Astro.SUN_HORIZON) { Astro.sun(it, 78.22, 15.65).elevation }.isEmpty())
    }

    @Test fun moon() {
        // полнолуние 24.12.2026 01:28 UTC, затмение (новолуние) 08.04.2024 18:21 UTC
        assertEquals(180.0, Astro.moonPhase(ms("UTC", 2026, 12, 24, 1, 28)), 1.0)
        val p = Astro.moonPhase(ms("UTC", 2024, 4, 8, 18, 21))
        assertTrue("$p", p < 1 || p > 359)
        // при затмении Луна там же, где Солнце (Даллас, 13:40 CDT)
        val t = ms("America/Chicago", 2024, 4, 8, 13, 42)
        assertEquals(Astro.sun(t, 32.78, -96.8).elevation, Astro.moon(t, 32.78, -96.8).elevation, 1.3)
    }

    @Test fun coordinates() {
        assertEquals("31U", Geo.utm(48.8582, 2.2945)!!.substringBefore(' '))
        val (e, n) = Geo.utm(48.8582, 2.2945)!!.split(' ').drop(1).map { it.toDouble() }
        assertEquals(448252.0, e, 5.0); assertEquals(5411943.0, n, 15.0)
        assertEquals("JO51", Geo.locator(51.48, 11.97).take(4))
        assertEquals("51° 30′ 00.0″ N", Geo.dms(51.5, "N", "S"))
        assertEquals("52° 00′ 00.0″ S", Geo.dms(-51.999999999, "N", "S"))
        assertEquals("С", Geo.rose(359.0))
        assertEquals(111195.0, Geo.distance(0.0, 0.0, 1.0, 0.0), 5.0)
    }

    @Test fun channels() {
        assertEquals("B3", Radio.lte(1300).band); assertEquals(1815.0, Radio.lte(1300).mhz!!, 0.01)
        assertEquals("B20", Radio.lte(6300).band); assertEquals(806.0, Radio.lte(6300).mhz!!, 0.01)
        assertEquals(3600.0, Radio.nr(640000).mhz!!, 0.01)
        assertEquals(2112.8, Radio.umts(10564).mhz!!, 0.01)
        assertEquals(36, Radio.wifiChannel(5180)); assertEquals(6, Radio.wifiChannel(2437))
    }

    @Test fun nmea() {
        val n = Nmea()
        n.feed("\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47")
        assertEquals(545.4, n.msl!!, 0.0); assertEquals(46.9, n.geoid!!, 0.0)
        n.feed("\$GPGSA,A,3,04,05,,09,12,,,24,,,,,2.5,1.3,2.1*39")
        assertEquals(1.3, n.hdop!!, 0.0); assertEquals(3, n.fixDim)
        n.feed("\$GPGSA,A,3,04,05,,09,12,,,24,,,,,9.5,9.3,9.1*39")
        assertEquals("битая сумма игнорируется", 1.3, n.hdop!!, 0.0)
    }

    @Test fun trip() {
        val t = Trip()
        for (i in 0..100) t.add(1000L + i * 1000, 51.0 + i * 0.00009, 12.0, 10.0, 100.0 + i, 5.0)
        assertEquals(1000.0, t.distance, 0.1); assertEquals(10.0, t.avgMoving, 0.01); assertEquals(100.0, t.climb, 0.1)
        val s = Trip()
        for (i in 0..600) s.add(1000L + i * 1000, 51.0 + (i % 3) * 0.00002, 12.0, 0.1, null, 5.0)
        assertEquals("стоим на месте", 0.0, s.distance, 0.0)
        val g = Trip()
        g.add(1000, 51.0, 12.0, 20.0, null, 5.0); g.add(61000, 51.01, 12.0, 20.0, null, 5.0)
        assertEquals("тоннель", 1112.0, g.distance, 2.0)
    }
}

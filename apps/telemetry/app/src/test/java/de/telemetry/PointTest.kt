package de.telemetry

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

class PointTest {
    private val la = 51.5; private val lo = 11.95
    private fun fix(i: Int, e: Double, n: Double, h: Double, acc: Double = 4.0) = Fix(i * 1000L, la + n / 111195, lo + e / 111195 / cos(la * PI / 180), 100 + h, acc, 5.0)
    private fun off(x: Double, y: Double) = Geo.distance(la, lo, x, y)

    @Test fun averagingBeatsSingleFix() {
        val r = Random(1); val e = PointMath.estimate(List(900) { fix(it, r.nextGaussian() * 3, r.nextGaussian() * 3, r.nextGaussian() * 5) })!!
        assertTrue("${off(e.lat, e.lon)}", off(e.lat, e.lon) < 0.4); assertEquals(100.0, e.alt!!, 0.7)
        assertEquals("68 % двумерного разброса = 1,51σ", 4.5, e.r68, 0.4); assertEquals("95 % = 2,45σ", 7.3, e.r95, 0.6)
    }

    @Test fun outliersAreDropped() {
        val r = Random(2)
        val e = PointMath.estimate(List(600) { if (it % 10 == 0) fix(it, 80.0, 40.0, 60.0) else fix(it, r.nextGaussian(), r.nextGaussian(), r.nextGaussian()) })!!
        assertTrue("${off(e.lat, e.lon)}", off(e.lat, e.lon) < 0.3); assertEquals(100.0, e.alt!!, 0.4); assertTrue(e.used in 530..540)
    }

    @Test fun edgeCases() {
        assertNull(PointMath.estimate(emptyList())); assertNull(PointMath.combine(emptyList()))
        val e = PointMath.estimate(listOf(Fix(0, la, lo, null, 5.0, null)))!!
        assertEquals(la, e.lat, 1e-12); assertNull(e.alt); assertEquals(0.0, e.r95, 0.0)
    }

    private fun ses(east: Double, min: Int, acc: Double = 4.0) = fix(0, east, 0.0, east).let { Session(east.toLong() + 5, min * 60_000L, 600, 590, it.lat, it.lon, it.alt, 45.0, 2.0, 4.0, 3.0, acc, 20.5) }

    @Test fun sessionsCombine() {
        val c = PointMath.combine(listOf(ses(2.0, 20), ses(-2.0, 30)))!!
        assertEquals("после 15 минут вес одинаков", 0.0, off(c.lat, c.lon), 0.01); assertEquals(2.0, c.spread!!, 0.01); assertEquals(2.0, c.altSpread!!, 0.01)
        assertNull(PointMath.combine(listOf(ses(2.0, 20)))!!.spread)
        val q = PointMath.combine(listOf(ses(0.0, 20), ses(10.0, 1)))!!
        assertTrue("минутный подход почти не влияет", off(q.lat, q.lon) < 0.7)
    }

    @Test fun storage() {
        val p = listOf(GeoPoint(1, "Столб\t№ 5", 1.8, listOf(ses(1.0, 5), ses(2.0, 6).copy(alt = null, geoid = null, altSd = null))), GeoPoint(2, "", 0.0, emptyList()))
        val q = PointMath.read(PointMath.write(p) + "S\t12\tобрыв")
        assertEquals(2, q.size); assertEquals("Столб № 5", q[0].name); assertEquals(p[0].sessions, q[0].sessions); assertEquals(p[1], q[1])
    }
}

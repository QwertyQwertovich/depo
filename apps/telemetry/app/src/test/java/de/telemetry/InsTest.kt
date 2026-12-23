package de.telemetry

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

class InsTest {
    private val g = 9.80665; private val la = 51.5; private val lo = 12.0
    /** Телефон экраном вверх: азимут верха [az] в системе датчиков. */
    private fun rot(az: Double) = floatArrayOf(cos(az).toFloat(), sin(az).toFloat(), 0f, -sin(az).toFloat(), cos(az).toFloat(), 0f, 0f, 0f, 1f)
    private fun err(i: Ins, d: Dead, e: Double, n: Double) = hypot(d.e - e, d.n - n)

    @Test fun azimuthIsContinuousWhenPhoneIsRaised() {
        // верх на восток, телефон поднимают от «плашмя» до «стоя»
        for (t in listOf(0.0, 0.5, 1.0, PI / 2)) {
            val c = cos(t).toFloat(); val s = sin(t).toFloat()
            // столбцы: X = юг, Y = (cos,0,sin), Z = (−sin,0,cos)
            assertEquals(PI / 2, Ins.azimuth(floatArrayOf(0f, c, -s, -1f, 0f, 0f, 0f, s, c)), 1e-6)
        }
    }

    @Test fun planeMatchesGreatCircle() {
        val p = Plane(la, lo)
        assertEquals(1000.0, Geo.distance(la, lo, p.lat(1000.0), lo), 4.0); assertEquals(1000.0, Geo.distance(la, lo, la, p.lon(1000.0)), 4.0)
        assertEquals(1234.5, p.east(p.lon(1234.5)), 1e-6)
    }

    private class Result(val ins: Ins, val e: Double, val n: Double, val path: Double, val cut: Double)

    /** Прогулка по квадрату: [psi] — истинный поворот к северу, [compassErr] — ошибка компаса, [real] — настоящая длина шага к расчётной. */
    private fun walk(psi: Double, compassErr: Double, real: Double, gpsOn: Boolean): Result {
        val r = Random(3); val i = Ins(InsStart(la, lo, 1.0, true)); val dt = 0.01; var e = 0.0; var n = 0.0; var path = 0.0
        val v = 1.8 * real * 0.695; val total = 363.0
        for (k in 0 until (total / dt).toInt()) {
            val t = k * dt; val w = t - 3; val side = (max(0.0, w) / 60).toInt(); val course = side * PI / 2 + 0.3
            val go = w > 0
            if (go) { e += v * dt * sin(course); n += v * dt * cos(course); path += v * dt }
            val up = if (go) 3 * sin(2 * PI * 1.8 * w) else 0.0
            i.imu(t, floatArrayOf((r.nextGaussian() * 0.3).toFloat(), (r.nextGaussian() * 0.3).toFloat(), (g + up + r.nextGaussian() * 0.3).toFloat()), 0.1, rot(course - psi))
            if (k % 20 == 0) i.compass(t, psi + compassErr)
            if (gpsOn && k % 100 == 0) i.gps(i.plane.lat(n + r.nextGaussian() * 4), i.plane.lon(e + r.nextGaussian() * 4), 5.0, if (go) v else 0.0, course + r.nextGaussian() * 0.2, 0.5, 0.0)
        }
        return Result(i, e, n, path, 0.0)
    }

    @Test fun walkingFree() {
        val r = walk(1.0, 0.0, 1.0, false); val f = r.ins.free!!
        assertEquals("шаги", 360 * 1.8, r.ins.stepCount.toDouble(), 4.0)
        assertEquals("путь", r.path, f.distance, r.path * 0.03)
        assertTrue("ошибка ${err(r.ins, f, r.e, r.n)}", err(r.ins, f, r.e, r.n) < 15)
    }

    @Test fun walkingGpsLearnsStepAndDirection() {
        val r = walk(-2.0, 0.4, 1.12, true); val c = r.ins.fixed as Walk
        assertTrue("с GPS ${err(r.ins, c, r.e, r.n)}", err(r.ins, c, r.e, r.n) < 5)
        assertEquals("длина шага", 1.12, c.scale, 0.05)
        assertTrue("путь без GPS короче настоящего", r.ins.free!!.distance < r.path * 0.95)
    }

    @Test fun shakesAreNotSteps() {
        var c = 0; val s = Steps { _, _ -> c++ }
        for (k in 0 until 3000) { val t = k * 0.01; s.add(t, 0.01, if (t % 5 < 0.25) 6.0 else if (t % 5 < 0.5) -6.0 else 0.0, 0.0) }
        assertEquals(0, c)
    }

    /** Перегон: стоянка, разгон, ход с поворотом, торможение, стоянка. GPS пропадает между [from] и [to]. */
    private fun ride(psiErr: Double, bias: Double, from: Double, to: Double, end: Double = 170.0, shake: Double = 0.12): Result {
        val r = Random(5); val psi = 0.7; val mount = 0.9; val i = Ins(InsStart(la, lo, 1.0, false)); val dt = 0.01
        var v = 0.0; var course = 1.2; var e = 0.0; var n = 0.0; var path = 0.0; var cut = 0.0
        for (k in 0 until (end / dt).toInt()) {
            val t = k * dt
            val a = when { t < 10 -> 0.0; t < 28 -> 0.9; t < 110 -> 0.0; t < 128 -> -0.9; else -> 0.0 }
            val w = if (t in 60.0..80.0) PI / 2 / 20 else 0.0
            v = max(0.0, v + a * dt); course += w * dt; e += v * dt * sin(course); n += v * dt * cos(course); path += v * dt
            // вперёд a, вправо v·w; верх телефона повёрнут от носа вагона на mount
            val lat = v * w; val sd = if (v > 0.1) shake else 0.008
            val af = a * cos(mount) + lat * sin(mount) + bias; val ar = -a * sin(mount) + lat * cos(mount) - bias
            i.imu(t, floatArrayOf((ar + r.nextGaussian() * sd).toFloat(), (af + r.nextGaussian() * sd).toFloat(), (g + r.nextGaussian() * sd).toFloat()), abs(w) + 0.005, rot(course + mount - psi))
            if (k % 20 == 0) i.compass(t, psi + psiErr)
            if (k % 100 == 0 && t !in from..to) i.gps(i.plane.lat(n + r.nextGaussian() * 3), i.plane.lon(e + r.nextGaussian() * 3), 4.0, v, course, 0.3, 0.0)
            if (abs(t - to) < dt / 2) cut = err(i, i.fixed!!, e, n)
        }
        return Result(i, e, n, path, cut)
    }

    @Test fun rideFree() {
        val r = ride(0.0, 0.05, 0.0, 999.0); val f = r.ins.free as Ride
        println("ride free: ${err(r.ins, f, r.e, r.n)} m of ${r.path}, sigma ${f.sigma}")
        assertTrue("начали стоя", r.ins.calmStart); assertTrue("остановку заметили", r.ins.still); assertEquals(0.0, f.speed, 0.1)
        assertTrue("ошибка ${err(r.ins, f, r.e, r.n)} из ${r.path}", err(r.ins, f, r.e, r.n) < r.path * 0.05)
        assertEquals("нос вагона относительно телефона", -0.9, wrap(f.mount!!), 0.1)
    }

    @Test fun rideGpsFixesHeadingAndSurvivesTunnel() {
        val r = ride(0.35, 0.05, 50.0, 100.0); val c = r.ins.fixed as Ride
        println("tunnel 50 s: ${r.cut} m; end ${err(r.ins, c, r.e, r.n)}; free ${err(r.ins, r.ins.free!!, r.e, r.n)}")
        assertTrue("выход из туннеля ${r.cut}", r.cut < 60); assertTrue(err(r.ins, c, r.e, r.n) < 6)
        assertTrue("без GPS ошибка компаса остаётся", err(r.ins, r.ins.free!!, r.e, r.n) > 200)
        assertEquals("направление исправлено", 0.7, wrap(c.heading), 0.08)
    }

    @Test fun smoothCruiseIsNotAStop() {
        val r = ride(0.0, 0.0, 0.0, 999.0, end = 100.0, shake = 0.05)
        assertFalse(r.ins.still); assertEquals(16.2, (r.ins.free as Ride).speed, 2.0)
    }

    @Test fun rowsSurviveSaving() {
        val p = InsPoint(5L, la, lo, 1.5, 10.0, Double.NaN, la, lo, 2.0, 11.0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 7)
        val q = InsPoint.parse(p.row())!!
        assertEquals(15, InsPoint.HEAD.split(',').size); assertEquals(la, q.cLat, 0.0); assertFalse(q.hasGps); assertTrue(q.fSpeed.isNaN()); assertEquals(7, q.steps)
        assertNull("оборванная строка", InsPoint.parse("5,51.5,12"))
    }

    @Test fun gpsJumpIsIgnoredButPersistentShiftIsAccepted() {
        val d = Walk(0.0, 0.3, 1.0, 1.0, 0.1)
        d.gpsPosition(500.0, 0.0, 5.0); assertEquals(0.0, d.e, 1e-9)
        repeat(8) { d.gpsPosition(500.0, 0.0, 5.0) }; assertEquals(500.0, d.e, 15.0)
    }
}

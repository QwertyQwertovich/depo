package de.telemetry

import kotlin.math.*

/** Местная плоскость вокруг начальной точки: метры на восток и на север. */
class Plane(val lat0: Double, val lon0: Double) {
    private val s = 1 - 0.00669437999 * sin(lat0 * PI / 180).pow(2)
    private val mLat = 6378137.0 * (1 - 0.00669437999) / s.pow(1.5) * PI / 180
    private val mLon = 6378137.0 / sqrt(s) * cos(lat0 * PI / 180) * PI / 180
    fun east(lon: Double) = (lon - lon0) * mLon
    fun north(lat: Double) = (lat - lat0) * mLat
    fun lat(n: Double) = lat0 + n / mLat
    fun lon(e: Double) = lon0 + e / mLon
}

/** Фильтр Калмана с поправками по одному числу: обращать матрицы не нужно. */
class Kalman(val x: DoubleArray, sigma: DoubleArray) {
    private val n = x.size
    var p = Array(n) { i -> DoubleArray(n) { if (it == i) sigma[i] * sigma[i] else 0.0 } }; private set

    /** [f] — матрица перехода, [q] — прибавка дисперсии. Само состояние меняет вызывающий. */
    fun predict(f: Array<DoubleArray>, q: DoubleArray) {
        val a = Array(n) { i -> DoubleArray(n) { j -> var s = 0.0; for (k in 0 until n) s += f[i][k] * p[k][j]; s } }
        p = Array(n) { i -> DoubleArray(n) { j -> var s = if (i == j) q[i] else 0.0; for (k in 0 until n) s += a[i][k] * f[j][k]; s } }
    }
    fun variance(h: DoubleArray): Double { var s = 0.0; for (i in 0 until n) for (j in 0 until n) s += h[i] * p[i][j] * h[j]; return s }
    /** [res] — измерено минус ожидалось, [r] — дисперсия измерения. */
    fun update(h: DoubleArray, res: Double, r: Double) {
        val ph = DoubleArray(n) { i -> var s = 0.0; for (k in 0 until n) s += p[i][k] * h[k]; s }
        var s = r; for (i in 0 until n) s += h[i] * ph[i]
        for (i in 0 until n) x[i] += ph[i] / s * res
        for (i in 0 until n) for (j in 0 until n) p[i][j] -= ph[i] * ph[j] / s
    }
    fun widen(i: Int, sigma: Double) { p[i][i] = max(p[i][i], sigma * sigma) }
}

fun wrap(a: Double): Double { var x = a % (2 * PI); if (x > PI) x -= 2 * PI; if (x < -PI) x += 2 * PI; return x }

/**
 * Направления — азимуты в радианах. Система датчиков («игровой» вектор поворота) знает вертикаль,
 * но не север: угол psi до севера — неизвестная величина, её даёт компас, человек или GPS.
 */
abstract class Dead(protected val k: Kalman, private val psi: Int) {
    val e get() = k.x[0]; val n get() = k.x[1]
    var distance = 0.0; protected set
    /** Радиус, где положение окажется примерно в двух случаях из трёх, если модель верна. */
    val sigma get() = sqrt((k.p[0][0] + k.p[1][1]) / 2) * 1.51
    val heading get() = k.x[psi]
    val headingSigma get() = sqrt(k.p[psi][psi])
    private var rejected = 0
    protected fun row(vararg v: Pair<Int, Double>) = DoubleArray(k.x.size).also { a -> v.forEach { a[it.first] = it.second } }

    fun gpsPosition(ge: Double, gn: Double, acc: Double) {
        val r = (max(3.0, acc) * 1.5).pow(2); val de = ge - e; val dn = gn - n
        if (de * de / (k.p[0][0] + r) + dn * dn / (k.p[1][1] + r) > 16) {
            // одиночный скачок отбрасываем, а если GPS стоит на своём — сбились мы
            if (++rejected < 5) return
            k.widen(0, abs(de)); k.widen(1, abs(dn))
        }
        rejected = 0
        k.update(row(0 to 1.0), ge - e, r); k.update(row(1 to 1.0), gn - n, r)
    }
    abstract fun gpsCourse(speed: Double, course: Double, speedAcc: Double, yaw: Double)
}

/** Пешком: каждый шаг сдвигает точку. Состояние: восток, север, psi, поправка длины шага, как держат телефон. */
class Walk(psi: Double, psiSigma: Double, posSigma: Double, stepScale: Double, scaleSigma: Double) :
    Dead(Kalman(doubleArrayOf(0.0, 0.0, psi, stepScale, 0.0), doubleArrayOf(posSigma, posSigma, psiSigma, scaleSigma, 0.17)), 2) {
    val scale get() = k.x[3]; val scaleSigma get() = sqrt(k.p[3][3])
    fun step(len: Double, yaw: Double) {
        val a = yaw + k.x[2] + k.x[4]; val s = sin(a); val c = cos(a); val d = k.x[3] * len
        val f = Array(5) { i -> DoubleArray(5) { if (i == it) 1.0 else 0.0 } }
        f[0][2] = d * c; f[0][4] = d * c; f[0][3] = len * s; f[1][2] = -d * s; f[1][4] = -d * s; f[1][3] = len * c
        k.predict(f, doubleArrayOf(0.01, 0.01, 0.003.pow(2), 0.002.pow(2), 0.012.pow(2)))
        k.x[0] += d * s; k.x[1] += d * c; distance += d
    }
    fun compass(psi: Double) = k.update(row(2 to 1.0), wrap(psi - k.x[2]), 0.7.pow(2))
    override fun gpsCourse(speed: Double, course: Double, speedAcc: Double, yaw: Double) {
        if (speed < 0.8) return
        k.update(row(2 to 1.0, 4 to 1.0), wrap(course - yaw - k.x[2] - k.x[4]), 0.45.pow(2))
    }
    /** Телефон переложили: направление движения относительно него больше не известно. */
    fun handled() = k.widen(4, 1.0)
}

/** В транспорте: ускорение складывается в скорость, скорость — в путь. Состояние: место, скорость, psi, смещения акселерометра. */
class Ride(psi: Double, psiSigma: Double, posSigma: Double, ve: Double, vn: Double, vSigma: Double, bf: Double, br: Double, bSigma: Double) :
    Dead(Kalman(doubleArrayOf(0.0, 0.0, ve, vn, psi, bf, br), doubleArrayOf(posSigma, posSigma, vSigma, vSigma, psiSigma, bSigma, bSigma)), 4) {
    val ve get() = k.x[2]; val vn get() = k.x[3]
    val speed get() = hypot(ve, vn)
    private var ms = 0.0; private var mc = 0.0; private var mt = 0.0
    /** Куда смотрит нос вагона относительно телефона; null — ещё не понятно. */
    var mount: Double? = null; private set

    fun move(af: Double, ar: Double, yaw: Double, yawRate: Double, dt: Double) {
        val a = yaw + k.x[4]; val s = sin(a); val c = cos(a); val u = af - k.x[5]; val w = ar - k.x[6]
        val ae = u * s + w * c; val an = u * c - w * s
        val f = Array(7) { i -> DoubleArray(7) { if (i == it) 1.0 else 0.0 } }
        f[0][2] = dt; f[1][3] = dt
        f[2][4] = an * dt; f[3][4] = -ae * dt; f[2][5] = -s * dt; f[2][6] = -c * dt; f[3][5] = -c * dt; f[3][6] = s * dt
        k.predict(f, doubleArrayOf(0.0, 0.0, 0.0036 * dt, 0.0036 * dt, 1.6e-7 * dt, 4e-6 * dt, 4e-6 * dt))
        val de = (k.x[2] + ae * dt / 2) * dt; val dn = (k.x[3] + an * dt / 2) * dt
        k.x[0] += de; k.x[1] += dn; k.x[2] += ae * dt; k.x[3] += an * dt; distance += hypot(de, dn)
        rail(yaw, yawRate, dt)
    }

    /** Транспорт не едет боком: как только понятно, где у него нос, поперечная скорость приводится к нулю. */
    private fun rail(yaw: Double, yawRate: Double, dt: Double) {
        val m = mount
        if (m == null) {
            // ошибка курса относительно телефона: незнание севера сюда не входит
            val co = atan2(ve, vn)
            if (speed > 4 && abs(yawRate) < 0.05 && k.variance(row(2 to cos(co), 3 to -sin(co), 4 to -speed)) < (0.15 * speed).pow(2)) {
                val d = atan2(ve, vn) - k.x[4] - yaw; ms += sin(d) * dt; mc += cos(d) * dt; mt += dt
                if (mt >= 3) mount = atan2(ms, mc)
            }
            return
        }
        val c = yaw + k.x[4] + m; val lat = ve * cos(c) - vn * sin(c); val fwd = ve * sin(c) + vn * cos(c)
        k.update(row(2 to cos(c), 3 to -sin(c), 4 to -fwd), -lat, 0.25 / dt * 0.2)
    }
    fun stopped() { k.update(row(2 to 1.0), -ve, 0.0025); k.update(row(3 to 1.0), -vn, 0.0025) }
    fun handled() { mount = null; ms = 0.0; mc = 0.0; mt = 0.0; k.widen(5, 0.1); k.widen(6, 0.1); k.widen(2, 1.0); k.widen(3, 1.0) }
    override fun gpsCourse(speed: Double, course: Double, speedAcc: Double, yaw: Double) {
        val r = max(0.3, speedAcc).pow(2)
        k.update(row(2 to 1.0), speed * sin(course) - ve, r); k.update(row(3 to 1.0), speed * cos(course) - vn, r)
    }
}

/** Шаги по вертикальному ускорению; длина — по размаху (формула Вайнберга). */
class Steps(private val emit: (len: Double, yaw: Double) -> Unit) {
    private var l1 = 0.0; private var l2 = 0.0; private var hi = 0.0; private var lo = 0.0
    private var armed = false; private var last = -10.0; private val wait = ArrayList<Pair<Double, Double>>()
    var count = 0; private set
    fun add(t: Double, dt: Double, vertical: Double, yaw: Double) {
        val a = 1 - exp(-2 * PI * 3 * dt); l1 += a * (vertical - l1); l2 += a * (l1 - l2)
        hi = max(hi, l2); lo = min(lo, l2)
        if (l2 > 0.6) armed = true
        if (!armed || l2 > 0 || t - last < 0.3) return
        armed = false
        val gap = t - last; last = t; val len = 0.48 * (hi - lo).pow(0.25); hi = 0.0; lo = 0.0
        if (gap > 1.5) wait.clear()
        // одиночные толчки — не ходьба: ждём четвёртого шага подряд и тогда засчитываем все
        if (wait.size < 3) { wait += len to yaw; return }
        if (wait.size == 3) { wait.forEach { count++; emit(it.first, it.second) }; wait += len to yaw }
        count++; emit(len, yaw)
    }
}

class InsStart(val lat: Double, val lon: Double, val sigma: Double, val walking: Boolean,
               /** Азимут верха телефона от истинного севера, если человек задал его сам. */
               val azimuth: Double? = null, val speed: Double = 0.0, val course: Double = 0.0, val stepScale: Double = 1.0, val stepSigma: Double = 0.12)

/** Два независимых счисления из одной точки: только по датчикам и с поправкой по GPS. Время — в секундах. */
class Ins(val start: InsStart) {
    companion object {
        const val SETTLE = 3.0
        /** Азимут телефона в системе матрицы [r]: верх, а если телефон стоит — задняя сторона. */
        fun azimuth(r: FloatArray): Double {
            val x = r[1] - r[2]; val y = r[4] - r[5]
            return if (hypot(x, y) > 0.2f) atan2(x.toDouble(), y.toDouble()) else atan2(r[0].toDouble(), r[3].toDouble()) - PI / 2
        }
    }
    val plane = Plane(start.lat, start.lon)
    var free: Dead? = null; private set
    var fixed: Dead? = null; private set
    /** Начинали стоя: смещения датчиков измерены. */
    var calmStart = false; private set
    var still = false; private set
    var compassUsed = false; private set
    private var t0 = Double.NaN; private var tp = 0.0; var yaw = 0.0; private set
    private var cs = 0.0; private var cc = 0.0; private var compassAt = -9.0; private var compassPsi = 0.0
    private var sf = 0.0; private var sr = 0.0; private var cnt = 0
    private var bf = 0.0; private var br = 0.0; private var bt = 0.0; private var bn = 0; private var yaw0 = 0.0
    private var noise = 0.02; private var tilt = FloatArray(3); private var handledAt = -9.0
    private val win = ArrayDeque<Double>(); private var gyroMax = 0.0; private var gyroSum = 0.0; private var gpsMoving = -9.0
    private val walkers get() = listOfNotNull(free as? Walk, fixed as? Walk)
    private val rides get() = listOfNotNull(free as? Ride, fixed as? Ride)
    private val steps = Steps { l, y -> walkers.forEach { it.step(l, y) } }
    val stepCount get() = steps.count
    val ready get() = free != null

    /** [psi] — поворот от системы датчиков к истинному северу по компасу. */
    fun compass(t: Double, psi: Double) {
        cs += sin(psi); cc += cos(psi); compassPsi = psi
        if (ready && t - compassAt >= 1) { compassAt = t; walkers.forEach { it.compass(psi) } }
    }

    private fun std() = if (win.size < 2) 9.0 else { val m = win.average(); sqrt(win.sumOf { (it - m).pow(2) } / win.size) }

    /** [r] — матрица «телефон → система датчиков», [a] — акселерометр, [gyro] — модуль угловой скорости, рад/с. */
    fun imu(t: Double, a: FloatArray, gyro: Double, r: FloatArray) {
        if (t0.isNaN()) { t0 = t; tp = t; yaw = azimuth(r); yaw0 = yaw; for (i in 0..2) tilt[i] = r[6 + i]; return }
        val dt = t - tp; if (dt <= 0) return; tp = t
        val x = r[0] * a[0] + r[1] * a[1] + r[2] * a[2]; val y = r[3] * a[0] + r[4] * a[1] + r[5] * a[2]
        val z = r[6] * a[0] + r[7] * a[1] + r[8] * a[2] - 9.80665
        yaw = azimuth(r); val s = sin(yaw); val c = cos(yaw)
        val f = x * s + y * c; val q = x * c - y * s
        win.addLast(sqrt((a[0] * a[0] + a[1] * a[1] + a[2] * a[2]).toDouble())); while (win.size > 200) win.removeFirst()
        gyroSum += (gyro - gyroSum) * min(1.0, dt / 0.5)
        if (!ready) { sf += f; sr += q; cnt++; gyroMax = max(gyroMax, gyroSum); if (t - t0 >= SETTLE) begin() else return }
        // телефон взяли в руки или переложили
        val dot = tilt[0] * r[6] + tilt[1] * r[7] + tilt[2] * r[8]
        for (i in 0..2) tilt[i] += ((r[6 + i] - tilt[i]) * min(1.0, dt / 2)).toFloat()
        if ((dot < 0.8 || (!start.walking && gyro > 2.0)) && t - handledAt > 2) { handledAt = t; walkers.forEach { it.handled() }; rides.forEach { it.handled() } }
        if (start.walking) { steps.add(t, dt, z, yaw); return }
        // после пропуска отсчётов ускорение неизвестно: считаем движение равномерным
        if (dt > 0.5) { rides.forEach { it.move(0.0, 0.0, yaw, 0.0, dt); it.handled() }; bf = 0.0; br = 0.0; bt = 0.0; bn = 0; yaw0 = yaw; return }
        bf += f; br += q; bt += dt; bn++
        if (bt < 0.05) return
        still = win.size >= 200 && std() < noise && gyroSum < 0.03
        val rate = wrap(yaw - yaw0) / bt; yaw0 = yaw
        rides.forEach { it.move(bf / bn, br / bn, yaw, rate, bt); if (still && !(it === fixed && t - gpsMoving < 3)) it.stopped() }
        bf = 0.0; br = 0.0; bt = 0.0; bn = 0
    }

    private fun begin() {
        val sd = std(); calmStart = sd < 0.05 && gyroMax < 0.05 && start.speed < 1
        // порог покоя — по шуму этого телефона, но не выше тряски даже очень плавного вагона
        if (calmStart) noise = (sd * 2.5).coerceIn(0.015, 0.04)
        compassUsed = start.azimuth == null && hypot(cs, cc) > 0
        val psi = when { start.azimuth != null -> start.azimuth * PI / 180 - yaw; compassUsed -> atan2(cs, cc); else -> 0.0 }
        val ps = when { start.azimuth != null -> 0.09; compassUsed -> 0.35; else -> 1.8 }
        val v = start.speed; val co = start.course
        fun make(): Dead = if (start.walking) Walk(psi, ps, start.sigma, start.stepScale, start.stepSigma)
            else Ride(psi, ps, start.sigma, v * sin(co), v * cos(co), if (v > 0) 0.7 else if (calmStart) 0.05 else 1.0, if (calmStart) sf / cnt else 0.0, if (calmStart) sr / cnt else 0.0, if (calmStart) 0.02 else 0.08)
        free = make(); fixed = make()
    }

    /** Поправка по GPS; [age] — насколько замер старше последних датчиков, с. */
    fun gps(lat: Double, lon: Double, acc: Double, speed: Double?, course: Double?, speedAcc: Double, age: Double) {
        val d = fixed ?: return
        if (acc > 50) return
        if (speed != null && speed > 1) gpsMoving = tp
        val a = age.coerceIn(0.0, 2.0); val r = d as? Ride
        d.gpsPosition(plane.east(lon) + (r?.ve ?: 0.0) * a, plane.north(lat) + (r?.vn ?: 0.0) * a, acc)
        if (speed != null && course != null && speed > 0.8) d.gpsCourse(speed, course, speedAcc, yaw)
        else if (speed != null && speed < 0.3 && r != null) d.gpsCourse(0.0, 0.0, max(0.5, speedAcc), yaw)
    }
    /** Человек подтвердил, что стоит. */
    fun standing() = rides.forEach { it.stopped() }
}

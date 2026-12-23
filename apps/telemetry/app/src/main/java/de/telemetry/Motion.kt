package de.telemetry

import kotlin.math.*

/** Углы по вектору силы тяжести (телефон лежит экраном вверх: z = +g). */
object Tilt {
    /** Отклонение экрана от горизонтали, 0..180°. */
    fun total(x: Double, y: Double, z: Double): Double = acos((z / sqrt(x * x + y * y + z * z)).coerceIn(-1.0, 1.0)) * 180 / PI
    /** Подъём верхнего края, °. */
    fun pitch(x: Double, y: Double, z: Double): Double = atan2(y, hypot(x, z)) * 180 / PI
    /** Подъём левого края минус правого; правый край выше — плюс. */
    fun roll(x: Double, y: Double, z: Double): Double = atan2(x, hypot(y, z)) * 180 / PI
    /** Поворот вертикально стоящего телефона в плоскости экрана, −180..180°. */
    fun plane(x: Double, y: Double): Double = atan2(x, y) * 180 / PI
}

object Spectrum {
    /** Амплитудный спектр (окно Ханна, среднее вычтено): амплитуда синусоиды в единицах входа. Длина — степень двойки. */
    fun amplitudes(src: DoubleArray): DoubleArray {
        val n = src.size; require(n >= 2 && n and (n - 1) == 0)
        val mean = src.average()
        val re = DoubleArray(n) { (src[it] - mean) * (0.5 - 0.5 * cos(2 * PI * it / n)) }; val im = DoubleArray(n)
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= n) {
            val a = -2 * PI / len
            for (i in 0 until n step len) for (k in 0 until len / 2) {
                val c = cos(a * k); val s = sin(a * k); val p = i + k; val q = p + len / 2
                val tr = re[q] * c - im[q] * s; val ti = re[q] * s + im[q] * c
                re[q] = re[p] - tr; im[q] = im[p] - ti; re[p] += tr; im[p] += ti
            }
            len *= 2
        }
        return DoubleArray(n / 2) { 4 * hypot(re[it], im[it]) / n } // 2/n и ещё 2 за окно Ханна
    }

    /** Частота главного пика с уточнением по соседним отсчётам; ниже [fromHz] — наклон руки, не вибрация. */
    fun peak(amp: DoubleArray, rate: Double, fromHz: Double = 2.0): Pair<Double, Double>? {
        val step = rate / (amp.size * 2); val from = max(1, ceil(fromHz / step).toInt())
        if (from >= amp.size - 1) return null
        val i = (from until amp.size - 1).maxBy { amp[it] }
        val a = amp[i - 1]; val b = amp[i]; val c = amp[i + 1]; val d = a - 2 * b + c
        val shift = if (abs(d) < 1e-12) 0.0 else (0.5 * (a - c) / d).coerceIn(-0.5, 0.5)
        return (i + shift) * step to b
    }

    /** Поправка A (МЭК 61672) на частоте [f], дБ: так слышит ухо, низкие частоты ослаблены. */
    fun aWeight(f: Double): Double {
        if (f < 1) return -200.0
        val q = f * f; val h = 12194.0 * 12194
        return 20 * log10(h * q * q / ((q + 20.6 * 20.6) * sqrt((q + 107.7 * 107.7) * (q + 737.9 * 737.9)) * (q + h))) + 2.0
    }

    /** Уровень звука относительно полной шкалы: без коррекции (Z) и с коррекцией A. Длина — степень двойки. */
    fun sound(buf: ShortArray, rate: Double): Pair<Double, Double> {
        val amp = amplitudes(DoubleArray(buf.size) { buf[it] / 32768.0 }); var z = 0.0; var a = 0.0
        for (i in 1 until amp.size) { val p = amp[i] * amp[i] / 3; z += p; a += p * 10.0.pow(aWeight(i * rate / buf.size) / 10) }
        fun db(p: Double) = max(-120.0, 10 * log10(max(1e-12, p)))
        return db(z) to db(a)
    }
}

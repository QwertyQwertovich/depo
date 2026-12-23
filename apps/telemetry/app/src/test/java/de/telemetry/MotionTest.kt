package de.telemetry

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class MotionTest {
    private val g = 9.80665
    @Test fun angles() {
        assertEquals(0.0, Tilt.total(0.0, 0.0, g), 1e-6); assertEquals(180.0, Tilt.total(0.0, 0.0, -g), 1e-6)
        val a = 30 * PI / 180
        assertEquals(30.0, Tilt.pitch(0.0, g * sin(a), g * cos(a)), 1e-6)
        assertEquals(30.0, Tilt.roll(g * sin(a), 0.0, g * cos(a)), 1e-6)
        assertEquals(0.0, Tilt.plane(0.0, g), 1e-6); assertEquals(90.0, Tilt.plane(g, 0.0), 1e-6)
    }

    @Test fun vibration() {
        val rate = 200.0
        val amp = Spectrum.amplitudes(DoubleArray(512) { g + 0.5 * sin(2 * PI * 23.4 * it / rate) })
        val (f, a) = Spectrum.peak(amp, rate)!!
        assertEquals(23.4, f, 0.15); assertEquals(0.5, a, 0.08)
        val from = ceil(2 / (rate / 512)).toInt()
        assertEquals(0.5 / sqrt(2.0), sqrt((from until amp.size).sumOf { amp[it] * amp[it] / 2 } / 1.5), 0.01)
    }

    private fun tone(f: Double) = ShortArray(4096) { (32767 * sin(2 * PI * f * it / 44100)).toInt().toShort() }

    @Test fun sound() {
        val (z, a) = Spectrum.sound(tone(1000.0), 44100.0)
        assertEquals(-3.0, z, 0.1); assertEquals(-3.0, a, 0.1)
        val (z2, a2) = Spectrum.sound(tone(100.0), 44100.0)
        assertEquals(-3.0, z2, 0.1); assertEquals("100 Гц: −19,1 дБ", -19.1, a2 - z2, 0.5)
        assertEquals(-120.0, Spectrum.sound(ShortArray(4096), 44100.0).first, 0.0)
        for ((f, w) in listOf(31.5 to -39.4, 125.0 to -16.1, 1000.0 to 0.0, 4000.0 to 1.0, 8000.0 to -1.1)) assertEquals("$f", w, Spectrum.aWeight(f), 0.15)
    }
}

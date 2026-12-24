package de.perron

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.hypot

/** Turns any app icon into a neon sign: a dark tile whose outlines glow in the icon's own colours. */
object Neon {
    fun icon(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height; val n = w * h
        val px = IntArray(n).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val mask = FloatArray(n) { Color.alpha(px[it]) / 255f }
        val rgb = Array(3) { c -> FloatArray(n) { (px[it] shr (16 - 8 * c) and 255) / 255f * mask[it] } }

        // outlines: the strongest colour step at every point, without the icon's own border
        val soft = blur(mask, w, h, s(w, 5))
        val lines = FloatArray(n)
        for (c in 0..2) {
            val g = blur(rgb[c], w, h, s(w, 1.5f))
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                val gx = g[i - w + 1] + 2 * g[i + 1] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - 1] - g[i + w - 1]
                val gy = g[i + w - 1] + 2 * g[i + w] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - w] - g[i - w + 1]
                lines[i] = maxOf(lines[i], hypot(gx, gy))
            }
        }
        for (i in 0 until n) lines[i] *= ((soft[i] - 0.72f) / 0.2f).coerceIn(0f, 1f)
        // pale icons get more contrast
        val top = lines.sortedArray()[(n * 0.985f).toInt()]
        val gain = (0.75f / top.coerceAtLeast(0.01f)).coerceIn(1f, 3f)
        for (i in 0 until n) lines[i] = ((lines[i] * gain - 0.18f) / 0.5f).coerceIn(0f, 1f)
        val light = blur(lines, w, h, s(w, 7))

        // the colour near each line: saturated neighbours count more
        val r6 = s(w, 6)
        val sat = FloatArray(n) { i -> maxOf(rgb[0][i], rgb[1][i], rgb[2][i]) - minOf(rgb[0][i], rgb[1][i], rgb[2][i]) + 0.001f }
        val near = Array(3) { c -> blur(FloatArray(n) { rgb[c][it] * sat[it] }, w, h, r6) }
        val weight = blur(sat, w, h, r6)

        val thin = blur(mask, w, h, s(w, 1.5f))
        val rim = FloatArray(n) { (mask[it] - ((thin[it] - 0.62f) / 0.3f).coerceIn(0f, 1f)).coerceIn(0f, 1f) }
        val rimLight = blur(rim, w, h, s(w, 5))

        val out = IntArray(n); val v = FloatArray(3); val theme = FloatArray(3)
        for (i in 0 until n) {
            val a = mask[i]
            if (a <= 0f) continue
            val x = i % w / w.toFloat(); val y = i / w / h.toFloat(); val t = (x + y) / 2
            for (c in 0..2) { theme[c] = PINK[c] + (CYAN[c] - PINK[c]) * t; v[c] = near[c][i] / weight[i].coerceAtLeast(0.001f) }
            val lo = minOf(v[0], v[1], v[2]); val span = maxOf(v[0], v[1], v[2]) - lo
            val own = (span * 3 - 0.3f).coerceIn(0f, 1f) // grey icons take the colours of the theme
            var p = (a * 255).toInt() shl 24
            for (c in 0..2) {
                val col = ((v[c] - lo) / span.coerceAtLeast(0.001f) * 0.85f + 0.15f) * own + theme[c] * (1 - own)
                val sum = BACK[c] * (1 - 0.35f * y) + col * light[i] * 0.85f + (col * 0.75f + 0.25f) * lines[i] +
                    theme[c] * (rimLight[i] * 1.6f).coerceAtMost(1f) * 0.6f + (theme[c] * 0.8f + 0.2f) * rim[i]
                p = p or ((sum.coerceIn(0f, 1f) * 255).toInt() shl (16 - 8 * c))
            }
            out[i] = p
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private val PINK = floatArrayOf(1f, 0.17f, 0.84f)
    private val CYAN = floatArrayOf(0.13f, 0.94f, 1f)
    private val BACK = floatArrayOf(0.022f, 0.008f, 0.045f)

    /** Sizes are meant for a 196 px icon. */
    private fun s(w: Int, r: Float) = (r * w / 196f + 0.3f).toInt().coerceAtLeast(1)
    private fun s(w: Int, r: Int) = s(w, r.toFloat())

    /** Three box blurs in both directions, close to a Gaussian; nothing (0) lies outside the picture. */
    private fun blur(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        var p = a.copyOf(); var q = FloatArray(a.size)
        repeat(3) {
            box(p, q, w, h, 1, w, r); box(q, p, h, w, w, 1, r)
        }
        return p
    }
    private fun box(a: FloatArray, o: FloatArray, len: Int, count: Int, step: Int, line: Int, r: Int) {
        val k = 1f / (2 * r + 1)
        for (l in 0 until count) {
            val s0 = l * line
            var sum = 0f
            for (i in 0 until r) sum += a[s0 + i * step]
            for (i in 0 until len) {
                if (i + r < len) sum += a[s0 + (i + r) * step]
                if (i - r - 1 >= 0) sum -= a[s0 + (i - r - 1) * step]
                o[s0 + i * step] = sum * k
            }
        }
    }
}

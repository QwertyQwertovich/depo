package de.telemetry

import java.util.Locale

object Fmt {
    private val RU = UI_LOCALE
    fun n(v: Number?, d: Int = 0): String = v?.toDouble()?.takeIf { !it.isNaN() }?.let { String.format(RU, "%.${d}f", it).let { s -> if (s.trimStart('-').all { c -> c == '0' || c == ',' || c == '.' }) s.trimStart('-') else s.replace('-', '−') } } ?: "—"
    fun u(v: Number?, unit: String, d: Int = 0): String = if (v == null || v.toDouble().isNaN()) "—" else n(v, d) + (if (unit == "°" || unit == "") "" else "\u00A0") + unit
    fun dist(m: Double): String = if (m < 1000) u(m, tr("м", "m")) else u(m / 1000, tr("км", "km"), if (m < 100_000) 2 else 1)
    fun dur(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
    fun days(ms: Long): String { val m = ms / 60000; return (if (m >= 1440) tr("${m / 1440} д ", "${m / 1440} d ") else "") + tr("${m / 60 % 24} ч ${m % 60} мин", "${m / 60 % 24} h ${m % 60} min") }
    fun bytes(b: Long): String = when { b < 1024 -> tr("$b Б", "$b B"); b < 1 shl 20 -> u(b / 1024.0, tr("КБ", "KB")); b < 1 shl 30 -> u(b / 1048576.0, tr("МБ", "MB"), 1); else -> u(b / 1073741824.0, tr("ГБ", "GB"), 1) }
    fun rate(bps: Double): String = when { bps < 1000 -> u(bps, tr("бит/с", "bit/s")); bps < 1e6 -> u(bps / 1000, tr("кбит/с", "kbit/s")); else -> u(bps / 1e6, tr("Мбит/с", "Mbit/s"), 1) }
}

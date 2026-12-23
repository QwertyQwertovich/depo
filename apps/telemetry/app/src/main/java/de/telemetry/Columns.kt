package de.telemetry

import android.hardware.Sensor
import android.location.Location
import java.util.Locale

/** Столбцы samples.csv — они же каналы графиков в просмотре записи. */
class Col(val id: String, val label: String, val unit: String, val digits: Int, val get: (Snap) -> Any?)

class Snap(val g: GnssState, val loc: Location?, val c: CellState, val d: DeviceState, val s: Sensors) {
    val sim = c.mainSim
    val cell = sim?.main
    val b = d.battery
}

val COLUMNS: List<Col> = listOf(
    Col("lat", tr("Широта", "Latitude"), "°", 7) { it.loc?.latitude },
    Col("lon", tr("Долгота", "Longitude"), "°", 7) { it.loc?.longitude },
    Col("speed_kmh", tr("Скорость", "Speed"), tr("км/ч", "km/h"), 2) { it.loc?.takeIf { l -> l.hasSpeed() }?.speed?.times(3.6) },
    Col("alt_wgs_m", tr("Высота (эллипсоид)", "Altitude (ellipsoid)"), tr("м", "m"), 1) { it.loc?.takeIf { l -> l.hasAltitude() }?.altitude },
    Col("alt_msl_m", tr("Высота над морем", "Altitude above sea level"), tr("м", "m"), 1) { if (it.loc != null) it.g.msl else null },
    Col("vspeed_ms", tr("Вертикальная скорость", "Vertical speed"), tr("м/с", "m/s"), 2) { if (it.loc != null) it.g.verticalSpeed else null },
    Col("bearing_deg", tr("Курс", "Course"), "°", 1) { it.loc?.takeIf { l -> l.hasBearing() }?.bearing },
    Col("hacc_m", tr("Точность места", "Position accuracy"), tr("м", "m"), 1) { it.loc?.takeIf { l -> l.hasAccuracy() }?.accuracy },
    Col("vacc_m", tr("Точность высоты", "Altitude accuracy"), tr("м", "m"), 1) { it.loc?.takeIf { l -> l.hasVerticalAccuracy() }?.verticalAccuracyMeters },
    Col("sacc_ms", tr("Точность скорости", "Speed accuracy"), tr("м/с", "m/s"), 2) { it.loc?.takeIf { l -> l.hasSpeedAccuracy() }?.speedAccuracyMetersPerSecond },
    Col("sats_used", tr("Спутников в решении", "Satellites used"), "", 0) { it.g.usedCount },
    Col("sats_view", tr("Спутников видно", "Satellites visible"), "", 0) { it.g.visibleCount },
    Col("cn0_avg", tr("Средний C/N₀", "Average C/N₀"), tr("дБ·Гц", "dB·Hz"), 1) { it.g.avgCn0 },
    Col("hdop", "HDOP", "", 1) { it.g.hdop },
    Col("pdop", "PDOP", "", 1) { it.g.pdop },
    Col("vdop", "VDOP", "", 1) { it.g.vdop },
    Col("net", tr("Сеть", "Network"), "", 0) { s -> s.sim?.let { it.override ?: it.netType } },
    Col("operator", tr("Оператор", "Operator"), "", 0) { it.sim?.carrier },
    Col("band", tr("Диапазон", "Band"), "", 0) { it.cell?.band },
    Col("channel", tr("Канал", "Channel"), "", 0) { it.cell?.channel },
    Col("pci", "PCI", "", 0) { it.cell?.pci },
    Col("area", "TAC/LAC", "", 0) { it.cell?.area },
    Col("cell_id", tr("Сота", "Cell"), "", 0) { it.cell?.id },
    Col("rsrp_dbm", tr("Уровень сигнала", "Signal level"), tr("дБм", "dBm"), 0) { it.cell?.dbm },
    Col("rsrq_db", "RSRQ", tr("дБ", "dB"), 0) { it.cell?.rsrq },
    Col("rssi_dbm", "RSSI", tr("дБм", "dBm"), 0) { it.cell?.rssi },
    Col("sinr_db", "SINR", tr("дБ", "dB"), 0) { it.cell?.sinr },
    Col("nr_rsrp_dbm", tr("Сигнал 5G NSA", "5G NSA signal"), tr("дБм", "dBm"), 0) { it.sim?.nrSignal?.dbm },
    Col("wifi_rssi_dbm", tr("Сигнал Wi-Fi", "Wi-Fi signal"), tr("дБм", "dBm"), 0) { it.c.wifi?.rssi },
    Col("rx_kbps", tr("Приём", "Download"), tr("кбит/с", "kbit/s"), 1) { it.c.rxBps / 1000 },
    Col("tx_kbps", tr("Передача", "Upload"), tr("кбит/с", "kbit/s"), 1) { it.c.txBps / 1000 },
    Col("cpu_load", tr("Загрузка CPU", "CPU load"), "%", 1) { it.d.cpuLoad },
    Col("cpu_max_mhz", tr("Частота CPU (макс.)", "CPU frequency (max)"), tr("МГц", "MHz"), 0) { it.d.maxMhz },
    Col("cpu_temp", tr("Температура CPU", "CPU temperature"), "°C", 1) { it.d.cpuTemp },
    Col("gpu_load", tr("Загрузка GPU", "GPU load"), "%", 1) { it.d.gpuLoad },
    Col("gpu_temp", tr("Температура GPU", "GPU temperature"), "°C", 1) { it.d.gpuTemp },
    Col("skin_temp", tr("Температура корпуса", "Body temperature"), "°C", 1) { it.d.skinTemp },
    Col("modem_temp", tr("Температура модема", "Modem temperature"), "°C", 1) { it.d.modemTemp },
    Col("ram_used", tr("Занято ОЗУ", "RAM used"), "%", 1) { it.d.ramUsedPct },
    Col("thermal_headroom", tr("Тепловой запас (1 = троттлинг)", "Thermal headroom (1 = throttling)"), "", 2) { it.d.headroom },
    Col("batt_pct", tr("Заряд батареи", "Battery level"), "%", 0) { it.b?.pct },
    Col("batt_temp", tr("Температура батареи", "Battery temperature"), "°C", 1) { it.b?.tempC },
    Col("batt_ma", tr("Ток батареи", "Battery current"), tr("мА", "mA"), 0) { it.b?.ma },
    Col("batt_v", tr("Напряжение батареи", "Battery voltage"), tr("В", "V"), 3) { it.b?.volts },
    Col("batt_w", tr("Мощность батареи", "Battery power"), tr("Вт", "W"), 2) { it.b?.watts },
    Col("pressure_hpa", tr("Давление", "Pressure"), tr("гПа", "hPa"), 2) { it.s.pressure },
    Col("light_lx", tr("Освещённость", "Illuminance"), tr("лк", "lx"), 1) { it.s.value(Sensor.TYPE_LIGHT)?.get(0) },
    Col("accel_ms2", tr("Ускорение без тяжести", "Acceleration without gravity"), tr("м/с²", "m/s²"), 3) { it.s.magnitude(Sensor.TYPE_LINEAR_ACCELERATION) },
    Col("accel_peak_ms2", tr("Пик ускорения за интервал", "Peak acceleration per interval"), tr("м/с²", "m/s²"), 3) { it.s.takePeak() },
    Col("pitch_deg", tr("Наклон вперёд-назад", "Pitch"), "°", 1) { it.s.gravity()?.let { (x, y, z) -> Tilt.pitch(x, y, z) } },
    Col("roll_deg", tr("Крен", "Roll"), "°", 1) { it.s.gravity()?.let { (x, y, z) -> Tilt.roll(x, y, z) } },
    Col("tilt_deg", tr("Экран к горизонтали", "Screen to horizontal"), "°", 1) { it.s.gravity()?.let { (x, y, z) -> Tilt.total(x, y, z) } },
    Col("mag_ut", tr("Магнитное поле", "Magnetic field"), tr("мкТл", "µT"), 1) { it.s.magnitude(Sensor.TYPE_MAGNETIC_FIELD) },
    Col("heading_deg", tr("Компас", "Compass"), "°", 1) { it.s.attitude()?.azimuth },
    Col("steps", tr("Шаги с включения", "Steps since boot"), "", 0) { it.s.value(Sensor.TYPE_STEP_COUNTER)?.get(0) },
)

/** Текстовые столбцы и координаты графиком не строятся. */
val NOT_CHARTED = setOf("lat", "lon", "net", "operator", "band", "channel", "pci", "area", "cell_id")

object Csv {
    fun cell(v: Any?, digits: Int = 6): String = when (v) {
        null -> ""
        is Float -> num(v.toDouble(), digits)
        is Double -> num(v, digits)
        is String -> if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
        else -> v.toString()
    }

    private fun num(v: Double, digits: Int) = if (v.isNaN() || v.isInfinite()) "" else String.format(Locale.US, "%.${digits}f", v)

    fun split(line: String): List<String> {
        if ('"' !in line) return line.split(',')
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        return out + sb.toString()
    }
}

package de.telemetry

import android.app.ActivityManager
import android.content.*
import android.hardware.*
import android.os.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.*

data class Core(val load: Double?, val mhz: Int?, val maxMhz: Int?)
data class Temp(val name: String, val group: String, val c: Double)
data class Battery(
    val pct: Double?, val tempC: Double?, val volts: Double?, val ma: Double?, val status: String, val plug: String, val health: String,
    val tech: String, val chargeMah: Double?, val fullMah: Double?, val designMah: Double?, val cycles: Int?,
) { val watts get() = if (volts != null && ma != null) volts * ma / 1000 else null }

data class DeviceState(
    val cores: List<Core> = emptyList(), val temps: List<Temp> = emptyList(), val tempSource: String = "", val battery: Battery? = null,
    val gpuLoad: Double? = null, val gpuMhz: Int? = null, val gpuMaxMhz: Int? = null, val gpuModel: String? = null, val gpuTemp: Double? = null,
    val ramTotal: Long = 0, val ramAvail: Long = 0, val swapTotal: Long = 0, val swapFree: Long = 0, val diskTotal: Long = 0, val diskFree: Long = 0,
    val thermalStatus: Int = 0, val headroom: Double? = null, val uptimeMs: Long = 0, val awakeMs: Long = 0,
) {
    val cpuLoad get() = cores.mapNotNull { it.load }.takeIf { it.isNotEmpty() }?.average()
    val cpuTemp get() = temps.filter { it.group == "CPU" }.maxOfOrNull { it.c }
    val skinTemp get() = temps.filter { it.group == tr("Корпус", "Body") }.maxOfOrNull { it.c }
    val modemTemp get() = temps.filter { it.group == tr("Модем и радио", "Modem and radio") }.maxOfOrNull { it.c }
    val maxMhz get() = cores.mapNotNull { it.mhz }.maxOrNull()
    val ramUsedPct get() = if (ramTotal > 0) 100.0 * (ramTotal - ramAvail) / ramTotal else null
}

class Device(private val ctx: Context) {
    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val am = ctx.getSystemService(ActivityManager::class.java)
    private val bm = ctx.getSystemService(BatteryManager::class.java)
    private val _state = MutableStateFlow(DeviceState())
    val state: StateFlow<DeviceState> = _state

    private val cores = File("/sys/devices/system/cpu").listFiles { f -> f.name.matches(Regex("cpu\\d+")) }?.size?.takeIf { it > 0 }
        ?: Runtime.getRuntime().availableProcessors()
    private val idle = List(cores) { c -> (0..9).map { File("/sys/devices/system/cpu/cpu$c/cpuidle/state$it") }.takeWhile { read("$it/time") != null } }
    private val maxMhz = List(cores) { num("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq")?.let { k -> (k / 1000).toInt() } }
    private val zones: List<Pair<String, String>> = (0..199).mapNotNull { i ->
        val d = "/sys/class/thermal/thermal_zone$i"
        val n = read("$d/type") ?: return@mapNotNull null
        if (isTemperature(n)) n to "$d/temp" else null
    }
    private var prevIdle: List<Pair<Long, Long>>? = null
    private var prevAt = 0L
    private var headroom: Double? = null
    private var headroomAt = 0L
    private var dumpTemps: List<Temp> = emptyList()
    private var dumpAt = 0L

    private fun read(p: String): String? = try { File(p).readText().trim() } catch (e: Exception) { null }
    private fun num(p: String): Long? = read(p)?.toLongOrNull()

    fun poll() {
        val now = SystemClock.uptimeMillis() * 1000 // мкс без времени сна
        val cur = idle.map { s -> s.sumOf { num("$it/time") ?: 0 } to s.sumOf { num("$it/usage") ?: 0 } }
        val prev = prevIdle; val wall = now - prevAt
        prevIdle = cur; prevAt = now
        val list = List(cores) { c ->
            val f = num("/sys/devices/system/cpu/cpu$c/cpufreq/scaling_cur_freq")?.let { (it / 1000).toInt() }
            val load = if (prev == null || wall < 100_000 || idle[c].isEmpty()) null else {
                val dt = cur[c].first - prev[c].first
                // простой учитывается ядром только при выходе из него: ни одного выхода — ядро спало всё время
                if (dt == 0L && cur[c].second == prev[c].second) (if (f != null && f == maxMhz[c]) 100.0 else 0.0)
                else (100.0 * (1 - dt.toDouble() / wall)).coerceIn(0.0, 100.0)
            }
            Core(load, f, maxMhz[c])
        }
        val el = SystemClock.elapsedRealtime()
        if (el - headroomAt > 10_500) { headroomAt = el; headroom = pm.getThermalHeadroom(0).toDouble().takeIf { !it.isNaN() } }
        val gb = read("/sys/class/kgsl/kgsl-3d0/gpubusy")?.split(Regex("\\s+"))?.mapNotNull { it.toDoubleOrNull() }
        val mi = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val mem = read("/proc/meminfo").orEmpty()
        fun kb(k: String) = Regex("$k:\\s+(\\d+)").find(mem)?.groupValues?.get(1)?.toLong()?.times(1024) ?: 0L
        val st = StatFs(Environment.getDataDirectory().path)
        val sys = zones.mapNotNull { (n, p) -> num(p)?.takeIf { !isPlaceholder(n, it) }?.let(::celsius)?.let { Temp(n, group(n), it) } }
        if (sys.isEmpty() && Hub.has(android.Manifest.permission.DUMP) && el - dumpAt > 5000) { dumpAt = el; dumpTemps = dumpThermal() }
        _state.value = DeviceState(list, sys.ifEmpty { dumpTemps }, if (sys.isNotEmpty()) "sysfs" else if (dumpTemps.isNotEmpty()) "thermalservice" else "",
            battery(), gb?.takeIf { it.size == 2 }?.let { if (it[1] > 0) 100 * it[0] / it[1] else 0.0 },
            num("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq")?.let { (it / 1_000_000).toInt() },
            num("/sys/class/kgsl/kgsl-3d0/devfreq/max_freq")?.let { (it / 1_000_000).toInt() },
            read("/sys/class/kgsl/kgsl-3d0/gpu_model"), num("/sys/class/kgsl/kgsl-3d0/temp")?.let(::celsius),
            mi.totalMem, mi.availMem, kb("SwapTotal"), kb("SwapFree"), st.totalBytes, st.availableBytes,
            pm.currentThermalStatus, headroom, el, SystemClock.uptimeMillis())
    }

    private fun battery(): Battery? {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val b = "/sys/class/power_supply/battery"
        val status = i.getIntExtra("status", 0)
        // знак тока у производителей разный: приводим к «+ заряжается, − разряжается»
        val raw = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).takeIf { it != Long.MIN_VALUE && it != 0L }
        val ma = raw?.let { val m = abs(it).toDouble() / if (abs(it) > 20_000) 1000 else 1; if (status == 2 || (status == 5 && i.getIntExtra("plugged", 0) != 0)) m else -m }
        return Battery(100.0 * i.getIntExtra("level", 0) / max(1, i.getIntExtra("scale", 100)), i.getIntExtra("temperature", 0) / 10.0,
            i.getIntExtra("voltage", 0).let { if (it > 100) it / 1000.0 else it.toDouble() }, ma,
            when (status) { 2 -> tr("Заряжается", "Charging"); 3 -> tr("Разряжается", "Discharging"); 4 -> tr("Не заряжается", "Not charging"); 5 -> tr("Заряжен", "Charged"); else -> "—" },
            when (i.getIntExtra("plugged", 0)) { 1 -> tr("Сеть", "AC"); 2 -> "USB"; 4 -> tr("Беспроводная", "Wireless"); 8 -> tr("Док", "Dock"); else -> tr("Нет", "No") },
            when (i.getIntExtra("health", 0)) { 2 -> tr("Хорошее", "Good"); 3 -> tr("Перегрев", "Overheating"); 4 -> tr("Изношен", "Worn out"); 5 -> tr("Перенапряжение", "Overvoltage"); 6 -> tr("Сбой", "Failure"); 7 -> tr("Холод", "Cold"); else -> "—" },
            i.getStringExtra("technology").orEmpty(),
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 }?.let { it / 1000.0 },
            num("$b/charge_full")?.let { it / 1000.0 }, num("$b/charge_full_design")?.let { it / 1000.0 },
            (if (Build.VERSION.SDK_INT >= 34) i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1).takeIf { it > 0 } else null) ?: num("$b/cycle_count")?.toInt())
    }

    private fun dumpThermal(): List<Temp> = runCatching {
        val p = ProcessBuilder("dumpsys", "thermalservice").redirectErrorStream(true).start()
        val txt = p.inputStream.bufferedReader().readText()
        Regex("""mValue=([-\d.]+), mType=(\d+), mName=([^,]+)""").findAll(txt.substringAfter("Current temperatures", "")).mapNotNull {
            val (v, t, n) = it.destructured
            val g = when (t.toInt()) { 0 -> "CPU"; 1 -> "GPU"; 2 -> tr("Батарея", "Battery"); 3 -> tr("Корпус", "Body"); 5 -> tr("Модем и радио", "Modem and radio"); 9 -> tr("Нейропроцессор", "Neural processor"); else -> return@mapNotNull null }
            Temp(n, g, v.toDouble())
        }.toList()
    }.getOrDefault(emptyList())

    companion object {
        /** Часть «термозон» на деле хранит ток, напряжение или настройки модема. */
        fun isTemperature(n: String) = listOf("bcl", "ibat", "vbat", "socd", "_cfg", "_cc", "soc-lvl").none { it in n.lowercase() }

        /** Qualcomm отдаёт ровно 27 или 37 °C за датчик, который не установлен. */
        fun isPlaceholder(n: String, raw: Long) = (raw == 27000L && "mmw" in n) || (raw == 37000L && n.startsWith("pm"))

        /** −273 °C ядро отдаёт за выключенный датчик; единицы — милли- или целые градусы. */
        fun celsius(raw: Long): Double? {
            val c = if (abs(raw) >= 1000) raw / 1000.0 else raw.toDouble()
            return c.takeIf { it > -50 && it < 150 && raw != 0L }
        }

        fun group(n0: String): String { val n = n0.lowercase(); return when {
            "skin" in n || "case" in n || "shell" in n || "quiet" in n -> tr("Корпус", "Body")
            n.startsWith("gpu") || "g3d" in n -> "GPU"
            n.startsWith("cpu") || "big" == n || "little" == n || "mid" == n -> "CPU"
            "batt" in n -> tr("Батарея", "Battery")
            "nsp" in n || "npu" in n || "tpu" in n -> tr("Нейропроцессор", "Neural processor")
            n.startsWith("pa") || "mdm" in n || "modem" in n || "mmw" in n || "sdr" in n || "wlan" in n || "epm" in n -> tr("Модем и радио", "Modem and radio")
            n.startsWith("pm") -> tr("Питание", "Power supply")
            else -> tr("Прочее", "Other")
        } }
        val GROUPS = listOf("CPU", "GPU", tr("Корпус", "Body"), tr("Батарея", "Battery"), tr("Модем и радио", "Modem and radio"), tr("Нейропроцессор", "Neural processor"), tr("Питание", "Power supply"), tr("Прочее", "Other"))
        val THERMAL = listOf(tr("Норма", "Normal"), tr("Лёгкий нагрев", "Slightly warm"), tr("Умеренный", "Moderate"), tr("Сильный", "Severe"), tr("Критический", "Critical"), tr("Аварийный", "Emergency"), tr("Отключение", "Shutdown"))
    }
}

/** Последние значения всех датчиков. Регистрируются только нужные. */
class Sensors(ctx: Context, private val handler: Handler) : SensorEventListener {
    class Reading(val sensor: Sensor) {
        @Volatile var values = FloatArray(0)
        @Volatile var accuracy = -1
        @Volatile var at = 0L
        @Volatile var hz = 0.0
        /** Кольцо последних отсчётов для графика: до трёх осей. */
        val ring = ArrayDeque<FloatArray>()
        internal var count = 0; internal var from = 0L
        fun history(): List<FloatArray> = synchronized(ring) { ring.toList() }
    }

    val sm: SensorManager = ctx.getSystemService(SensorManager::class.java)
    val all: List<Sensor> = sm.getSensorList(Sensor.TYPE_ALL)
        .distinctBy { it.type to it.name.replace("Non-wakeup", "").replace("Wakeup", "").trim() }
    val readings = ConcurrentHashMap<Sensor, Reading>()
    private val basic = listOf(Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_PRESSURE, Sensor.TYPE_LIGHT, Sensor.TYPE_LINEAR_ACCELERATION,
        Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_GRAVITY, Sensor.TYPE_AMBIENT_TEMPERATURE, Sensor.TYPE_RELATIVE_HUMIDITY, Sensor.TYPE_STEP_COUNTER)
        .mapNotNull { sm.getDefaultSensor(it) }
    private var active: Set<Sensor> = emptySet()
    val hasBarometer get() = sm.getDefaultSensor(Sensor.TYPE_PRESSURE) != null

    @Synchronized fun update(on: Boolean, everything: Boolean) {
        val want = if (!on) emptySet() else basic.toSet() + if (everything) streaming() else emptyList()
        (active - want).forEach { sm.unregisterListener(this, it) }
        (want - active).forEach { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI, handler) }
        active = want
    }

    fun streaming() = all.filter { it.reportingMode != Sensor.REPORTING_MODE_ONE_SHOT }

    override fun onAccuracyChanged(s: Sensor, a: Int) { readings[s]?.accuracy = a }
    override fun onSensorChanged(e: SensorEvent) {
        val r = readings.getOrPut(e.sensor) { Reading(e.sensor) }
        r.values = e.values.clone(); r.accuracy = e.accuracy; r.at = e.timestamp
        if (e.sensor.type == Sensor.TYPE_LINEAR_ACCELERATION && e.values.size >= 3) {
            val m = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]).toDouble(); if (m > peak) peak = m
        }
        val now = SystemClock.elapsedRealtime()
        r.count++
        if (now - r.from >= 1000) { r.hz = if (r.from == 0L) 0.0 else r.count * 1000.0 / (now - r.from); r.count = 0; r.from = now }
        synchronized(r.ring) { r.ring.addLast(e.values.copyOf(min(3, e.values.size))); while (r.ring.size > 200) r.ring.removeFirst() }
    }

    fun value(type: Int): FloatArray? = sm.getDefaultSensor(type)?.let { readings[it] }?.values?.takeIf { it.isNotEmpty() }
    fun magnitude(type: Int): Double? = value(type)?.let { v -> sqrt(v.take(3).sumOf { it.toDouble() * it }) }

    @Volatile private var peak = 0.0
    /** Наибольшее ускорение с прошлого вызова (для строки записи). */
    fun takePeak(): Double? { val p = peak; peak = 0.0; return p.takeIf { sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null } }
    fun gravity(): Triple<Double, Double, Double>? = (value(Sensor.TYPE_GRAVITY) ?: value(Sensor.TYPE_ACCELEROMETER))?.takeIf { it.size >= 3 }
        ?.let { Triple(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) }

    data class Attitude(val azimuth: Double, val pitch: Double, val roll: Double)
    fun attitude(): Attitude? {
        val v = value(Sensor.TYPE_ROTATION_VECTOR) ?: return null
        val m = FloatArray(9); val o = FloatArray(3)
        SensorManager.getRotationMatrixFromVector(m, v.copyOf(min(4, v.size)))
        SensorManager.getOrientation(m, o)
        val d = 180 / PI
        return Attitude((o[0] * d + 360) % 360, -o[1] * d, o[2] * d)
    }

    val pressure get() = value(Sensor.TYPE_PRESSURE)?.get(0)?.toDouble()
}

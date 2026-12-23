package de.telemetry

import android.hardware.Sensor
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sqrt

@Composable fun DeviceScreen() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val d by Hub.device.state.collectAsState()
    Column {
        Tabs(listOf(tr("Нагрузка", "Load"), tr("Температуры", "Temperatures"), tr("Батарея", "Battery")), tab) { tab = it }
        when (tab) { 0 -> LoadPage(d); 1 -> TempPage(d); else -> BatteryPage(d) }
    }
}

@Composable private fun LoadPage(d: DeviceState) = Page {
    val accent = MaterialTheme.colorScheme.primary
    Block(tr("Процессор", "Processor"), Fmt.u(d.cpuLoad, "%")) {
        Live(listOf(Triple("cpu", "CPU", accent), Triple("gpu", "GPU", pal.info)), "%", 0, 0.0..100.0)
        d.cores.forEachIndexed { i, c -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Ядро $i", "Core $i"), Modifier.width(58.dp), fontSize = 13.sp, color = pal.sub)
            Bar(c.load?.div(100), accent, Modifier.weight(1f))
            Text(Fmt.u(c.load, "%"), Modifier.width(56.dp).padding(start = 10.dp), fontSize = 13.sp, style = NUM)
            Text("${c.mhz ?: "—"} / ${c.maxMhz ?: "—"}", Modifier.width(92.dp), fontSize = 13.sp, style = NUM, color = pal.sub)
        } }
        Note(if (d.cpuLoad != null) tr("Справа частота ядра сейчас и предельная, МГц. Загрузка рассчитана по времени простоя ядер.", "On the right: current and maximum core frequency, MHz. Load is derived from core idle time.") else tr("Этот телефон не отдаёт приложениям время простоя ядер, поэтому видна только частота (МГц).", "This phone does not share core idle time with apps, so only the frequency (MHz) is shown."))
    }
    if (d.gpuLoad != null || d.gpuMhz != null) Block(tr("Графика", "Graphics"), d.gpuModel) { Params(listOf(tr("Загрузка", "Load") to Fmt.u(d.gpuLoad, "%"), tr("Частота", "Frequency") to d.gpuMhz?.let { tr("$it из ${d.gpuMaxMhz ?: "—"} МГц", "$it of ${d.gpuMaxMhz ?: "—"} MHz") }, tr("Температура", "Temperature") to Fmt.u(d.gpuTemp, "°C", 1))) }
    Block(tr("Память", "Memory")) {
        Meter(tr("Оперативная", "RAM"), d.ramTotal - d.ramAvail, d.ramTotal); if (d.swapTotal > 0) Meter(tr("Подкачка", "Swap"), d.swapTotal - d.swapFree, d.swapTotal); Meter(tr("Хранилище", "Storage"), d.diskTotal - d.diskFree, d.diskTotal)
    }
    Block(tr("Время работы", "Uptime")) { Params(listOf(tr("С включения", "Since boot") to Fmt.days(d.uptimeMs), tr("Без сна", "Awake") to Fmt.days(d.awakeMs))) }
}

@Composable private fun Meter(n: String, used: Long, total: Long) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row { Text(n, Modifier.weight(1f), fontSize = 14.sp); Text(tr("${Fmt.bytes(used)} из ${Fmt.bytes(total)}", "${Fmt.bytes(used)} of ${Fmt.bytes(total)}"), fontSize = 14.sp, style = NUM) }
    Bar(if (total > 0) used.toDouble() / total else null, pal.info, Modifier.fillMaxWidth())
}

@Composable private fun TempPage(d: DeviceState) = Page {
    Block(tr("Сейчас", "Now"), Device.THERMAL.getOrNull(d.thermalStatus)) {
        Row { Value(tr("CPU, горячее ядро", "CPU, hottest core"), Fmt.u(d.cpuTemp, "°C", 1), Modifier.weight(1f), d.cpuTemp?.let { tempColor(it) } ?: pal.sub, 26.sp)
            Value(tr("Корпус", "Body"), Fmt.u(d.skinTemp, "°C", 1), Modifier.weight(1f), d.skinTemp?.let { skinColor(it) } ?: pal.sub, 26.sp)
            Value(tr("Батарея", "Battery"), Fmt.u(d.battery?.tempC, "°C", 1), Modifier.weight(1f), d.battery?.tempC?.let { skinColor(it) } ?: pal.sub, 26.sp) }
        Live(listOf(Triple("cput", "CPU", pal.bad), Triple("gput", "GPU", pal.info), Triple("skin", tr("Корпус", "Body"), pal.warn), Triple("batt", tr("Батарея", "Battery"), pal.good)), "°C", 0, height = 120)
        d.headroom?.let { Value(tr("Тепловой запас", "Thermal headroom"), Fmt.n(it, 2), color = if (it >= 1) pal.bad else if (it >= 0.85) pal.warn else pal.good); Note(tr("При 1,00 система начинает сильно сбрасывать частоты.", "At 1.00 the system starts cutting frequencies heavily.")) }
    }
    if (d.temps.isEmpty()) Block(tr("Внутренние датчики закрыты", "Internal sensors are locked")) {
        Note(tr("Производитель запретил приложениям читать температуры чипа. Их можно открыть один раз с компьютера, включив отладку по USB:", "The manufacturer does not let apps read chip temperatures. You can unlock them once from a computer with USB debugging on:"))
        androidx.compose.foundation.text.selection.SelectionContainer { Text("adb shell pm grant de.telemetry android.permission.DUMP", fontSize = 14.sp, fontWeight = FontWeight.Medium) }
    }
    for (g in Device.GROUPS) { val t = d.temps.filter { it.group == g }; if (t.isEmpty()) continue
        Block(g, tr("макс. ", "max ") + Fmt.u(t.maxOf { it.c }, "°C", 1)) { Params(t.sortedBy { x -> x.name.replace(Regex("\\d+")) { it.value.padStart(4, '0') } }.map { it.name to Fmt.u(it.c, "°C", 1) }, 3) } }
}

@Composable private fun BatteryPage(d: DeviceState) = Page {
    val b = d.battery ?: return@Page
    Block(b.status, tr("питание: ${b.plug.lowercase()}", "power: ${b.plug.lowercase()}")) {
        Row { Value(tr("Заряд", "Charge"), Fmt.u(b.pct, "%"), Modifier.weight(1f), size = 32.sp); Value(tr("Мощность", "Power"), Fmt.u(b.watts, tr("Вт", "W"), 2), Modifier.weight(1f), if ((b.watts ?: 0.0) >= 0) pal.good else pal.warn, 32.sp) }
        Live(listOf(Triple("watt", tr("Мощность", "Power"), MaterialTheme.colorScheme.primary)), tr("Вт", "W"), 1)
        Note(tr("Плюс — заряжается, минус — расходует.", "Plus means charging, minus means draining."))
    }
    Block(tr("Параметры", "Parameters")) { Params(listOf(tr("Напряжение", "Voltage") to Fmt.u(b.volts, tr("В", "V"), 3), tr("Ток", "Current") to Fmt.u(b.ma, tr("мА", "mA")), tr("Температура", "Temperature") to Fmt.u(b.tempC, "°C", 1), tr("Состояние", "Status") to b.health, tr("Тип", "Type") to b.tech.ifEmpty { null },
        tr("Циклов заряда", "Charge cycles") to b.cycles?.toString(), tr("Заряд сейчас", "Charge now") to Fmt.u(b.chargeMah, tr("мА·ч", "mAh")), tr("Полная ёмкость", "Full capacity") to Fmt.u(b.fullMah, tr("мА·ч", "mAh")), tr("Ёмкость с завода", "Design capacity") to Fmt.u(b.designMah, tr("мА·ч", "mAh")),
        tr("Осталось от заводской", "Left of the design capacity") to if (b.fullMah != null && b.designMah != null && b.designMah > 0) Fmt.u(100 * b.fullMah / b.designMah, "%") else null)) }
}

private class Kind(val name: String, val unit: String, val axes: List<String>, val digits: Int = 2)
private val XYZ = listOf("X", "Y", "Z"); private val ONE = listOf("")
private val KINDS = mapOf(
    1 to Kind(tr("Акселерометр", "Accelerometer"), tr("м/с²", "m/s²"), XYZ), 2 to Kind(tr("Магнитометр", "Magnetometer"), tr("мкТл", "µT"), XYZ, 1), 3 to Kind(tr("Ориентация", "Orientation"), "°", listOf(tr("Азимут", "Azimuth"), tr("Наклон", "Tilt"), tr("Крен", "Roll")), 1), 4 to Kind(tr("Гироскоп", "Gyroscope"), tr("рад/с", "rad/s"), XYZ, 3),
    5 to Kind(tr("Освещённость", "Illuminance"), tr("лк", "lx"), ONE, 1), 6 to Kind(tr("Барометр", "Barometer"), tr("гПа", "hPa"), ONE), 8 to Kind(tr("Приближение", "Proximity"), tr("см", "cm"), ONE, 1), 9 to Kind(tr("Сила тяжести", "Gravity"), tr("м/с²", "m/s²"), XYZ), 10 to Kind(tr("Ускорение без тяжести", "Acceleration without gravity"), tr("м/с²", "m/s²"), XYZ),
    11 to Kind(tr("Вектор поворота", "Rotation vector"), "", listOf("X", "Y", "Z", "W", tr("Точность", "Accuracy")), 3), 12 to Kind(tr("Влажность воздуха", "Air humidity"), "%", ONE, 1), 13 to Kind(tr("Температура воздуха", "Air temperature"), "°C", ONE, 1),
    14 to Kind(tr("Магнитометр без калибровки", "Uncalibrated magnetometer"), tr("мкТл", "µT"), listOf("X", "Y", "Z", tr("сдвиг X", "bias X"), tr("сдвиг Y", "bias Y"), tr("сдвиг Z", "bias Z")), 1), 15 to Kind(tr("Поворот без компаса", "Rotation without compass"), "", listOf("X", "Y", "Z", "W"), 3),
    16 to Kind(tr("Гироскоп без калибровки", "Uncalibrated gyroscope"), tr("рад/с", "rad/s"), listOf("X", "Y", "Z", tr("дрейф X", "drift X"), tr("дрейф Y", "drift Y"), tr("дрейф Z", "drift Z")), 3), 17 to Kind(tr("Значительное движение", "Significant motion"), "", ONE), 18 to Kind(tr("Детектор шага", "Step detector"), "", ONE, 0),
    19 to Kind(tr("Счётчик шагов", "Step counter"), tr("шагов с включения", "steps since boot"), ONE, 0), 20 to Kind(tr("Поворот по магнитному полю", "Rotation by magnetic field"), "", listOf("X", "Y", "Z", "W", tr("Точность", "Accuracy")), 3), 21 to Kind(tr("Пульс", "Heart rate"), tr("уд/мин", "bpm"), ONE, 0), 22 to Kind(tr("Детектор наклона", "Tilt detector"), "", ONE, 0),
    29 to Kind(tr("Детектор неподвижности", "Stationary detector"), "", ONE, 0), 30 to Kind(tr("Детектор движения", "Motion detector"), "", ONE, 0),
    35 to Kind(tr("Акселерометр без калибровки", "Uncalibrated accelerometer"), tr("м/с²", "m/s²"), listOf("X", "Y", "Z", tr("сдвиг X", "bias X"), tr("сдвиг Y", "bias Y"), tr("сдвиг Z", "bias Z"))), 36 to Kind(tr("Угол складывания", "Hinge angle"), "°", ONE, 0))

@Composable fun SensorsPage() {
    DisposableEffect(Unit) { Hub.allSensors(true); onDispose { Hub.allSensors(false) } }
    rememberTick(250)
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val list = remember { Hub.sensors.all.sortedBy { if (it.type == 6) -1 else if (it.type > 1000) 1_000_000 else it.type } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!Hub.sensors.hasBarometer) item { Block(tr("Барометр", "Barometer")) { Note(tr("В этом телефоне нет датчика давления. На телефоне с барометром здесь появятся давление и высота.", "This phone has no pressure sensor. On a phone with a barometer, pressure and altitude appear here.")) } }
        items(list, key = { "${it.type}/${it.name}/${it.id}/${System.identityHashCode(it)}" }) { s -> SensorRow(s, open == key(s)) { open = if (open == key(s)) null else key(s) } }
    }
}

private fun key(s: Sensor) = "${s.type}/${s.name}"

@Composable private fun SensorRow(s: Sensor, open: Boolean, toggle: () -> Unit) {
    val k = KINDS[s.type]; val r = Hub.sensors.readings[s]; val v = r?.values
    val dg = k?.digits ?: 2
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = toggle).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(k?.name ?: s.name.trim(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        val oneShot = s.reportingMode == Sensor.REPORTING_MODE_ONE_SHOT
        if (v == null || v.isEmpty()) Note(if (oneShot) tr("Срабатывает один раз по событию, показаний не выдаёт", "Fires once per event and gives no readings") else if (s.reportingMode == Sensor.REPORTING_MODE_CONTINUOUS) tr("Включается…", "Starting…") else tr("Ждёт события", "Waiting for an event"))
        else {
            val ax = k?.axes ?: v.indices.map { "$it" }
            val shown = v.take(if (k == null) 6 else ax.size)
            if (shown.size == 1) Text(Fmt.u(shown[0], k?.unit ?: "", dg), fontSize = 22.sp, fontWeight = FontWeight.Medium, style = NUM)
            else Params(shown.mapIndexed { i, x -> ax[i] to Fmt.u(x, k?.unit ?: "", dg) }, 3)
        }
        if (open) {
            if (r != null) {
                val h = r.history(); val n = h.maxOfOrNull { it.size } ?: 0; val cols = listOf(pal.bad, pal.good, pal.info)
                if (h.size > 1 && n > 0) LineChart((0 until n).map { i -> Series(DoubleArray(h.size) { j -> h[j].getOrNull(i)?.toDouble() ?: Double.NaN }, cols[i], k?.axes?.getOrNull(i) ?: "$i") }, k?.unit ?: "", dg, height = 130)
                if (s.type in listOf(1, 2, 4, 9, 10) && v != null) Value(tr("Модуль", "Magnitude"), Fmt.u(sqrt(v.take(3).sumOf { it.toDouble() * it }), k!!.unit, dg))
            }
            Params(listOf(tr("Модель", "Model") to s.name.trim(), tr("Производитель", "Manufacturer") to s.vendor, tr("Предел", "Range") to Fmt.u(s.maximumRange, k?.unit ?: "", 1), tr("Шаг", "Resolution") to Fmt.n(s.resolution, 5), tr("Частота сейчас", "Current rate") to r?.takeIf { it.hz > 0 }?.let { Fmt.u(it.hz, tr("Гц", "Hz"), 1) },
                tr("Частота, максимум", "Maximum rate") to s.minDelay.takeIf { it > 0 }?.let { Fmt.u(1e6 / it, tr("Гц", "Hz")) }, tr("Потребление", "Consumption") to Fmt.u(s.power, tr("мА", "mA"), 3),
                tr("Точность", "Accuracy") to when (r?.accuracy) { 3 -> tr("Высокая", "High"); 2 -> tr("Средняя", "Medium"); 1 -> tr("Низкая, нужна калибровка", "Low, needs calibration"); 0 -> tr("Ненадёжно", "Unreliable"); else -> null }))
            if (s.type == 2) Note(tr("Для калибровки поводите телефоном «восьмёркой».", "To calibrate, move the phone in a figure eight."))
        }
    }
}

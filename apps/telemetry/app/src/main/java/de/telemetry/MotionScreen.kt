package de.telemetry

import android.Manifest
import android.annotation.SuppressLint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlin.math.*

private const val G = 9.80665

@Composable fun MotionScreen() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column {
        Tabs(listOf(tr("Углы", "Angles"), tr("Шумомер", "Sound meter"), tr("Ускорение", "Acceleration"), tr("Приборы", "Instruments"), tr("Все датчики", "All sensors")), tab) { tab = it }
        when (tab) { 0 -> AnglePage(); 1 -> Page { Noise() }; 2 -> AccelPage(); 3 -> ToolsPage(); else -> SensorsPage() }
    }
}

/** Кольцо отсчётов одного датчика, пока экран открыт. */
private class Feed(val size: Int) : SensorEventListener {
    private val v = Array(3) { DoubleArray(size) }; private val t = LongArray(size); private var n = 0L
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    @Synchronized override fun onSensorChanged(e: SensorEvent) {
        val i = (n++ % size).toInt(); t[i] = e.timestamp
        for (k in 0..2) v[k][i] = e.values.getOrElse(k) { 0f }.toDouble()
    }
    /** Оси по порядку времени и частота отсчётов. */
    @Synchronized fun snapshot(): Pair<List<DoubleArray>, Double> {
        val c = min(n, size.toLong()).toInt(); val s = if (n > size) (n % size).toInt() else 0
        val rate = if (c < 2) 0.0 else (c - 1) * 1e9 / (t[(s + c - 1) % size] - t[s])
        return v.map { a -> DoubleArray(c) { a[(s + it) % size] } } to rate
    }
}

@Composable private fun rememberFeed(type: Int, hz: Int, size: Int): Feed? {
    val s = remember { Hub.sensors.sm.getDefaultSensor(type) } ?: return null
    val f = remember { Feed(size) }
    DisposableEffect(Unit) { Hub.sensors.sm.registerListener(f, s, 1_000_000 / hz); onDispose { Hub.sensors.sm.unregisterListener(f) } }
    return f
}

private fun signed(v: Double) = (if (v > 0.05) "+" else "") + Fmt.n(v, 1) + "°"

@Composable private fun AnglePage() {
    val feed = rememberFeed(Sensor.TYPE_GRAVITY, 50, 12) ?: rememberFeed(Sensor.TYPE_ACCELEROMETER, 50, 25)
    rememberTick(40)
    var zp by rememberSaveable { mutableDoubleStateOf(0.0) }; var zr by rememberSaveable { mutableDoubleStateOf(0.0) }; var za by rememberSaveable { mutableDoubleStateOf(0.0) }
    val g by Hub.gnss.state.collectAsState()
    val v = feed?.snapshot()?.first?.map { if (it.isEmpty()) 0.0 else it.average() }
    if (v == null || v.all { it == 0.0 }) { Page { Block { Note(if (feed == null) tr("В телефоне нет акселерометра.", "This phone has no accelerometer.") else tr("Жду датчик…", "Waiting for the sensor…")) } }; return }
    val (x, y, z) = v
    val flat = abs(z) > hypot(x, y)
    val pitch = Tilt.pitch(x, y, z); val roll = Tilt.roll(x, y, z); val plane = Tilt.plane(x, y)
    val line = pal.line; val sub = pal.sub; val good = pal.good; val accent = MaterialTheme.colorScheme.primary; val text = MaterialTheme.colorScheme.onSurface
    val tm = rememberTextMeasurer()
    Page {
        Block(if (flat) tr("Уровень", "Level") else tr("Угломер", "Inclinometer"), if (flat) (if (z < 0) tr("лежит экраном вниз", "lying face down") else tr("телефон лежит", "phone lies flat")) else tr("телефон стоит", "phone is upright")) {
            val p = pitch - zp; val r = roll - zr; val a = ((plane - za + 540) % 360) - 180
            val level = if (flat) hypot(p, r) < 0.3 else abs(a) < 0.3
            Canvas(Modifier.fillMaxWidth().height(230.dp)) {
                val c = center; val rad = size.minDimension / 2 - 6.dp.toPx(); val col = if (level) good else accent
                drawCircle(line, rad, c, style = Stroke(2.dp.toPx()))
                if (flat) {
                    // полный радиус — 20°, пузырёк всплывает к поднятому краю
                    for (d in listOf(5, 10)) drawCircle(line, rad * d / 20, c, style = Stroke(1.dp.toPx()))
                    drawLine(line, c - Offset(rad, 0f), c + Offset(rad, 0f), 1f); drawLine(line, c - Offset(0f, rad), c + Offset(0f, rad), 1f)
                    val br = 16.dp.toPx(); val m = hypot(p, r); val k = if (m > 0) min(m / 20, 1.0) / m * (rad - br) else 0.0
                    drawCircle(col, br, c + Offset((r * k).toFloat(), (-p * k).toFloat())); drawCircle(text, br + 3.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
                } else {
                    for (d in 0 until 360 step 15) rotate(d.toFloat(), c) { drawLine(if (d % 90 == 0) sub else line, c - Offset(0f, rad), c - Offset(0f, rad - (if (d % 45 == 0) 14 else 8).dp.toPx()), 2.dp.toPx()) }
                    // линия остаётся горизонтальной, как бы ни повернули телефон
                    rotate(a.toFloat(), c) { drawLine(col, c - Offset(rad, 0f), c + Offset(rad, 0f), 4.dp.toPx()) }
                    drawCircle(text, 4.dp.toPx(), c)
                }
            }
            if (flat) Row(Modifier.fillMaxWidth()) { Value(tr("Верхний край", "Top edge"), signed(p), Modifier.weight(1f), size = 28.sp); Value(tr("Правый край", "Right edge"), signed(r), Modifier.weight(1f), size = 28.sp) }
            else Value(tr("Поворот в плоскости экрана", "Rotation in the screen plane"), signed(a), size = 34.sp)
            Params(listOf(tr("Экран к горизонтали", "Screen to horizontal") to "${Fmt.n(Tilt.total(x, y, abs(z)), 1)}°", tr("Уклон", "Slope") to if (flat) Fmt.u(tan(hypot(p, r).coerceAtMost(89.0) * PI / 180) * 100, "%", 1) else null))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ if (flat) { zp = pitch; zr = roll } else za = plane }) { Text(tr("Принять за ноль", "Set as zero")) }
                if (if (flat) zp != 0.0 || zr != 0.0 else za != 0.0) TextButton({ if (flat) { zp = 0.0; zr = 0.0 } else za = 0.0 }) { Text(tr("Сбросить", "Reset")) }
            }
        }
        val att = Hub.sensors.attitude()
        Block(tr("Компас", "Compass"), if (g.declination != null) tr("истинный север", "true north") else tr("магнитный север", "magnetic north")) {
            if (att == null) Note(tr("В телефоне нет компаса.", "This phone has no compass.")) else {
                val h = (att.azimuth + (g.declination ?: 0.0) + 360) % 360
                Text("${Fmt.n(h)}° ${Geo.rose(h)}", fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, style = NUM)
                Canvas(Modifier.fillMaxWidth().height(230.dp)) {
                    val c = center; val r = size.minDimension / 2 - 10.dp.toPx()
                    rotate(-h.toFloat(), c) {
                        for (d in 0 until 360 step 10) rotate(d.toFloat(), c) { drawLine(if (d % 30 == 0) sub else line, c - Offset(0f, r), c - Offset(0f, r - (if (d % 30 == 0) 12 else 7).dp.toPx()), 2.dp.toPx()) }
                        for ((i, n) in listOf(tr("С", "N"), tr("В", "V"), tr("Ю", "S"), tr("З", "W")).withIndex()) rotate(i * 90f, c) {
                            val m = tm.measure(n, TextStyle(color = if (i == 0) accent else text, fontSize = 20.sp, fontWeight = FontWeight.Bold)); drawText(m, topLeft = Offset(c.x - m.size.width / 2f, c.y - r + 16.dp.toPx())) }
                    }
                    drawPath(Path().apply { moveTo(c.x, c.y - r - 8.dp.toPx()); lineTo(c.x - 7.dp.toPx(), c.y - r + 6.dp.toPx()); lineTo(c.x + 7.dp.toPx(), c.y - r + 6.dp.toPx()); close() }, accent)
                }
                val s = Hub.sensors.sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let { Hub.sensors.readings[it] }
                Params(listOf(tr("Магнитный азимут", "Magnetic azimuth") to "${Fmt.n(att.azimuth)}°", tr("Склонение", "Declination") to g.declination?.let { "${Fmt.n(it, 1)}°" }, tr("Точность", "Accuracy") to when (s?.accuracy) { 3 -> tr("Высокая", "High"); 2 -> tr("Средняя", "Medium"); 1 -> tr("Низкая", "Low"); 0 -> tr("Ненадёжно", "Unreliable"); else -> null }))
                if ((s?.accuracy ?: 3) < 2) Note(tr("Поводите телефоном «восьмёркой», чтобы откалибровать компас.", "Move the phone in a figure eight to calibrate the compass."))
            }
        }
    }
}

@Composable private fun AccelPage() {
    val lin = rememberFeed(Sensor.TYPE_LINEAR_ACCELERATION, 50, 500); val raw = rememberFeed(Sensor.TYPE_ACCELEROMETER, 50, 3); val gyro = rememberFeed(Sensor.TYPE_GYROSCOPE, 50, 10)
    rememberTick(60)
    var peak by remember { mutableDoubleStateOf(0.0) }
    val l = lin?.snapshot(); val a = raw?.snapshot()?.first; val w = gyro?.snapshot()?.first
    val line = pal.line; val accent = MaterialTheme.colorScheme.primary; val sub = pal.sub
    Page {
        if (l == null || l.first[0].isEmpty()) { Block { Note(if (lin == null) tr("В телефоне нет акселерометра.", "This phone has no accelerometer.") else tr("Жду датчик…", "Waiting for the sensor…")) }; return@Page }
        val (xs, ys, zs) = l.first
        val mag = DoubleArray(xs.size) { sqrt(xs[it] * xs[it] + ys[it] * ys[it] + zs[it] * zs[it]) / G }
        val mx = mag.max(); SideEffect { if (mx > peak) peak = mx }
        Block(tr("Перегрузка без тяжести", "G-force without gravity")) {
            Row { Value(tr("Сейчас", "Now"), Fmt.u(mag.last(), "g", 2), Modifier.weight(1f), size = 32.sp); Value(tr("Максимум", "Maximum"), Fmt.u(max(peak, mx), "g", 2), Modifier.weight(1f), size = 32.sp) }
            Canvas(Modifier.fillMaxWidth().height(190.dp)) {
                val c = center; val r = size.minDimension / 2 - 8.dp.toPx(); val full = if (mx > 0.9) 3.0 else 1.0
                for (k in 1..2) drawCircle(line, r * k / 2, c, style = Stroke(1.5.dp.toPx()))
                drawLine(line, c - Offset(r, 0f), c + Offset(r, 0f), 1f); drawLine(line, c - Offset(0f, r), c + Offset(0f, r), 1f)
                fun at(i: Int): Offset { val px = xs[i] / G / full; val py = ys[i] / G / full; val m = max(1.0, hypot(px, py)); return c + Offset((px / m * r).toFloat(), (-py / m * r).toFloat()) }
                for (i in max(1, xs.size - 60) until xs.size) drawLine(sub.copy(alpha = 0.5f), at(i - 1), at(i), 2.dp.toPx())
                drawCircle(accent, 9.dp.toPx(), at(xs.size - 1))
            }
            Note(tr("Внешний круг — ${if (mx > 0.9) "3" else "1"} g. По горизонтали ось X, по вертикали ось Y телефона.", "The outer circle is ${if (mx > 0.9) "3" else "1"} g. Horizontal is the phone's X axis, vertical is its Y axis."))
            OutlinedButton({ peak = 0.0 }, Modifier.fillMaxWidth()) { Text(tr("Сбросить максимум", "Reset maximum")) }
        }
        Block(tr("Последние 10 секунд", "Last 10 seconds")) { LineChart(listOf(Series(xs, pal.bad, "X"), Series(ys, pal.good, "Y"), Series(zs, pal.info, "Z")), tr("м/с²", "m/s²"), 1, height = 140, fixed = -1.0..1.0) }
        fun axes(v: List<DoubleArray>?, u: String, k: Double, d: Int) = v?.takeIf { it[0].isNotEmpty() }?.let { listOf("X", "Y", "Z").mapIndexed { i, n -> n to Fmt.u(it[i].last() * k, u, d) } }.orEmpty()
        Block(tr("С учётом тяжести", "Including gravity")) { Params(axes(a, tr("м/с²", "m/s²"), 1.0, 2), 3); a?.takeIf { it[0].isNotEmpty() }?.let { Value(tr("Модуль", "Magnitude"), Fmt.u(sqrt(it.sumOf { v -> v.last() * v.last() }), tr("м/с²", "m/s²"), 2)) } }
        if (w != null) Block(tr("Скорость поворота (гироскоп)", "Rotation speed (gyroscope)")) { Params(axes(w, tr("°/с", "°/s"), 180 / PI, 1), 3) }
    }
}

@Composable private fun ToolsPage() = Page { Vibration(); Metal(); Light(); Steps() }

@Composable private fun Vibration() {
    val n = 512; val f = rememberFeed(Sensor.TYPE_ACCELEROMETER, 200, n) ?: return
    rememberTick(300)
    val (v, rate) = f.snapshot()
    Block(tr("Вибрация", "Vibration"), if (rate > 0) tr("${Fmt.u(rate, "Гц")} отсчётов", "${Fmt.u(rate, "Hz")} sample rate") else null) {
        if (v[0].size < n) { Note(tr("Положите телефон на поверхность. Накапливаю отсчёты…", "Put the phone on the surface. Collecting samples…")); return@Block }
        val s = v.map { Spectrum.amplitudes(it) }
        val amp = DoubleArray(n / 2) { i -> sqrt(s.sumOf { it[i] * it[i] }) }
        val peak = Spectrum.peak(amp, rate); val from = ceil(2 / (rate / n)).toInt()
        // RMS синусоиды — амплитуда/√2; 1,5 — эквивалентная ширина окна Ханна
        val rms = sqrt((from until amp.size).sumOf { amp[it] * amp[it] / 2 } / 1.5)
        Params(listOf(tr("Главная частота", "Main frequency") to if (peak != null && peak.second > 0.01) Fmt.u(peak.first, tr("Гц", "Hz"), 1) else tr("нет", "none"), tr("В оборотах", "In revolutions") to if (peak != null && peak.second > 0.01) Fmt.u(peak.first * 60, tr("об/мин", "rpm")) else null, tr("Сила (СКЗ)", "Strength (RMS)") to Fmt.u(rms, tr("м/с²", "m/s²"), 3)), 3)
        LineChart(listOf(Series(DoubleArray(amp.size) { if (it < from) Double.NaN else amp[it] }, MaterialTheme.colorScheme.primary)), tr("м/с²", "m/s²"), 2, startLabel = tr("0 Гц", "0 Hz"), endLabel = Fmt.u(rate / 2, tr("Гц", "Hz")), fixed = 0.0..0.1)
    }
}

@SuppressLint("MissingPermission")
@Composable private fun Noise() {
    var on by remember { mutableStateOf(false) }
    val levels = remember { mutableStateListOf<Pair<Double, Double>>() }
    var fail by remember { mutableStateOf<String?>(null) }
    val prefs = remember { RecOptions.prefs(Hub.ctx) }; var shift by remember { mutableFloatStateOf(prefs.getFloat("noise_shift_db", 90f)) }
    var weighted by remember { mutableStateOf(prefs.getBoolean("noise_a", true)) }; var calibrate by remember { mutableStateOf(false) }
    fun saveShift(v: Float) { shift = v; prefs.edit().putFloat("noise_shift_db", v).apply() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { on = it; if (!it) fail = tr("Без доступа к микрофону шум не измерить.", "Sound cannot be measured without microphone access.") }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val rate = 44100; val buf = ShortArray(4096)
            val r = runCatching { AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, rate * 2) }.getOrNull()
            if (r == null || r.state != AudioRecord.STATE_INITIALIZED) { r?.release(); withContext(Dispatchers.Main) { fail = tr("Микрофон занят или недоступен.", "The microphone is busy or unavailable."); on = false }; return@withContext }
            try {
                r.startRecording()
                while (isActive) { var k = 0; while (k < buf.size && isActive) { val c = r.read(buf, k, buf.size - k); if (c <= 0) break; k += c }
                    if (k < buf.size) { delay(50); continue }
                    val d = Spectrum.sound(buf, rate.toDouble()); withContext(Dispatchers.Main) { levels += d; if (levels.size > 646) levels.removeAt(0) } }
            } finally { runCatching { r.stop() }; r.release() }
        }
    }
    // уходя с экрана в фон, микрофон отпускаем
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) { onStopOrDispose { on = false } }
    Block(tr("Шумомер", "Sound meter"), if (on) tr("слушаю", "listening") else null) {
        val unit = if (weighted) tr("дБ(A)", "dB(A)") else tr("дБ", "dB")
        fun mean(l: List<Double>) = 10 * log10(l.sumOf { 10.0.pow(it / 10) } / l.size)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(true to tr("Как слышит ухо, A", "As the ear hears, A"), false to tr("Без коррекции, Z", "Unweighted, Z")).forEach { (w, n) ->
            FilterChip(weighted == w, { weighted = w; prefs.edit().putBoolean("noise_a", w).apply() }, { Text(n) }) } }
        if (levels.isNotEmpty()) {
            val v = DoubleArray(levels.size) { (if (weighted) levels[it].second else levels[it].first) + shift }
            Params(listOf(tr("Сейчас", "Now") to Fmt.u(v.last(), unit), tr("Средний за минуту", "Average over a minute") to Fmt.u(mean(v.toList()), unit), tr("Максимум", "Maximum") to Fmt.u(v.max(), unit)), 3)
            LineChart(listOf(Series(v, MaterialTheme.colorScheme.primary)), unit, 0, fixed = 30.0..80.0, startLabel = tr("${Fmt.dur(levels.size * 93L)} назад", "${Fmt.dur(levels.size * 93L)} ago"), endLabel = tr("сейчас", "now"))
            Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Поправка ${Fmt.n(shift, 1)} дБ", "Correction ${Fmt.n(shift, 1)} dB"), Modifier.weight(1f), fontSize = 14.sp)
                TextButton({ saveShift(shift - 1) }) { Text("−1") }; TextButton({ saveShift(shift + 1) }) { Text("+1") } }
            OutlinedButton({ calibrate = true }, Modifier.fillMaxWidth()) { Text(tr("Откалибровать по прибору", "Calibrate against a meter")) }
            if (calibrate) {
                var t by remember { mutableStateOf("") }; val want = t.replace(',', '.').toDoubleOrNull()?.takeIf { it in 20.0..140.0 }
                AlertDialog({ calibrate = false }, {
                    // среднее за последние 5 секунд, чтобы одиночный звук не сбил калибровку
                    TextButton({ val m = mean(levels.takeLast(54).map { if (weighted) it.second else it.first }); saveShift((want!! - m).toFloat()); calibrate = false }, enabled = want != null && on) { Text(tr("Сохранить", "Save")) }
                }, dismissButton = { TextButton({ calibrate = false }) { Text(tr("Отмена", "Cancel")) } }, title = { Text(tr("Калибровка", "Calibration")) }, text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Включите ровный шум, положите прибор рядом с телефоном в режиме ${if (weighted) "dB(A)" else "dB(Z) или dB(C)"} и введите его показание.", "Play a steady noise, put a meter next to the phone in ${if (weighted) "dB(A)" else "dB(Z) or dB(C)"} mode and enter its reading."))
                    OutlinedTextField(t, { t = it }, singleLine = true, suffix = { Text(unit) }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal)) } })
            }
        }
        fail?.let { Note(it) }
        Note(tr("До калибровки цифры примерные. Звук никуда не сохраняется.", "Until calibrated the numbers are approximate. Sound is never stored."))
        Button({ fail = null; if (on) on = false else if (Hub.has(Manifest.permission.RECORD_AUDIO)) on = true else ask.launch(Manifest.permission.RECORD_AUDIO) }, Modifier.fillMaxWidth()) { Text(if (on) tr("Остановить", "Stop") else tr("Измерить шум", "Measure sound")) }
    }
}

@Composable private fun Metal() {
    val f = rememberFeed(Sensor.TYPE_MAGNETIC_FIELD, 50, 500) ?: return
    rememberTick(100)
    var zero by remember { mutableStateOf<Double?>(null) }
    val v = f.snapshot().first; if (v[0].isEmpty()) return
    val m = DoubleArray(v[0].size) { sqrt(v[0][it] * v[0][it] + v[1][it] * v[1][it] + v[2][it] * v[2][it]) }
    val now = m.takeLast(10).average(); val earth = (Hub.gnss.state.value.location ?: Hub.gnss.approx)?.let { android.hardware.GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), it.altitude.toFloat(), it.time).fieldStrength / 1000.0 } ?: 50.0
    val z = zero ?: earth; val d = abs(now - z)
    val col = if (d > 60) pal.bad else if (d > 20) pal.warn else pal.good
    Block(tr("Магнитное поле и металлоискатель", "Magnetic field and metal detector"), if (d > 60) tr("рядом металл или магнит", "metal or a magnet nearby") else if (d > 20) tr("что-то есть", "something is there") else tr("чисто", "clear")) {
        Row { Value(tr("Поле", "Field"), Fmt.u(now, tr("мкТл", "µT"), 1), Modifier.weight(1f), size = 24.sp); Value(if (zero == null) tr("Отличие от поля Земли", "Difference from Earth's field") else tr("Отличие от нуля", "Difference from zero"), Fmt.u(d, tr("мкТл", "µT"), 1), Modifier.weight(1f), col, 24.sp) }
        Bar(d / 150, col, Modifier.fillMaxWidth())
        LineChart(listOf(Series(m, MaterialTheme.colorScheme.primary)), tr("мкТл", "µT"), 1)
        OutlinedButton({ zero = now }, Modifier.fillMaxWidth()) { Text(tr("Принять текущее поле за ноль", "Set current field as zero")) }
    }
}

@Composable private fun Light() {
    val s = remember { Hub.sensors.sm.getDefaultSensor(Sensor.TYPE_LIGHT) } ?: return
    rememberTick(200)
    var hi by remember { mutableDoubleStateOf(0.0) }
    val lx = Hub.sensors.readings[s]?.values?.getOrNull(0)?.toDouble()
    SideEffect { if (lx != null && lx > hi) hi = lx }
    Block(tr("Люксметр", "Light meter"), lx?.let { when { it < 1 -> tr("темнота", "darkness"); it < 50 -> tr("полумрак", "dim"); it < 200 -> tr("жилая комната", "living room"); it < 1000 -> tr("рабочее место", "workplace"); it < 10000 -> tr("пасмурный день", "overcast day"); it < 30000 -> tr("дневной свет", "daylight"); else -> tr("прямое солнце", "direct sun") } }) {
        Params(listOf(tr("Освещённость", "Illuminance") to Fmt.u(lx, tr("лк", "lx"), if ((lx ?: 0.0) < 100) 1 else 0), tr("Максимум", "Maximum") to Fmt.u(max(hi, lx ?: 0.0), tr("лк", "lx"))))
        Note(tr("Датчик стоит у верхнего края экрана, направьте его на свет.", "The sensor sits at the top edge of the screen; point it at the light."))
    }
}

@Composable private fun Steps() {
    val s = remember { Hub.sensors.sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) } ?: return
    rememberTick(500)
    val prefs = remember { RecOptions.prefs(Hub.ctx) }; var base by remember { mutableIntStateOf(prefs.getInt("steps", 0)) }
    val n = Hub.sensors.readings[s]?.values?.getOrNull(0)?.toInt()
    // после перезагрузки телефона счётчик начинается с нуля
    val from = if (n != null && base > n) 0 else base
    Block(tr("Шагомер", "Pedometer")) {
        if (!Hub.has(Manifest.permission.ACTIVITY_RECOGNITION)) Note(tr("Нужно разрешение «Физическая активность».", "The Physical activity permission is needed."))
        else if (n == null) Note(tr("Число появится после первых шагов.", "The number appears after the first steps."))
        else { Params(listOf(tr("С отметки", "Since the mark") to (n - from).toString(), tr("С включения телефона", "Since the phone was turned on") to n.toString()))
            OutlinedButton({ base = n; prefs.edit().putInt("steps", n).apply() }, Modifier.fillMaxWidth()) { Text(tr("Начать отсчёт заново", "Restart counting")) } }
    }
}

package de.telemetry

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
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

@Composable fun GpsScreen(needPermission: @Composable () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column {
        Tabs(listOf(tr("Скорость", "Speed"), tr("Спутники", "Satellites"), tr("Координаты", "Coordinates"), tr("Точка", "Point"), "INS", tr("Время и небо", "Time and sky")), tab) { tab = it }
        needPermission()
        when (tab) { 0 -> SpeedPage(); 1 -> SatPage(); 2 -> PlacePage(); 3 -> PointPage(); 4 -> InsPage(); else -> SkyPage() }
    }
}

private class SpeedUnit(val name: String, val k: Double)
private val UNITS = listOf(SpeedUnit(tr("км/ч", "km/h"), 3.6), SpeedUnit(tr("м/с", "m/s"), 1.0), SpeedUnit(tr("уз", "kn"), 1.943844), SpeedUnit(tr("миль/ч", "mph"), 2.236936))

@Composable fun fixText(g: GnssState): Pair<String, Color> {
    val age = g.ageMs()
    return when {
        !g.enabled -> tr("Геолокация выключена", "Location is turned off") to pal.bad
        age == null -> (if (g.sats.isEmpty()) tr("Включаю приёмник…", "Starting the receiver…") else tr("Ищу спутники: принимаю ${g.visibleCount}, над горизонтом ${g.skyCount}", "Searching: receiving ${g.visibleCount}, ${g.skyCount} above the horizon")) to pal.warn
        age > 5000 -> tr("Сигнал потерян ${Fmt.dur(age)} назад", "Signal lost ${Fmt.dur(age)} ago") to pal.bad
        else -> tr("Точность ${Fmt.u(g.location?.accuracy, "м", 1)} · спутников ${g.usedCount} из ${g.visibleCount}", "Accuracy ${Fmt.u(g.location?.accuracy, "m", 1)} · ${g.usedCount} of ${g.visibleCount} satellites") to pal.good
    }
}

@Composable private fun SpeedPage() {
    val g by Hub.gnss.state.collectAsState()
    rememberTick(500)
    var ui by rememberSaveable { mutableIntStateOf(0) }
    val u = UNITS[ui]
    val l = g.location?.takeIf { g.fresh }
    val v = l?.takeIf { it.hasSpeed() }?.speed?.toDouble()
    val trip = Hub.gnss.trip
    Page {
        val (t, c) = fixText(g)
        Text(t, color = c, fontSize = 14.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Box(Modifier.fillMaxWidth().clickable { ui = (ui + 1) % UNITS.size }, Alignment.Center) { Gauge(v, trip.maxSpeed, u) }
        Block {
            Params(listOf(tr("Путь", "Distance") to Fmt.dist(trip.distance), tr("Максимум", "Maximum") to Fmt.u(trip.maxSpeed * u.k, u.name, 1), tr("Средняя в движении", "Average in motion") to Fmt.u(trip.avgMoving * u.k, u.name, 1),
                tr("Средняя общая", "Overall average") to Fmt.u(trip.avgTotal * u.k, u.name, 1), tr("В движении", "In motion") to Fmt.dur(trip.movingMs), tr("Стоянка", "Standing") to Fmt.dur(max(0, trip.totalMs - trip.movingMs)),
                tr("Набор высоты", "Ascent") to Fmt.u(trip.climb, tr("м", "m")), tr("Спуск", "Descent") to Fmt.u(trip.descent, tr("м", "m")), tr("Ускорение", "Acceleration") to Fmt.u(trip.acceleration, tr("м/с²", "m/s²"), 2)), 3)
            OutlinedButton({ Hub.gnss.resetTrip() }, Modifier.fillMaxWidth()) { Text(tr("Обнулить поездку", "Reset trip")) }
        }
        Block(tr("Движение", "Motion")) {
            Params(listOf(tr("Курс", "Course") to l?.takeIf { it.hasBearing() }?.let { "${Fmt.n(it.bearing)}° ${Geo.rose(it.bearing.toDouble())}" },
                tr("Высота над морем", "Altitude above sea level") to Fmt.u(g.msl.takeIf { l != null }, tr("м", "m"), 1), tr("Вертикальная скорость", "Vertical speed") to Fmt.u(g.verticalSpeed.takeIf { l != null }, tr("м/с", "m/s"), 1),
                tr("Погрешность скорости", "Speed error") to l?.takeIf { it.hasSpeedAccuracy() }?.let { "±" + Fmt.u(it.speedAccuracyMetersPerSecond * u.k, u.name, 1) },
                tr("Компас", "Compass") to Hub.sensors.attitude()?.let { a -> val h = (a.azimuth + (g.declination ?: 0.0) + 360) % 360; "${Fmt.n(h)}° ${Geo.rose(h)}" },
                tr("Перегрузка", "G-force") to Hub.sensors.magnitude(android.hardware.Sensor.TYPE_LINEAR_ACCELERATION)?.let { Fmt.u(it / 9.80665, "g", 2) }))
        }
        Block(tr("Скорость за 5 минут", "Speed over 5 minutes")) { Live(listOf(Triple("speed", tr("Скорость", "Speed"), MaterialTheme.colorScheme.primary)), tr("км/ч", "km/h"), 0, 0.0..10.0) }
    }
}

@Composable private fun Gauge(v: Double?, maxV: Double, u: SpeedUnit) {
    val top = max(maxV, v ?: 0.0) * u.k
    val scale = listOf(20.0, 60.0, 120.0, 200.0, 320.0, 600.0, 1200.0).first { it >= top * 1.05 || it == 1200.0 }
    val step = when (scale) { 20.0 -> 2.0; 60.0 -> 10.0; 120.0 -> 20.0; 200.0 -> 20.0; 320.0 -> 40.0; 600.0 -> 100.0; else -> 200.0 }
    val accent = MaterialTheme.colorScheme.primary; val track = pal.line; val sub = pal.sub; val text = MaterialTheme.colorScheme.onSurface; val red = pal.bad
    val tm = rememberTextMeasurer()
    Box(Modifier.widthIn(max = 360.dp).fillMaxWidth(0.92f).aspectRatio(1.16f)) {
        Canvas(Modifier.fillMaxSize()) {
            val r = min(size.width / 2, size.height / 1.72f) - 8.dp.toPx(); val c = Offset(size.width / 2, r + 8.dp.toPx())
            val sw = 14.dp.toPx(); val box = Size(2 * r, 2 * r); val tl = c - Offset(r, r)
            drawArc(track, 150f, 240f, false, tl, box, style = Stroke(sw, cap = StrokeCap.Round))
            val a = ((v ?: 0.0) * u.k / scale).coerceIn(0.0, 1.0).toFloat() * 240
            if (a > 0.3f) drawArc(accent, 150f, a, false, tl, box, style = Stroke(sw, cap = StrokeCap.Round))
            fun at(deg: Double, rad: Float) = Offset(c.x + rad * cos(deg * PI / 180).toFloat(), c.y + rad * sin(deg * PI / 180).toFloat())
            var x = 0.0
            while (x <= scale + 0.01) {
                val d = 150 + 240 * x / scale
                drawLine(sub, at(d, r - sw), at(d, r - sw - 7.dp.toPx()), 2.dp.toPx())
                val m = tm.measure(Fmt.n(x), TextStyle(color = sub, fontSize = 13.sp)); val p = at(d, r - sw - 21.dp.toPx())
                drawText(m, topLeft = p - Offset(m.size.width / 2f, m.size.height / 2f))
                x += step
            }
            if (maxV * u.k > 1) at(150 + 240 * (maxV * u.k / scale).coerceIn(0.0, 1.0), r).let { drawCircle(red, 4.dp.toPx(), it) }
        }
        Column(Modifier.align(Alignment.Center).padding(top = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(v?.let { Fmt.n(it * u.k, if (it * u.k < 100) 1 else 0) } ?: "—", fontSize = 68.sp, lineHeight = 72.sp, fontWeight = FontWeight.SemiBold, style = NUM, color = if (v == null) sub else text)
            Text(u.name, fontSize = 17.sp, color = sub)
        }
    }
}

private val SYS_ORDER = listOf(1, 3, 6, 5, 4, 7, 2)
@Composable fun sysColor(c: Int): Color { val d = isSystemInDarkTheme(); return when (c) {
    1 -> if (d) Color(0xFF55BDF7) else Color(0xFF0B72B5); 3 -> if (d) Color(0xFFFF7A70) else Color(0xFFC6342B); 6 -> if (d) Color(0xFFFFC043) else Color(0xFFA86200)
    5 -> if (d) Color(0xFF5BD68A) else Color(0xFF16803F); 4 -> if (d) Color(0xFFC79BFF) else Color(0xFF7A45C4); 7 -> if (d) Color(0xFFFF9BD2) else Color(0xFFB03A80); else -> Color(0xFF8A97A5) } }

@Composable private fun SatPage() {
    val g by Hub.gnss.state.collectAsState()
    val colors = (1..7).associateWith { sysColor(it) }
    val sub = pal.sub; val line = pal.line; val text = MaterialTheme.colorScheme.onSurface
    val tm = rememberTextMeasurer()
    rememberTick(1000)
    val head = Hub.sensors.attitude()?.let { (it.azimuth + (g.declination ?: 0.0)).toFloat() }
    val sats = remember(g.sats) { g.sats.sortedWith(compareBy({ SYS_ORDER.indexOf(it.constellation) }, { it.svid }, { it.band })) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val (t, c) = fixText(g)
            Text(t, color = c, fontSize = 14.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
        item { Block(tr("Небо", "Sky"), tr("север сверху, стрелка — куда смотрит телефон", "north is up, the arrow shows where the phone points")) {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(6.dp)) {
                val c = center; val r = size.minDimension / 2 - 12.dp.toPx()
                for (e in listOf(0, 30, 60)) drawCircle(line, r * (90 - e) / 90, c, style = Stroke(1.5.dp.toPx()))
                drawLine(line, c - Offset(r, 0f), c + Offset(r, 0f), 1f); drawLine(line, c - Offset(0f, r), c + Offset(0f, r), 1f)
                for ((n, o) in listOf(tr("С", "N") to Offset(0f, -r), tr("В", "V") to Offset(r, 0f), tr("Ю", "S") to Offset(0f, r), tr("З", "W") to Offset(-r, 0f))) {
                    val m = tm.measure(n, TextStyle(color = sub, fontSize = 13.sp, fontWeight = FontWeight.Bold))
                    drawText(m, topLeft = c + o * 1.05f - Offset(m.size.width / 2f, m.size.height / 2f))
                }
                if (head != null) rotate(head, c) {
                    val p = Path().apply { moveTo(c.x, c.y - r + 4); lineTo(c.x - 7.dp.toPx(), c.y - r + 16.dp.toPx()); lineTo(c.x + 7.dp.toPx(), c.y - r + 16.dp.toPx()); close() }
                    drawPath(p, text.copy(alpha = 0.55f))
                }
                for (s in g.sats.groupBy { it.constellation to it.svid }.values) {
                    val a = s.maxBy { it.cn0 }; if (a.elevation <= 0 && a.azimuth == 0f) continue
                    val rr = r * (90 - a.elevation.coerceAtLeast(0f)) / 90; val an = a.azimuth * PI / 180
                    val p = c + Offset((rr * sin(an)).toFloat(), (-rr * cos(an)).toFloat())
                    val heard = s.any { it.cn0 > 0 }; val col = colors[a.constellation]!!.copy(alpha = if (heard) 1f else 0.35f); val rad = 11.dp.toPx()
                    val used = s.any { it.used }
                    if (used) drawCircle(col, rad, p) else drawCircle(col, rad, p, style = Stroke(1.5.dp.toPx()))
                    val m = tm.measure(a.svid.toString(), TextStyle(color = if (used) (if (col.luminance() > 0.35f) Color.Black else Color.White) else if (heard) text else sub, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
                    drawText(m, topLeft = p - Offset(m.size.width / 2f, m.size.height / 2f))
                }
            }
            @OptIn(ExperimentalLayoutApi::class) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (k in SYS_ORDER) { val s = g.sats.filter { it.constellation == k }; if (s.isEmpty()) continue
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(colors[k]!!)); Spacer(Modifier.width(5.dp))
                        Text("${s[0].system} ${s.filter { it.used }.distinctBy { it.svid }.size}/${s.filter { it.cn0 > 0 }.distinctBy { it.svid }.size}/${s.distinctBy { it.svid }.size}", fontSize = 13.sp, style = NUM)
                    } }
            }
            Note(tr("Закрашенные участвуют в решении, бледные сейчас не слышны. Числа: в решении / принимаются / над горизонтом.", "Filled ones are used in the fix, pale ones are not heard now. Numbers: used / received / above the horizon."))
        } }
        item { Block(tr("Уровень сигнала C/N₀, дБ·Гц", "Signal level C/N₀, dB·Hz")) {
            val bars = sats.filter { it.cn0 > 0 }
            if (bars.isEmpty()) Note(tr("Сигналов пока нет", "No signals yet")) else Row(Modifier.horizontalScroll(rememberScrollState())) {
                Canvas(Modifier.width((bars.size * 26).dp).height(150.dp)) {
                    val w = 26.dp.toPx(); val base = size.height - 32.dp.toPx(); val full = base - 14.dp.toPx()
                    for (k in listOf(20, 40)) drawLine(line, Offset(0f, base - full * k / 55), Offset(size.width, base - full * k / 55), 1f)
                    bars.forEachIndexed { i, s ->
                        val h = full * (s.cn0 / 55f).coerceIn(0f, 1f); val x = i * w + 4.dp.toPx(); val bw = w - 8.dp.toPx(); val col = colors[s.constellation]!!
                        val cr = CornerRadius(3.dp.toPx())
                        if (s.used) drawRoundRect(col, Offset(x, base - h), Size(bw, h), cr) else drawRoundRect(col, Offset(x, base - h), Size(bw, h), cr, style = Stroke(1.5.dp.toPx()))
                        fun label(t: String, y: Float, c: Color) { val m = tm.measure(t, TextStyle(color = c, fontSize = 10.sp)); drawText(m, topLeft = Offset(x + bw / 2 - m.size.width / 2f, y)) }
                        label(Fmt.n(s.cn0), base - h - 14.dp.toPx(), text); label(s.label, base + 2.dp.toPx(), text); label(s.band, base + 15.dp.toPx(), sub)
                    }
                }
            }
        } }
        item { Block(tr("Приёмник", "Receiver")) {
            val k = g.clock; val top = g.sats.map { it.cn0 }.filter { it > 0 }.sortedDescending().take(4)
            Params(listOf(tr("Чип", "Chip") to Hub.gnss.hardware, tr("Первый фикс", "First fix") to g.ttffMs?.let { Fmt.u(it / 1000.0, tr("с", "s"), 1) }, "PDOP" to Fmt.n(g.pdop, 1), "HDOP / VDOP" to "${Fmt.n(g.hdop, 1)} / ${Fmt.n(g.vdop, 1)}",
                tr("Средний C/N₀ в решении", "Average C/N₀ in the fix") to Fmt.u(g.avgCn0, tr("дБ·Гц", "dB·Hz"), 1), tr("Четыре лучших", "Best four") to if (top.size == 4) Fmt.u(top.average(), tr("дБ·Гц", "dB·Hz"), 1) else null,
                tr("Измерений за эпоху", "Measurements per epoch") to k?.measurements?.toString(), tr("Дрейф часов", "Clock drift") to k?.driftNsPerS?.let { Fmt.u(it, tr("нс/с", "ns/s"), 1) },
                tr("Погрешность часов", "Clock error") to k?.biasUncertaintyNs?.let { Fmt.u(it, tr("нс", "ns"), 1) }, tr("Сбросов часов", "Clock resets") to k?.hwDiscontinuity?.toString(),
                tr("Непрерывное слежение", "Full tracking") to k?.fullTracking?.let { if (it) tr("Да", "Yes") else tr("Нет", "No") }))
            if (k != null && k.agc.isNotEmpty()) { Text(tr("Усиление АРУ, дБ", "AGC gain, dB"), fontSize = 13.sp, color = pal.sub); Params(k.agc.map { it.key to Fmt.n(it.value, 1) }, 3) }
            Note(remember { Hub.gnss.capabilities }.joinToString(" · ") { tr("${it.first}: ${if (it.second) "есть" else "нет"}", "${it.first}: ${if (it.second) "yes" else "no"}") })
        } }
        item { Block(tr("Все сигналы", "All signals"), "${sats.size}") { SatRow(tr("Спутник", "Satellite"), tr("Част.", "Freq."), tr("Выс.", "Elev."), tr("Азим.", "Azim."), "C/N₀", tr("Доплер", "Doppler"), tr("Флаги", "Flags"), pal.sub)
            Note(tr("Флаги: Р — в решении, Э — эфемериды, А — альманах, М — многолучёвость. Доплер в м/с.", "Flags: U = used in the fix, E = ephemeris, A = almanac, M = multipath. Doppler in m/s.")) } }
        items(sats) { s ->
            Box(Modifier.padding(horizontal = 14.dp)) { SatRow(s.label, s.band, "${Fmt.n(s.elevation)}°", "${Fmt.n(s.azimuth)}°", if (s.cn0 > 0) Fmt.n(s.cn0, 1) else "—",
                Fmt.n(s.doppler, 0), (if (s.used) tr("Р", "U") else "·") + (if (s.ephemeris) tr("Э", "E") else "·") + (if (s.almanac) tr("А", "A") else "·") + (if (s.multipath) tr("М", "M") else ""), colors[s.constellation]!!) }
        }
    }
}

@Composable private fun SatRow(a: String, b: String, c: String, d: String, e: String, f: String, g: String, col: Color) = Row(Modifier.fillMaxWidth()) {
    listOf(a, b, c, d, e, f, g).forEachIndexed { i, t -> Text(t, Modifier.weight(if (i == 0) 1.25f else 1f), color = if (i == 0) col else Color.Unspecified, fontSize = 13.sp, style = NUM, maxLines = 1) }
}

@Composable private fun PlacePage() {
    val g by Hub.gnss.state.collectAsState()
    rememberTick(1000)
    val l = g.location
    val clip = LocalClipboardManager.current
    Page {
        val (t, c) = fixText(g); Text(t, color = c, fontSize = 14.sp)
        if (l == null) { Block { Note(tr("Координаты появятся после первого определения места. Под открытым небом это обычно занимает меньше минуты, в помещении может не получиться.", "Coordinates appear after the first fix. Under open sky it usually takes less than a minute; indoors it may not work.")) }; return@Page }
        val dec = String.format(Locale.US, "%.6f, %.6f", l.latitude, l.longitude)
        Block(tr("Координаты WGS 84", "WGS 84 coordinates")) {
            Value(tr("Широта", "Latitude"), Geo.dms(l.latitude, "N", "S"), size = 24.sp); Value(tr("Долгота", "Longitude"), Geo.dms(l.longitude, "E", "W"), size = 24.sp)
            Value(tr("Десятичные", "Decimal"), dec); Params(listOf("UTM" to Geo.utm(l.latitude, l.longitude), tr("Локатор", "Locator") to Geo.locator(l.latitude, l.longitude)))
            OutlinedButton({ clip.setText(AnnotatedString(dec)) }, Modifier.fillMaxWidth()) { Text(tr("Скопировать десятичные", "Copy decimal")) }
        }
        Block(tr("Высота", "Altitude")) { Params(listOf(tr("Над уровнем моря", "Above sea level") to Fmt.u(g.msl, tr("м", "m"), 1), tr("Над эллипсоидом", "Above the ellipsoid") to l.takeIf { it.hasAltitude() }?.let { Fmt.u(it.altitude, tr("м", "m"), 1) },
            tr("Поправка геоида", "Geoid correction") to Fmt.u(g.geoid, tr("м", "m"), 1), tr("По барометру", "By barometer") to Hub.sensors.pressure?.let { Fmt.u(android.hardware.SensorManager.getAltitude(1013.25f, it.toFloat()), tr("м", "m"), 1) }))
            if (!Hub.sensors.hasBarometer) Note(tr("В этом телефоне нет барометра, поэтому высота только спутниковая.", "This phone has no barometer, so altitude comes from satellites only.")) }
        Block(tr("Погрешности (68 %)", "Errors (68%)")) { Params(listOf(tr("По горизонтали", "Horizontal") to l.takeIf { it.hasAccuracy() }?.let { "±" + Fmt.u(it.accuracy, tr("м", "m"), 1) }, tr("По высоте", "Vertical") to l.takeIf { it.hasVerticalAccuracy() }?.let { "±" + Fmt.u(it.verticalAccuracyMeters, tr("м", "m"), 1) },
            tr("Скорости", "Speed") to l.takeIf { it.hasSpeedAccuracy() }?.let { "±" + Fmt.u(it.speedAccuracyMetersPerSecond, tr("м/с", "m/s"), 2) }, tr("Курса", "Course") to l.takeIf { it.hasBearingAccuracy() && it.hasBearing() }?.let { "±${Fmt.n(it.bearingAccuracyDegrees, 1)}°" },
            tr("Возраст данных", "Data age") to g.ageMs()?.let { Fmt.u(it / 1000.0, tr("с", "s"), 1) }, tr("Тип решения", "Fix type") to when (g.quality) { 1 -> tr("Автономное", "Autonomous"); 2 -> tr("Дифференциальное", "Differential"); 4 -> "RTK"; 5 -> tr("RTK, плавающее", "RTK, float"); 6 -> tr("Счисление", "Dead reckoning"); else -> null })) }
        Block(tr("Магнитное поле", "Magnetic field")) { Params(listOf(tr("Склонение", "Declination") to g.declination?.let { "${Fmt.n(it, 1)}°" }, tr("Измерено", "Measured") to Fmt.u(Hub.sensors.magnitude(android.hardware.Sensor.TYPE_MAGNETIC_FIELD), tr("мкТл", "µT"), 1))) }
    }
}

private val HM = DateTimeFormatter.ofPattern("HH:mm:ss")

@Composable private fun SkyPage() {
    val g by Hub.gnss.state.collectAsState()
    rememberTick(100)
    val gps = Hub.gnss.nowUtcMs(); val now = gps ?: System.currentTimeMillis()
    val zone = ZoneId.systemDefault(); val z = Instant.ofEpochMilli(now).atZone(zone)
    Page {
        Block(if (gps != null) tr("Время по спутникам", "Satellite time") else tr("Время телефона", "Phone time"), zone.id) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(z.format(HM), fontSize = 50.sp, lineHeight = 54.sp, fontWeight = FontWeight.SemiBold, style = NUM)
                Text("," + (z.nano / 100_000_000), fontSize = 28.sp, style = NUM, color = pal.sub)
            }
            Text(z.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", UI_LOCALE)), fontSize = 15.sp)
            val err = Hub.gnss.systemClockErrorMs()
            Params(listOf("UTC" to z.withZoneSameInstant(ZoneOffset.UTC).format(HM), "Unix" to (now / 1000).toString(),
                tr("Неделя GPS", "GPS week") to ((now - 315964800000 + 18000) / 604800000).toString(), tr("Секунда недели", "Second of week") to ((now - 315964800000 + 18000) / 1000 % 604800).toString(),
                tr("Часы телефона", "Phone clock") to err?.let { (if (it >= 0) tr("спешат на ", "fast by ") else tr("отстают на ", "slow by ")) + if (abs(it) < 1000) Fmt.u(abs(it), tr("мс", "ms"), 1) else Fmt.u(abs(it) / 1000, tr("с", "s"), 2) },
                tr("Источник", "Source") to if (gps == null) null else if (Hub.gnss.utcFromRaw) tr("Сырые измерения", "Raw measurements") else tr("Координатное решение", "Position fix")))
            if (gps == null) Note(tr("Точное время появится, когда приёмник поймает спутники.", "Exact time appears once the receiver picks up satellites."))
        }
        val l = g.location ?: Hub.gnss.approx
        if (l == null) { Block(tr("Солнце и Луна", "Sun and Moon")) { Note(tr("Нужно хотя бы одно определение места.", "At least one position fix is needed.")) }; return@Page }
        if (g.location == null) Note(tr("Места по GPS пока нет, расчёт для последнего известного: ${Fmt.n(l.latitude, 2)}°, ${Fmt.n(l.longitude, 2)}°.", "No GPS position yet, calculated for the last known one: ${Fmt.n(l.latitude, 2)}°, ${Fmt.n(l.longitude, 2)}°."))
        val day = z.toLocalDate(); val la = l.latitude; val lo = l.longitude
        val sky = remember(day, (la * 20).roundToInt(), (lo * 20).roundToInt()) { Sky(day, zone, la, lo) }
        val sun = Astro.sun(now, la, lo); val moon = Astro.moon(now, la, lo)
        fun t(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(zone).format(HM) }
        Block(tr("Солнце", "Sun"), if (sun.elevation > Astro.SUN_HORIZON) tr("над горизонтом", "above the horizon") else tr("под горизонтом", "below the horizon")) {
            Row(Modifier.fillMaxWidth()) { Value(tr("Рассвет", "Sunrise"), t(sky.rise) ?: tr("нет", "none"), Modifier.weight(1f), size = 26.sp); Value(tr("Закат", "Sunset"), t(sky.set) ?: tr("нет", "none"), Modifier.weight(1f), size = 26.sp) }
            SunCurve(sky, now, la, lo)
            val next = sky.next(now)
            Params(listOf(next?.let { (if (it.rising) tr("До рассвета", "Until sunrise") else tr("До заката", "Until sunset")) to Fmt.dur(it.time - now) } ?: ("" to null), tr("Долгота дня", "Day length") to sky.dayLength?.let(Fmt::dur), tr("Полдень", "Noon") to t(sky.noon),
                tr("Высота в полдень", "Elevation at noon") to "${Fmt.n(Astro.sun(sky.noon, la, lo).elevation, 1)}°", tr("Высота сейчас", "Elevation now") to "${Fmt.n(sun.elevation, 2)}°", tr("Азимут", "Azimuth") to "${Fmt.n(sun.azimuth, 1)}° ${Geo.rose(sun.azimuth)}"))
            for ((n, a, b) in sky.twilights) Row(Modifier.fillMaxWidth()) { Text(n, Modifier.weight(1.5f), fontSize = 14.sp, color = pal.sub)
                Text(t(a) ?: "—", Modifier.weight(1f), fontSize = 14.sp, style = NUM); Text(t(b) ?: "—", Modifier.weight(1f), fontSize = 14.sp, style = NUM) }
        }
        val ph = Astro.moonPhase(now)
        Block(tr("Луна", "Moon"), Astro.phaseName(ph)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MoonDisk(ph); Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Params(listOf(tr("Освещено", "Illuminated") to Fmt.u(Astro.moonIllumination(now) * 100, "%"), tr("Возраст", "Age") to Fmt.u(ph / 360 * 29.53, tr("сут", "d"), 1),
                    tr("Восход", "Moonrise") to (t(sky.moonRise) ?: tr("нет", "none")), tr("Заход", "Moonset") to (t(sky.moonSet) ?: tr("нет", "none")))) }
            }
            Params(listOf(tr("Высота", "Altitude") to "${Fmt.n(moon.elevation, 1)}°", tr("Азимут", "Azimuth") to "${Fmt.n(moon.azimuth, 1)}° ${Geo.rose(moon.azimuth)}", tr("Расстояние", "Distance") to Fmt.u(Astro.moonDistanceKm(now) / 1000, tr("тыс. км", "thousand km"))))
        }
    }
}

private class Sky(day: LocalDate, zone: ZoneId, val la: Double, val lo: Double) {
    val from = day.atStartOfDay(zone).toInstant().toEpochMilli(); val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    private val el = { t: Long -> Astro.sun(t, la, lo).elevation }
    // с запасом на завтра, чтобы вечером показывать следующий рассвет
    private val events = Astro.crossings(from, to + 86400000L, Astro.SUN_HORIZON, el)
    val rise = events.firstOrNull { it.rising && it.time < to }?.time
    val set = events.firstOrNull { !it.rising && it.time < to }?.time
    val noon = Astro.noon(from, to, el)
    val dayLength = if (rise != null && set != null) set - rise else null
    fun next(now: Long) = events.firstOrNull { it.time > now }
    val twilights = listOf(tr("Золотой час (до / с)", "Golden hour (until / from)") to 6.0, tr("Гражданские сумерки", "Civil twilight") to -6.0, tr("Навигационные", "Nautical") to -12.0, tr("Астрономические", "Astronomical") to -18.0).map { (n, h) ->
        val x = Astro.crossings(from, to, h, el); Triple(n, x.firstOrNull { it.rising }?.time, x.lastOrNull { !it.rising }?.time) }
    private val moon = Astro.crossings(from, to, Astro.MOON_HORIZON) { Astro.moon(it, la, lo).elevation }
    val moonRise = moon.firstOrNull { it.rising }?.time; val moonSet = moon.firstOrNull { !it.rising }?.time
    val curve = (0..96).map { el(from + (to - from) * it / 96).toFloat() }
}

@Composable private fun SunCurve(s: Sky, now: Long, la: Double, lo: Double) {
    val line = pal.line; val sun = MaterialTheme.colorScheme.primary; val sub = pal.sub
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        val hi = max(10f, s.curve.max()); val low = min(-10f, s.curve.min())
        fun y(e: Float) = 6.dp.toPx() + (size.height - 12.dp.toPx()) * (hi - e) / (hi - low)
        val p = Path(); s.curve.forEachIndexed { i, e -> val x = size.width * i / 96; if (i == 0) p.moveTo(x, y(e)) else p.lineTo(x, y(e)) }
        drawPath(p, sub, style = Stroke(2.dp.toPx()))
        drawLine(line, Offset(0f, y(0f)), Offset(size.width, y(0f)), 2f)
        val e = Astro.sun(now, la, lo).elevation.toFloat()
        val c = Offset(size.width * ((now - s.from).toFloat() / (s.to - s.from)), y(e))
        if (e > -0.8f) drawCircle(sun, 7.dp.toPx(), c) else drawCircle(sun, 6.dp.toPx(), c, style = Stroke(2.dp.toPx()))
    }
}

@Composable private fun MoonDisk(phase: Double) {
    val dark = Color(0xFF39434E); val lit = Color(0xFFF1EBD8)
    Canvas(Modifier.size(72.dp)) {
        val r = size.minDimension / 2; val c = center
        drawCircle(dark, r, c)
        val waxing = phase < 180; val k = cos(phase * PI / 180).toFloat() // 1 — новолуние, −1 — полнолуние
        val p = Path().apply {
            arcTo(Rect(c, r), -90f, if (waxing) 180f else -180f, true)
            // терминатор — половина эллипса
            for (i in 0..40) { val a = PI / 2 - PI * i / 40; lineTo(c.x + (if (waxing) 1 else -1) * k * r * cos(a).toFloat(), c.y + r * sin(a).toFloat()) }
            close()
        }
        drawPath(p, lit)
    }
}

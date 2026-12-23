package de.telemetry

import android.content.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.geojson.*
import java.io.File
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.max

private const val FREE = "#E4572E"; private const val AIDED = "#2F80ED"; private const val GPS = "#8A97A5"
private fun col(s: String) = Color(android.graphics.Color.parseColor(s))
private val DAY = DateTimeFormatter.ofPattern("d MMMM, HH:mm", UI_LOCALE)

private fun lines(p: List<InsPoint>): FeatureCollection {
    val step = max(1, p.size / 1500); val out = ArrayList<Feature>()
    fun add(c: String, lat: (InsPoint) -> Double, lon: (InsPoint) -> Double) {
        var l = ArrayList<Point>()
        fun flush() { if (l.size > 1) out += Feature.fromGeometry(LineString.fromLngLats(l)).apply { addStringProperty("c", c) }; l = ArrayList() }
        for (i in p.indices) if (i % step == 0 || i == p.size - 1) { val a = lat(p[i]); if (a.isNaN()) flush() else l += Point.fromLngLat(lon(p[i]), a) }
        flush()
    }
    add(GPS, { it.gLat }, { it.gLon }); add(FREE, { it.fLat }, { it.fLon }); add(AIDED, { it.cLat }, { it.cLon })
    return FeatureCollection.fromFeatures(out)
}

@Composable private fun Key() = Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    listOf(FREE to tr("только датчики", "sensors only"), AIDED to tr("с поправкой", "corrected"), GPS to "GPS").forEach { (c, n) -> Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp, 4.dp).background(col(c))); Spacer(Modifier.width(5.dp)); Text(n, fontSize = 12.sp, color = pal.sub) } }
}

@Composable fun InsPage() {
    val run by InsService.run.collectAsState(); val done by InsService.finished.collectAsState()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(done) { done?.let { open = it; InsService.finished.value = null } }
    val r = run; val o = open
    when { r != null -> InsLive(r); o != null -> { BackHandler { open = null }; InsResult(o) { open = null } }; else -> InsSetup { open = it } }
}

@Composable private fun InsSetup(open: (String) -> Unit) {
    remember { Points.load() }
    val ctx = LocalContext.current; val g by Hub.gnss.state.collectAsState(); val saved by Points.list.collectAsState(); val err by InsService.error.collectAsState(); rememberTick(1000)
    var walking by rememberSaveable { mutableStateOf(true) }; var from by rememberSaveable { mutableIntStateOf(0) }; var pointId by rememberSaveable { mutableStateOf<Long?>(null) }
    var la by rememberSaveable { mutableStateOf<Double?>(null) }; var lo by rememberSaveable { mutableStateOf<Double?>(null) }; var picking by rememberSaveable { mutableStateOf(false) }
    var byHand by rememberSaveable { mutableStateOf(false) }; var az by rememberSaveable { mutableStateOf("") }
    val l = g.location?.takeIf { g.fresh && it.hasAccuracy() }
    val points = saved.filter { it.result != null }
    val known = points.firstOrNull { it.id == pointId } ?: points.lastOrNull()
    if (picking) {
        BackHandler { picking = false }
        var map by remember { mutableStateOf<MapLibreMap?>(null) }
        val c = la?.let { LatLng(it, lo!!) } ?: l?.let { LatLng(it.latitude, it.longitude) } ?: Hub.gnss.approx?.let { LatLng(it.latitude, it.longitude) }
        Box(Modifier.fillMaxSize()) {
            TrackMap(remember { FeatureCollection.fromFeatures(emptyList()) }, Modifier.fillMaxSize(), 0, start = c, onMap = { map = it })
            Icon(Icons.Default.Add, null, Modifier.align(Alignment.Center).size(48.dp), tint = Color(0xFFC6342B))
            Button({ map?.cameraPosition?.target?.let { la = it.latitude; lo = it.longitude; picking = false } }, Modifier.align(Alignment.BottomCenter).padding(16.dp).fillMaxWidth()) { Text(tr("Начать отсюда", "Start here")) }
        }
        return
    }
    val hand = az.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..360.0 }
    val step = InsService.prefs(ctx).getFloat("step", 0f).toDouble()
    fun make(): InsStart? {
        val a = if (byHand) hand ?: return null else null; val k = if (step > 0) step else 1.0; val ks = if (step > 0) 0.05 else 0.12
        return when (from) {
            0 -> l?.let { val v = if (it.hasSpeed() && it.speed > 1 && it.hasBearing()) it.speed.toDouble() else 0.0; InsStart(it.latitude, it.longitude, max(2.0, it.accuracy.toDouble()), walking, a, v, it.bearing * PI / 180, k, ks) }
            1 -> known?.result?.let { InsStart(it.lat, it.lon, 2.0, walking, a, stepScale = k, stepSigma = ks) }
            else -> la?.let { InsStart(it, lo!!, 5.0, walking, a, stepScale = k, stepSigma = ks) }
        }
    }
    val ready = make() != null
    Page {
        Block(tr("Путь по датчикам", "Path by sensors")) {
            Note(tr("Телефон считает своё место сам, от известной точки. Рядом идёт второй расчёт, который поправляется по GPS: видно, насколько уводит первый.", "The phone works out its own position from a known point. A second calculation runs alongside and is corrected by GPS, so you can see how far the first one drifts."))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(walking, { walking = true }, { Text(tr("Пешком", "On foot")) }); FilterChip(!walking, { walking = false }, { Text(tr("В транспорте", "In a vehicle")) }) }
            Note(if (walking) tr("Считаются шаги и направление. Держите телефон перед собой, верхом вперёд.", "Counts steps and heading. Hold the phone in front of you, top edge forward.") else tr("Складываются ускорения. Закрепите телефон или положите, чтобы не скользил, и начинайте на стоянке. Без GPS ошибка быстро растёт: обычно сотни метров за несколько минут.", "Adds up accelerations. Mount the phone or lay it so it cannot slide, and start while standing still. Without GPS the error grows fast: usually hundreds of metres within a few minutes."))
        }
        Block(tr("Откуда начать", "Where to start")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(tr("По GPS", "By GPS"), tr("Моя точка", "My point"), tr("На карте", "On the map")).forEachIndexed { i, n -> FilterChip(from == i, { from = i; if (i == 2 && la == null) picking = true }, { Text(n) }) } }
            when (from) {
                0 -> { val (t, c) = fixText(g); Text(t, color = c, fontSize = 14.sp) }
                1 -> if (points.isEmpty()) Note(tr("Сохранённых точек нет. Их можно накопить на вкладке «Точка».", "No saved points. You can collect them on the Point tab.")) else points.forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable { pointId = p.id }, verticalAlignment = Alignment.CenterVertically) { RadioButton(p.id == known?.id, { pointId = p.id }); Text(p.name) } }
                else -> Row(verticalAlignment = Alignment.CenterVertically) { Text(la?.let { String.format(Locale.US, "%.6f, %.6f", it, lo) } ?: tr("Не выбрано", "Not selected"), Modifier.weight(1f)); TextButton({ picking = true }) { Text(tr("Выбрать", "Select")) } }
            }
        }
        Block(tr("Куда направлен верх телефона", "Where the top of the phone points")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(!byHand, { byHand = false }, { Text(tr("По компасу", "By compass")) }); FilterChip(byHand, { byHand = true }, { Text(tr("Задать", "Set manually")) }) }
            if (byHand) OutlinedTextField(az, { az = it }, label = { Text(tr("Азимут от севера, °", "Azimuth from north, °")) }, singleLine = true, isError = az.isNotEmpty() && hand == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            else Note(tr("Рядом с металлом и внутри вагона компас ошибается. Если направление известно, например вдоль улицы, лучше задать его.", "The compass is wrong near metal and inside carriages. If you know the direction, for example along a street, it is better to set it."))
        }
        err?.let { Text(it, color = pal.bad, fontSize = 14.sp) }
        Button({ make()?.let { InsService.start(ctx, it) } }, Modifier.fillMaxWidth(), enabled = ready && Hub.has(android.Manifest.permission.ACCESS_FINE_LOCATION)) { Text(tr("Начать", "Start")) }
        val files = remember { InsFiles.list() }
        files.forEach { id -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { open(id) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(InsFiles.date(id)?.format(DAY) ?: id, fontWeight = FontWeight.Medium); Text(if (InsFiles.walking(id)) tr("пешком", "on foot") else tr("в транспорте", "in a vehicle"), fontSize = 13.sp, color = pal.sub) }
            Icon(Icons.Default.ChevronRight, null, tint = pal.sub) } }
    }
}

private fun off(p: InsPoint, free: Boolean) = if (!p.hasGps) Double.NaN else if (free) Geo.distance(p.fLat, p.fLon, p.gLat, p.gLon) else Geo.distance(p.cLat, p.cLon, p.gLat, p.gLon)

@Composable private fun InsNumbers(p: List<InsPoint>, walking: Boolean) {
    val q = p.last(); val g = p.lastOrNull { it.hasGps }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(true to FREE, false to AIDED).forEach { (f, c) -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (f) tr("Только датчики", "Sensors only") else tr("С поправкой", "Corrected"), color = col(c), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Value(tr("Путь", "Distance"), Fmt.dist(if (f) q.fDist else q.cDist))
            if (!walking) Value(tr("Скорость", "Speed"), Fmt.u((if (f) q.fSpeed else q.cSpeed) * 3.6, tr("км/ч", "km/h")))
            Value(tr("Ожидаемая ошибка", "Expected error"), "±" + Fmt.dist(if (f) q.fSigma else q.cSigma))
            Value(tr("Расходится с GPS", "Differs from GPS by"), g?.let { Fmt.dist(off(it, f)) + if (f && it.cDist > 50) " (${Fmt.n(off(it, true) / it.cDist * 100, 0)} %)" else "" } ?: "—")
        } }
    }
    if (walking) Value(tr("Шагов", "Steps"), q.steps.toString())
}

@Composable private fun DriftChart(p: List<InsPoint>) {
    if (p.count { it.hasGps } < 5) return
    Block(tr("Расхождение с GPS", "Difference from GPS")) { LineChart(listOf(Series(DoubleArray(p.size) { off(p[it], true) }, col(FREE), tr("только датчики", "sensors only")), Series(DoubleArray(p.size) { off(p[it], false) }, col(AIDED), tr("с поправкой", "corrected"))), tr("м", "m"), 0, fixed = 0.0..10.0,
        startLabel = tr("начало", "start"), endLabel = Fmt.dur(p.last().t - p.first().t)) }
}

@Composable private fun InsLive(r: InsRun) {
    val ctx = LocalContext.current; val use by InsService.useGps.collectAsState(); var follow by remember { mutableStateOf(true) }
    val p = r.points; val q = p.lastOrNull()
    Page {
        if (q == null) Block(tr("Подготовка", "Preparing")) { Text(tr("Не двигайте телефон 3 секунды", "Do not move the phone for 3 seconds"), fontSize = 18.sp); Note(tr("Измеряю смещения датчиков и направление на север.", "Measuring sensor biases and the direction to north.")) } else {
            Box(Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(14.dp))) {
                TrackMap(remember(p) { lines(p) }, Modifier.fillMaxSize(), if (isSystemInDarkTheme()) 2 else 0, LatLng(q.cLat, q.cLon), accuracy = q.cSigma.toFloat(), follow = follow, onGesture = { follow = false }, cursor = LatLng(q.fLat, q.fLon))
                if (!follow) FilledIconButton({ follow = true }, Modifier.align(Alignment.BottomEnd).padding(8.dp)) { Icon(Icons.Default.MyLocation, tr("Следовать за мной", "Follow me")) }
            }
            Key()
            Block(if (r.walking) tr("Пешком", "On foot") else tr("В транспорте", "In a vehicle"), Fmt.dur(android.os.SystemClock.elapsedRealtime() - r.startedElapsed)) {
                InsNumbers(p, r.walking)
                if (!r.walking) Note(if (r.still) tr("Стоим: скорость обнулена.", "Standing still: speed set to zero.") else if (r.mountKnown) tr("Направление движения определено, боковой увод убирается.", "Direction of travel found, sideways drift is being removed.") else tr("Направление движения пока не определено.", "Direction of travel not found yet."))
                if (!r.calm && !r.walking) Text(tr("Начали в движении: смещения датчиков не измерены, увод будет больше.", "Started in motion: sensor biases were not measured, so drift will be larger."), color = pal.warn, fontSize = 14.sp)
                if (!r.compass && !r.manual) Text(tr("Компасу мешает металл, север неизвестен. Расчёт без поправки может уйти в любую сторону.", "Metal disturbs the compass, north is unknown. The uncorrected calculation may go in any direction."), color = pal.warn, fontSize = 14.sp)
            }
        }
        Block { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr("Поправлять по GPS", "Correct by GPS")); Note(tr("Выключите, чтобы проверить, как будет в туннеле.", "Turn it off to see what happens in a tunnel.")) }; Switch(use, { InsService.useGps.value = it }) }
            if (!r.walking) OutlinedButton({ InsService.standing() }, Modifier.fillMaxWidth()) { Text(tr("Сейчас стоим", "Standing still now")) } }
        Button({ InsService.stop(ctx) }, Modifier.fillMaxWidth()) { Text(tr("Закончить", "Finish")) }
        DriftChart(p)
        Note(tr("Датчики: ${Fmt.u(r.hz, "Гц")}", "Sensors: ${Fmt.u(r.hz, "Hz")}"))
    }
}

@Composable private fun InsResult(id: String, back: () -> Unit) {
    val ctx = LocalContext.current; var del by remember { mutableStateOf(false) }
    val data by produceState<List<InsPoint>?>(null, id) { value = withContext(Dispatchers.IO) { InsFiles.read(id) } }
    fun share(ext: String, mime: String) = runCatching {
        val dir = File(ctx.cacheDir, "share").apply { deleteRecursively(); mkdirs() }; val f = File(dir, "ins_$id.$ext")
        if (ext == "gpx") f.writeText(InsFiles.gpx(data!!)) else InsFiles.file(id).copyTo(f)
        val u = androidx.core.content.FileProvider.getUriForFile(ctx, "de.telemetry.files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", u) }, null))
    }
    Page {
        Row(verticalAlignment = Alignment.CenterVertically) { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад", "Back")) }
            Text(InsFiles.date(id)?.format(DAY) ?: id, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold); IconButton({ del = true }) { Icon(Icons.Default.Delete, tr("Удалить", "Delete")) } }
        val p = data ?: return@Page
        if (p.isEmpty()) { Block { Note(tr("В этом пути нет данных.", "This path has no data.")) }; return@Page }
        val fit = remember(p) { LatLngBounds.Builder().apply { for (q in p) { include(LatLng(q.cLat, q.cLon)); include(LatLng(q.fLat, q.fLon)); if (q.hasGps) include(LatLng(q.gLat, q.gLon)) }
            val c = p.first(); include(LatLng(c.cLat + 0.0005, c.cLon + 0.0008)); include(LatLng(c.cLat - 0.0005, c.cLon - 0.0008)) }.build() }
        Box(Modifier.fillMaxWidth().height(340.dp).clip(RoundedCornerShape(14.dp))) { TrackMap(remember(p) { lines(p) }, Modifier.fillMaxSize(), if (isSystemInDarkTheme()) 2 else 0, fit = fit) }
        Key()
        Block(if (InsFiles.walking(id)) tr("Пешком", "On foot") else tr("В транспорте", "In a vehicle"), Fmt.dur(p.last().t - p.first().t)) { InsNumbers(p, InsFiles.walking(id)) }
        DriftChart(p)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton({ share("gpx", "application/gpx+xml") }) { Text("GPX") }; OutlinedButton({ share("csv", "text/csv") }) { Text("CSV") } }
    }
    if (del) AlertDialog({ del = false }, { TextButton({ InsFiles.file(id).delete(); back() }) { Text(tr("Удалить", "Delete")) } }, dismissButton = { TextButton({ del = false }) { Text(tr("Отмена", "Cancel")) } }, title = { Text(tr("Удалить этот путь?", "Delete this path?")) }, text = { Text(tr("Восстановить его не получится.", "It cannot be restored.")) })
}

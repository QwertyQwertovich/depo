package de.telemetry

import android.content.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import org.maplibre.android.geometry.*
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private val WHEN = DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", UI_LOCALE)
private fun title(r: Record) = r.title.ifEmpty { runCatching { LocalDateTime.parse(r.id, DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")).format(WHEN) }.getOrDefault(r.id) }

@Composable fun RecordsScreen() {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val rec by RecService.status.collectAsState()
    var version by remember { mutableIntStateOf(0) }
    val o = open
    if (o != null) { BackHandler { open = null }; RecordPage(Record(File(Records.root, o))) { open = null; version++ }; return }
    val list by produceState<List<Triple<Record, String, String>>?>(null, version, rec == null) {
        value = withContext(Dispatchers.IO) { Records.list().map { r ->
            // длительность — по первой и последней строке, не читая весь файл
            val d = runCatching { duration(r) }.getOrNull()
            Triple(r, title(r), listOfNotNull(d?.let(Fmt::dur), Fmt.bytes(r.sizeBytes)).joinToString(" · ")) } }
    }
    Page {
        Spacer(Modifier.height(4.dp))
        RecordSettings(rec != null)
        val l = list
        if (l != null && l.isEmpty()) Block { Note(tr("Записей пока нет. Нажмите «Записать» внизу: запись идёт и при погашенном экране.", "No recordings yet. Tap Record below; it keeps going with the screen off.")) }
        l?.forEach { (r, t, s) ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(enabled = r.id != rec?.id) { open = r.id }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(t, fontSize = 16.sp, fontWeight = FontWeight.Medium); Text(if (r.id == rec?.id) tr("Идёт запись", "Recording in progress") else s, fontSize = 13.sp, color = if (r.id == rec?.id) pal.bad else pal.sub) }
                if (r.id != rec?.id) Icon(Icons.Default.ChevronRight, null, tint = pal.sub)
            }
        }
    }
}

private fun duration(r: Record): Long? {
    val f = r.samples; if (!f.exists()) return null
    val first = f.bufferedReader().use { it.readLine(); it.readLine() }?.substringBefore(',')?.toLong() ?: return null
    java.io.RandomAccessFile(f, "r").use { x ->
        val n = minOf(4000L, x.length()); x.seek(x.length() - n); val b = ByteArray(n.toInt()); x.readFully(b)
        val last = String(b).trimEnd('\n').lines().last().substringBefore(',').toLongOrNull() ?: return null
        return last - first
    }
}

@Composable private fun RecordSettings(busy: Boolean) {
    val ctx = LocalContext.current
    var o by remember { mutableStateOf(RecOptions.load(ctx)) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    fun set(n: RecOptions) { o = n; n.save(ctx) }
    Block {
        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(tr("Что записывать", "What to record"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Note(tr("Основная таблица каждые ${o.intervalS} с", "Main table every ${o.intervalS} s") + (if (o.sats) tr(", спутники", ", satellites") else "") + (if (o.cells) tr(", соты", ", cells") else "") + (if (o.temps) tr(", температуры", ", temperatures") else "") + if (o.sensorHz > 0) tr(", датчики ${o.sensorHz} Гц", ", sensors ${o.sensorHz} Hz") else "") }
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (expanded) tr("Свернуть", "Collapse") else tr("Развернуть", "Expand"))
        }
        if (expanded) {
            if (busy) Note(tr("Изменения подействуют со следующей записи.", "Changes apply from the next recording."))
            Text(tr("Интервал", "Interval"), fontSize = 14.sp); Chips(listOf(1, 2, 5, 10, 30), o.intervalS, { tr("$it с", "$it s") }) { set(o.copy(intervalS = it)) }
            Toggle(tr("GPS: место, скорость, высота", "GPS: position, speed, altitude"), o.gps) { set(o.copy(gps = it)) }
            Toggle(tr("Каждый спутник отдельно", "Each satellite separately"), o.sats) { set(o.copy(sats = it)) }
            Toggle(tr("Все видимые соты", "All visible cells"), o.cells) { set(o.copy(cells = it)) }
            Toggle(tr("Все датчики температуры", "All temperature sensors"), o.temps) { set(o.copy(temps = it)) }
            Text(tr("Датчики движения и прочие, без усреднения", "Motion and other sensors, not averaged"), fontSize = 14.sp); Chips(listOf(0, 5, 20, 50, 100), o.sensorHz, { if (it == 0) tr("Нет", "No") else tr("$it Гц", "$it Hz") }) { set(o.copy(sensorHz = it)) }
            if (o.sensorHz >= 50) Note(tr("При такой частоте файл растёт на сотни мегабайт за час.", "At this rate the file grows by hundreds of megabytes per hour."))
            Toggle(tr("Поток NMEA", "NMEA stream"), o.nmea) { set(o.copy(nmea = it)) }
            Toggle(tr("Сырые измерения GNSS", "Raw GNSS measurements"), o.raw) { set(o.copy(raw = it)) }
            val pm = ctx.getSystemService(android.os.PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) OutlinedButton({
                @Suppress("BatteryLife") ctx.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${ctx.packageName}")))
            }, Modifier.fillMaxWidth()) { Text(tr("Не давать системе прерывать запись", "Keep the system from stopping the recording")) }
        }
    }
}

@Composable private fun Toggle(t: String, v: Boolean, on: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().clickable { on(!v) }, verticalAlignment = Alignment.CenterVertically) { Text(t, Modifier.weight(1f), fontSize = 15.sp); Switch(v, on) }
@Composable private fun <T> Chips(all: List<T>, sel: T, name: (T) -> String, on: (T) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { all.forEach { FilterChip(it == sel, { on(it) }, { Text(name(it)) }) } }

@Composable private fun RecordPage(r: Record, back: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val data by produceState<RecordData?>(null, r.id) { value = withContext(Dispatchers.IO) { Records.load(r).also { it.trip } } }
    var name by remember { mutableStateOf(title(r)) }
    var dialog by remember { mutableStateOf("") }
    var cursor by remember { mutableStateOf<Int?>(null) }
    var picked by rememberSaveable { mutableStateOf(listOf("speed_kmh", "alt_msl_m", "rsrp_dbm", "cpu_temp")) }
    var paint by rememberSaveable { mutableStateOf("speed_kmh") }
    var busy by remember { mutableStateOf(false) }

    fun share(ext: String, mime: String, make: (File, RecordData) -> Unit) { val d = data ?: return
        busy = true
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching {
                val dir = File(ctx.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
                File(dir, "telemetry_${r.id}.$ext").also { make(it, d) } } }
            busy = false
            res.onSuccess { f -> val u = FileProvider.getUriForFile(ctx, "de.telemetry.files", f)
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", u) }, null)) }
                .onFailure { android.widget.Toast.makeText(ctx, tr("Не получилось: ${it.message}", "It did not work: ${it.message}"), android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    Column {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад", "Back")) }
            Text(name, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
            IconButton({ dialog = "name" }) { Icon(Icons.Default.Edit, tr("Переименовать", "Rename")) }
            IconButton({ dialog = "delete" }) { Icon(Icons.Default.Delete, tr("Удалить", "Delete")) }
        }
        val d = data
        if (d == null) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return@Column }
        Page {
            if (d.size == 0) Block { Note(tr("В записи нет ни одной строки.", "This recording has no rows.")) }
            val idx = remember(d) { d.trackIndices() }
            if (idx.size > 1) {
                val la = d.col("lat")!!; val lo = d.col("lon")!!; val pc = COLUMNS.first { it.id == paint }; val v = d.col(paint)
                val signal = paint == "rsrp_dbm"; val a = if (signal) -120.0 else d.min(paint) ?: 0.0; val b = if (signal) -75.0 else maxOf(a + 1, d.max(paint) ?: 1.0)
                val fc = remember(d, paint) { val step = maxOf(1, idx.size / 8000); val k = idx.filterIndexed { i, _ -> i % step == 0 || i == idx.size - 1 }
                    TrackPaint.features(k.size, { la[k[it]] }, { lo[k[it]] }, { v?.get(k[it]) ?: Double.NaN }, a, b, signal) { d.times[k[it]] - d.times[k[it - 1]] > 60_000 } }
                val bounds = remember(d) { LatLngBounds.Builder().includes(idx.map { LatLng(la[it], lo[it]) }).build().let { x ->
                    // короткий путь: не приближать до предела
                    val c = x.center; LatLngBounds.Builder().include(LatLng(c.latitude + 0.001, c.longitude + 0.0015)).include(LatLng(c.latitude - 0.001, c.longitude - 0.0015)).include(x.northEast).include(x.southWest).build() } }
                Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(14.dp))) {
                    TrackMap(fc, Modifier.fillMaxSize(), if (isSystemInDarkTheme()) 2 else 0, fit = bounds, cursor = cursor?.takeIf { it < d.size && !la[it].isNaN() }?.let { LatLng(la[it], lo[it]) })
                    Legend("${pc.label}, ${pc.unit}", Fmt.n(a, 0), Fmt.n(b, 0), signal, Modifier.align(Alignment.TopStart).padding(8.dp))
                }
                Chips(listOf("speed_kmh", "rsrp_dbm", "alt_msl_m", "cn0_avg", "cpu_temp"), paint, { i -> COLUMNS.first { it.id == i }.label }) { paint = it }
            } else if (d.size > 0) Block { Note(tr("Координат в этой записи нет.", "This recording has no coordinates.")) }
            Block(tr("Итоги", "Summary")) {
                val t = d.trip
                Params(listOf(tr("Длительность", "Duration") to Fmt.dur(d.durationMs), tr("Строк", "Rows") to d.size.toString(), tr("Путь", "Distance") to if (idx.size > 1) Fmt.dist(t.distance) else null, tr("Максимум", "Maximum") to Fmt.u(d.max("speed_kmh"), tr("км/ч", "km/h"), 1),
                    tr("Средняя в движении", "Average in motion") to if (t.movingMs > 0) Fmt.u(t.avgMoving * 3.6, tr("км/ч", "km/h"), 1) else null, tr("В движении", "In motion") to if (idx.size > 1) Fmt.dur(t.movingMs) else null, tr("Набор / спуск", "Ascent / descent") to if (idx.size > 1) tr("${Fmt.n(t.climb)} / ${Fmt.u(t.descent, "м")}", "${Fmt.n(t.climb)} / ${Fmt.u(t.descent, "m")}") else null,
                    tr("Сигнал, мин / сред", "Signal, min / avg") to d.avg("rsrp_dbm")?.let { tr("${Fmt.n(d.min("rsrp_dbm"))} / ${Fmt.u(it, "дБм")}", "${Fmt.n(d.min("rsrp_dbm"))} / ${Fmt.u(it, "dBm")}") }, tr("CPU, максимум", "CPU, maximum") to Fmt.u(d.max("cpu_temp"), "°C", 1), tr("Корпус, максимум", "Body, maximum") to Fmt.u(d.max("skin_temp"), "°C", 1),
                    tr("Загрузка CPU, средняя", "CPU load, average") to Fmt.u(d.avg("cpu_load"), "%"), tr("Мощность, средняя", "Power, average") to Fmt.u(d.avg("batt_w"), tr("Вт", "W"), 2)))
            }
            Block(tr("Выгрузить", "Export")) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (d.hasTrack) { Button({ share("gpx", "application/gpx+xml") { f, x -> f.writeText(Records.gpx(name, x)) } }, enabled = !busy) { Text("GPX") }
                        Button({ share("kml", "application/vnd.google-earth.kml+xml") { f, x -> f.writeText(Records.kml(name, x)) } }, enabled = !busy) { Text("KML") } }
                    Button({ share("zip", "application/zip") { f, x -> Records.zip(r, name, x, f.outputStream()) } }, enabled = !busy) { Text(tr("Всё в ZIP", "Everything as ZIP")) }
                }
                Note(if (d.hasTrack) tr("В архиве CSV со всеми показаниями, GPX и KML.", "The archive holds a CSV with all readings, GPX and KML.") else tr("В архиве CSV со всеми показаниями. GPX и KML не будет: в записи нет координат.", "The archive holds a CSV with all readings. No GPX or KML: the recording has no coordinates."))
            }
            if (d.size > 1) {
                val zone = ZoneId.systemDefault(); val hm = DateTimeFormatter.ofPattern("HH:mm:ss")
                fun tm(i: Int) = Instant.ofEpochMilli(d.times[i]).atZone(zone).format(hm)
                val avail = remember(d) { COLUMNS.filter { c -> c.id !in NOT_CHARTED && d.col(c.id)?.any { !it.isNaN() } == true } }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Графики", "Charts") + (cursor?.let { " · ${tm(it)}" } ?: ""), Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold); TextButton({ dialog = "channels" }) { Text(tr("Выбрать", "Select")) } }
                for (c in avail.filter { it.id in picked }) { val v = d.col(c.id)!!
                    Block(c.label, cursor?.let { Fmt.u(v[it], c.unit, c.digits) } ?: "${Fmt.n(d.min(c.id), minOf(1, c.digits))} … ${Fmt.u(d.max(c.id), c.unit, minOf(1, c.digits))}") {
                        LineChart(listOf(Series(v, MaterialTheme.colorScheme.primary)), c.unit, minOf(c.digits, 2), startLabel = tm(0), endLabel = tm(d.size - 1), cursor = cursor) { cursor = it } } }
                if (dialog == "channels") AlertDialog({ dialog = "" }, { TextButton({ dialog = "" }) { Text(tr("Готово", "Done")) } }, title = { Text(tr("Какие графики показать", "Which charts to show")) }, text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) { avail.forEach { c -> val on = c.id in picked
                        Row(Modifier.fillMaxWidth().clickable { picked = if (on) picked - c.id else picked + c.id }, verticalAlignment = Alignment.CenterVertically) { Checkbox(on, null, Modifier.padding(8.dp)); Text(c.label) } } } })
            }
        }
    }
    if (dialog == "name") { var t by remember { mutableStateOf(r.title) }
        AlertDialog({ dialog = "" }, { TextButton({ r.title = t; name = title(r); dialog = "" }) { Text(tr("Сохранить", "Save")) } }, dismissButton = { TextButton({ dialog = "" }) { Text(tr("Отмена", "Cancel")) } }, title = { Text(tr("Название записи", "Recording name")) }, text = { OutlinedTextField(t, { t = it }, singleLine = true) }) }
    if (dialog == "delete") AlertDialog({ dialog = "" }, { TextButton({ r.dir.deleteRecursively(); dialog = ""; back() }) { Text(tr("Удалить", "Delete")) } }, dismissButton = { TextButton({ dialog = "" }) { Text(tr("Отмена", "Cancel")) } },
        title = { Text(tr("Удалить запись?", "Delete the recording?")) }, text = { Text(tr("«$name» удалится с телефона насовсем.", "“$name” will be deleted from the phone for good.")) })
}

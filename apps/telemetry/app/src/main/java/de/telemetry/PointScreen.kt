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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

private val WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", UI_LOCALE)
private fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(WHEN)
private fun deg(v: Double) = String.format(Locale.US, "%.7f", v)

@Composable fun PointPage() {
    remember { Points.load() }
    val run by PointService.run.collectAsState(); val list by Points.list.collectAsState(); val err by PointService.error.collectAsState()
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var ask by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val r = run
    if (r != null) { RunPage(r); return }
    val p = list.firstOrNull { it.id == open }
    if (p != null) { BackHandler { open = null }; PointDetail(p) { open = null }; return }
    Page {
        Block(tr("Накопить точку", "Collect a point")) {
            Note(tr("Положите телефон неподвижно экраном вверх, подальше от стен и деревьев, и оставьте на 10–30 минут. Лишние замеры отсеются, остальные усреднятся. Экран можно погасить.", "Lay the phone still, screen up, away from walls and trees, and leave it for 10–30 minutes. Outliers are dropped and the rest is averaged. The screen may be off."))
            err?.let { Text(it, color = pal.bad, fontSize = 14.sp) }
            Button({ ask = true }, Modifier.fillMaxWidth(), enabled = Hub.has(android.Manifest.permission.ACCESS_FINE_LOCATION)) { Text(tr("Новая точка", "New point")) }
        }
        list.sortedByDescending { it.id }.forEach { g ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { open = g.id }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(g.name, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(if (g.sessions.isEmpty()) tr("замеров нет", "no measurements") else tr("подходов ${g.sessions.size} · ${Fmt.dur(g.sessions.sumOf { it.durMs })}", "${g.sessions.size} sessions · ${Fmt.dur(g.sessions.sumOf { it.durMs })}"), fontSize = 13.sp, color = pal.sub) }
                Icon(Icons.Default.ChevronRight, null, tint = pal.sub)
            }
        }
    }
    if (ask) {
        val def = tr("Точка ${list.size + 1}", "Point ${list.size + 1}")
        PointDialog(tr("Новая точка", "New point"), def, 0.0, { ask = false }) { n, h -> ask = false
            val id = System.currentTimeMillis(); Points.update { it + GeoPoint(id, n.ifBlank { def }, h, emptyList()) }; open = id; PointService.start(ctx, id) }
    }
}

@Composable private fun PointDialog(title: String, name: String, pole: Double, cancel: () -> Unit, ok: (String, Double) -> Unit) {
    var n by remember { mutableStateOf(name) }; var h by remember { mutableStateOf(if (pole == 0.0) "" else Fmt.n(pole, 2)) }
    val v = if (h.isBlank()) 0.0 else h.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
    AlertDialog(cancel, { TextButton({ ok(n.trim(), v!!) }, enabled = v != null) { Text(tr("Готово", "Done")) } }, dismissButton = { TextButton(cancel) { Text(tr("Отмена", "Cancel")) } }, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(n, { n = it }, label = { Text(tr("Название", "Name")) }, singleLine = true)
            OutlinedTextField(h, { h = it }, label = { Text(tr("Телефон выше точки на, м", "Phone height above the point, m")) }, singleLine = true, isError = v == null, supportingText = { Text(tr("Высота вехи или штатива. Вычтется из результата.", "Height of the pole or tripod. It is subtracted from the result.")) },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
        } })
}

@Composable private fun RunPage(r: PointRun) {
    val ctx = LocalContext.current; val g by Hub.gnss.state.collectAsState(); rememberTick(1000)
    val e = r.est
    Page {
        val (t, c) = fixText(g); Text(t, color = c, fontSize = 14.sp)
        Block(r.name, tr("накапливаю", "collecting")) {
            Text(Fmt.dur(android.os.SystemClock.elapsedRealtime() - r.startedElapsed), fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold, style = NUM)
            if (e == null) Note(tr("Жду устойчивого сигнала. Не двигайте телефон.", "Waiting for a stable signal. Do not move the phone.")) else {
                Value(tr("Широта", "Latitude"), deg(e.lat), size = 22.sp); Value(tr("Долгота", "Longitude"), deg(e.lon), size = 22.sp)
                val old = r.path.getOrNull(r.path.size - 31)
                Params(listOf(tr("Замеров", "Measurements") to tr("${e.n}, отсеяно ${e.n - e.used}", "${e.n}, ${e.n - e.used} dropped"), tr("Сдвиг результата за 5 мин", "Result shift over 5 min") to old?.let { Fmt.u(Geo.distance(it.first, it.second, e.lat, e.lon), tr("м", "m"), 2) },
                    tr("68 % замеров в пределах", "68% of measurements within") to Fmt.u(e.r68, tr("м", "m"), 1), tr("95 % замеров в пределах", "95% of measurements within") to Fmt.u(e.r95, tr("м", "m"), 1), tr("Высота над морем", "Altitude above sea level") to e.alt?.let { a -> g.geoid?.let { Fmt.u(a - it, tr("м", "m"), 1) } }, tr("Погрешность одного замера", "Error of one measurement") to "±" + Fmt.u(e.hacc, tr("м", "m"), 1),
                    tr("Сигналов с годной фазой", "Signals with usable phase") to r.phase.toString(), tr("Непрерывное слежение", "Full tracking") to g.clock?.fullTracking?.let { if (it) tr("Да", "Yes") else tr("Нет", "No") }))
            }
            if (r.moved > 0) Text(tr("Телефон двигали: пропущено замеров ${r.moved}.", "The phone was moved: ${r.moved} measurements skipped."), color = pal.warn, fontSize = 14.sp)
            Button({ PointService.stop(ctx) }, Modifier.fillMaxWidth()) { Text(tr("Закончить и сохранить", "Finish and save")) }
        }
        if (e != null && r.fixes.size > 2) Block(tr("Замеры вокруг результата", "Measurements around the result")) { Scatter(r.fixes, e, r.path) }
        if (e != null && r.path.size > 2) Block(tr("Как устанавливается результат", "How the result settles")) {
            val v = DoubleArray(r.path.size) { Geo.distance(r.path[it].first, r.path[it].second, e.lat, e.lon) }
            LineChart(listOf(Series(v, MaterialTheme.colorScheme.primary)), tr("м", "m"), 1, fixed = 0.0..1.0, startLabel = tr("начало", "start"), endLabel = tr("сейчас", "now"))
            Note(tr("Расстояние прежних результатов до нынешнего. Когда линия долго лежит у нуля, ждать дальше почти бесполезно: лучше повторить через несколько часов.", "Distance from earlier results to the current one. Once the line stays near zero, waiting longer hardly helps: repeat in a few hours instead."))
        }
    }
}

@Composable private fun Scatter(f: List<Fix>, e: Estimate, path: List<Pair<Double, Double>>) {
    val line = pal.line; val dot = pal.info.copy(alpha = 0.35f); val accent = MaterialTheme.colorScheme.primary
    val full = listOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0).firstOrNull { it >= e.r95 * 1.1 } ?: 200.0
    Canvas(Modifier.fillMaxWidth().height(260.dp)) {
        val c = center; val r = size.minDimension / 2 - 4.dp.toPx(); val k = cos(e.lat * PI / 180)
        fun at(la: Double, lo: Double): Offset? { val x = (lo - e.lon) * 111195 * k / full; val y = (la - e.lat) * 111195 / full; return if (hypot(x, y) > 1) null else c + Offset((x * r).toFloat(), (-y * r).toFloat()) }
        drawCircle(line, r, c, style = Stroke(1.5.dp.toPx())); drawCircle(line, r / 2, c, style = Stroke(1.5.dp.toPx()))
        for (p in f) at(p.lat, p.lon)?.let { drawCircle(dot, 2.5.dp.toPx(), it) }
        drawCircle(accent, (e.r68 / full * r).toFloat(), c, style = Stroke(2.dp.toPx()))
        for (i in 1 until path.size) { val a = at(path[i - 1].first, path[i - 1].second); val b = at(path[i].first, path[i].second); if (a != null && b != null) drawLine(accent, a, b, 2.dp.toPx()) }
        drawCircle(accent, 5.dp.toPx(), c)
    }
    Note(tr("Внешний круг — ${Fmt.u(full, "м")}, север сверху. В цветном кольце 68 % замеров.", "The outer circle is ${Fmt.u(full, "m")}, north is up. The coloured ring holds 68% of the measurements."))
}

@Composable private fun PointDetail(p: GeoPoint, back: () -> Unit) {
    val ctx = LocalContext.current; var dialog by remember { mutableStateOf("") }
    val r = p.result; val msl = r?.alt?.let { a -> r.geoid?.let { a - it - p.poleM } }
    Page {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Назад", "Back")) }; Text(p.name, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            IconButton({ dialog = "edit" }) { Icon(Icons.Default.Edit, tr("Изменить", "Edit")) }; IconButton({ dialog = "delete" }) { Icon(Icons.Default.Delete, tr("Удалить", "Delete")) }
        }
        if (r == null) Block { Note(tr("Замеров пока нет.", "No measurements yet.")) } else {
            Block(tr("Результат", "Result"), tr("подходов ${p.sessions.size}", "${p.sessions.size} sessions")) {
                Value(tr("Широта", "Latitude"), deg(r.lat), size = 22.sp); Value(tr("Долгота", "Longitude"), deg(r.lon), size = 22.sp)
                Params(listOf(tr("Высота над морем", "Altitude above sea level") to Fmt.u(msl, tr("м", "m"), 1), tr("Над эллипсоидом", "Above the ellipsoid") to Fmt.u(r.alt?.minus(p.poleM), tr("м", "m"), 1), tr("Телефон выше точки", "Phone above the point") to if (p.poleM > 0) Fmt.u(p.poleM, tr("м", "m"), 2) else null, "UTM" to Geo.utm(r.lat, r.lon),
                    tr("Подходы расходятся до", "Sessions differ by up to") to r.spread?.let { Fmt.u(it, tr("м", "m"), 1) }, tr("По высоте до", "Vertically by up to") to r.altSpread?.let { Fmt.u(it, tr("м", "m"), 1) }))
                Note(if (r.spread == null) tr("По одному подходу настоящую точность не узнать: общая ошибка атмосферы и отражений в разбросе не видна. Повторите через несколько часов.", "One session cannot show the real accuracy: the shared error from the atmosphere and reflections does not appear in the scatter. Repeat in a few hours.") else tr("Расхождение подходов — самая честная оценка точности. Чем больше между ними часов, тем она надёжнее.", "The difference between sessions is the most honest estimate of accuracy. The more hours between them, the more reliable it is."))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "${deg(r.lat)}, ${deg(r.lon)}")) }) { Text(tr("Скопировать", "Copy")) }
                    OutlinedButton({ runCatching {
                        val dir = File(ctx.cacheDir, "share").apply { deleteRecursively(); mkdirs() }; val f = File(dir, "point_${p.id}.gpx"); f.writeText(Records.waypoint(p.name, r.lat, r.lon, msl ?: r.alt?.minus(p.poleM), p.sessions.maxOf { it.start }))
                        val u = androidx.core.content.FileProvider.getUriForFile(ctx, "de.telemetry.files", f)
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/gpx+xml").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", u) }, null))
                    } }) { Text("GPX") }
                }
            }
        }
        Button({ PointService.start(ctx, p.id) }, Modifier.fillMaxWidth()) { Text(if (r == null) tr("Начать", "Start") else tr("Новый подход", "New session")) }
        p.sessions.sortedByDescending { it.start }.forEach { s -> Block(time(s.start), Fmt.dur(s.durMs)) {
            Params(listOf(tr("Замеров", "Measurements") to tr("${s.n}, отсеяно ${s.n - s.used}", "${s.n}, ${s.n - s.used} dropped"), tr("Спутников в среднем", "Average satellites") to Fmt.n(s.sats, 0), tr("68 / 95 % в пределах", "68 / 95% within") to tr("${Fmt.n(s.r68, 1)} / ${Fmt.u(s.r95, "м", 1)}", "${Fmt.n(s.r68, 1)} / ${Fmt.u(s.r95, "m", 1)}"), tr("От общего результата", "From the overall result") to if (p.sessions.size > 1) r?.let { Fmt.u(Geo.distance(it.lat, it.lon, s.lat, s.lon), tr("м", "m"), 1) } else null))
            if (p.sessions.size > 1) TextButton({ Points.change(p.id) { q -> q.copy(sessions = q.sessions.filter { it.start != s.start }) } }) { Text(tr("Убрать подход", "Remove session"), color = pal.bad) }
        } }
    }
    if (dialog == "edit") PointDialog(tr("Точка", "Point"), p.name, p.poleM, { dialog = "" }) { n, h -> Points.change(p.id) { it.copy(name = n.ifBlank { it.name }, poleM = h) }; dialog = "" }
    if (dialog == "delete") AlertDialog({ dialog = "" }, { TextButton({ dialog = ""; back(); Points.update { l -> l.filter { it.id != p.id } } }) { Text(tr("Удалить", "Delete")) } }, dismissButton = { TextButton({ dialog = "" }) { Text(tr("Отмена", "Cancel")) } },
        title = { Text(tr("Удалить точку?", "Delete the point?")) }, text = { Text(tr("«${p.name}» и все её подходы удалятся насовсем.", "“${p.name}” and all its sessions will be deleted for good.")) })
}

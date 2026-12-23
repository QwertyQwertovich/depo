package de.telemetry

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.*

class Pal(val good: Color, val warn: Color, val bad: Color, val info: Color, val sub: Color, val line: Color)
val LocalPal = staticCompositionLocalOf<Pal> { error("") }
val pal @Composable get() = LocalPal.current
val NUM = TextStyle(fontFeatureSettings = "tnum")

@Composable fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(primary = Color(0xFFFFB02E), onPrimary = Color(0xFF241800), background = Color(0xFF0F1419), surface = Color(0xFF0F1419),
        onBackground = Color(0xFFE8EDF2), onSurface = Color(0xFFE8EDF2), onSurfaceVariant = Color(0xFF9AA7B5), surfaceContainer = Color(0xFF151C24),
        surfaceContainerHigh = Color(0xFF1A232D), secondaryContainer = Color(0xFF3A2E14), onSecondaryContainer = Color(0xFFFFCF7D), outlineVariant = Color(0xFF2A3643))
    else lightColorScheme(primary = Color(0xFF9A5B00), onPrimary = Color.White, background = Color(0xFFF1F4F7), surface = Color(0xFFF1F4F7),
        onBackground = Color(0xFF14191F), onSurface = Color(0xFF14191F), onSurfaceVariant = Color(0xFF556270), surfaceContainer = Color(0xFFE8EDF2),
        surfaceContainerHigh = Color.White, secondaryContainer = Color(0xFFFFE3B3), onSecondaryContainer = Color(0xFF4A2C00), outlineVariant = Color(0xFFD3DBE3))
    val p = if (dark) Pal(Color(0xFF43D17C), Color(0xFFFFB02E), Color(0xFFFF6B61), Color(0xFF55BDF7), Color(0xFF9AA7B5), Color(0xFF2A3643))
    else Pal(Color(0xFF16803F), Color(0xFFA86200), Color(0xFFC6342B), Color(0xFF0B72B5), Color(0xFF556270), Color(0xFFD3DBE3))
    MaterialTheme(scheme) { CompositionLocalProvider(LocalPal provides p) { Surface(color = scheme.background, content = content) } }
}

/** Перерисовывает вызвавшего раз в [ms]. */
@Composable fun rememberTick(ms: Long): Long = produceState(0L, ms) { while (true) { delay(ms); value++ } }.value

@Composable fun Page(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

@Composable fun Block(title: String? = null, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (trailing != null) Text(trailing, color = pal.sub, fontSize = 13.sp)
        }
        content()
    }

@Composable fun Value(label: String, value: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, size: TextUnit = 17.sp) =
    Column(modifier) {
        Text(label, color = pal.sub, fontSize = 12.sp, lineHeight = 15.sp)
        Text(value, color = color, fontSize = size, fontWeight = FontWeight.Medium, style = NUM, lineHeight = size * 1.2f)
    }

/** Таблица «подпись — значение» в [cols] столбцов; пустые значения пропускаются. */
@Composable fun Params(items: List<Pair<String, String?>>, cols: Int = 2) {
    items.filter { it.second != null && it.second != "—" }.chunked(cols).forEach { r ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            r.forEach { Value(it.first, it.second!!, Modifier.weight(1f)) }
            repeat(cols - r.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable fun Note(text: String) = Text(text, color = pal.sub, fontSize = 13.sp, lineHeight = 18.sp)

@Composable fun Tabs(names: List<String>, sel: Int, onSel: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { i, n -> FilterChip(i == sel, { onSel(i) }, { Text(n, maxLines = 1) }) }
    }

@Composable fun Bar(frac: Double?, color: Color, modifier: Modifier = Modifier) =
    Box(modifier.height(8.dp).clip(RoundedCornerShape(4.dp)).background(pal.line)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth((frac ?: 0.0).coerceIn(0.0, 1.0).toFloat()).background(color))
    }

@Composable fun tempColor(c: Double) = when { c >= 80 -> pal.bad; c >= 60 -> pal.warn; else -> pal.good }
@Composable fun skinColor(c: Double) = when { c >= 45 -> pal.bad; c >= 40 -> pal.warn; else -> pal.good }
/** Пороги RSRP: лучше −90 хорошо, хуже −110 плохо. */
@Composable fun dbmColor(d: Int, tech: String = "LTE") = (if (tech == "LTE" || tech == "5G") d else d - 20).let { when { it >= -95 -> pal.good; it >= -110 -> pal.warn; else -> pal.bad } }

class Series(val values: DoubleArray, val color: Color, val name: String = "")

/** Линейный график: пропуски (NaN) разрывают линию, под курсором — значение. */
@Composable fun LineChart(series: List<Series>, unit: String, digits: Int, modifier: Modifier = Modifier, height: Int = 110,
                          fixed: ClosedFloatingPointRange<Double>? = null, startLabel: String = "", endLabel: String = "", cursor: Int? = null, onCursor: ((Int) -> Unit)? = null) {
    val n = series.maxOfOrNull { it.values.size } ?: 0
    val range = remember(series.map { it.values }, fixed) {
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (s in series) for (v in s.values) if (!v.isNaN()) { if (v < lo) lo = v; if (v > hi) hi = v }
        if (lo > hi) null else {
            if (fixed != null) { lo = min(lo, fixed.start); hi = max(hi, fixed.endInclusive) }
            val minSpan = 10.0.pow(-digits) * 4
            if (hi - lo < minSpan) { val m = (hi + lo) / 2; lo = m - minSpan / 2; hi = m + minSpan / 2 }
            lo to hi
        }
    }
    val grid = pal.line; val cur = MaterialTheme.colorScheme.onSurface
    val touch by rememberUpdatedState(onCursor)
    if (range == null) { Box(modifier.fillMaxWidth().height(40.dp), Alignment.Center) { Note(tr("Пока нет данных", "No data yet")) }; return }
    val (lo, hi) = range
    Column(modifier) {
        if (series.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            series.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp, 3.dp).background(s.color)); Spacer(Modifier.width(5.dp)); Text(s.name, fontSize = 12.sp, color = pal.sub) } }
        }
        Row {
            Canvas(Modifier.weight(1f).height(height.dp).padding(vertical = 5.dp).then(if (onCursor == null) Modifier else Modifier
                .pointerInput(n) { detectTapGestures { touch?.invoke((it.x / size.width * (n - 1)).roundToInt().coerceIn(0, max(0, n - 1))) } }
                .pointerInput(n) { detectHorizontalDragGestures { c, _ -> touch?.invoke((c.position.x / size.width * (n - 1)).roundToInt().coerceIn(0, max(0, n - 1))) } })) {
                val w = size.width; val hgt = size.height
                fun y(v: Double) = (hgt * (1 - (v - lo) / (hi - lo))).toFloat()
                for (k in 0..2) drawLine(grid, Offset(0f, hgt * k / 2), Offset(w, hgt * k / 2), 1f)
                for (s in series) {
                    val p = Path(); var pen = false
                    val v = s.values
                    // на пиксель — минимум и максимум, чтобы выбросы не терялись
                    val step = max(1, v.size / max(1, (w / 2).toInt()))
                    fun x(i: Int) = if (n < 2) 0f else w * i / (n - 1)
                    var i = 0
                    while (i < v.size) {
                        var a = -1; var b = -1
                        for (j in i until min(v.size, i + step)) if (!v[j].isNaN()) { if (a < 0 || v[j] < v[a]) a = j; if (b < 0 || v[j] > v[b]) b = j }
                        if (a < 0) pen = false else for (j in if (a == b) listOf(a) else listOf(min(a, b), max(a, b))) {
                            if (pen) p.lineTo(x(j), y(v[j])) else { p.moveTo(x(j), y(v[j])); p.lineTo(x(j) + 0.5f, y(v[j])) }
                            pen = true
                        }
                        i += step
                    }
                    drawPath(p, s.color, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
                }
                if (cursor != null && cursor < n && n > 1) {
                    val cx = w * cursor / (n - 1)
                    drawLine(cur, Offset(cx, 0f), Offset(cx, hgt), 1.5f)
                    series.forEach { s -> s.values.getOrNull(cursor)?.takeIf { !it.isNaN() }?.let { drawCircle(s.color, 4.dp.toPx(), Offset(cx, y(it))) } }
                }
            }
            Column(Modifier.height(height.dp).padding(start = 6.dp).widthIn(min = 34.dp), verticalArrangement = Arrangement.SpaceBetween) {
                listOf(hi, (hi + lo) / 2, lo).forEach { Text(Fmt.n(it, digits), fontSize = 11.sp, lineHeight = 12.sp, color = pal.sub, style = NUM, maxLines = 1) }
            }
        }
        if (startLabel.isNotEmpty() || unit.isNotEmpty()) Row(Modifier.fillMaxWidth()) {
            Text(startLabel, fontSize = 11.sp, color = pal.sub); Spacer(Modifier.weight(1f)); Text(endLabel, fontSize = 11.sp, color = pal.sub)
            Text(unit, Modifier.padding(start = 6.dp).widthIn(min = 34.dp), fontSize = 11.sp, color = pal.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable fun Live(keys: List<Triple<String, String, Color>>, unit: String, digits: Int, fixed: ClosedFloatingPointRange<Double>? = null, height: Int = 90) {
    val n = Hub.history(keys[0].first).size
    LineChart(keys.map { Series(Hub.history(it.first), it.third, it.second) }, unit, digits, height = height, fixed = fixed,
        startLabel = tr("${Fmt.dur(n * 1000L)} назад", "${Fmt.dur(n * 1000L)} ago"), endLabel = tr("сейчас", "now"))
}

package de.telemetry

import android.graphics.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.*
import org.maplibre.android.maps.*
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.*
import androidx.compose.ui.graphics.Color as C

/** Линия пути, раскрашенная по значению: красим участками, чтобы не плодить тысячи объектов. */
object TrackPaint {
    private val STOPS = listOf(0xFF3B7DDD, 0xFF19A7A0, 0xFF4CB140, 0xFFE8B10E, 0xFFE4572E)
    private const val N = 16
    fun color(t: Double): Int {
        val x = t.coerceIn(0.0, 1.0) * (STOPS.size - 1); val i = min(STOPS.size - 2, x.toInt()); val f = x - i
        val a = STOPS[i].toInt(); val b = STOPS[i + 1].toInt()
        fun m(s: Int) = ((a shr s and 255) * (1 - f) + (b shr s and 255) * f).roundToInt()
        return (255 shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
    }
    fun brush(reverse: Boolean) = Brush.horizontalGradient((0..8).map { C(color(if (reverse) 1 - it / 8.0 else it / 8.0)) })

    fun features(n: Int, lat: (Int) -> Double, lon: (Int) -> Double, value: (Int) -> Double, lo: Double, hi: Double, reverse: Boolean, gap: (Int) -> Boolean): FeatureCollection {
        val out = ArrayList<Feature>(); var line = ArrayList<Point>(); var bucket = -2
        fun flush() {
            if (line.size > 1) out += Feature.fromGeometry(LineString.fromLngLats(line)).apply {
                addStringProperty("c", if (bucket < 0) "#8A97A5" else String.format("#%06X", color(bucket / (N - 1.0)) and 0xFFFFFF)) }
        }
        for (i in 0 until n) {
            val p = Point.fromLngLat(lon(i), lat(i))
            if (i == 0 || gap(i)) { flush(); line = arrayListOf(p); bucket = -2; continue }
            val v = value(i)
            val b = if (v.isNaN()) -1 else { val t = ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0); ((if (reverse) 1 - t else t) * (N - 1)).roundToInt() }
            if (b != bucket && line.size > 1) { flush(); line = arrayListOf(line.last()) }
            bucket = b; line += p
        }
        flush()
        return FeatureCollection.fromFeatures(out)
    }
}

private val STYLES = listOf(tr("Подробная", "Detailed") to "liberty", tr("Светлая", "Light") to "positron", tr("Тёмная", "Dark") to "dark")
private var cacheSet = false
private val EMPTY = FeatureCollection.fromFeatures(emptyList())

@Composable fun TrackMap(track: FeatureCollection, modifier: Modifier, style: Int, me: LatLng? = null, start: LatLng? = null, accuracy: Float? = null, bearing: Float? = null, follow: Boolean = false,
                         onGesture: () -> Unit = {}, fit: LatLngBounds? = null, cursor: LatLng? = null, zoomTick: Int = 0, onMap: (MapLibreMap) -> Unit = {}) {
    val ctx = LocalContext.current
    val view = remember {
        MapLibre.getInstance(ctx.applicationContext)
        if (!cacheSet) { cacheSet = true; OfflineManager.getInstance(ctx.applicationContext).setMaximumAmbientCacheSize(300L shl 20, null) }
        MapView(ctx).apply { onCreate(null) }
    }
    var ready by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }
    val gesture by rememberUpdatedState(onGesture)
    val lc = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lc) {
        val o = LifecycleEventObserver { _, e -> when (e) { Lifecycle.Event.ON_START -> view.onStart(); Lifecycle.Event.ON_RESUME -> view.onResume(); Lifecycle.Event.ON_PAUSE -> view.onPause(); Lifecycle.Event.ON_STOP -> view.onStop(); else -> {} } }
        lc.addObserver(o)
        onDispose { lc.removeObserver(o); if (lc.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause(); if (lc.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop(); view.onDestroy() }
    }
    LaunchedEffect(style) {
        view.getMapAsync { m ->
            if (ready == null) {
                m.uiSettings.isTiltGesturesEnabled = false; m.uiSettings.isLogoEnabled = false; m.uiSettings.isCompassEnabled = false; m.uiSettings.setAttributionMargins(8, 0, 0, 8)
                m.addOnCameraMoveStartedListener { if (it == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) gesture() }
                m.moveCamera(when { fit != null -> CameraUpdateFactory.newLatLngBounds(fit, 80); me != null -> CameraUpdateFactory.newLatLngZoom(me, 15.0); start != null -> CameraUpdateFactory.newLatLngZoom(start, 11.0); else -> CameraUpdateFactory.newLatLngZoom(LatLng(51.0, 11.0), 5.0) })
                onMap(m)
            }
            m.setStyle(Style.Builder().fromUri("https://tiles.openfreemap.org/styles/" + STYLES[style].second)) { s ->
                for (id in listOf("track", "acc", "me", "cursor")) s.addSource(GeoJsonSource(id, EMPTY))
                s.addLayer(LineLayer("track-casing", "track").withProperties(lineColor("#FFFFFF"), lineWidth(8f), lineOpacity(0.7f), lineJoin("round"), lineCap("round")))
                s.addLayer(LineLayer("track", "track").withProperties(lineColor(get("c")), lineWidth(5f), lineJoin("round"), lineCap("round")))
                s.addLayer(FillLayer("acc", "acc").withProperties(fillColor("#2F80ED"), fillOpacity(0.15f)))
                s.addLayer(CircleLayer("cursor", "cursor").withProperties(circleRadius(7f), circleColor("#FFFFFF"), circleStrokeColor("#14191F"), circleStrokeWidth(3f)))
                s.addLayer(CircleLayer("me", "me").withProperties(circleRadius(9f), circleColor("#2F80ED"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f)))
                s.addImage("arrow", arrow(), true)
                s.addLayer(SymbolLayer("me-dir", "me").withFilter(has("b")).withProperties(iconImage("arrow"), iconColor("#FFFFFF"), iconSize(0.22f * ctx.resources.displayMetrics.density / 3), iconRotate(get("b")),
                    iconRotationAlignment("map"), iconAllowOverlap(true), iconIgnorePlacement(true)))
                ready = m to s
            }
        }
    }
    fun src(id: String, f: FeatureCollection) { ready?.second?.let { runCatching { (it.getSource(id) as? GeoJsonSource)?.setGeoJson(f) } } }
    LaunchedEffect(ready, track) { src("track", track) }
    LaunchedEffect(ready, cursor) { src("cursor", cursor?.let { FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude))) } ?: EMPTY) }
    LaunchedEffect(ready, me, accuracy, bearing) {
        src("me", me?.let { FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply { if (bearing != null) addNumberProperty("b", bearing) }) } ?: EMPTY)
        src("acc", if (me != null && accuracy != null) FeatureCollection.fromFeature(Feature.fromGeometry(circle(me, accuracy))) else EMPTY)
    }
    LaunchedEffect(ready, me, follow, zoomTick) {
        val m = ready?.first ?: return@LaunchedEffect
        if (follow && me != null) { val z = m.cameraPosition.zoom
            m.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(me).zoom(if (z < 11) 15.5 else z).bearing(m.cameraPosition.bearing).build()), 700) }
    }
    AndroidView({ view }, modifier)
}

private fun circle(c: LatLng, r: Float): Polygon {
    val dLat = r / 111195.0; val dLon = dLat / cos(c.latitude * PI / 180)
    return Polygon.fromLngLats(listOf((0..48).map { val a = 2 * PI * it / 48; Point.fromLngLat(c.longitude + dLon * cos(a), c.latitude + dLat * sin(a)) }))
}

private fun arrow(): Bitmap {
    val n = 96; val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    Canvas(b).drawPath(Path().apply { moveTo(n / 2f, 8f); lineTo(n - 16f, n - 14f); lineTo(n / 2f, n - 32f); lineTo(16f, n - 14f); close() }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    return b
}

@Composable fun Legend(text: String, lo: String, hi: String, reverse: Boolean, modifier: Modifier = Modifier) = Column(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)).padding(10.dp, 6.dp)) {
    Text(text, fontSize = 12.sp); Box(Modifier.width(120.dp).height(6.dp).clip(CircleShape).background(TrackPaint.brush(reverse)))
    Row(Modifier.width(120.dp)) { Text(lo, Modifier.weight(1f), fontSize = 11.sp, color = pal.sub); Text(hi, fontSize = 11.sp, color = pal.sub) }
}

@Composable private fun MapButton(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) =
    FilledIconButton(onClick, Modifier.size(48.dp), colors = IconButtonDefaults.filledIconButtonColors(
        containerColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)) { Icon(icon, label) }

@Composable fun MapScreen() {
    val g by Hub.gnss.state.collectAsState()
    val dark = isSystemInDarkTheme()
    var follow by rememberSaveable { mutableStateOf(true) }
    var style by rememberSaveable { mutableIntStateOf(if (dark) 2 else 0) }
    var bySignal by rememberSaveable { mutableStateOf(false) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val l = g.location
    val trail = Hub.gnss.trail
    val top = max(20.0, (trail.maxOfOrNull { it.speed } ?: 0f) * 3.6)
    val fc = remember(trail, bySignal) {
        TrackPaint.features(trail.size, { trail[it].lat }, { trail[it].lon }, { if (bySignal) trail[it].dbm?.toDouble() ?: Double.NaN else trail[it].speed * 3.6 },
            if (bySignal) -120.0 else 0.0, if (bySignal) -75.0 else top, bySignal) { trail[it].breakBefore } }
    Box(Modifier.fillMaxSize()) {
        TrackMap(fc, Modifier.fillMaxSize(), style, l?.let { LatLng(it.latitude, it.longitude) }, Hub.gnss.approx?.let { LatLng(it.latitude, it.longitude) }, l?.accuracy, l?.takeIf { it.hasBearing() }?.bearing, follow, { follow = false }, onMap = { map = it })
        Column(Modifier.align(Alignment.TopStart).padding(12.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)).padding(14.dp, 8.dp)) {
            Text(l?.takeIf { g.fresh && it.hasSpeed() }?.let { Fmt.u(it.speed * 3.6, tr("км/ч", "km/h")) } ?: tr("Нет сигнала", "No signal"), fontSize = 24.sp, fontWeight = FontWeight.SemiBold, style = NUM)
            Text(tr("${Fmt.dist(Hub.gnss.trip.distance)} · ±${Fmt.u(l?.accuracy, "м")}", "${Fmt.dist(Hub.gnss.trip.distance)} · ±${Fmt.u(l?.accuracy, "m")}"), fontSize = 13.sp, color = pal.sub)
        }
        Column(Modifier.align(Alignment.TopEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MapButton(Icons.Default.Layers, tr("Сменить карту", "Change map")) { style = (style + 1) % STYLES.size }
            MapButton(Icons.Default.SignalCellularAlt, tr("Красить путь по сигналу", "Colour the track by signal"), bySignal) { bySignal = !bySignal }
            MapButton(Icons.Default.DeleteSweep, tr("Стереть путь с экрана", "Clear the track from the screen")) { Hub.gnss.clearTrail() }
        }
        Column(Modifier.align(Alignment.BottomEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MapButton(Icons.Default.Add, tr("Приблизить", "Zoom in")) { map?.animateCamera(CameraUpdateFactory.zoomIn()) }
            MapButton(Icons.Default.Remove, tr("Отдалить", "Zoom out")) { map?.animateCamera(CameraUpdateFactory.zoomOut()) }
            MapButton(Icons.Default.MyLocation, tr("Следовать за мной", "Follow me"), follow) { follow = !follow; map?.animateCamera(CameraUpdateFactory.bearingTo(0.0)) }
        }
        if (trail.size > 1) Legend(if (bySignal) tr("Сигнал, дБм", "Signal, dBm") else tr("Скорость, км/ч", "Speed, km/h"), if (bySignal) "−120" else "0", if (bySignal) "−75" else Fmt.n(top), bySignal, Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 36.dp))
    }
}

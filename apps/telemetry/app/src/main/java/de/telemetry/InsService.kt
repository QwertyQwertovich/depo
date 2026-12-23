package de.telemetry

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.*
import android.location.Location
import android.os.*
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.Writer
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.*

/** Состояние обоих расчётов раз в секунду; GPS — NaN, если свежего замера нет. */
class InsPoint(val t: Long, val fLat: Double, val fLon: Double, val fSigma: Double, val fDist: Double, val fSpeed: Double,
               val cLat: Double, val cLon: Double, val cSigma: Double, val cDist: Double, val cSpeed: Double,
               val gLat: Double, val gLon: Double, val gAcc: Double, val steps: Int) {
    val hasGps get() = !gLat.isNaN()
    fun row() = listOf(t, fLat, fLon, fSigma, fDist, fSpeed, cLat, cLon, cSigma, cDist, cSpeed, gLat, gLon, gAcc, steps).joinToString(",") { if (it is Double && it.isNaN()) "" else it.toString() }
    companion object {
        const val HEAD = "time_ms,free_lat,free_lon,free_sigma_m,free_dist_m,free_speed_ms,gpsaided_lat,gpsaided_lon,gpsaided_sigma_m,gpsaided_dist_m,gpsaided_speed_ms,gps_lat,gps_lon,gps_acc_m,steps"
        fun parse(l: String): InsPoint? = runCatching { val f = l.split(','); if (f.size != 15) return null
            fun d(i: Int) = f[i].toDoubleOrNull() ?: Double.NaN
            InsPoint(f[0].toLong(), f[1].toDouble(), f[2].toDouble(), d(3), d(4), d(5), f[6].toDouble(), f[7].toDouble(), d(8), d(9), d(10), d(11), d(12), d(13), f[14].toInt()) }.getOrNull()
    }
}

class InsRun(val walking: Boolean, val startedElapsed: Long, val points: List<InsPoint>, val ready: Boolean, val calm: Boolean, val compass: Boolean, val manual: Boolean, val still: Boolean, val mountKnown: Boolean, val hz: Double)

object InsFiles {
    val dir get() = File(Hub.ctx.getExternalFilesDir(null) ?: Hub.ctx.filesDir, "ins").apply { mkdirs() }
    private val NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
    fun name(walking: Boolean) = LocalDateTime.now().format(NAME) + if (walking) "_walk" else "_ride"
    fun list(): List<String> = dir.listFiles { f -> f.name.endsWith(".csv") }?.map { it.nameWithoutExtension }?.sortedDescending() ?: emptyList()
    fun file(id: String) = File(dir, "$id.csv")
    fun walking(id: String) = id.endsWith("_walk")
    fun date(id: String): LocalDateTime? = runCatching { LocalDateTime.parse(id.take(19), NAME) }.getOrNull()
    fun read(id: String): List<InsPoint> = runCatching { file(id).useLines { l -> l.drop(1).mapNotNull(InsPoint::parse).toList() } }.getOrDefault(emptyList())
    fun gpx(p: List<InsPoint>) = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Telemetry\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        fun track(n: String, lat: (InsPoint) -> Double, lon: (InsPoint) -> Double) { append("<trk><name>").append(n).append("</name><trkseg>\n")
            for (q in p) if (!lat(q).isNaN()) append("<trkpt lat=\"").append(lat(q)).append("\" lon=\"").append(lon(q)).append("\"><time>").append(Instant.ofEpochMilli(q.t)).append("</time></trkpt>\n")
            append("</trkseg></trk>\n") }
        track(tr("Только датчики", "Sensors only"), { it.fLat }, { it.fLon }); track(tr("С поправкой по GPS", "Corrected by GPS"), { it.cLat }, { it.cLon }); track("GPS", { it.gLat }, { it.gLon }); append("</gpx>\n")
    }
}

class InsService : Service(), SensorEventListener {
    companion object {
        private val _run = MutableStateFlow<InsRun?>(null)
        val run: StateFlow<InsRun?> = _run
        val error = MutableStateFlow<String?>(null)
        /** Подавать ли GPS в расчёт с поправкой: можно выключить и посмотреть, что будет в туннеле. */
        val useGps = MutableStateFlow(true)
        val finished = MutableStateFlow<String?>(null)
        @Volatile private var pending: InsStart? = null
        @Volatile private var standing = false
        fun prefs(c: Context) = c.getSharedPreferences("ins", Context.MODE_PRIVATE)!!
        fun start(c: Context, s: InsStart) { error.value = null; useGps.value = true; pending = s; c.startForegroundService(Intent(c, InsService::class.java)) }
        fun stop(c: Context) { c.startService(Intent(c, InsService::class.java).setAction("stop")) }
        fun standing() { standing = true }
        private const val CH = "ins"
    }

    private var ins: Ins? = null
    private var thread: HandlerThread? = null
    private lateinit var h: Handler
    private var wake: PowerManager.WakeLock? = null
    private var out: Writer? = null
    private var id = ""; private var startWall = 0L; private var startEl = 0L
    private val game = FloatArray(9); private val north = FloatArray(9); private var hasGame = false
    private var gyro = 0.0; private var fieldOk = false; private var decl = 0.0; private var lastT = 0.0; private var hz = 0.0
    private var lastRow = 0L; private var lastNote = 0L
    private var gps: Location? = null
    private val points = ArrayList<InsPoint>()

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") { finish(); return START_NOT_STICKY }
        if (ins != null) return START_NOT_STICKY
        Hub.init(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CH, tr("Счисление по датчикам", "Dead reckoning by sensors"), NotificationManager.IMPORTANCE_LOW))
        try {
            startWall = System.currentTimeMillis(); startEl = SystemClock.elapsedRealtime()
            startForeground(3, notification(tr("Подготовка, не двигайте телефон", "Preparing, do not move the phone")), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            val s = pending ?: throw IllegalStateException(tr("не задана начальная точка", "no starting point set"))
            pending = null; standing = false
            decl = GeomagneticField(s.lat.toFloat(), s.lon.toFloat(), 0f, startWall).declination * PI / 180
            id = InsFiles.name(s.walking); out = InsFiles.file(id).bufferedWriter().apply { write(InsPoint.HEAD + "\n") }
            ins = Ins(s)
            thread = HandlerThread("ins", Process.THREAD_PRIORITY_MORE_FAVORABLE).apply { start() }; h = Handler(thread!!.looper)
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "telemetry:ins").apply { acquire() }
            Hub.acquire("ins"); Hub.gnss.locationListeners += onLoc
            val sm = Hub.sensors.sm
            for ((type, us) in listOf(Sensor.TYPE_GAME_ROTATION_VECTOR to 10_000, Sensor.TYPE_GYROSCOPE to 10_000, Sensor.TYPE_ACCELEROMETER to 10_000, Sensor.TYPE_ROTATION_VECTOR to 100_000, Sensor.TYPE_MAGNETIC_FIELD to 200_000)) {
                val d = sm.getDefaultSensor(type)
                if (d == null && type != Sensor.TYPE_ROTATION_VECTOR && type != Sensor.TYPE_MAGNETIC_FIELD) throw IllegalStateException(tr("в телефоне нет нужного датчика (гироскоп или акселерометр)", "the phone lacks a required sensor (gyroscope or accelerometer)"))
                if (d != null) sm.registerListener(this, d, us, h)
            }
            publish()
        } catch (e: Exception) {
            Log.e("telemetry", "ins", e); error.value = tr("Не удалось начать: ${e.message}", "Could not start: ${e.message}"); finish()
        }
        return START_NOT_STICKY
    }

    private val onLoc: (Location) -> Unit = { l -> h.post { synchronized(this) { location(l) } } }
    private fun location(l: Location) {
        if (!l.hasAccuracy()) return
        gps = l
        if (useGps.value) ins?.gps(l.latitude, l.longitude, l.accuracy.toDouble(), if (l.hasSpeed()) l.speed.toDouble() else null, if (l.hasBearing()) l.bearing * PI / 180 else null,
            if (l.hasSpeedAccuracy()) l.speedAccuracyMetersPerSecond.toDouble() else 0.7, lastT - l.elapsedRealtimeNanos / 1e9)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) = synchronized(this) {
        val n = ins ?: return
        val v = e.values
        when (e.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR -> { SensorManager.getRotationMatrixFromVector(game, v.copyOf(min(4, v.size))); hasGame = true }
            Sensor.TYPE_GYROSCOPE -> gyro = sqrt((v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).toDouble())
            Sensor.TYPE_MAGNETIC_FIELD -> fieldOk = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]) in 25f..70f
            Sensor.TYPE_ROTATION_VECTOR -> if (hasGame && fieldOk) {
                SensorManager.getRotationMatrixFromVector(north, v.copyOf(min(4, v.size)))
                n.compass(e.timestamp / 1e9, wrap(Ins.azimuth(north) + decl - Ins.azimuth(game)))
            }
            Sensor.TYPE_ACCELEROMETER -> if (hasGame) {
                val t = e.timestamp / 1e9; if (lastT > 0 && t > lastT) hz += (1 / (t - lastT) - hz) * 0.02; lastT = t
                n.imu(t, v, gyro, game)
                if (standing) { standing = false; n.standing() }
                if (SystemClock.elapsedRealtime() - lastRow >= 1000) { lastRow = SystemClock.elapsedRealtime(); row(n) }
            }
        }
    }

    private fun row(n: Ins) {
        val f = n.free; val c = n.fixed
        if (f != null && c != null) {
            val g = gps?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos < 2_500_000_000L && it.accuracy <= 50 }
            val p = InsPoint(System.currentTimeMillis(), n.plane.lat(f.n), n.plane.lon(f.e), f.sigma, f.distance, (f as? Ride)?.speed ?: Double.NaN, n.plane.lat(c.n), n.plane.lon(c.e), c.sigma, c.distance, (c as? Ride)?.speed ?: Double.NaN,
                g?.latitude ?: Double.NaN, g?.longitude ?: Double.NaN, g?.accuracy?.toDouble() ?: Double.NaN, n.stepCount)
            points += p
            try { out?.write(p.row() + "\n"); if (points.size % 10 == 0) out?.flush() } catch (e: Exception) { error.value = tr("Не удалось сохранить: ${e.message}", "Could not save: ${e.message}") }
            if (SystemClock.elapsedRealtime() - lastNote > 15_000) { lastNote = SystemClock.elapsedRealtime(); getSystemService(NotificationManager::class.java).notify(3, notification(tr("Пройдено ${Fmt.dist(c.distance)}", "Travelled ${Fmt.dist(c.distance)}"))) }
        }
        publish()
    }

    private fun publish() { val n = ins ?: return
        _run.value = InsRun(n.start.walking, startEl, points.toList(), n.ready, n.calmStart, n.compassUsed, n.start.azimuth != null, n.still, (n.fixed as? Ride)?.mount != null, hz) }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 4, Intent(this, InsService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_stat).setContentTitle(tr("Счисление по датчикам", "Dead reckoning by sensors")).setContentText(text).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setUsesChronometer(true).setShowWhen(true).setWhen(startWall).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, tr("Закончить", "Finish"), stop).build()).build()
    }

    private fun finish() {
        synchronized(this) {
            val n = ins
            if (n != null) {
                ins = null
                Hub.sensors.sm.unregisterListener(this); Hub.gnss.locationListeners -= onLoc; Hub.release("ins")
                (n.fixed as? Walk)?.let { if (it.scaleSigma < 0.05) prefs(this).edit().putFloat("step", it.scale.toFloat()).apply() }
                runCatching { out?.close() }.onFailure { error.value = tr("Не удалось сохранить: ${it.message}", "Could not save: ${it.message}") }
                if (points.isEmpty()) InsFiles.file(id).delete() else finished.value = id
            } else runCatching { out?.close() }
            out = null; thread?.quitSafely(); thread = null
            wake?.takeIf { it.isHeld }?.release(); _run.value = null
        }
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }
    override fun onDestroy() { finish(); super.onDestroy() }
}

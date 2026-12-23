package de.telemetry

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.*
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

class PointRun(val pointId: Long, val name: String, val startedElapsed: Long, val est: Estimate?, val fixes: List<Fix>,
               /** Результат после каждых 10 замеров: по нему видно, как он устанавливается. */
               val path: List<Pair<Double, Double>>, val moved: Int, val phase: Int)

/** Сохранённые точки. */
object Points {
    private val file get() = File(Hub.ctx.getExternalFilesDir(null) ?: Hub.ctx.filesDir, "points.tsv")
    private val _list = MutableStateFlow<List<GeoPoint>>(emptyList())
    val list: StateFlow<List<GeoPoint>> = _list
    private var loaded = false

    @Synchronized fun load() { if (!loaded) { loaded = true; if (file.exists()) _list.value = PointMath.read(file.readText()) } }
    @Synchronized fun update(f: (List<GeoPoint>) -> List<GeoPoint>) {
        load(); val n = f(_list.value)
        // через временный файл, чтобы сбой посреди записи не стёр все точки
        val tmp = File(file.path + ".tmp"); tmp.writeText(PointMath.write(n)); if (!tmp.renameTo(file)) { file.writeText(PointMath.write(n)); tmp.delete() }
        _list.value = n
    }
    fun change(id: Long, f: (GeoPoint) -> GeoPoint) = update { l -> l.map { if (it.id == id) f(it) else it } }
}

/** Накопление замеров; служба переднего плана, поэтому экран можно погасить. */
class PointService : Service() {
    companion object {
        private val _run = MutableStateFlow<PointRun?>(null)
        val run: StateFlow<PointRun?> = _run
        val error = MutableStateFlow<String?>(null)
        fun start(c: Context, id: Long) { error.value = null; c.startForegroundService(Intent(c, PointService::class.java).putExtra("id", id)) }
        fun stop(c: Context) { c.startService(Intent(c, PointService::class.java).setAction("stop")) }
        private const val CH = "point"
    }

    private var running = false
    private var id = 0L
    private var name = ""
    private var startWall = 0L
    private var startEl = 0L
    private val fixes = ArrayList<Fix>()
    private val path = ArrayList<Pair<Double, Double>>()
    private var moved = 0; private var skip = 5; private var satSum = 0.0
    private var est: Estimate? = null
    private var savedAt = 0L
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") { finish(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        Hub.init(this); Points.load()
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CH, tr("Режим «Точка»", "Point mode"), NotificationManager.IMPORTANCE_LOW))
        try {
            startWall = System.currentTimeMillis(); startEl = SystemClock.elapsedRealtime()
            id = i?.getLongExtra("id", 0) ?: 0
            name = Points.list.value.firstOrNull { it.id == id }?.name ?: throw IllegalStateException(tr("точка не найдена", "point not found"))
            startForeground(2, notification(tr("Жду спутники", "Waiting for satellites")), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            running = true
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "telemetry:point").apply { acquire() }
            Hub.gnss.fullTracking("point", true)
            Hub.acquire("point")
            Hub.gnss.locationListeners += onLoc
            _run.value = PointRun(id, name, startEl, null, emptyList(), emptyList(), 0, 0)
        } catch (e: Exception) {
            Log.e("telemetry", "point", e); error.value = tr("Не удалось начать: ${e.message}", "Could not start: ${e.message}"); finish()
        }
        return START_NOT_STICKY
    }

    private val onLoc: (Location) -> Unit = { l -> synchronized(this) { if (running) add(l) } }

    private fun add(l: Location) {
        if (!l.hasAccuracy() || l.accuracy > 50) return
        // первые секунды после захвата координаты ещё «доплывают»
        if (skip > 0) { skip--; return }
        val g = Hub.gnss.state.value
        if (l.hasSpeed() && l.speed > 1.5) moved++ else {
            fixes += Fix(l.time, l.latitude, l.longitude, l.altitude.takeIf { l.hasAltitude() }, l.accuracy.toDouble(), if (l.hasVerticalAccuracy()) l.verticalAccuracyMeters.toDouble() else null)
            satSum += g.usedCount
        }
        val n = fixes.size
        if (n < 120 || n % 10 == 0) {
            est = PointMath.estimate(fixes)
            if (n % 10 == 0) est?.let { path += it.lat to it.lon }
        }
        _run.value = PointRun(id, name, startEl, est, if (n > 1500) { val st = n / 1000; fixes.filterIndexed { k, _ -> k % st == 0 } } else fixes.toList(), path.toList(), moved, g.clock?.phase ?: 0)
        if (SystemClock.elapsedRealtime() - savedAt > 30_000) {
            save(); est?.let { getSystemService(NotificationManager::class.java).notify(2, notification(tr("Замеров $n · 68 % в пределах ${Fmt.u(it.r68, "м", 1)}", "Measurements: $n · 68% within ${Fmt.u(it.r68, "m", 1)}"))) }
        }
    }

    private fun save() {
        savedAt = SystemClock.elapsedRealtime()
        val e = PointMath.estimate(fixes) ?: return
        val s = Session(startWall, SystemClock.elapsedRealtime() - startEl, e.n, e.used, e.lat, e.lon, e.alt, Hub.gnss.state.value.geoid, e.r68, e.r95, e.altSd, e.hacc, satSum / fixes.size)
        Points.change(id) { p -> p.copy(sessions = p.sessions.filter { it.start != startWall } + s) }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 3, Intent(this, PointService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_stat).setContentTitle(tr("Точка: $name", "Point: $name")).setContentText(text).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setUsesChronometer(true).setShowWhen(true).setWhen(startWall)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, tr("Закончить", "Finish"), stop).build()).build()
    }

    private fun finish() {
        synchronized(this) {
            if (running) {
                running = false
                Hub.gnss.locationListeners -= onLoc
                runCatching { save() }.onFailure { error.value = tr("Не удалось сохранить: ${it.message}", "Could not save: ${it.message}") }
                Hub.gnss.fullTracking("point", false); Hub.release("point")
                wake?.takeIf { it.isHeld }?.release()
                _run.value = null
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() { finish(); super.onDestroy() }
}

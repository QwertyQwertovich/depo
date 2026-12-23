package de.telemetry

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.location.GnssMeasurementsEvent
import android.location.Location
import android.os.*
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.BufferedWriter
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter

data class RecOptions(
    val intervalS: Int = 1, val gps: Boolean = true, val sats: Boolean = true, val cells: Boolean = true, val temps: Boolean = true,
    val sensorHz: Int = 0, val nmea: Boolean = false, val raw: Boolean = false,
) {
    fun save(c: Context) = prefs(c).edit().putInt("interval", intervalS).putBoolean("gps", gps).putBoolean("sats", sats).putBoolean("cells", cells)
        .putBoolean("temps", temps).putInt("hz", sensorHz).putBoolean("nmea", nmea).putBoolean("raw", raw).apply()

    companion object {
        fun prefs(c: Context) = c.getSharedPreferences("rec", Context.MODE_PRIVATE)!!
        fun load(c: Context) = prefs(c).let {
            RecOptions(it.getInt("interval", 1), it.getBoolean("gps", true), it.getBoolean("sats", true), it.getBoolean("cells", true),
                it.getBoolean("temps", true), it.getInt("hz", 0), it.getBoolean("nmea", false), it.getBoolean("raw", false))
        }
    }
}

data class RecStatus(val id: String, val startedAt: Long, val startedElapsed: Long, val rows: Int, val distance: Double, val bytes: Long, val error: String? = null)

/** Запись живёт в службе переднего плана, поэтому продолжается при погашенном экране. */
class RecService : Service() {
    companion object {
        private val _status = MutableStateFlow<RecStatus?>(null)
        val status: StateFlow<RecStatus?> = _status
        val error = MutableStateFlow<String?>(null)
        private const val CH = "rec"

        fun start(c: Context) { error.value = null; c.startForegroundService(Intent(c, RecService::class.java)) }
        /** Метка незаконченной записи: если она есть, а служба не работает, запись прервала система. */
        fun checkInterrupted(c: Context) {
            val p = RecOptions.prefs(c); val id = p.getString("active", null) ?: return
            if (status.value != null) return
            p.edit().remove("active").apply()
            val at = File(File(Records.root, id), "samples.csv").lastModified()
            val t = if (at > 0) Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d.MM HH:mm")) else ""
            error.value = tr("Прошлую запись прервала система $t. Данные до этого момента сохранены.", "The system interrupted the last recording $t. Data up to that moment is saved.").replace("  ", " ")
        }

        fun stop(c: Context) { c.startService(Intent(c, RecService::class.java).setAction("stop")) }
    }

    private lateinit var thread: HandlerThread
    private lateinit var h: Handler
    private var wake: PowerManager.WakeLock? = null
    private lateinit var opt: RecOptions
    private lateinit var dir: File
    private val files = HashMap<String, BufferedWriter>()
    private val trip = Trip()
    private var rows = 0
    private var next = 0L
    private var lastSats = 0L
    private var lastFlush = 0L
    private var running = false

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == "stop") { finish(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        Hub.init(this)
        opt = RecOptions.load(this)
        val gps = opt.gps && Hub.has(android.Manifest.permission.ACCESS_FINE_LOCATION)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CH, tr("Запись", "Recording"), NotificationManager.IMPORTANCE_LOW))
        try {
            startForeground(1, notification(tr("Начинаю…", "Starting…")),
                if (gps || (opt.cells && Hub.has(android.Manifest.permission.ACCESS_FINE_LOCATION))) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            begin()
        } catch (e: Exception) {
            Log.e("telemetry", "start", e); error.value = tr("Не удалось начать запись: ${e.message}", "Could not start recording: ${e.message}"); finish()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        running = true
        val now = System.currentTimeMillis()
        dir = File(Records.root, LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))).apply { mkdirs() }
        started = now; startedEl = SystemClock.elapsedRealtime()
        thread = HandlerThread("rec").apply { start() }; h = Handler(thread.looper)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "telemetry:rec").apply { acquire() }
        if (opt.raw) Hub.gnss.fullTracking("rec", true)
        Hub.acquire("rec")
        write("device.txt", "") {
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\nGNSS: ${Hub.gnss.hardware}\n$opt\n" +
                Hub.sensors.all.joinToString("\n") { tr("${it.stringType}: ${it.name} (${it.vendor}), макс. ${it.maximumRange}, шаг ${it.resolution}", "${it.stringType}: ${it.name} (${it.vendor}), max ${it.maximumRange}, step ${it.resolution}") }
        }
        if (opt.gps) Hub.gnss.locationListeners += onLoc
        if (opt.nmea || opt.raw) Hub.gnss.sinks += sink
        if (opt.sensorHz > 0) for (s in Hub.sensors.streaming())
            Hub.sensors.sm.registerListener(sensorListener, s, 1_000_000 / opt.sensorHz, h)
        _status.value = RecStatus(dir.name, started, startedEl, 0, 0.0, 0)
        RecOptions.prefs(this).edit().putString("active", dir.name).apply()
        next = SystemClock.uptimeMillis()
        h.post(tick)
    }

    private var started = 0L
    private var startedEl = 0L

    private val onLoc: (Location) -> Unit = { l ->
        trip.add(l.elapsedRealtimeNanos / 1_000_000, l.latitude, l.longitude, if (l.hasSpeed()) l.speed.toDouble() else 0.0,
            l.altitude.takeIf { l.hasAltitude() }, if (l.hasAccuracy()) l.accuracy.toDouble() else 99.0)
    }

    private inline fun write(name: String, header: String, line: () -> String) {
        val w = files.getOrPut(name) { File(dir, name).bufferedWriter().also { if (header.isNotEmpty()) it.append(header).append('\n') } }
        w.append(line()).append('\n')
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            next = maxOf(next + opt.intervalS * 1000L, SystemClock.uptimeMillis() + 50)
            h.postAtTime(this, next)
            try { sample() } catch (e: Exception) {
                Log.e("telemetry", "sample", e); error.value = tr("Запись остановлена: ${e.message}", "Recording stopped: ${e.message}")
                Handler(Looper.getMainLooper()).post { finish() }
            }
        }
    }

    private fun sample() {
        val t = System.currentTimeMillis()
        val g = Hub.gnss.state.value; val c = Hub.cells.state.value; val d = Hub.device.state.value
        val snap = Snap(g, g.location.takeIf { opt.gps && (g.ageMs() ?: 99999) < 2500 }, c, d, Hub.sensors)
        write("samples.csv", "time_ms,time_utc," + COLUMNS.joinToString(",") { it.id }) {
            "$t,${Instant.ofEpochMilli(t)}," + COLUMNS.joinToString(",") { Csv.cell(it.get(snap), it.digits) }
        }
        rows++
        if (opt.gps && opt.sats && g.satsAt != lastSats) {
            lastSats = g.satsAt
            for (s in g.sats) write("satellites.csv", "time_ms,system,svid,band,carrier_mhz,elevation,azimuth,cn0_dbhz,baseband_cn0_dbhz,used,ephemeris,almanac,range_rate_ms") {
                "$t,${s.label.take(1)},${s.svid},${s.band},${Csv.cell(s.carrierMhz, 3)},${s.elevation},${s.azimuth},${s.cn0},${Csv.cell(s.basebandCn0, 1)},${s.used},${s.ephemeris},${s.almanac},${Csv.cell(s.doppler, 3)}"
            }
        }
        if (opt.cells) for (sim in c.sims) for (x in sim.cells) write("cells.csv", "time_ms,sim,tech,serving,secondary,mcc,mnc,area,cell_id,pci,channel,band,mhz,bandwidth_khz,dbm,rsrq,rssi,sinr,cqi,ta") {
            listOf(t, sim.slot + 1, x.tech, x.serving, x.secondary, x.mcc, x.mnc, x.area, x.id, x.pci, x.channel, x.band, x.mhz, x.bandwidthKhz,
                x.dbm, x.rsrq, x.rssi, x.sinr, x.cqi, x.ta).joinToString(",") { Csv.cell(it, 1) }
        }
        if (opt.temps && d.temps.isNotEmpty()) write("temperatures.csv", "time_ms,values") {
            "$t," + d.temps.joinToString(";") { "${it.name}=${Csv.cell(it.c, 1)}" }
        }
        val el = SystemClock.elapsedRealtime()
        if (el - lastFlush > 5000) {
            lastFlush = el
            files.values.forEach { it.flush() }
            val bytes = Record(dir).sizeBytes
            _status.value = RecStatus(dir.name, started, startedEl, rows, trip.distance, bytes)
            getSystemService(NotificationManager::class.java).notify(1, notification("${Fmt.dist(trip.distance)} · ${Fmt.bytes(bytes)}"))
        } else _status.value = _status.value?.copy(rows = rows, distance = trip.distance)
    }

    private val sensorListener = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            if (!running) return
            val t = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1_000_000
            runCatching {
                write("sensors.csv", "time_ms,sensor,values") { "$t,${Csv.cell(e.sensor.name.trim())}," + e.values.joinToString(";") }
            }
        }
    }

    private val sink = object : Gnss.RawSink {
        override fun nmea(line: String, at: Long) { if (opt.nmea) h.post { if (running) write("nmea.txt", "") { line.trim() } } }
        override fun raw(e: GnssMeasurementsEvent) {
            if (opt.raw) h.post {
                if (!running) return@post
                val c = e.clock
                for (m in e.measurements) write("gnss_raw.csv", "TimeNanos,FullBiasNanos,BiasNanos,BiasUncertaintyNanos,DriftNanosPerSecond,HardwareClockDiscontinuityCount,Svid,ConstellationType,State,ReceivedSvTimeNanos,ReceivedSvTimeUncertaintyNanos,TimeOffsetNanos,Cn0DbHz,PseudorangeRateMetersPerSecond,PseudorangeRateUncertaintyMetersPerSecond,AccumulatedDeltaRangeState,AccumulatedDeltaRangeMeters,AccumulatedDeltaRangeUncertaintyMeters,CarrierFrequencyHz,MultipathIndicator,CodeType") {
                    listOf(c.timeNanos, if (c.hasFullBiasNanos()) c.fullBiasNanos else null, if (c.hasBiasNanos()) c.biasNanos else null,
                        if (c.hasBiasUncertaintyNanos()) c.biasUncertaintyNanos else null, if (c.hasDriftNanosPerSecond()) c.driftNanosPerSecond else null,
                        c.hardwareClockDiscontinuityCount, m.svid, m.constellationType, m.state, m.receivedSvTimeNanos, m.receivedSvTimeUncertaintyNanos,
                        m.timeOffsetNanos, m.cn0DbHz, m.pseudorangeRateMetersPerSecond, m.pseudorangeRateUncertaintyMetersPerSecond,
                        m.accumulatedDeltaRangeState, m.accumulatedDeltaRangeMeters, m.accumulatedDeltaRangeUncertaintyMeters,
                        if (m.hasCarrierFrequencyHz()) m.carrierFrequencyHz else null, m.multipathIndicator, if (m.hasCodeType()) m.codeType else null)
                        .joinToString(",") { Csv.cell(it, 6) }
                }
            }
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, RecService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_stat).setContentTitle(tr("Идёт запись", "Recording in progress")).setContentText(text)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setUsesChronometer(true)
            .setWhen(if (started > 0) started else System.currentTimeMillis()).setShowWhen(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, tr("Остановить", "Stop"), stop).build()).build()
    }

    private fun finish() {
        if (running) {
            running = false
            Hub.gnss.locationListeners -= onLoc; Hub.gnss.sinks -= sink
            Hub.sensors.sm.unregisterListener(sensorListener)
            val done = java.util.concurrent.CountDownLatch(1)
            h.post { files.values.forEach { w -> runCatching { w.close() } }; files.clear(); done.countDown() }
            done.await(3, java.util.concurrent.TimeUnit.SECONDS)
            thread.quitSafely()
            wake?.takeIf { it.isHeld }?.release()
            Hub.gnss.fullTracking("rec", false); Hub.release("rec")
            RecOptions.prefs(this).edit().remove("active").apply()
            _status.value = null
        }
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() { finish(); super.onDestroy() }
}

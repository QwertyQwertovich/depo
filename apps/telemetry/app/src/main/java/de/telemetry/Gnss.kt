package de.telemetry

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.location.*
import android.os.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArraySet

data class Sat(
    val constellation: Int, val svid: Int, val elevation: Float, val azimuth: Float, val cn0: Float,
    val basebandCn0: Float?, val carrierMhz: Double?, val used: Boolean, val ephemeris: Boolean, val almanac: Boolean,
    val doppler: Double? = null, val multipath: Boolean = false,
) {
    val system get() = SYSTEMS[constellation] ?: "?"
    val label get() = (PREFIX[constellation] ?: "?") + svid.toString().padStart(2, '0')
    val band get() = carrierMhz?.let { bandName(constellation, it) } ?: ""

    companion object {
        val SYSTEMS = mapOf(1 to "GPS", 2 to "SBAS", 3 to tr("ГЛОНАСС", "GLONASS"), 4 to "QZSS", 5 to "BeiDou", 6 to "Galileo", 7 to "NavIC")
        val PREFIX = mapOf(1 to "G", 2 to "S", 3 to "R", 4 to "J", 5 to "C", 6 to "E", 7 to "I")
        fun bandName(c: Int, mhz: Double) = when {
            c == 3 && mhz > 1590 -> "G1"
            c == 3 && mhz in 1237.0..1255.0 -> "G2"
            c == 5 && mhz in 1560.0..1562.5 -> "B1I"
            c == 5 && mhz in 1575.0..1576.0 -> "B1C"
            c == 5 && mhz in 1176.0..1177.0 -> "B2a"
            c == 5 && mhz in 1206.0..1208.5 -> "B2I"
            c == 5 && mhz in 1267.0..1270.0 -> "B3I"
            c == 6 && mhz in 1575.0..1576.0 -> "E1"
            c == 6 && mhz in 1176.0..1177.0 -> "E5a"
            c == 6 && mhz in 1206.0..1208.5 -> "E5b"
            mhz in 1575.0..1576.0 -> "L1"
            mhz in 1227.0..1228.5 -> "L2"
            mhz in 1176.0..1177.0 -> "L5"
            else -> "%.0f".format(mhz)
        }
    }
}

data class RawClock(
    val biasUncertaintyNs: Double?, val driftNsPerS: Double?, val leapSecond: Int?, val hwDiscontinuity: Int,
    val measurements: Int, val agc: Map<String, Double>, val fullTracking: Boolean?,
    /** Сигналов, у которых фаза несущей отслеживается без срывов. */
    val phase: Int = 0,
)

data class GnssState(
    val enabled: Boolean = true,
    val location: Location? = null,
    val sats: List<Sat> = emptyList(),
    val satsAt: Long = 0,
    val pdop: Double? = null, val hdop: Double? = null, val vdop: Double? = null,
    val msl: Double? = null, val geoid: Double? = null, val quality: Int? = null,
    val clock: RawClock? = null, val ttffMs: Int? = null, val declination: Double? = null,
    val verticalSpeed: Double? = null,
) {
    /** Возраст последнего определения места, мс. */
    fun ageMs(): Long? = location?.let { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000 }
    val fresh get() = (ageMs() ?: Long.MAX_VALUE) < 5000
    val used get() = sats.filter { it.used }
    /** Спутники, чей сигнал действительно принимается, без повторов по частотам. */
    val visibleCount get() = sats.filter { it.cn0 > 0 }.distinctBy { it.constellation to it.svid }.size
    /** Все спутники над горизонтом, включая известные только по расчёту орбит. */
    val skyCount get() = sats.distinctBy { it.constellation to it.svid }.size
    val usedCount get() = used.distinctBy { it.constellation to it.svid }.size
    val avgCn0 get() = used.map { it.cn0 }.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average()
}

data class TrailPoint(val lat: Double, val lon: Double, val speed: Float, val dbm: Int?, val breakBefore: Boolean)

/** Приём GNSS. Всё считается на потоке [handler]. */
@SuppressLint("MissingPermission")
class Gnss(private val ctx: Context, private val handler: Handler) {
    interface RawSink { fun nmea(line: String, at: Long); fun raw(e: GnssMeasurementsEvent) }

    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val _state = MutableStateFlow(GnssState())
    val state: StateFlow<GnssState> = _state
    val sinks = CopyOnWriteArraySet<RawSink>()
    val locationListeners = CopyOnWriteArraySet<(Location) -> Unit>()
    @Volatile var trip = Trip()
    @Volatile var trail: List<TrailPoint> = emptyList(); private set

    /** Время GNSS (UTC) минус монотонные часы, нс; из сырых измерений точнее, чем из координат. */
    @Volatile var utcOffsetNs: Long? = null; private set
    @Volatile var utcFromRaw = false; private set
    private var rawTimeAt = 0L
    private val nmea = Nmea()
    private var doppler = HashMap<Triple<Int, Int, String>, Pair<Double, Boolean>>()
    private var running = false
    private var prevAlt: Pair<Long, Double>? = null
    private var vs: Double? = null

    val hardware: String get() = listOfNotNull(lm.gnssHardwareModelName, lm.gnssYearOfHardware.takeIf { it > 0 }?.toString()).joinToString(", ").ifEmpty { "—" }
    val capabilities: List<Pair<String, Boolean>> get() = lm.gnssCapabilities.let {
        listOf(tr("Сырые измерения", "Raw measurements") to it.hasMeasurements(), tr("Навигационные сообщения", "Navigation messages") to it.hasNavigationMessages(),
            tr("Антенные поправки", "Antenna corrections") to it.hasAntennaInfo())
    }

    fun nowUtcMs(): Long? = utcOffsetNs?.let { (SystemClock.elapsedRealtimeNanos() + it) / 1_000_000 }
    /** На сколько часы телефона спешат относительно GNSS, мс. */
    fun systemClockErrorMs(): Double? = utcOffsetNs?.let {
        // часы телефона с точностью до мкс
        val i = java.time.Instant.now(); val e = SystemClock.elapsedRealtimeNanos()
        ((i.epochSecond * 1_000_000_000L + i.nano) - (e + it)) / 1e6
    }

    /** Примерное место от сети или прошлых запусков: только для Солнца и начального вида карты, в запись не идёт. */
    @Volatile var approx: Location? = null; private set
    private fun findApprox() {
        approx = lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (LocationManager.NETWORK_PROVIDER in lm.allProviders) runCatching {
            lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, { handler.post(it) }) { l -> if (l != null) approx = l } }
    }

    private val locListener = object : LocationListener {
        override fun onLocationChanged(l: Location) = onLocation(l)
        override fun onProviderEnabled(p: String) { _state.value = _state.value.copy(enabled = true) }
        override fun onProviderDisabled(p: String) { _state.value = _state.value.copy(enabled = false) }
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    }

    private fun onLocation(l: Location) {
        val ms = l.elapsedRealtimeNanos / 1_000_000
        if (!utcFromRaw || ms - rawTimeAt > 60_000) { utcOffsetNs = l.time * 1_000_000 - l.elapsedRealtimeNanos; utcFromRaw = false }
        if (l.hasAltitude()) {
            prevAlt?.let { (t, a) ->
                val dt = (ms - t) / 1000.0
                if (dt in 0.2..5.0) { val v = (l.altitude - a) / dt; vs = (vs ?: v) * 0.8 + v * 0.2 } else vs = null
            }
            prevAlt = ms to l.altitude
        }
        trip.add(ms, l.latitude, l.longitude, if (l.hasSpeed()) l.speed.toDouble() else 0.0,
            l.altitude.takeIf { l.hasAltitude() }, if (l.hasAccuracy()) l.accuracy.toDouble() else 99.0)
        val decl = GeomagneticField(l.latitude.toFloat(), l.longitude.toFloat(), l.altitude.toFloat(), l.time).declination.toDouble()
        val prev = _state.value.location
        if (!l.hasAccuracy() || l.accuracy < 60) {
            val gap = prev == null || l.elapsedRealtimeNanos - prev.elapsedRealtimeNanos > 30_000_000_000L
            val last = trail.lastOrNull()
            if (last == null || gap || Geo.distance(last.lat, last.lon, l.latitude, l.longitude) > 3) {
                val t = trail + TrailPoint(l.latitude, l.longitude, l.speed, Hub.cells.state.value.mainDbm, gap)
                trail = if (t.size > 6000) t.drop(1000) else t
            }
        }
        _state.value = _state.value.copy(enabled = true, location = l, declination = decl, verticalSpeed = vs,
            pdop = nmea.pdop, hdop = nmea.hdop, vdop = nmea.vdop, msl = nmea.msl, geoid = nmea.geoid, quality = nmea.quality)
        locationListeners.forEach { it(l) }
    }

    private val status = object : GnssStatus.Callback() {
        override fun onFirstFix(ttff: Int) { _state.value = _state.value.copy(ttffMs = ttff) }
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            val list = List(s.satelliteCount) { i ->
                val c = s.getConstellationType(i); val id = s.getSvid(i)
                val f = if (s.hasCarrierFrequencyHz(i)) s.getCarrierFrequencyHz(i) / 1e6 else null
                val d = doppler[Triple(c, id, f?.let { Sat.bandName(c, it) } ?: "")]
                Sat(c, id, s.getElevationDegrees(i), s.getAzimuthDegrees(i), s.getCn0DbHz(i),
                    if (s.hasBasebandCn0DbHz(i)) s.getBasebandCn0DbHz(i) else null, f,
                    // чип Qualcomm помечает «в решении» и спутники без сигнала
                    s.usedInFix(i) && s.getCn0DbHz(i) > 0,
                    s.hasEphemerisData(i), s.hasAlmanacData(i), d?.first, d?.second ?: false)
            }.sortedWith(compareBy({ it.constellation }, { it.svid }, { it.band }))
            _state.value = _state.value.copy(sats = list, satsAt = SystemClock.elapsedRealtime(),
                pdop = nmea.pdop, hdop = nmea.hdop, vdop = nmea.vdop)
        }
    }

    private val nmeaListener = OnNmeaMessageListener { m, t -> nmea.feed(m); sinks.forEach { it.nmea(m, t) } }

    private val measurements = object : GnssMeasurementsEvent.Callback() {
        override fun onGnssMeasurementsReceived(e: GnssMeasurementsEvent) {
            val c = e.clock
            if (c.hasFullBiasNanos() && c.hasElapsedRealtimeNanos() && (!c.hasBiasUncertaintyNanos() || c.biasUncertaintyNanos < 1e6)) {
                val leap = if (c.hasLeapSecond()) c.leapSecond else 18
                val gps = c.timeNanos - c.fullBiasNanos - (if (c.hasBiasNanos()) c.biasNanos.toLong() else 0L)
                utcOffsetNs = gps + 315_964_800_000_000_000L - leap * 1_000_000_000L - c.elapsedRealtimeNanos
                utcFromRaw = true; rawTimeAt = SystemClock.elapsedRealtime()
            }
            val dop = HashMap<Triple<Int, Int, String>, Pair<Double, Boolean>>()
            val agc = sortedMapOf<String, Double>()
            val phase = e.measurements.count { m -> val a = m.accumulatedDeltaRangeState
                a and GnssMeasurement.ADR_STATE_VALID != 0 && a and (GnssMeasurement.ADR_STATE_RESET or GnssMeasurement.ADR_STATE_CYCLE_SLIP) == 0 }
            for (m in e.measurements) {
                val band = if (m.hasCarrierFrequencyHz()) Sat.bandName(m.constellationType, m.carrierFrequencyHz / 1e6) else ""
                dop[Triple(m.constellationType, m.svid, band)] =
                    m.pseudorangeRateMetersPerSecond to (m.multipathIndicator == GnssMeasurement.MULTIPATH_INDICATOR_DETECTED)
                @Suppress("DEPRECATION")
                if (m.hasAutomaticGainControlLevelDb()) agc["${Sat.SYSTEMS[m.constellationType]} $band"] = m.automaticGainControlLevelDb
            }
            if (Build.VERSION.SDK_INT >= 33) for (g in e.gnssAutomaticGainControls)
                agc["${Sat.SYSTEMS[g.constellationType]} ${Sat.bandName(g.constellationType, g.carrierFrequencyHz / 1e6)}"] = g.levelDb
            doppler = dop
            _state.value = _state.value.copy(clock = RawClock(
                if (c.hasBiasUncertaintyNanos()) c.biasUncertaintyNanos else null,
                if (c.hasDriftNanosPerSecond()) c.driftNanosPerSecond else null,
                if (c.hasLeapSecond()) c.leapSecond else null, c.hardwareClockDiscontinuityCount, e.measurements.size, agc,
                if (Build.VERSION.SDK_INT >= 34 && e.hasIsFullTracking()) e.isFullTracking else null, phase))
            sinks.forEach { it.raw(e) }
        }
    }

    fun start() {
        if (running || !Hub.has(android.Manifest.permission.ACCESS_FINE_LOCATION)) return
        running = true
        _state.value = _state.value.copy(enabled = lm.isProviderEnabled(LocationManager.GPS_PROVIDER))
        lm.registerGnssStatusCallback(status, handler)
        lm.addNmeaListener(nmeaListener, handler)
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, handler.looper)
        findApprox()
        measure()
    }

    private val full = HashSet<String>()
    private fun measure() = runCatching {
        lm.registerGnssMeasurementsCallback(GnssMeasurementRequest.Builder().setFullTracking(synchronized(full) { full.isNotEmpty() }).build(), { handler.post(it) }, measurements)
    }

    /** Непрерывное слежение: приёмник не экономит батарею и не рвёт фазу. */
    fun fullTracking(who: String, on: Boolean) {
        val changed = synchronized(full) { val was = full.isNotEmpty(); if (on) full += who else full -= who; was != full.isNotEmpty() }
        if (changed && running) { lm.unregisterGnssMeasurementsCallback(measurements); measure() }
    }

    fun stop() {
        if (!running) return
        running = false
        lm.removeUpdates(locListener); lm.unregisterGnssStatusCallback(status)
        lm.removeNmeaListener(nmeaListener); lm.unregisterGnssMeasurementsCallback(measurements)
    }

    fun resetTrip() { trip = Trip() }
    fun clearTrail() { trail = emptyList() }
}

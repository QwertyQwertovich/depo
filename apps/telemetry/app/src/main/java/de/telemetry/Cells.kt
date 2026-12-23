package de.telemetry

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.net.TrafficStats
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.telephony.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executor

data class Cell(
    val tech: String, val serving: Boolean, val secondary: Boolean, val mcc: String?, val mnc: String?,
    val area: Int?, val id: Long?, val pci: Int?, val channel: Int?, val band: String?, val mhz: Double?, val bandwidthKhz: Int?,
    /** Основной уровень: RSRP, RSCP или RSSI. */
    val dbm: Int?, val rsrq: Int?, val rssi: Int?, val sinr: Int?, val cqi: Int?, val ta: Int?, val level: Int,
    val extra: List<Pair<String, String>> = emptyList(),
) {
    val levelName get() = when (tech) { "GSM" -> "RSSI"; "UMTS" -> "RSCP"; "5G" -> "SS-RSRP"; else -> "RSRP" }
    val siteName get() = when (tech) { "LTE" -> "eNB"; "5G" -> "gNB"; else -> tr("Сайт", "Site") }
    val site: Long? get() = id?.let { if (tech == "LTE") it shr 8 else null }
    val sector: Long? get() = id?.let { if (tech == "LTE") it and 255 else null }
    val distanceM: Double? get() = ta?.let { when (tech) { "LTE" -> it * 78.12; "GSM" -> it * 553.5; else -> null } }
}

data class Sim(
    val slot: Int, val subId: Int, val carrier: String, val operator: String, val netType: String, val override: String?,
    val roaming: Boolean, val state: String, val bandwidths: List<Int>, val duplex: String?, val dataSim: Boolean,
    val cells: List<Cell>, val nrSignal: Cell?, val cellsAgeMs: Long?,
) { val main get() = cells.firstOrNull { it.serving } }

data class WifiNet(val ssid: String, val bssid: String, val rssi: Int, val mhz: Int, val width: String, val standard: String, val security: String)
data class WifiInfo(val ssid: String, val bssid: String?, val rssi: Int, val mhz: Int, val rx: Int, val tx: Int, val maxRx: Int, val maxTx: Int, val standard: String)

data class CellState(
    val sims: List<Sim> = emptyList(), val wifi: WifiInfo? = null, val scan: List<WifiNet> = emptyList(), val wifiOn: Boolean = false,
    val rxBps: Double = 0.0, val txBps: Double = 0.0, val mobileRxBps: Double = 0.0, val mobileTxBps: Double = 0.0,
    val airplane: Boolean = false,
) {
    val mainSim get() = sims.firstOrNull { it.dataSim } ?: sims.firstOrNull()
    val mainDbm get() = mainSim?.main?.dbm
}

@SuppressLint("MissingPermission")
class Cells(private val ctx: Context, private val exec: Executor) {
    private val tmBase = ctx.getSystemService(TelephonyManager::class.java)
    private val sm = ctx.getSystemService(SubscriptionManager::class.java)
    private val wm = ctx.getSystemService(WifiManager::class.java)
    private val _state = MutableStateFlow(CellState())
    val state: StateFlow<CellState> = _state

    private inner class Slot(val slot: Int, val subId: Int, val tm: TelephonyManager) {
        @Volatile var display: TelephonyDisplayInfo? = null
        @Volatile var cells: List<CellInfo> = emptyList()
        @Volatile var cellsAt = 0L
        inner class Cb : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
            override fun onDisplayInfoChanged(d: TelephonyDisplayInfo) { display = d }
        }
        val cb = Cb()
        fun request() = runCatching {
            tm.requestCellInfoUpdate(exec, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(l: MutableList<CellInfo>) { cells = l; cellsAt = SystemClock.elapsedRealtime() }
            })
        }
    }

    private var slots = listOf<Slot>()
    private var last: LongArray? = null
    private var lastScan = 0L
    @Volatile var wifiScanWanted = false

    fun stop() { slots.forEach { runCatching { it.tm.unregisterTelephonyCallback(it.cb) } }; slots = emptyList(); last = null }

    private fun syncSlots() {
        if (!Hub.has(Manifest.permission.READ_PHONE_STATE) || !Hub.has(Manifest.permission.ACCESS_FINE_LOCATION)) return
        val subs = runCatching { sm.activeSubscriptionInfoList }.getOrNull().orEmpty()
        if (subs.map { it.subscriptionId } != slots.map { it.subId }) {
            stop()
            slots = subs.map { s ->
                Slot(s.simSlotIndex, s.subscriptionId, tmBase.createForSubscriptionId(s.subscriptionId))
                    .also { runCatching { it.tm.registerTelephonyCallback(exec, it.cb) } }
            }
        }
    }

    /** Вызывается примерно раз в секунду с рабочего потока. */
    fun poll() {
        syncSlots()
        val dataSub = SubscriptionManager.getActiveDataSubscriptionId()
        val sims = slots.map { s ->
            s.request()
            val ss = runCatching { s.tm.serviceState }.getOrNull()
            val sig = runCatching { s.tm.signalStrength }.getOrNull()
            Sim(s.slot, s.subId, s.tm.networkOperatorName.orEmpty().ifEmpty { s.tm.simOperatorName.orEmpty() }, s.tm.networkOperator.orEmpty(),
                netName(runCatching { s.tm.dataNetworkType }.getOrDefault(0)), s.display?.let { overrideName(it.overrideNetworkType) },
                s.tm.isNetworkRoaming, when (ss?.state) { 0 -> tr("В сети", "In service"); 1 -> tr("Нет сети", "No service"); 2 -> tr("Только экстренные", "Emergency only"); 3 -> tr("Радио выключено", "Radio off"); else -> "—" },
                ss?.cellBandwidths?.filter { it in 1..400000 }.orEmpty(),
                when (ss?.duplexMode) { 1 -> "FDD"; 2 -> "TDD"; else -> null }, s.subId == dataSub,
                s.cells.mapNotNull(::convert).sortedWith(compareBy({ !it.serving }, { !it.secondary }, { -(it.dbm ?: -999) })),
                sig?.cellSignalStrengths?.filterIsInstance<CellSignalStrengthNr>()?.firstOrNull { ok(it.ssRsrp) != null }?.let {
                    Cell("5G", false, true, null, null, null, null, null, null, null, null, null, ok(it.ssRsrp), ok(it.ssRsrq), null, ok(it.ssSinr), null, null, it.level)
                }, if (s.cellsAt == 0L) null else SystemClock.elapsedRealtime() - s.cellsAt)
        }
        val t = longArrayOf(SystemClock.elapsedRealtime(), TrafficStats.getTotalRxBytes(), TrafficStats.getTotalTxBytes(),
            TrafficStats.getMobileRxBytes(), TrafficStats.getMobileTxBytes())
        val p = last; last = t
        fun rate(i: Int) = if (p == null || t[0] <= p[0]) 0.0 else maxOf(0L, t[i] - p[i]) * 8000.0 / (t[0] - p[0])
        if (wifiScanWanted && SystemClock.elapsedRealtime() - lastScan > 31_000) {
            lastScan = SystemClock.elapsedRealtime()
            @Suppress("DEPRECATION") runCatching { wm.startScan() }
        }
        @Suppress("DEPRECATION") val w = runCatching { wm.connectionInfo }.getOrNull()?.takeIf { it.networkId != -1 && it.rssi > -127 }
        _state.value = CellState(sims,
            w?.let { WifiInfo(it.ssid.orEmpty().trim('"').replace("<unknown ssid>", "Wi-Fi"), it.bssid, it.rssi, it.frequency, it.rxLinkSpeedMbps,
                it.txLinkSpeedMbps, it.maxSupportedRxLinkSpeedMbps, it.maxSupportedTxLinkSpeedMbps, wifiStd(it.wifiStandard)) },
            if (wifiScanWanted) scan() else _state.value.scan, wm.isWifiEnabled, rate(1), rate(2), rate(3), rate(4),
            android.provider.Settings.Global.getInt(ctx.contentResolver, "airplane_mode_on", 0) == 1)
    }

    private fun scan(): List<WifiNet> = runCatching { wm.scanResults }.getOrNull().orEmpty().map {
        @Suppress("DEPRECATION")
        WifiNet(it.SSID.orEmpty().ifEmpty { tr("(скрытая)", "(hidden)") }, it.BSSID.orEmpty(), it.level, it.frequency, when (it.channelWidth) {
            ScanResult.CHANNEL_WIDTH_20MHZ -> "20"; ScanResult.CHANNEL_WIDTH_40MHZ -> "40"; ScanResult.CHANNEL_WIDTH_80MHZ -> "80"
            ScanResult.CHANNEL_WIDTH_160MHZ -> "160"; ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> "80+80"; else -> "320"
        }, wifiStd(it.wifiStandard), it.capabilities.let { c -> when { "SAE" in c -> "WPA3"; "WPA2" in c || "RSN" in c -> "WPA2"; "WPA" in c -> "WPA"; "WEP" in c -> "WEP"; else -> tr("открыта", "open") } })
    }.sortedByDescending { it.rssi }

    companion object {
        fun ok(v: Int): Int? = v.takeIf { it != Int.MAX_VALUE }
        private fun ok(v: Long): Long? = v.takeIf { it != Long.MAX_VALUE }

        fun wifiStd(s: Int) = when (s) { 1 -> "a/b/g"; 4 -> "Wi-Fi 4 (n)"; 5 -> "Wi-Fi 5 (ac)"; 6 -> "Wi-Fi 6 (ax)"; 7 -> "WiGig"; 8 -> "Wi-Fi 7 (be)"; else -> "—" }

        fun netName(t: Int) = when (t) {
            0 -> "—"; 1 -> "GPRS"; 2 -> "EDGE"; 3 -> "UMTS"; 8 -> "HSDPA"; 9 -> "HSUPA"; 10 -> "HSPA"; 15 -> "HSPA+"; 13 -> "LTE"; 16 -> "GSM"
            17 -> "TD-SCDMA"; 18 -> "Wi-Fi (IWLAN)"; 20 -> "5G SA"; else -> tr("тип $t", "type $t")
        }

        fun overrideName(t: Int): String? = when (t) { 1 -> "LTE+ (CA)"; 2 -> "LTE Pro"; 3 -> "5G NSA"; 4 -> "5G NSA mmWave"; 5 -> "5G+"; else -> null }

        fun convert(i: CellInfo): Cell? {
            val reg = i.isRegistered; val sec = i.cellConnectionStatus == CellInfo.CONNECTION_SECONDARY_SERVING
            return when (i) {
                is CellInfoLte -> { val c = i.cellIdentity; val s = i.cellSignalStrength; val n = ok(c.earfcn)
                    val ch = n?.let(Radio::lte)
                    Cell("LTE", reg, sec, c.mccString, c.mncString, ok(c.tac), ok(c.ci)?.toLong(), ok(c.pci), n,
                        c.bands.firstOrNull()?.let { "B$it" } ?: ch?.band, ch?.mhz, ok(c.bandwidth), ok(s.rsrp), ok(s.rsrq), ok(s.rssi), ok(s.rssnr), ok(s.cqi), ok(s.timingAdvance), s.level) }
                is CellInfoNr -> { val c = i.cellIdentity as CellIdentityNr; val s = i.cellSignalStrength as CellSignalStrengthNr
                    val n = ok(c.nrarfcn)?.takeIf { it > 0 }; val ch = n?.let { Radio.nr(it, c.bands.firstOrNull()) }
                    Cell("5G", reg, sec, c.mccString, c.mncString, ok(c.tac), ok(c.nci), ok(c.pci), n, ch?.band, ch?.mhz, null,
                        ok(s.ssRsrp), ok(s.ssRsrq), null, ok(s.ssSinr), null,
                        if (Build.VERSION.SDK_INT >= 34) ok(s.timingAdvanceMicros) else null, s.level,
                        listOfNotNull(ok(s.csiRsrp)?.let { "CSI-RSRP" to tr("$it дБм", "$it dBm") }, ok(s.csiRsrq)?.let { "CSI-RSRQ" to tr("$it дБ", "$it dB") }, ok(s.csiSinr)?.let { "CSI-SINR" to tr("$it дБ", "$it dB") })) }
                is CellInfoWcdma -> { val c = i.cellIdentity; val s = i.cellSignalStrength; val n = ok(c.uarfcn); val ch = n?.let(Radio::umts)
                    Cell("UMTS", reg, sec, c.mccString, c.mncString, ok(c.lac), ok(c.cid)?.toLong(), ok(c.psc), n, ch?.band, ch?.mhz, 5000,
                        ok(s.dbm), null, null, null, null, null, s.level, listOfNotNull(ok(s.ecNo)?.let { "Ec/No" to tr("$it дБ", "$it dB") })) }
                is CellInfoGsm -> { val c = i.cellIdentity; val s = i.cellSignalStrength; val n = ok(c.arfcn); val ch = n?.let(Radio::gsm)
                    Cell("GSM", reg, sec, c.mccString, c.mncString, ok(c.lac), ok(c.cid)?.toLong(), ok(c.bsic), n, ch?.band, ch?.mhz, 200,
                        ok(s.dbm), null, ok(s.rssi), null, null, ok(s.timingAdvance), s.level, listOfNotNull(ok(s.bitErrorRate)?.takeIf { it != 99 }?.let { "BER" to "$it" })) }
                else -> null
            }
        }
    }
}

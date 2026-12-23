package de.telemetry

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable fun CellScreen(needPermission: @Composable () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val c by Hub.cells.state.collectAsState()
    Column {
        Tabs(listOf(tr("Мобильная сеть", "Mobile network"), "Wi-Fi"), tab) { tab = it }
        needPermission()
        if (tab == 0) MobilePage(c) else WifiPage(c)
    }
}

private fun sinrWord(v: Int) = when { v >= 20 -> tr("отлично", "excellent"); v >= 13 -> tr("хорошо", "good"); v >= 0 -> tr("средне", "fair"); else -> tr("плохо", "poor") }

@Composable private fun MobilePage(c: CellState) = Page {
    if (c.airplane) Block { Note(tr("Включён режим полёта.", "Airplane mode is on.")) }
    if (c.sims.isEmpty()) Block { Note(if (Hub.has(android.Manifest.permission.READ_PHONE_STATE)) tr("Активных SIM-карт не видно.", "No active SIM cards found.") else tr("Нет доступа к состоянию телефона.", "No access to the phone state.")) }
    for (s in c.sims) {
        Block("SIM ${s.slot + 1}: ${s.carrier.ifEmpty { "—" }}", if (s.dataSim) tr("интернет", "internet") else null) {
            val m = s.main
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m?.dbm?.let { Fmt.u(it, tr("дБм", "dBm")) } ?: s.state, fontSize = 38.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold, style = NUM, color = m?.dbm?.let { dbmColor(it, m.tech) } ?: pal.sub)
                    Text(listOfNotNull(m?.levelName, tr("уровень ${m?.level ?: 0} из 4", "level ${m?.level ?: 0} of 4")).joinToString(", "), color = pal.sub, fontSize = 13.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(s.override ?: s.netType, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    if (m?.band != null) Text(tr("${m.band} · ${Fmt.u(m.mhz, "МГц", 1)}", "${m.band} · ${Fmt.u(m.mhz, "MHz", 1)}"), color = pal.sub, fontSize = 13.sp)
                }
            }
            if (m != null) CellParams(m, s)
            s.nrSignal?.takeIf { m?.tech != "5G" }?.let { n -> Params(listOf("5G SS-RSRP" to Fmt.u(n.dbm, tr("дБм", "dBm")), "5G SS-RSRQ" to Fmt.u(n.rsrq, tr("дБ", "dB")), "5G SS-SINR" to Fmt.u(n.sinr, tr("дБ", "dB"))), 3) }
            Params(listOf(tr("Состояние", "Status") to s.state, tr("Роуминг", "Roaming") to if (s.roaming) tr("Да", "Yes") else tr("Нет", "No"), tr("Код сети", "Network code") to s.operator.takeIf { it.length >= 5 }?.let { it.take(3) + "-" + it.drop(3) },
                tr("Дуплекс", "Duplex") to s.duplex, tr("Полосы несущих", "Carrier bandwidths") to s.bandwidths.takeIf { it.isNotEmpty() }?.joinToString(" + ") { Fmt.n(it / 1000.0, if (it % 1000 == 0) 0 else 1) }?.plus(tr(" МГц", " MHz"))))
        }
        val rest = s.cells.filter { it !== s.main }
        if (rest.isNotEmpty()) Block(tr("Соседние соты", "Neighbour cells"), "${rest.size}") {
            for (n in rest) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(n.tech, n.band, n.pci?.let { "PCI $it" }, if (n.secondary) tr("вторая несущая", "secondary carrier") else null).joinToString(" · "), fontSize = 14.sp)
                    Text(listOfNotNull(n.channel?.let { tr("канал $it", "channel $it") }, n.mhz?.let { Fmt.u(it, tr("МГц", "MHz"), 1) }, n.rsrq?.let { "RSRQ ${Fmt.n(it)}" }, n.sinr?.let { "SINR ${Fmt.n(it)}" }).joinToString(" · "), fontSize = 12.sp, color = pal.sub)
                }
                Bar(n.dbm?.let { (it + 130) / 70.0 }, n.dbm?.let { dbmColor(it, n.tech) } ?: pal.sub, Modifier.width(70.dp)); Spacer(Modifier.width(10.dp))
                Text(Fmt.n(n.dbm), Modifier.width(42.dp), fontSize = 16.sp, fontWeight = FontWeight.Medium, style = NUM)
            }
        }
    }
    Block(tr("Уровень за 5 минут", "Level over 5 minutes")) { rememberTick(1000); Live(listOf(Triple("dbm", tr("Сигнал", "Signal"), MaterialTheme.colorScheme.primary)), tr("дБм", "dBm"), 0) }
    TrafficBlock(c)
}

@Composable private fun CellParams(m: Cell, s: Sim) = Params(listOf(
    "RSRQ" to Fmt.u(m.rsrq, tr("дБ", "dB")), "SINR" to m.sinr?.let { tr("${Fmt.u(it, "дБ")}, ${sinrWord(it)}", "${Fmt.u(it, "dB")}, ${sinrWord(it)}") }, "RSSI" to Fmt.u(m.rssi, tr("дБм", "dBm")), "CQI" to m.cqi?.toString(),
    tr("Канал", "Channel") to m.channel?.toString(), tr("Полоса", "Band") to m.bandwidthKhz?.let { Fmt.u(it / 1000.0, tr("МГц", "MHz"), if (it % 1000 == 0) 0 else 1) },
    (if (m.tech == "GSM") "BSIC" else if (m.tech == "UMTS") "PSC" else "PCI") to m.pci?.toString(), (if (m.tech == "LTE" || m.tech == "5G") "TAC" else "LAC") to m.area?.toString(),
    tr("Идентификатор соты", "Cell ID") to m.id?.toString(), tr("${m.siteName} / сектор", "${m.siteName} / sector") to m.site?.let { "$it / ${m.sector}" },
    "Timing advance" to m.ta?.toString(), tr("До вышки примерно", "Approx. distance to the tower") to m.distanceM?.let { Fmt.dist(it) },
    tr("Данные получены", "Data received") to s.cellsAgeMs?.let { if (it < 3000) tr("только что", "just now") else tr("${it / 1000} с назад", "${it / 1000} s ago") }) + m.extra)

@Composable private fun TrafficBlock(c: CellState) = Block(tr("Трафик всего телефона", "Traffic of the whole phone")) {
    Params(listOf(tr("Приём", "Download") to Fmt.rate(c.rxBps), tr("Передача", "Upload") to Fmt.rate(c.txBps), tr("Приём, мобильный", "Download, mobile") to Fmt.rate(c.mobileRxBps), tr("Передача, мобильная", "Upload, mobile") to Fmt.rate(c.mobileTxBps)))
    Live(listOf(Triple("rx", tr("Приём", "Download"), pal.info), Triple("tx", tr("Передача", "Upload"), pal.good)), tr("Мбит/с", "Mbit/s"), 1, 0.0..1.0)
}

@Composable private fun WifiPage(c: CellState) {
    DisposableEffect(Unit) { Hub.cells.wifiScanWanted = true; onDispose { Hub.cells.wifiScanWanted = false } }
    rememberTick(1000)
    Page {
        val w = c.wifi
        Block(w?.ssid ?: if (c.wifiOn) tr("Wi-Fi не подключён", "Wi-Fi is not connected") else tr("Wi-Fi выключен", "Wi-Fi is off"), w?.standard) {
            if (w != null) {
                Text(Fmt.u(w.rssi, tr("дБм", "dBm")), fontSize = 38.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold, style = NUM, color = wifiColor(w.rssi))
                Params(listOf(tr("Частота", "Frequency") to Fmt.u(w.mhz, tr("МГц", "MHz")), tr("Канал", "Channel") to Radio.wifiChannel(w.mhz).toString(), tr("Скорость приёма", "Receive rate") to w.rx.takeIf { it > 0 }?.let { tr("$it Мбит/с", "$it Mbit/s") }, tr("Скорость передачи", "Transmit rate") to w.tx.takeIf { it > 0 }?.let { tr("$it Мбит/с", "$it Mbit/s") },
                    tr("Предел приёма", "Max receive rate") to w.maxRx.takeIf { it > 0 }?.let { tr("$it Мбит/с", "$it Mbit/s") }, tr("Предел передачи", "Max transmit rate") to w.maxTx.takeIf { it > 0 }?.let { tr("$it Мбит/с", "$it Mbit/s") }, tr("Точка (BSSID)", "Access point (BSSID)") to w.bssid))
                Live(listOf(Triple("wifi", "Wi-Fi", MaterialTheme.colorScheme.primary)), tr("дБм", "dBm"), 0)
            }
        }
        Block(tr("Сети вокруг", "Networks around"), "${c.scan.size}") {
            if (c.scan.isEmpty()) Note(tr("Android разрешает сканировать не чаще четырёх раз за две минуты; список обновится сам.", "Android allows at most four scans in two minutes; the list updates by itself."))
            for (n in c.scan) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(n.ssid, fontSize = 15.sp, maxLines = 1, fontWeight = if (n.bssid == w?.bssid) FontWeight.Bold else FontWeight.Normal)
                    Text(tr("${n.mhz} МГц · канал ${Radio.wifiChannel(n.mhz)} · ${n.width} МГц · ${n.standard} · ${n.security}", "${n.mhz} MHz · channel ${Radio.wifiChannel(n.mhz)} · ${n.width} MHz · ${n.standard} · ${n.security}"), fontSize = 12.sp, color = pal.sub)
                    Text(n.bssid, fontSize = 12.sp, color = pal.sub)
                }
                Text(Fmt.n(n.rssi), fontSize = 17.sp, fontWeight = FontWeight.Medium, style = NUM, color = wifiColor(n.rssi))
            }
        }
    }
}

@Composable private fun wifiColor(r: Int) = when { r >= -60 -> pal.good; r >= -75 -> pal.warn; else -> pal.bad }

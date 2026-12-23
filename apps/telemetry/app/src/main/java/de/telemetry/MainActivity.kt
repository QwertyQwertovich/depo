package de.telemetry

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PERMS = listOfNotNull(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.READ_PHONE_STATE, Manifest.permission.ACTIVITY_RECOGNITION,
    if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).toTypedArray()

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Hub.init(this); RecService.checkInterrupted(this); enableEdgeToEdge()
        // приборы смотрят подолгу, экран не гасим
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { AppTheme { App(this) } }
    }
    override fun onStart() { super.onStart(); Hub.acquire("ui") }
    override fun onStop() { super.onStop(); Hub.release("ui") }
}

private val TABS = listOf("GPS" to Icons.Default.Speed, tr("Карта", "Map") to Icons.Default.Map, tr("Связь", "Radio") to Icons.Default.CellTower, tr("Датчики", "Sensors") to Icons.Default.Sensors, tr("Телефон", "Phone") to Icons.Default.Memory, tr("Записи", "Records") to Icons.Default.Folder)

@Composable private fun App(act: ComponentActivity) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var ok by remember { mutableStateOf(Hub.has(PERMS[0]) && Hub.has(PERMS[2])) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ok = Hub.has(PERMS[0]) && Hub.has(PERMS[2]); asked = true; Hub.permissionsChanged() }
    LaunchedEffect(Unit) { if (PERMS.any { !Hub.has(it) } && !asked) ask.launch(PERMS) }
    // разрешение могли выдать в настройках
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { ok = Hub.has(PERMS[0]) && Hub.has(PERMS[2]); if (ok) Hub.permissionsChanged(); onPauseOrDispose {} }
    val need: @Composable () -> Unit = { if (!ok) Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { Block(tr("Нужны разрешения", "Permissions needed")) {
        Note(tr("Точное местоположение нужно для GPS и сведений о сотах, состояние телефона — для типа сети. Данные остаются на телефоне.", "Precise location is needed for GPS and cell info, phone state for the network type. The data stays on the phone."))
        Button({ if (asked && !act.shouldShowRequestPermissionRationale(PERMS[0]) && !act.shouldShowRequestPermissionRationale(PERMS[2]))
            act.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${act.packageName}"))) else ask.launch(PERMS) }) { Text(tr("Разрешить", "Allow")) } } } }
    Scaffold(bottomBar = { Column {
        RecBar(act)
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().padding(horizontal = 4.dp, vertical = 8.dp)) {
            TABS.forEachIndexed { i, (n, ic) ->
                Column(Modifier.weight(1f).clip(CircleShape).selectable(i == tab, role = androidx.compose.ui.semantics.Role.Tab) { tab = i }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(52.dp, 32.dp).clip(CircleShape).background(if (i == tab) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent), Alignment.Center) {
                        Icon(ic, null, tint = if (i == tab) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(n, fontSize = 12.sp, maxLines = 1, color = if (i == tab) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                } } }
    } }) { p -> Box(Modifier.padding(p)) { when (tab) { 0 -> GpsScreen(need); 1 -> MapScreen(); 2 -> CellScreen(need); 3 -> MotionScreen(); 4 -> DeviceScreen(); else -> RecordsScreen() } } }
}

@Composable private fun RecBar(act: ComponentActivity) {
    val s by RecService.status.collectAsState(); val err by RecService.error.collectAsState()
    val st = s
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 16.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (st != null) {
            rememberTick(500)
            Box(Modifier.size(10.dp).clip(CircleShape).background(pal.bad)); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) { Text(Fmt.dur(SystemClock.elapsedRealtime() - st.startedElapsed), fontSize = 18.sp, style = NUM); Text("${Fmt.dist(st.distance)} · ${Fmt.bytes(st.bytes)}", fontSize = 12.sp, color = pal.sub) }
            Button({ RecService.stop(act) }, colors = ButtonDefaults.buttonColors(pal.bad, androidx.compose.ui.graphics.Color.White)) { Icon(Icons.Default.Stop, null); Text(tr("Остановить", "Stop")) }
        } else {
            Text(err ?: tr("Запись выключена", "Not recording"), Modifier.weight(1f), fontSize = 13.sp, color = if (err != null) pal.bad else pal.sub)
            Button({
                RecService.start(act)
                // один раз просим не усыплять приложение; ответ — за человеком, запись уже идёт
                val p = RecOptions.prefs(act)
                if (!p.getBoolean("battery_asked", false) && !act.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(act.packageName)) {
                    p.edit().putBoolean("battery_asked", true).apply()
                    @Suppress("BatteryLife") runCatching { act.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${act.packageName}"))) }
                }
            }) { Icon(Icons.Default.FiberManualRecord, null); Spacer(Modifier.width(4.dp)); Text(tr("Записать", "Record")) }
        }
    }
}

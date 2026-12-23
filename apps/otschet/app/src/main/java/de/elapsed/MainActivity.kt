package de.elapsed

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        Timer.refresh(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Timer.channels(this)
        if (Build.VERSION.SDK_INT >= 33) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Screen(batteryOk.value, ::askBattery) }
            }
        }
    }

    private val batteryOk = mutableStateOf(true)

    override fun onResume() {
        super.onResume()
        // Энергосбережение могло снять будильники — ставим их заново.
        Timer.refresh(this)
        batteryOk.value = getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(packageName)
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(batteryOk: Boolean, askBattery: () -> Unit) {
    val ctx = LocalContext.current
    var starts by remember { mutableStateOf(Store.starts(ctx)) }
    var selected by remember { mutableStateOf(Store.selected(ctx)) }
    var duration by remember { mutableIntStateOf(Store.duration(ctx)) }
    var showCustom by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); delay(1000 - now % 1000) }
    }
    val last = starts.firstOrNull()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = WindowInsets.systemBars.asPaddingValues().let {
            PaddingValues(start = 16.dp, end = 16.dp,
                top = it.calculateTopPadding() + 16.dp, bottom = it.calculateBottomPadding() + 16.dp)
        },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!batteryOk) item {
            Card(
                onClick = askBattery,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(
                    tr("Телефон может глушить таймеры ради экономии батареи. ", "The phone may silence timers to save battery. ") +
                        tr("Нажми, чтобы разрешить работу без ограничений.", "Tap to allow running without restrictions."),
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("С последнего запуска", "Since the last start"), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (last == null) "—" else elapsed(now - last),
                    style = TextStyle(fontSize = 56.sp, fontWeight = FontWeight.Light,
                        fontFeatureSettings = "tnum")
                )
                if (last != null) Text(tr("запуск в ${dateTime(last)}", "started at ${dateTime(last)}"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { Timer.start(ctx); starts = Store.starts(ctx); now = System.currentTimeMillis() },
                    modifier = Modifier.fillMaxWidth().height(64.dp)
                ) { Text(tr("Запустить", "Start"), fontSize = 22.sp) }
                Spacer(Modifier.height(8.dp))
            }
        }

        val half = MINUTES.size / 2
        items(half) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (m in listOf(MINUTES[row], MINUTES[row + half])) {
                    val on = m in selected
                    val passed = last != null && now >= last + m * 60_000L
                    val toggle = {
                        selected = if (on) selected - m else selected + m
                        Store.setSelected(ctx, selected)
                        Timer.refresh(ctx)
                    }
                    val label = if (on && passed) tr("$m мин ✓", "$m min ✓") else tr("$m мин", "$m min")
                    val mod = Modifier.weight(1f).height(48.dp)
                    if (on) Button(onClick = toggle, modifier = mod) { Text(label, fontSize = 17.sp) }
                    else OutlinedButton(onClick = toggle, modifier = mod) { Text(label, fontSize = 17.sp) }
                }
            }
        }

        item {
            val setDur = { d: Int -> duration = d; Store.setDuration(ctx, d); Timer.refresh(ctx) }
            val isCustom = duration > 0 && duration !in DURATIONS
            Column(Modifier.padding(top = 12.dp)) {
                Text(
                    if (duration == 0) tr("Висящее уведомление выключено", "Persistent notification is off")
                    else tr("Висящее уведомление первые ${fmtMin(duration)}", "Persistent notification for the first ${fmtMin(duration)}"),
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(Modifier.height(6.dp))
                val n = DURATIONS.size + 2
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = duration == 0, onClick = { setDur(0) },
                        shape = SegmentedButtonDefaults.itemShape(0, n), icon = {}
                    ) { Text(tr("Выкл", "Off"), maxLines = 1) }
                    DURATIONS.forEachIndexed { i, d ->
                        SegmentedButton(
                            selected = duration == d, onClick = { setDur(d) },
                            shape = SegmentedButtonDefaults.itemShape(i + 1, n), icon = {}
                        ) { Text("$d", maxLines = 1) }
                    }
                    SegmentedButton(
                        selected = isCustom, onClick = { showCustom = true },
                        shape = SegmentedButtonDefaults.itemShape(n - 1, n), icon = {}
                    ) { Text(if (isCustom) "$duration" else tr("Своё", "Custom"), maxLines = 1) }
                }
                Text(tr("мин", "min"), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.End).padding(top = 2.dp))
            }
            if (showCustom) {
                var text by remember { mutableStateOf(Store.custom(ctx).toString()) }
                val value = text.toIntOrNull()?.takeIf { it in 1..1440 }
                AlertDialog(
                    onDismissRequest = { showCustom = false },
                    title = { Text(tr("Своё время", "Custom time")) },
                    text = {
                        OutlinedTextField(
                            value = text, onValueChange = { text = it.filter(Char::isDigit).take(4) },
                            label = { Text(tr("Минут (1–1440)", "Minutes (1–1440)")) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    },
                    confirmButton = {
                        TextButton(enabled = value != null, onClick = {
                            Store.setCustom(ctx, value!!); setDur(value); showCustom = false
                        }) { Text("OK") }
                    },
                    dismissButton = { TextButton(onClick = { showCustom = false }) { Text(tr("Отмена", "Cancel")) } }
                )
            }
        }

        item {
            Text(tr("Запуски", "History"), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 16.dp))
        }
        if (starts.isEmpty()) item {
            Text(tr("Пока не было", "Nothing yet"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        itemsIndexed(starts) { i, t ->
            val prev = starts.getOrNull(i + 1)
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(dateTime(t), fontSize = 18.sp, modifier = Modifier.weight(1f))
                if (prev != null) Text("+" + gap(t - prev),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
        }
    }
}

fun elapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val d = s / 86400
    val hms = "%d:%02d:%02d".format((s / 3600) % 24, (s / 60) % 60, s % 60)
    return if (d > 0) tr("$d д $hms", "$d d $hms") else hms
}

fun gap(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 60 -> tr("$m мин", "$m min")
        m < 1440 -> tr("${m / 60} ч ${m % 60} мин", "${m / 60} h ${m % 60} min")
        else -> tr("${m / 1440} д ${(m / 60) % 24} ч", "${m / 1440} d ${(m / 60) % 24} h")
    }
}

fun dateTime(t: Long): String = SimpleDateFormat("EE d MMM, HH:mm", UI_LOCALE).format(Date(t))

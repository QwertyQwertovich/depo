package de.elapsed

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val MINUTES = (5..120 step 5).toList()
val DURATIONS = listOf(30, 60, 90, 120)

/** Всё состояние приложения — в SharedPreferences. */
object Store {
    private fun p(ctx: Context) = ctx.getSharedPreferences("state", Context.MODE_PRIVATE)

    /** Времена запусков, самые последние первыми. */
    fun starts(ctx: Context): List<Long> =
        p(ctx).getString("starts", "")!!.split(',').mapNotNull { it.toLongOrNull() }

    fun addStart(ctx: Context, t: Long) {
        val list = (listOf(t) + starts(ctx)).take(500)
        p(ctx).edit().putString("starts", list.joinToString(",")).apply()
    }

    fun lastStart(ctx: Context): Long? = starts(ctx).firstOrNull()

    fun selected(ctx: Context): Set<Int> =
        p(ctx).getStringSet("selected", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()

    fun setSelected(ctx: Context, s: Set<Int>) {
        p(ctx).edit().putStringSet("selected", s.map { it.toString() }.toSet()).apply()
    }

    fun duration(ctx: Context): Int = p(ctx).getInt("duration", 60)
    fun setDuration(ctx: Context, d: Int) { p(ctx).edit().putInt("duration", d).apply() }

    /** Последнее введённое «своё» время, минуты. */
    fun custom(ctx: Context): Int = p(ctx).getInt("custom", 45)
    fun setCustom(ctx: Context, d: Int) { p(ctx).edit().putInt("custom", d).apply() }
}

object Timer {
    private const val CH_RUNNING = "running"
    private const val CH_ALERT = "alert2"
    private const val ID_RUNNING = 1

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RUNNING, tr("Идёт отсчёт", "Counting"), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERT, tr("Отметки времени", "Time marks"), NotificationManager.IMPORTANCE_HIGH)
                .apply { enableVibration(true); vibrationPattern = PATTERN }
        )
        nm.deleteNotificationChannel("alert")
    }

    fun start(ctx: Context) {
        val now = System.currentTimeMillis()
        Store.addStart(ctx, now)
        NotificationManagerCompat.from(ctx).let { nm -> MINUTES.forEach { nm.cancel(100 + it) } }
        refresh(ctx)
    }

    /** Переставить будильники и висящее уведомление под текущее состояние. */
    fun refresh(ctx: Context) {
        scheduleAlarms(ctx)
        showOngoing(ctx)
    }

    private fun alarmIntent(ctx: Context, m: Int, start: Long?): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java).putExtra("m", m)
        if (start != null) i.putExtra("start", start)
        return PendingIntent.getBroadcast(
            ctx, m, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun scheduleAlarms(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val start = Store.lastStart(ctx)
        val sel = Store.selected(ctx)
        val now = System.currentTimeMillis()
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        for (m in MINUTES) {
            val at = if (start != null) start + m * 60_000L else 0L
            if (start != null && m in sel && at > now) {
                val pi = alarmIntent(ctx, m, start)
                // Будильник уровня «Часов»: не откладывается ни сном, ни энергосбережением.
                if (exact) am.setAlarmClock(AlarmManager.AlarmClockInfo(at, openApp(ctx)), pi)
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.cancel(alarmIntent(ctx, m, null))
            }
        }
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun canNotify(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    private fun showOngoing(ctx: Context) {
        val nm = NotificationManagerCompat.from(ctx)
        val start = Store.lastStart(ctx)
        val end = if (start != null) start + Store.duration(ctx) * 60_000L else 0L
        val now = System.currentTimeMillis()
        if (start == null || end <= now || !canNotify(ctx)) {
            nm.cancel(ID_RUNNING); return
        }
        val n = NotificationCompat.Builder(ctx, CH_RUNNING)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(tr("Прошло с запуска", "Elapsed since start"))
            .setContentText(tr("Запуск в ${hm(start)} · висит до ${hm(end)}", "Started at ${hm(start)} · stays until ${hm(end)}"))
            .setWhen(start)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(end - now)
            .setContentIntent(openApp(ctx))
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .build()
        try { nm.notify(ID_RUNNING, n) } catch (_: SecurityException) {}
    }

    fun alert(ctx: Context, m: Int) {
        if (!canNotify(ctx)) return
        val start = Store.lastStart(ctx) ?: return
        val n = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(tr("Прошло ${fmtMin(m)}", "${fmtMin(m)} passed"))
            .setContentText(tr("С запуска в ${hm(start)}", "Since the start at ${hm(start)}"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
            .build()
        try { NotificationManagerCompat.from(ctx).notify(100 + m, n) } catch (_: SecurityException) {}
        vibrate(ctx)
    }

    // ~7 секунд: 5 длинных импульсов на полной силе.
    private val PATTERN = longArrayOf(0, 1000, 400, 1000, 400, 1000, 400, 1000, 400, 1000)
    private val AMPS = IntArray(PATTERN.size) { if (it % 2 == 1) 255 else 0 }

    /** Вибрация напрямую, как у будильника: работает и в беззвучном режиме. */
    fun vibrate(ctx: Context) {
        val v = if (Build.VERSION.SDK_INT >= 31)
            ctx.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        val effect = if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(PATTERN, AMPS, -1)
            else VibrationEffect.createWaveform(PATTERN, -1)
        if (Build.VERSION.SDK_INT >= 33) {
            v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        }
    }
}

fun hm(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

fun fmtMin(m: Int): String = when {
    m < 60 -> tr("$m мин", "$m min")
    m % 60 == 0 -> tr("${m / 60} ч", "${m / 60} h")
    else -> tr("${m / 60} ч ${m % 60} мин", "${m / 60} h ${m % 60} min")
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val m = intent.getIntExtra("m", -1)
        val start = intent.getLongExtra("start", -1)
        // Срабатываем только для текущего запуска и если отметка всё ещё включена.
        if (m <= 0 || start != Store.lastStart(ctx) || m !in Store.selected(ctx)) return
        Timer.channels(ctx)
        Timer.alert(ctx, m)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Timer.channels(ctx)
        Timer.refresh(ctx)
    }
}

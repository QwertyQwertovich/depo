package de.perron

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The "Отсчёт" app as a page: time since the last start, alerts, the lasting notification and the history. */
@SuppressLint("ViewConstructor")
class SincePage(act: Activity) : Page(act) {
    private val ui = Handler(Looper.getMainLooper())
    private var starts = Since.starts(act)
    private val warn = card().apply { visibility = View.GONE }
    private val warnText = text(15f)
    private val time = text(56f).apply { typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL); fontFeatureSettings = "tnum"; gravity = Gravity.CENTER; maxLines = 1; setAutoSizeTextTypeUniformWithConfiguration(28, 56, 2, android.util.TypedValue.COMPLEX_UNIT_SP); look.glow(this, look.accent, 14) }
    private val at = text(15f, look.muted).apply { gravity = Gravity.CENTER }
    private val go = text(22f).apply {
        text = tr("Запустить", "Start"); typeface = BOLD; gravity = Gravity.CENTER; background = if (look.neon) look.field(32f) else round(look.accent, 32f)
        if (!look.neon) setTextColor(on(look.accent)); setOnClickListener { begin() }
    }
    private val marks = LinkedHashMap<Int, TextView>()
    private val lasts = ArrayList<Pair<Int, TextView>>() // -1 = own time
    private val lastTitle = text(15f)
    private val none = text(15f, look.muted).apply { text = tr("Пока не было", "Nothing yet") }
    private val list = ListView(act).apply { divider = null; selector = GradientDrawable(); isVerticalScrollBarEnabled = false; clipToPadding = false; clipChildren = false; setPadding(dp(16), dp(8), dp(16), dp(24)) }

    private val rows = object : BaseAdapter() {
        override fun getCount() = starts.size
        override fun getItem(p: Int) = starts[p]
        override fun getItemId(p: Int) = starts[p]
        override fun getView(p: Int, old: View?, parent: ViewGroup): View {
            val v = old as? LinearLayout ?: LinearLayout(act).apply {
                gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(44)
                addView(text(17f), LinearLayout.LayoutParams(0, -2, 1f)); addView(text(15f, look.muted))
            }
            (v.getChildAt(0) as TextView).text = dateTime(starts[p])
            (v.getChildAt(1) as TextView).text = starts.getOrNull(p + 1)?.let { "+" + between(starts[p] - it) } ?: ""
            return v
        }
    }

    init {
        val head = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        warn.addView(warnText); head.addView(warn, gap())
        head.addView(text(16f, look.muted).apply { text = tr("С последнего запуска", "Since the last start"); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
        head.addView(time, LinearLayout.LayoutParams(-1, dp(76)))
        head.addView(at, LinearLayout.LayoutParams(-1, -2))
        head.addView(go, LinearLayout.LayoutParams(-1, dp(64)).apply { setMargins(0, dp(14), 0, dp(18)) })

        head.addView(card().apply {
            addView(text(15f).apply { text = tr("Сигнал через, минут", "Alert after, minutes") })
            for (row in Since.MINUTES.chunked(4)) addView(LinearLayout(context).apply {
                for (m in row) addView(chip { toggle(m) }.also { marks[m] = it }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(3), dp(6), dp(3), 0) })
            }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = -dp(3); marginEnd = -dp(3) })
        }, gap())
        head.addView(card().apply {
            addView(lastTitle)
            addView(LinearLayout(context).apply {
                for (d in listOf(0) + Since.DURATIONS + -1) addView(chip { if (d < 0) own() else setLast(d) }.also { lasts += d to it }, LinearLayout.LayoutParams(0, dp(44), if (d <= 0) 1.35f else 1f).apply { setMargins(dp(3), dp(6), dp(3), 0) })
            }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = -dp(3); marginEnd = -dp(3) })
        }, gap())
        head.addView(text(17f).apply { text = tr("Запуски", "History"); typeface = BOLD; setPadding(0, dp(8), 0, dp(4)) })
        head.addView(none)
        list.addHeaderView(head, null, false); list.adapter = rows
        list.setOnItemLongClickListener { _, _, p, _ -> starts.getOrNull(p - 1)?.let { forget(it) }; true }
        addView(list, LayoutParams(-1, -1))
        show()
    }

    private fun on(c: Int) = if (Color.luminance(c or (0xFF shl 24)) > 0.35f) 0xFF10141A.toInt() else -1

    private fun chip(f: () -> Unit) = text(16f).apply { gravity = Gravity.CENTER; maxLines = 1; setOnClickListener { f() } }
    private fun paint(v: TextView, s: String, on: Boolean) {
        v.text = s; v.isSelected = on
        v.setTextColor(if (on) on(look.accent) else look.text); v.typeface = if (on) BOLD else android.graphics.Typeface.DEFAULT
        val r = 14f
        v.background = if (on) round(look.accent, r) else round(Look.alpha(look.text, 0x12), r)
    }

    // ------------------------------------------------------------------ life

    override fun onEnter() {
        Since.channels(act); Since.refresh(act) // power saving may have dropped the alarms
        starts = Since.starts(act); rows.notifyDataSetChanged(); show()
        ui.removeCallbacks(beat); ui.post(beat)
    }
    override fun onLeave() = ui.removeCallbacks(beat)
    override fun top() = list.setSelection(0)
    override fun onShimmer() { look.glow(time, Flow.color(Flow.t / 7), 14); go.invalidate() }

    private val beat = object : Runnable {
        override fun run() { if (!active) return; tick(); ui.postDelayed(this, 1000 - System.currentTimeMillis() % 1000) }
    }

    private fun tick() {
        val last = starts.firstOrNull(); val now = System.currentTimeMillis()
        time.text = if (last == null) "—" else elapsed(now - last)
        val sel = Since.selected(act)
        for ((m, v) in marks) if (m in sel) { val s = if (last != null && now >= last + m * 60_000L) "$m ✓" else "$m"; if (v.text.toString() != s) v.text = s }
    }

    private fun show() {
        val last = starts.firstOrNull(); val sel = Since.selected(act)
        at.text = if (last == null) "" else tr("запуск ${dateTime(last)}", "started ${dateTime(last)}")
        for ((m, v) in marks) { paint(v, "$m", m in sel); v.contentDescription = Since.minutes(m) }
        val d = Since.duration(act); val own = d > 0 && d !in Since.DURATIONS
        for ((n, v) in lasts) when (n) { 0 -> paint(v, tr("Выкл", "Off"), d == 0); -1 -> paint(v, if (own) "$d" else tr("Своё", "Own"), own); else -> paint(v, "$n", n == d) }
        lastTitle.text = if (d == 0) tr("Висящее уведомление выключено", "Persistent notification is off") else tr("Висящее уведомление первые ${Since.minutes(d)}", "Persistent notification for the first ${Since.minutes(d)}")
        none.visibility = if (starts.isEmpty()) VISIBLE else GONE
        warning(); tick()
    }

    /** What keeps the alerts from coming: notifications switched off or battery saving. */
    private fun warning() {
        val mute = !act.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        val sleepy = !act.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(act.packageName)
        warn.visibility = if (mute || sleepy) VISIBLE else GONE
        warnText.text = if (mute) tr("Уведомления для Перрона выключены, сигналов не будет. Нажми, чтобы разрешить.", "Notifications are off for Perron, so there will be no alerts. Tap to allow them.")
            else tr("Телефон может глушить сигналы ради экономии батареи. Нажми, чтобы разрешить работу без ограничений.", "The phone may silence alerts to save battery. Tap to allow running without restrictions.")
        warn.setOnClickListener { if (mute) askNotes(true) else askBattery() }
    }

    private fun askNotes(settings: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 && act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != 0 && (!settings || !prefs.askedNotes || act.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            prefs.askedNotes = true
            act.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTES)
        } else if (settings) runCatching { act.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, act.packageName)) }
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        runCatching { act.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${act.packageName}"))) }
            .onFailure { runCatching { act.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
    }

    // ------------------------------------------------------------------ actions

    private fun begin() {
        Since.start(act); starts = Since.starts(act); rows.notifyDataSetChanged(); show()
        if (!act.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) askNotes(false)
    }
    /** A start by mistake can go; if it was the last one, the count goes on from the one before. */
    private fun forget(t: Long) = AlertDialog.Builder(act).setTitle(tr("Удалить запуск?", "Delete this start?")).setMessage(dateTime(t))
        .setPositiveButton(tr("Удалить", "Delete")) { _, _ -> Since.forget(act, t); starts = Since.starts(act); rows.notifyDataSetChanged(); show() }
        .setNegativeButton(tr("Отмена", "Cancel"), null).show()
    private fun toggle(m: Int) { val s = Since.selected(act); Since.setSelected(act, if (m in s) s - m else s + m); Since.refresh(act); show() }
    private fun setLast(d: Int) { Since.setDuration(act, d); Since.refresh(act); show() }

    private fun own() {
        val f = EditText(act).apply { inputType = InputType.TYPE_CLASS_NUMBER; filters = arrayOf(InputFilter.LengthFilter(4)); setText("${Since.custom(act)}"); selectAll(); textSize = 20f }
        val d = AlertDialog.Builder(act).setTitle(tr("Своё время, минут (1–1440)", "Own time, minutes (1–1440)"))
            .setView(FrameLayout(act).apply { addView(f, LayoutParams(-1, -2).apply { setMargins(dp(20), dp(8), dp(20), 0) }) })
            .setPositiveButton("OK") { _, _ -> f.text.toString().toIntOrNull()?.takeIf { it in 1..1440 }?.let { Since.setCustom(act, it); setLast(it) } }
            .setNegativeButton(tr("Отмена", "Cancel"), null).create()
        f.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable) { d.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = s.toString().toIntOrNull() in 1..1440 }
        })
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); f.requestFocus()
    }

    companion object {
        const val REQ_NOTES = 8

        fun elapsed(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0); val d = s / 86400
            val hms = "%d:%02d:%02d".format((s / 3600) % 24, (s / 60) % 60, s % 60)
            return if (d > 0) tr("$d д $hms", "$d d $hms") else hms
        }
        fun between(ms: Long): String {
            val m = ms / 60_000
            return when {
                m < 60 -> tr("$m мин", "$m min")
                m < 1440 -> tr("${m / 60} ч ${m % 60} мин", "${m / 60} h ${m % 60} min")
                else -> tr("${m / 1440} д ${(m / 60) % 24} ч", "${m / 1440} d ${(m / 60) % 24} h")
            }
        }
        fun dateTime(t: Long): String = SimpleDateFormat("EE d MMM, HH:mm", UI_LOCALE).format(Date(t))
    }
}

/** State, alarms and notifications of the count. */
object Since {
    val MINUTES = (5..120 step 5).toList()
    val DURATIONS = listOf(30, 60, 90, 120)
    const val EXTRA = "since"
    private const val CH_RUNNING = "running"
    private const val CH_ALERT = "marks"
    private const val ID_RUNNING = 50 // 1 is the lock screen service

    private fun p(ctx: Context) = ctx.getSharedPreferences("since", Context.MODE_PRIVATE)
    /** The last one first. */
    fun starts(ctx: Context): List<Long> = p(ctx).getString("starts", "")!!.split(',').mapNotNull { it.toLongOrNull() }
    fun selected(ctx: Context): Set<Int> = p(ctx).getStringSet("selected", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()
    fun setSelected(ctx: Context, s: Set<Int>) = p(ctx).edit().putStringSet("selected", s.map { "$it" }.toSet()).apply()
    fun duration(ctx: Context) = p(ctx).getInt("duration", 60)
    fun setDuration(ctx: Context, d: Int) = p(ctx).edit().putInt("duration", d).apply()
    fun custom(ctx: Context) = p(ctx).getInt("custom", 45)
    fun setCustom(ctx: Context, d: Int) = p(ctx).edit().putInt("custom", d).apply()

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_RUNNING, tr("Идёт отсчёт", "Counting"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, tr("Отметки времени", "Time marks"), NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true); vibrationPattern = PATTERN })
    }

    fun start(ctx: Context) {
        p(ctx).edit().putString("starts", (listOf(System.currentTimeMillis()) + starts(ctx)).take(500).joinToString(",")).apply()
        ctx.getSystemService(NotificationManager::class.java).let { nm -> MINUTES.forEach { nm.cancel(100 + it) } }
        refresh(ctx)
    }

    fun forget(ctx: Context, t: Long) { p(ctx).edit().putString("starts", (starts(ctx) - t).joinToString(",")).apply(); refresh(ctx) }

    /** Sets the alarms and the lasting notification anew. */
    fun refresh(ctx: Context) { alarms(ctx); ongoing(ctx) }

    private fun alarm(ctx: Context, m: Int, start: Long?): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java).putExtra("m", m)
        if (start != null) i.putExtra("start", start)
        return PendingIntent.getBroadcast(ctx, m, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun alarms(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val start = starts(ctx).firstOrNull(); val sel = selected(ctx); val now = System.currentTimeMillis()
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        for (m in MINUTES) {
            val at = if (start != null) start + m * 60_000L else 0L
            if (start != null && m in sel && at > now) {
                // like the alarm clock: neither sleep nor power saving puts it off
                if (exact) am.setAlarmClock(AlarmManager.AlarmClockInfo(at, open(ctx)), alarm(ctx, m, start))
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(ctx, m, start))
            } else am.cancel(alarm(ctx, m, null))
        }
    }

    private fun open(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 5, Intent(ctx, HomeActivity::class.java).putExtra(EXTRA, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val start = starts(ctx).firstOrNull(); val now = System.currentTimeMillis()
        val end = if (start != null) start + duration(ctx) * 60_000L else 0L
        if (start == null || end <= now || !nm.areNotificationsEnabled()) return nm.cancel(ID_RUNNING)
        nm.notify(ID_RUNNING, Notification.Builder(ctx, CH_RUNNING).setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(tr("Прошло с запуска", "Elapsed since start"))
            .setContentText(tr("Запуск в ${hm(start)} · висит до ${hm(end)}", "Started at ${hm(start)} · stays until ${hm(end)}"))
            .setWhen(start).setShowWhen(true).setUsesChronometer(true).setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(end - now)
            .setContentIntent(open(ctx)).setCategory("stopwatch").build())
    }

    fun alert(ctx: Context, m: Int) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val start = starts(ctx).firstOrNull() ?: return
        if (!nm.areNotificationsEnabled()) return
        nm.notify(100 + m, Notification.Builder(ctx, CH_ALERT).setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(tr("Прошло ${minutes(m)}", "${minutes(m)} passed")).setContentText(tr("С запуска в ${hm(start)}", "Since the start at ${hm(start)}"))
            .setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true).setContentIntent(open(ctx)).build())
        vibrate(ctx)
    }

    // about 7 seconds: 5 long pulses at full strength
    private val PATTERN = longArrayOf(0, 1000, 400, 1000, 400, 1000, 400, 1000, 400, 1000)
    private val AMPS = IntArray(PATTERN.size) { if (it % 2 == 1) 255 else 0 }

    /** Directly, as an alarm clock does it: works in silent mode too. */
    private fun vibrate(ctx: Context) {
        val v = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        val e = if (v.hasAmplitudeControl()) VibrationEffect.createWaveform(PATTERN, AMPS, -1) else VibrationEffect.createWaveform(PATTERN, -1)
        if (Build.VERSION.SDK_INT >= 33) v.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else @Suppress("DEPRECATION") v.vibrate(e, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
    }

    private fun hm(t: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))
    fun minutes(m: Int): String = when {
        m < 60 -> tr("$m мин", "$m min")
        m % 60 == 0 -> tr("${m / 60} ч", "${m / 60} h")
        else -> tr("${m / 60} ч ${m % 60} мин", "${m / 60} h ${m % 60} min")
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val m = i.getIntExtra("m", -1)
        // only for the current start, and only if the mark is still on
        if (m <= 0 || i.getLongExtra("start", -1) != Since.starts(ctx).firstOrNull() || m !in Since.selected(ctx)) return
        Since.channels(ctx); Since.alert(ctx, m)
    }
}

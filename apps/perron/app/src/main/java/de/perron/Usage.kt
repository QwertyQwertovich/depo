package de.perron

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.util.Calendar
import java.util.concurrent.Executors

/** Time on screen per app, from the system's own usage history. The user grants the access in the system settings. */
object Usage {
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private class Kept(val at: Long, val times: Map<String, Long>?, val error: String?)
    private val kept = HashMap<Int, Kept>()
    private val running = HashSet<Int>()

    fun allowed(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun askAccess(ctx: Context) {
        val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        runCatching { ctx.startActivity(Intent(i).setData(Uri.parse("package:${ctx.packageName}"))) }.recoverCatching { ctx.startActivity(i) }
    }

    /** Milliseconds by package for today ([days] = 1) or today and the days before; null until read for the first time. */
    fun last(days: Int): Map<String, Long>? = kept[days]?.times

    /** The last reading did not work. */
    fun failed(days: Int): String? = kept[days]?.error

    /** Reads the history off the main thread, then calls [done] on it. A result younger than some seconds is kept. */
    fun load(ctx: Context, days: Int, done: () -> Unit) {
        if (kept[days]?.let { SystemClock.elapsedRealtime() - it.at < 5000 } == true || !running.add(days)) return
        val app = ctx.applicationContext
        io.execute {
            val r = runCatching { read(app, days) }.onFailure { Log.w("Perron", "usage history, $days days", it) }
            ui.post { running -= days; kept[days] = Kept(SystemClock.elapsedRealtime(), r.getOrNull(), r.exceptionOrNull()?.toString()); done() }
        }
    }

    private fun read(app: Context, days: Int): Map<String, Long> {
        val from = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1 - days)
        }.timeInMillis
        val now = System.currentTimeMillis()
        val out = HashMap<String, Long>()
        val shown = HashMap<String, HashSet<String>>() // package -> its activities on screen
        val since = HashMap<String, Long>()
        fun close(p: String, at: Long) { since.remove(p)?.let { out[p] = (out[p] ?: 0) + (at - maxOf(it, from)).coerceAtLeast(0) }; shown.remove(p) }
        // some hours earlier: an app may have been open over midnight
        events(app.getSystemService(UsageStatsManager::class.java), from - 6 * 3600_000L, now) { e -> when (e.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> { shown.getOrPut(e.packageName) { HashSet() } += e.className.orEmpty(); since.putIfAbsent(e.packageName, e.timeStamp) }
            UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> shown[e.packageName]?.let { s -> if (s.remove(e.className.orEmpty()) && s.isEmpty()) close(e.packageName, e.timeStamp) }
            UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> since.keys.toList().forEach { close(it, e.timeStamp) }
        } }
        since.keys.toList().forEach { close(it, now) }
        out -= app.packageName // the home screen itself is not an app one spends time in
        return out
    }

    /** Events in order of time, a day at a time: a whole week is too much for one call to the system. A part that fails is halved. */
    private fun events(m: UsageStatsManager, from: Long, to: Long, use: (UsageEvents.Event) -> Unit) {
        var a = from
        while (a < to) { val b = minOf(a + 24 * 3600_000L, to); part(m, a, b, use); a = b }
    }

    private fun part(m: UsageStatsManager, a: Long, b: Long, use: (UsageEvents.Event) -> Unit) {
        val got = ArrayList<UsageEvents.Event>()
        val bad = runCatching {
            val ev = m.queryEvents(a, b) ?: error("no answer")
            while (ev.hasNextEvent()) {
                val e = UsageEvents.Event(); ev.getNextEvent(e)
                // events of the whole phone, like switching it off, may come without an app
                val app: String? = e.packageName
                if (e.eventType in WANTED && (app != null || e.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE || e.eventType == UsageEvents.Event.DEVICE_SHUTDOWN)) got += e
            }
        }.exceptionOrNull()
        if (bad == null) { got.forEach(use); return }
        if (b - a < 3600_000L) throw bad
        Log.w("Perron", "usage history, ${(b - a) / 3600_000} h at once failed", bad)
        val mid = (a + b) / 2
        part(m, a, mid, use); part(m, mid, b, use)
    }

    private val WANTED = setOf(UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED,
        UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN)

    fun text(ms: Long): String {
        val m = ms / 60000; val h = m / 60
        return when {
            m < 1 -> tr("< 1 мин", "< 1 min")
            h < 1 -> tr("$m мин", "$m min")
            m % 60 == 0L -> tr("$h ч", "$h h")
            else -> tr("$h ч ${m % 60} мин", "$h h ${m % 60} min")
        }
    }
}

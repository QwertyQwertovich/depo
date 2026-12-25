package de.perron

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.IBinder
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Stays alive to put LockActivity over the system lock screen each time the display turns off. */
class LockService : Service() {
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> showLock()
                Intent.ACTION_USER_PRESENT -> LockActivity.current?.close()
            }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("lock", tr("Экран блокировки", "Lock screen"), NotificationManager.IMPORTANCE_MIN))
        startForeground(1, Notification.Builder(this, "lock")
            .setSmallIcon(R.drawable.ic_fg).setContentTitle(tr("Экран блокировки Перрона включён", "Perron lock screen is on"))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, SettingsActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build())
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT) })
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY
    override fun onDestroy() { unregisterReceiver(screen); super.onDestroy() }

    private fun showLock() {
        // during a call the proximity sensor turns the display off: the call screen must stay on top
        if (getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL) return
        startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
    }

    companion object {
        /** Starts or stops the service to match the setting. */
        fun sync(ctx: Context) {
            val i = Intent(ctx, LockService::class.java)
            if (Prefs(ctx).lock && Settings.canDrawOverlays(ctx)) runCatching { ctx.startForegroundService(i) } else ctx.stopService(i)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) { LockService.sync(c); Since.channels(c); Since.refresh(c) }
    }
}

/** Gives the lock screen the current notifications (needs the user's permission in system settings). */
class Notes : NotificationListenerService() {
    override fun onListenerConnected() { me = this; onChange?.invoke() }
    override fun onListenerDisconnected() { me = null; onChange?.invoke() }
    override fun onNotificationPosted(n: StatusBarNotification) { onChange?.invoke() }
    override fun onNotificationRemoved(n: StatusBarNotification) { onChange?.invoke() }

    /** [hidden]: the user or the app asked not to show the text on the lock screen. */
    class Note(val n: StatusBarNotification, val hidden: Boolean)

    companion object {
        private var me: Notes? = null
        var onChange: (() -> Unit)? = null

        fun list(): List<Note> {
            val s = me ?: return emptyList()
            val ranks = runCatching { s.currentRanking }.getOrNull() ?: return emptyList()
            return runCatching { s.activeNotifications }.getOrNull().orEmpty().mapNotNull { n ->
                val r = Ranking()
                if (!ranks.getRanking(n.key, r)) return@mapNotNull null
                val vis = r.lockscreenVisibilityOverride
                val group = n.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
                if (group || r.importance <= NotificationManager.IMPORTANCE_MIN ||
                    n.notification.visibility == Notification.VISIBILITY_SECRET || vis == Notification.VISIBILITY_SECRET) null
                else Note(n, vis == Notification.VISIBILITY_PRIVATE)
            }.sortedByDescending { it.n.postTime }
        }
    }
}

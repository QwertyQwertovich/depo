package de.depo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Дважды в сутки проверяет релизы и сообщает о новых версиях. */
class CheckJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = Store.scope.launch {
            runCatching {
                Store.refresh(true)
                val fresh = Store.takeUnannounced()
                if (fresh.isNotEmpty()) announce(this@CheckJob, fresh)
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return true }

    companion object {
        private const val ID = 1
        const val OPEN_UPDATES = "updates"

        fun sync(ctx: Context) {
            val js = ctx.getSystemService(JobScheduler::class.java)
            if (!Store.notify) { js.cancel(ID); return }
            if (js.getPendingJob(ID) != null) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(ctx, CheckJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(12 * 3600_000L).setPersisted(true).build()
            )
        }

        private fun announce(ctx: Context, apps: List<AppInfo>) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("updates", tr("Обновления", "Updates"), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java).putExtra(OPEN_UPDATES, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            nm.notify(
                1, Notification.Builder(ctx, "updates").setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(if (apps.size == 1) tr("Вышла новая версия", "New version available") else tr("Вышли новые версии: ${apps.size}", "New versions: ${apps.size}"))
                    .setContentText(apps.joinToString { "${it.name} ${Store.latest(it)?.version}" })
                    .setContentIntent(open).setAutoCancel(true).build()
            )
        }
    }
}

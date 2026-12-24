package de.depo

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Скачивает APK, сверяет сумму, имя пакета и подпись и только потом отдаёт системе. */
object Installer {
    /** Чем кончилась сессия: null — установлено, иначе текст ошибки; пустая строка — отменил пользователь. */
    val results = ConcurrentHashMap<Int, CompletableDeferred<String?>>()

    suspend fun install(a: AppInfo, version: Release? = null) {
        val rel = version ?: Store.latest(a) ?: return
        if (Store.work.containsKey(a.id)) return
        Store.errors.remove(a.id)
        Store.work[a.id] = Work(tr("Скачивание", "Downloading"), 0f)
        val file = File(Store.ctx.cacheDir, "${a.id}.apk")
        try {
            withContext(Dispatchers.IO) { download(a, rel, file); verify(a, rel, file) }
            Store.work[a.id] = Work(tr("Установка", "Installing"), null)
            val error = commit(a, file)
            if (!error.isNullOrEmpty()) throw IOException(error)
        } catch (e: Exception) {
            Store.errors[a.id] = when (e) {
                is java.net.UnknownHostException, is java.net.SocketTimeoutException, is java.net.ConnectException -> tr("Нет связи с GitHub. Проверьте интернет и повторите.", "No connection to GitHub. Check your internet and try again.")
                else -> e.message ?: tr("Не удалось установить", "Could not install")
            }
        } finally {
            file.delete()
            Store.work.remove(a.id)
            Store.rescan()
        }
    }

    private suspend fun download(a: AppInfo, rel: Release, file: File) {
        val c = Store.open(rel.url)
        try {
            if (c.responseCode != 200) throw IOException(tr("GitHub ответил ошибкой ${c.responseCode}", "GitHub returned error ${c.responseCode}"))
            val total = c.contentLengthLong.takeIf { it > 0 } ?: rel.size
            var done = 0L; var shown = 0L
            c.inputStream.use { inp ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0 && done - shown > total / 100) {
                            shown = done
                            withContext(Dispatchers.Main) { Store.work[a.id] = Work(tr("Скачивание", "Downloading"), done.toFloat() / total) }
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException(tr("Файл скачался не полностью", "The download is incomplete"))
        } finally { c.disconnect() }
    }

    private fun verify(a: AppInfo, rel: Release, file: File) {
        if (rel.sha256.isNotEmpty() && sha256(file) != rel.sha256) throw IOException(tr("Файл повреждён: контрольная сумма не совпала", "The file is damaged: the checksum does not match"))
        val pm = Store.ctx.packageManager
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val info = pm.getPackageArchiveInfo(file.path, flag) ?: throw IOException(tr("Скачанный файл не похож на APK", "The downloaded file is not a valid APK"))
        if (info.packageName != a.pkg) throw IOException(tr("В релизе лежит другое приложение: ${info.packageName}", "The release holds a different app: ${info.packageName}"))
        if (a.cert !in certs(info)) throw IOException(tr("Подпись файла не совпадает с подписью в каталоге", "The file signature does not match the catalog"))
    }

    private fun certs(info: PackageInfo): List<String> {
        @Suppress("DEPRECATION")
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private suspend fun commit(a: AppInfo, file: File): String? {
        val ctx = Store.ctx
        val done = CompletableDeferred<String?>()
        val id = withContext(Dispatchers.IO) {
            val pi = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(a.pkg)
            params.setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = pi.createSession(params)
            results[id] = done
            try {
                pi.openSession(id).use { s ->
                    s.openWrite("app.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    s.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java), flags).intentSender)
                }
            } catch (e: Exception) {
                results.remove(id)
                runCatching { pi.abandonSession(id) }
                throw e
            }
            id
        }
        try { return done.await() } finally { results.remove(id) }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val done = Installer.results[intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)]
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm == null) done?.complete(tr("Система не показала окно установки", "The system did not show the install window"))
                else ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> done?.complete(null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> done?.complete("")
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                done?.complete(tr("На телефоне стоит копия с другой подписью. Удалите её и установите заново (данные приложения сотрутся).", "The installed copy has a different signature. Uninstall it and install again (the app data will be erased)."))
            PackageInstaller.STATUS_FAILURE_STORAGE -> done?.complete(tr("Не хватает места на телефоне", "Not enough space on the phone"))
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> done?.complete(tr("Приложение не подходит этому телефону", "The app does not support this phone"))
            else -> done?.complete(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: tr("Не удалось установить", "Could not install"))
        }
    }
}

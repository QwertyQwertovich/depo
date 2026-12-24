package de.depo

import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch

private val Light = lightColorScheme(
    primary = Color(0xFF0B6B4B), onPrimary = Color.White, primaryContainer = Color(0xFFCDEBDD), onPrimaryContainer = Color(0xFF05382A),
    secondaryContainer = Color(0xFFDDE8E2), onSecondaryContainer = Color(0xFF1C332A),
    tertiaryContainer = Color(0xFFFFE3A3), onTertiaryContainer = Color(0xFF453000),
    background = Color(0xFFF1F4F2), onBackground = Color(0xFF15201B), surface = Color(0xFFF1F4F2), onSurface = Color(0xFF15201B),
    surfaceVariant = Color(0xFFE2E9E5), onSurfaceVariant = Color(0xFF52615A), surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE2E9E5), outline = Color(0xFF7B8A83), outlineVariant = Color(0xFFD3DCD7), error = Color(0xFFB3261E),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF63D3A6), onPrimary = Color(0xFF00382A), primaryContainer = Color(0xFF17493A), onPrimaryContainer = Color(0xFFC4F2DE),
    secondaryContainer = Color(0xFF26352F), onSecondaryContainer = Color(0xFFD3E3DB),
    tertiaryContainer = Color(0xFF574000), onTertiaryContainer = Color(0xFFFFE3A3),
    background = Color(0xFF0E1412), onBackground = Color(0xFFE3EAE6), surface = Color(0xFF0E1412), onSurface = Color(0xFFE3EAE6),
    surfaceVariant = Color(0xFF24302B), onSurfaceVariant = Color(0xFFA0B0A8), surfaceContainer = Color(0xFF18211D), surfaceContainerHigh = Color(0xFF1F2A25),
    surfaceContainerHighest = Color(0xFF26332D), outline = Color(0xFF7A8A82), outlineVariant = Color(0xFF2D3A34), error = Color(0xFFFFB4AB),
)

class MainActivity : ComponentActivity() {
    private var tab by mutableStateOf(0)
    private var detail by mutableStateOf<String?>(null)
    private var askSource by mutableStateOf(false)
    private var pending: () -> Unit = {}
    private var notifyOn by mutableStateOf(false)

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) switchNotify(true) else toast(tr("Уведомления запрещены в настройках телефона", "Notifications are blocked in the phone settings"))
    }
    private val sourceSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val todo = pending; pending = {}
        if (packageManager.canRequestPackageInstalls()) todo()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        tab = savedInstanceState?.getInt("tab") ?: 0
        detail = savedInstanceState?.getString("detail")
        notifyOn = Store.notify
        if (savedInstanceState == null) openFrom(intent)
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) Dark else Light) {
                val app = Store.catalog.apps.firstOrNull { it.id == detail }
                BackHandler(app != null || tab != 0) { if (app != null) detail = null else tab = 0 }
                val act = Actions(::install, ::launchApp, ::remove, ::openUrl, ::share, { detail = it.id }, ::installVersion, ::saveFile)
                if (app != null) DetailScreen(app, act) { detail = null }
                else MainScreen(tab, { tab = it }, act, notifyOn, ::toggleNotify) { refresh(true) }
                if (askSource) AlertDialog(
                    onDismissRequest = { askSource = false },
                    title = { Text(tr("Разрешите установку", "Allow installing")) },
                    text = { Text(tr("Android просит один раз разрешить «Депо» устанавливать приложения. Включите переключатель на следующем экране и вернитесь назад.", "Android asks once to allow Depo to install apps. Turn on the switch on the next screen and come back.")) },
                    confirmButton = {
                        TextButton({
                            askSource = false
                            sourceSettings.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                        }) { Text(tr("Открыть настройки", "Open settings")) }
                    },
                    dismissButton = { TextButton({ askSource = false }) { Text(tr("Отмена", "Cancel")) } },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); openFrom(intent) }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab); outState.putString("detail", detail)
    }

    override fun onResume() { super.onResume(); Store.rescan(); refresh(false) }

    private fun openFrom(i: Intent) {
        if (i.getBooleanExtra(CheckJob.OPEN_UPDATES, false)) { detail = null; tab = 2 }
        i.getStringExtra(CheckJob.OPEN_APP)?.let { id -> tab = 0; detail = id.ifEmpty { null } }
        // Ссылка вида …/depo/telemetry/ открывает страницу приложения
        i.data?.pathSegments?.getOrNull(1)?.let { id -> if (Store.catalog.apps.any { it.id == id }) detail = id }
    }

    private fun refresh(force: Boolean) { Store.scope.launch { Store.refresh(force) } }

    private fun install(apps: List<AppInfo>) = whenAllowed { run(apps) }

    private fun installVersion(a: AppInfo, r: Release) = whenAllowed { Store.scope.launch { Installer.install(a, r) } }

    private fun whenAllowed(f: () -> Unit) { if (packageManager.canRequestPackageInstalls()) f() else { pending = f; askSource = true } }

    /** APK в папку «Загрузки»; о готовности скажет уведомление системы. */
    private fun saveFile(a: AppInfo, r: Release) {
        if (Build.VERSION.SDK_INT < 29) return openUrl(r.url) // там для этой папки нужно отдельное разрешение
        val name = a.asset.removeSuffix(".apk") + "-" + r.version + ".apk"
        runCatching {
            getSystemService(DownloadManager::class.java).enqueue(
                DownloadManager.Request(Uri.parse(r.url)).setTitle("${a.name} ${r.version}").setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            )
            toast(tr("Скачивается в «Загрузки»: $name", "Downloading to Downloads: $name"))
        }.onFailure { openUrl(r.url) }
    }

    // Себя обновляем последним: система при этом закрывает «Депо»
    private fun run(apps: List<AppInfo>) { Store.scope.launch { apps.sortedBy { it.pkg == packageName }.forEach { Installer.install(it) } } }

    private fun launchApp(a: AppInfo) { Store.launchIntent(a)?.let { startActivity(it) } ?: toast(tr("У приложения нет своего экрана", "This app has no screen of its own")) }

    private fun remove(a: AppInfo) { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}"))) }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: android.content.ActivityNotFoundException) { toast(tr("Нет браузера", "No browser found")) }
    }

    private fun share(text: String) { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) }

    private fun toggleNotify(on: Boolean) {
        if (on && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        else switchNotify(on)
    }

    private fun switchNotify(on: Boolean) { Store.notify = on; notifyOn = on; CheckJob.sync(this) }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}

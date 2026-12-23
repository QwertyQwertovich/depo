package de.depo

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        CheckJob.sync(this)
    }
}

enum class Status { SOON, TOO_OLD, INSTALL, UPDATE, CURRENT }

/** Идущая установка: progress от 0 до 1, либо null, когда ждём систему. */
data class Work(val label: String, val progress: Float?)

object Store {
    private const val CATALOG_URL = "https://raw.githubusercontent.com/QwertyQwertovich/depo/main/catalog.json"
    private const val STALE_MS = 3600_000L
    lateinit var ctx: Context
        private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var catalog by mutableStateOf(Catalog(0, emptyList(), emptyList())); private set
    val releases = mutableStateMapOf<String, List<Release>>()
    val installed = mutableStateMapOf<String, String>()
    val work = mutableStateMapOf<String, Work>()
    val errors = mutableStateMapOf<String, String>()
    var refreshing by mutableStateOf(false); private set
    var offline by mutableStateOf(false); private set

    private val prefs get() = ctx.getSharedPreferences("store", Context.MODE_PRIVATE)
    private val catalogFile get() = File(ctx.filesDir, "catalog.json")
    private fun repoFile(repo: String) = File(ctx.filesDir, "rel_" + repo.replace('/', '_') + ".json")

    fun init(app: Context) {
        ctx = app
        val bundled = parseCatalog(app.assets.open("catalog.json").bufferedReader().use { it.readText() })
        val saved = runCatching { parseCatalog(catalogFile.readText()) }.getOrNull()
        catalog = if (saved != null && saved.rev > bundled.rev) saved else bundled
        catalog.apps.forEach { a ->
            runCatching { parseReleases(repoFile(a.repo).readText(), a) }.getOrNull()?.let { releases[a.id] = it }
        }
        rescan()
    }

    /** Что из каталога стоит на телефоне. */
    fun rescan() {
        catalog.apps.forEach { a ->
            val v = try { ctx.packageManager.getPackageInfo(a.pkg, 0).versionName ?: "0" } catch (_: PackageManager.NameNotFoundException) { null }
            if (v == null) installed.remove(a.pkg) else installed[a.pkg] = v
        }
    }

    fun latest(a: AppInfo) = releases[a.id]?.firstOrNull()

    fun status(a: AppInfo): Status {
        val have = installed[a.pkg]; val rel = latest(a)
        return when {
            have != null && rel != null && compareVersions(rel.version, have) > 0 && Build.VERSION.SDK_INT >= a.minSdk -> Status.UPDATE
            have != null -> Status.CURRENT
            rel == null -> Status.SOON
            Build.VERSION.SDK_INT < a.minSdk -> Status.TOO_OLD
            else -> Status.INSTALL
        }
    }

    fun updates() = catalog.apps.filter { status(it) == Status.UPDATE }

    fun launchIntent(a: AppInfo): Intent? = ctx.packageManager.getLaunchIntentForPackage(a.pkg)

    suspend fun refresh(force: Boolean) {
        if (refreshing) return
        if (!force && System.currentTimeMillis() - prefs.getLong("checked", 0) < STALE_MS) return
        refreshing = true
        try {
            withContext(Dispatchers.IO) {
                runCatching {
                    val text = get(CATALOG_URL) ?: return@runCatching
                    val c = parseCatalog(text)
                    if (c.rev > catalog.rev) { catalogFile.writeText(text); withContext(Dispatchers.Main) { catalog = c } }
                }
            }
            val ok = coroutineScope {
                catalog.apps.groupBy { it.repo }.map { (repo, apps) -> async(Dispatchers.IO) { loadRepo(repo, apps) } }.awaitAll()
            }
            offline = ok.none { it }
            if (ok.all { it }) prefs.edit().putLong("checked", System.currentTimeMillis()).apply()
            rescan()
        } finally { refreshing = false }
    }

    private suspend fun loadRepo(repo: String, apps: List<AppInfo>): Boolean {
        try {
            val text = get("https://api.github.com/repos/$repo/releases?per_page=100") ?: "[]" // 404: репозитория ещё нет
            val parsed = apps.associate { it.id to parseReleases(text, it) }
            repoFile(repo).writeText(text)
            withContext(Dispatchers.Main) { releases.putAll(parsed) }
            return true
        } catch (_: Exception) { }
        // Лимит API (60 запросов в час на адрес) исчерпан: номер последней версии виден и по обычной ссылке
        val single = apps.singleOrNull()?.takeIf { it.tagPrefix.isEmpty() } ?: return false
        return try {
            val tag = latestTag(repo) ?: return false
            val v = versionOf(tag, "")
            withContext(Dispatchers.Main) {
                val old = releases[single.id].orEmpty()
                if (old.none { it.version == v })
                    releases[single.id] = listOf(Release(v, "", "", "https://github.com/$repo/releases/download/$tag/${single.asset}", 0, "")) + old
            }
            true
        } catch (_: Exception) { false }
    }

    private fun latestTag(repo: String): String? {
        val c = open("https://github.com/$repo/releases/latest")
        c.instanceFollowRedirects = false
        try { return c.getHeaderField("Location")?.substringAfterLast("/tag/", "")?.ifEmpty { null } } finally { c.disconnect() }
    }

    fun open(url: String): HttpURLConnection {
        if (!url.startsWith("https://")) throw IOException(tr("Небезопасная ссылка", "Insecure link"))
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000; readTimeout = 30000
            setRequestProperty("User-Agent", "Depo-Android")
        }
    }

    /** Текст ответа; null при 404; исключение при остальных ошибках. */
    private fun get(url: String): String? {
        val c = open(url)
        try {
            return when (val code = c.responseCode) {
                200 -> c.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> throw IOException("HTTP $code")
            }
        } finally { c.disconnect() }
    }

    var notify: Boolean
        get() = prefs.getBoolean("notify", false)
        set(v) { prefs.edit().putBoolean("notify", v).apply() }

    /** Обновления, о которых ещё не сообщали. */
    fun takeUnannounced(): List<AppInfo> {
        val seen = JSONObject(prefs.getString("announced", "{}")!!)
        val fresh = updates().filter { seen.optString(it.id) != latest(it)?.version }
        fresh.forEach { seen.put(it.id, latest(it)?.version) }
        prefs.edit().putString("announced", seen.toString()).apply()
        return fresh
    }
}

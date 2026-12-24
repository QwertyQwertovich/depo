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
    private const val STALE_MS = 2 * 60_000L // чтобы возвраты в «Депо» не тратили лимит GitHub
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
        // о приложениях, которые уже были в каталоге, сообщать незачем
        if (!prefs.contains("known")) prefs.edit().putStringSet("known", catalog.apps.map { it.id }.toSet()).apply()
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
            val text = releasesJson(repo)
            val parsed = apps.associate { it.id to parseReleases(text, it) }
            withContext(Dispatchers.Main) { releases.putAll(parsed) }
            return true
        } catch (_: Exception) { }
        // Лимит API (60 запросов в час на адрес) исчерпан: номера версий видны и в ленте релизов, у неё лимита нет
        return try {
            val feed = parseFeed(get("https://github.com/$repo/releases.atom") ?: return false)
            withContext(Dispatchers.Main) { for (a in apps) releases[a.id] = mergeFeed(releases[a.id].orEmpty(), feed, a) }
            true
        } catch (_: Exception) { false }
    }

    /** Ответ GitHub API; если с прошлого раза ничего не менялось, берётся сохранённый. */
    private fun releasesJson(repo: String): String {
        val file = repoFile(repo); val key = "etag_$repo"
        val c = open("https://api.github.com/repos/$repo/releases?per_page=100")
        try {
            c.useCaches = false
            prefs.getString(key, null)?.let { if (file.exists()) c.setRequestProperty("If-None-Match", it) }
            return when (val code = c.responseCode) {
                200 -> c.inputStream.bufferedReader().use { it.readText() }.also { text ->
                    file.writeText(text); prefs.edit().putString(key, c.getHeaderField("ETag")).apply()
                }
                304 -> file.readText()
                404 -> "[]" // репозитория ещё нет
                else -> throw IOException("HTTP $code")
            }
        } finally { c.disconnect() }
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

    /** Приложения, которые появились в каталоге и о которых ещё не сообщали. Без релиза приложение ждёт следующей проверки. */
    fun takeNewApps(): List<AppInfo> {
        val known = prefs.getStringSet("known", emptySet()).orEmpty()
        val fresh = catalog.apps.filter { it.id !in known && latest(it) != null }
        if (fresh.isNotEmpty()) prefs.edit().putStringSet("known", known + fresh.map { it.id }).apply()
        return fresh.filter { it.pkg !in installed && Build.VERSION.SDK_INT >= it.minSdk }
    }

    /** Обновления, о которых ещё не сообщали. */
    fun takeUnannounced(): List<AppInfo> {
        val seen = JSONObject(prefs.getString("announced", "{}")!!)
        val fresh = updates().filter { seen.optString(it.id) != latest(it)?.version }
        fresh.forEach { seen.put(it.id, latest(it)?.version) }
        prefs.edit().putString("announced", seen.toString()).apply()
        return fresh
    }
}

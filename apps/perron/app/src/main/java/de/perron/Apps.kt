package de.perron

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.view.View
import android.widget.Toast
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors

class AppEntry(val info: LauncherActivityInfo, val key: String, val label: String, val icon: Bitmap) {
    val pkg: String get() = info.componentName.packageName
    val letter: String = letterOf(label)

    companion object {
        /** Section letter: Ё goes with Е, accents are dropped (but Й stays), everything else is "#". */
        fun letterOf(s: String): String {
            val c = s.firstOrNull { it.isLetterOrDigit() } ?: return "#"
            if (!c.isLetter()) return "#"
            val u = c.toString().uppercase(Locale.ROOT)
            if (u == "Ё") return "Е"
            if (Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CYRILLIC) return u
            return Normalizer.normalize(u, Normalizer.Form.NFD).take(1)
        }
    }
}

/** All launchable apps with icons and launch counts. Everything public runs on the main thread. */
object Apps {
    private lateinit var app: Context
    private lateinit var la: LauncherApps
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()
    private val counts by lazy { app.getSharedPreferences("launches", Context.MODE_PRIVATE) }

    var loaded = false; private set
    /** Alphabetical, grouped by letter. */
    var list: List<AppEntry> = emptyList(); private set
    @Volatile private var byKey: Map<String, AppEntry> = emptyMap()

    fun init(ctx: Context) {
        app = ctx.applicationContext
        la = app.getSystemService(LauncherApps::class.java)
        la.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(p: String, u: UserHandle) = reload(p)
            override fun onPackageAdded(p: String, u: UserHandle) = reload(p)
            override fun onPackageChanged(p: String, u: UserHandle) = reload(p)
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload(null)
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload(null)
        }, ui)
        reload(null)
    }

    fun listen(f: () -> Unit) { listeners += f }
    fun unlisten(f: () -> Unit) { listeners -= f }
    fun find(key: String) = byKey[key]

    /** [changed]: package whose cached icons must be drawn again. */
    private fun reload(changed: String?) {
        io.execute {
            val old = byKey
            val um = app.getSystemService(UserManager::class.java)
            val size = dp(56)
            val found = ArrayList<AppEntry>()
            for (user in la.profiles) for (i in runCatching { la.getActivityList(null, user) }.getOrDefault(emptyList())) {
                val key = i.componentName.flattenToShortString() + "#" + um.getSerialNumberForUser(user)
                val icon = old[key]?.takeIf { it.pkg != changed }?.icon ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b ->
                    runCatching { i.getBadgedIcon(0).apply { setBounds(0, 0, size, size) }.draw(Canvas(b)) }
                }
                found += AppEntry(i, key, i.label.toString().trim(), icon)
            }
            val col = Collator.getInstance(Locale("ru"))
            val sorted = found.sortedWith(Comparator<AppEntry> { a, b ->
                if (a.letter == b.letter) 0 else if (a.letter == "#") 1 else if (b.letter == "#") -1
                else col.compare(a.letter, b.letter).let { if (it != 0) it else a.letter.compareTo(b.letter) }
            }.thenComparator { a, b -> col.compare(a.label, b.label) })
            val map = sorted.associateBy { it.key }
            ui.post { list = sorted; byKey = map; loaded = true; listeners.toList().forEach { it() } }
        }
    }

    /** Launched apps with their number of launches, most launched first. */
    fun byFrequency(): List<Pair<AppEntry, Int>> = list.map { it to counts.getInt(it.key, 0) }.filter { it.second > 0 }.sortedByDescending { it.second }

    fun launch(ctx: Context, e: AppEntry, v: View?) {
        try {
            val o = v?.let { android.app.ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
            la.startMainActivity(e.info.componentName, e.info.user, null, o)
            counted(e)
        } catch (x: Exception) {
            Toast.makeText(ctx, tr("Не удалось открыть «${e.label}»", "Could not open ${e.label}"), Toast.LENGTH_SHORT).show()
        }
    }

    fun counted(e: AppEntry) = counts.edit().putInt(e.key, counts.getInt(e.key, 0) + 1).apply()

    fun details(ctx: Context, e: AppEntry) {
        runCatching { la.startAppDetailsActivity(e.info.componentName, e.info.user, null, null) }
            .onFailure { Toast.makeText(ctx, tr("Не удалось открыть сведения", "Could not open app info"), Toast.LENGTH_SHORT).show() }
    }

    /** Opens the system's own "delete this app?" question. */
    fun uninstall(ctx: Context, e: AppEntry) {
        ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", e.pkg, null)).putExtra(Intent.EXTRA_USER, e.info.user))
    }

    fun mainEntry(pkg: String): AppEntry? = list.firstOrNull { it.pkg == pkg && it.info.user == Process.myUserHandle() }
}

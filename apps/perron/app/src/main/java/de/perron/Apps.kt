package de.perron

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.view.View
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors

/** [stamp] changes when the app is updated: only then its name and icon are read again. */
class AppEntry(val cn: ComponentName, val user: UserHandle, val key: String, val label: String, val stamp: String, val icon: Bitmap) {
    val pkg: String get() = cn.packageName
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
    private var style = false // as last asked for; [neon] is the same for the io thread
    @Volatile private var neon = false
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
        style = Look.now.neon && Prefs(app).neonIcons; neon = style
        File(app.noBackupFilesDir, "apps-neon1.bin").delete() // from an earlier build
        reload(null)
    }

    /** Usual or neon icons, as the settings say; each kind has its own file. */
    fun restyle() {
        val want = Look.now.neon && Prefs(app).neonIcons
        if (want == style) return
        style = want
        io.execute { neon = want; cacheTried = false; known = emptyMap() }
        reload(null)
    }

    fun listen(f: () -> Unit) { listeners += f }
    fun unlisten(f: () -> Unit) { listeners -= f }
    fun find(key: String) = byKey[key]

    /**
     * Reading names and icons opens every installed app: seconds of work and hundreds of MB that stay in memory
     * until the process ends. So they are kept in a file and only new or updated apps are opened.
     * [changed]: package that must be read again.
     */
    private fun reload(changed: String?) {
        io.execute {
            if (!cacheTried) {
                cacheTried = true
                val c = runCatching { readCache(neon) }.getOrNull()
                if (!c.isNullOrEmpty()) show(c)
                else if (neon) runCatching { readCache(false) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { plain ->
                    // first time in neon: the usual icons at once, the redrawn ones a moment later
                    show(plain)
                    val lit = plain.map { AppEntry(it.cn, it.user, it.key, it.label, it.stamp, Neon.icon(it.icon)) }
                    show(lit); runCatching { writeCache(lit) }
                }
            }
            val old = known
            val um = app.getSystemService(UserManager::class.java)
            val found = ArrayList<AppEntry>()
            var fresh = false
            val probeNow = probe()
            val setupNow = setup()
            // another icon style or language: read all again
            val valid = probeNow == probeSeen && setupNow == setupSeen
            for (user in la.profiles) for (i in runCatching { la.getActivityList(null, user) }.getOrDefault(emptyList())) {
                val cn = i.componentName
                val key = cn.flattenToShortString() + "#" + um.getSerialNumberForUser(user)
                val stamp = i.applicationInfo.sourceDir ?: ""
                val was = old[key]?.takeIf { valid && it.stamp == stamp && it.pkg != changed }
                if (was != null) { found += was; continue }
                fresh = true
                found += AppEntry(cn, user, key, i.label.toString().trim(), stamp, draw(i).let { if (neon) Neon.icon(it) else it })
            }
            probeSeen = probeNow; setupSeen = setupNow
            if (!fresh && found.size == old.size && old.isNotEmpty()) return@execute
            val sorted = sort(found)
            show(sorted)
            runCatching { writeCache(sorted) }
        }
    }

    private fun draw(i: LauncherActivityInfo): Bitmap {
        val size = dp(ICON)
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b ->
            runCatching { i.getBadgedIcon(0).apply { setBounds(0, 0, size, size) }.draw(Canvas(b)) }
        }
    }

    private fun sort(l: List<AppEntry>): List<AppEntry> {
        val col = Collator.getInstance(Locale("ru"))
        return l.sortedWith(Comparator<AppEntry> { a, b ->
            if (a.letter == b.letter) 0 else if (a.letter == "#") 1 else if (b.letter == "#") -1
            else col.compare(a.letter, b.letter).let { if (it != 0) it else a.letter.compareTo(b.letter) }
        }.thenComparator { a, b -> col.compare(a.label, b.label) })
    }

    private fun show(sorted: List<AppEntry>) {
        val map = sorted.associateBy { it.key }
        known = map
        ui.post { list = sorted; byKey = map; loaded = true; listeners.toList().forEach { it() } }
    }

    // ---- the file with names and icons; used on the io thread only

    private const val ICON = 56
    private var cacheTried = false
    private var known: Map<String, AppEntry> = emptyMap()
    private var probeSeen = 0
    private var setupSeen = ""
    private fun file(neon: Boolean) = File(app.noBackupFilesDir, if (neon) "apps-neon2.bin" else "apps.bin")
    /** Names depend on the language, icons on the density and the system version. */
    private fun setup() = "1/${dp(ICON)}/${app.resources.configuration.locales.toLanguageTags()}/${Build.FINGERPRINT}"

    /** Look of one system icon: tells that the icon theme was changed. */
    private fun probe(): Int = runCatching {
        val i = la.getActivityList("com.android.settings", Process.myUserHandle()).first()
        val b = draw(i)
        IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }.contentHashCode()
    }.getOrDefault(0)

    private fun writeCache(l: List<AppEntry>) {
        val um = app.getSystemService(UserManager::class.java)
        val tmp = File(app.noBackupFilesDir, "apps.tmp")
        DataOutputStream(tmp.outputStream().buffered(1 shl 16)).use { o ->
            o.writeUTF(setupSeen); o.writeInt(probeSeen); o.writeInt(l.size)
            val png = ByteArrayOutputStream()
            for (e in l) {
                png.reset(); e.icon.compress(Bitmap.CompressFormat.PNG, 100, png)
                o.writeUTF(e.cn.flattenToString()); o.writeLong(um.getSerialNumberForUser(e.user))
                o.writeUTF(e.key); o.writeUTF(e.label); o.writeUTF(e.stamp)
                o.writeInt(png.size()); png.writeTo(o)
            }
        }
        tmp.renameTo(file(neon))
    }

    private fun readCache(neon: Boolean): List<AppEntry> {
        val um = app.getSystemService(UserManager::class.java)
        DataInputStream(file(neon).readBytes().inputStream()).use { d ->
            setupSeen = d.readUTF()
            if (setupSeen != setup()) return emptyList()
            probeSeen = d.readInt()
            return List(d.readInt()) {
                val cn = ComponentName.unflattenFromString(d.readUTF())!!; val user = um.getUserForSerialNumber(d.readLong())
                val key = d.readUTF(); val label = d.readUTF(); val stamp = d.readUTF()
                val b = ByteArray(d.readInt()).also { d.readFully(it) }
                user?.let { AppEntry(cn, it, key, label, stamp, BitmapFactory.decodeByteArray(b, 0, b.size)) }
            }.filterNotNull()
        }
    }

    /** Launched apps with their number of launches, most launched first. */
    fun byFrequency(): List<Pair<AppEntry, Int>> = list.map { it to counts.getInt(it.key, 0) }.filter { it.second > 0 }.sortedByDescending { it.second }

    fun launch(ctx: Context, e: AppEntry, v: View?) {
        try {
            val o = v?.let { android.app.ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
            la.startMainActivity(e.cn, e.user, null, o)
            counted(e)
        } catch (x: Exception) {
            Toast.makeText(ctx, tr("Не удалось открыть «${e.label}»", "Could not open ${e.label}"), Toast.LENGTH_SHORT).show()
        }
    }

    fun counted(e: AppEntry) = counts.edit().putInt(e.key, counts.getInt(e.key, 0) + 1).apply()

    fun details(ctx: Context, e: AppEntry) {
        runCatching { la.startAppDetailsActivity(e.cn, e.user, null, null) }
            .onFailure { Toast.makeText(ctx, tr("Не удалось открыть сведения", "Could not open app info"), Toast.LENGTH_SHORT).show() }
    }

    /** Opens the system's own "delete this app?" question. */
    fun uninstall(ctx: Context, e: AppEntry) {
        ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", e.pkg, null)).putExtra(Intent.EXTRA_USER, e.user))
    }

    fun mainEntry(pkg: String): AppEntry? = list.firstOrNull { it.pkg == pkg && it.user == Process.myUserHandle() }
}

package de.perron

import android.app.Application
import android.content.Context
import android.content.res.Resources
import android.graphics.drawable.GradientDrawable
import kotlin.math.roundToInt

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Look.load(this); Flow.load(this)
        Apps.init(this)
        LockService.sync(this) // however the process was started: update, reboot, restart after low memory
    }
}

val ACCENT: Int get() = Look.now.accent

fun dp(v: Float): Int = (v * Resources.getSystem().displayMetrics.density).roundToInt()
fun dp(v: Int): Int = dp(v.toFloat())
fun round(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var cols: Int
        get() = sp.getInt("cols", 4); set(v) = sp.edit().putInt("cols", v).apply()
    var rows: Int
        get() = sp.getInt("rows", 6); set(v) = sp.edit().putInt("rows", v).apply()
    var labels: Boolean
        get() = sp.getBoolean("labels", true); set(v) = sp.edit().putBoolean("labels", v).apply()
    var theme: String
        get() = sp.getString("theme", null) ?: "evening"; set(v) = sp.edit().putString("theme", v).apply()
    var neonIcons: Boolean
        get() = sp.getBoolean("neonIcons", true); set(v) = sp.edit().putBoolean("neonIcons", v).apply()
    /** Moving light in the neon theme. */
    var motion: Boolean
        get() = sp.getBoolean("motion", true); set(v) = sp.edit().putBoolean("motion", v).apply()
    /** Power saving: nothing moves and nothing measures by itself. */
    var saver: Boolean
        get() = sp.getBoolean("saver", false); set(v) = sp.edit().putBoolean("saver", v).apply()
    /** The last forecast as JSON. */
    var weather: String?
        get() = sp.getString("weather", null); set(v) = sp.edit().putString("weather", v).apply()
    /** Added to the noise reading, dB. */
    var noiseShift: Int
        get() = sp.getInt("noiseShift", 0); set(v) = sp.edit().putInt("noiseShift", v).apply()
    var askedNotes: Boolean
        get() = sp.getBoolean("askedNotes", false); set(v) = sp.edit().putBoolean("askedNotes", v).apply()
    /** Named sets of stops as JSON; until 0.5 there was only one set, in [stops]. */
    var sets: String?
        get() = sp.getString("sets", null); set(v) = sp.edit().putString("sets", v).apply()
    var set: Int
        get() = sp.getInt("set", 0); set(v) = sp.edit().putInt("set", v).apply()
    var stops: String?
        get() = sp.getString("stops", null); set(v) = sp.edit().putString("stops", v).apply()
    /** What the second list is sorted by: 0 = launches, otherwise time on screen over that many days. */
    var often: Int
        get() = sp.getInt("often", 0); set(v) = sp.edit().putInt("often", v).apply()
    var lock: Boolean
        get() = sp.getBoolean("lock", false); set(v) = sp.edit().putBoolean("lock", v).apply()
    var noteText: Boolean
        get() = sp.getBoolean("noteText", false); set(v) = sp.edit().putBoolean("noteText", v).apply()
    /** Home layout as JSON; null until the first start fills the grid. */
    var layout: String?
        get() = sp.getString("layout", null); set(v) = sp.edit().putString("layout", v).apply()
}

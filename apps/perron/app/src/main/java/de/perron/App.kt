package de.perron

import android.app.Application
import android.content.Context
import android.content.res.Resources
import android.graphics.drawable.GradientDrawable
import kotlin.math.roundToInt

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Apps.init(this)
        LockService.sync(this) // however the process was started: update, reboot, restart after low memory
    }
}

const val ACCENT = 0xFFFFC94A.toInt()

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
    var lock: Boolean
        get() = sp.getBoolean("lock", false); set(v) = sp.edit().putBoolean("lock", v).apply()
    var noteText: Boolean
        get() = sp.getBoolean("noteText", false); set(v) = sp.edit().putBoolean("noteText", v).apply()
    /** Home layout as JSON; null until the first start fills the grid. */
    var layout: String?
        get() = sp.getString("layout", null); set(v) = sp.edit().putString("layout", v).apply()
}

package de.perron

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.TextUtils
import android.view.*
import android.widget.*

/** A layer over the system lock screen. It never unlocks by itself: a swipe up asks the system for the PIN or fingerprint. */
class LockActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var notes: LinearLayout
    private lateinit var battery: TextView
    private lateinit var time: TextView
    private lateinit var date: TextView
    private lateinit var col: LinearLayout
    private var asking = false // the system PIN or fingerprint prompt is open
    private lateinit var torchBtn: ImageView
    private val ui = Handler(Looper.getMainLooper())
    private val km by lazy { getSystemService(KeyguardManager::class.java) }
    private val cams by lazy { getSystemService(CameraManager::class.java) }
    private val torchId by lazy {
        runCatching {
            cams.cameraIdList.firstOrNull { id ->
                cams.getCameraCharacteristics(id).run {
                    get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true && get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                }
            }
        }.getOrNull()
    }
    private var torch = false

    private val torchState = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, on: Boolean) { if (id == torchId) { torch = on; paintTorch() } }
    }
    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val p = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            battery.text = if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) tr("$p% · заряжается", "$p% · charging") else "$p%"
        }
    }
    private val tick = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = showTime()
    }
    private val refresh = Runnable { fillNotes() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        current = this
        prefs = Prefs(this)
        build()
        registerReceiver(power, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        registerReceiver(tick, IntentFilter(Intent.ACTION_TIME_TICK).apply { addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED) })
        cams.registerTorchCallback(torchState, ui)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (current === this) current = null
        unregisterReceiver(power); unregisterReceiver(tick)
        cams.unregisterTorchCallback(torchState)
        ui.removeCallbacksAndMessages(null)
    }

    override fun onStart() {
        super.onStart()
        Notes.onChange = { ui.removeCallbacks(refresh); ui.postDelayed(refresh, 150) }
        showTime(); fillNotes()
    }

    /** Also runs when the PIN prompt over this window goes away. */
    override fun onResume() { super.onResume(); asking = false; settle() }
    override fun onStop() { super.onStop(); Notes.onChange = null }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {}

    // ------------------------------------------------------------------ view

    private fun text(size: Float, color: Int = -1) = TextView(this).apply {
        textSize = size; setTextColor(color); gravity = Gravity.CENTER; setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
    }

    /** Follows the phone's 12/24-hour setting; the date is Russian like the rest of the app. */
    private fun showTime() {
        val now = java.util.Date()
        val f = if (android.text.format.DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm"
        time.text = java.text.SimpleDateFormat(f, java.util.Locale.US).format(now)
        date.text = java.text.SimpleDateFormat("EEEE, d MMMM", UI_LOCALE).format(now)
    }

    /** Moves the content with the finger; 0 = at rest. */
    private fun pull(up: Float) {
        val d = up.coerceAtLeast(0f)
        col.translationY = -d * 0.6f
        col.alpha = (1 - d / dp(320)).coerceIn(0f, 1f)
    }
    private fun settle() { col.animate().translationY(0f).alpha(1f).setDuration(180).start() }

    private fun build() {
        val root = SwipeUp(this)
        root.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x88000000.toInt(), 0x44000000, 0xAA000000.toInt()))
        val sensor = fingerSpot()
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        time = text(88f).apply { typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL) }
        col.addView(time, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(56) })
        date = text(18f)
        col.addView(date)
        battery = text(14f, 0xCCFFFFFF.toInt()).apply { setPadding(0, dp(4), 0, dp(20)) }
        col.addView(battery)
        notes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(notes) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { marginStart = dp(16); marginEnd = dp(16) })

        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(28), dp(12), dp(28), dp(4)) }
        fun btn(v: ImageView, name: String, f: () -> Unit) {
            v.contentDescription = name
            v.setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); f() }
            bar.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(v, LinearLayout.LayoutParams(dp(60), dp(60)))
                addView(text(12f).apply { text = name; setPadding(0, dp(4), 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val appIcon = runCatching { packageManager.getApplicationIcon(SVETOPIS) }.getOrNull()
        if (appIcon != null) btn(ImageView(this).apply { setImageDrawable(appIcon) }, tr("Светопись", "Svetopis")) { openSvetopis() }
        torchBtn = ImageView(this).apply { setImageResource(R.drawable.ic_torch); setPadding(dp(16), dp(16), dp(16), dp(16)) }
        if (torchId != null) btn(torchBtn, tr("Фонарик", "Torch")) {
            runCatching { cams.setTorchMode(torchId!!, !torch) }.onFailure { say(tr("Фонарик занят камерой", "The camera is using the torch")) }
        }
        btn(ImageView(this).apply { setImageResource(R.drawable.ic_camera); setPadding(dp(16), dp(16), dp(16), dp(16)); background = circle(0x66202830) }, tr("Камера", "Camera")) { openStock() }
        paintTorch()
        col.addView(bar, LinearLayout.LayoutParams(-1, -2))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        val hint = text(13f, 0xB3FFFFFF.toInt()).apply { text = if (sensor != null) tr("Палец на датчик или свайп вверх", "Finger on the sensor or swipe up") else tr("Свайп вверх, чтобы разблокировать", "Swipe up to unlock") }
        root.addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        val screen = android.graphics.Point().also { @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealSize(it) }
        if (sensor != null) root.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_finger); alpha = 0.85f
            x = (sensor.x - sensor.r).toFloat(); y = (sensor.y - sensor.r).toFloat()
        }, FrameLayout.LayoutParams(sensor.r * 2, sensor.r * 2))
        @Suppress("DEPRECATION")
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        @Suppress("DEPRECATION")
        root.setOnApplyWindowInsetsListener { _, i ->
            val bottom = i.systemWindowInsetBottom
            // the buttons end above the sensor, so a finger on it never presses one
            col.setPadding(0, i.systemWindowInsetTop, 0, if (sensor != null) screen.y - sensor.y + sensor.r + dp(28) else bottom + dp(44))
            hint.setPadding(0, 0, 0, bottom + dp(10))
            i
        }
        setContentView(root)
    }

    private class Spot(val x: Int, val y: Int, val r: Int)

    /** Android has no public call for the under-display sensor position, so it is known only for the owner's phone. */
    private fun fingerSpot() = if (Build.MODEL == "NX725J" && km.isDeviceSecure) Spot(630, 2503, 94) else null

    private fun circle(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }
    private fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun paintTorch() {
        torchBtn.background = circle(if (torch) ACCENT else 0x66202830)
        torchBtn.setColorFilter(if (torch) 0xFF101418.toInt() else -1)
    }

    private fun fillNotes() {
        notes.removeAllViews()
        for (x in Notes.list()) {
            val n = x.n.notification
            val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(x.n.packageName, 0)).toString() }.getOrDefault(x.n.packageName)
            val show = !km.isDeviceSecure || (prefs.noteText && !x.hidden)
            val title = if (show) n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty() else ""
            val body = if (show) n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty() else tr("Новое уведомление", "New notification")
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(0xAA182028.toInt(), 18f); setPadding(dp(14), dp(10), dp(14), dp(10)) }
            row.addView(ImageView(this).apply { setImageDrawable(runCatching { packageManager.getApplicationIcon(x.n.packageName) }.getOrNull()) }, LinearLayout.LayoutParams(dp(32), dp(32)))
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                fun line(s: String, size: Float, c: Int, lines: Int) { if (s.isNotBlank()) addView(TextView(context).apply { text = s; textSize = size; setTextColor(c); maxLines = lines; ellipsize = TextUtils.TruncateAt.END }) }
                line(app, 12f, 0xAAFFFFFF.toInt(), 1); line(title, 15f, -1, 1); line(body, 14f, 0xDDFFFFFF.toInt(), 2)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.setOnClickListener { n.contentIntent?.let { pi -> unlock { send(pi) } } }
            notes.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    private fun send(pi: android.app.PendingIntent) {
        val o = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        runCatching { pi.send(this, 0, null, null, null, null, o.toBundle()) }
    }

    // ------------------------------------------------------------------ actions

    /** Runs [then] and closes this layer after the system itself has unlocked the phone. */
    private fun unlock(then: () -> Unit = {}) {
        if (!km.isKeyguardLocked) { then(); close(); return }
        asking = true
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { then(); close() }
            override fun onDismissCancelled() { asking = false; settle() }
            override fun onDismissError() { asking = false; settle() }
        })
    }

    /** Leaves without an animation: the phone is already unlocked underneath. */
    fun close() {
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    private fun start(i: Intent): Boolean = runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

    private fun openSvetopis() {
        val secure = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE).setPackage(SVETOPIS)
        if (packageManager.resolveActivity(secure, 0) != null && start(secure)) return
        // an older version cannot work over the lock screen
        packageManager.getLaunchIntentForPackage(SVETOPIS)?.let { i -> unlock { start(i) } }
    }

    private fun openStock() {
        fun system(action: String): ComponentName? = packageManager.queryIntentActivities(Intent(action), PackageManager.MATCH_SYSTEM_ONLY)
            .firstOrNull()?.activityInfo?.let { ComponentName(it.packageName, it.name) }
        system(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE)?.let { if (start(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE).setComponent(it))) return }
        val c = system(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA) ?: return say(tr("Стандартная камера не найдена", "Stock camera not found"))
        unlock { start(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).setComponent(c)) }
    }

    /** Swipe up anywhere, unless it starts on a notification list that is long enough to scroll. */
    private inner class SwipeUp(ctx: Context) : FrameLayout(ctx) {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var x0 = 0f; private var y0 = 0f
        private var can = false; private var on = false
        private var vt: VelocityTracker? = null

        override fun onInterceptTouchEvent(e: MotionEvent) = track(e)
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked != MotionEvent.ACTION_DOWN) track(e); return true }

        /** The empty list must not claim the swipe for itself. */
        override fun requestDisallowInterceptTouchEvent(d: Boolean) { if (!can) super.requestDisallowInterceptTouchEvent(d) }

        private fun track(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.x; y0 = e.y; on = false
                    vt?.recycle(); vt = VelocityTracker.obtain()
                    val s = notes.parent as View
                    val scrolls = s.canScrollVertically(1) || s.canScrollVertically(-1)
                    can = !asking && !(scrolls && e.y > s.top && e.y < s.bottom)
                }
                MotionEvent.ACTION_MOVE -> {
                    val up = y0 - e.y
                    if (can && !on && up > slop && up > Math.abs(e.x - x0)) { on = true; col.animate().cancel() }
                    if (on) pull(up - slop)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (on) {
                    vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                    val v = -(vt?.yVelocity ?: 0f); val up = y0 - e.y
                    on = false
                    if (e.actionMasked == MotionEvent.ACTION_UP && v > -dp(100) && (up > dp(110) || (v > dp(500) && up > dp(30)))) unlock() else settle()
                    return true
                }
            }
            vt?.addMovement(e)
            return on
        }
    }

    companion object {
        const val SVETOPIS = "de.kadr"
        @SuppressLint("StaticFieldLeak") // cleared in onDestroy
        var current: LockActivity? = null
    }
}

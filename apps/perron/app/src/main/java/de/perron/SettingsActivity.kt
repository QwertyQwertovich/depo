package de.perron

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.WallpaperManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.*

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var col: LinearLayout
    private val look get() = Look.now
    private lateinit var ticker: Ticker
    private val scenes = ArrayList<View>()

    override fun onCreate(b: Bundle?) {
        Look.apply(this, R.style.AppThemeLight)
        Apps.restyle()
        super.onCreate(b)
        prefs = Prefs(this)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(32)); clipToPadding = false }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(col) })
        val back = look.screenBack()
        window.setBackgroundDrawable(back)
        window.statusBarColor = if (look.neon) 0 else look.back.first(); window.navigationBarColor = if (look.neon) 0 else look.back.last()
        ticker = Ticker { back.invalidateSelf(); scenes.forEach { it.invalidate() } }
        if (look.light) Look.darkIcons(window.decorView, true)
    }

    /** Rebuilt on every return, so the permission lines show their real state. */
    override fun onResume() { super.onResume(); LockService.sync(this); build(); ticker.start() }
    override fun onPause() { super.onPause(); ticker.stop() }

    private fun build() {
        scenes.clear()
        col.removeAllViews()
        col.addView(TextView(this).apply { text = tr("Настройки", "Settings"); textSize = 26f; setTextColor(look.text); look.glow(this, look.second, 14) })

        head(tr("Тема", "Theme"))
        themes()
        if (look.neon) switch(tr("Неоновые значки приложений", "Neon app icons"), prefs.neonIcons) { prefs.neonIcons = it; Apps.restyle() }
        if (look.neon) switch(tr("Переливы и движение", "Moving light"), prefs.motion) { prefs.motion = it; recreate() }
        head(tr("Неоновые обои", "Neon wallpapers"))
        walls()

        head(tr("Домашний экран", "Home screen"))
        val isHome = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
        access(tr("Лаунчер по умолчанию", "Default launcher"), isHome) {
            val rm = getSystemService(RoleManager::class.java)
            @Suppress("DEPRECATION")
            if (rm.isRoleAvailable(RoleManager.ROLE_HOME)) startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
            else open(Intent(Settings.ACTION_HOME_SETTINGS))
        }
        slider(tr("Столбцов", "Columns"), 3, 8, prefs.cols) { prefs.cols = it }
        slider(tr("Строк", "Rows"), 4, 12, prefs.rows) { prefs.rows = it }
        switch(tr("Подписи под иконками", "Labels under icons"), prefs.labels) { prefs.labels = it }

        head(tr("Экран блокировки", "Lock screen"))
        switch(tr("Свой экран блокировки", "Own lock screen"), prefs.lock) {
            prefs.lock = it
            if (it && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            LockService.sync(this); build()
        }
        if (prefs.lock) {
            val pkg = Uri.parse("package:$packageName")
            access(tr("Поверх других приложений (обязательно)", "Display over other apps (required)"), Settings.canDrawOverlays(this)) { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
            val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
            val me = ComponentName(this, Notes::class.java)
            access(tr("Показ уведомлений", "Show notifications"), listeners.split(':').any { ComponentName.unflattenFromString(it) == me }) {
                // straight to this app's own switch where Android has such a page
                if (Build.VERSION.SDK_INT < 30 || runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me.flattenToString())) }.isFailure) open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            access(tr("Работа без ограничений батареи", "Run without battery restrictions"), getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) { open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            switch(tr("Показывать текст уведомлений без разблокировки", "Show notification text without unlocking"), prefs.noteText) { prefs.noteText = it }
        }
    }

    private fun open(i: Intent) { runCatching { startActivity(i) }.onFailure { Toast.makeText(this, tr("Такого раздела на этом телефоне нет", "This phone has no such settings page"), Toast.LENGTH_SHORT).show() } }

    /** A row of small pictures of the lists in every theme. */
    private fun themes() {
        val row = LinearLayout(this).apply { clipChildren = false }
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setPadding(dp(20), 0, dp(8), 0); clipToPadding = false; clipChildren = false; addView(row) }
        for (l in Look.all(this)) {
            val on = l.id == look.id
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                contentDescription = l.name; isSelected = on
                addView(Sample(context, l, on), LinearLayout.LayoutParams(dp(84), dp(120)))
                addView(TextView(context).apply { text = l.name; textSize = 14f; gravity = Gravity.CENTER; setTextColor(if (on) ACCENT else look.text); setPadding(0, dp(8), 0, 0) })
                setOnClickListener { if (!on) { prefs.theme = l.id; recreate() } }
            }
            row.addView(card, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
            if (on) scroll.post { scroll.scrollTo(card.left - (scroll.width - card.width) / 2, 0) }
        }
        col.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); marginStart = -dp(20); marginEnd = -dp(20) }) // up to the screen edges
    }

    /** Pictures in the colours of the neon theme; a tap shows one full screen before anything is changed. */
    private fun walls() {
        val row = LinearLayout(this)
        val all = listOf(
            Triple(tr("Ночной трамвай", "Night tram"), SceneView(this, TramScene(this, 4)) as View) { live(TramWall::class.java) },
            Triple(tr("Схема линий", "Line map"), SceneView(this, LinesScene(this, 4)) as View) { live(LinesWall::class.java) },
            Triple(tr("Горизонт (фото)", "Horizon (still)"), ImageView(this).apply {
                setImageBitmap(BitmapFactory.decodeResource(resources, R.drawable.wall_horizon, BitmapFactory.Options().apply { inSampleSize = 4 })); scaleType = ImageView.ScaleType.CENTER_CROP
            } as View) { showWall(R.drawable.wall_horizon) })
        for ((name, pic, act) in all) {
            if (pic is SceneView) scenes += pic
            pic.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(16).toFloat()) }
            pic.clipToOutline = true
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = name
                addView(pic, LinearLayout.LayoutParams(dp(96), dp(200)))
                addView(TextView(context).apply { text = name; textSize = 13f; gravity = Gravity.CENTER; setTextColor(look.text); setPadding(0, dp(8), 0, 0) })
                setOnClickListener { act() }
            }
            row.addView(card, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
        }
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; setPadding(dp(20), 0, dp(8), 0); clipToPadding = false; addView(row) }
        col.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); marginStart = -dp(20); marginEnd = -dp(20) })
    }

    /** Android itself shows the moving wallpaper and asks where to put it. */
    private fun live(c: Class<out Wall>) = open(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, c)))

    private fun showWall(res: Int) {
        val d = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = FrameLayout(this)
        box.addView(ImageView(this).apply { setImageResource(res); scaleType = ImageView.ScaleType.CENTER_CROP; setOnClickListener { d.dismiss() } }, FrameLayout.LayoutParams(-1, -1))
        val bar = LinearLayout(this) // one low row: the pictures have their best part above it
        fun btn(s: String, width: Int, weight: Float, f: () -> Unit) = bar.addView(TextView(this).apply {
            text = s; textSize = 15f; setTextColor(-1); gravity = Gravity.CENTER; background = GlowBox(0xFF22F0FF.toInt(), dp(24).toFloat()); setOnClickListener { f() }
        }, LinearLayout.LayoutParams(width, dp(48), weight).apply { marginStart = dp(4); marginEnd = dp(4) })
        btn(tr("На главный", "Home"), 0, 1f) { d.dismiss(); setWall(res, WallpaperManager.FLAG_SYSTEM) }
        btn(tr("И на блокировку", "Home and lock"), 0, 1.25f) { d.dismiss(); setWall(res, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK) }
        btn("✕", dp(48), 0f) { d.dismiss() }
        (bar.getChildAt(2) as TextView).contentDescription = tr("Отмена", "Cancel")
        box.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(30)) })
        d.setContentView(box)
        d.window?.run { attributes = attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES } }
        d.show()
    }

    private fun setWall(res: Int, where: Int) {
        val app = applicationContext
        Thread {
            val ok = runCatching {
                val b = BitmapFactory.decodeResource(app.resources, res, BitmapFactory.Options().apply { inScaled = false })
                WallpaperManager.getInstance(app).setBitmap(b, null, true, where)
            }.isSuccess
            runOnUiThread { Toast.makeText(app, if (ok) tr("Обои поставлены", "Wallpaper set") else tr("Не удалось поставить обои", "Could not set the wallpaper"), Toast.LENGTH_SHORT).show() }
        }.start()
    }

    private class Sample(ctx: android.content.Context, private val l: Look, private val on: Boolean) : android.view.View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val back = l.solidBack().apply { cornerRadius = dp(16).toFloat() }
        override fun onDraw(c: Canvas) {
            back.setBounds(0, 0, width, height); back.draw(c)
            val d = resources.displayMetrics.density
            for (n in 0..3) {
                val y = d * (25.5f + n * 23); val col = l.mix(n / 3f)
                if (l.neon) p.setShadowLayer(5 * d, 0f, 0f, col)
                p.color = col; c.drawRoundRect(12 * d, y - 6 * d, 24 * d, y + 6 * d, 4 * d, 4 * d, p)
                p.clearShadowLayer()
                p.color = Look.alpha(l.text, 0xB0); c.drawRoundRect(32 * d, y - 2 * d, d * (72 - n % 2 * 12), y + 2 * d, 2 * d, 2 * d, p)
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = if (on) 3 * d else d
            p.color = if (on) ACCENT else Look.alpha(Look.now.text, 0x40)
            val i = p.strokeWidth / 2; c.drawRoundRect(i, i, width - i, height - i, 16 * d, 16 * d, p)
            p.style = Paint.Style.FILL
        }
    }

    private fun tint(on: Int, off: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(on, off))

    private fun head(s: String) = col.addView(TextView(this).apply { text = s; textSize = 15f; setTextColor(ACCENT); setPadding(0, dp(28), 0, dp(4)) })

    private fun access(s: String, ok: Boolean, f: () -> Unit) = col.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56)
        addView(TextView(context).apply { text = s; textSize = 17f; setTextColor(look.text) }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(context).apply { text = if (ok) "✓" else tr("Включить", "Turn on"); textSize = 16f; setTextColor(if (!ok) ACCENT else if (look.light) 0xFF1E8E4A.toInt() else 0xFF7BD88F.toInt()) })
        setOnClickListener { f() }
    })

    private fun switch(s: String, on: Boolean, f: (Boolean) -> Unit) = col.addView(Switch(this).apply {
        text = s; textSize = 17f; setTextColor(look.text); minHeight = dp(56); isChecked = on
        thumbTintList = tint(ACCENT, 0xFFA7B0B9.toInt()); trackTintList = tint(Look.alpha(ACCENT, 0x80), 0x80808A94.toInt())
        setOnCheckedChangeListener { _, v -> f(v) }
    }, LinearLayout.LayoutParams(-1, -2))

    private fun slider(s: String, min: Int, max: Int, now: Int, f: (Int) -> Unit) {
        val t = TextView(this).apply { text = "$s: $now"; textSize = 17f; setTextColor(look.text); setPadding(0, dp(12), 0, dp(4)) }
        col.addView(t)
        col.addView(SeekBar(this).apply {
            this.min = min; this.max = max; progress = now
            thumbTintList = ColorStateList.valueOf(ACCENT); progressTintList = thumbTintList; progressBackgroundTintList = ColorStateList.valueOf(look.muted)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { t.text = "$s: $p"; if (user) f(p) }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(-1, dp(40)))
    }
}

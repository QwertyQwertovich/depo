package de.perron

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var col: LinearLayout

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Prefs(this)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(32)) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(col) })
    }

    /** Rebuilt on every return, so the permission lines show their real state. */
    override fun onResume() { super.onResume(); LockService.sync(this); build() }

    private fun build() {
        col.removeAllViews()
        col.addView(TextView(this).apply { text = tr("Настройки", "Settings"); textSize = 26f; setTextColor(-1) })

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

    private fun head(s: String) = col.addView(TextView(this).apply { text = s; textSize = 15f; setTextColor(ACCENT); setPadding(0, dp(28), 0, dp(4)) })

    private fun access(s: String, ok: Boolean, f: () -> Unit) = col.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56)
        addView(TextView(context).apply { text = s; textSize = 17f; setTextColor(-1) }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(context).apply { text = if (ok) "✓" else tr("Включить", "Turn on"); textSize = 16f; setTextColor(if (ok) 0xFF7BD88F.toInt() else ACCENT) })
        setOnClickListener { f() }
    })

    private fun switch(s: String, on: Boolean, f: (Boolean) -> Unit) = col.addView(Switch(this).apply {
        text = s; textSize = 17f; setTextColor(-1); minHeight = dp(56); isChecked = on
        setOnCheckedChangeListener { _, v -> f(v) }
    }, LinearLayout.LayoutParams(-1, -2))

    private fun slider(s: String, min: Int, max: Int, now: Int, f: (Int) -> Unit) {
        val t = TextView(this).apply { text = "$s: $now"; textSize = 17f; setTextColor(-1); setPadding(0, dp(12), 0, dp(4)) }
        col.addView(t)
        col.addView(SeekBar(this).apply {
            this.min = min; this.max = max; progress = now
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { t.text = "$s: $p"; if (user) f(p) }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(-1, dp(40)))
    }
}

package de.perron

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

class HomeActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var root: Root
    private lateinit var grid: HomeGrid
    private lateinit var drawer: AppsPanel   // swipe up: alphabet
    private lateinit var board: Board         // swipe right: weather, departures
    private lateinit var tools: Tools         // swipe right twice: speed, noise, power saving
    private lateinit var often: AppsPanel    // swipe left: by launch count
    private lateinit var since: SincePage     // swipe left twice: time since the last start
    private lateinit var awm: AppWidgetManager
    private lateinit var host: AppWidgetHost
    private var pendingWidget = -1
    private var resizeBar: View? = null
    private var shownConfig = ""
    private var shownLook = ""
    private val io = Executors.newSingleThreadExecutor()
    private val ticker = Ticker { grid.shimmer(); drawer.shimmer(); often.shimmer(); pages().forEach { it.shimmer() } }
    private var shownMotion = false
    private val onApps: () -> Unit = { appsChanged() }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(b: Bundle?) {
        Look.apply(this, R.style.WallpaperThemeLight)
        shownLook = Look.now.id; shownMotion = Prefs(this).motion
        Apps.restyle()
        super.onCreate(b)
        prefs = Prefs(this)
        awm = AppWidgetManager.getInstance(this)
        host = AppWidgetHost(applicationContext, HOST_ID)
        pendingWidget = b?.getInt("pending", -1) ?: -1
        grid = HomeGrid(this)
        grid.cols = prefs.cols; grid.rows = prefs.rows
        grid.items = HomeItem.load(prefs.layout)
        drawer = AppsPanel(this, true, ::openFromPanel, ::panelHold)
        often = AppsPanel(this, false, ::openFromPanel, ::panelHold)
        board = Board(this); since = SincePage(this)
        tools = Tools(this) { // power saving switched: stop or start everything that moves, then draw once more
            Flow.load(this); ticker.stop(); ticker.start()
            grid.shimmer(); pages().forEach { it.shimmer() }
        }
        root = Root(this)
        root.isFocusableInTouchMode = true // so that the search field does not take the focus by itself
        root.addView(grid, FrameLayout.LayoutParams(-1, -1))
        root.addView(drawer, FrameLayout.LayoutParams(-1, -1))
        root.addView(board, FrameLayout.LayoutParams(-1, -1))
        root.addView(often, FrameLayout.LayoutParams(-1, -1))
        root.addView(tools, FrameLayout.LayoutParams(-1, -1))
        root.addView(since, FrameLayout.LayoutParams(-1, -1))
        @Suppress("DEPRECATION")
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        @Suppress("DEPRECATION")
        root.setOnApplyWindowInsetsListener { _, i ->
            val t = i.systemWindowInsetTop; val bt = i.systemWindowInsetBottom // with the keyboard
            root.insetTop(t)
            drawer.setEdge(dp(3)) // the system gives the edge back: see systemGestureExclusionRects in LetterIndex
            grid.setPadding(dp(8), t + dp(8), dp(8), i.stableInsetBottom + dp(8))
            drawer.setPadding(0, t, 0, bt); often.setPadding(0, t, 0, bt); pages().forEach { it.setPadding(0, t, 0, bt) }
            i
        }
        setContentView(root)
        // the cells' own size decides icon size, so rebuild whenever the grid is resized
        grid.addOnLayoutChangeListener { _, l, t, r, bt, ol, ot, or, ob -> if (r - l != or - ol || bt - t != ob - ot) grid.post { rebuild() } }
        // widget ids that were allocated but never placed (cancelled set-up, crash)
        val used = grid.items.map { it.widgetId }.toSet() + pendingWidget
        host.appWidgetIds.filter { it !in used }.forEach { host.deleteAppWidgetId(it) }
        Apps.listen(onApps)
        if (Apps.loaded) appsChanged()
        root.post { openAsked(intent) }
    }

    private fun pages() = listOf(board, tools, since)

    /** From the notification of the count straight to its page. */
    private fun openAsked(i: Intent?): Boolean {
        if (i?.getBooleanExtra(Since.EXTRA, false) != true) return false
        i.removeExtra(Since.EXTRA); root.showSince(); return true
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("pending", pendingWidget) }
    override fun onStart() { super.onStart(); runCatching { host.startListening() } }
    override fun onStop() { super.onStop(); runCatching { host.stopListening() } }
    override fun onDestroy() { super.onDestroy(); Apps.unlisten(onApps); io.shutdownNow() }

    override fun onResume() {
        super.onResume()
        LockService.sync(this)
        if (shownLook != prefs.theme || shownMotion != prefs.motion) return recreate()
        ticker.start()
        if (shownConfig != configKey()) rebuild()
        often.refresh()
        root.wake()
    }

    override fun onPause() { super.onPause(); ticker.stop(); pages().forEach { it.leave() } }

    override fun onRequestPermissionsResult(rc: Int, names: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(rc, names, res)
        // refused for good: the system does not ask any more, only its settings help
        if ((rc == Board.REQ_PLACE || rc == Tools.REQ_MIC) && res.isNotEmpty() && res.none { it == 0 } && !shouldShowRequestPermissionRationale(names[0]))
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
    }

    /** Home pressed while already here. */
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); endResize(); if (!openAsked(i)) root.closePanels() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (resizeBar != null) endResize() else if (!root.searchBack()) root.closeTop() }

    private fun configKey() = "${prefs.cols}x${prefs.rows}/${prefs.labels}/${prefs.neonIcons}"
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------------ home screen

    private fun save() { prefs.layout = HomeItem.save(grid.items) }

    private fun appsChanged() {
        if (prefs.layout == null) firstFill()
        rebuild(); drawer.refresh(); often.refresh()
    }

    /** First start: phone, messages, browser and cameras in the bottom row. */
    private fun firstFill() {
        val pm = packageManager
        val wanted = listOf(
            Intent(Intent.ACTION_DIAL), Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:")),
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com"))
        ).mapNotNull { pm.resolveActivity(it, 0)?.activityInfo?.packageName } + LockActivity.SVETOPIS
        wanted.distinct().mapNotNull { Apps.mainEntry(it) }.take(grid.cols).forEachIndexed { n, e -> grid.items += HomeItem(e.key, -1, n, grid.rows - 1) }
        save()
    }

    private fun rebuild() {
        if (grid.width == 0 || !Apps.loaded) return
        val before = shownConfig
        shownConfig = configKey()
        val lost = grid.resize(prefs.cols, prefs.rows)
        if (lost > 0 && before != shownConfig) toast(tr("Не поместилось на сетку: $lost. Увеличь сетку, и они вернутся", "Did not fit on the grid: $lost. Make the grid larger and they will come back"))
        grid.items.removeAll { it.key != null && Apps.find(it.key) == null && gone(it.key) }
        grid.removeAllViews()
        for (i in grid.items) {
            if (i.x < 0) continue
            val v = if (i.isWidget) widgetView(i) else Apps.find(i.key!!)?.let { e -> appView(e, i.x) }
            // a temporarily unavailable app keeps its place in the saved layout but is not drawn
            v?.let { it.tag = i; grid.addView(it) }
        }
        save()
    }

    /** True when the app is really uninstalled, not just disabled or on hold. */
    private fun gone(key: String) = runCatching { packageManager.getApplicationInfo(key.substringBefore('/'), 0) }.isFailure

    private fun appView(e: AppEntry, x: Int): View = AppCell(this, e, prefs.labels, grid.cellW, grid.cellH, if (Look.now.neon) Look.now.mix(x / (grid.cols - 1f)) else 0).apply { setOnClickListener { Apps.launch(context, e, it) } }

    private fun widgetView(i: HomeItem): View {
        val info = awm.getAppWidgetInfo(i.widgetId)
            ?: return TextView(this).apply { text = tr("Виджет недоступен", "Widget unavailable"); gravity = Gravity.CENTER; setTextColor(-1); background = round(0x66000000, 16f) }
        return host.createView(applicationContext, i.widgetId, info).also { sendSize(it, i) }
    }

    private fun sendSize(v: android.appwidget.AppWidgetHostView, i: HomeItem) {
        val d = resources.displayMetrics.density
        val w = grid.cellW * i.w / d; val h = grid.cellH * i.h / d
        if (Build.VERSION.SDK_INT >= 31) v.updateAppWidgetSize(Bundle(), listOf(SizeF(w, h)))
        else @Suppress("DEPRECATION") v.updateAppWidgetSize(null, w.toInt(), h.toInt(), w.toInt(), h.toInt())
    }

    private fun addApp(e: AppEntry, at: IntArray? = null) {
        val p = at?.takeIf { grid.free(it[0], it[1], 1, 1) } ?: grid.findSpot(1, 1) ?: return toast(tr("На домашнем экране нет места", "No room on the home screen"))
        grid.items += HomeItem(e.key, -1, p[0], p[1])
        rebuild()
    }

    private fun remove(i: HomeItem) {
        grid.items.remove(i)
        if (i.isWidget) host.deleteAppWidgetId(i.widgetId)
        rebuild()
    }

    private fun itemMenu(i: HomeItem) {
        val v = grid.viewOf(i) ?: return
        val m = PopupMenu(this, v)
        if (i.isWidget) m.menu.add(tr("Изменить размер", "Resize")).setOnMenuItemClickListener { startResize(i); true }
        else Apps.find(i.key!!)?.let { e -> m.menu.add(tr("О приложении", "App info")).setOnMenuItemClickListener { Apps.details(this, e); true } }
        m.menu.add(tr("Убрать с экрана", "Remove from screen")).setOnMenuItemClickListener { remove(i); true }
        i.key?.let { Apps.find(it) }?.let { e -> m.menu.add(tr("Удалить приложение", "Uninstall app")).setOnMenuItemClickListener { Apps.uninstall(this, e); true } }
        m.show()
    }

    private fun blankMenu(cell: IntArray?) {
        AlertDialog.Builder(this).setItems(arrayOf(tr("Добавить приложение", "Add app"), tr("Добавить виджет", "Add widget"), tr("Обои", "Wallpaper"), tr("Настройки", "Settings"))) { _, n ->
            when (n) {
                0 -> pickApp(cell)
                1 -> pickWidget()
                2 -> runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), tr("Обои", "Wallpaper"))) }
                3 -> startActivity(Intent(this, SettingsActivity::class.java))
            }
        }.show()
    }

    private fun pickApp(cell: IntArray?) {
        val l = Apps.list
        AlertDialog.Builder(this).setTitle(tr("Приложение", "App")).setItems(l.map { it.label }.toTypedArray()) { _, n -> addApp(l[n], cell) }.show()
    }

    private fun openFromPanel(e: AppEntry, v: View) { Apps.launch(this, e, v); root.postDelayed({ root.closePanels(false) }, 400) }

    /** Long press in a list: the icon can now be dragged to the home screen; let go at once for the menu. */
    private fun panelHold(e: AppEntry, v: View) = root.carryFromPanel(e, v)

    private fun panelMenu(e: AppEntry, v: View) {
        PopupMenu(this, v, Gravity.CENTER_HORIZONTAL).apply {
            menu.add(tr("На домашний экран", "To home screen")).setOnMenuItemClickListener { root.closePanels(); addApp(e); true }
            menu.add(tr("О приложении", "App info")).setOnMenuItemClickListener { Apps.details(this@HomeActivity, e); true }
            menu.add(tr("Удалить приложение", "Uninstall app")).setOnMenuItemClickListener { Apps.uninstall(this@HomeActivity, e); true }
        }.show()
    }

    // ------------------------------------------------------------------ widgets

    private fun pickWidget() {
        val pm = packageManager
        val d = resources.displayMetrics.densityDpi
        val col = java.text.Collator.getInstance(java.util.Locale("ru"))
        val all = awm.installedProviders.map { p ->
            val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p.provider.packageName, 0)).toString() }.getOrDefault(p.provider.packageName)
            Triple(p, app, p.loadLabel(pm) ?: "")
        }.sortedWith { a, b -> col.compare(a.second, b.second).let { if (it != 0) it else col.compare(a.third, b.third) } }
        if (all.isEmpty()) return toast(tr("Виджетов нет", "No widgets"))
        val a = object : BaseAdapter() {
            override fun getCount() = all.size
            override fun getItem(p: Int) = all[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, old: View?, parent: ViewGroup): View {
                val (info, app, name) = all[p]
                val v = (old as? LinearLayout) ?: LinearLayout(this@HomeActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(10))
                    addView(ImageView(context), LinearLayout.LayoutParams(dp(96), dp(72)))
                    addView(TextView(context).apply { textSize = 16f; setTextColor(-1); setPadding(dp(16), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                val (w, h) = spanOf(info)
                (v.getChildAt(1) as TextView).text = "$name\n$app, $w×$h"
                val img = v.getChildAt(0) as ImageView
                img.setImageDrawable(null); img.tag = info
                io.execute {
                    val pic = runCatching { info.loadPreviewImage(this@HomeActivity, d) }.getOrNull() ?: runCatching { info.loadIcon(this@HomeActivity, d) }.getOrNull()
                    runOnUiThread { if (img.tag === info) img.setImageDrawable(pic) }
                }
                return v
            }
        }
        AlertDialog.Builder(this).setTitle(tr("Виджет", "Widget")).setAdapter(a) { _, n -> addWidget(all[n].first) }.show()
    }

    /** minWidth/minHeight are in pixels here. */
    private fun spanOf(p: AppWidgetProviderInfo) = Pair(
        ceil(p.minWidth / grid.cellW).toInt().coerceIn(1, grid.cols), ceil(p.minHeight / grid.cellH).toInt().coerceIn(1, grid.rows))

    private fun addWidget(p: AppWidgetProviderInfo) {
        val (w, h) = spanOf(p)
        if (grid.findSpot(w, h) == null && grid.findSpot(1, 1) == null) return toast(tr("На домашнем экране нет места", "No room on the home screen"))
        dropPending()
        val id = host.allocateAppWidgetId()
        pendingWidget = id
        if (awm.bindAppWidgetIdIfAllowed(id, p.profile, p.provider, null)) configure(id)
        else @Suppress("DEPRECATION") startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, p.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, p.profile), REQ_BIND)
    }

    private fun configure(id: Int) {
        val p = awm.getAppWidgetInfo(id) ?: return dropPending()
        val optional = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL or AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
        if (p.configure == null || p.widgetFeatures and optional == optional) return place(id)
        val o = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        runCatching { host.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, o.toBundle()) }.onFailure { place(id) }
    }

    private fun place(id: Int) {
        val p = awm.getAppWidgetInfo(id) ?: return dropPending()
        val (w, h) = spanOf(p)
        var span = intArrayOf(w, h)
        val at = grid.findSpot(w, h) ?: run { span = intArrayOf(1, 1); grid.findSpot(1, 1) }
        if (at == null) { dropPending(); return toast(tr("На домашнем экране нет места", "No room on the home screen")) }
        pendingWidget = -1
        val i = HomeItem(null, id, at[0], at[1], span[0], span[1])
        grid.items += i
        rebuild()
        if (span[0] != w || span[1] != h) toast(tr("Для полного размера $w×$h не хватило места", "Not enough room for the full $w×$h size"))
        startResize(i)
    }

    private fun dropPending() { if (pendingWidget >= 0) host.deleteAppWidgetId(pendingWidget); pendingWidget = -1 }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        val id = pendingWidget
        if (id < 0 || (rc != REQ_BIND && rc != REQ_CONFIG)) return
        when {
            res != RESULT_OK -> dropPending()
            rc == REQ_BIND -> configure(id)
            else -> root.post { place(id) }
        }
    }

    /** Bar with − and + for width and height; the widget changes at once. */
    private fun startResize(i: HomeItem) {
        endResize()
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER; background = round(Look.now.surface, 20f); setPadding(dp(8), dp(6), dp(8), dp(6)); isClickable = true }
        fun btn(s: String, f: () -> Unit) = bar.addView(TextView(this).apply {
            text = s; textSize = 20f; setTextColor(ACCENT); gravity = Gravity.CENTER; minWidth = dp(44); minHeight = dp(48); setOnClickListener { f() }
        })
        val texts = ArrayList<TextView>()
        fun upd() {
            texts[0].text = tr("Ширина ${i.w}", "Width ${i.w}"); texts[1].text = tr("Высота ${i.h}", "Height ${i.h}")
            grid.setTarget(intArrayOf(i.x, i.y, i.w, i.h))
        }
        fun by(dw: Int, dh: Int) {
            val w = i.w + dw; val h = i.h + dh
            if (w < 1 || h < 1) return
            // grow to the right or down first, then to the left or up
            val at = listOf(intArrayOf(i.x, i.y), intArrayOf(i.x - maxOf(dw, 0), i.y - maxOf(dh, 0))).firstOrNull { grid.free(it[0], it[1], w, h, i) }
                ?: return Toast.makeText(this, tr("Рядом нет места", "No room next to it"), Toast.LENGTH_SHORT).show()
            i.x = at[0]; i.y = at[1]; i.w = w; i.h = h
            (grid.viewOf(i) as? android.appwidget.AppWidgetHostView)?.let { sendSize(it, i) }
            grid.requestLayout(); save(); upd()
        }
        fun label() = TextView(this).apply { setTextColor(Look.now.text); textSize = 14f; gravity = Gravity.CENTER }.also { texts += it; bar.addView(it) }
        btn("−") { by(-1, 0) }; label(); btn("+") { by(1, 0) }
        btn("−") { by(0, -1) }; label(); btn("+") { by(0, 1) }
        btn("✓") { endResize() }
        upd()
        // the bar goes to the half of the screen the widget does not cover
        val low = i.y + i.h / 2f > grid.rows / 2f
        root.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or if (low) Gravity.TOP else Gravity.BOTTOM).apply { topMargin = dp(56); bottomMargin = dp(56) })
        resizeBar = bar
    }

    private fun endResize() { resizeBar?.let { root.removeView(it) }; resizeBar = null; grid.setTarget(null) }

    // ------------------------------------------------------------------ gestures

    /** Swipes for the panels, long press and dragging of home items. */
    private inner class Root(ctx: Context) : FrameLayout(ctx) {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private var vt: VelocityTracker? = null
        private var sx = 0f; private var sy = 0f
        private var panel: View? = null       // being moved by the finger
        private var from = 0f                 // openness of the panel when the finger took it
        private var drag: HomeItem? = null
        private var dragView: View? = null
        private var moved = false
        private var ignore = false            // this gesture belongs to a child
        private var eaten = false             // a swipe that leads nowhere: must not end as a tap on what lies under it
        private var carry: AppEntry? = null   // app being dragged out of a list
        private var carryRow: View? = null
        private var ghost: ImageView? = null
        private var lx = 0f; private var ly = 0f // where the finger is
        private var zones: LinearLayout? = null
        private var zone = -1
        private var topInset = 0
        private var anim: ValueAnimator? = null
        private val hold = Runnable { onHold() }

        private fun size(p: View) = (if (p === drawer) height else width).coerceAtLeast(1).toFloat()
        /** From the left: weather, and over it speed and noise. From the right: launch counts, and over them the count. */
        private fun side(p: View) = if (p === board || p === tools) -1 else 1
        private fun openness(p: View) = if (p.visibility != VISIBLE) 0f else 1 - (if (p === drawer) p.translationY else p.translationX * side(p)) / size(p)
        private fun setOpen(p: View, f: Float) {
            val s = (1 - f.coerceIn(0f, 1f)) * size(p)
            if (p === drawer) p.translationY = s else p.translationX = s * side(p)
            p.visibility = if (f <= 0f) INVISIBLE else VISIBLE
            if (f <= 0f) { if (p is AppsPanel) p.leave() else (p as Page).leave() } else (p as? Page)?.enter()
            // a page may lie over another one: the lower layers fade out below it
            drawer.alpha = 1 - openness(often); often.alpha = 1 - openness(since); board.alpha = 1 - openness(tools)
            if (board.alpha <= 0f) board.leave() else if (board.visibility == VISIBLE) board.enter()
            val most = panels.maxOf { openness(it) }
            grid.alpha = 1 - most
            if (Look.now.light) Look.darkIcons(this, most > 0.9f)
        }
        private fun settle(p: View, open: Boolean) {
            anim?.cancel()
            if (!open || p !== drawer) drawer.leave()
            val a = openness(p); val b = if (open) 1f else 0f
            anim = ValueAnimator.ofFloat(a, b).apply {
                duration = (120 + 160 * abs(b - a)).toLong(); interpolator = DecelerateInterpolator()
                addUpdateListener { setOpen(p, it.animatedValue as Float) }
                start()
            }
        }
        /** The upper ones first. */
        private val panels = listOf(since, tools, often, board, drawer)
        private fun opened() = panels.firstOrNull { it.visibility == VISIBLE }

        fun closePanels(animate: Boolean = true) {
            anim?.cancel()
            val p = opened() ?: return
            for (o in panels) if (o !== p && o.visibility == VISIBLE) setOpen(o, 0f)
            if (animate) settle(p, false) else setOpen(p, 0f)
        }

        /** The pages sleep while something covers the launcher. */
        fun wake() { (opened() as? Page)?.enter() }

        /** The count lies over the launch counts, as if swiped there. */
        fun showSince() { anim?.cancel(); for (o in panels) if (o !== often && o !== since) setOpen(o, 0f); setOpen(often, 1f); since.top(); setOpen(since, 1f) }

        /** Back while searching only ends the search. */
        fun searchBack() = opened() === drawer && drawer.back()

        /** Back: only the upper list closes. */
        fun closeTop() { opened()?.let { settle(it, false) } }

        private fun scrollsUnder(v: View, x: Float, y: Float): Boolean {
            if (v.canScrollVertically(1) || v.canScrollVertically(-1)) return true
            if (v is ViewGroup) for (n in 0 until v.childCount) {
                val c = v.getChildAt(n); val cx = x + v.scrollX - c.left; val cy = y + v.scrollY - c.top
                if (c.visibility == VISIBLE && cx >= 0 && cy >= 0 && cx < c.width && cy < c.height && scrollsUnder(c, cx, cy)) return true
            }
            return false
        }

        private fun onHold() {
            if (opened() != null || resizeBar != null) return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val i = grid.itemAt(sx, sy)?.takeIf { grid.viewOf(it) != null }
            if (i == null) { ignore = true; blankMenu(grid.cellAt(sx, sy)); return }
            drag = i; moved = false
            dragView = grid.viewOf(i)!!.also { it.bringToFront(); it.animate().scaleX(1.08f).scaleY(1.08f).setDuration(100).start() }
        }

        override fun requestDisallowInterceptTouchEvent(d: Boolean) {
            if (d) removeCallbacks(hold)
            if (carry != null) return
            super.requestDisallowInterceptTouchEvent(d)
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean = track(e)

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked != MotionEvent.ACTION_DOWN) track(e); return true }

        /** Returns true once the gesture is ours. */
        private fun track(e: MotionEvent): Boolean {
            lx = e.x; ly = e.y
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    anim?.takeIf { it.isRunning }?.end()
                    vt?.recycle(); vt = VelocityTracker.obtain()
                    sx = e.x; sy = e.y; panel = null; drag = null; ignore = false; eaten = false
                    if (opened() == null && resizeBar == null) postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - sx; val dy = e.y - sy
                    if (carry != null) carryTo()
                    else if (drag != null) dragTo(dx, dy)
                    else if (panel == null && !ignore && (abs(dx) > slop || abs(dy) > slop)) {
                        removeCallbacks(hold)
                        if (resizeBar == null) pick(dx, dy)
                        if (panel == null) { ignore = true; eaten = resizeBar == null && nowhere(dx, dy) }
                        else {
                            from = openness(panel!!)
                            // count from where the slop ended, not from here: after a slow frame one event may carry the whole swipe
                            if (panel === drawer) sy += if (dy > 0) slop else -slop else sx += if (dx > 0) slop else -slop
                        }
                    }
                    panel?.let { p -> setOpen(p, from - (if (p === drawer) e.y - sy else (e.x - sx) * side(p)) / size(p)) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(hold)
                    vt?.addMovement(e)
                    val ours = panel != null || drag != null || carry != null || eaten
                    panel?.let { p ->
                        vt?.computeCurrentVelocity(1000)
                        val v = -((if (p === drawer) vt?.yVelocity else vt?.xVelocity) ?: 0f) * side(p)
                        settle(p, if (abs(v) > dp(300)) v > 0 else openness(p) > 0.5f)
                    }
                    if (drag != null) drop(e.actionMasked == MotionEvent.ACTION_CANCEL)
                    if (carry != null) dropCarry(e.actionMasked == MotionEvent.ACTION_CANCEL)
                    panel = null; drag = null
                    vt?.recycle(); vt = null
                    return ours
                }
            }
            vt?.addMovement(e)
            return panel != null || drag != null || carry != null || eaten
        }

        /** Which panel, if any, this swipe moves. */
        private fun pick(dx: Float, dy: Float) {
            val vertical = abs(dy) > abs(dx)
            when (opened()) {
                null -> if (vertical && dy < 0 && !scrollsUnder(grid, sx, sy)) panel = drawer.also { it.list.setSelection(0) } // kept up to date by appsChanged
                    else if (!vertical) panel = if (dx > 0) board.also { it.top() } else often.also { it.refresh(); it.list.setSelection(0) }
                drawer -> if (!vertical && dx < 0) panel = often.also { it.refresh(); it.list.setSelection(0) }
                    else if (vertical && dy > 0 && !drawer.list.canScrollList(-1) && sx < width - drawer.index.strip) panel = drawer
                board -> if (!vertical && !board.ownSwipe(sx, sy, dx)) panel = if (dx < 0) board else tools.also { it.top() }
                often -> if (!vertical) panel = if (dx > 0) often else since.also { it.top() }
                tools -> if (!vertical && dx < 0) panel = tools
                since -> if (!vertical && dx > 0) panel = since
            }
        }

        /** No panel took this swipe and nothing under the finger scrolls that way. */
        private fun nowhere(dx: Float, dy: Float): Boolean {
            val vertical = abs(dy) > abs(dx)
            return when (opened()) {
                null -> vertical && !scrollsUnder(grid, sx, sy)
                drawer -> !vertical && sx < width - drawer.index.strip
                board -> !vertical && !board.ownSwipe(sx, sy, dx)
                else -> !vertical
            }
        }

        private fun dropCell(): IntArray? {
            val i = drag ?: return null; val v = dragView ?: return null
            val x = ((v.x - grid.paddingLeft) / grid.cellW).roundToInt().coerceIn(0, grid.cols - i.w)
            val y = ((v.y - grid.paddingTop) / grid.cellH).roundToInt().coerceIn(0, grid.rows - i.h)
            return intArrayOf(x, y)
        }

        private fun dragTo(dx: Float, dy: Float) {
            if (!moved && abs(dx) < slop && abs(dy) < slop) return
            val i = drag ?: return
            if (!moved) { moved = true; showZones(tr("Убрать с экрана", "Remove from screen"), i.key?.let { Apps.find(it) } != null) }
            hoverZone()
            dragView?.let { it.translationX = dx; it.translationY = dy }
            val (x, y) = dropCell() ?: return
            grid.setTarget(if (zone >= 0) null else if (grid.free(x, y, i.w, i.h, i) || swapWith(x, y) != null) intArrayOf(x, y, i.w, i.h) else null)
        }

        /** An item of the same size exactly under the finger changes places with the dragged one. */
        private fun swapWith(x: Int, y: Int): HomeItem? {
            val i = drag ?: return null
            return grid.items.firstOrNull { it !== i && it.x == x && it.y == y && it.w == i.w && it.h == i.h }
        }

        private fun drop(cancelled: Boolean) {
            val i = drag ?: return; val v = dragView ?: return
            val c = dropCell()
            grid.setTarget(null)
            val z = hideZones()
            v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
            if (moved && !cancelled && z == 0) { dragView = null; remove(i); return }
            if (moved && !cancelled && z == 1) i.key?.let { Apps.find(it) }?.let { Apps.uninstall(this@HomeActivity, it) }
            else if (moved && !cancelled && c != null) {
                val other = swapWith(c[0], c[1])
                if (other != null) { other.x = i.x; other.y = i.y; i.x = c[0]; i.y = c[1] }
                else if (grid.free(c[0], c[1], i.w, i.h, i)) { i.x = c[0]; i.y = c[1] }
                save()
            }
            v.translationX = 0f; v.translationY = 0f
            grid.requestLayout()
            dragView = null
            if (!moved && !cancelled) itemMenu(i)
        }

        // ---- dragging an app out of a list

        fun carryFromPanel(e: AppEntry, v: View) {
            carry = e; carryRow = v; moved = false
            sx = lx; sy = ly
        }

        private fun carryTo() {
            val e = carry ?: return
            if (!moved) {
                if (abs(lx - sx) < slop && abs(ly - sy) < slop) return
                moved = true
                closePanels()
                ghost = ImageView(context).apply { setImageBitmap(e.icon); alpha = 0.9f; scaleX = 1.15f; scaleY = 1.15f }
                addView(ghost, LayoutParams(dp(56), dp(56)))
                showZones(tr("Отмена", "Cancel"), true)
            }
            // a little above the finger, so that it stays visible
            ghost?.let { it.x = lx - dp(28); it.y = ly - dp(44) }
            hoverZone()
            grid.setTarget(if (zone >= 0) null else spotNear()?.let { (x, y) -> intArrayOf(x, y, 1, 1) })
        }

        /** The free cell closest to the carried icon. */
        private fun spotNear(): IntArray? {
            val px = (lx - grid.paddingLeft) / grid.cellW - 0.5f; val py = (ly - dp(16) - grid.paddingTop) / grid.cellH - 0.5f
            return (0 until grid.rows).flatMap { y -> (0 until grid.cols).map { x -> intArrayOf(x, y) } }
                .filter { (x, y) -> grid.free(x, y, 1, 1) }
                .minByOrNull { (x, y) -> (x - px) * (x - px) * grid.cellW * grid.cellW + (y - py) * (y - py) * grid.cellH * grid.cellH }
        }

        private fun dropCarry(cancelled: Boolean) {
            val e = carry ?: return; val row = carryRow
            carry = null; carryRow = null
            ghost?.let { removeView(it) }; ghost = null
            grid.setTarget(null)
            if (!moved) { if (!cancelled && row != null) panelMenu(e, row); return }
            val z = hideZones()
            if (cancelled || z == 0) return
            if (z == 1) Apps.uninstall(this@HomeActivity, e) else addApp(e, spotNear())
        }

        // ---- the two drop fields at the top

        private fun showZones(first: String, uninstall: Boolean) {
            val bar = LinearLayout(context).apply { setPadding(dp(10), topInset + dp(4), dp(10), 0) }
            fun field(s: String) = bar.addView(TextView(context).apply {
                text = s; textSize = 15f; setTextColor(Look.now.text); gravity = Gravity.CENTER; background = round(Look.now.surface, 18f)
            }, LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
            field(first); if (uninstall) field(tr("Удалить приложение", "Uninstall app"))
            addView(bar, LayoutParams(-1, -2, Gravity.TOP))
            bar.alpha = 0f; bar.animate().alpha(1f).setDuration(120).start()
            zones = bar; zone = -1
        }

        private fun hoverZone() {
            val bar = zones ?: return
            val now = if (bar.height == 0 || ly > bar.height + dp(8)) -1 else (lx / width * bar.childCount).toInt().coerceIn(0, bar.childCount - 1)
            if (now == zone) return
            zone = now
            if (now >= 0) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            for (n in 0 until bar.childCount) (bar.getChildAt(n) as TextView).background = round(if (n != now) Look.now.surface else if (n == 1) 0xFFE04848.toInt() else Look.blend(Look.alpha(Look.now.surface, 0xFF), ACCENT, 0.35f), 18f)
        }

        /** Removes the fields and tells which one the finger was on (-1 = none). */
        private fun hideZones(): Int { zones?.let { removeView(it) }; zones = null; return zone.also { zone = -1 } }

        fun insetTop(t: Int) { topInset = t }
    }

    companion object {
        private const val HOST_ID = 1024
        private const val REQ_BIND = 1
        private const val REQ_CONFIG = 2
    }
}

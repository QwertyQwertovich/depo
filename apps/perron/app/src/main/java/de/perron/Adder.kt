package de.perron

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.util.concurrent.Executors

/**
 * Full-screen window to put something on the board: the departures of one stop or the way between two.
 * Before anything is typed it offers the stops around and the ones already in use.
 */
@SuppressLint("ViewConstructor")
class Adder(private val act: Activity, private val here: Location?, private val weather: Weather?, private val mine: List<Found>, private val onStop: (Found) -> Unit, private val onRoute: (Found, Found) -> Unit) {
    private val look = Look.now
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    private val dialog = Dialog(act, if (look.light) android.R.style.Theme_Material_Light_NoActionBar else android.R.style.Theme_Material_NoActionBar)
    private var route = false
    private val tabs = List(2) { n -> text(15f).apply { gravity = Gravity.CENTER; text = if (n == 0) tr("Табло остановки", "Stop departures") else tr("Маршрут A → B", "Way A → B"); setOnClickListener { mode(n == 1) } } }
    private val fields: List<EditText> = List(2) { n -> field(n) }
    private val clears: List<TextView> = fields.map { f -> text(18f, look.muted).apply { text = "✕"; gravity = Gravity.CENTER; visibility = View.INVISIBLE; contentDescription = tr("Очистить", "Clear"); setOnClickListener { f.setText(""); f.requestFocus() } } }
    private val boxes = fields.mapIndexed { n, f -> LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; background = look.field(20f); setPadding(dp(18), 0, dp(4), 0); addView(f, LinearLayout.LayoutParams(0, -1, 1f)); addView(clears[n], LinearLayout.LayoutParams(dp(44), -1)) } }
    private val swap = text(22f, ACCENT).apply { text = "⇅"; gravity = Gravity.CENTER; contentDescription = tr("Поменять местами", "Swap"); setOnClickListener { turn() } }
    private val chosen = arrayOfNulls<Found>(2)
    private var quiet = false // the text is set by the program
    private var asked = ""
    private var found: List<Found>? = null
    private var near: List<Found>? = null
    private var note = ""
    /** Headings as strings, stops as [Found]. */
    private var rows: List<Any> = emptyList()
    private val list = ListView(act).apply { divider = null; clipToPadding = false; setPadding(0, dp(4), 0, dp(24)); isVerticalScrollBarEnabled = false }

    private fun text(size: Float, color: Int = look.text) = TextView(act).apply { textSize = size; setTextColor(color) }
    private fun now() = if (route && fields[1].isFocused) 1 else 0

    private fun field(n: Int) = EditText(act).apply {
        background = null; isSingleLine = true; textSize = 17f; setTextColor(look.text); setHintTextColor(look.muted); setPadding(0, 0, 0, 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnFocusChangeListener { _, on -> if (on) { selectAll(); search(true) } }
        setOnEditorActionListener { _, _, _ -> search(true); true }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) { clears[n].visibility = if (s.isEmpty()) View.INVISIBLE else View.VISIBLE; if (!quiet) { chosen[n] = null; search(false) } }
        })
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(p: Int) = rows[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(p: Int) = if (rows[p] is String) 0 else 1
        override fun isEnabled(p: Int) = rows[p] is Found
        override fun getView(p: Int, old: View?, parent: ViewGroup): View {
            val x = rows[p]
            if (x is String) return (old as? TextView ?: text(14f, ACCENT).apply { setPadding(dp(24), dp(16), dp(24), dp(4)) }).apply { text = x }
            x as Found
            val v = old as? LinearLayout ?: LinearLayout(act).apply {
                gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(24), dp(6), dp(24), dp(6))
                addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(17f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }); addView(text(13f, look.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(text(14f, look.muted).apply { setPadding(dp(12), 0, 0, 0) })
            }
            val c = v.getChildAt(0) as LinearLayout
            (c.getChildAt(0) as TextView).text = x.name
            (c.getChildAt(1) as TextView).apply { text = listOf(if (x.area in x.name) "" else x.area, x.kinds.joinToString { Departure.kindName(it).lowercase().replace("s-bahn", "S-Bahn") }).filter { it.isNotEmpty() }.joinToString(" · "); visibility = if (text.isEmpty()) View.GONE else View.VISIBLE }
            (v.getChildAt(1) as TextView).text = away(x)?.let { if (it < 1000) tr("${it / 10 * 10} м", "${it / 10 * 10} m") else tr("%.1f км", "%.1f km").format(UI_LOCALE, it / 1000f) } ?: ""
            return v
        }
    }

    private fun away(f: Found): Int? {
        val h = here ?: return null; if (f.lat == 0.0) return null
        return FloatArray(1).also { Location.distanceBetween(h.latitude, h.longitude, f.lat, f.lon, it) }[0].toInt().takeIf { it < 100_000 }
    }

    fun show() {
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; clipChildren = false; background = look.screenBack() }
        col.addView(LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(24), dp(8), dp(8), 0)
            addView(text(22f).apply { text = tr("Добавить на табло", "Add to the board"); typeface = BOLD }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text(20f, look.muted).apply { text = "✕"; gravity = Gravity.CENTER; contentDescription = tr("Закрыть", "Close"); setOnClickListener { dialog.dismiss() } }, LinearLayout.LayoutParams(dp(48), dp(48)))
        })
        col.addView(LinearLayout(act).apply { tabs.forEach { addView(it, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }) } }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(8), dp(12), dp(12)) })
        col.addView(LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL; clipChildren = false
            addView(LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; boxes.forEach { addView(it, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(8) }) } }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(swap, LinearLayout.LayoutParams(dp(48), dp(56)))
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), 0) })
        list.adapter = adapter; list.setOnItemClickListener { _, _, p, _ -> (rows[p] as? Found)?.let { take(it) } }
        col.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(col)
        dialog.window?.run {
            if (look.light) Look.darkIcons(decorView, true)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN) // the stops around may be all that is needed
            statusBarColor = look.back.first(); navigationBarColor = look.back.last()
        }
        dialog.setOnDismissListener { ui.removeCallbacksAndMessages(null); io.shutdownNow() }
        mode(false); dialog.show()
        here?.let { h -> io.execute {
            val r = runCatching { Found.near(h).sortedBy { away(it) }.take(12) }
            ui.post { near = r.getOrDefault(emptyList()); fill() }
        } }
    }

    private fun mode(r: Boolean) {
        route = r
        tabs.forEachIndexed { n, t ->
            val on = (n == 1) == r
            t.background = round(if (on) look.accent else Look.alpha(look.text, 0x1A), 22f); t.typeface = if (on) BOLD else android.graphics.Typeface.DEFAULT
            t.setTextColor(if (!on) look.text else if (android.graphics.Color.luminance(look.accent or (0xFF shl 24)) > 0.35f) 0xFF10141A.toInt() else -1)
        }
        boxes[1].visibility = if (r) View.VISIBLE else View.GONE; swap.visibility = boxes[1].visibility
        fields[0].hint = if (r) tr("Откуда", "From") else tr("Остановка, лучше с городом", "Stop, best with the city"); fields[1].hint = tr("Куда", "To")
        fields[if (r && chosen[0] != null) 1 else 0].requestFocus(); search(true)
    }

    private fun put(n: Int, f: Found?) { chosen[n] = f; quiet = true; fields[n].setText(f?.name ?: ""); quiet = false }
    private fun turn() { val a = chosen[0]; put(0, chosen[1]); put(1, a); fields[if (chosen[0] == null) 0 else 1].requestFocus(); search(true) }

    private fun take(f: Found) {
        if (!route) { dialog.dismiss(); return onStop(f) }
        val n = now(); val o = 1 - n
        if (chosen[o]?.id == f.id) return Toast.makeText(act, tr("Это та же остановка", "This is the same stop"), Toast.LENGTH_SHORT).show()
        put(n, f)
        val a = chosen[0]; val b = chosen[1]
        if (a != null && b != null) { dialog.dismiss(); onRoute(a, b) } else { fields[o].requestFocus(); search(true) }
    }

    private val go = Runnable {
        val q = asked
        if (io.isShutdown) return@Runnable
        io.execute {
            val r = runCatching { Found.search(q, weather) }
            ui.post {
                if (q != asked) return@post // a newer search is running
                found = r.getOrNull(); note = if (r.isFailure) tr("Нет связи", "No connection") else if (found!!.isEmpty()) tr("Ничего не нашлось", "Nothing found") else ""
                if (r.isFailure) asked = "" // the same words may be tried again
                fill()
            }
        }
    }

    private fun search(atOnce: Boolean) {
        val n = now(); val q = fields[n].text.toString().trim()
        ui.removeCallbacks(go)
        if (chosen[n] != null || q.length < 3) { asked = ""; found = null; note = ""; return fill() }
        if (q == asked && found != null) return fill()
        asked = q; note = tr("Ищу…", "Searching…"); fill()
        ui.postDelayed(go, if (atOnce) 0 else 500)
    }

    private fun fill() {
        val n = now(); val typed = fields[n].text.toString().trim().takeIf { chosen[n] == null }.orEmpty(); val other = if (route) chosen[1 - n]?.id else null
        fun part(title: String, l: List<Found>) = l.filter { it.id != other }.let { if (it.isEmpty()) emptyList() else listOf<Any>(title) + it }
        rows = if (typed.length >= 3) (if (note.isNotEmpty()) listOf<Any>(note) else emptyList()) + found.orEmpty()
            else part(tr("Мои остановки", "My stops"), mine) + part(tr("Рядом", "Nearby"), near.orEmpty().filter { x -> mine.none { it.name == x.name } }) +
                if (here != null && near == null) listOf(tr("Ищу остановки рядом…", "Looking for stops nearby…")) else if (mine.isEmpty() && near.isNullOrEmpty()) listOf(tr("Начни вводить название", "Start typing the name")) else emptyList()
        adapter.notifyDataSetChanged(); list.setSelection(0)
    }
}

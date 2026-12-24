package de.perron

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import kotlin.math.exp

private val MUTED get() = Look.now.muted
private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/** A full-screen app list. alphabet = search, section letters and the letter column; otherwise launched apps with their counts. */
@SuppressLint("ViewConstructor")
class AppsPanel(ctx: Context, private val alphabet: Boolean, private val onOpen: (AppEntry, View) -> Unit, onHold: (AppEntry, View) -> Unit) : FrameLayout(ctx) {
    private val look = Look.now
    val list = ListView(ctx)
    val index = LetterIndex(ctx)
    private val field = EditText(ctx)
    private val clear = TextView(ctx)
    private val empty = TextView(ctx)
    private val adapter = Rows()
    private var rows: List<AppEntry> = emptyList()
    /** Launches or milliseconds by app key. */
    private var values: Map<String, Long> = emptyMap()
    private var most = 1L
    private val prefs = Prefs(ctx)
    private val title = TextView(ctx)
    private val chips = LinearLayout(ctx).apply { clipChildren = false; clipToPadding = false }
    private val grant = TextView(ctx)
    private var bar: View? = null
    private val shiny = look.neon && prefs.neonIcons
    private val query get() = field.text.toString().trim()

    init {
        background = look.listBack()
        isClickable = true
        visibility = View.INVISIBLE
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; clipChildren = false } // room for the glow
        if (alphabet) col.addView(searchBar().also { bar = it }, LinearLayout.LayoutParams(-1, dp(52)).apply { setMargins(dp(16), dp(12), dp(16), dp(10)) })
        else col.addView(title.apply {
            typeface = MEDIUM; setTextColor(look.text); textSize = 24f; setPadding(dp(24), dp(18), dp(24), dp(12)); look.glow(this, look.second, 14)
        })
        if (!alphabet) col.addView(chips, LinearLayout.LayoutParams(-1, dp(40)).apply { setMargins(dp(20), 0, dp(20), dp(10)) })
        val body = FrameLayout(ctx).apply { clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BOUNDS } // but rows stay inside
        list.apply {
            divider = null; isVerticalScrollBarEnabled = false; clipToPadding = false
            // ListView would add the insets to its own padding and shift the rows
            selector = object : InsetDrawable(round(Look.alpha(look.text, 0x22), 18f), dp(if (alphabet) 56 else 8), dp(2), dp(8), dp(2)) {
                override fun getPadding(r: android.graphics.Rect): Boolean { r.setEmpty(); return false }
            }
            setPadding(0, 0, if (alphabet) index.room else 0, dp(20))
            setOnItemClickListener { _, v, p, _ -> onOpen(rows[p], v) }
            setOnItemLongClickListener { _, v, p, _ -> onHold(rows[p], v); true }
        }
        list.adapter = adapter
        body.addView(list, LayoutParams(-1, -1))
        empty.apply { setTextColor(MUTED); textSize = 16f; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(40), dp(80), dp(40), 0); visibility = View.GONE }
        body.addView(empty, LayoutParams(-1, -2))
        grant.apply {
            text = tr("Открыть настройки доступа", "Open access settings"); typeface = MEDIUM; textSize = 16f; setTextColor(ACCENT); gravity = Gravity.CENTER
            background = look.field(24f); visibility = View.GONE; setOnClickListener { Usage.askAccess(context) }
        }
        if (!alphabet) body.addView(grant, LayoutParams(dp(270), dp(48), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(230) })
        // wider than its touch strip: the letters bulge to the left over the list
        if (alphabet) body.addView(index, LayoutParams(dp(170), -1, Gravity.END))
        col.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(col, LayoutParams(-1, -1))
        index.onLetter = { l -> rows.indexOfFirst { it.letter == l }.let { if (it >= 0) list.setSelection(it) } }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView, s: Int) { if (s == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard() }
            override fun onScroll(v: AbsListView, first: Int, n: Int, total: Int) { index.current = rows.getOrNull(first)?.letter }
        })
    }

    /** Next frame of the moving light. */
    fun shimmer() {
        if (visibility != VISIBLE || alpha <= 0) return
        background.invalidateSelf()
        bar?.invalidate()
        if (!alphabet) {
            look.glow(title, Flow.color(Flow.t / 7), 14)
            for (n in 0 until chips.childCount) chips.getChildAt(n).let { if (it.isSelected) it.invalidate() }
            if (grant.visibility == VISIBLE) grant.invalidate()
        } else index.invalidate()
        for (n in 0 until list.childCount) (list.getChildAt(n) as? Row)?.shimmer()
    }

    private fun searchBar() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; background = look.field(26f); setPadding(dp(18), 0, dp(6), 0)
        addView(ImageView(context).apply { setImageResource(R.drawable.ic_search); alpha = 0.7f; setColorFilter(if (look.neon) look.accent else look.text) }, LinearLayout.LayoutParams(dp(22), dp(22)))
        field.apply {
            background = null; hint = tr("Поиск приложений", "Search apps"); setHintTextColor(MUTED); setTextColor(look.text); textSize = 17f
            textCursorDrawable = GradientDrawable().apply { setColor(ACCENT); setSize(dp(2), dp(22)) }
            isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(12), 0, dp(8), 0)
            setOnEditorActionListener { v, _, _ -> if (query.isNotEmpty()) rows.firstOrNull()?.let { onOpen(it, v) }; true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable) { refresh(); list.setSelection(0) }
            })
        }
        addView(field, LinearLayout.LayoutParams(0, -1, 1f))
        clear.apply { text = "✕"; contentDescription = tr("Очистить", "Clear"); textSize = 18f; setTextColor(MUTED); gravity = Gravity.CENTER; visibility = View.GONE; setOnClickListener { field.setText("") } }
        addView(clear, LinearLayout.LayoutParams(dp(44), -1))
    }

    /** Keeps the letters clear of the edge used by the "back" gesture. */
    fun setEdge(px: Int) { if (alphabet) { index.edge = px; list.setPadding(0, 0, index.room, list.paddingBottom) } }

    private fun hideKeyboard() {
        if (!field.hasFocus()) return
        field.clearFocus()
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }

    /** The panel is being left: the next opening starts without a search. */
    fun leave() { hideKeyboard(); if (field.text.isNotEmpty()) field.setText("") }

    /** Back inside the panel: first the search goes. Returns false if there was none. */
    fun back(): Boolean { if (query.isEmpty()) return false; leave(); return true }

    fun refresh() {
        val q = plain(query)
        if (alphabet) {
            clear.visibility = if (field.text.isEmpty()) View.GONE else View.VISIBLE
            rows = if (q.isEmpty()) Apps.list else Apps.list.mapNotNull { e ->
                val s = plain(e.label)
                // the name starts with it, then some word does, then it is anywhere inside
                val rank = when { s.startsWith(q) -> 0; s.split(' ', '-', '.', '_').any { it.startsWith(q) } -> 1; q in s -> 2; else -> return@mapNotNull null }
                rank to e
            }.sortedBy { it.first }.map { it.second }
            index.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
            index.letters = Apps.list.map { it.letter }.distinct()
            empty.text = tr("Ничего не нашлось", "Nothing found")
        } else {
            val days = prefs.often
            val open = days == 0 || Usage.allowed(context)
            val times = if (days > 0 && open) Usage.last(days) else null
            val l = if (days == 0) Apps.byFrequency().map { it.first to it.second.toLong() }
                else times.orEmpty().filterValues { it >= 1000 }.mapNotNull { (p, t) -> Apps.mainEntry(p)?.let { it to t } }.sortedByDescending { it.second }
            rows = l.map { it.first }; values = l.associate { it.first.key to it.second }
            most = l.firstOrNull()?.second ?: 1
            title.text = if (days == 0) tr("Часто запускаемые", "Most used") else tr("Время на экране", "Time on screen") + if (l.isEmpty()) "" else ": " + Usage.text(l.sumOf { it.second })
            empty.text = when {
                days == 0 -> tr("Здесь появятся приложения, которые ты открываешь из Перрона", "Apps you open from Perron will appear here")
                !open -> tr("Чтобы считать время, Перрону нужен доступ к истории использования. Включи его для Перрона в настройках телефона. Данные остаются на телефоне.",
                    "To count the time, Perron needs access to the usage history. Turn it on for Perron in the phone settings. The data stays on the phone.")
                Usage.failed(days) != null -> tr("Не получилось прочитать историю использования", "Could not read the usage history") + "\n" + Usage.failed(days)
                times == null -> tr("Считаю…", "Counting…")
                else -> tr("Пока пусто", "Nothing yet")
            }
            grant.visibility = if (open) View.GONE else View.VISIBLE
            drawChips(days)
            if (days > 0 && open) Usage.load(context, days) { if (isAttachedToWindow) refresh() }
        }
        empty.visibility = if (rows.isEmpty() && Apps.loaded) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    /** Launches, today, 7 days: what the list is sorted by. */
    private fun drawChips(now: Int) {
        if (chips.childCount == 0) for ((d, s) in listOf(0 to tr("Запуски", "Launches"), 1 to tr("Сегодня", "Today"), 7 to tr("7 дней", "7 days")))
            chips.addView(TextView(context).apply {
                text = s; tag = d; textSize = 15f; gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0)
                setOnClickListener { prefs.often = d; refresh(); list.setSelection(0) }
            }, LinearLayout.LayoutParams(-2, dp(36)).apply { marginEnd = dp(8) })
        for (n in 0 until chips.childCount) (chips.getChildAt(n) as TextView).run {
            val on = tag == now
            isSelected = on
            setTextColor(if (on) ACCENT else MUTED)
            background = if (on && look.neon) look.field(18f) else round(Look.alpha(if (on) ACCENT else look.text, if (on) 0x2E else 0x14), 18f)
        }
    }

    private fun plain(s: String) = s.lowercase().replace('ё', 'е')

    private inner class Row(ctx: Context) : LinearLayout(ctx) {
        val letter = TextView(ctx).apply { typeface = MEDIUM; setTextColor(ACCENT); textSize = 22f; gravity = Gravity.CENTER }
        val icon = ImageView(ctx)
        val name = TextView(ctx).apply { setTextColor(look.text); textSize = 17f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val bar = Share(ctx)
        val count = TextView(ctx).apply { typeface = MEDIUM; setTextColor(ACCENT); textSize = 18f; gravity = Gravity.END }
        fun shimmer() {
            val f = top / this@AppsPanel.height.coerceAtLeast(1).toFloat()
            (icon.drawable as? Shine)?.let { it.phase = f; icon.invalidate() }
            if (alphabet) { if (letter.text.isNotEmpty()) index.colorOf(letter.text.toString()).let { letter.setTextColor(it); look.glow(letter, it) } }
            else { bar.phase = f; bar.invalidate() }
        }
        init {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false; clipToPadding = false // the glow is wider than the views
            if (alphabet) addView(letter, LayoutParams(dp(56), -2))
            setPadding(if (alphabet) 0 else dp(20), 0, dp(if (alphabet) 8 else 24), 0)
            minimumHeight = dp(66)
            addView(icon, LayoutParams(dp(48), dp(48)).apply { marginStart = dp(if (alphabet) 6 else 0) })
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL; setPadding(dp(16), 0, dp(12), 0); clipChildren = false; clipToPadding = false
                addView(name)
                if (!alphabet) addView(bar, LayoutParams(-1, dp(4)).apply { topMargin = dp(7) })
            }, LayoutParams(0, -2, 1f))
            if (!alphabet) addView(count, LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_VERTICAL })
        }
    }

    private inner class Rows : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(p: Int) = rows[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, old: View?, parent: ViewGroup): View {
            val e = rows[p]
            val v = (old as? Row) ?: Row(context)
            if (shiny) v.icon.setImageDrawable(Shine(e.icon)) else v.icon.setImageBitmap(e.icon)
            v.name.text = e.label
            if (alphabet) {
                v.letter.text = if (query.isEmpty() && (p == 0 || rows[p - 1].letter != e.letter)) e.letter else ""
                if (look.neon) index.colorOf(e.letter).let { v.letter.setTextColor(it); look.glow(v.letter, it) }
            }
            else (values[e.key] ?: 0L).let { n ->
                val time = prefs.often > 0
                v.count.text = if (time) Usage.text(n) else "$n"
                v.bar.part = n / most.toFloat()
                v.contentDescription = if (time) "${e.label}, ${Usage.text(n)}" else tr("${e.label}, запусков: $n", "${e.label}, launches: $n")
            }
            return v
        }
    }
}

/** Thin bar: how often this app is opened compared with the first one. */
class Share(ctx: Context) : View(ctx) {
    var phase = 0f
    private var run: LinearGradient? = null
    private val m = android.graphics.Matrix()
    var part = 0f; set(v) { field = v; invalidate() }
    private val look = Look.now
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.alpha(look.accent, 0xB3) }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (!look.neon) return
        fill.color = -1
        run = if (Flow.on) LinearGradient(0f, 0f, w * 1.2f, 0f, Flow.closedRing, null, Shader.TileMode.REPEAT) else null
        fill.shader = run ?: LinearGradient(0f, 0f, w.toFloat(), 0f, look.second, look.accent, Shader.TileMode.CLAMP)
        fill.setShadowLayer(dp(6).toFloat(), 0f, 0f, look.second)
    }
    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val r = h / 2
        run?.let { m.setTranslate(width * 1.2f * Flow.fract(Flow.t / 5 - phase), 0f); it.setLocalMatrix(m); fill.setShadowLayer(dp(6).toFloat(), 0f, 0f, Flow.color(phase - Flow.t / 5)) }
        paint.color = Look.alpha(look.text, 0x1F); c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, paint)
        c.drawRoundRect(0f, 0f, (width * part).coerceAtLeast(h), h, r, r, fill)
    }
}

/**
 * The letter column: tap or slide along it to jump. Around the finger the letters grow by a bell curve
 * (normal distribution): the touched one is the largest and stands out to the left, clear of the thumb.
 */
class LetterIndex(ctx: Context) : View(ctx) {
    /** Width of the part that takes touches, at the right edge; the rest only shows the bulge. */
    val strip get() = edge + dp(36)
    /** What the list leaves free for the resting letters. */
    val room get() = edge + dp(22)
    /** Space at the very edge that the system keeps for the "back" gesture: touches there never arrive. */
    var edge = 0; set(v) { if (field != v) { field = v; invalidate() } }
    var letters: List<String> = emptyList(); set(v) { if (field != v) { field = v; invalidate() } }
    var current: String? = null; set(v) { if (field != v) { field = v; if (!held) invalidate() } }
    var onLetter: (String) -> Unit = {}

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = MEDIUM }
    private val shade = Paint()
    private val look = Look.now
    private var held = false
    private var last: String? = null
    private var focus = 0f   // finger position, in letters
    private var target = 0f
    private var wave = 0f    // 0 = flat column, 1 = full bell
    private var anim: ValueAnimator? = null

    private val margin = dp(10).toFloat()
    private val step get() = minOf((height - 2 * margin) / letters.size.coerceAtLeast(1), dp(30).toFloat())
    private val top0 get() = (height - step * letters.size) / 2

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, w, h)) // ask for the edge back
        shade.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, look.back.last().let { intArrayOf(Look.alpha(it, 0), Look.alpha(it, 0xF2), Look.alpha(it, 0xFF)) }, floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    /** Neon letters run from one colour at the top to the other at the bottom. */
    fun colorOf(l: String) = (letters.indexOf(l) / (letters.size - 1f).coerceAtLeast(1f)).let { if (Flow.on) Flow.color(it * 0.5f - Flow.t / 9) else look.mix(it) }

    private fun bell(i: Int): Float { val d = (i + 0.5f - focus) / SIGMA; return wave * exp(-d * d / 2) }

    override fun onDraw(c: Canvas) {
        if (letters.isEmpty()) return
        // the glide towards the finger
        if (held && kotlin.math.abs(target - focus) > 0.01f) { focus += (target - focus) * 0.35f; postInvalidateOnAnimation() }
        if (wave > 0) { shade.alpha = (255 * wave).toInt(); c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade) }
        val base = minOf(step * 0.72f, dp(14).toFloat())
        val peak = dp(42).toFloat()
        // bigger letters get more room, the others move together: the column keeps its height
        var sum = 0f
        for (i in letters.indices) sum += 1 + ROOM * bell(i)
        val unit = step * letters.size / sum
        val chosen = if (held) last else current
        var y = top0
        letters.forEachIndexed { i, l ->
            val g = bell(i); val h = unit * (1 + ROOM * g)
            paint.textSize = base + (peak - base) * g
            if (look.neon) {
                val col = colorOf(l)
                paint.color = if (l == chosen) -1 else col
                // a glow only where it is seen: at the bulge and on the current letter
                val lit = if (l == chosen) maxOf(g, 0.5f) else g
                if (lit > 0.05f) paint.setShadowLayer(dp(14) * lit, 0f, 0f, col) else paint.clearShadowLayer()
            } else paint.color = if (l == chosen) look.accent else look.text
            paint.alpha = if (l == chosen) 255 else (165 + 90 * g).toInt().coerceAtMost(255)
            c.drawText(l, width - edge - dp(9) - dp(58) * g, y + h / 2 - (paint.ascent() + paint.descent()) / 2, paint)
            y += h
        }
    }

    private fun swell(on: Boolean) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(wave, if (on) 1f else 0f).apply {
            duration = if (on) 160 else 260; interpolator = DecelerateInterpolator()
            addUpdateListener { wave = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (letters.isEmpty() || e.x < width - strip) return false // the list below takes it
                parent.requestDisallowInterceptTouchEvent(true)
                held = true
                move(e.y); focus = target
                swell(true)
            }
            MotionEvent.ACTION_MOVE -> move(e.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { held = false; last = null; swell(false) }
        }
        return true
    }

    private fun move(y: Float) {
        target = ((y - top0) / step).coerceIn(0.5f, letters.size - 0.5f)
        val l = letters[target.toInt().coerceIn(0, letters.size - 1)]
        if (l != last) { last = l; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onLetter(l) }
        invalidate()
    }

    private companion object {
        const val SIGMA = 1.7f // width of the bell, in letters
        const val ROOM = 1.5f  // how much extra height the largest letter takes
    }
}

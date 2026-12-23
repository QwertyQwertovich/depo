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

private const val MUTED = 0x99FFFFFF.toInt()
private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/** A full-screen app list. alphabet = search, section letters and the letter column; otherwise launched apps with their counts. */
@SuppressLint("ViewConstructor")
class AppsPanel(ctx: Context, private val alphabet: Boolean, private val onOpen: (AppEntry, View) -> Unit, onHold: (AppEntry, View) -> Unit) : FrameLayout(ctx) {
    val list = ListView(ctx)
    val index = LetterIndex(ctx)
    private val field = EditText(ctx)
    private val clear = TextView(ctx)
    private val empty = TextView(ctx)
    private val adapter = Rows()
    private var rows: List<AppEntry> = emptyList()
    private var counts: Map<String, Int> = emptyMap()
    private var most = 1
    private val query get() = field.text.toString().trim()

    init {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xF5141C24.toInt(), 0xF50B0F13.toInt()))
        isClickable = true
        visibility = View.INVISIBLE
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (alphabet) col.addView(searchBar(), LinearLayout.LayoutParams(-1, dp(52)).apply { setMargins(dp(16), dp(12), dp(16), dp(10)) })
        else col.addView(TextView(ctx).apply {
            text = tr("Часто запускаемые", "Most used"); typeface = MEDIUM; setTextColor(-1); textSize = 24f; setPadding(dp(24), dp(18), dp(24), dp(12))
        })
        val body = FrameLayout(ctx)
        list.apply {
            divider = null; isVerticalScrollBarEnabled = false; clipToPadding = false
            // ListView would add the insets to its own padding and shift the rows
            selector = object : InsetDrawable(round(0x22FFFFFF, 18f), dp(if (alphabet) 56 else 8), dp(2), dp(8), dp(2)) {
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

    private fun searchBar() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; background = round(0x26FFFFFF, 26f); setPadding(dp(18), 0, dp(6), 0)
        addView(ImageView(context).apply { setImageResource(R.drawable.ic_search); alpha = 0.7f }, LinearLayout.LayoutParams(dp(22), dp(22)))
        field.apply {
            background = null; hint = tr("Поиск приложений", "Search apps"); setHintTextColor(MUTED); setTextColor(-1); textSize = 17f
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
            val l = Apps.byFrequency()
            rows = l.map { it.first }; counts = l.associate { it.first.key to it.second }
            most = l.firstOrNull()?.second ?: 1
            empty.text = tr("Здесь появятся приложения, которые ты открываешь из Перрона", "Apps you open from Perron will appear here")
        }
        empty.visibility = if (rows.isEmpty() && Apps.loaded) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun plain(s: String) = s.lowercase().replace('ё', 'е')

    private inner class Row(ctx: Context) : LinearLayout(ctx) {
        val letter = TextView(ctx).apply { typeface = MEDIUM; setTextColor(ACCENT); textSize = 22f; gravity = Gravity.CENTER }
        val icon = ImageView(ctx)
        val name = TextView(ctx).apply { setTextColor(-1); textSize = 17f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val bar = Share(ctx)
        val count = TextView(ctx).apply { typeface = MEDIUM; setTextColor(ACCENT); textSize = 18f; gravity = Gravity.END }
        init {
            gravity = Gravity.CENTER_VERTICAL
            if (alphabet) addView(letter, LayoutParams(dp(56), -2))
            setPadding(if (alphabet) 0 else dp(20), 0, dp(if (alphabet) 8 else 24), 0)
            minimumHeight = dp(66)
            addView(icon, LayoutParams(dp(48), dp(48)).apply { marginStart = dp(if (alphabet) 6 else 0) })
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL; setPadding(dp(16), 0, dp(12), 0)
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
            v.icon.setImageBitmap(e.icon); v.name.text = e.label
            if (alphabet) v.letter.text = if (query.isEmpty() && (p == 0 || rows[p - 1].letter != e.letter)) e.letter else ""
            else (counts[e.key] ?: 0).let { n -> v.count.text = "$n"; v.bar.part = n / most.toFloat(); v.contentDescription = tr("${e.label}, запусков: $n", "${e.label}, launches: $n") }
            return v
        }
    }
}

/** Thin bar: how often this app is opened compared with the first one. */
class Share(ctx: Context) : View(ctx) {
    var part = 0f; set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val r = h / 2
        paint.color = 0x1FFFFFFF; c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, paint)
        paint.color = 0xB3FFC94A.toInt(); c.drawRoundRect(0f, 0f, (width * part).coerceAtLeast(h), h, r, r, paint)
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
        shade.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(0x000B0F13, 0xF20B0F13.toInt(), 0xFF0B0F13.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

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
            paint.color = if (l == chosen) ACCENT else -1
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

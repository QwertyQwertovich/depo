package de.perron

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.floor

/** One thing on the home screen: an app (key) or a widget (widgetId). x = -1 means "no room in the current grid". */
class HomeItem(val key: String?, val widgetId: Int, var x: Int, var y: Int, var w: Int = 1, var h: Int = 1) {
    val isWidget get() = key == null
    fun hits(ox: Int, oy: Int, ow: Int, oh: Int) = x >= 0 && ox < x + w && x < ox + ow && oy < y + h && y < oy + oh

    companion object {
        fun load(s: String?): MutableList<HomeItem> {
            val out = ArrayList<HomeItem>()
            val a = runCatching { JSONArray(s ?: "[]") }.getOrDefault(JSONArray())
            for (i in 0 until a.length()) a.getJSONObject(i).run {
                out += HomeItem(if (has("app")) getString("app") else null, optInt("widget", -1), getInt("x"), getInt("y"), getInt("w"), getInt("h"))
            }
            return out
        }
        fun save(l: List<HomeItem>) = JSONArray().apply {
            for (i in l) put(JSONObject().put("x", i.x).put("y", i.y).put("w", i.w).put("h", i.h).apply {
                if (i.key != null) put("app", i.key) else put("widget", i.widgetId)
            })
        }.toString()
    }
}

/** The home screen cells. Children carry their HomeItem in the tag. */
class HomeGrid(ctx: Context) : ViewGroup(ctx) {
    var cols = 4
    var rows = 6
    var items: MutableList<HomeItem> = ArrayList()
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.alpha(if (Look.now.neon) ACCENT else -1, 0x55) }
    private var target: IntArray? = null

    /** Next frame of the moving light. */
    fun shimmer() { if (alpha > 0) for (n in 0 until childCount) (getChildAt(n) as? AppCell)?.invalidate() }

    init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }

    val cellW get() = (width - paddingLeft - paddingRight).coerceAtLeast(1) / cols.toFloat()
    val cellH get() = (height - paddingTop - paddingBottom).coerceAtLeast(1) / rows.toFloat()

    fun free(x: Int, y: Int, w: Int, h: Int, except: HomeItem? = null) =
        x >= 0 && y >= 0 && x + w <= cols && y + h <= rows && items.none { it !== except && it.hits(x, y, w, h) }

    fun findSpot(w: Int, h: Int): IntArray? {
        for (y in 0..rows - h) for (x in 0..cols - w) if (free(x, y, w, h)) return intArrayOf(x, y)
        return null
    }

    /**
     * Changes the grid size. Items nearer to the right or bottom edge keep their distance to that edge;
     * what no longer fits or would overlap is moved to a free spot. Returns how many are left without room.
     */
    fun resize(c: Int, r: Int): Int {
        for (i in items) if (i.x >= 0) {
            if (i.x * 2 + i.w > cols) i.x = (i.x + c - cols).coerceAtLeast(0)
            if (i.y * 2 + i.h > rows) i.y = (i.y + r - rows).coerceAtLeast(0)
        }
        cols = c; rows = r
        val lost = items.filterIndexed { n, i ->
            i.x < 0 || i.x + i.w > cols || i.y + i.h > rows || items.take(n).any { it.hits(i.x, i.y, i.w, i.h) }
        }
        lost.forEach { it.x = -1 }
        for (i in lost) {
            i.w = i.w.coerceAtMost(cols); i.h = i.h.coerceAtMost(rows)
            findSpot(i.w, i.h)?.let { (x, y) -> i.x = x; i.y = y }
        }
        return items.count { it.x < 0 }
    }

    fun viewOf(i: HomeItem): View? = (0 until childCount).map { getChildAt(it) }.firstOrNull { it.tag === i }

    fun cellAt(px: Float, py: Float): IntArray? {
        val x = floor((px - paddingLeft) / cellW).toInt()
        val y = floor((py - paddingTop) / cellH).toInt()
        return if (x in 0 until cols && y in 0 until rows) intArrayOf(x, y) else null
    }

    fun itemAt(px: Float, py: Float): HomeItem? = cellAt(px, py)?.let { (x, y) -> items.firstOrNull { it.hits(x, y, 1, 1) } }

    /** Highlights x, y, w, h while something is dragged. */
    fun setTarget(t: IntArray?) { target = t; invalidate() }

    override fun onMeasure(ws: Int, hs: Int) {
        setMeasuredDimension(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs))
        val cw = (measuredWidth - paddingLeft - paddingRight) / cols.toFloat()
        val ch = (measuredHeight - paddingTop - paddingBottom) / rows.toFloat()
        for (n in 0 until childCount) {
            val v = getChildAt(n); val i = v.tag as HomeItem
            v.measure(MeasureSpec.makeMeasureSpec((cw * i.w).toInt().coerceAtLeast(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((ch * i.h).toInt().coerceAtLeast(0), MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (n in 0 until childCount) {
            val v = getChildAt(n); val i = v.tag as HomeItem
            val x = paddingLeft + (cellW * i.x).toInt(); val y = paddingTop + (cellH * i.y).toInt()
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        }
    }

    override fun onDraw(c: Canvas) {
        val t = target ?: return
        val m = dp(4).toFloat(); val rad = dp(16).toFloat()
        c.drawRoundRect(RectF(paddingLeft + cellW * t[0] + m, paddingTop + cellH * t[1] + m,
            paddingLeft + cellW * (t[0] + t[2]) - m, paddingTop + cellH * (t[1] + t[3]) - m), rad, rad, mark)
    }
}

/** App icon with an optional caption, centred in its cell. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
class AppCell(ctx: Context, e: AppEntry, label: Boolean, cellW: Float, cellH: Float, private val glow: Int = 0) : TextView(ctx) {
    private var halo: Bitmap? = null
    private var shine: Shine? = null
    private var iconSize = 0
    private val haloPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = glow }

    /** Neon light around the icon's own outline. */
    override fun onDraw(c: Canvas) {
        if (shine != null) {
            val f = (left + top) / resources.displayMetrics.heightPixels.toFloat()
            shine!!.phase = f
            if (Flow.on) { haloPaint.color = Flow.color(Flow.t / 8 - f); haloPaint.alpha = (205 + 50 * Flow.sin1(Flow.t / 3 - f * 2)).toInt() }
        }
        halo?.let { h ->
            val k = iconSize / (h.width - 2f * HALO); val m = HALO * k
            val x = (width - iconSize) / 2f; val y = paddingTop.toFloat()
            val r = RectF(x - m, y - m, x + iconSize + m, y + iconSize + m)
            c.drawBitmap(h, null, r, haloPaint); c.drawBitmap(h, null, r, haloPaint)
        }
        super.onDraw(c)
    }

    private fun haloOf(b: Bitmap): Bitmap = Bitmap.createBitmap(b.width + 2 * HALO, b.height + 2 * HALO, Bitmap.Config.ALPHA_8).also {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(HALO * 0.5f, BlurMaskFilter.Blur.NORMAL) }
        Canvas(it).drawBitmap(b.extractAlpha(), HALO.toFloat(), HALO.toFloat(), p)
    }

    private companion object { val HALO = dp(12) }

    init {
        gravity = Gravity.CENTER_HORIZONTAL
        textSize = 12f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        setTextColor(-1); setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0xCC000000.toInt())
        compoundDrawablePadding = dp(4)
        val icon = minOf(cellW - dp(8), cellH - dp(if (label) 28 else 8)).toInt().coerceIn(dp(24), dp(56))
        iconSize = icon
        if (glow != 0) halo = haloOf(e.icon)
        text = if (label) e.label else ""
        contentDescription = e.label
        if (glow != 0 && Prefs(ctx).neonIcons) shine = Shine(e.icon)
        setCompoundDrawables(null, (shine ?: BitmapDrawable(resources, e.icon)).apply { setBounds(0, 0, icon, icon) }, null, null)
        val content = icon + if (label) dp(22) else 0
        setPadding(dp(2), ((cellH - content) / 2).toInt().coerceAtLeast(0), dp(2), 0)
    }
}

package io.github.brigbryu.stash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.math.abs

/** Small view helpers so every screen looks the same. */
fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Context.label(s: String, color: Int = Theme.fg, size: Float = Theme.textSize) =
    TextView(this).apply {
        text = s
        setTextColor(color)
        textSize = size
        typeface = Theme.font
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

/** Flat box with a 2px border. */
fun boxBg(fill: Int) = GradientDrawable().apply {
    setColor(fill)
    setStroke(Theme.borderPx, Theme.border)
}

fun Context.button(s: String, onClick: () -> Unit) = label(s).apply {
    gravity = Gravity.CENTER
    background = boxBg(Theme.bgAlt)
    setPadding(dp(Theme.pad), dp(Theme.pad), dp(Theme.pad), dp(Theme.pad))
    setOnClickListener { onClick() }
}

/** Button for grids where the parent's border color shows through 2px gaps. */
fun Context.cell(s: String, onClick: () -> Unit) = button(s, onClick).apply {
    setBackgroundColor(Theme.bgAlt)
    ellipsize = null
    setPadding(0, paddingTop, 0, paddingBottom)
}

/** Flat list with 2px dividers and no highlight or overscroll glow. */
fun Context.list(a: BaseAdapter, onClick: (Int) -> Unit) = ListView(this).apply {
    adapter = a
    setBackgroundColor(Theme.bg)
    divider = ColorDrawable(Theme.border)
    dividerHeight = Theme.borderPx
    selector = ColorDrawable(Color.TRANSPARENT)
    overScrollMode = View.OVER_SCROLL_NEVER
    setOnItemClickListener { _, _, pos, _ -> onClick(pos) }
}

/** A row with a title line and a smaller second line; fill it with [setLines]. */
fun Context.twoLines() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    addView(label(""))
    addView(label("", size = Theme.smallText))
}

/** Fill [v] (a [twoLines]) and color [row]; [on] inverts it (the playing song). */
fun setLines(row: View, v: LinearLayout, top: String, bottom: String, on: Boolean) {
    row.setBackgroundColor(if (on) Theme.accent else Theme.bg)
    (v.getChildAt(0) as TextView).apply { text = top; setTextColor(if (on) Theme.bg else Theme.fg) }
    (v.getChildAt(1) as TextView).apply {
        text = bottom
        setTextColor(if (on) Theme.bg else Theme.fgDim)
        visibility = if (bottom.isEmpty()) View.GONE else View.VISIBLE
    }
}

/**
 * Rows can be dragged sideways toward [dir] (1 right, -1 left). Letting go past a third of the
 * width calls [onSwipe] with the list position and flashes the row; shorter drags snap back.
 */
fun ListView.swipeRows(dir: Int, onSwipe: (Int) -> Unit) {
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var x0 = 0f
    var y0 = 0f
    var pos = -1
    var row: View? = null
    var dragging = false
    setOnTouchListener { _, e ->
        val dx = (e.x - x0) * dir
        val was = dragging
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x; y0 = e.y; dragging = false
                pos = pointToPosition(e.x.toInt(), e.y.toInt())
                row = if (pos >= 0) getChildAt(pos - firstVisiblePosition) else null
            }
            MotionEvent.ACTION_MOVE -> {
                // any sideways drag is taken (so it never counts as a tap); only [dir] moves the row
                if (!dragging && row != null && abs(dx) > slop && abs(dx) > abs(e.y - y0) * 2) {
                    dragging = true
                    parent.requestDisallowInterceptTouchEvent(true)  // no scrolling or swipe-down meanwhile
                    val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                    onTouchEvent(cancel)  // and no tap
                    cancel.recycle()
                }
                if (dragging) row?.translationX = maxOf(dx, 0f) * dir
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                val r = row!!
                r.translationX = 0f
                if (e.actionMasked == MotionEvent.ACTION_UP && dx > width / 3) {
                    val at = pos
                    r.setBackgroundColor(Theme.accent)
                    postDelayed({ onSwipe(at); invalidateViews() }, 200)  // after the flash; rows redraw in their own colors
                }
            }
        }
        was || dragging
    }
}

/**
 * Vertical layout that calls [onSwipe] when dragged down at least [Theme.swipeClose].
 * It takes the drag from its children (buttons, lists) only while [canStart] is true,
 * e.g. when a list is already scrolled to the top.
 */
class SwipeDownLayout(c: Context, private val canStart: () -> Boolean, private val onSwipe: () -> Unit) : LinearLayout(c) {
    private var x0 = 0f
    private var y0 = 0f
    private val slop = ViewConfiguration.get(c).scaledTouchSlop

    init { orientation = VERTICAL }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { x0 = e.x; y0 = e.y }
        return e.actionMasked == MotionEvent.ACTION_MOVE && canStart() &&
            e.y - y0 > slop && e.y - y0 > abs(e.x - x0)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && e.y - y0 > context.dp(Theme.swipeClose)) onSwipe()
        return true  // also keeps taps from falling through to what is underneath
    }
}

class Adapter(val count: () -> Int, val row: (Int, View?) -> View) : BaseAdapter() {
    override fun getCount() = count()
    override fun getItem(i: Int) = i
    override fun getItemId(i: Int) = i.toLong()
    override fun getView(i: Int, old: View?, parent: ViewGroup) = row(i, old)
}

/**
 * Play triangle or pause bars sized like the ⏮ ⏭ glyphs of text at [textPx].
 * [drop] lowers it to line up with those glyphs, which sit a little below center.
 */
class PlayIcon(textPx: Float, drop: Float = 0.14f) : Drawable() {
    private val size = textPx * Theme.playIconScale
    private val drop = textPx * drop
    var color: Int
        get() = paint.color
        set(v) { paint.color = v; invalidateSelf() }
    var playing = false
        set(v) { field = v; invalidateSelf() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.fg }
    private val path = Path()

    override fun draw(c: Canvas) {
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY() + drop
        val h = size / 2
        if (playing) {
            val bar = size * 0.28f
            val gap = size * 0.24f
            c.drawRect(x - gap / 2 - bar, y - h, x - gap / 2, y + h, paint)
            c.drawRect(x + gap / 2, y - h, x + gap / 2 + bar, y + h, paint)
        } else {
            val w = size * 0.9f  // triangle; centroid sits on the center
            path.reset()
            path.moveTo(x - w / 3, y - h)
            path.lineTo(x + w * 2 / 3, y)
            path.lineTo(x - w / 3, y + h)
            path.close()
            c.drawPath(path, paint)
        }
    }

    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("unused") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

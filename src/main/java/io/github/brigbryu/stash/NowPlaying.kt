package io.github.brigbryu.stash

import android.content.Context
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.SeekBar
import android.widget.TextView

/** Full player screen: where it plays from, song, seek bar with times, the five controls, and UP NEXT. */
class NowPlaying(private val c: Context, onClose: () -> Unit) {
    private val from = c.label("", size = Theme.smallText).apply { gravity = Gravity.CENTER }
    private val title = c.label("", size = Theme.bigText).apply { isSingleLine = false; maxLines = 2 }
    private val artist = c.label("", Theme.fgDim)
    private val pos = c.label("0:00", Theme.fgDim, Theme.smallText)
    private val dur = c.label("0:00", Theme.fgDim, Theme.smallText).apply { gravity = Gravity.END }
    private val shuf = control(Theme.shuffle) { Player.toggleShuffle() }
    private val rpt = control(Theme.repeat) { Player.cycleRepeat() }
    private val prevBtn = control(Theme.prev) { Player.prev() }
    private val nextBtn = control(Theme.next) { Player.next() }
    private val playIcon = PlayIcon(c.dp(Theme.playBox) * 0.6f, drop = 0f).apply { color = Theme.bg }
    private var dragging = false

    // UP NEXT: section labels (String) and songs; the queue, then the next songs from the list
    private var items: List<Any> = emptyList()
    private val upNext = c.list(Adapter({ items.size }, ::row)) { i ->
        val q = Player.queue.size
        if (i in 1..q) Player.jump(i - 1)
        else (i - (if (q > 0) q + 2 else 1)).takeIf { it >= 0 }?.let { Player.jump(q + it) }
    }.apply { swipeRows(-1) { i -> if (i in 1..Player.queue.size) Player.remove(i - 1) } }  // swipe left: unqueue

    private val seek = SeekBar(c).apply {
        val track = LayerDrawable(arrayOf(ColorDrawable(Theme.border),
            ClipDrawable(ColorDrawable(Theme.accent), Gravity.START, ClipDrawable.HORIZONTAL)))
        track.setId(0, android.R.id.background)
        track.setId(1, android.R.id.progress)
        progressDrawable = track
        thumb = GradientDrawable().apply { setColor(Theme.accent); setSize(c.dp(4), c.dp(18)) }
        minHeight = c.dp(4)
        maxHeight = c.dp(4)
        splitTrack = false
        background = null
        setPadding(0, c.dp(Theme.pad), 0, c.dp(Theme.pad))
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { if (user) pos.text = time(p) }
            override fun onStartTrackingTouch(s: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(s: SeekBar) { dragging = false; Player.seekTo(s.progress.toLong()) }
        })
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!dragging) { seek.progress = Player.position; pos.text = time(Player.position) }
            view.postDelayed(this, 500)
        }
    }

    /** Drag down anywhere (not while seeking, and with UP NEXT at its top) to close. */
    val view = SwipeDownLayout(c, { !dragging && !upNext.canScrollVertically(-1) }, onClose).apply {
        setBackgroundColor(Theme.bg)
        val p = c.dp(Theme.pad) * 2
        addView(LinearLayout(c).apply {
            setBackgroundColor(Theme.bgAlt)
            addView(c.cell("v", onClose), LayoutParams(c.dp(Theme.coverSize), -1))
            addView(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(c.label("PLAYING FROM", Theme.fgDim, Theme.smallText).apply { gravity = Gravity.CENTER })
                addView(from)
            }, LayoutParams(0, -2, 1f).apply { setMargins(0, p / 4, 0, p / 4) })
            addView(View(c), LayoutParams(c.dp(Theme.coverSize), 0))  // balances the v button
        })
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(p, p, p, p)
            addView(title)
            addView(artist)
            addView(seek, LayoutParams(-1, -2).apply { topMargin = p })
            addView(LinearLayout(c).apply {
                addView(pos, LayoutParams(0, -2, 1f))
                addView(dur, LayoutParams(0, -2, 1f))
            })
            addView(LinearLayout(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(shuf, LayoutParams(0, -2, 1f))
                addView(prevBtn, LayoutParams(0, -2, 1f))
                addView(FrameLayout(c).apply {
                    addView(View(c).apply {
                        background = LayerDrawable(arrayOf(ColorDrawable(Theme.accent), playIcon))
                        setOnClickListener { Player.toggle() }
                    }, FrameLayout.LayoutParams(c.dp(Theme.playBox), c.dp(Theme.playBox), Gravity.CENTER))
                }, LayoutParams(0, -2, 1f))
                addView(nextBtn, LayoutParams(0, -2, 1f))
                addView(rpt, LayoutParams(0, -2, 1f))
            }, LayoutParams(-1, -2).apply { topMargin = p })
        }, LayoutParams(-1, -2))
        addView(View(c).apply { setBackgroundColor(Theme.border) }, LayoutParams(-1, Theme.borderPx))
        addView(upNext, LayoutParams(-1, 0, 1f))
    }

    /** Start or stop the half-second position updates. */
    fun ticking(on: Boolean) {
        view.removeCallbacks(tick)
        if (on) tick.run()
    }

    fun update() {
        val s = Player.current
        from.text = Player.from
        title.text = s?.title
        artist.text = s?.artist
        seek.max = Player.duration
        dur.text = time(Player.duration)
        playIcon.playing = Player.isPlaying
        shuf.setTextColor(if (Player.shuffle) Theme.accent else Theme.fg)
        rpt.setTextColor(if (Player.repeat != Player.Repeat.OFF) Theme.accent else Theme.fg)
        rpt.text = if (Player.repeat == Player.Repeat.ONE) Theme.repeatOne else Theme.repeat
        val skip = s?.skipSeconds  // skip-seconds folders jump in time instead of changing songs
        prevBtn.text = if (skip != null) "-$skip" else Theme.prev
        nextBtn.text = if (skip != null) "+$skip" else Theme.next
        val q = Player.queue
        val later = Player.upcoming(20)
        items = (if (q.isEmpty()) q else listOf("QUEUE") + q) +
            (if (later.isEmpty()) later else listOf("NEXT FROM ${Player.from}") + later)
        (upNext.adapter as Adapter).notifyDataSetChanged()
    }

    private fun row(i: Int, old: View?): View {
        val item = items[i]
        val p = c.dp(Theme.pad)
        if (item is String) return ((old as? TextView) ?: c.label("", Theme.fgDim, Theme.smallText).apply {
            setPadding(p, p, p, p / 2)
            setBackgroundColor(Theme.bg)
        }).apply { text = item }
        val s = item as Song
        val v = old as? LinearLayout ?: c.twoLines().apply { setPadding(p, p / 2, p, p / 2) }
        setLines(v, v, s.title, s.artist, false)
        return v
    }

    private fun control(s: String, onClick: () -> Unit) = c.label(s, size = Theme.controlText).apply {
        gravity = Gravity.CENTER
        ellipsize = null
        setPadding(0, c.dp(Theme.pad), 0, c.dp(Theme.pad))
        setOnClickListener { onClick() }
    }

    private fun time(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
}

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

/** Full player screen: where it plays from, song, seek bar with times, and the five controls. */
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

    /** Drag down anywhere (not while seeking) to close. */
    val view = SwipeDownLayout(c, { !dragging }, onClose).apply {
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
        addView(View(c), LayoutParams(-1, 0, 1f))
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(p, 0, p, p)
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
    }

    private fun control(s: String, onClick: () -> Unit) = c.label(s, size = Theme.controlText).apply {
        gravity = Gravity.CENTER
        ellipsize = null
        setPadding(0, c.dp(Theme.pad), 0, c.dp(Theme.pad))
        setOnClickListener { onClick() }
    }

    private fun time(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
}

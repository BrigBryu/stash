package io.github.brigbryu.stash

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioManager.AUDIOFOCUS_GAIN
import android.media.AudioManager.AUDIOFOCUS_LOSS
import android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
import android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/** Holds the playing list, the queue and the one MediaPlayer. Screens and the service listen via [listeners]. */
object Player {
    enum class Repeat { OFF, ALL, ONE }

    var list: List<Song> = emptyList(); private set  // the list being played
    private val queued = ArrayList<Song>()
    val queue: List<Song> get() = queued             // songs added with a swipe: they play next, once each
    var shuffle = false; private set
    var repeat = Repeat.OFF; private set
    var from = ""; private set                    // name of the list being played
    val listeners = LinkedHashSet<() -> Unit>()

    private var order: List<Int> = emptyList()  // play order, as indexes into list
    private var pos = -1                          // position in order
    private var extra: Song? = null               // a queued song playing now; the list waits at pos
    private var mp: MediaPlayer? = null
    private var ready = false
    private var resumeOnGain = false
    private lateinit var app: Context

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private val focus by lazy {
        AudioFocusRequest.Builder(AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener {
                when (it) {
                    AUDIOFOCUS_LOSS -> pause()
                    AUDIOFOCUS_LOSS_TRANSIENT -> if (isPlaying) { pause(); resumeOnGain = true }
                    AUDIOFOCUS_GAIN -> if (resumeOnGain) { resumeOnGain = false; resume() }
                }
            }.build()
    }

    // Resume: songs in a "resume" folder remember where you stopped (saved by file path).
    private val prefs get() = app.getSharedPreferences("resume", Context.MODE_PRIVATE)
    private val ticker = Handler(Looper.getMainLooper())
    private val autosave = object : Runnable {
        override fun run() { save(); if (isPlaying) ticker.postDelayed(this, 10_000) }  // survives the app being killed
    }

    private var loaded: Song? = null  // the song inside mp (current can already point at the next one)

    /** Remember the loaded resume song's spot; near the end counts as finished. */
    private fun save() {
        val s = loaded ?: return
        val p = mp ?: return
        if (!s.resume || !ready) return
        val at = p.currentPosition
        prefs.edit().apply { if (at > 5_000 && at < p.duration - 30_000) putInt(s.path, at) else remove(s.path) }.apply()
    }

    val current get() = extra ?: order.getOrNull(pos)?.let { list[it] }
    val isPlaying get() = mp?.isPlaying == true
    val position get() = if (ready) mp!!.currentPosition else 0
    val duration get() = if (ready) mp!!.duration else 0

    /** Play [list] (called [name]) starting at index [start]. */
    fun play(ctx: Context, list: List<Song>, start: Int, name: String) {
        app = ctx.applicationContext
        this.list = list
        extra = null
        from = name
        order = makeOrder(start)
        pos = order.indexOf(start)
        load()
        // may be refused in the background (e.g. started from the car); the service is already bound then
        runCatching { app.startForegroundService(Intent(app, PlayerService::class.java)) }
    }

    fun toggle() = if (isPlaying) pause() else resume()

    fun pause() { mp?.pause(); save(); changed() }

    fun resume() {
        val p = mp ?: return
        if (ready && audio.requestAudioFocus(focus) == AUDIOFOCUS_REQUEST_GRANTED) p.start()
        ticker.removeCallbacks(autosave)
        ticker.postDelayed(autosave, 10_000)
        changed()
    }

    fun seekTo(ms: Long) { if (ready) mp?.seekTo(ms.toInt()); changed() }

    /** ⏭: jump forward in a skip-seconds folder, otherwise the next song. */
    fun next() {
        val skip = current?.skipSeconds
        if (skip != null && ready) seekTo(minOf(position + skip * 1000L, duration - 1L).coerceAtLeast(0)) else advance()
    }

    /** Go to the next song: the queue first, then the list (end of a song, errors, or ⏭ on music). */
    private fun advance() {
        when {
            queued.isNotEmpty() -> { extra = queued.removeAt(0); load() }
            pos + 1 < order.size -> { extra = null; pos++; load() }
            repeat != Repeat.OFF && order.isNotEmpty() -> { extra = null; pos = 0; load() }
        }
    }

    fun add(s: Song) { queued += s; changed() }

    fun remove(i: Int) { queued.removeAt(i); changed() }

    /** The next [n] songs from the list, after the queue. */
    fun upcoming(n: Int) = (1..n).mapNotNull { k ->
        when {
            pos + k < order.size -> list[order[pos + k]]
            repeat == Repeat.ALL && k < order.size -> list[order[(pos + k) % order.size]]
            else -> null
        }
    }

    /** Play entry [i] of UP NEXT: the queue, then [upcoming]. Queued songs before it are dropped. */
    fun jump(i: Int) {
        if (i < queued.size) {
            queued.subList(0, i).clear()
            extra = queued.removeAt(0)
        } else {
            extra = null
            pos = (pos + 1 + i - queued.size) % order.size
        }
        load()
    }

    /** ⏮: jump back in a skip-seconds folder; otherwise restart if more than 3 s in, else the previous song. */
    fun prev() {
        val skip = current?.skipSeconds
        when {
            skip != null && ready -> seekTo(maxOf(position - skip * 1000L, 0))
            position > 3000 -> seekTo(0)
            extra != null -> { extra = null; load() }  // back to the list song the queue followed
            pos > 0 -> { pos--; load() }
            repeat != Repeat.OFF && order.isNotEmpty() -> { pos = order.size - 1; load() }
            else -> seekTo(0)
        }
    }

    fun toggleShuffle() {
        shuffle = !shuffle
        val cur = order.getOrNull(pos)
        if (cur != null) { order = makeOrder(cur); pos = order.indexOf(cur) }
        changed()
    }

    fun cycleRepeat() {
        repeat = Repeat.entries[(repeat.ordinal + 1) % Repeat.entries.size]
        changed()
    }

    /** List order, or [first] followed by the rest shuffled. */
    private fun makeOrder(first: Int) =
        if (shuffle) listOf(first) + (list.indices - first).shuffled() else list.indices.toList()

    private fun onDone() {
        // the song ran to the end: a resume song starts fresh next time
        loaded?.takeIf { it.resume }?.let { prefs.edit().remove(it.path).apply() }
        when {
            repeat == Repeat.ONE -> { mp?.seekTo(0); mp?.start(); changed() }
            queued.isNotEmpty() || pos + 1 < order.size || repeat == Repeat.ALL -> advance()
            else -> { mp?.seekTo(0); changed() }  // end of the list: stop on the last song
        }
    }

    private fun load() {
        if (::app.isInitialized) save()  // leaving a song: keep its spot
        mp?.release(); mp = null; ready = false; loaded = null
        val song = current ?: return changed()
        loaded = song
        val p = MediaPlayer().apply {
            setAudioAttributes(attrs)
            setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
            setOnPreparedListener {
                ready = true
                if (song.resume) prefs.getInt(song.path, 0).takeIf { at -> at > 0 }?.let(it::seekTo)
                resume()
            }
            setOnCompletionListener { onDone() }
            setOnErrorListener { _, _, _ -> advance(); true }
        }
        mp = p
        changed()
        try { p.setDataSource(app, song.uri); p.prepareAsync() } catch (e: Exception) { advance() }
    }

    private fun changed() = listeners.toList().forEach { it() }
}

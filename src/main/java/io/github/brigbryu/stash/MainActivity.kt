package io.github.brigbryu.stash

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.READ_MEDIA_AUDIO
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.database.ContentObserver
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ListView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/**
 * Where "report an issue" goes: any web page (a form, an issue tracker). "{info}" in it is replaced with
 * the app version, Android version and phone model, e.g. a Google Form prefilled link. Forks: use your own.
 */
const val REPORT_URL = "https://docs.google.com/forms/d/e/1FAIpQLSeavJxfLOB9SOMm9ojJX6Yog3z8cl30XIaRiHwqFiQlhDHEUg/viewform"

class MainActivity : Activity() {
    private lateinit var frame: FrameLayout    // root column, with the player screen on top
    private lateinit var root: LinearLayout
    private lateinit var content: FrameLayout
    private var bar: MiniBar? = null
    private var now: NowPlaying? = null
    private var nowOpen = false
    private var keyboardUp = false
    private var backOn = false
    private val HIDE_REPORT = "hide_report"

    private var all: List<Song> = emptyList()
    private var allSongs = Playlist("ALL SONGS", emptyList())
    private var tree = Folder("", emptyList(), emptyList())  // playlists/ folder tree
    private val path = ArrayList<Folder>()                   // folders opened on home, innermost last
    private var home: List<Any> = emptyList()                // rows on home: Folder or Playlist
    private var homeQuery = ""
    private var open: Playlist? = null                       // null = home screen
    private var shown: List<Song> = emptyList()              // open playlist after the search filter
    private var query = ""

    private val homeAdapter = Adapter({ home.size }, ::homeRow)
    private val songAdapter = Adapter({ shown.size }, ::songRow)
    private val back = OnBackInvokedCallback {
        when {
            nowOpen -> showNow(false)
            open != null -> showHome()
            else -> { path.removeAt(path.size - 1); showHome() }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    /** Reload the library on the background thread (covers for the home screen too), then show it. */
    private val reload = Runnable {
        val app = applicationContext
        val px = dp(Theme.coverSize)
        Library.io.execute {
            val snap = Library.load(app)
            snap.tree.allLists().forEach { Library.cover(it, px) }
            handler.post { if (!isDestroyed) show(snap) }
        }
    }

    /** Put a loaded library on screen (main thread; fast). */
    private fun show(snap: Snapshot) {
        all = snap.all
        allSongs = Playlist("ALL SONGS", snap.music)
        tree = snap.tree
        // keep the same folders and playlist open after a library change
        val names = path.map { it.name }
        path.clear()
        var f = tree
        for (n in names) { f = f.folders.find { it.name == n } ?: break; path += f }
        open = open?.let { o -> if (o.key == allSongs.key) allSongs else tree.allLists().find { it.key == o.key } }
        filter()
        filterHome()
    }
    private val onMediaChange = object : ContentObserver(handler) {
        override fun onChange(self: Boolean) { handler.removeCallbacks(reload); handler.postDelayed(reload, 500) }
    }
    private val onPlayerChange: () -> Unit = { songAdapter.notifyDataSetChanged(); bar?.update(); now?.update() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setDecorFitsSystemWindows(false)  // we pad for bars and keyboard ourselves
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.bg)
        }
        frame = FrameLayout(this).apply {
            setBackgroundColor(Theme.bg)
            addView(root)
            setOnApplyWindowInsetsListener { v, ins ->
                val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                keyboardUp = ins.isVisible(WindowInsets.Type.ime())
                bar?.update()
                ins
            }
        }
        setContentView(frame)
    }

    override fun onResume() {
        super.onResume()
        if (!hasPermissions()) return showPermissions()
        if (bar == null) showMain()
        Library.cached?.let(::show)  // last known library right away, then refresh in the background
        reload.run()
        onPlayerChange()
        now?.ticking(nowOpen)
        Player.listeners += onPlayerChange
        contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, onMediaChange)
    }

    override fun onPause() {
        super.onPause()
        Player.listeners -= onPlayerChange
        now?.ticking(false)
        contentResolver.unregisterContentObserver(onMediaChange)
    }

    private fun hasPermissions() =
        checkSelfPermission(READ_MEDIA_AUDIO) == PERMISSION_GRANTED &&
            Environment.isExternalStorageManager()

    private fun showPermissions() {
        root.removeAllViews()
        val gap = dp(Theme.pad)
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, gap, gap, gap)
            addView(label("Needs permissions:"))
            addView(button("1. AUDIO + NOTIFICATIONS") {
                requestPermissions(arrayOf(READ_MEDIA_AUDIO, POST_NOTIFICATIONS), 1)
            }, wide(gap))
            addView(button("2. ALL FILES ACCESS") {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")))
            }, wide(gap))
        })
    }

    private fun showMain() {
        root.removeAllViews()
        content = FrameLayout(this)
        root.addView(content, LayoutParams(-1, 0, 1f))
        bar = MiniBar().also { root.addView(it.view, LayoutParams(-1, -2)) }
        now = NowPlaying(this) { showNow(false) }.also {
            it.view.visibility = View.GONE
            frame.addView(it.view)
        }
        showHome()
    }

    /** Open or close the full player screen over everything. */
    private fun showNow(on: Boolean) {
        nowOpen = on
        hideKeyboard()
        now?.view?.visibility = if (on) View.VISIBLE else View.GONE
        now?.ticking(on)
        onPlayerChange()
        updateBack()
    }

    /** Back closes the player screen, then the open playlist, then open folders; on home it leaves the app. */
    private fun updateBack() {
        val want = nowOpen || open != null || path.isNotEmpty()
        if (want == backOn) return
        backOn = want
        if (want) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
    }

    private fun hideKeyboard() =
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(frame.windowToken, 0)

    // ---- home: ALL SONGS, playlist folders, playlists ----

    private fun showHome() {
        open = null
        homeQuery = ""
        updateBack()
        hideKeyboard()
        filterHome()
        content.removeAllViews()
        lateinit var rows: ListView
        // in a folder, swipe down (with the list at the top) to step out
        content.addView(SwipeDownLayout(this, { path.isNotEmpty() && !rows.canScrollVertically(-1) }) {
            path.removeAt(path.size - 1); showHome()
        }.apply {
            setBackgroundColor(Theme.border)  // shows as the 2px line under the header
            addView(LinearLayout(context).apply {
                setBackgroundColor(Theme.bgAlt)
                val p = dp(Theme.pad)
                if (path.isEmpty()) {
                    addView(searchBox { homeQuery = it; filterHome() }.apply { setPadding(p, p, p, p) },
                        LayoutParams(-1, -2))
                } else {
                    addView(cell("<") { path.removeAt(path.size - 1); showHome() }, LayoutParams(dp(Theme.coverSize), -1))
                    addView(label(path.last().name).apply { setPadding(0, p, p, p) }, LayoutParams(0, -2, 1f))
                }
            })
            rows = list(homeAdapter) {
                when (val item = home[it]) {
                    is Folder -> { path += item; showHome() }
                    is Playlist -> showPlaylist(item)
                }
            }
            addView(rows, LayoutParams(-1, 0, 1f).apply { topMargin = Theme.borderPx })
            if (path.isEmpty() && !ui.getBoolean(HIDE_REPORT, false)) rows.addFooterView(reportLine(), null, false)
        })
    }

    private val ui get() = getSharedPreferences("ui", MODE_PRIVATE)

    /** One dim line at the bottom of home: tap to open a GitHub issue, hold to hide it for good. */
    private fun reportLine() = label("report an issue\nhold to hide", Theme.fgDim, Theme.smallText).apply {
        isSingleLine = false
        gravity = Gravity.CENTER
        val p = dp(Theme.pad) * 2
        setPadding(p, p, p, p)
        setOnClickListener { reportIssue() }
        setOnLongClickListener { ui.edit().putBoolean(HIDE_REPORT, true).apply(); showHome(); true }
    }

    /** Opens [REPORT_URL] in the browser with device info filled in; nothing is sent from the app itself. */
    private fun reportIssue() {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
        val info = "Stash $version, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPORT_URL.replace("{info}", Uri.encode(info))))) }
    }

    /** Rows for the open folder, or every playlist whose name matches the search. */
    private fun filterHome() {
        home = when {
            homeQuery.isNotEmpty() -> tree.allLists().filter { it.name.contains(homeQuery, true) }
            path.isEmpty() -> listOf(allSongs) + tree.folders + tree.lists
            else -> path.last().folders + path.last().lists
        }
        homeAdapter.notifyDataSetChanged()
    }

    private fun homeRow(i: Int, old: View?): View {
        val row = old as? LinearLayout ?: LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val p = dp(Theme.pad)
            setPadding(p, p / 2, p, p / 2)
            addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                LayoutParams(dp(Theme.coverSize), dp(Theme.coverSize)).apply { marginEnd = p })
            addView(twoLines())
        }
        val item = home[i]
        val cover = (item as? Playlist)?.let { Library.cover(it, dp(Theme.coverSize)) }  // cached by the reload
        (row.getChildAt(0) as ImageView).apply {
            // no cover: the slot stays as empty space, so every row is the same height and names line up
            setImageBitmap(cover)
        }
        val lines = row.getChildAt(1) as LinearLayout
        when {
            item is Folder -> setLines(row, lines, item.name + "/", "", false)
            item === allSongs && all.isEmpty() ->
                setLines(row, lines, allSongs.name, "no songs in /sdcard/${Library.PATH}/songs", false)
            item is Playlist -> setLines(row, lines, item.name, "", false)
        }
        return row
    }

    // ---- one playlist: search box + songs ----

    private fun showPlaylist(p: Playlist) {
        open = p
        updateBack()
        query = ""
        filter()
        content.removeAllViews()
        lateinit var rows: ListView
        val header = playlistHeader(p)
        // swipe down (with the list at the top) to go back
        content.addView(SwipeDownLayout(this, { !rows.canScrollVertically(-1) }) { showHome() }.apply {
            setBackgroundColor(Theme.border)  // shows through the gaps as borders
            addView(LinearLayout(context).apply {
                setBackgroundColor(Theme.bgAlt)
                addView(cell("<") { showHome() }, LayoutParams(dp(Theme.coverSize), -1))
                addView(searchBox {
                    query = it
                    filter()
                    header.visibility = if (it.isEmpty()) View.VISIBLE else View.GONE  // out of the way while searching
                }, LayoutParams(0, -2, 1f))
            })
            rows = list(songAdapter) { pos ->
                val i = pos - rows.headerViewsCount
                if (i !in shown.indices) return@list
                if (Player.current?.uri == shown[i].uri) Player.toggle()
                else Player.play(this@MainActivity, shown, i, p.name)
            }
            rows.addHeaderView(header, null, false)
            addView(rows, LayoutParams(-1, 0, 1f).apply { topMargin = Theme.borderPx })
        })
    }

    /** Top of an open playlist, like Spotify: big cover (if it has a .jpg) with the name under it. It scrolls with the songs. */
    private fun playlistHeader(p: Playlist) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Theme.bg)
        val pad = dp(Theme.pad) * 2
        setPadding(pad, pad, pad, pad / 2)
        val size = dp(Theme.bigCover)
        if (p.coverFile != null) {
            // the big cover decodes in the background and drops into its already-sized spot
            val img = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            addView(img, LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = pad / 2 })
            Library.io.execute { val bmp = Library.cover(p, size); img.post { img.setImageBitmap(bmp) } }
        }
        addView(label(p.name, size = Theme.bigText).apply { isSingleLine = false; maxLines = 2 })
    }

    private fun searchBox(onChange: (String) -> Unit) = EditText(this).apply {
        isSingleLine = true
        typeface = Theme.font
        textSize = Theme.textSize
        hint = "search"
        setTextColor(Theme.fg)
        setHintTextColor(Theme.fgDim)
        setBackgroundColor(Theme.bgAlt)
        textCursorDrawable = GradientDrawable().apply { setColor(Theme.accent); setSize(dp(2), 0) }
        val p = dp(Theme.pad)
        setPadding(0, p, p, p)  // the < button already gives left space
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable) = onChange(s.toString().trim())
            override fun beforeTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {}
        })
    }

    private fun filter() {
        val songs = open?.songs.orEmpty()
        shown = if (query.isEmpty()) songs
            else songs.filter { it.title.contains(query, true) || it.artist.contains(query, true) }
        songAdapter.notifyDataSetChanged()
    }

    private fun songRow(i: Int, old: View?): View {
        val row = old as? LinearLayout ?: twoLines().apply {
            val p = dp(Theme.pad)
            setPadding(p, p / 2, p, p / 2)
        }
        val s = shown[i]
        setLines(row, row, s.title, s.artist, Player.current?.uri == s.uri)
        return row
    }

    // ---- shared ----

    private fun twoLines() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(""))
        addView(label("", size = Theme.smallText))
    }

    /** Fill [v] (a [twoLines]) and color [row]; [on] inverts it (the playing song). */
    private fun setLines(row: View, v: LinearLayout, top: String, bottom: String, on: Boolean) {
        row.setBackgroundColor(if (on) Theme.accent else Theme.bg)
        (v.getChildAt(0) as TextView).apply { text = top; setTextColor(if (on) Theme.bg else Theme.fg) }
        (v.getChildAt(1) as TextView).apply {
            text = bottom
            setTextColor(if (on) Theme.bg else Theme.fgDim)
            visibility = if (bottom.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun wide(top: Int) = LayoutParams(-1, -2).apply { topMargin = top }

    /** Bottom bar while a song is loaded: title and artist, play/pause on the right. Tap it for the player screen. */
    inner class MiniBar {
        private val lines = twoLines().apply {
            val p = dp(Theme.pad)
            setPadding(p, p, 0, p)
            (getChildAt(1) as TextView).setTextColor(Theme.fgDim)
        }
        private val play = cell("") { Player.toggle() }
        private val playIcon = PlayIcon(play.textSize).also { play.background = it }
        val view = LinearLayout(this@MainActivity).apply {
            setBackgroundColor(Theme.border)  // only shows as the 2px line on top
            setPadding(0, Theme.borderPx, 0, 0)
            addView(LinearLayout(context).apply {
                setBackgroundColor(Theme.bgAlt)
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { showNow(true) }
                addView(lines, LayoutParams(0, -2, 1f))
                addView(play, LayoutParams(dp(Theme.coverSize) + dp(Theme.pad), -1))
            }, LayoutParams(-1, -2))
        }

        fun update() {
            val s = Player.current
            // only while a song is loaded, not while typing a search or on the player screen
            view.visibility = if (s == null || keyboardUp || nowOpen) View.GONE else View.VISIBLE
            (lines.getChildAt(0) as TextView).text = s?.title
            (lines.getChildAt(1) as TextView).text = s?.artist
            playIcon.playing = Player.isPlaying
        }
    }
}

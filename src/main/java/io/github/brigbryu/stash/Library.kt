package io.github.brigbryu.stash

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore.Audio.Media
import android.util.LruCache
import java.io.File
import java.text.Normalizer
import java.util.concurrent.Executors

/** [settings] are the folder settings that apply to this song (see [Library.settingsFor]): name -> value ("" if none). */
data class Song(val title: String, val artist: String, val uri: Uri, val path: String,
                val settings: Map<String, String> = emptyMap()) {
    val resume get() = Library.RESUME in settings
    /** ⏮ / ⏭ jump this many seconds instead of changing songs, or null. */
    val skipSeconds get() = settings[Library.SKIP_SECONDS]?.toIntOrNull()?.takeIf { it > 0 }
}

/** [key] tells playlists apart when two folders hold the same name. The cover is decoded on demand ([Library.cover]). */
class Playlist(val name: String, val songs: List<Song>, val coverFile: File? = null, val key: String = name)

/** The whole library as loaded at one moment: every song, ALL SONGS (music only), and the playlist tree. */
class Snapshot(val all: List<Song>, val tree: Folder) {
    val music = Library.music(all)
}

/** A folder under playlists/, only for organizing: it holds subfolders and playlists. */
class Folder(val name: String, val folders: List<Folder>, val lists: List<Playlist>, val key: String = name) {
    fun allFolders(): List<Folder> = folders + folders.flatMap { it.allFolders() }
    fun allLists(): List<Playlist> = lists + folders.flatMap { it.allLists() }
}

object Library {
    /** Library folder, relative to /sdcard. */
    const val PATH = "Music/library"

    val root get() = File(Environment.getExternalStorageDirectory(), PATH)

    // Folder settings: a ".stash" file in any folder under songs/ lists settings, one per line as
    // "name" or "name value" ("#" starts a comment). They apply to that folder and everything below it;
    // a deeper folder's value wins.
    const val SETTINGS_FILE = ".stash"
    const val RESUME = "resume"                // remember where you stopped in each file
    const val HIDE_FROM_ALL = "hide-from-all"  // leave these files out of ALL SONGS
    const val SKIP_SECONDS = "skip-seconds"    // "skip-seconds 10": ⏮ ⏭ jump 10 s instead of changing songs

    // ---- loading and caching ----
    // Loading queries Android and reads every .m3u and .stash file, so it runs on [io], never the main thread.

    /** The one background thread for library work. */
    val io = Executors.newSingleThreadExecutor()

    @Volatile private var snap: Snapshot? = null
    @Volatile private var snapAt = 0L

    /** The last loaded library, or null if nothing is loaded yet. */
    val cached get() = snap

    /** Load the library now (slow; call on [io]) and keep it as [cached]. */
    fun load(ctx: Context): Snapshot {
        val all = songs(ctx)
        return Snapshot(all, playlists(all)).also { snap = it; snapAt = SystemClock.elapsedRealtime() }
    }

    /** [cached] if it is younger than [maxAgeMs], otherwise a fresh [load] (call on [io]). */
    fun get(ctx: Context, maxAgeMs: Long): Snapshot =
        snap?.takeIf { SystemClock.elapsedRealtime() - snapAt < maxAgeMs } ?: load(ctx)

    // Decoded covers, by file, change time and size, about 8 MB at most.
    private val covers = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** The playlist's cover at roughly [px] size, decoded once and cached; null if it has none. */
    fun cover(p: Playlist, px: Int): Bitmap? {
        val f = p.coverFile ?: return null
        val key = "${f.path}|${f.lastModified()}|$px"
        return covers.get(key) ?: thumb(f, px)?.also { covers.put(key, it) }
    }

    /** All audio under library/songs/, in folder and file order (artist/album/01 - ...). */
    fun songs(ctx: Context): List<Song> {
        val out = ArrayList<Song>()
        val cols = arrayOf(Media._ID, Media.TITLE, Media.ARTIST, Media.DATA)
        ctx.contentResolver.query(
            Media.EXTERNAL_CONTENT_URI, cols,
            "${Media.RELATIVE_PATH} LIKE ?", arrayOf("$PATH/songs/%"),
            "${Media.DATA} COLLATE NOCASE"
        )?.use { c ->
            val cache = HashMap<File, Map<String, String>>()
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, c.getLong(0))
                val artist = c.getString(2)?.takeIf { it != "<unknown>" } ?: ""
                val path = c.getString(3) ?: ""
                out += Song(c.getString(1) ?: "?", artist, uri, path, settingsFor(File(path).parentFile, cache))
            }
        }
        return out
    }

    /** Settings from every .stash file between [dir] and songs/; the nearest folder wins. */
    private fun settingsFor(dir: File?, cache: HashMap<File, Map<String, String>>): Map<String, String> {
        if (dir == null || dir == root) return emptyMap()
        return cache.getOrPut(dir) {
            val own = runCatching { File(dir, SETTINGS_FILE).readLines() }.getOrDefault(emptyList())
                .map { it.substringBefore("#").trim() }.filter { it.isNotEmpty() }
                .associate { it.substringBefore(" ").lowercase() to it.substringAfter(" ", "").trim() }
            settingsFor(dir.parentFile, cache) + own
        }
    }

    /** ALL SONGS: everything not in a "hide-from-all" folder (e.g. podcasts, so shuffling music never hits an episode). */
    fun music(all: List<Song>) = all.filterNot { HIDE_FROM_ALL in it.settings }

    /** The playlists/ folder tree: subfolders and <Name>.m3u files, each sorted by name. */
    private fun playlists(all: List<Song>): Folder {
        val byPath = all.associateBy { key(it.path) }
        return folder(File(root, "playlists"), byPath)
    }

    private fun folder(dir: File, byPath: Map<String, Song>): Folder {
        val files = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
        return Folder(dir.name,
            files.filter { it.isDirectory }.map { folder(it, byPath) },
            files.filter { it.isFile && it.extension.equals("m3u", true) }.map { readPlaylist(it, byPath) },
            dir.path)
    }

    /** Entries are paths relative to the .m3u itself; missing songs are skipped. */
    private fun readPlaylist(f: File, byPath: Map<String, Song>): Playlist {
        val dir = f.parentFile
        val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
        val songs = lines.map { it.trim().removePrefix("\uFEFF") }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { byPath[key(File(dir, it).path)] }
        val cover = File(dir, f.nameWithoutExtension + ".jpg").takeIf { it.isFile }
        return Playlist(f.nameWithoutExtension, songs, cover, f.path)
    }

    /** Resolve "..", and use one Unicode form since Mac and Android filenames can differ. */
    private fun key(path: String) =
        Normalizer.normalize(File(path).toPath().normalize().toString(), Normalizer.Form.NFC)

    /** Decode a jpg at roughly [px] size (16-bit color: covers have no transparency), or null if unreadable. */
    private fun thumb(f: File, px: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        var scale = 1
        while (o.outWidth / (scale * 2) >= px && o.outHeight / (scale * 2) >= px) scale *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply {
            inSampleSize = scale
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }
}

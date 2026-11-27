package io.github.brigbryu.stash

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore.Audio.Media
import java.io.File
import java.text.Normalizer

/** [settings] are the folder settings that apply to this song (see [Library.settingsFor]): name -> value ("" if none). */
data class Song(val title: String, val artist: String, val uri: Uri, val path: String,
                val settings: Map<String, String> = emptyMap()) {
    val resume get() = Library.RESUME in settings
    /** ⏮ / ⏭ jump this many seconds instead of changing songs, or null. */
    val skipSeconds get() = settings[Library.SKIP_SECONDS]?.toIntOrNull()?.takeIf { it > 0 }
}

/** [key] tells playlists apart when two folders hold the same name. */
class Playlist(val name: String, val songs: List<Song>, val cover: Bitmap? = null, val key: String = name)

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
    fun playlists(all: List<Song>, coverPx: Int): Folder {
        val byPath = all.associateBy { key(it.path) }
        return folder(File(root, "playlists"), byPath, coverPx)
    }

    private fun folder(dir: File, byPath: Map<String, Song>, coverPx: Int): Folder {
        val files = dir.listFiles().orEmpty().filter { !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
        return Folder(dir.name,
            files.filter { it.isDirectory }.map { folder(it, byPath, coverPx) },
            files.filter { it.isFile && it.extension.equals("m3u", true) }.map { load(it, byPath, coverPx) },
            dir.path)
    }

    /** Entries are paths relative to the .m3u itself; missing songs are skipped. */
    private fun load(f: File, byPath: Map<String, Song>, coverPx: Int): Playlist {
        val dir = f.parentFile
        val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
        val songs = lines.map { it.trim().removePrefix("\uFEFF") }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { byPath[key(File(dir, it).path)] }
        val cover = thumb(File(dir, f.nameWithoutExtension + ".jpg"), coverPx)
        return Playlist(f.nameWithoutExtension, songs, cover, f.path)
    }

    /** Resolve "..", and use one Unicode form since Mac and Android filenames can differ. */
    private fun key(path: String) =
        Normalizer.normalize(File(path).toPath().normalize().toString(), Normalizer.Form.NFC)

    /** The playlist's <Name>.jpg next to its .m3u, if there is one. */
    fun coverFile(p: Playlist) =
        File(p.key.substringBeforeLast(".") + ".jpg").takeIf { p.key.endsWith(".m3u", true) && it.exists() }

    /** Decode a jpg at roughly [px] size, or null if missing. */
    fun thumb(f: File, px: Int): Bitmap? {
        if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var scale = 1
        while (o.outWidth / (scale * 2) >= px && o.outHeight / (scale * 2) >= px) scale *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = scale })
    }
}

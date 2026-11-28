package io.github.brigbryu.stash

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.service.media.MediaBrowserService

/**
 * Keeps playback alive with the screen off, shows the media notification,
 * and lets Android Auto browse the library (ALL SONGS, folders, playlists) and play from it,
 * with shuffle and repeat buttons on the car's player.
 */
class PlayerService : MediaBrowserService() {
    private lateinit var session: MediaSession
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val update = { refresh() }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = Player.pause()  // headphones unplugged
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "stash").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = Player.resume()
                override fun onPause() = Player.pause()
                override fun onSkipToNext() = Player.next()
                override fun onSkipToPrevious() = Player.prev()
                override fun onSeekTo(pos: Long) = Player.seekTo(pos)
                override fun onPlayFromMediaId(id: String, extras: Bundle?) = playId(id)
                override fun onCustomAction(action: String, extras: Bundle?) = when (action) {
                    SHUFFLE -> Player.toggleShuffle()
                    else -> Player.cycleRepeat()
                }
            })
            isActive = true
        }
        sessionToken = session.sessionToken
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), RECEIVER_NOT_EXPORTED)
        Player.listeners += update
        refresh()
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int) = START_NOT_STICKY

    override fun onDestroy() {
        Player.listeners -= update
        unregisterReceiver(noisy)
        session.release()
        super.onDestroy()
    }

    // ---- browsing (Android Auto) ----
    // ids: "root", "library", "all", "f:<folder path>", "p:<playlist path>", and songs "s:<list id>|<index>"
    // Auto shows the root's children as tabs, so the root holds one "LIBRARY" tab with the list inside,
    // like the app's home screen; opening an entry gives a back button.

    override fun onGetRoot(pkg: String, uid: Int, hints: Bundle?) = BrowserRoot("root", null)

    /** Built on the background thread from the cached library (reloaded at most every 30 s while browsing). */
    override fun onLoadChildren(id: String, result: Result<MutableList<MediaItem>>) {
        result.detach()
        Library.io.execute {
            val snap = Library.get(this, CACHE_MS)
            val items = when {
                id == "root" -> listOf(item("library", "LIBRARY", false))
                id == "library" -> listOf(item("all", "ALL SONGS", false)) + entries(snap.tree)
                id.startsWith("f:") -> snap.tree.allFolders().find { it.key == id.drop(2) }?.let(::entries).orEmpty()
                else -> list(id, snap)?.songs.orEmpty().mapIndexed { i, s ->
                    item("s:$id|$i", s.title, true, sub = s.artist)
                }
            }
            result.sendResult(items.toMutableList())
        }
    }

    private fun entries(f: Folder) =
        f.folders.map { item("f:${it.key}", it.name + "/", false) } +
            f.lists.map { item("p:${it.key}", it.name, false, icon = Library.cover(it, COVER_PX)) }

    private fun list(id: String, snap: Snapshot) =
        if (id == "all") Playlist("ALL SONGS", snap.music)
        else snap.tree.allLists().find { it.key == id.removePrefix("p:") }

    private fun item(id: String, title: String, playable: Boolean, sub: String? = null, icon: Bitmap? = null) =
        MediaItem(MediaDescription.Builder().setMediaId(id).setTitle(title).setSubtitle(sub).setIconBitmap(icon).build(),
            if (playable) MediaItem.FLAG_PLAYABLE else MediaItem.FLAG_BROWSABLE)

    /** Play the song a "s:<list id>|<index>" id points at, with its list as the playing list. */
    private fun playId(id: String) {
        val listId = id.removePrefix("s:").substringBeforeLast("|")
        val index = id.substringAfterLast("|").toIntOrNull() ?: return
        Library.io.execute {
            val pl = list(listId, Library.get(this, CACHE_MS)) ?: return@execute
            // the player lives on the main thread
            if (index in pl.songs.indices) main.post { Player.play(this, pl.songs, index, pl.name) }
        }
    }

    // ---- session state and notification ----

    /** Push the current song and state to the session and notification. */
    private fun refresh() {
        val song = Player.current
        val playing = Player.isPlaying
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
            // shuffle and repeat buttons in the car's player; the icon shows the current mode
            .addCustomAction(PlaybackState.CustomAction.Builder(SHUFFLE, "Shuffle",
                if (Player.shuffle) R.drawable.shuffle_on else R.drawable.shuffle_off).build())
            .addCustomAction(PlaybackState.CustomAction.Builder(REPEAT, "Repeat", when (Player.repeat) {
                Player.Repeat.OFF -> R.drawable.repeat_off
                Player.Repeat.ALL -> R.drawable.repeat_all
                Player.Repeat.ONE -> R.drawable.repeat_one
            }).build())
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                Player.position.toLong(), if (playing) 1f else 0f)
            .build())
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, song?.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, song?.artist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, Player.duration.toLong())
            .build())
        if (song == null) return  // only browsing (e.g. the car just connected): no notification yet
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(song.title)
            .setContentText(song.artist)
            .setContentIntent(open)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken))
            .build()
        // Android may refuse this while the app is in the background; the car's connection keeps us alive then
        runCatching { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) }
    }

    companion object {
        const val CHANNEL = "playback"
        const val COVER_PX = 256
        const val CACHE_MS = 30_000L
        const val SHUFFLE = "shuffle"
        const val REPEAT = "repeat"
    }
}

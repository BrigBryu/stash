# Stash (for AI agents)

Stash is a minimal Android music player. It has no UI for building a library: an agent (or a person) assembles folders of audio files, playlists, covers and settings, copies them to the phone, and Stash plays them. This file covers both jobs: **assembling a library** and **working on the app**.

## Assembling a library

The app reads `/sdcard/Music/library/` on the phone (`Library.PATH`). Build the library in a folder on the computer with the same layout and copy it over. `example/library/` in this repo shows the layout (playlists and settings, no audio).

```
library/
  songs/                       audio files, any subfolders
    <Artist>/<Title>.mp3
    <Artist>/<Album>/NN - <Title>.mp3
    Podcasts/<Show>/<Episode>.mp3
    Podcasts/.stash            folder settings (see below)
  playlists/
    <Name>.m3u                 a playlist
    <Name>.jpg                 its cover (optional)
    <Folder>/<Name>.m3u        playlist folders, any depth
```

- **Tags, not filenames, are what the app shows.** Give every file `title` and `artist` (ideally `album`, `album_artist`, `track`, `date`). `ffmpeg -i in.mp3 -map 0:a -c copy -map_metadata -1 -metadata title=... -metadata artist=... out.mp3` rewrites them without re-encoding.
- **Filenames** can't contain `/ \ : * ? " < > |`. Keep the real title in the tag.
- **ALL SONGS** is every file under `songs/`, in path order (so `Artist/Album/01 - ...` plays in album order).
- **Playlists** are `.m3u` files: an optional `#EXTM3U` line, then one path per line, relative to the `.m3u` file. From `playlists/X.m3u` that's `../songs/...`; from `playlists/Folder/X.m3u` it's `../../songs/...`. Lines starting with `#` are ignored. Entries that don't resolve are skipped silently, so check them:
  ```bash
  cd playlists/<folder> && grep -v '^#' "<Name>.m3u" | while read l; do [ -f "$l" ] || echo "MISSING $l"; done
  ```
- **Playlist folders** (subfolders of `playlists/`) show as folders in the app. They only organize; they never play.
- **Covers**: `<Name>.jpg` next to `<Name>.m3u`, same name. Square works best (1200x1200 is plenty). Shown small in lists, large at the top of the open playlist, and in Android Auto.
- **Folder settings**: a file named `.stash` in any folder under `songs/` applies to that folder and everything below it. One setting per line, `name` or `name value`; `#` starts a comment; a deeper folder's value wins.
  - `resume`: remember where the listener stopped in each file and continue from there. Finishing a file, or stopping in its last 30 s, starts it fresh next time.
  - `hide-from-all`: leave these files out of ALL SONGS (so shuffling music never lands on a podcast).
  - `skip-seconds N`: the skip buttons (on screen, in the car, on headphones) jump N seconds instead of changing files.

  A typical `songs/Podcasts/.stash`:
  ```
  resume
  hide-from-all
  skip-seconds 10
  ```

### Copying to the phone

With USB debugging on, push what changed and ask Android to re-index:
```bash
adb push library/songs/<Artist> /sdcard/Music/library/songs/
adb push library/playlists/<Name>.m3u /sdcard/Music/library/playlists/
adb shell content call --uri content://media --method scan_volume --arg external_primary
```
Mirror renames and deletes with `adb shell mv` / `adb shell rm`. Stash refreshes by itself when the library changes. Ask the person before deleting anything.

## Working on the app

### Ground rules

- **Plain Android framework only.** No AndroidX, Compose, Media3 or any third-party library. Kotlin, views built in code (no layout XML).
- **Look:** flat, raygui-style, gruvbox dark. No rounded corners, shadows or animations. 2px borders. Monospace font. The playing row is inverted (yellow background, dark text). Every color and size lives in `Theme.kt`.
- **Keep it small.** Few features, done simply. Propose before adding anything big.
- The app id is `io.github.brigbryu.stash`. Changing it installs a separate app and loses permissions and resume positions; forks should pick their own.

### Build and install

Needs a JDK (17+), the Android SDK (platform 37; point to it with `ANDROID_HOME` or `sdk.dir` in `local.properties`), and `adb`.
```bash
./gradlew assembleRelease
adb install -r build/outputs/apk/release/stash-release.apk
```
The release build runs R8. It's signed with the key described in `~/.android/stash-release.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) when that file exists, otherwise with the local debug key. Android only updates an installed app with an APK signed by the same key, so that key must be backed up and never changed; a fork should make its own key and app id. On first launch, grant audio access and "All files access" (needed to read `.m3u`, `.jpg` and `.stash` files).

### Checking changes on a phone

- Reinstalling stops playback and resets the queue; warn the person if they're listening.
- Screenshots: `adb exec-out screencap -p > shot.png`. Find on-screen rows with `adb shell uiautomator dump`, tap with `adb shell input tap X Y`. If the phone is locked or in use, wait.
- Playback without the UI: `adb shell dumpsys media_session` (look for `package=io.github.brigbryu.stash`), and `adb shell cmd media_session dispatch play|pause|next|previous`.
- Crashes: `adb logcat -d -b crash`.

### Releasing

1. Bump `versionCode` (+1) and `versionName` in `build.gradle.kts`.
2. `./gradlew assembleRelease`, then check the signer with `apksigner verify --print-certs build/outputs/apk/release/stash-release.apk`.
3. Copy the APK to a file named `stash.apk` and `gh release create vX.Y path/to/stash.apk --title "Stash X.Y" --notes "..."` (the `file#label` form keeps the old file name).

### Code map

| File | What's in it |
|---|---|
| `Theme.kt` | colors, sizes, bottom-bar symbols |
| `Library.kt` | library path, MediaStore song query, `.stash` folder settings, playlist folder tree, covers |
| `Player.kt` | playing list, queue, play order, shuffle, repeat, audio focus, resume positions, the one `MediaPlayer` |
| `PlayerService.kt` | foreground service, media session, notification, Android Auto browsing (`MediaBrowserService`) |
| `MainActivity.kt` | permission screen, home (folders, search), open playlist, mini bar |
| `NowPlaying.kt` | full player screen with UP NEXT |
| `Ui.kt` | label/button/list/row helpers, `swipeRows`, `SwipeDownLayout`, `PlayIcon` |

### How things fit

- **Songs** come from MediaStore, limited to `Library.PATH/songs/`.
- **Playlists** are matched to songs by normalized path (NFC, `..` resolved), so `.m3u` files written on a Mac work on the phone.
- **Folder settings** are read once per folder in `Library.songs()` and stored on each `Song.settings` (name -> value). To add one: add a constant next to `Library.RESUME`, read it from `song.settings`, and document it above. Don't special-case folder names in code.
- **Loading:** library work (MediaStore query, `.m3u`/`.stash` reads, cover decoding) runs on `Library.io`, one background thread, never the main thread. `Library.load()` builds a `Snapshot` (all songs, ALL SONGS list, playlist tree) and caches it; the home screen shows the cached one at once and swaps in a fresh one, and Android Auto reuses it for 30 s. Covers are decoded once per size into a small memory cache (`Library.cover()`).
- **Player** is a singleton; screens and the service register in `Player.listeners` and redraw on change. Resume positions live in SharedPreferences `resume`, keyed by file path, always saved for `loaded` (the song inside the MediaPlayer), never `current`, which already points at the next song while switching. `next()`/`prev()` are the buttons; `advance()` is end-of-song and errors.
- **Queue:** `Player.list` is what's playing (a playlist, in `order`); `Player.queue` is songs added by swiping a row right. `advance()` plays the queue first, one song each (`extra`), while the list waits at `pos`, then carries on with the list. Shuffle and repeat only touch the list. The queue is not saved and Android Auto doesn't show it.
- **UI:** the home screen lists ALL SONGS, folders and playlists, with a search box, and a dim "report an issue" line at the bottom that opens `REPORT_URL` (top of `MainActivity.kt`, currently a Google Form) in the browser, with `{info}` replaced by app version, Android version and phone model (for a prefilled form or issue; forks change it). Holding it hides it for good (SharedPreferences `ui`). An open playlist shows its cover and name above the songs. Swiping a song right adds it to the queue (the row flashes). The mini bar (title, artist, play/pause) opens the player screen (seek bar, shuffle, prev, play/pause, next, repeat, then UP NEXT: the queue and the next songs from the list; tap one to jump to it, swipe a queued one left to remove it). Back and swipe-down both step out: player screen, then playlist, then folder.
- **Android Auto:** one LIBRARY tab, browsing `root` -> `library` -> `all` / `f:<folder path>` / `p:<playlist path>`; songs are `s:<list id>|<index>`. Shuffle and repeat are custom actions (icons in `res/drawable/`). Sideloaded apps only show in the car with Android Auto's developer setting "Unknown sources" on. To test without a car, install the Desktop Head Unit (`sdkmanager "extras;google;auto"`), choose "Start head unit server" in Android Auto's developer menu, run `adb forward tcp:5277 tcp:5277`, then `desktop-head-unit`.

When you change behavior, update this file.

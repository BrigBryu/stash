# Stash

A small, simple music player for Android that plays files from a folder. The whole app is under 100 KB.

There's no screen for managing your library. You, or an AI agent, put the files together on your computer, copy them to the phone, and Stash plays them.

<p>
  <img src="docs/home.png" width="250" alt="Home: playlists and folders">
  <img src="docs/playlist.png" width="250" alt="An open playlist with its cover">
  <img src="docs/player.png" width="250" alt="The player screen">
</p>

## How it works

Stash reads one folder on the phone, `/sdcard/Music/library/`:

```
songs/
  Bruno Major/Nothing.mp3
  Podcasts/.stash
  Podcasts/Humans with Hank/Neal Agarwal Wants to Make You Less Productive.mp3
playlists/
  Chill/Baking.m3u
  Chill/Baking.jpg
```

- Everything in `songs/` is a song. The app shows each file's tags (title, artist), not its filename.
- A playlist is an `.m3u` text file listing song paths. A `.jpg` with the same name is its cover. Folders inside `playlists/` show up as folders.
- A `.stash` file in a song folder changes how that folder plays. For podcasts: `resume`, `hide-from-all`, `skip-seconds 10`.

[`example/library`](example/library) shows the layout, and [AGENTS.md](AGENTS.md) has the full format, how to copy it to the phone, and how to build the app.

## Features

- Playlists, playlist folders and covers
- Search
- Shuffle and repeat
- A queue: swipe a song right to play it next
- Per-folder settings: resume where you left off, 10-second skips, keep podcasts out of shuffle
- Keeps playing with the screen off, with media notification controls
- Android Auto
- Flat gruvbox look, monospace text, no animations
- Plain Android framework in Kotlin, no libraries

## Install

Android 13 or newer. Download `stash.apk` from [Releases](https://github.com/BrigBryu/stash/releases) and open it on your phone (allow installing from your browser or file manager when asked). On first launch, Stash asks for audio access and "All files access", which it needs to read your playlists and covers.

For Android Auto, sideloaded apps only show up after turning on "Unknown sources" in Android Auto's developer settings.

Made with AI coding tools. Feel free to fork.

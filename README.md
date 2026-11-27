# Stash

A simple music player for Android that plays files from a folder.

There's no screen for managing your library. You, or an AI agent, put the files together on your computer, copy them to the phone, and Stash plays them.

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

[AGENTS.md](AGENTS.md) has the full format, how to copy it to the phone, and how to build the app.

## Features

- Playlists, playlist folders and covers
- Search
- Shuffle and repeat
- Per-folder settings: resume where you left off, 10-second skips, keep podcasts out of shuffle
- Keeps playing with the screen off, with media notification controls
- Android Auto
- Flat gruvbox look, monospace text, no animations
- Plain Android framework in Kotlin, no libraries, about 85 KB

Made with AI coding tools. Feel free to fork.

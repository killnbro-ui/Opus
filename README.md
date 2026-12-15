# Opus

A fast, ad-free **YouTube Music desktop player for Windows** built in **Rust** (`axum` + `wry` / `tao` native WebView2).

## Download & Install (Windows)

No compiling needed — download the latest installer from the **[Releases](https://github.com/killnbro-ui/Opus/releases/latest)** page:

1. Download **`Opus-Setup.exe`** (Windows installer with Start Menu & Desktop shortcut, no Admin/UAC prompt required) — or **`Opus.exe`** for a standalone portable binary.
2. Run **`Opus-Setup.exe`** and launch **Opus**.

## Features

- **Borderless Liquid Glass UI** — Frameless Windows window with integrated glass window controls, full-bleed frosted top & bottom bars, and Dark / Light themes.
- **Beat-Reactive Ambient Glow** — Extracts a 2-color palette from the current track's album art and softly pulses with real-time Web Audio bass/kick analysis (with an On/Off toggle).
- **Spotify-Style Synced Lyrics** — Live timestamped `.lrc` lyrics via LRCLIB (plus smooth proportional auto-sync for plain lyrics), click-to-seek, cubic-eased scrolling, and a dedicated On/Off toggle (`L`).
- **Fast Audio Loading** — Pure-Rust InnerTube fast path (~250–350 ms) with hover-to-prefetch and automatic `yt-dlp` + `deno` fallback for age-restricted or protected tracks.
- **Personalized Quick Picks & Radio** — Optional YouTube account linking for personalized YouTube Music Quick Picks, shelves, and infinite Radio autoplay.
- **Offline Downloads & Library** — Save tracks offline with instant HTTP `206` Range seeking, playlists, likes, history, and YouTube/Spotify playlist import.
- **Discord Rich Presence** — Zero-dependency native Windows Named Pipe integration showing your current track and timestamps in Discord.
- **SponsorBlock** — Automatic skipping of non-music intros/outros/sponsors.

## Build & Run (Windows)

Requires the [Rust toolchain](https://rustup.rs/) (MSVC) and Microsoft Edge WebView2 (pre-installed on Windows 10/11).

```powershell
cargo build --release
.\target\release\Opus.exe
```

On first run, Opus automatically bootstraps `yt-dlp.exe` and `deno.exe` next to the binary for fallback extraction and playlist imports.

## Keyboard Shortcuts

| Shortcut | Action |
| --- | --- |
| `Space` / `K` | Play / Pause |
| `Ctrl+K` / `/` | Focus Search |
| `L` | Toggle Lyrics |
| `←` / `→` | Seek -5s / +5s |
| `Shift+←` / `Shift+→` | Previous / Next track |
| `↑` / `↓` | Volume up / down |
| `M` | Mute |
| `Esc` | Close Now Playing / modals |

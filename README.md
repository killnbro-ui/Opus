# Opus for Android

A fast, lightweight, ad-free **YouTube Music** player for Android (Android 6.0+ / API 23 → Android 15 / API 35) built in Kotlin, Jetpack Compose, and Media3.

## Highlights
- **Liquid Glass UI**: Real-time AGSL glass refraction on Android 13+ (with frosted blur fallback on older devices), plus a Clear ↔ Tinted slider and toggle in Settings.
- **Themes & Custom Accent Colors**: Switch between **Dark**, **Light**, **Baby Pink**, and pure-black **AMOLED** (`#000000`), and customize the app's accent color with presets or Hue / Saturation / Brightness sliders.
- **Now Playing Styles & Gestures**: Choose between **Classic**, **M3 Expressive**, and **Blur Glass** player layouts with 1080×1080 HD thumbnails, double-tap Play/Pause, vertical artwork swipe, and mini-player track swipe.
- **Audio, Playback & Offline**: Stock clean Media3 audio output, native **Device System Equalizer** launcher, Gapless playback, dual-deck Crossfade (`0–12s`), Sleep Timer with fade-out, Queue management (Play Next, Add to Queue, reorder/remove), one-tap Offline Playlist downloads, local audio file import, and YouTube Music link sharing.
- **Synced Lyrics & Custom Share Cards**: Focus-blur time-synced lyrics with offset controls, plus shareable full-bleed lyrics cards featuring 5 gradient presets and a **Custom** two-color gradient builder.
- **Built-in GitHub Auto-Updates**: Checks GitHub Releases on launch, downloads new APKs in-app with a progress bar, and installs in one tap.

## Changelog

### v1.0.10
- Added **Full-Screen Lyrics Mode** inside the Lyrics tab with larger typography, seamless unbounded luminous haze glow on the active line, and Liquid Glass header + transport pill.
- Added smooth **Marquee Scrolling** for long song titles across all 3 Now Playing styles and Full-Screen Lyrics.
- Decluttered **Blur Glass** and **M3 Expressive** title bars by grouping secondary actions (Add to playlist, Share link, Switch player UI, Start radio) into a clean `•••` popup menu.
- Fixed Classic Now Playing `Share` pill wrapping on narrower phones.

### v1.0.9
- Added **Import Local Audio Files** (MP3/M4A/FLAC/Opus/OGG/WAV) with automatic ID3 metadata & embedded cover art extraction in **Library → Offline** and **Downloaded**.
- Added **Share YouTube Music Link** (`https://music.youtube.com/watch?v=...`) in Now Playing (all 3 styles) and track `⋮` menus.
- Removed the built-in software equalizer and volume normalization to eliminate audio distortion; restored stock Media3 audio output while keeping the **Device System Equalizer** launcher.
- Fixed the **Now Playing touch-through bug** where tapping near the seekbar/bitrate label triggered underlying Settings/Library delete prompts.
- Fixed transient "Playback hiccup" error toasts, background `LibraryStore` save stalls, offline playlist registration, SponsorBlock startup stalls, background sleep timer persistence, and Android backup exclusions.

### v1.0.8
- Added real-time **Liquid Glass** engine (Android 13+ AGSL refraction + frosted fallback), bundled **Inter** typography, pure-black **AMOLED** theme, **Custom Accent Color** picker, **Focus-Blur Synced Lyrics**, double-tap Play/Pause, mini-player swipe, dual-deck Crossfade, Sleep Timer, Queue Management, and multi-select offline delete.
- Migrated **Listen Together** rooms onto `ntfy.sh` and overhauled streaming with shared OkHttp routing + network-reconnect recovery.
- Updated toolchain to AGP 8.9.1, Kotlin 2.3.10, Gradle 8.11.1 (`minSdk 23`, `targetSdk 35`, `compileSdk 36`).

### v1.0.5
- Baseline native Android release with synced lyrics, SponsorBlock, offline downloads, Spotify transfer, Listen Together, and GitHub in-app auto-updater.

## Pushing Updates to GitHub (`android` Branch)

Push to the dedicated **`android`** branch on `killnbro-ui/Opus` (keeps the Windows Rust build on `main` untouched):

```powershell
git add .
git commit -m "Release Opus Android v1.0.10"
git push origin android
```

GitHub Actions (`.github/workflows/build-apk.yml`) automatically builds **`Opus-Android.apk`** and publishes release **`android-v1.0.10`** using `RELEASE_NOTES.md`.

> **Signing tip:** Keep `OPUS_KEYSTORE_BASE64` (plus `OPUS_KEYSTORE_PASS`, `OPUS_KEY_ALIAS`, `OPUS_KEY_PASS`) configured in **GitHub → Settings → Secrets and variables → Actions** so existing users can update in-place without uninstalling.

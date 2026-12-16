# Opus for Android

A fast, lightweight, ad-free **YouTube Music** player for Android (Android 6.0+ / API 23 → Android 15 / API 35) built in Kotlin, Jetpack Compose, and Media3.

## Highlights
- **Liquid Glass UI**: Real-time AGSL glass refraction on Android 13+ (with frosted blur fallback on older devices), plus a Clear ↔ Tinted slider and toggle in Settings.
- **Themes & Custom Accent Colors**: Switch between **Dark**, **Light**, **Baby Pink**, and pure-black **AMOLED** (`#000000`), and customize the app's accent color to anything you want with presets or full Hue / Saturation / Brightness sliders.
- **Now Playing Styles**: Choose between **Classic**, **M3 Expressive**, and **Blur Glass** player layouts, complete with subtle full-screen artwork glow and 1080×1080 HD thumbnails.
- **Synced Lyrics & Custom Share Cards**: Live time-synced lyrics with offset controls, plus shareable full-bleed lyrics cards featuring 5 gradient presets and a **Custom** two-color gradient builder.
- **Ad-Free Streaming & Offline Downloads**: Background playback with lock-screen controls, SponsorBlock segment skipping, offline song downloads, YouTube Music account linking, Spotify playlist import, and Listen Together rooms.
- **Built-in GitHub Auto-Updates**: Checks GitHub Releases on launch, downloads new APKs in-app with a progress bar, and installs in one tap.

## Changelog

### v1.0.7
- Added real-time **Liquid Glass** engine (Android 13+ AGSL refraction + frosted fallback) with toggle and Clear ↔ Tinted slider.
- Replaced Christmas theme with a pure-black **AMOLED** theme (`#000000`).
- Added **Custom Accent Color** picker (8 swatches + Hue / Saturation / Brightness sliders + Reset).
- Upgraded **Share Lyrics** with 5 multi-stop gradient presets, a **Custom** gradient builder (Top/Bottom colors + Deep/Vibrant/Pastel styles), and full-bleed PNG export.
- Fixed bottom navigation pill centering and vertical alignment.
- Overhauled audio streaming with a shared OkHttp data source, updated InnerTube client routing + deep-stream probing to prevent 60-second HTTP 403 cutoffs, and automatic network-reconnect recovery.
- Updated toolchain to AGP 8.9.1, Kotlin 2.3.10, Gradle 8.11.1 (`minSdk 23`, `targetSdk 35`, `compileSdk 36`).

### v1.0.5
- Baseline native Android release with synced lyrics, SponsorBlock, offline downloads, Spotify transfer, Listen Together, and GitHub in-app auto-updater.

## Pushing Updates to GitHub (`android` Branch)

Push to the dedicated **`android`** branch on `killnbro-ui/Opus` (keeps the Windows Rust build on `main` untouched):

```powershell
git add .
git commit -m "Release Opus Android v1.0.7"
git push origin android
```

GitHub Actions (`.github/workflows/build-apk.yml`) automatically builds **`Opus-Android.apk`** and publishes release **`android-v1.0.7`** using `RELEASE_NOTES.md`.

> **Signing tip:** Keep `OPUS_KEYSTORE_BASE64` (plus `OPUS_KEYSTORE_PASS`, `OPUS_KEY_ALIAS`, `OPUS_KEY_PASS`) configured in **GitHub → Settings → Secrets and variables → Actions** so existing users can update in-place without uninstalling.

- **Audio & Playback**: 5-band built-in Equalizer + presets + Bass Boost + System EQ launcher, Volume Normalization, Gapless playback, Crossfade (`0–12s`), Sleep Timer with fade-out, Queue management (Play Next, Add to Queue, reorder/remove), and one-tap Offline Playlist downloads.

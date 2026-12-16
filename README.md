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
### v1.2
-Rewrote Crossfade into a true Spotify-style dual-deck ping-pong engine: the currently playing track is never paused, sought, or cloned mid-song; the next track pre-buffers silently from 0:00 with a full queue snapshot, hands off MediaSession atomically, blends on a 60fps smoothstep equal-power curve (cos/sin), and falls back to track metadata durations when ExoPlayer reports unknown duration.

-Upgraded Synced Lyrics (LyricsView) for smooth gliding transitions: eased focal-zone scrolling (CubicBezierEasing), GPU-driven active line scaling & lift with zero layout reflow jumps, and continuous glow, color, and blur crossfades across both full-screen and embedded views.

-Replaced all app icons with the new intertwined O Opus logo: added an Android Adaptive Icon (mipmap-anydpi-v26) with Android 13+ Material You <monochrome> layer, regenerated mdpi–xxxhdpi legacy icons, and added a theme-adaptive in-app header logo.

-Added Liquid Glass tab pill drag-to-glide with haptics, directional page transitions, left-to-right swipe-back navigation with bounded tab history, unified BackHandler, and swipe-back from Lyrics/Up Next to the Player.

-Refined Now Playing across all 3 styles: dead-center title-to-action-icon alignment in Blur Glass and Adaptive modes, improved artwork/title/control hierarchy, toned-down secondary controls, larger 36dp/38dp seekbar hit targets, and consistent spacing.

-Upgraded Library with seamless full-bleed blurred album-art backdrops (BlendMode.DstIn hero dissolve + luminance-reactive text) on opened playlists/collections, playlist sorting (Recent / A–Z / Most songs), clearer offline download badges, richer empty states, and more discoverable multi-select actions.

-Reorganized Settings into grouped sections with inline explanations for Crossfade and Liquid Glass, per-customization Reset controls, and haptic + toast feedback on changes.

-Fixed Light & Baby Pink theme contrast via ensureReadableAccent, keeping selected chips, tabs, and active highlights crisp and legible when white/bright accents are chosen.

-Hardened persistence, networking, updater & CI: AtomicFile + fd.sync() in LibraryStore, rememberSaveable navigation/library state restoration, usesCleartextTraffic="false", HTTPS/WSS-only Listen Together with host lock, HTTPS-only Spotify redirects, trusted HTTPS GitHub/CDN redirect checks in AppUpdater, BuildConfig-backed version reporting, zero !! assertions, and persistent OPUS_KEYSTORE_BASE64 enforcement in GitHub Actions.

### v1.1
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
git commit -m "Release Opus Android v1.1"
git push origin android
```

GitHub Actions (`.github/workflows/build-apk.yml`) automatically builds **`Opus-Android.apk`** and publishes release **`android-v1.1`** using `RELEASE_NOTES.md`.

> **Signing tip:** Keep `OPUS_KEYSTORE_BASE64` (plus `OPUS_KEYSTORE_PASS`, `OPUS_KEY_ALIAS`, `OPUS_KEY_PASS`) configured in **GitHub → Settings → Secrets and variables → Actions** so existing users can update in-place without uninstalling.

## Opus Android v1.0.7

A major audio, playback, UI polish, and stability release — bringing Spotify-level playback controls, iOS-inspired visual refinement, and key reliability and security fixes.

### Added — Audio, Playback & Offline
- **Built-in 5-Band Equalizer & Bass Boost**: In-app graphic EQ with 8 presets (**Flat**, **Bass Boost**, **Vocal**, **Rock**, **Pop**, **Electronic**, **Acoustic**, **Classical**), adjustable **Bass Boost** slider, defensive Android 15/OEM effect initialization, and a one-tap **Device System Equalizer** launcher in **Settings → Equalizer**.
- **Volume Normalization**: Optional `LoudnessEnhancer` audio normalization bound to ExoPlayer's audio session to keep loudness consistent across tracks.
- **Gapless Playback & Crossfade**: Early next-track pre-resolution (25s ahead) for seamless transitions, plus an adjustable `0–12s` smooth crossfade envelope.
- **Sleep Timer**: Set `10m`, `15m`, `30m`, `45m`, `60m`, or **End of current track** from the Now Playing top bar or **Settings → Playback & Audio**, featuring a smooth 3-second fade-out before pausing.
- **Queue Management**: Added **Play next** and **Add to queue** via the `⋮` track menu in playlists, albums, and collections, plus **Move Up**, **Move Down**, and **Remove** controls inside the Now Playing **Up Next** tab.
- **One-Tap Offline Playlist Sync**: Download an entire playlist, album, or library collection offline in one tap with live progress tracking.

### Added & Changed — Look, Feel & UX
- **Real-Time Liquid Glass UI**: Live AGSL glass refraction on Android 13+ (with smooth frosted blur fallback on older Android versions) plus a **Clear ↔ Tinted** slider under **Settings → Appearance**.
- **iOS-Style Typography**: Bundled the offline **Inter** font family (Regular / Medium / SemiBold / Bold) with tight SF Pro–inspired optical letter-spacing across the app.
- **True AMOLED Theme (`#000000`) & Custom Accent Picker**: Replaced the seasonal Christmas theme with pure-black AMOLED, and added 8 accent swatches plus **Hue / Saturation / Brightness** sliders (with one-tap Reset).
- **Focus-Blur Synced Lyrics**: Inactive lyric lines progressively blur by distance and smoothly transition into sharp focus as each line activates (auto-unblurring when scrolling or selecting lines to share).
- **Smooth Now Playing Swipe Gestures (All 3 UI Styles)**: Across Classic, M3 Expressive, and Blur Glass — swipe down on the top bar/handle to close, swipe up/down on artwork with elastic drag and full directional slide animation to change tracks, and swipe left/right to scrub with a live timestamp preview.
- **Quick User Account Sheet & Editable Display Name**: Tap the top-left profile/Opus avatar from any screen to change your display name (no longer stuck as "Opus User"), update/reset your profile photo, link/unlink YouTube Music, view library stats, or jump into Group Play.
- **Share Lyrics Custom Gradient Builder**: Added 5 multi-stop gradient presets (**Aurora**, **Velvet**, **Ocean**, **Crimson**, **Sunset**) plus a 6th **Custom** rainbow builder (Top/Bottom hue sliders, Deep/Vibrant/Pastel styles, auto-contrast text, and full-bleed PNG export with no corner clipping).
- **Centered Bottom Navigation Pill**: Uniform concentric inset and centered alignment around each navigation tab icon and label.

### Fixed — Stability, Playback & Security
- **Fixed Main-Thread Library Save Stalls & Races**: Moved `LibraryStore` disk writes and file deletions to a serialized, coalesced background executor with synchronized atomic state mutations — preventing UI jank and lost updates during rapid edits (e.g., EQ slider drags).
- **Fixed Offline Playlist Track Registration**: Batch-downloaded playlist tracks now persist their `localFile` path so they immediately register as available offline.
- **Fixed Slow SponsorBlock Stalling Playback Start**: Moved SponsorBlock requests onto a dedicated short-timeout OkHttp client using `suspendCancellableCoroutine`, cancelling in-flight requests cleanly when playback is ready.
- **Fixed Sleep Timer & SponsorBlock Stopping on Back**: Hoisted `PlayerController` to a process-wide singleton on `OpusApp` so leaving `MainActivity` with Back no longer cancels the sleep timer or SponsorBlock auto-skip ticker.
- **Fixed Malformed Cookie Crash**: Added `sanitizeCookieHeader()` (stripping CR/LF, control characters, and non-ASCII bytes) and guarded OkHttp header attachment so malformed cookie strings cannot crash the app.
- **Excluded Cookies from Android Backups**: Set `android:allowBackup="false"` and added `backup_rules.xml` + `data_extraction_rules.xml` excluding `opus_library.json`, databases, and shared preferences from cloud backups and device transfers.
- **Fixed Listen Together (Group Play)**: Migrated rooms off the defunct `ws.ifelse.io` server onto real multi-device pub/sub (`ntfy.sh`) with 20s keepalive pings, auto-reconnect, and instant guest track + timestamp sync.
- **Fixed Mid-Song 403 Drops**: Shared OkHttp streaming pipeline with updated InnerTube client routing, deep-stream probing past the 60s gate, and automatic network-reconnect recovery.

### Technical
- `versionCode = 9`, `versionName = "1.0.7"`
- Android build stack: `minSdk 23` (Android 6.0+), `targetSdk 35`, `compileSdk 36`, Kotlin `2.3.10`, AGP `8.9.1`, Gradle `8.11.1`.

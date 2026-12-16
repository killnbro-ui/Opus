## Opus Android v1.0.8

A major playback, UI polish, and stability release — adding Spotify-style playback controls, iOS-inspired visual refinement, and key reliability and security fixes.

### Added — Audio, Playback & Offline
- **Gapless Playback & True Dual-Deck Crossfade**: Early next-track pre-resolution (25s ahead) for seamless transitions, plus an adjustable `0–12s` overlapping equal-power (`cos`/`sin`) dual-deck crossfade.
- **Sleep Timer**: Set `10m`, `15m`, `30m`, `45m`, `60m`, or **End of current track** from the Now Playing top bar or **Settings → Playback & Audio**, with a smooth 3-second fade-out before pausing.
- **Queue Management**: Added **Play next** and **Add to queue** via the `⋮` track menu in playlists, albums, and collections, plus **Move Up**, **Move Down**, and **Remove** controls inside the Now Playing **Up Next** tab.
- **One-Tap Offline Playlist Sync & Multi-Select Delete**: Download entire playlists, albums, or library collections offline in one tap with live progress, and multi-select/delete tracks directly from **Library → Offline** or the **Downloaded** bucket (plus a quick **Delete download** action in the `⋮` menu).
- **Equalizer & Volume Normalization**: Added a one-tap **Device System Equalizer** launcher (Dolby/Dirac/system EQ), Volume Normalization toggle, and an experimental in-app 5-band EQ + Bass Boost UI in **Settings → Equalizer**.

### Added & Changed — Look, Feel & UX
- **Real-Time Liquid Glass UI**: Live AGSL glass refraction on Android 13+ (with smooth frosted blur fallback on older Android versions) plus a **Clear ↔ Tinted** slider under **Settings → Appearance**.
- **iOS-Style Typography**: Bundled the offline **Inter** font family (Regular / Medium / SemiBold / Bold) with tight SF Pro–inspired optical letter-spacing across the app.
- **True AMOLED Theme (`#000000`) & Custom Accent Picker**: Replaced the seasonal Christmas theme with pure-black AMOLED, and added 8 accent swatches plus **Hue / Saturation / Brightness** sliders (with one-tap Reset).
- **Focus-Blur Synced Lyrics**: Inactive lyric lines progressively blur by distance and smoothly transition into sharp focus as each line activates (auto-unblurring only on finger drags or when selecting lines to share).
- **Double-Tap to Play/Pause & Mini-Player Swipe**: Double-tap the central artwork area in Now Playing (all 3 UI styles) to pause/resume with an animated overlay, and swipe left/right on the floating mini-player bar to switch tracks.
- **Smooth Now Playing Swipe Gestures (All 3 UI Styles)**: Across Classic, M3 Expressive, and Blur Glass — swipe down on the top bar/handle to close, swipe up/down on artwork with elastic drag and directional slide animation to change tracks, and swipe left/right to scrub with a live timestamp preview.
- **Quick User Account Sheet & Editable Display Name**: Tap the top-left profile/Opus avatar from any screen to change your display name, update/reset your profile photo, link/unlink YouTube Music, view library stats, or jump into Group Play.
- **Share Lyrics Custom Gradient Builder**: Added 5 multi-stop gradient presets (**Aurora**, **Velvet**, **Ocean**, **Crimson**, **Sunset**) plus a 6th **Custom** rainbow builder (Top/Bottom hue sliders, Deep/Vibrant/Pastel styles, auto-contrast text, and full-bleed PNG export).
- **Centered Bottom Navigation Pill**: Uniform concentric inset and centered alignment around each navigation tab icon and label.

### Fixed — Stability, Playback & Security
- **Fixed Lyrics Focus-Blur Flicker**: Lyrics no longer unblur during programmatic auto-scroll between lines.
- **Fixed Main-Thread Library Save Stalls & Races**: Moved `LibraryStore` disk writes and file deletions to a serialized, coalesced background executor with atomic state locking.
- **Fixed Offline Playlist Track Registration**: Batch-downloaded playlist tracks now persist their `localFile` path so they immediately register as offline.
- **Fixed Slow SponsorBlock Stalling Playback Start**: Moved SponsorBlock requests onto a dedicated short-timeout cancellable OkHttp call so a slow server never stalls playback start.
- **Fixed Sleep Timer & SponsorBlock Stopping on Back**: Hoisted `PlayerController` to a process-wide singleton on `OpusApp` so leaving `MainActivity` with Back no longer cancels the sleep timer or SponsorBlock ticker.
- **Fixed Malformed Cookie Crash**: Added `sanitizeCookieHeader()` and guarded OkHttp header attachment against invalid header bytes.
- **Excluded Cookies from Android Backups**: Set `android:allowBackup="false"` and added `backup_rules.xml` + `data_extraction_rules.xml` excluding `opus_library.json`, databases, and shared preferences.
- **Fixed Listen Together (Group Play)**: Migrated rooms off the defunct `ws.ifelse.io` server onto real multi-device pub/sub (`ntfy.sh`) with keepalive pings, auto-reconnect, and instant track + timestamp sync.
- **Fixed Mid-Song 403 Drops**: Shared OkHttp streaming pipeline with updated InnerTube client routing, deep-stream probing past the 60s gate, and automatic network-reconnect recovery.

### Technical
- `versionCode = 10`, `versionName = "1.0.8"`
- Android build stack: `minSdk 23` (Android 6.0+), `targetSdk 35`, `compileSdk 36`, Kotlin `2.3.10`, AGP `8.9.1`, Gradle `8.11.1`.

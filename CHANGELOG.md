# Changelog

All notable changes to **Opus for Android** are documented in this file.

## [1.2] - 2026-12-17 (`versionCode = 14`)

### Audio & Playback (Spotify-Style Crossfade)
- Rewrote `OpusPlaybackService` crossfade into a true **dual-deck ping-pong** architecture (`startSpotifyCrossfade`):
  - Outgoing track continues playing uninterrupted on its original ExoPlayer deck from start to finish (zero mid-song seeks, zero deck cloning, zero beat stutter).
  - Incoming next track pre-buffers silently from `0:00` (`CROSSFADE_PREPARE_LEAD_MS = 6_000L`) with a full queue snapshot (`Next`, `Previous`, `Repeat`, `Shuffle` preserved) and independent `DefaultLoadControl` per deck.
  - Starts the incoming deck muted and waits for its audio renderer (`isPlaying`) before atomically switching `mediaSession.player = incoming` so Now Playing, progress, lockscreen, and lyrics advance cleanly as the new track fades in.
  - Runs a 60fps (`16ms`) smoothstep equal-power crossfade curve (`cos`/`sin`), releases the old deck cleanly, and transfers audio focus (`setAudioAttributes(..., true)`) to the newly active deck.
  - Syncs any radio/user queue tail items appended during pre-buffering so no upcoming tracks are lost.
  - Added `knownTrackDurationMs()` fallback (MediaItem `opus_dur_sec` -> `innerTube.peekStream()` -> `trackRegistry` `durationSec`/`durationStr`) so streams with unknown ExoPlayer duration still crossfade and prefetch reliably.
  - Removed the fixed 2-second secondary-deck preparation timeout and the 800ms lower trigger cutoff, plus added a 1-second retry cooldown on aborted attempts.
  - Capped watch-history `reportedIds` de-duplication cache at 4,096 entries for long radio sessions.

### Synced Lyrics
- Rebuilt `LyricsView.kt` transitions for smooth, Apple Music / Spotify-like gliding:
  - Replaced abrupt `animateScrollToItem` snaps with pixel-accurate `animateScrollBy` using `CubicBezierEasing(0.22f, 1f, 0.36f, 1f)` over `680ms` into the upper-third focal zone, with generous top/bottom `contentPadding` for first and last lines.
  - Eliminated vertical layout reflow jumps by keeping constant base typography (`fontSize`, `lineHeight`, `FontWeight.Bold`) and constant padding across all lines, driving active prominence purely on the GPU via `graphicsLayer` (`scale` `0.93f` -> `1.05f`, `-2.dp` vertical lift on a soft damped spring `dampingRatio = 0.86f, stiffness = 175f`).
  - Removed the instant `showGlassLens` composable swap so the white Gaussian halo, shadow, text color, and blur radius crossfade continuously (`520–560ms`).

### Navigation & Gestures
- Added **Liquid Glass tab pill drag-to-glide** with haptic feedback and spring tap-glide animation in `MainActivity.kt`.
- Added **directional `AnimatedContent` page transitions** across main tabs.
- Added **left-to-right swipe-back navigation**, a bounded tab history stack, and unified `BackHandler` behavior across `MainActivity.kt` and `LibraryScreen.kt`.
- Added swipe-back gesture from Lyrics and Up Next panels back to the Player in `NowPlayingSheet.kt`.
- Persisted active navigation and Library `section`/`openedBucket` state across configuration changes and process death via `rememberSaveable`.

### Now Playing UI
- Aligned title text dead-center with inline action buttons (`☆`, `↓`, `···` in Glass Blur; `♡`, `···` in Adaptive) and moved artist subtitle cleanly full-width below (`NowPlayingSheet.kt`).
- Improved visual hierarchy between artwork, title, and controls across all three player styles.
- Toned down secondary controls, widened seekbar touch targets (`36dp`/`38dp`), and standardized vertical spacing across Standard, Glass Blur, and Adaptive layouts.

### Library UI
- Added seamless full-bleed blurred album-art backdrops with `BlendMode.DstIn` hero dissolve and luminance-reactive text/buttons on opened Library, Playlist, and Collection screens (`LibraryScreen.kt`).
- Added playlist sorting options (**Recent**, **A–Z**, **Most songs**).
- Added clearer offline download status badges on `TrackRow` and playlist headers.
- Upgraded empty states with contextual icons, clear messaging, and quick action buttons (clear filter / import local audio).
- Made multi-select mode more discoverable via long-press selection and clear visual highlights.

### Settings & Themes
- Grouped related Settings options into clear sections with inline explanations for **Crossfade** and **Liquid Glass**.
- Added individual **Reset** controls for customizations and haptic + toast confirmation feedback when settings change.
- Added `ensureReadableAccent()` in `OpusTheme.kt` so bright/white custom accents automatically adapt to high-contrast charcoal (`#18181F`) on Light mode and deep rose (`#D81B60`) on Baby Pink mode.

### Brand & App Icons
- Replaced app icons with the new intertwined **O** Opus logo:
  - Added Android Adaptive Icon (`mipmap-anydpi-v26/ic_launcher.xml`) with crisp `#FFFFFF` background, centered 432×432 foreground inside the 66% safe keyline, and Android 13+ `<monochrome>` themed icon layer.
  - Regenerated all legacy launcher densities (`mipmap-mdpi` through `mipmap-xxxhdpi`).
  - Replaced `drawable/opus_logo.png` with a high-res transparent mark dynamically tinted by `colors.text` in `CommonComponents.kt` for Dark, AMOLED, and Light themes.

### Persistence, Security, Updater & CI
- Upgraded `LibraryStore.kt` persistence to `AtomicFile` + `fd.sync()` to prevent corruption on unexpected shutdowns.
- Hardened `ListenTogetherManager.kt` with `remoteHostId` lock and HTTPS/WSS-only connections.
- Hardened `SpotifyImporter.kt` with HTTPS-only Spotify host validation and a 6-hop redirect limit.
- Disabled cleartext network traffic in `AndroidManifest.xml` (`usesCleartextTraffic="false"`).
- Hardened `AppUpdater.kt` to enforce `https://github.com` release URLs and verify final redirected download hosts (`github.com` / `*.githubusercontent.com`).
- Wired `OpusApp.VERSION_NAME` and `OpusApp.VERSION_CODE` directly to `BuildConfig` so in-app update checks can never drift from `app/build.gradle.kts`.
- Removed the last remaining non-null assertion (`!!`) in `SearchScreen.kt`.
- Updated `.github/workflows/build-apk.yml` to fail fast if `OPUS_KEYSTORE_BASE64` is missing, preventing accidental releases signed with a temporary key.

---

## [1.1] - Previous Release (`versionCode = 13`)
- Added Full-Screen Lyrics mode, scrolling song titles, decluttered action menus, local audio import, and stock audio output.

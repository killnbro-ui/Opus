## Opus Android v1.2

A major polish, playback, lyrics, navigation, and brand refresh update — preserving Opus's Liquid Glass identity while making every transition, theme, and crossfade feel native and effortless.

### Highlights
- **Spotify-Style Dual-Deck Crossfade**: Rebuilt from the ground up as a true dual-deck ping-pong engine. The currently playing track is never paused, sought, or cloned mid-song; the next track pre-buffers silently from `0:00`, hands off `MediaSession` atomically, and blends on a 60fps smoothstep equal-power curve (`cos`/`sin`).
- **Gliding Synced Lyrics**: Smooth eased focal-zone scrolling (`CubicBezierEasing`), GPU-driven active line scaling and lift with zero layout reflow jumps, and continuous glow, color, and blur crossfades across both full-screen and embedded lyrics.
- **New Opus Brand Icon**: Replaced launcher, adaptive (`mipmap-anydpi-v26`), Android 13+ monochrome themed, legacy (`mdpi`–`xxxhdpi`), and theme-adaptive in-app header logos with the new intertwined **O** mark.
- **Fluid Navigation & Gestures**: Horizontal drag-to-glide Liquid Glass tab pill with haptics, directional page transitions, left-to-right swipe-back navigation with bounded tab history, and swipe-back from Lyrics/Up Next to the Player.

### UI & Theme Refinements
- **Now Playing**: Dead-center title-to-action-icon alignment across Adaptive and Glass Blur styles, improved artwork/title/control hierarchy, toned-down secondary controls, larger `36dp`/`38dp` seekbar hit targets, and consistent spacing across all three player styles.
- **Library**: Seamless full-bleed blurred album-art backdrops with `BlendMode.DstIn` hero dissolve and luminance-reactive text on opened playlists/collections, playlist sorting (Recent / A–Z / Most songs), clearer offline download badges, richer empty states, and more discoverable multi-select actions.
- **Settings**: Grouped related options into clean sections, added inline explanations for Crossfade and Liquid Glass, per-customization Reset controls, and haptic + toast feedback on changes.
- **Light & Baby Pink Contrast Fix**: Adaptive accent contrast (`ensureReadableAccent`) so bright/white custom accents remain crisp and legible on Light and Baby Pink themes.

### Reliability, Persistence & Security
- **Duration Fallback & Queue Sync**: Crossfade falls back to MediaItem metadata, cached stream metadata, and the track registry when ExoPlayer reports unknown duration, and syncs newly queued/radio tracks across deck handoffs.
- **Atomic Saves & State Restore**: `LibraryStore` now writes atomically with `AtomicFile` + `fd.sync()`, and navigation/library state survives process death via `rememberSaveable`.
- **Hardened Networking & Release Signing**: Cleartext traffic disabled (`usesCleartextTraffic="false"`), HTTPS/WSS-only Listen Together with host lock, strict HTTPS Spotify redirect validation (6-hop cap), HTTPS GitHub/CDN redirect verification in `AppUpdater`, `BuildConfig`-backed version reporting, and persistent release keystore enforcement in CI.

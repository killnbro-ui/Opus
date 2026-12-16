## Opus Android v1.1

A refined Now Playing, Full-Screen Lyrics, and offline audio update — adding immersive full-screen lyrics with seamless glow, scrolling song titles, decluttered action menus, local audio import, and clean stock audio output.

### Added
- **Full-Screen Lyrics Mode**: Tap the **Fullscreen** icon inside the Lyrics tab to expand synced focus-blur lyrics edge-to-edge over a blurred album-art backdrop with larger typography (`30.sp` active / `23.sp` inactive), a seamless unbounded luminous haze glow on the active line, and Liquid Glass header + transport controls (press Back or tap Exit to return).
- **Scrolling Marquee Song Titles**: Long song titles now smoothly scroll horizontally across **Blur Glass**, **M3 Expressive**, **Classic**, and **Full-Screen Lyrics** whenever they exceed the available width.
- **Import Local Audio Files**: Import MP3, M4A, FLAC, Opus, OGG, or WAV files from device storage directly from **Library → Offline** or the **Downloaded** bucket with automatic ID3 title, artist, duration, and embedded cover art extraction.
- **Share YouTube Music Links**: Share any song's `https://music.youtube.com/watch?v=...` link via Android's native share sheet from **Now Playing** or any track's `⋮` menu.

### Changed
- **Decluttered Now Playing Action Bars**: Reduced crowded icons next to the song title in **Blur Glass** (**Like**, **Download**, **`•••` More**) and **M3 Expressive** (**Like**, **`•••` More**), bundling **Add to playlist**, **Share link**, **Switch player UI**, and **Start radio** into a clean popup menu so song titles have room to breathe.
- **Removed Built-in Software Equalizer & Volume Normalization**: Restored stock untouched Media3/ExoPlayer audio output to eliminate sound distortion while keeping the native **Device System Equalizer** launcher under **Settings → Playback & Audio**.

### Bug Fixes
- **GitHub Updater `releases.atom` Fallback**: Fixed "Couldn't reach GitHub" on mobile carrier CGNAT IPs (`api.github.com` 60 req/hr rate limit) by falling back to `releases.atom` and showing exact HTTP/network diagnostics.
- **Fixed Share Pill Wrapping on Narrow Screens**: Tightened `GlassPillButton` padding and added single-line + horizontal scroll protection so the Classic Now Playing action pills never squash or wrap vertically on narrower phones.
- **Fixed Now Playing Touch-Through Bug**: Blocked unconsumed taps on `NowPlayingSheet` so tapping around the seekbar or bitrate label never leaks through to Settings or Library rows underneath.
- **Fixed Random "Playback Hiccup" Error Toasts**: Suppressed noisy first-attempt transient I/O error alerts during automatic client-switching and network recovery.
- **Fixed Local Track Artwork & Cleanup**: Prevented locally imported tracks from requesting invalid YouTube thumbnail URLs and automatically clean up extracted cover art on delete.

### Technical
- `versionCode = 13`, `versionName = "1.1"`
- Android build stack: `minSdk 23` (Android 6.0+), `targetSdk 35`, `compileSdk 36`, Kotlin `2.3.10`, AGP `8.9.1`, Gradle `8.11.1`.

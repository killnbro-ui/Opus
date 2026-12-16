## Opus Android v1.0.9

A focused audio quality, offline library, and bug-fix release — removing the distorting software equalizer, fixing the Now Playing touch-through bug, and adding local audio import and YouTube Music link sharing.

### Added
- **Import Local Audio Files**: Import MP3, M4A, FLAC, Opus, OGG, or WAV files from device storage directly from **Library → Offline** or the **Downloaded** bucket. Automatically extracts ID3 title, artist, duration, and embedded cover art for seamless offline playback.
- **Full-Screen Lyrics Mode**: Tap the fullscreen icon inside the Lyrics tab to expand synced lyrics across the entire screen with a blurred artwork backdrop and a compact floating transport pill (press Back or tap Exit to return).
- **Scrolling Marquee Titles & Cleaner Now Playing Controls**: Long song titles now smoothly scroll across all 3 Now Playing styles; Blur Glass and M3 Expressive group extra actions (Add to playlist, Share link, Switch player UI, Start radio) into a clean `•••` popup menu so titles have room to breathe.
- **Share YouTube Music Links**: Share any track's `https://music.youtube.com/watch?v=...` link via Android's native share sheet from **Now Playing** (Classic, M3 Expressive, and Blur Glass) or any track's `⋮` menu across Library, Playlists, Collections, and Search.

### Changed
- **Removed Built-in Software Equalizer & Volume Normalization**: Removed the experimental in-app DSP equalizer that caused audio distortion and failed to disable cleanly. Playback now runs directly through stock Media3/ExoPlayer audio output.
- **Device System Equalizer**: Kept a clean one-tap launcher under **Settings → Playback & Audio** to open your phone's native Dolby / Dirac / system equalizer panel.

### Bug Fixes
- **Fixed Now Playing Touch-Through Bug**: Tapping non-interactive areas on the Now Playing screen (such as around the seekbar or bitrate label) no longer passes touches through to **Settings** or **Library** rows underneath (which previously triggered the "Delete all downloads" dialog).
- **Fixed Random "Playback Hiccup" Error Toasts**: Suppressed noisy first-attempt transient `ERROR_CODE_IO_*` hiccup alerts while automatic client-switching and network recovery silently resume playback.
- **Fixed Local Track Artwork Fallbacks & Cleanup**: Prevented locally imported tracks from requesting invalid YouTube thumbnail URLs, and automatically clean up extracted cover art when deleting an offline track.
- **Fixed Main-Thread Library Save Stalls & Races**: Serialized `LibraryStore` disk writes and file deletions onto a background executor with atomic state locking.
- **Fixed Offline Playlist Track Registration**: Batch-downloaded playlist tracks now persist their `localFile` path immediately so they register as available offline.
- **Fixed Slow SponsorBlock Stalling Playback Start**: Moved SponsorBlock lookups onto a dedicated short-timeout cancellable OkHttp call.
- **Fixed Sleep Timer & SponsorBlock Stopping on Back**: Hoisted `PlayerController` to an application-wide singleton on `OpusApp` so background timers survive leaving `MainActivity`.
- **Security & Privacy Hardening**: Sanitized cookie headers against malformed bytes and excluded `opus_library.json`, databases, and shared preferences from Android backups (`android:allowBackup="false"`).

### Technical
- `versionCode = 11`, `versionName = "1.0.9"`
- Android build stack: `minSdk 23` (Android 6.0+), `targetSdk 35`, `compileSdk 36`, Kotlin `2.3.10`, AGP `8.9.1`, Gradle `8.11.1`.

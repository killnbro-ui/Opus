# Opus Android Studio validation plan

The UI is intentionally frozen. Do not change Compose screens, theme, navigation, layout, typography, colors, or visual assets while running this validation.

## Build checks
1. Open the project in Android Studio and allow Gradle sync to complete. The archive currently includes `gradle-wrapper.properties` but lacks `gradlew`, `gradlew.bat`, and `gradle-wrapper.jar`; use a local Gradle 8.11.1 distribution or regenerate the wrapper from Gradle 8.11.1 before using the wrapper scripts.
2. Build `app` > `assembleDebug`.
3. Run `lintDebug` and resolve any errors before release.
4. Build `assembleRelease` after configuring a persistent release keystore and the four `OPUS_*` signing environment variables.
5. Confirm the release APK installs as an update over the previous release (same application ID and signing certificate).

## Playback checks
1. Set crossfade to 5 seconds; play a queued pair of tracks with known duration. Confirm overlap begins at approximately the configured boundary.
2. Repeat with 8- and 12-second crossfade settings.
3. Test a stream where ExoPlayer initially reports unknown duration; confirm metadata fallback still triggers crossfade.
4. Test short tracks, tracks with missing duration metadata, and a queue with no next item. Crossfade must safely skip when duration/next item cannot be established.
5. Pause, resume, seek, skip next, skip previous, change queue, and toggle repeat-one during the preparation window. No stuck muted state or unexpected track advance should occur.
6. Test slow network, temporary disconnect/reconnect, and a failed secondary-deck preparation. Main playback must remain audible and recover without getting stuck.
7. Test offline downloaded tracks and mixed online/offline queues.

## App/data checks
1. Force-stop/relaunch and verify liked tracks, playlists, settings, and download records persist.
2. Add/remove tracks and playlists rapidly; verify no lost updates or corrupted library file.
3. Test search filters, suggestions, collection browsing, lyrics, and Spotify playlist import with public and invalid links.
4. Test Listen Together create/join/leave, host changes, reconnect, and malformed/insecure custom server URLs.
5. Test update check/download/install using a test release; verify invalid URL hosts are rejected and the installed package signature matches.
6. Test background playback, notification controls, audio focus interruption, headphone unplug, process recreation, and swipe-away behavior.

## Report back
Attach the first failing Build Output or Logcat stack trace, plus the device Android version. Keep the UI unchanged while fixing any failures.

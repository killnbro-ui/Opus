
## Navigation persistence patch
- Persist the selected bottom-navigation tab and bounded tab-back stack across activity recreation.
- Persist playlist and collection detail identities, plus the Library bucket selection.
- Persist the selected Library bucket inside `LibraryScreen`.
- Re-fetch collection tracks when a collection detail is restored, since its transient track list is not saved.
- Existing back priority and swipe-back behavior are unchanged; gesture conflicts with horizontally scrolling content still need device testing.

## Follow-up navigation and crossfade patch
- Persist the selected Library subsection (Your Library / Playlists / History / Offline) with `rememberSaveable`.
- Begin preparing the crossfade deck up to three seconds before the configured fade window, then realign it and start the overlap at the configured boundary.
- Clear the per-track in-flight crossfade marker after every attempt and add a short retry cooldown after failed preparation, so one failed attempt cannot permanently disable crossfade for that track.
- Restore the main player's volume and release the secondary deck in the crossfade cleanup path.
- Build/device playback testing was not available in this environment.

## Non-UI source audit patch (Android Studio test build required)
- Kept all UI source and resources unchanged; no Compose screens, theme, navigation, or visual assets were edited.
- Crossfade now falls back to the duration already embedded in MediaItem metadata, then the resolved stream metadata, then the app track registry when ExoPlayer reports an unknown duration. The fallback is also used while waiting for the configured fade boundary and when calculating the outgoing deck's remaining time.
- APK updater now accepts only HTTPS GitHub release URLs and checks the final redirected download host against GitHub's release asset hosts before writing the APK.
- Restored the release-signing fallback defaults in `app/build.gradle.kts`: store password `opus1234`, key alias `opus`, and key password `opus1234`. Environment variables still override these defaults.
- CI release workflow now refuses to publish with a temporary, randomly generated signing key. Configure the persistent `OPUS_KEYSTORE_BASE64`, `OPUS_KEYSTORE_PASS`, `OPUS_KEY_ALIAS`, and `OPUS_KEY_PASS` secrets before publishing releases; this prevents update APKs from becoming uninstall-required due to signing-key changes.
- Static XML and workflow YAML parsing passed. A full Android/Gradle compile and device playback test were not available in this environment.
- Crossfade secondary-deck preparation no longer has a fixed two-second cap. It waits while the outgoing item remains active, and exits if playback moves on or the deck becomes idle.
- Build tooling note: this archive contains `gradle-wrapper.properties` only. The official Gradle 8.11.1 wrapper scripts and JAR could not be retrieved in this environment, so the wrapper remains incomplete; use a local Gradle 8.11.1 installation or regenerate the wrapper from that distribution before using `./gradlew`.

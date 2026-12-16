# Crossfade patch notes

- Start the secondary deck muted, wait for its audio renderer, then re-align it against the live playhead before the handoff.
- Make the crossfade trigger tolerant of delayed service-loop ticks. The previous 800 ms lower bound could miss the trigger window entirely after a scheduler pause or delayed frame; the trigger now remains eligible until the outgoing track actually ends.
- Keep the existing equal-power fade curve and restore the main player's volume on all failure/cancellation paths.

Crossfade requires a non-zero duration in Settings and a queued next track. Build and test on an Android device before release.

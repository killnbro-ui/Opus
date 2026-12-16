package com.opus.music.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.opus.music.model.Track
import java.io.File

/** Custom URI scheme: the playback service resolves opus://stream/<videoId> to a fresh stream URL at load time. */
const val STREAM_SCHEME = "opus"
private const val EXTRA_DURATION_SEC = "opus_dur_sec"

private fun parseDurationStr(s: String): Long {
    if (s.isBlank()) return 0L
    val parts = s.split(":").mapNotNull { it.trim().toLongOrNull() }
    if (parts.isEmpty()) return 0L
    return parts.fold(0L) { acc, v -> acc * 60L + v }
}

fun Track.toMediaItem(offlinePath: String? = null): MediaItem {
    val sec = if (durationSec > 0L) durationSec else parseDurationStr(durationStr)
    val extras = Bundle().apply { putLong(EXTRA_DURATION_SEC, sec) }
    val meta = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(channel)
        .setExtras(extras)
    if (thumbnail.isNotBlank()) meta.setArtworkUri(Uri.parse(thumbnail))
    val uri = if (offlinePath != null) {
        Uri.fromFile(File(offlinePath))
    } else {
        Uri.parse("$STREAM_SCHEME://stream/$id")
    }
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .setMediaMetadata(meta.build())
        .build()
}

fun MediaItem.toTrack(registry: Map<String, Track>): Track {
    registry[mediaId]?.let { return it }
    val md = mediaMetadata
    return Track(
        id = mediaId,
        title = md.title?.toString().orEmpty(),
        channel = md.artist?.toString().orEmpty(),
        durationSec = md.extras?.getLong(EXTRA_DURATION_SEC) ?: 0L,
        thumbnail = md.artworkUri?.toString().orEmpty()
    )
}

fun MediaItem.isOfflineFile(): Boolean = localConfiguration?.uri?.scheme == "file"

package com.glasswave.player.model

data class Track(
    val sourceId: String,
    val platform: String,
    val title: String,
    val artist: String,
    val durationSecs: Long? = null,
    val thumbnailUrl: String? = null,
    val videoId: String? = null,
    val audiusId: String? = null,
    val position: Int = 0,
    val addedAtMs: Long = 0L,
    val playedAtMs: Long = 0L,
)

data class Playlist(
    val id: String,
    val name: String,
    val trackCount: Int = 0,
    val coverUrl: String? = null,
    val updatedAtMs: Long = 0L,
)

data class LyricLine(
    val timeSecs: Float?,
    val text: String,
)

data class ResolvedStream(
    val streamUrl: String,
    val contentType: String?,
    val headers: Map<String, String>,
    val videoUrl: String? = null,
    val videoHeaders: Map<String, String> = emptyMap(),
)

data class CloudUser(
    val uid: String,
    val displayName: String,
    val email: String,
    val photoUrl: String,
)

data class PlaybackSnapshot(
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeat: Boolean = false,
    val autoplayRadio: Boolean = true,
    val isFetchingRadio: Boolean = false,
    val bgVideoEnabled: Boolean = true,
    val sleepTimerEndMs: Long? = null,
    val sleepTimerEndOfTrack: Boolean = false,
    val sleepTimerRemainingMs: Long? = null,
    val lyrics: List<LyricLine> = emptyList(),
    val lyricOffsetMs: Long = 0L,
    val videoUrl: String? = null,
    val videoHeaders: Map<String, String> = emptyMap(),
    val errorMessage: String? = null,
) {
    val currentTrack: Track?
        get() = queue.getOrNull(currentIndex)

    val isSleepTimerActive: Boolean
        get() = sleepTimerEndOfTrack || (sleepTimerEndMs != null && (sleepTimerRemainingMs ?: 0L) > 0L)
}

/**
 * Exact same dual-hash track document ID as Windows GlassWave's dist/cloudSync.js
 * so playlists, Liked Songs, and recent plays sync 1-to-1 across Windows and Android.
 */
fun makeTrackDocId(sourceId: String): String {
    var h1 = 0x811c9dc5u.toInt()
    var h2 = 0x9e3779b9u.toInt()
    val s = sourceId.trim()
    for (i in s.indices) {
        val code = s[i].code
        h1 = (h1 xor code) * 0x01000193
        h2 = (h2 xor (code + i)) * 0x85ebca6bu.toInt()
    }
    val hex1 = (h1.toLong() and 0xffffffffL).toString(16).padStart(8, '0')
    val hex2 = (h2.toLong() and 0xffffffffL).toString(16).padStart(8, '0')
    return "trk_$hex1$hex2"
}

fun formatTimeMs(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSecs = ms / 1000L
    val mins = totalSecs / 60L
    val secs = totalSecs % 60L
    return "%d:%02d".format(mins, secs)
}

package com.glasswave.player.data

import android.content.Context
import com.glasswave.player.model.Track
import org.json.JSONArray
import org.json.JSONObject

data class SavedSession(
    val queue: List<Track>,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeat: Boolean,
    val autoplayRadio: Boolean,
    val bgVideoEnabled: Boolean,
)

object PlaybackPrefs {
    private const val PREFS_NAME = "glasswave_native_prefs"
    private const val KEY_SESSION = "saved_session_v1"
    private const val KEY_LOCAL_LIKES = "local_liked_tracks_v1"

    fun saveSession(
        context: Context,
        queue: List<Track>,
        currentIndex: Int,
        positionMs: Long,
        shuffle: Boolean,
        repeat: Boolean,
        autoplayRadio: Boolean,
        bgVideoEnabled: Boolean,
    ) {
        runCatching {
            val cappedQueue = queue.take(120)
            val arr = JSONArray()
            for (t in cappedQueue) {
                arr.put(t.toJson())
            }
            val obj = JSONObject().apply {
                put("queue", arr)
                put("currentIndex", currentIndex.coerceIn(-1, cappedQueue.lastIndex))
                put("positionMs", positionMs.coerceAtLeast(0L))
                put("shuffle", shuffle)
                put("repeat", repeat)
                put("autoplayRadio", autoplayRadio)
                put("bgVideoEnabled", bgVideoEnabled)
            }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SESSION, obj.toString())
                .apply()
        }
    }

    fun loadSession(context: Context): SavedSession? {
        return runCatching {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SESSION, null) ?: return null
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("queue") ?: JSONArray()
            val list = mutableListOf<Track>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.toTrackOrNull()?.let(list::add)
            }
            val idx = obj.optInt("currentIndex", -1).let {
                if (list.isEmpty()) -1 else it.coerceIn(0, list.lastIndex)
            }
            SavedSession(
                queue = list,
                currentIndex = idx,
                positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                shuffle = obj.optBoolean("shuffle", false),
                repeat = obj.optBoolean("repeat", false),
                autoplayRadio = obj.optBoolean("autoplayRadio", true),
                bgVideoEnabled = obj.optBoolean("bgVideoEnabled", true),
            )
        }.getOrNull()
    }

    fun saveLocalLikes(context: Context, tracks: List<Track>) {
        runCatching {
            val arr = JSONArray()
            tracks.take(250).forEach { arr.put(it.toJson()) }
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LOCAL_LIKES, arr.toString())
                .apply()
        }
    }

    fun loadLocalLikes(context: Context): List<Track> {
        return runCatching {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LOCAL_LIKES, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val out = mutableListOf<Track>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.toTrackOrNull()?.let(out::add)
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun Track.toJson(): JSONObject = JSONObject().apply {
        put("sourceId", sourceId)
        put("platform", platform)
        put("title", title)
        put("artist", artist)
        if (durationSecs != null) put("durationSecs", durationSecs)
        if (thumbnailUrl != null) put("thumbnailUrl", thumbnailUrl)
        if (videoId != null) put("videoId", videoId)
        if (audiusId != null) put("audiusId", audiusId)
    }

    private fun JSONObject.toTrackOrNull(): Track? {
        val sid = optString("sourceId").takeIf { it.isNotBlank() } ?: return null
        return Track(
            sourceId = sid,
            platform = optString("platform", "youtube"),
            title = optString("title", "Untitled"),
            artist = optString("artist", "Unknown Artist"),
            durationSecs = optLong("durationSecs", -1L).takeIf { it > 0L },
            thumbnailUrl = optString("thumbnailUrl").takeIf { it.isNotBlank() },
            videoId = optString("videoId").takeIf { it.isNotBlank() },
            audiusId = optString("audiusId").takeIf { it.isNotBlank() },
        )
    }
}

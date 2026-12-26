package com.glasswave.player.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.glasswave.player.MainActivity
import com.glasswave.player.data.CloudSyncRepository
import com.glasswave.player.data.MusicProviders
import com.glasswave.player.model.PlaybackSnapshot
import com.glasswave.player.model.ResolvedStream
import com.glasswave.player.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.random.Random

object StreamHeaderStore {
    private val map = ConcurrentHashMap<String, Map<String, String>>()
    fun put(url: String, headers: Map<String, String>) {
        if (map.size > 64) map.clear()
        map[url] = headers
    }
    fun get(url: String): Map<String, String>? = map[url]
}

object PlaybackEngine {
    private val _state = MutableStateFlow(PlaybackSnapshot())
    val state: StateFlow<PlaybackSnapshot> = _state.asStateFlow()

    @Volatile
    private var serviceRef: GlassWavePlaybackService? = null

    private var pendingQueue: Pair<List<Track>, Int>? = null

    internal fun attachService(service: GlassWavePlaybackService) {
        serviceRef = service
        pendingQueue?.let { (q, idx) ->
            pendingQueue = null
            service.playQueueInternal(q, idx)
        }
    }

    internal fun detachService(service: GlassWavePlaybackService) {
        if (serviceRef === service) serviceRef = null
    }

    internal fun updateState(transform: (PlaybackSnapshot) -> PlaybackSnapshot) {
        _state.update(transform)
    }

    fun playQueue(context: Context, tracks: List<Track>, startIndex: Int) {
        if (tracks.isEmpty()) return
        val idx = startIndex.coerceIn(0, tracks.lastIndex)
        val svc = serviceRef
        if (svc != null) {
            svc.playQueueInternal(tracks, idx)
        } else {
            // Queue will start immediately once MediaController binds GlassWavePlaybackService
            pendingQueue = tracks to idx
            runCatching {
                context.applicationContext.startService(
                    Intent(context.applicationContext, GlassWavePlaybackService::class.java)
                )
            }
        }
    }

    fun playFromQueueIndex(index: Int) {
        serviceRef?.playIndexInternal(index)
    }

    fun togglePlayPause() {
        serviceRef?.togglePlayPauseInternal()
    }

    fun skipNext() {
        serviceRef?.skipNextInternal()
    }

    fun skipPrevious() {
        serviceRef?.skipPreviousInternal()
    }

    fun seekTo(positionMs: Long) {
        serviceRef?.seekToInternal(positionMs)
    }

    fun toggleShuffle() {
        _state.update { it.copy(shuffle = !it.shuffle) }
    }

    fun toggleRepeat() {
        _state.update { it.copy(repeat = !it.repeat) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }
}

class GlassWavePlaybackService : MediaSessionService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null

    private var playJob: Job? = null
    private var lyricsJob: Job? = null
    private var prefetchJob: Job? = null
    private var progressJob: Job? = null

    private val streamCache = ConcurrentHashMap<String, Pair<ResolvedStream, Long>>()
    private var retryCountForCurrent = 0

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        val exoHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val orig = chain.request()
                val customHeaders = StreamHeaderStore.get(orig.url.toString())
                if (customHeaders.isNullOrEmpty()) {
                    chain.proceed(orig)
                } else {
                    val b = orig.newBuilder()
                    customHeaders.forEach { (k, v) -> b.header(k, v) }
                    chain.proceed(b.build())
                }
            }
            .build()

        val dataSourceFactory = OkHttpDataSource.Factory(exoHttpClient)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                PlaybackEngine.updateState { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        PlaybackEngine.updateState { it.copy(isLoading = true) }
                    }
                    Player.STATE_READY -> {
                        retryCountForCurrent = 0
                        val dur = player.duration.takeIf { it > 0L } ?: 0L
                        PlaybackEngine.updateState {
                            it.copy(
                                isLoading = false,
                                durationMs = if (dur > 0L) dur else it.durationMs,
                                errorMessage = null,
                            )
                        }
                    }
                    Player.STATE_ENDED -> {
                        handleTrackEnded()
                    }
                    Player.STATE_IDLE -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val snap = PlaybackEngine.state.value
                val track = snap.currentTrack
                if (track != null && retryCountForCurrent < 2) {
                    retryCountForCurrent++
                    streamCache.remove(track.sourceId)
                    val resumePos = player.currentPosition.coerceAtLeast(0L)
                    playIndexInternal(snap.currentIndex, resumeFromMs = resumePos)
                } else {
                    PlaybackEngine.updateState {
                        it.copy(
                            isLoading = false,
                            isPlaying = false,
                            errorMessage = "Playback error: ${error.localizedMessage ?: "stream unavailable"}",
                        )
                    }
                }
            }
        })

        val sessionPlayer = object : ForwardingPlayer(player) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .addAll(
                        COMMAND_SEEK_TO_NEXT,
                        COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        COMMAND_SEEK_TO_PREVIOUS,
                        COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    )
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    COMMAND_SEEK_TO_NEXT,
                    COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    COMMAND_SEEK_TO_PREVIOUS,
                    COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean = PlaybackEngine.state.value.queue.isNotEmpty()
            override fun hasPreviousMediaItem(): Boolean = PlaybackEngine.state.value.queue.isNotEmpty()

            override fun seekToNext() = skipNextInternal()
            override fun seekToNextMediaItem() = skipNextInternal()
            override fun seekToPrevious() = skipPreviousInternal()
            override fun seekToPreviousMediaItem() = skipPreviousInternal()
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val sessionActivity = PendingIntent.getActivity(this, 0, launchIntent, piFlags)

        val session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(sessionActivity)
            .build()
        mediaSession = session
        addSession(session)

        startProgressLoop()
        PlaybackEngine.attachService(this)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        PlaybackEngine.detachService(this)
        progressJob?.cancel()
        playJob?.cancel()
        lyricsJob?.cancel()
        prefetchJob?.cancel()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = serviceScope.launch {
            while (isActive) {
                if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val dur = player.duration.takeIf { it > 0L }
                    PlaybackEngine.updateState { st ->
                        st.copy(
                            positionMs = pos,
                            durationMs = dur ?: st.durationMs,
                            isPlaying = player.isPlaying,
                        )
                    }
                }
                delay(200L)
            }
        }
    }

    internal fun playQueueInternal(tracks: List<Track>, startIndex: Int) {
        PlaybackEngine.updateState {
            it.copy(
                queue = tracks,
                currentIndex = startIndex,
                errorMessage = null,
            )
        }
        playIndexInternal(startIndex)
    }

    internal fun playIndexInternal(index: Int, resumeFromMs: Long = 0L) {
        val snap = PlaybackEngine.state.value
        val track = snap.queue.getOrNull(index) ?: return

        playJob?.cancel()
        lyricsJob?.cancel()
        retryCountForCurrent = if (resumeFromMs > 0L) retryCountForCurrent else 0

        val fallbackDurMs = (track.durationSecs ?: 0L) * 1000L
        PlaybackEngine.updateState {
            it.copy(
                currentIndex = index,
                isLoading = true,
                positionMs = resumeFromMs,
                durationMs = if (fallbackDurMs > 0L) fallbackDurMs else 0L,
                lyrics = if (resumeFromMs > 0L) it.lyrics else emptyList(),
                videoUrl = if (resumeFromMs > 0L) it.videoUrl else null,
                videoHeaders = if (resumeFromMs > 0L) it.videoHeaders else emptyMap(),
                errorMessage = null,
            )
        }

        if (resumeFromMs == 0L) {
            lyricsJob = serviceScope.launch {
                val fetched = runCatching { MusicProviders.fetchLyrics(track.artist, track.title) }
                    .getOrDefault(emptyList())
                if (PlaybackEngine.state.value.currentTrack?.sourceId == track.sourceId) {
                    PlaybackEngine.updateState { it.copy(lyrics = fetched) }
                }
            }
        }

        playJob = serviceScope.launch {
            try {
                val resolved = getOrResolveStream(track)
                StreamHeaderStore.put(resolved.streamUrl, resolved.headers)
                if (resolved.videoUrl != null) {
                    StreamHeaderStore.put(resolved.videoUrl, resolved.videoHeaders)
                }
                PlaybackEngine.updateState {
                    it.copy(
                        videoUrl = resolved.videoUrl,
                        videoHeaders = resolved.videoHeaders,
                    )
                }

                val metaBuilder = MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle("GlassWave")
                track.thumbnailUrl?.takeIf { it.startsWith("http") }?.let {
                    metaBuilder.setArtworkUri(Uri.parse(it))
                }

                val item = MediaItem.Builder()
                    .setMediaId(track.sourceId)
                    .setUri(resolved.streamUrl)
                    .setMimeType(resolved.contentType)
                    .setMediaMetadata(metaBuilder.build())
                    .build()

                player.setMediaItem(item, resumeFromMs)
                player.prepare()
                player.play()

                CloudSyncRepository.recordRecentTrackAsync(track)
                prefetchNextTrack(index)
            } catch (e: Exception) {
                PlaybackEngine.updateState {
                    it.copy(
                        isLoading = false,
                        isPlaying = false,
                        errorMessage = e.localizedMessage ?: "Failed to load track",
                    )
                }
            }
        }
    }

    private suspend fun getOrResolveStream(track: Track): ResolvedStream {
        val now = System.currentTimeMillis()
        streamCache[track.sourceId]?.let { (cached, expiresAt) ->
            if (expiresAt > now) return cached
        }
        val fresh = withContext(Dispatchers.IO) { MusicProviders.resolveStream(track) }
        streamCache[track.sourceId] = fresh to (now + 40L * 60L * 1000L)
        return fresh
    }

    private fun prefetchNextTrack(currentIndex: Int) {
        prefetchJob?.cancel()
        val snap = PlaybackEngine.state.value
        val nextTrack = snap.queue.getOrNull(currentIndex + 1) ?: return
        prefetchJob = serviceScope.launch(Dispatchers.IO) {
            runCatching { getOrResolveStream(nextTrack) }
        }
    }

    private fun handleTrackEnded() {
        val snap = PlaybackEngine.state.value
        if (snap.repeat) {
            player.seekTo(0L)
            player.play()
            return
        }
        if (snap.queue.isEmpty()) return
        val nextIdx = computeNextIndex(snap)
        if (nextIdx != null) {
            playIndexInternal(nextIdx)
        } else {
            PlaybackEngine.updateState { it.copy(isPlaying = false) }
        }
    }

    private fun computeNextIndex(snap: PlaybackSnapshot): Int? {
        if (snap.queue.isEmpty()) return null
        if (snap.shuffle && snap.queue.size > 1) {
            var candidate = Random.nextInt(snap.queue.size)
            if (candidate == snap.currentIndex) candidate = (candidate + 1) % snap.queue.size
            return candidate
        }
        return if (snap.currentIndex + 1 < snap.queue.size) snap.currentIndex + 1 else null
    }

    internal fun togglePlayPauseInternal() {
        if (player.mediaItemCount == 0) {
            val snap = PlaybackEngine.state.value
            if (snap.currentIndex >= 0) playIndexInternal(snap.currentIndex)
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
            }
            player.play()
        }
    }

    internal fun skipNextInternal() {
        val snap = PlaybackEngine.state.value
        if (snap.queue.isEmpty()) return
        val nextIdx = computeNextIndex(snap) ?: 0
        playIndexInternal(nextIdx)
    }

    internal fun skipPreviousInternal() {
        val snap = PlaybackEngine.state.value
        if (snap.queue.isEmpty()) return
        if (player.currentPosition > 3500L) {
            player.seekTo(0L)
            return
        }
        val prevIdx = if (snap.currentIndex > 0) snap.currentIndex - 1 else snap.queue.lastIndex
        playIndexInternal(prevIdx)
    }

    internal fun seekToInternal(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        player.seekTo(clamped)
        PlaybackEngine.updateState { it.copy(positionMs = clamped) }
    }
}

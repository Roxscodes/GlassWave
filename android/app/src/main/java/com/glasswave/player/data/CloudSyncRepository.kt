package com.glasswave.player.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.glasswave.player.GlassWaveApp
import com.glasswave.player.model.CloudUser
import com.glasswave.player.model.Playlist
import com.glasswave.player.model.Track
import com.glasswave.player.model.makeTrackDocId
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors

object CloudSyncRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val firebaseApp: FirebaseApp by lazy { FirebaseApp.getInstance() }
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance(firebaseApp) }
    private val db: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance(firebaseApp, GlassWaveApp.FIRESTORE_DATABASE_ID)
    }

    private val _user = MutableStateFlow<CloudUser?>(null)
    val user: StateFlow<CloudUser?> = _user.asStateFlow()

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _recentTracks = MutableStateFlow<List<Track>>(emptyList())
    val recentTracks: StateFlow<List<Track>> = _recentTracks.asStateFlow()

    private val _activePlaylistId = MutableStateFlow<String?>(null)
    val activePlaylistId: StateFlow<String?> = _activePlaylistId.asStateFlow()

    private val _activePlaylistTracks = MutableStateFlow<List<Track>>(emptyList())
    val activePlaylistTracks: StateFlow<List<Track>> = _activePlaylistTracks.asStateFlow()

    const val LIKED_PLAYLIST_ID = "pl_liked_songs"

    private val _likedTracks = MutableStateFlow<List<Track>>(emptyList())
    val likedTracks: StateFlow<List<Track>> = _likedTracks.asStateFlow()

    private val _likedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val likedTrackIds: StateFlow<Set<String>> = _likedTrackIds.asStateFlow()

    private val _authStatus = MutableStateFlow<String?>(null)
    val authStatus: StateFlow<String?> = _authStatus.asStateFlow()

    private val _isAppInForeground = MutableStateFlow(true)

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    private var playlistsReg: ListenerRegistration? = null
    private var recentsReg: ListenerRegistration? = null
    private var likedReg: ListenerRegistration? = null
    private var activeTracksReg: ListenerRegistration? = null
    private var initialized = false
    private var appContext: Context? = null

    private var authServer: LocalAuthServer? = null

    fun init(context: Context? = null) {
        if (context != null) {
            appContext = context.applicationContext
        }
        if (initialized) return
        initialized = true

        appContext?.let { ctx ->
            val local = PlaybackPrefs.loadLocalLikes(ctx)
            _likedTracks.value = local
            _likedTrackIds.value = local.map { it.sourceId }.toSet()
        }

        auth.addAuthStateListener { fa ->
            val u = fa.currentUser
            if (u == null) {
                stopListeners()
                _user.value = null
                _playlists.value = emptyList()
                _recentTracks.value = emptyList()
                _activePlaylistTracks.value = emptyList()
                appContext?.let { ctx ->
                    val local = PlaybackPrefs.loadLocalLikes(ctx)
                    _likedTracks.value = local
                    _likedTrackIds.value = local.map { it.sourceId }.toSet()
                }
            } else {
                _user.value = u.toCloudUser()
                scope.launch {
                    runCatching { ensureUserProfile(u) }
                    startCoreListeners(u.uid)
                }
            }
        }
    }

    private fun FirebaseUser.toCloudUser(): CloudUser = CloudUser(
        uid = uid,
        displayName = displayName?.takeIf { it.isNotBlank() }
            ?: email?.substringBefore("@")
            ?: "GlassWave User",
        email = email.orEmpty(),
        photoUrl = photoUrl?.toString().orEmpty(),
    )

    private fun stopListeners() {
        playlistsReg?.remove(); playlistsReg = null
        recentsReg?.remove(); recentsReg = null
        likedReg?.remove(); likedReg = null
        activeTracksReg?.remove(); activeTracksReg = null
    }

    private suspend fun ensureUserProfile(u: FirebaseUser) {
        val ref = db.collection("users").document(u.uid)
        val displayName = (u.displayName?.takeIf { it.isNotBlank() }
            ?: u.email?.substringBefore("@")
            ?: "GlassWave User").take(80)
        val email = u.email.orEmpty().take(200)
        val photoUrl = u.photoUrl?.toString().orEmpty().take(500)

        val exists = runCatching { ref.get().await().exists() }.getOrDefault(false)
        if (!exists) {
            ref.set(
                mapOf(
                    "ownerId" to u.uid,
                    "displayName" to displayName,
                    "email" to email,
                    "photoUrl" to photoUrl,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
        } else {
            ref.update(
                mapOf(
                    "displayName" to displayName,
                    "email" to email,
                    "photoUrl" to photoUrl,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
        }
    }

    private fun startCoreListeners(uid: String) {
        stopListeners()

        playlistsReg = db.collection("users").document(uid).collection("playlists")
            .whereEqualTo("ownerId", uid)
            .limit(50)
            .addSnapshotListener { snap, _ ->
                snap ?: return@addSnapshotListener
                val list = snap.documents.map { doc ->
                    Playlist(
                        id = doc.id,
                        name = doc.getString("name").orEmpty().ifBlank { "Untitled Playlist" },
                        trackCount = (doc.getLong("trackCount") ?: 0L).toInt(),
                        coverUrl = doc.getString("coverUrl")?.takeIf { it.isNotBlank() },
                        updatedAtMs = doc.getTimestamp("updatedAt").toMillisSafe(),
                    )
                }.sortedByDescending { it.updatedAtMs }
                _playlists.value = list
            }

        recentsReg = db.collection("users").document(uid).collection("recentTracks")
            .whereEqualTo("ownerId", uid)
            .limit(50)
            .addSnapshotListener { snap, _ ->
                snap ?: return@addSnapshotListener
                val tracks = snap.documents
                    .mapNotNull { it.toTrackOrNull() }
                    .sortedByDescending { it.playedAtMs }
                    .take(16)
                _recentTracks.value = tracks
            }

        likedReg = db.collection("users").document(uid)
            .collection("playlists").document(LIKED_PLAYLIST_ID)
            .collection("tracks")
            .whereEqualTo("ownerId", uid)
            .limit(200)
            .addSnapshotListener { snap, _ ->
                snap ?: return@addSnapshotListener
                val tracks = snap.documents
                    .mapNotNull { it.toTrackOrNull() }
                    .sortedByDescending { it.addedAtMs }
                _likedTracks.value = tracks
                _likedTrackIds.value = tracks.map { it.sourceId }.toSet()
                appContext?.let { PlaybackPrefs.saveLocalLikes(it, tracks) }
            }

        _activePlaylistId.value?.let { subscribePlaylistTracks(it) }
    }

    fun subscribePlaylistTracks(playlistId: String?) {
        activeTracksReg?.remove()
        activeTracksReg = null
        _activePlaylistId.value = playlistId
        val uid = auth.currentUser?.uid
        if (uid == null || playlistId.isNullOrBlank()) {
            _activePlaylistTracks.value = emptyList()
            return
        }

        activeTracksReg = db.collection("users").document(uid)
            .collection("playlists").document(playlistId)
            .collection("tracks")
            .whereEqualTo("ownerId", uid)
            .limit(200)
            .addSnapshotListener { snap, _ ->
                snap ?: return@addSnapshotListener
                val tracks = snap.documents
                    .mapNotNull { it.toTrackOrNull() }
                    .sortedWith(compareBy<Track> { it.position }.thenBy { it.addedAtMs })
                _activePlaylistTracks.value = tracks
            }
    }

    private fun Timestamp?.toMillisSafe(): Long = this?.toDate()?.time ?: 0L

    private fun DocumentSnapshot.toTrackOrNull(): Track? {
        val sourceId = getString("sourceId")?.takeIf { it.isNotBlank() } ?: return null
        val platform = getString("platform").orEmpty().ifBlank { "youtube" }
        val dur = getLong("durationSecs")?.takeIf { it > 0L }
        return Track(
            sourceId = sourceId,
            platform = platform,
            title = getString("title").orEmpty().ifBlank { "Untitled" },
            artist = getString("artist").orEmpty().ifBlank { "Unknown Artist" },
            durationSecs = dur,
            thumbnailUrl = getString("thumbnailUrl")?.takeIf { it.isNotBlank() },
            videoId = getString("videoId")?.takeIf { it.isNotBlank() },
            audiusId = getString("audiusId")?.takeIf { it.isNotBlank() },
            position = (getLong("position") ?: 0L).toInt(),
            addedAtMs = getTimestamp("addedAt").toMillisSafe(),
            playedAtMs = getTimestamp("playedAt").toMillisSafe(),
        )
    }

    private fun normalizePlatform(track: Track): String? {
        val p = track.platform.lowercase()
        if (p in setOf("youtube", "audius", "local")) return p
        val sid = track.sourceId.lowercase()
        return when {
            "youtube.com" in sid || "youtu.be" in sid || sid.startsWith("youtube:") || sid.startsWith("yt:") -> "youtube"
            sid.startsWith("audius:") || "audius.co" in sid -> "audius"
            sid.startsWith("local://") -> "local"
            else -> null
        }
    }

    suspend fun createPlaylist(name: String): Result<Playlist> = runCatching {
        val uid = auth.currentUser?.uid ?: error("Sign in with Google to create playlists")
        val clean = name.trim().take(80)
        require(clean.isNotEmpty()) { "Playlist name cannot be empty" }

        val pid = "pl_${System.currentTimeMillis().toString(36)}_${UUID.randomUUID().toString().take(8)}"
        db.collection("users").document(uid).collection("playlists").document(pid).set(
            mapOf(
                "ownerId" to uid,
                "name" to clean,
                "coverUrl" to "",
                "trackCount" to 0,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
        ).await()
        Playlist(id = pid, name = clean, trackCount = 0)
    }

    suspend fun deletePlaylist(playlistId: String): Result<Unit> = runCatching {
        val uid = auth.currentUser?.uid ?: error("Not signed in")
        val plRef = db.collection("users").document(uid).collection("playlists").document(playlistId)
        val snap = plRef.collection("tracks").whereEqualTo("ownerId", uid).limit(200).get().await()
        val batch = db.batch()
        snap.documents.forEach { batch.delete(it.reference) }
        batch.delete(plRef)
        batch.commit().await()
    }

    suspend fun addTrackToPlaylist(playlistId: String, track: Track): Result<Boolean> = runCatching {
        val uid = auth.currentUser?.uid ?: error("Sign in with Google to save tracks to playlists")
        val platform = normalizePlatform(track) ?: error("Cloud playlists support YouTube & Audius tracks")
        val sourceId = track.sourceId.trim().take(300)
        val trackDocId = makeTrackDocId(sourceId)
        val plRef = db.collection("users").document(uid).collection("playlists").document(playlistId)
        val tracksRef = plRef.collection("tracks")
        val existingSnap = tracksRef.whereEqualTo("ownerId", uid).limit(200).get().await()

        if (existingSnap.documents.any { it.id == trackDocId }) {
            return@runCatching true
        }

        val existing = existingSnap.documents.mapNotNull { it.toTrackOrNull() }
        val nextPos = (existing.maxOfOrNull { it.position } ?: -1) + 1
        val nextCount = existing.size + 1
        val coverUrl = (existing.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
            ?: track.thumbnailUrl.orEmpty()).take(500)
        val vid = if (platform == "youtube") (track.videoId ?: MusicProviders.extractYouTubeId(sourceId).orEmpty()) else ""
        val aid = if (platform == "audius") (track.audiusId ?: sourceId.removePrefix("audius://")) else ""

        val batch = db.batch()
        batch.set(
            tracksRef.document(trackDocId),
            mapOf(
                "ownerId" to uid,
                "playlistId" to playlistId,
                "sourceId" to sourceId,
                "platform" to platform,
                "title" to track.title.trim().take(200).ifBlank { "Untitled" },
                "artist" to track.artist.trim().take(150).ifBlank { "Unknown Artist" },
                "durationSecs" to (track.durationSecs ?: 0L).coerceIn(0L, 86400L),
                "thumbnailUrl" to track.thumbnailUrl.orEmpty().take(500),
                "videoId" to vid.take(32),
                "audiusId" to aid.take(64),
                "position" to nextPos,
                "addedAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
        )
        batch.update(
            plRef,
            mapOf(
                "coverUrl" to coverUrl,
                "trackCount" to nextCount,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
        )
        batch.commit().await()
        false
    }

    suspend fun removeTrackFromPlaylist(playlistId: String, sourceId: String): Result<Unit> = runCatching {
        val uid = auth.currentUser?.uid ?: error("Not signed in")
        val trackDocId = makeTrackDocId(sourceId)
        val plRef = db.collection("users").document(uid).collection("playlists").document(playlistId)
        val tracksRef = plRef.collection("tracks")
        val existingSnap = tracksRef.whereEqualTo("ownerId", uid).limit(200).get().await()
        val remaining = existingSnap.documents
            .filter { it.id != trackDocId }
            .mapNotNull { it.toTrackOrNull() }
            .sortedWith(compareBy<Track> { it.position }.thenBy { it.addedAtMs })
        val nextCover = remaining.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl.orEmpty().take(500)

        val batch = db.batch()
        batch.delete(tracksRef.document(trackDocId))
        batch.update(
            plRef,
            mapOf(
                "coverUrl" to nextCover,
                "trackCount" to remaining.size,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
        )
        batch.commit().await()
    }

    fun recordRecentTrackAsync(track: Track) {
        val uid = auth.currentUser?.uid ?: return
        val platform = normalizePlatform(track) ?: return
        scope.launch {
            runCatching {
                val sourceId = track.sourceId.trim().take(300)
                val docId = makeTrackDocId(sourceId)
                val vid = if (platform == "youtube") (track.videoId ?: MusicProviders.extractYouTubeId(sourceId).orEmpty()) else ""
                val aid = if (platform == "audius") (track.audiusId ?: sourceId.removePrefix("audius://")) else ""
                db.collection("users").document(uid)
                    .collection("recentTracks").document(docId)
                    .set(
                        mapOf(
                            "ownerId" to uid,
                            "sourceId" to sourceId,
                            "platform" to platform,
                            "title" to track.title.trim().take(200).ifBlank { "Untitled" },
                            "artist" to track.artist.trim().take(150).ifBlank { "Unknown Artist" },
                            "durationSecs" to (track.durationSecs ?: 0L).coerceIn(0L, 86400L),
                            "thumbnailUrl" to track.thumbnailUrl.orEmpty().take(500),
                            "videoId" to vid.take(32),
                            "audiusId" to aid.take(64),
                            "playedAt" to FieldValue.serverTimestamp(),
                        )
                    ).await()
            }
        }
    }

    suspend fun signInWithGoogle(context: Context): Result<CloudUser> = runCatching {
        _authStatus.value = "Opening Google Sign-In..."
        val server = LocalAuthServer().also {
            authServer?.close()
            authServer = it
        }
        val sessionId = UUID.randomUUID().toString().replace("-", "")
        val port = withContext(Dispatchers.IO) { server.start(sessionId) }
        val authUrl = "http://localhost:$port/auth?session=$sessionId"

        withContext(Dispatchers.Main) {
            try {
                CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(authUrl))
            } catch (_: Exception) {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        try {
            val tokens = withTimeout(180_000L) { server.awaitTokens() }
            _authStatus.value = "Returning to app..."

            // Wait until GlassWave is back in the foreground so Android/One UI lifts
            // background network restrictions before Firebase exchanges the credential.
            if (!_isAppInForeground.value) {
                withTimeoutOrNull(15_000L) {
                    _isAppInForeground.first { it }
                }
            }
            // Brief settle delay so Android's network stack unfreezes sockets after resume
            delay(450L)

            _authStatus.value = "Completing sign-in..."
            val cred = GoogleAuthProvider.getCredential(tokens.first, tokens.second)

            var lastErr: Exception? = null
            val retryDelaysMs = longArrayOf(800L, 1500L, 2400L, 3500L)
            for (attempt in 0..retryDelaysMs.size) {
                try {
                    val result = auth.signInWithCredential(cred).await()
                    val firebaseUser = result.user ?: error("Google Sign-In returned no user")
                    _authStatus.value = null
                    return@runCatching firebaseUser.toCloudUser()
                } catch (e: Exception) {
                    lastErr = e
                    val isNetworkErr = e is FirebaseNetworkException ||
                        e is java.io.IOException ||
                        (e.message?.contains("network", ignoreCase = true) == true) ||
                        (e.message?.contains("timeout", ignoreCase = true) == true)
                    if (!isNetworkErr || attempt >= retryDelaysMs.size) {
                        throw e
                    }
                    _authStatus.value = "Reconnecting (${attempt + 1}/${retryDelaysMs.size})..."
                    delay(retryDelaysMs[attempt])
                }
            }
            throw (lastErr ?: IllegalStateException("Google Sign-In failed"))
        } finally {
            delay(250L)
            server.close()
            if (authServer === server) authServer = null
            _authStatus.value = null
        }
    }

    fun completeAuthFromDeepLink(uri: Uri) {
        val idToken = uri.getQueryParameter("idToken")?.takeIf { it.isNotBlank() && it != "null" }
        val accessToken = uri.getQueryParameter("accessToken")?.takeIf { it.isNotBlank() && it != "null" }
        if (idToken != null || accessToken != null) {
            authServer?.completeFromDeepLink(idToken, accessToken)
        }
    }

    /**
     * Toggles a track in Liked Songs. Syncs live to Firestore (`playlists/pl_liked_songs`) when
     * signed in (so it works with existing Firestore rules and syncs to Windows too!) and also
     * saves locally for instant offline support. Returns true if now liked, false if unliked.
     */
    suspend fun toggleLikeTrack(track: Track): Result<Boolean> = runCatching {
        val currentlyLiked = track.sourceId in _likedTrackIds.value
        val uid = auth.currentUser?.uid

        if (uid == null) {
            val updated = if (currentlyLiked) {
                _likedTracks.value.filterNot { it.sourceId == track.sourceId }
            } else {
                listOf(track) + _likedTracks.value.filterNot { it.sourceId == track.sourceId }
            }
            _likedTracks.value = updated
            _likedTrackIds.value = updated.map { it.sourceId }.toSet()
            appContext?.let { PlaybackPrefs.saveLocalLikes(it, updated) }
            return@runCatching !currentlyLiked
        }

        // Ensure the cloud Liked Songs playlist doc exists first
        val plRef = db.collection("users").document(uid)
            .collection("playlists").document(LIKED_PLAYLIST_ID)
        val exists = runCatching { plRef.get().await().exists() }.getOrDefault(false)
        if (!exists) {
            plRef.set(
                mapOf(
                    "ownerId" to uid,
                    "name" to "Liked Songs",
                    "coverUrl" to track.thumbnailUrl.orEmpty().take(500),
                    "trackCount" to 0,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
        }

        if (currentlyLiked) {
            removeTrackFromPlaylist(LIKED_PLAYLIST_ID, track.sourceId).getOrThrow()
            false
        } else {
            addTrackToPlaylist(LIKED_PLAYLIST_ID, track).getOrThrow()
            true
        }
    }

    fun signOut() {
        stopListeners()
        auth.signOut()
    }
}

private class LocalAuthServer {
    private val executor = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null
    private val deferred = CompletableDeferred<Pair<String?, String?>>()
    @Volatile private var expectedSession: String = ""

    fun start(sessionId: String): Int {
        expectedSession = sessionId
        val ss = ServerSocket(0)
        serverSocket = ss
        executor.execute {
            while (!ss.isClosed) {
                try {
                    val client = ss.accept()
                    executor.execute { handleClient(client) }
                } catch (_: Exception) {
                    break
                }
            }
        }
        return ss.localPort
    }

    suspend fun awaitTokens(): Pair<String?, String?> = deferred.await()

    fun completeFromDeepLink(idToken: String?, accessToken: String?) {
        if (!deferred.isCompleted) {
            deferred.complete(idToken to accessToken)
        }
    }

    fun close() {
        if (!deferred.isCompleted) {
            deferred.cancel()
        }
        runCatching { serverSocket?.close() }
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10_000
            val input = BufferedInputStream(s.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var prev4 = 0
            while (true) {
                val b = input.read()
                if (b == -1) break
                headerBytes.write(b)
                prev4 = ((prev4 shl 8) or (b and 0xFF))
                if (prev4 == 0x0D0A0D0A) break
                if (headerBytes.size() > 32768) break
            }
            val headerText = headerBytes.toString("UTF-8")
            val firstLine = headerText.lineSequence().firstOrNull().orEmpty()
            val parts = firstLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty()

            val out = s.getOutputStream()
            if (method == "OPTIONS") {
                val resp = "HTTP/1.1 204 No Content\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, POST, OPTIONS\r\nAccess-Control-Allow-Headers: Content-Type\r\nConnection: close\r\n\r\n"
                out.write(resp.toByteArray())
                out.flush()
                return
            }

            if (method == "GET" && (path == "/auth" || path.startsWith("/auth?"))) {
                val body = AUTH_HTML.toByteArray(Charsets.UTF_8)
                val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                out.write(resp.toByteArray())
                out.write(body)
                out.flush()
                return
            }

            if (method == "POST" && path.startsWith("/auth/callback")) {
                val contentLength = headerText.lineSequence()
                    .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                val bodyBytes = ByteArray(contentLength.coerceIn(0, 65536))
                var read = 0
                while (read < bodyBytes.size) {
                    val n = input.read(bodyBytes, read, bodyBytes.size - read)
                    if (n <= 0) break
                    read += n
                }
                val bodyStr = String(bodyBytes, 0, read, Charsets.UTF_8)
                runCatching {
                    val obj = JSONObject(bodyStr)
                    val sess = obj.optString("session")
                    val idToken = obj.optString("idToken").takeIf { it.isNotBlank() && it != "null" }
                    val accessToken = obj.optString("accessToken").takeIf { it.isNotBlank() && it != "null" }
                    if (sess == expectedSession && (idToken != null || accessToken != null)) {
                        deferred.complete(idToken to accessToken)
                    }
                }
                val ok = """{"ok":true}""".toByteArray()
                val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: ${ok.size}\r\nConnection: close\r\n\r\n"
                out.write(resp.toByteArray())
                out.write(ok)
                out.flush()
                return
            }

            val notFound = "Not Found".toByteArray()
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: ${notFound.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(notFound)
            out.flush()
        }
    }

    companion object {
        private val AUTH_HTML = """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Sign in to GlassWave</title>
  <style>
    * { box-sizing: border-box; }
    body { margin:0; min-height:100vh; display:grid; place-items:center; font-family:-apple-system,Roboto,sans-serif; color:#fff; background:radial-gradient(circle at 20% 20%, rgba(29,185,84,0.28), transparent 48%), #090b10; }
    .card { width:min(400px,90vw); padding:32px 24px; border-radius:20px; background:rgba(16,20,28,0.92); border:1px solid rgba(255,255,255,0.12); text-align:center; }
    .btn { width:100%; padding:14px 18px; border-radius:999px; border:none; background:#fff; color:#111; font-size:1rem; font-weight:700; cursor:pointer; }
    .btn:disabled { opacity:0.6; }
    .status { margin-top:18px; font-size:0.9rem; color:#a7b0be; }
    .ok { color:#34d399; font-weight:600; }
    .err { color:#f87171; }
  </style>
</head>
<body>
  <div class="card">
    <h1 style="margin:0 0 8px;">GlassWave Cloud Sync</h1>
    <p style="margin:0 0 24px;color:#a7b0be;font-size:0.92rem;">Sign in with Google to sync your playlists &amp; recents live with GlassWave Desktop.</p>
    <button id="signInBtn" class="btn">Continue with Google</button>
    <div id="status" class="status"></div>
  </div>
  <script type="module">
    import { initializeApp } from "https://www.gstatic.com/firebasejs/11.0.1/firebase-app.js";
    import { getAuth, GoogleAuthProvider, signInWithPopup } from "https://www.gstatic.com/firebasejs/11.0.1/firebase-auth.js";
    const app = initializeApp({
      projectId: "gen-lang-client-0791920996",
      appId: "1:744714275796:web:b90394458209327e25e441",
      apiKey: "AIzaSyB5Uoi7yuGytU9plkrijRVLXrEIDawmkB4",
      authDomain: "gen-lang-client-0791920996.firebaseapp.com",
      storageBucket: "gen-lang-client-0791920996.firebasestorage.app",
      messagingSenderId: "744714275796"
    });
    const auth = getAuth(app);
    const session = new URLSearchParams(window.location.search).get("session") || "";
    const btn = document.getElementById("signInBtn");
    const statusEl = document.getElementById("status");
    btn.addEventListener("click", async () => {
      btn.disabled = true;
      statusEl.className = "status";
      statusEl.textContent = "Opening Google Sign-In...";
      try {
        const provider = new GoogleAuthProvider();
        provider.setCustomParameters({ prompt: "select_account" });
        const result = await signInWithPopup(auth, provider);
        const cred = GoogleAuthProvider.credentialFromResult(result);
        const idToken = cred?.idToken || "";
        const accessToken = cred?.accessToken || "";
        const qs = new URLSearchParams({ session, idToken, accessToken }).toString();
        const deepLink = "glasswave://auth-done?" + qs;
        statusEl.className = "status ok";
        statusEl.innerHTML = 'Signed in! Returning to GlassWave...<br/><a href="' + deepLink + '" style="color:#38bdf8;font-weight:700;display:inline-block;margin-top:10px;">Tap here if not redirected</a>';
        // Launch deep link FIRST so Android immediately brings GlassWave to the foreground
        window.location.href = deepLink;
        // Backup localhost POST in case the browser delays custom URL schemes
        setTimeout(() => {
          try {
            fetch("/auth/callback", {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({ session, idToken: idToken || null, accessToken: accessToken || null })
            }).catch(() => {});
          } catch {}
        }, 350);
      } catch (err) {
        btn.disabled = false;
        statusEl.className = "status err";
        statusEl.textContent = err?.message || String(err);
      }
    });
  </script>
</body>
</html>"""
    }
}

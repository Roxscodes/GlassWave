package com.glasswave.player.ui.screens

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil.compose.AsyncImage
import com.glasswave.player.data.CloudSyncRepository
import com.glasswave.player.data.MusicProviders
import com.glasswave.player.model.CloudUser
import com.glasswave.player.model.PlaybackSnapshot
import com.glasswave.player.model.Playlist
import com.glasswave.player.model.Track
import com.glasswave.player.model.formatTimeMs
import com.glasswave.player.playback.PlaybackEngine
import com.glasswave.player.ui.components.VinylAlbumArt
import com.glasswave.player.ui.components.WaveTimeline
import com.glasswave.player.ui.theme.AccentCyan
import com.glasswave.player.ui.theme.AccentGreen
import com.glasswave.player.ui.theme.BgDark
import com.glasswave.player.ui.theme.BorderGlass
import com.glasswave.player.ui.theme.SurfaceCard
import com.glasswave.player.ui.theme.SurfaceGlass
import com.glasswave.player.ui.theme.TextMuted
import com.glasswave.player.ui.theme.TextPrimary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private enum class MainView { Home, Search, Liked }

private data class MoodMix(
    val title: String,
    val subtitle: String,
    val query: String,
    val startColor: Color,
    val endColor: Color,
)

private val MOOD_MIXES = listOf(
    MoodMix("Lo-Fi Study", "Warm beats & soft vinyl", "lofi chill beats study music", Color(0xFF134E5E), Color(0xFF1E2942)),
    MoodMix("Late Night", "Dreamy R&B & ambient", "late night r&b chill vibes", Color(0xFF3B1D5A), Color(0xFF1E1734)),
    MoodMix("Synthwave", "Neon pulse & retrowave", "synthwave retrowave mix", Color(0xFF5A1E2E), Color(0xFF3B2A1A)),
    MoodMix("Deep Focus", "Instrumental flow state", "deep focus ambient instrumental", Color(0xFF114B3F), Color(0xFF132D2E)),
    MoodMix("Indie & Acoustic", "Laid-back guitars & vocals", "indie acoustic chill songs", Color(0xFF5A4016), Color(0xFF332018)),
    MoodMix("Workout & Bass", "High-tempo bass & drive", "electronic bass workout hype", Color(0xFF124658), Color(0xFF132B49)),
)

private val HeartRed = Color(0xFFFF4D6D)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassWaveRootScreen(onMinimizeToBackground: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val keyboard = LocalSoftwareKeyboardController.current

    val playback by PlaybackEngine.state.collectAsState()
    val user by CloudSyncRepository.user.collectAsState()
    val playlists by CloudSyncRepository.playlists.collectAsState()
    val recents by CloudSyncRepository.recentTracks.collectAsState()
    val likedTracks by CloudSyncRepository.likedTracks.collectAsState()
    val likedTrackIds by CloudSyncRepository.likedTrackIds.collectAsState()
    val activePlaylistTracks by CloudSyncRepository.activePlaylistTracks.collectAsState()
    val authStatus by CloudSyncRepository.authStatus.collectAsState()

    var activeView by remember { mutableStateOf(MainView.Home) }
    var selectedPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var focusMode by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var trackActionTarget by remember { mutableStateOf<Pair<Track, String?>?>(null) }
    var playlistPickerTrack by remember { mutableStateOf<Track?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }

    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchPlatform by remember { mutableStateOf("all") }
    var searchResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }

    var trendingTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var loadingMoodTitle by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        trendingTracks = runCatching { MusicProviders.fetchTrendingTracks(10) }.getOrDefault(emptyList())
    }

    LaunchedEffect(playback.errorMessage) {
        playback.errorMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            PlaybackEngine.clearError()
        }
    }

    // Live search as you type (320ms debounce)
    LaunchedEffect(searchQuery, searchPlatform) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            searchResults = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        if (q.length < 2) return@LaunchedEffect
        delay(320L)
        selectedPlaylist = null
        CloudSyncRepository.subscribePlaylistTracks(null)
        activeView = MainView.Search
        isSearching = true
        searchResults = runCatching { MusicProviders.search(q, searchPlatform) }
            .getOrDefault(emptyList())
        isSearching = false
    }

    BackHandler {
        when {
            showSleepTimerSheet -> showSleepTimerSheet = false
            showQueueSheet -> showQueueSheet = false
            trackActionTarget != null -> trackActionTarget = null
            playlistPickerTrack != null -> playlistPickerTrack = null
            showCreatePlaylistDialog -> showCreatePlaylistDialog = false
            drawerState.isOpen -> scope.launch { drawerState.close() }
            focusMode -> focusMode = false
            selectedPlaylist != null -> {
                selectedPlaylist = null
                CloudSyncRepository.subscribePlaylistTracks(null)
            }
            activeView != MainView.Home -> {
                activeView = MainView.Home
                searchOpen = false
            }
            searchOpen -> searchOpen = false
            else -> onMinimizeToBackground()
        }
    }

    fun runSearch(q: String = searchQuery, platform: String = searchPlatform) {
        if (q.isBlank()) return
        selectedPlaylist = null
        CloudSyncRepository.subscribePlaylistTracks(null)
        activeView = MainView.Search
        scope.launch {
            isSearching = true
            searchResults = runCatching { MusicProviders.search(q, platform) }
                .onFailure { snackbarHostState.showSnackbar("Search failed: ${it.localizedMessage}") }
                .getOrDefault(emptyList())
            isSearching = false
        }
    }

    fun toggleLike(track: Track) {
        scope.launch {
            CloudSyncRepository.toggleLikeTrack(track)
                .onSuccess { nowLiked ->
                    val msg = if (nowLiked) "Saved to Liked Songs" else "Removed from Liked Songs"
                    snackbarHostState.showSnackbar(msg)
                }
                .onFailure { snackbarHostState.showSnackbar("Like failed: ${it.localizedMessage}") }
        }
    }

    fun startMoodMix(mix: MoodMix) {
        if (loadingMoodTitle != null) return
        loadingMoodTitle = mix.title
        scope.launch {
            val tracks = runCatching { MusicProviders.search(mix.query, "youtube", limit = 14) }
                .getOrDefault(emptyList())
            loadingMoodTitle = null
            if (tracks.isNotEmpty()) {
                PlaybackEngine.playQueue(context, tracks, 0)
                snackbarHostState.showSnackbar("Playing ${mix.title} mix")
            } else {
                snackbarHostState.showSnackbar("Could not load ${mix.title} mix")
            }
        }
    }

    val userPlaylists = remember(playlists) {
        playlists.filter { it.id != CloudSyncRepository.LIKED_PLAYLIST_ID }
    }

    Box(modifier = Modifier.fillMaxSize().background(BgDark)) {
        AmbientBackdrop(artworkUrl = playback.currentTrack?.thumbnailUrl)

        ModalNavigationDrawer(
            drawerState = drawerState,
            scrimColor = Color(0x99000000),
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = Color(0xF511141D),
                    drawerContentColor = TextPrimary,
                    modifier = Modifier.width(296.dp),
                ) {
                    SidebarDrawerContent(
                        activeView = activeView,
                        selectedPlaylistId = selectedPlaylist?.id,
                        likedCount = likedTracks.size,
                        user = user,
                        authStatus = authStatus,
                        playlists = userPlaylists,
                        onSelectHome = {
                            selectedPlaylist = null
                            CloudSyncRepository.subscribePlaylistTracks(null)
                            activeView = MainView.Home
                            searchOpen = false
                            scope.launch { drawerState.close() }
                        },
                        onSelectSearch = {
                            selectedPlaylist = null
                            CloudSyncRepository.subscribePlaylistTracks(null)
                            activeView = MainView.Search
                            searchOpen = true
                            scope.launch { drawerState.close() }
                        },
                        onSelectLiked = {
                            selectedPlaylist = null
                            CloudSyncRepository.subscribePlaylistTracks(null)
                            activeView = MainView.Liked
                            searchOpen = false
                            scope.launch { drawerState.close() }
                        },
                        onCreatePlaylist = { showCreatePlaylistDialog = true },
                        onSelectPlaylist = { pl ->
                            selectedPlaylist = pl
                            CloudSyncRepository.subscribePlaylistTracks(pl.id)
                            searchOpen = false
                            scope.launch { drawerState.close() }
                        },
                        onSignIn = {
                            scope.launch {
                                CloudSyncRepository.signInWithGoogle(context)
                                    .onSuccess { snackbarHostState.showSnackbar("Signed in — Cloud Sync is live!") }
                                    .onFailure { snackbarHostState.showSnackbar("Sign-in failed: ${it.localizedMessage}") }
                            }
                        },
                        onSignOut = {
                            CloudSyncRepository.signOut()
                            scope.launch { snackbarHostState.showSnackbar("Signed out") }
                        },
                    )
                }
            },
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    Box(modifier = Modifier.navigationBarsPadding()) {
                        GlassPlayerBar(
                            playback = playback,
                            isCurrentLiked = playback.currentTrack?.sourceId?.let { it in likedTrackIds } == true,
                            onOpenFocus = { if (playback.currentTrack != null) focusMode = true },
                            onToggleLike = { playback.currentTrack?.let { toggleLike(it) } },
                            onOpenSleepTimer = { showSleepTimerSheet = true },
                            onTogglePlay = { PlaybackEngine.togglePlayPause() },
                            onNext = { PlaybackEngine.skipNext() },
                            onSeek = { PlaybackEngine.seekTo(it) },
                        )
                    }
                },
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .padding(bottom = innerPadding.calculateBottomPadding()),
                ) {
                    // Clean Header Bar matching Screenshot 2 (Menu · GlassWave · Sign in · Search)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xA80B0E15))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Rounded.Menu, contentDescription = "Menu", tint = TextPrimary)
                            }
                            Text(
                                "GlassWave",
                                color = TextPrimary,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.ExtraBold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f),
                            )
                            val currentUser = user
                            if (currentUser == null) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x16FFFFFF))
                                        .border(1.dp, BorderGlass, RoundedCornerShape(999.dp))
                                        .clickable(enabled = authStatus == null) {
                                            scope.launch {
                                                CloudSyncRepository.signInWithGoogle(context)
                                                    .onSuccess { snackbarHostState.showSnackbar("Signed in as ${it.displayName}") }
                                                    .onFailure { snackbarHostState.showSnackbar("Sign-in failed: ${it.localizedMessage}") }
                                            }
                                        }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Cloud, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        if (authStatus != null) "..." else "Sign in",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0x181DB954))
                                        .border(1.dp, Color(0x441DB954), RoundedCornerShape(999.dp))
                                        .clickable { scope.launch { drawerState.open() } }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (currentUser.photoUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = currentUser.photoUrl,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp).clip(CircleShape),
                                            contentScale = ContentScale.Crop,
                                        )
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text("Synced", color = AccentGreen, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            IconButton(
                                onClick = {
                                    searchOpen = !searchOpen
                                    if (searchOpen) activeView = MainView.Search
                                    else if (searchQuery.isBlank() && activeView == MainView.Search) activeView = MainView.Home
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                                    contentDescription = "Search",
                                    tint = if (searchOpen) AccentCyan else TextPrimary,
                                )
                            }
                        }

                        // Collapsible Live Search Bar + Platform Chips
                        AnimatedVisibility(visible = searchOpen || activeView == MainView.Search) {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    placeholder = {
                                        Text(
                                            "Search songs, artists, or YouTube URL...",
                                            color = TextMuted,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp)) },
                                    trailingIcon = {
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { searchQuery = "" }) {
                                                Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = TextMuted, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(999.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = {
                                        keyboard?.hide()
                                        runSearch()
                                    }),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = Color(0x18FFFFFF),
                                        unfocusedContainerColor = Color(0x10FFFFFF),
                                        focusedBorderColor = AccentCyan,
                                        unfocusedBorderColor = BorderGlass,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary,
                                    ),
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    listOf("all" to "All", "youtube" to "YouTube", "audius" to "Audius", "bandcamp" to "Bandcamp")
                                        .forEach { (key, label) ->
                                            val active = searchPlatform == key
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(if (active) Color.White else Color(0x14FFFFFF))
                                                    .clickable {
                                                        searchPlatform = key
                                                        if (searchQuery.isNotBlank()) runSearch(searchQuery, key)
                                                    }
                                                    .padding(horizontal = 13.dp, vertical = 6.dp),
                                            ) {
                                                Text(
                                                    label,
                                                    color = if (active) Color.Black else TextPrimary,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 12.sp,
                                                )
                                            }
                                        }
                                }
                            }
                        }
                    }

                    // Main Content
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val openPl = selectedPlaylist
                        if (openPl != null) {
                            PlaylistDetailScreen(
                                playlist = openPl,
                                tracks = activePlaylistTracks,
                                currentTrackId = playback.currentTrack?.sourceId,
                                likedTrackIds = likedTrackIds,
                                onBack = {
                                    selectedPlaylist = null
                                    CloudSyncRepository.subscribePlaylistTracks(null)
                                },
                                onPlayAll = {
                                    if (activePlaylistTracks.isNotEmpty()) {
                                        PlaybackEngine.playQueue(context, activePlaylistTracks, 0)
                                    }
                                },
                                onPlayTrack = { idx ->
                                    PlaybackEngine.playQueue(context, activePlaylistTracks, idx)
                                },
                                onMoreClick = { track -> trackActionTarget = track to openPl.id },
                                onDeletePlaylist = {
                                    scope.launch {
                                        CloudSyncRepository.deletePlaylist(openPl.id)
                                            .onSuccess {
                                                selectedPlaylist = null
                                                CloudSyncRepository.subscribePlaylistTracks(null)
                                                snackbarHostState.showSnackbar("Deleted playlist")
                                            }
                                    }
                                },
                            )
                        } else if (activeView == MainView.Liked) {
                            LikedSongsScreen(
                                tracks = likedTracks,
                                currentTrackId = playback.currentTrack?.sourceId,
                                onBack = { activeView = MainView.Home },
                                onPlayAll = {
                                    if (likedTracks.isNotEmpty()) {
                                        PlaybackEngine.playQueue(context, likedTracks, 0)
                                    }
                                },
                                onPlayTrack = { idx -> PlaybackEngine.playQueue(context, likedTracks, idx) },
                                onMoreClick = { track -> trackActionTarget = track to null },
                            )
                        } else if (activeView == MainView.Search) {
                            SearchResultsPane(
                                isSearching = isSearching,
                                results = searchResults,
                                currentTrackId = playback.currentTrack?.sourceId,
                                likedTrackIds = likedTrackIds,
                                onPlayTrack = { idx -> PlaybackEngine.playQueue(context, searchResults, idx) },
                                onMoreClick = { track -> trackActionTarget = track to null },
                            )
                        } else {
                            HomePane(
                                likedCount = likedTracks.size,
                                recents = recents,
                                playlists = userPlaylists,
                                trendingTracks = trendingTracks,
                                loadingMoodTitle = loadingMoodTitle,
                                currentTrackId = playback.currentTrack?.sourceId,
                                likedTrackIds = likedTrackIds,
                                onMoodClick = { startMoodMix(it) },
                                onOpenLiked = { activeView = MainView.Liked },
                                onOpenPlaylist = { pl ->
                                    selectedPlaylist = pl
                                    CloudSyncRepository.subscribePlaylistTracks(pl.id)
                                },
                                onPlayTrack = { list, idx -> PlaybackEngine.playQueue(context, list, idx) },
                                onMoreClick = { track -> trackActionTarget = track to null },
                            )
                        }
                    }
                }
            }
        }

        // Full-Screen Focus Mode (Clean top pills + Spinning Vinyl + Centered Dynamic Lyrics + Camera Toggle)
        AnimatedVisibility(
            visible = focusMode,
            enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
        ) {
            FocusModeScreen(
                playback = playback,
                isLiked = playback.currentTrack?.sourceId?.let { it in likedTrackIds } == true,
                onClose = { focusMode = false },
                onToggleLike = { playback.currentTrack?.let { toggleLike(it) } },
                onOpenSleepTimer = { showSleepTimerSheet = true },
                onOpenQueue = { showQueueSheet = true },
                onToggleBgVideo = { PlaybackEngine.toggleBgVideo() },
            )
        }
    }

    // Queue + Autoplay Radio + Lyric Sync Fine-Tune Sheet
    if (showQueueSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF111520),
            contentColor = TextPrimary,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (playback.isFetchingRadio) "Loading Radio..." else "Up Next (${playback.queue.size})",
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Radio,
                            contentDescription = null,
                            tint = if (playback.autoplayRadio) AccentGreen else TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Autoplay Radio", fontSize = 12.sp, color = TextMuted)
                        Spacer(Modifier.width(6.dp))
                        Switch(
                            checked = playback.autoplayRadio,
                            onCheckedChange = { PlaybackEngine.toggleAutoplayRadio() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = AccentGreen,
                            ),
                        )
                    }
                }

                // Subtle Lyric Sync Offset adjuster (for YouTube videos with extra intro silence)
                if (playback.lyrics.any { it.timeSecs != null }) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x10FFFFFF))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val secStr = String.format(Locale.US, "%+.1fs", playback.lyricOffsetMs / 1000f)
                        Text("Lyric timing: $secStr", color = TextMuted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { PlaybackEngine.adjustLyricOffset(-500L) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                Text("-0.5s", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            TextButton(onClick = { PlaybackEngine.resetLyricOffset() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                Text("Reset", color = TextMuted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { PlaybackEngine.adjustLyricOffset(500L) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                                Text("+0.5s", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(playback.queue) { idx, track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (idx == playback.currentIndex) Color(0x221DB954) else Color(0x0DFFFFFF))
                                .clickable {
                                    PlaybackEngine.playFromQueueIndex(idx)
                                    showQueueSheet = false
                                }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlaylistThumb(track.thumbnailUrl, 44.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    track.title,
                                    color = if (idx == playback.currentIndex) AccentGreen else TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(track.artist, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (idx != playback.currentIndex) {
                                IconButton(onClick = { PlaybackEngine.removeFromQueue(idx) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Remove from queue", tint = TextMuted, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Sleep Timer Bottom Sheet (Fade-out countdown + End of current track)
    if (showSleepTimerSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSleepTimerSheet = false },
            containerColor = Color(0xFF111520),
            contentColor = TextPrimary,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = AccentCyan)
                    Spacer(Modifier.width(10.dp))
                    Text("Sleep Timer", color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(4.dp))
                val remMs = playback.sleepTimerRemainingMs
                val statusLabel = when {
                    playback.sleepTimerEndOfTrack -> "Stops automatically when the current song ends"
                    remMs != null -> "Fades out & pauses in ${formatTimeMs(remMs)}"
                    else -> "Smoothly fades volume down over the final 10 seconds"
                }
                Text(statusLabel, color = if (playback.isSleepTimerActive) AccentCyan else TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))

                val presets = listOf(5, 15, 30, 45, 60)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { mins ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0x16FFFFFF))
                                .border(1.dp, BorderGlass, RoundedCornerShape(12.dp))
                                .clickable {
                                    PlaybackEngine.setSleepTimerMinutes(mins)
                                    showSleepTimerSheet = false
                                    scope.launch { snackbarHostState.showSnackbar("Sleep timer set for $mins min (with fade-out)") }
                                }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${mins}m", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (playback.sleepTimerEndOfTrack) Color(0x2838BDF8) else Color(0x12FFFFFF))
                        .border(1.dp, if (playback.sleepTimerEndOfTrack) AccentCyan else BorderGlass, RoundedCornerShape(12.dp))
                        .clickable {
                            PlaybackEngine.setSleepTimerEndOfTrack()
                            showSleepTimerSheet = false
                            scope.launch { snackbarHostState.showSnackbar("Playback will stop at end of current track") }
                        }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("End of current track", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Finish this song, then pause", color = TextMuted, fontSize = 12.sp)
                    }
                }

                if (playback.isSleepTimerActive) {
                    Spacer(Modifier.height(10.dp))
                    TextButton(
                        onClick = {
                            PlaybackEngine.cancelSleepTimer()
                            showSleepTimerSheet = false
                            scope.launch { snackbarHostState.showSnackbar("Sleep timer turned off") }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Turn Off Sleep Timer", color = HeartRed, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    // Track Actions Bottom Sheet (Play Next, Add to Queue, Like, Add to Playlist, Remove)
    trackActionTarget?.let { (targetTrack, fromPlaylistId) ->
        val isTargetLiked = targetTrack.sourceId in likedTrackIds
        ModalBottomSheet(
            onDismissRequest = { trackActionTarget = null },
            containerColor = Color(0xFF111520),
            contentColor = TextPrimary,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlaylistThumb(targetTrack.thumbnailUrl, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(targetTrack.title, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(targetTrack.artist, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = BorderGlass)
                Spacer(Modifier.height(6.dp))

                ActionSheetRow(
                    icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                    label = "Play Next",
                    onClick = {
                        trackActionTarget = null
                        PlaybackEngine.playNext(context, targetTrack)
                        scope.launch { snackbarHostState.showSnackbar("Playing next: ${targetTrack.title}") }
                    },
                )
                ActionSheetRow(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    label = "Add to Queue",
                    onClick = {
                        trackActionTarget = null
                        PlaybackEngine.addToQueue(context, targetTrack)
                        scope.launch { snackbarHostState.showSnackbar("Added to queue") }
                    },
                )
                ActionSheetRow(
                    icon = if (isTargetLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    tint = if (isTargetLiked) HeartRed else TextPrimary,
                    label = if (isTargetLiked) "Remove from Liked Songs" else "Save to Liked Songs",
                    onClick = {
                        trackActionTarget = null
                        toggleLike(targetTrack)
                    },
                )
                ActionSheetRow(
                    icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    label = "Add to Playlist",
                    onClick = {
                        trackActionTarget = null
                        playlistPickerTrack = targetTrack
                    },
                )
                if (fromPlaylistId != null) {
                    ActionSheetRow(
                        icon = Icons.Rounded.DeleteOutline,
                        tint = HeartRed,
                        label = "Remove from this playlist",
                        onClick = {
                            trackActionTarget = null
                            scope.launch {
                                CloudSyncRepository.removeTrackFromPlaylist(fromPlaylistId, targetTrack.sourceId)
                                    .onSuccess { snackbarHostState.showSnackbar("Removed from playlist") }
                                    .onFailure { snackbarHostState.showSnackbar("Remove failed: ${it.localizedMessage}") }
                            }
                        },
                    )
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    // Add-to-Playlist Picker Sheet
    playlistPickerTrack?.let { targetTrack ->
        ModalBottomSheet(
            onDismissRequest = { playlistPickerTrack = null },
            containerColor = Color(0xFF121620),
            contentColor = TextPrimary,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text("Add to Playlist", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "${targetTrack.title} · ${targetTrack.artist}",
                    fontSize = 13.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(14.dp))
                if (user == null) {
                    Text(
                        "Sign in with Google to sync playlists with Windows.",
                        color = TextMuted,
                        fontSize = 14.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            playlistPickerTrack = null
                            scope.launch { CloudSyncRepository.signInWithGoogle(context) }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                    ) {
                        Text("Sign in with Google", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceCard)
                            .clickable { showCreatePlaylistDialog = true }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = AccentGreen)
                        Spacer(Modifier.width(12.dp))
                        Text("Create new playlist", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(userPlaylists, key = { it.id }) { pl ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x0DFFFFFF))
                                    .clickable {
                                        playlistPickerTrack = null
                                        scope.launch {
                                            CloudSyncRepository.addTrackToPlaylist(pl.id, targetTrack)
                                                .onSuccess { dup ->
                                                    val msg = if (dup) "Already in ${pl.name}" else "Added to ${pl.name}"
                                                    snackbarHostState.showSnackbar(msg)
                                                }
                                                .onFailure {
                                                    snackbarHostState.showSnackbar("Add failed: ${it.localizedMessage}")
                                                }
                                        }
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PlaylistThumb(pl.coverUrl, 44.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(pl.name, color = TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${pl.trackCount} tracks", fontSize = 12.sp, color = TextMuted)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    // Create Playlist Dialog
    if (showCreatePlaylistDialog) {
        var newName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            containerColor = Color(0xFF151A26),
            titleContentColor = TextPrimary,
            textContentColor = TextPrimary,
            title = { Text("New Playlist") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = { Text("Playlist name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentGreen,
                        unfocusedBorderColor = BorderGlass,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                    ),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clean = newName.trim()
                        if (clean.isNotEmpty()) {
                            showCreatePlaylistDialog = false
                            scope.launch {
                                CloudSyncRepository.createPlaylist(clean)
                                    .onSuccess { snackbarHostState.showSnackbar("Created \"$clean\"") }
                                    .onFailure { snackbarHostState.showSnackbar("Error: ${it.localizedMessage}") }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                ) {
                    Text("Create", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) {
                    Text("Cancel", color = TextMuted)
                }
            },
        )
    }
}

@Composable
private fun ActionSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color = TextPrimary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SidebarDrawerContent(
    activeView: MainView,
    selectedPlaylistId: String?,
    likedCount: Int,
    user: CloudUser?,
    authStatus: String?,
    playlists: List<Playlist>,
    onSelectHome: () -> Unit,
    onSelectSearch: () -> Unit,
    onSelectLiked: () -> Unit,
    onCreatePlaylist: () -> Unit,
    onSelectPlaylist: (Playlist) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(14.dp),
    ) {
        Text("GlassWave", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
        Spacer(Modifier.height(14.dp))

        SidebarNavItem(
            icon = Icons.Rounded.Home,
            label = "Home",
            active = activeView == MainView.Home && selectedPlaylistId == null,
            onClick = onSelectHome,
        )
        Spacer(Modifier.height(4.dp))
        SidebarNavItem(
            icon = Icons.Rounded.Search,
            label = "Search",
            active = activeView == MainView.Search && selectedPlaylistId == null,
            onClick = onSelectSearch,
        )
        Spacer(Modifier.height(4.dp))
        SidebarNavItem(
            icon = Icons.Rounded.Favorite,
            label = "Liked Songs ($likedCount)",
            active = activeView == MainView.Liked && selectedPlaylistId == null,
            activeTint = HeartRed,
            onClick = onSelectLiked,
        )

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = BorderGlass)
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Your Playlists", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextMuted)
            if (user != null) {
                IconButton(onClick = onCreatePlaylist, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Add, contentDescription = "Create playlist", tint = AccentGreen)
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(playlists, key = { it.id }) { pl ->
                val isSelected = pl.id == selectedPlaylistId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) Color(0x221DB954) else Color.Transparent)
                        .clickable { onSelectPlaylist(pl) }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlaylistThumb(pl.coverUrl, 40.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            pl.name,
                            color = if (isSelected) AccentGreen else TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("${pl.trackCount} tracks", fontSize = 11.sp, color = TextMuted)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = BorderGlass)
        Spacer(Modifier.height(10.dp))

        if (user != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceCard)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (user.photoUrl.isNotBlank()) {
                    AsyncImage(
                        model = user.photoUrl,
                        contentDescription = null,
                        modifier = Modifier.size(36.dp).clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        modifier = Modifier.size(36.dp).clip(CircleShape).background(AccentGreen),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(user.displayName.take(1).uppercase(), color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(user.displayName, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Cloud Sync Live", fontSize = 11.sp, color = AccentGreen)
                }
                IconButton(onClick = onSignOut, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "Sign out", tint = TextMuted, modifier = Modifier.size(18.dp))
                }
            }
        } else {
            Button(
                onClick = onSignIn,
                enabled = authStatus == null,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(authStatus ?: "Sign in with Google", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SidebarNavItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    activeTint: Color = TextPrimary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Color(0x18FFFFFF) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) activeTint else TextMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            color = if (active) TextPrimary else TextMuted,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            fontSize = 15.sp,
        )
    }
}

@Composable
private fun AmbientBackdrop(artworkUrl: String?) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (!artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.26f
                        scaleY = 1.26f
                    }
                    .blur(92.dp),
                alpha = 0.54f,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x7A080A10),
                            Color(0xB8080A10),
                            Color(0xEB07090F),
                        )
                    )
                )
        )
    }
}

@Composable
private fun HomePane(
    likedCount: Int,
    recents: List<Track>,
    playlists: List<Playlist>,
    trendingTracks: List<Track>,
    loadingMoodTitle: String?,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    onMoodClick: (MoodMix) -> Unit,
    onOpenLiked: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onMoreClick: (Track) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 1-Tap Mood Mixes (matches Screenshot 2)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("1-Tap Mood Mixes", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
                Text("Instant mixes", color = TextMuted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MOOD_MIXES.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        pair.forEach { mix ->
                            MoodMixCard(
                                mix = mix,
                                isLoading = loadingMoodTitle == mix.title,
                                onClick = { onMoodClick(mix) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // Trending Free Now (Live from Audius)
        if (trendingTracks.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Trending Free Now", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("Live from Audius", color = TextMuted, fontSize = 12.sp)
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(trendingTracks, key = { idx, t -> "${t.sourceId}_$idx" }) { idx, track ->
                        Column(
                            modifier = Modifier
                                .width(142.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x12FFFFFF))
                                .border(1.dp, BorderGlass, RoundedCornerShape(14.dp))
                                .clickable { onPlayTrack(trendingTracks, idx) }
                                .padding(9.dp),
                        ) {
                            PlaylistThumb(track.thumbnailUrl, 124.dp)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                track.title,
                                color = if (track.sourceId == currentTrackId) AccentGreen else TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(track.artist, color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Liked Songs + Synced Playlists row
        item {
            Text("Your Library", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Column(
                        modifier = Modifier
                            .width(132.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF4C1D95), Color(0xFF1E293B))))
                            .border(1.dp, BorderGlass, RoundedCornerShape(12.dp))
                            .clickable { onOpenLiked() }
                            .padding(9.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(114.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x28FFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(44.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Liked Songs", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        Text("$likedCount tracks", fontSize = 11.sp, color = Color(0xCCFFFFFF))
                    }
                }
                items(playlists, key = { it.id }) { pl ->
                    Column(
                        modifier = Modifier
                            .width(132.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceCard)
                            .border(1.dp, BorderGlass, RoundedCornerShape(12.dp))
                            .clickable { onOpenPlaylist(pl) }
                            .padding(9.dp),
                    ) {
                        PlaylistThumb(pl.coverUrl, 114.dp)
                        Spacer(Modifier.height(8.dp))
                        Text(pl.name, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${pl.trackCount} tracks", fontSize = 11.sp, color = TextMuted)
                    }
                }
            }
        }

        // Recently Played
        if (recents.isNotEmpty()) {
            item {
                Text("Recently Played", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            itemsIndexed(recents, key = { _, t -> t.sourceId }) { idx, track ->
                TrackListRow(
                    track = track,
                    isCurrent = track.sourceId == currentTrackId,
                    isLiked = track.sourceId in likedTrackIds,
                    onClick = { onPlayTrack(recents, idx) },
                    onMoreClick = { onMoreClick(track) },
                )
            }
        }
    }
}

@Composable
private fun MoodMixCard(
    mix: MoodMix,
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(mix.startColor, mix.endColor)))
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(16.dp))
            .clickable(enabled = !isLoading) { onClick() }
            .padding(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                mix.title,
                color = TextPrimary,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(0x30FFFFFF)),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            mix.subtitle,
            color = Color(0xCCFFFFFF),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SearchResultsPane(
    isSearching: Boolean,
    results: List<Track>,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    onPlayTrack: (Int) -> Unit,
    onMoreClick: (Track) -> Unit,
) {
    if (isSearching) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AccentGreen)
        }
    } else if (results.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Type in the search bar above to find tracks", color = TextMuted, fontSize = 14.sp)
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(results, key = { idx, t -> "${t.sourceId}_$idx" }) { idx, track ->
                TrackListRow(
                    track = track,
                    isCurrent = track.sourceId == currentTrackId,
                    isLiked = track.sourceId in likedTrackIds,
                    onClick = { onPlayTrack(idx) },
                    onMoreClick = { onMoreClick(track) },
                )
            }
        }
    }
}

@Composable
private fun LikedSongsScreen(
    tracks: List<Track>,
    currentTrackId: String?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (Int) -> Unit,
    onMoreClick: (Track) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = TextPrimary)
            }
            Text("Liked Songs", color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFFEC4899)))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("${tracks.size} liked tracks · Cloud synced", color = TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = onPlayAll,
                    enabled = tracks.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.Black)
                    Spacer(Modifier.width(4.dp))
                    Text("Play All", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (tracks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Tap the heart on any song to save it here.", color = TextMuted, fontSize = 14.sp)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(tracks, key = { idx, t -> "${t.sourceId}_$idx" }) { idx, track ->
                    TrackListRow(
                        track = track,
                        isCurrent = track.sourceId == currentTrackId,
                        isLiked = true,
                        onClick = { onPlayTrack(idx) },
                        onMoreClick = { onMoreClick(track) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistDetailScreen(
    playlist: Playlist,
    tracks: List<Track>,
    currentTrackId: String?,
    likedTrackIds: Set<String>,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (Int) -> Unit,
    onMoreClick: (Track) -> Unit,
    onDeletePlaylist: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = TextPrimary)
            }
            Text(
                playlist.name,
                color = TextPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onDeletePlaylist) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete playlist", tint = TextMuted)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaylistThumb(playlist.coverUrl, 76.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("${tracks.size} tracks", color = TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = onPlayAll,
                    enabled = tracks.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.Black)
                    Spacer(Modifier.width(4.dp))
                    Text("Play All", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(tracks, key = { idx, t -> "${t.sourceId}_$idx" }) { idx, track ->
                TrackListRow(
                    track = track,
                    isCurrent = track.sourceId == currentTrackId,
                    isLiked = track.sourceId in likedTrackIds,
                    onClick = { onPlayTrack(idx) },
                    onMoreClick = { onMoreClick(track) },
                )
            }
        }
    }
}

@Composable
private fun GlassPlayerBar(
    playback: PlaybackSnapshot,
    isCurrentLiked: Boolean,
    onOpenFocus: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val track = playback.currentTrack
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xEB0B0E15))
            .border(width = 0.5.dp, color = BorderGlass)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = track != null) { onOpenFocus() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaylistThumb(track?.thumbnailUrl, 44.dp)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track?.title ?: "Nothing playing",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        track?.artist ?: "Pick a mix or search above",
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (track != null) {
                IconButton(onClick = onToggleLike, modifier = Modifier.size(34.dp)) {
                    Icon(
                        if (isCurrentLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Like",
                        tint = if (isCurrentLiked) HeartRed else TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onOpenSleepTimer, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Rounded.Bedtime,
                        contentDescription = "Sleep Timer",
                        tint = if (playback.isSleepTimerActive) AccentCyan else TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onOpenFocus, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Rounded.Mic,
                        contentDescription = "Focus Mode & Lyrics",
                        tint = TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(enabled = track != null) { onTogglePlay() },
                contentAlignment = Alignment.Center,
            ) {
                if (playback.isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.Black)
                } else {
                    Icon(
                        if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "Play/Pause",
                        tint = Color.Black,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            IconButton(onClick = onNext, enabled = track != null, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = TextPrimary)
            }
        }

        if (track != null) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(formatTimeMs(playback.positionMs), fontSize = 11.sp, color = TextMuted)
                Spacer(Modifier.width(8.dp))
                WaveTimeline(
                    positionMs = playback.positionMs,
                    durationMs = playback.durationMs,
                    isPlaying = playback.isPlaying,
                    onSeek = onSeek,
                    modifier = Modifier.weight(1f),
                    height = 28.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(formatTimeMs(playback.durationMs), fontSize = 11.sp, color = TextMuted)
            }
        }
    }
}

@Composable
private fun FocusModeScreen(
    playback: PlaybackSnapshot,
    isLiked: Boolean,
    onClose: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenQueue: () -> Unit,
    onToggleBgVideo: () -> Unit,
) {
    val track = playback.currentTrack
    val lyrics = playback.lyrics
    val effectiveSecs = (playback.positionMs + playback.lyricOffsetMs) / 1000f

    val activeLyricIdx = remember(lyrics, (playback.positionMs + playback.lyricOffsetMs) / 100L) {
        var idx = -1
        for (i in lyrics.indices) {
            val t = lyrics[i].timeSecs ?: continue
            if (t <= effectiveSecs + 0.12f) idx = i else break
        }
        idx
    }

    val lyricsListState = rememberLazyListState()
    LaunchedEffect(activeLyricIdx) {
        if (activeLyricIdx >= 0 && lyrics.isNotEmpty()) {
            // Because verticalPad centers item 0 vertically, scrolling to activeLyricIdx with offset 0
            // keeps the currently sung line smoothly centered right in the middle!
            lyricsListState.animateScrollToItem(index = activeLyricIdx, scrollOffset = 0)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark),
    ) {
        AmbientBackdrop(artworkUrl = track?.thumbnailUrl)

        val bgVideoUrl = playback.videoUrl
        if (playback.bgVideoEnabled && !bgVideoUrl.isNullOrBlank()) {
            FocusBackgroundVideo(
                videoUrl = bgVideoUrl,
                headers = playback.videoHeaders,
                isPlaying = playback.isPlaying,
                positionMs = playback.positionMs,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top bar matching Screenshot 1: `← Library` pill on left, circular glass Heart / Moon / Queue buttons on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x26FFFFFF))
                        .border(1.dp, BorderGlass, RoundedCornerShape(999.dp))
                        .clickable { onClose() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Library", tint = TextPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Library", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassCircleButton(
                        icon = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Like",
                        tint = if (isLiked) HeartRed else TextPrimary,
                        onClick = onToggleLike,
                    )
                    GlassCircleButton(
                        icon = Icons.Rounded.Bedtime,
                        contentDescription = "Sleep Timer",
                        tint = if (playback.isSleepTimerActive) AccentCyan else TextPrimary,
                        active = playback.isSleepTimerActive,
                        onClick = onOpenSleepTimer,
                    )
                    GlassCircleButton(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        contentDescription = "Queue",
                        tint = TextPrimary,
                        onClick = onOpenQueue,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Frosted-pearl spinning vinyl behind album sleeve
            VinylAlbumArt(
                artworkUrl = track?.thumbnailUrl,
                isPlaying = playback.isPlaying,
                sleeveSize = 192.dp,
                rotationSeconds = 9,
                cornerRadius = 16.dp,
            )

            Spacer(Modifier.height(16.dp))

            Text(
                track?.title ?: "Nothing playing",
                color = TextPrimary,
                fontSize = 20.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                track?.artist ?: "Pick a track to start",
                fontSize = 14.sp,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(8.dp))

            // Dynamic Vertically-Centered Lyrics Viewport (active line sits right in the middle!)
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.22f to Color.Black,
                                0.78f to Color.Black,
                                1.0f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                val verticalPad = (maxHeight / 2f - 44.dp).coerceAtLeast(36.dp)
                if (lyrics.isEmpty()) {
                    Text(
                        "No synced lyrics found for this track",
                        color = TextMuted,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    LazyColumn(
                        state = lyricsListState,
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.Start,
                        contentPadding = PaddingValues(top = verticalPad, bottom = verticalPad, start = 4.dp, end = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        itemsIndexed(lyrics) { idx, line ->
                            val isActive = idx == activeLyricIdx
                            val isNext = activeLyricIdx >= 0 && idx == activeLyricIdx + 1
                            val isPast = activeLyricIdx >= 0 && idx < activeLyricIdx
                            val targetScale = when {
                                isActive -> 1.04f
                                isNext -> 0.96f
                                else -> 0.92f
                            }
                            val targetAlpha = when {
                                isActive -> 1.0f
                                isNext -> 0.50f
                                isPast -> 0.24f
                                else -> 0.26f
                            }
                            val scale by animateFloatAsState(
                                targetValue = targetScale,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                                label = "lyricScale",
                            )
                            val alpha by animateFloatAsState(
                                targetValue = targetAlpha,
                                animationSpec = tween(durationMillis = 300),
                                label = "lyricAlpha",
                            )
                            val textColor by animateColorAsState(
                                targetValue = if (isActive) Color.White else Color(0xD8CBD5E1),
                                animationSpec = tween(durationMillis = 280),
                                label = "lyricColor",
                            )
                            Text(
                                text = line.text,
                                color = textColor,
                                fontSize = 25.sp,
                                lineHeight = 33.sp,
                                letterSpacing = (-0.4).sp,
                                fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Bold,
                                textAlign = TextAlign.Start,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                        scaleX = scale
                                        scaleY = scale
                                        this.alpha = alpha
                                    }
                                    .clickable(enabled = line.timeSecs != null) {
                                        line.timeSecs?.let {
                                            PlaybackEngine.seekTo(((it * 1000f).toLong() - playback.lyricOffsetMs).coerceAtLeast(0L))
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Liquid Glass Wave Timeline
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(formatTimeMs(playback.positionMs), fontSize = 12.sp, color = TextMuted)
                Spacer(Modifier.width(8.dp))
                WaveTimeline(
                    positionMs = playback.positionMs,
                    durationMs = playback.durationMs,
                    isPlaying = playback.isPlaying,
                    onSeek = { PlaybackEngine.seekTo(it) },
                    modifier = Modifier.weight(1f),
                    height = 46.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(formatTimeMs(playback.durationMs), fontSize = 12.sp, color = TextMuted)
            }

            Spacer(Modifier.height(14.dp))

            // Clean Focus Transport Row matching Screenshot 1:
            // [Video Toggle]  [Shuffle]  [Prev]  [(Play/Pause)]  [Next]  [Repeat]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (playback.bgVideoEnabled) Color(0x2838BDF8) else Color(0x16FFFFFF))
                        .border(1.dp, if (playback.bgVideoEnabled) Color(0x5538BDF8) else BorderGlass, RoundedCornerShape(12.dp))
                        .clickable { onToggleBgVideo() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (playback.bgVideoEnabled) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                        contentDescription = "Toggle Background Video",
                        tint = if (playback.bgVideoEnabled) AccentCyan else TextMuted,
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(onClick = { PlaybackEngine.toggleShuffle() }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (playback.shuffle) AccentGreen else TextMuted,
                    )
                }

                IconButton(onClick = { PlaybackEngine.skipPrevious() }, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = TextPrimary, modifier = Modifier.size(30.dp))
                }

                // Double-ring white Play/Pause button (matches Screenshot 1)
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, Color(0x88FFFFFF), CircleShape)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { PlaybackEngine.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (playback.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp, color = Color.Black)
                    } else {
                        Icon(
                            if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = Color.Black,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }

                IconButton(onClick = { PlaybackEngine.skipNext() }, modifier = Modifier.size(42.dp)) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = TextPrimary, modifier = Modifier.size(30.dp))
                }

                IconButton(onClick = { PlaybackEngine.toggleRepeat() }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (playback.repeat) AccentGreen else TextMuted,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (active) Color(0x3038BDF8) else Color(0x22FFFFFF))
            .border(1.dp, if (active) Color(0x6638BDF8) else BorderGlass, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun TrackListRow(
    track: Track,
    isCurrent: Boolean,
    isLiked: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) Color(0x221DB954) else Color(0x0DFFFFFF))
            .clickable { onClick() }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaylistThumb(track.thumbnailUrl, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                track.title,
                color = if (isCurrent) AccentGreen else TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${track.artist} · ${track.platform}",
                color = TextMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isLiked) {
            Icon(Icons.Rounded.Favorite, contentDescription = null, tint = HeartRed, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(2.dp))
        }
        IconButton(onClick = onMoreClick, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "Track options", tint = TextMuted)
        }
    }
}

@Composable
private fun PlaylistThumb(url: String?, size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1A202E)),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = TextMuted)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun FocusBackgroundVideo(
    videoUrl: String,
    headers: Map<String, String>,
    isPlaying: Boolean,
    positionMs: Long,
) {
    val context = LocalContext.current

    val videoPlayer = remember(videoUrl) {
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val b = chain.request().newBuilder()
                headers.forEach { (k, v) -> b.header(k, v) }
                chain.proceed(b.build())
            }
            .build()
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(client)))
            .build().apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(videoUrl))
                prepare()
            }
    }

    DisposableEffect(videoPlayer) {
        onDispose {
            videoPlayer.release()
        }
    }

    LaunchedEffect(videoPlayer, isPlaying) {
        if (isPlaying) videoPlayer.play() else videoPlayer.pause()
    }

    LaunchedEffect(videoPlayer, positionMs / 2000L) {
        val drift = abs(videoPlayer.currentPosition - positionMs)
        if (drift > 2800L && videoPlayer.duration > 0L) {
            videoPlayer.seekTo(positionMs.coerceIn(0L, videoPlayer.duration))
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = 1.32f
                    scaleY = 1.32f
                    alpha = 0.80f
                },
            factory = { ctx ->
                TextureView(ctx).apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val density = ctx.resources.displayMetrics.density
                        val radiusPx = (44f * density).coerceIn(80f, 150f)
                        val blurPass1 = RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                        val blurPass2 = RenderEffect.createBlurEffect(radiusPx * 0.75f, radiusPx * 0.75f, Shader.TileMode.CLAMP)
                        setRenderEffect(RenderEffect.createChainEffect(blurPass2, blurPass1))
                    }
                    videoPlayer.setVideoTextureView(this)
                }
            },
            update = { tv ->
                videoPlayer.setVideoTextureView(tv)
            },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x5206080E),
                            Color(0x7806080E),
                            Color(0xBA06080E),
                        )
                    )
                )
        )
    }
}

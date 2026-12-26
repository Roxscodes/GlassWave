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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.launch

private enum class MainView { Home, Search }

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
    val activePlaylistTracks by CloudSyncRepository.activePlaylistTracks.collectAsState()
    val authStatus by CloudSyncRepository.authStatus.collectAsState()

    var activeView by remember { mutableStateOf(MainView.Home) }
    var selectedPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var focusMode by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var playlistPickerTrack by remember { mutableStateOf<Track?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var searchPlatform by remember { mutableStateOf("all") }
    var searchResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }

    LaunchedEffect(playback.errorMessage) {
        playback.errorMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            PlaybackEngine.clearError()
        }
    }

    // Live search as you type (340ms debounce, matching Windows GlassWave)
    LaunchedEffect(searchQuery, searchPlatform) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            searchResults = emptyList()
            isSearching = false
            return@LaunchedEffect
        }
        if (q.length < 2) return@LaunchedEffect
        delay(340L)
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
            showQueueSheet -> showQueueSheet = false
            playlistPickerTrack != null -> playlistPickerTrack = null
            showCreatePlaylistDialog -> showCreatePlaylistDialog = false
            drawerState.isOpen -> scope.launch { drawerState.close() }
            focusMode -> focusMode = false
            selectedPlaylist != null -> {
                selectedPlaylist = null
                CloudSyncRepository.subscribePlaylistTracks(null)
            }
            activeView != MainView.Home -> activeView = MainView.Home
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
                        user = user,
                        authStatus = authStatus,
                        playlists = playlists,
                        onSelectHome = {
                            selectedPlaylist = null
                            CloudSyncRepository.subscribePlaylistTracks(null)
                            activeView = MainView.Home
                            scope.launch { drawerState.close() }
                        },
                        onSelectSearch = {
                            selectedPlaylist = null
                            CloudSyncRepository.subscribePlaylistTracks(null)
                            activeView = MainView.Search
                            scope.launch { drawerState.close() }
                        },
                        onCreatePlaylist = {
                            showCreatePlaylistDialog = true
                        },
                        onSelectPlaylist = { pl ->
                            selectedPlaylist = pl
                            CloudSyncRepository.subscribePlaylistTracks(pl.id)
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
                    // Windows-style frosted-glass bottom Player Bar (no bottom tab bar!)
                    Box(modifier = Modifier.navigationBarsPadding()) {
                        GlassPlayerBar(
                            playback = playback,
                            onOpenFocus = { if (playback.currentTrack != null) focusMode = true },
                            onTogglePlay = { PlaybackEngine.togglePlayPause() },
                            onPrev = { PlaybackEngine.skipPrevious() },
                            onNext = { PlaybackEngine.skipNext() },
                            onSeek = { PlaybackEngine.seekTo(it) },
                            onOpenQueue = { showQueueSheet = true },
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
                    // Windows-style Glass Top Bar (Menu + Search Pill + Platform Chips)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(SurfaceGlass)
                            .border(1.dp, BorderGlass, RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x14FFFFFF)),
                            ) {
                                Icon(Icons.Rounded.Menu, contentDescription = "Menu", tint = TextPrimary)
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                modifier = Modifier.weight(1f),
                                placeholder = {
                                    Text(
                                        "What do you want to play?",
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
                                    focusedContainerColor = Color(0x16FFFFFF),
                                    unfocusedContainerColor = Color(0x10FFFFFF),
                                    focusedBorderColor = AccentGreen,
                                    unfocusedBorderColor = BorderGlass,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary,
                                ),
                            )
                        }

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

                    // Main Content Area
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val openPl = selectedPlaylist
                        if (openPl != null) {
                            PlaylistDetailScreen(
                                playlist = openPl,
                                tracks = activePlaylistTracks,
                                currentTrackId = playback.currentTrack?.sourceId,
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
                                onRemoveTrack = { track ->
                                    scope.launch {
                                        CloudSyncRepository.removeTrackFromPlaylist(openPl.id, track.sourceId)
                                            .onSuccess { snackbarHostState.showSnackbar("Removed from ${openPl.name}") }
                                            .onFailure { snackbarHostState.showSnackbar("Remove failed: ${it.localizedMessage}") }
                                    }
                                },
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
                        } else if (activeView == MainView.Search) {
                            SearchResultsPane(
                                isSearching = isSearching,
                                results = searchResults,
                                currentTrackId = playback.currentTrack?.sourceId,
                                onPlayTrack = { idx -> PlaybackEngine.playQueue(context, searchResults, idx) },
                                onAddToPlaylist = { playlistPickerTrack = it },
                            )
                        } else {
                            HomePane(
                                user = user,
                                authStatus = authStatus,
                                recents = recents,
                                playlists = playlists,
                                currentTrackId = playback.currentTrack?.sourceId,
                                onSignIn = {
                                    scope.launch {
                                        CloudSyncRepository.signInWithGoogle(context)
                                            .onSuccess { snackbarHostState.showSnackbar("Signed in as ${it.displayName}") }
                                            .onFailure { snackbarHostState.showSnackbar("Sign-in failed: ${it.localizedMessage}") }
                                    }
                                },
                                onOpenPlaylist = { pl ->
                                    selectedPlaylist = pl
                                    CloudSyncRepository.subscribePlaylistTracks(pl.id)
                                },
                                onPlayTrack = { list, idx -> PlaybackEngine.playQueue(context, list, idx) },
                                onAddToPlaylist = { playlistPickerTrack = it },
                            )
                        }
                    }
                }
            }
        }

        // Full-Screen Focus Mode (Spinning Vinyl + BORDERLESS Fading Lyrics + Liquid Wave)
        AnimatedVisibility(
            visible = focusMode,
            enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
        ) {
            FocusModeScreen(
                playback = playback,
                onClose = { focusMode = false },
                onOpenQueue = { showQueueSheet = true },
                onAddToPlaylist = { playback.currentTrack?.let { playlistPickerTrack = it } },
            )
        }
    }

    if (showQueueSheet) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Color(0xFF121620),
            contentColor = TextPrimary,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Up Next (${playback.queue.size})", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(playback.queue) { idx, track ->
                        TrackListRow(
                            track = track,
                            isCurrent = idx == playback.currentIndex,
                            onClick = {
                                PlaybackEngine.playFromQueueIndex(idx)
                                showQueueSheet = false
                            },
                            onAddClick = { playlistPickerTrack = track },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    playlistPickerTrack?.let { targetTrack ->
        ModalBottomSheet(
            onDismissRequest = { playlistPickerTrack = null },
            containerColor = Color(0xFF121620),
            contentColor = TextPrimary,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text("Add to Playlist", fontSize = 18.sp, fontWeight = FontWeight.Bold)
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
                        "Sign in with Google from the sidebar to sync playlists with Windows.",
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
                        Text("Create new playlist", fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(playlists, key = { it.id }) { pl ->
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
                                    Text(pl.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun SidebarDrawerContent(
    activeView: MainView,
    selectedPlaylistId: String?,
    user: CloudUser?,
    authStatus: String?,
    playlists: List<Playlist>,
    onSelectHome: () -> Unit,
    onSelectSearch: () -> Unit,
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

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = BorderGlass)
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Your Library", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextMuted)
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

        // Google Cloud Sync Account Footer (mirrors Windows sidebar)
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
                    Text(user.displayName, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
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
        Icon(icon, contentDescription = null, tint = if (active) TextPrimary else TextMuted, modifier = Modifier.size(20.dp))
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
                alpha = 0.56f,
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
    user: CloudUser?,
    authStatus: String?,
    recents: List<Track>,
    playlists: List<Playlist>,
    currentTrackId: String?,
    onSignIn: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (playlists.isNotEmpty()) {
            item {
                Text("Your Playlists", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
        }

        if (recents.isNotEmpty()) {
            item {
                Text("Recently Played", color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            itemsIndexed(recents, key = { _, t -> t.sourceId }) { idx, track ->
                TrackListRow(
                    track = track,
                    isCurrent = track.sourceId == currentTrackId,
                    onClick = { onPlayTrack(recents, idx) },
                    onAddClick = { onAddToPlaylist(track) },
                )
            }
        } else {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(SurfaceCard)
                        .border(1.dp, BorderGlass, RoundedCornerShape(16.dp))
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Welcome to GlassWave", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Search above to stream YouTube, Audius, or Bandcamp, or sign in with Google to sync your Windows playlists.",
                        color = TextMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    if (user == null) {
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onSignIn,
                            enabled = authStatus == null,
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(authStatus ?: "Sign in with Google", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultsPane(
    isSearching: Boolean,
    results: List<Track>,
    currentTrackId: String?,
    onPlayTrack: (Int) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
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
                    onClick = { onPlayTrack(idx) },
                    onAddClick = { onAddToPlaylist(track) },
                )
            }
        }
    }
}

@Composable
private fun PlaylistDetailScreen(
    playlist: Playlist,
    tracks: List<Track>,
    currentTrackId: String?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (Int) -> Unit,
    onRemoveTrack: (Track) -> Unit,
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
                    onClick = { onPlayTrack(idx) },
                    onAddClick = null,
                    onRemoveClick = { onRemoveTrack(track) },
                )
            }
        }
    }
}

@Composable
private fun GlassPlayerBar(
    playback: PlaybackSnapshot,
    onOpenFocus: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onOpenQueue: () -> Unit,
) {
    val track = playback.currentTrack
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceGlass)
            .border(1.dp, BorderGlass, RoundedCornerShape(16.dp))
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
                VinylAlbumArt(
                    artworkUrl = track?.thumbnailUrl,
                    isPlaying = playback.isPlaying,
                    sleeveSize = 44.dp,
                    rotationSeconds = 6,
                    cornerRadius = 8.dp,
                )
                Spacer(Modifier.width(if (playback.isPlaying) 22.dp else 12.dp))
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
                        track?.artist ?: "Search a track to start",
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            IconButton(onClick = onPrev, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = TextPrimary)
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable { onTogglePlay() },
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
            IconButton(onClick = onNext, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = TextPrimary)
            }
            IconButton(onClick = onOpenQueue, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Queue", tint = TextMuted, modifier = Modifier.size(20.dp))
            }
        }

        if (track != null) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(formatTimeMs(playback.positionMs), fontSize = 10.sp, color = TextMuted)
                Spacer(Modifier.width(6.dp))
                WaveTimeline(
                    positionMs = playback.positionMs,
                    durationMs = playback.durationMs,
                    isPlaying = playback.isPlaying,
                    onSeek = onSeek,
                    modifier = Modifier.weight(1f),
                    height = 28.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(formatTimeMs(playback.durationMs), fontSize = 10.sp, color = TextMuted)
            }
        }
    }
}

@Composable
private fun FocusModeScreen(
    playback: PlaybackSnapshot,
    onClose: () -> Unit,
    onOpenQueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
) {
    val track = playback.currentTrack
    val lyrics = playback.lyrics
    val currentSecs = playback.positionMs / 1000f

    val activeLyricIdx = remember(lyrics, playback.positionMs / 250L) {
        var idx = -1
        for (i in lyrics.indices) {
            val t = lyrics[i].timeSecs ?: continue
            if (t <= currentSecs + 0.15f) idx = i else break
        }
        idx
    }

    val lyricsListState = rememberLazyListState()
    LaunchedEffect(activeLyricIdx) {
        if (activeLyricIdx >= 0 && lyrics.isNotEmpty()) {
            lyricsListState.animateScrollToItem(activeLyricIdx)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark),
    ) {
        AmbientBackdrop(artworkUrl = track?.thumbnailUrl)

        if (!playback.videoUrl.isNullOrBlank()) {
            FocusBackgroundVideo(
                videoUrl = playback.videoUrl,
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
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Library", tint = TextPrimary, modifier = Modifier.size(30.dp))
                }
                Text("Now Playing", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextMuted)
                IconButton(onClick = onOpenQueue) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Queue", tint = TextPrimary)
                }
            }

            Spacer(Modifier.height(10.dp))

            VinylAlbumArt(
                artworkUrl = track?.thumbnailUrl,
                isPlaying = playback.isPlaying,
                sleeveSize = 204.dp,
                rotationSeconds = 9,
                cornerRadius = 16.dp,
            )

            Spacer(Modifier.height(18.dp))

            Text(
                track?.title ?: "Nothing playing",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                track?.artist ?: "Pick a track to start",
                fontSize = 14.sp,
                color = TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(12.dp))

            // BORDERLESS floating synced lyrics with smooth top & bottom fade mask (matches Windows .exe!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.16f to Color.Black,
                                0.84f to Color.Black,
                                1.0f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (lyrics.isEmpty()) {
                    Text("No synced lyrics available for this track.", color = TextMuted, fontSize = 13.sp)
                } else {
                    LazyColumn(
                        state = lyricsListState,
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.Start,
                        contentPadding = PaddingValues(top = 24.dp, bottom = 140.dp, start = 4.dp, end = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        itemsIndexed(lyrics) { idx, line ->
                            val isActive = idx == activeLyricIdx
                            val isNear = activeLyricIdx >= 0 && abs(idx - activeLyricIdx) == 1
                            val scale by animateFloatAsState(
                                targetValue = if (isActive) 1.04f else if (isNear) 0.96f else 0.92f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                                label = "lyricScale",
                            )
                            val alpha by animateFloatAsState(
                                targetValue = if (isActive) 1.0f else if (isNear) 0.56f else 0.32f,
                                animationSpec = tween(durationMillis = 280),
                                label = "lyricAlpha",
                            )
                            val textColor by animateColorAsState(
                                targetValue = if (isActive) Color.White else Color(0xDCE2E8F0),
                                animationSpec = tween(durationMillis = 260),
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
                                        line.timeSecs?.let { PlaybackEngine.seekTo((it * 1000f).toLong()) }
                                    }
                                    .padding(vertical = 3.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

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
                    onSeek = { PlaybackEngine.seekTo(it) },
                    modifier = Modifier.weight(1f),
                    height = 48.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(formatTimeMs(playback.durationMs), fontSize = 11.sp, color = TextMuted)
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { PlaybackEngine.toggleShuffle() }) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (playback.shuffle) AccentGreen else TextMuted,
                    )
                }
                IconButton(onClick = { PlaybackEngine.skipPrevious() }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = TextPrimary, modifier = Modifier.size(32.dp))
                }
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { PlaybackEngine.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (playback.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp, color = Color.Black)
                    } else {
                        Icon(
                            if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = Color.Black,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                IconButton(onClick = { PlaybackEngine.skipNext() }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = TextPrimary, modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = { PlaybackEngine.toggleRepeat() }) {
                    Icon(
                        Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (playback.repeat) AccentGreen else TextMuted,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            TextButton(onClick = onAddToPlaylist) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, tint = TextMuted)
                Spacer(Modifier.width(6.dp))
                Text("Add to Playlist", color = TextMuted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun TrackListRow(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onAddClick: (() -> Unit)?,
    onRemoveClick: (() -> Unit)? = null,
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
        if (onAddClick != null) {
            IconButton(onClick = onAddClick) {
                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Add to playlist", tint = TextMuted)
            }
        }
        if (onRemoveClick != null) {
            IconButton(onClick = onRemoveClick) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove", tint = TextMuted)
            }
        }
    }
}

@Composable
private fun PlaylistThumb(url: String?, size: androidx.compose.ui.unit.Dp) {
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

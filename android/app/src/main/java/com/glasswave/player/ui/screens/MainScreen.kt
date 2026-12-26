package com.glasswave.player.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.LibraryMusic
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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

private enum class MainTab { Home, Search, Library }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassWaveRootScreen(onMinimizeToBackground: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val playback by PlaybackEngine.state.collectAsState()
    val user by CloudSyncRepository.user.collectAsState()
    val playlists by CloudSyncRepository.playlists.collectAsState()
    val recents by CloudSyncRepository.recentTracks.collectAsState()
    val activePlaylistTracks by CloudSyncRepository.activePlaylistTracks.collectAsState()
    val authStatus by CloudSyncRepository.authStatus.collectAsState()

    var activeTab by remember { mutableStateOf(MainTab.Home) }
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

    BackHandler {
        when {
            showQueueSheet -> showQueueSheet = false
            playlistPickerTrack != null -> playlistPickerTrack = null
            showCreatePlaylistDialog -> showCreatePlaylistDialog = false
            focusMode -> focusMode = false
            selectedPlaylist != null -> {
                selectedPlaylist = null
                CloudSyncRepository.subscribePlaylistTracks(null)
            }
            activeTab != MainTab.Home -> activeTab = MainTab.Home
            else -> onMinimizeToBackground()
        }
    }

    fun runSearch(q: String = searchQuery, platform: String = searchPlatform) {
        if (q.isBlank()) return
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

        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                Column(modifier = Modifier.background(Color(0xE60B0E15)).navigationBarsPadding()) {
                    playback.currentTrack?.let { current ->
                        MiniPlayerBar(
                            track = current,
                            isPlaying = playback.isPlaying,
                            isLoading = playback.isLoading,
                            onTapBar = { focusMode = true },
                            onTogglePlay = { PlaybackEngine.togglePlayPause() },
                            onNext = { PlaybackEngine.skipNext() },
                        )
                    }
                    NavigationBar(
                        containerColor = Color.Transparent,
                        tonalElevation = 0.dp,
                    ) {
                        val navColors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentGreen,
                            selectedTextColor = TextPrimary,
                            indicatorColor = Color(0x241DB954),
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted,
                        )
                        NavigationBarItem(
                            selected = activeTab == MainTab.Home && selectedPlaylist == null,
                            onClick = {
                                selectedPlaylist = null
                                CloudSyncRepository.subscribePlaylistTracks(null)
                                activeTab = MainTab.Home
                            },
                            icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                            label = { Text("Home") },
                            colors = navColors,
                        )
                        NavigationBarItem(
                            selected = activeTab == MainTab.Search && selectedPlaylist == null,
                            onClick = {
                                selectedPlaylist = null
                                CloudSyncRepository.subscribePlaylistTracks(null)
                                activeTab = MainTab.Search
                            },
                            icon = { Icon(Icons.Rounded.Search, contentDescription = "Search") },
                            label = { Text("Search") },
                            colors = navColors,
                        )
                        NavigationBarItem(
                            selected = activeTab == MainTab.Library || selectedPlaylist != null,
                            onClick = {
                                selectedPlaylist = null
                                CloudSyncRepository.subscribePlaylistTracks(null)
                                activeTab = MainTab.Library
                            },
                            icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = "Library") },
                            label = { Text("Library") },
                            colors = navColors,
                        )
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(bottom = innerPadding.calculateBottomPadding()),
            ) {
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
                } else {
                    when (activeTab) {
                        MainTab.Home -> HomeTabScreen(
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
                            onGoSearch = { activeTab = MainTab.Search },
                        )

                        MainTab.Search -> SearchTabScreen(
                            query = searchQuery,
                            platform = searchPlatform,
                            isSearching = isSearching,
                            results = searchResults,
                            currentTrackId = playback.currentTrack?.sourceId,
                            onQueryChange = { searchQuery = it },
                            onPlatformChange = { p ->
                                searchPlatform = p
                                if (searchQuery.isNotBlank()) runSearch(searchQuery, p)
                            },
                            onSubmit = { runSearch() },
                            onPlayTrack = { idx -> PlaybackEngine.playQueue(context, searchResults, idx) },
                            onAddToPlaylist = { playlistPickerTrack = it },
                        )

                        MainTab.Library -> LibraryTabScreen(
                            user = user,
                            authStatus = authStatus,
                            playlists = playlists,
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
                            onCreatePlaylist = { showCreatePlaylistDialog = true },
                            onOpenPlaylist = { pl ->
                                selectedPlaylist = pl
                                CloudSyncRepository.subscribePlaylistTracks(pl.id)
                            },
                        )
                    }
                }
            }
        }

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
                        "Sign in with Google on Home or Library to sync playlists with Windows.",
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
private fun AmbientBackdrop(artworkUrl: String?) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (!artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(48.dp),
                alpha = 0.28f,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x990A0C12),
                            Color(0xD90A0C12),
                            Color(0xF5080A0F),
                        )
                    )
                )
        )
    }
}

@Composable
private fun HomeTabScreen(
    user: CloudUser?,
    authStatus: String?,
    recents: List<Track>,
    playlists: List<Playlist>,
    currentTrackId: String?,
    onSignIn: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onPlayTrack: (List<Track>, Int) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onGoSearch: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("GlassWave", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = TextPrimary)
                    Text(
                        if (user != null) "Cloud Sync Live · ${user.displayName}" else "Native Android Player",
                        fontSize = 13.sp,
                        color = if (user != null) AccentGreen else TextMuted,
                    )
                }
                if (user == null) {
                    Button(
                        onClick = onSignIn,
                        enabled = authStatus == null,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(authStatus ?: "Sign in", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }

        if (playlists.isNotEmpty()) {
            item {
                Text("Your Playlists", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(playlists, key = { it.id }) { pl ->
                        Column(
                            modifier = Modifier
                                .width(136.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(SurfaceCard)
                                .border(1.dp, BorderGlass, RoundedCornerShape(14.dp))
                                .clickable { onOpenPlaylist(pl) }
                                .padding(10.dp),
                        ) {
                            PlaylistThumb(pl.coverUrl, 116.dp)
                            Spacer(Modifier.height(8.dp))
                            Text(pl.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${pl.trackCount} tracks", fontSize = 12.sp, color = TextMuted)
                        }
                    }
                }
            }
        }

        if (recents.isNotEmpty()) {
            item {
                Text("Recently Played", fontSize = 18.sp, fontWeight = FontWeight.Bold)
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
                        .clip(RoundedCornerShape(18.dp))
                        .background(SurfaceCard)
                        .border(1.dp, BorderGlass, RoundedCornerShape(18.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("Ready to spin", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Search YouTube, Audius, or Bandcamp, or sign in with Google to pull your Windows playlists live.",
                        color = TextMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onGoSearch,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("Search Music", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchTabScreen(
    query: String,
    platform: String,
    isSearching: Boolean,
    results: List<Track>,
    currentTrackId: String?,
    onQueryChange: (String) -> Unit,
    onPlatformChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onPlayTrack: (Int) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search songs or paste YouTube URL...", color = TextMuted) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = TextMuted) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = TextMuted)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(999.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keyboard?.hide()
                onSubmit()
            }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color(0x18FFFFFF),
                unfocusedContainerColor = Color(0x12FFFFFF),
                focusedBorderColor = AccentGreen,
                unfocusedBorderColor = BorderGlass,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
            ),
        )

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("all" to "All", "youtube" to "YouTube", "audius" to "Audius", "bandcamp" to "Bandcamp")
                .forEach { (key, label) ->
                    val active = platform == key
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) Color.White else SurfaceCard)
                            .clickable { onPlatformChange(key) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            label,
                            color = if (active) Color.Black else TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                    }
                }
        }

        Spacer(Modifier.height(12.dp))

        if (isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AccentGreen)
            }
        } else if (results.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Search for any artist, track, or YouTube link", color = TextMuted, fontSize = 14.sp)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
}

@Composable
private fun LibraryTabScreen(
    user: CloudUser?,
    authStatus: String?,
    playlists: List<Playlist>,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onCreatePlaylist: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Your Library", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                if (user != null) {
                    IconButton(onClick = onCreatePlaylist) {
                        Icon(Icons.Rounded.Add, contentDescription = "New Playlist", tint = AccentGreen)
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(SurfaceCard)
                    .border(1.dp, BorderGlass, RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (user != null) {
                    if (user.photoUrl.isNotBlank()) {
                        AsyncImage(
                            model = user.photoUrl,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp).clip(CircleShape),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Box(
                            modifier = Modifier.size(44.dp).clip(CircleShape).background(AccentGreen),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(user.displayName.take(1).uppercase(), color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(user.displayName, fontWeight = FontWeight.Bold)
                        Text("Cloud Sync Live", fontSize = 12.sp, color = AccentGreen)
                    }
                    IconButton(onClick = onSignOut) {
                        Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "Sign out", tint = TextMuted)
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("GlassWave Cloud Sync", fontWeight = FontWeight.Bold)
                        Text("Sign in with Google to sync playlists with Windows.", fontSize = 12.sp, color = TextMuted)
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = onSignIn,
                        enabled = authStatus == null,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(authStatus ?: "Sign in", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        items(playlists, key = { it.id }) { pl ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceCard)
                    .clickable { onOpenPlaylist(pl) }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaylistThumb(pl.coverUrl, 54.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(pl.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${pl.trackCount} tracks", fontSize = 12.sp, color = TextMuted)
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
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (Int) -> Unit,
    onRemoveTrack: (Track) -> Unit,
    onDeletePlaylist: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = TextPrimary)
            }
            Text(
                playlist.name,
                fontSize = 20.sp,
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
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaylistThumb(playlist.coverUrl, 84.dp)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("${tracks.size} tracks", color = TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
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
private fun MiniPlayerBar(
    track: Track,
    isPlaying: Boolean,
    isLoading: Boolean,
    onTapBar: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceGlass)
            .border(1.dp, BorderGlass, RoundedCornerShape(16.dp))
            .clickable { onTapBar() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VinylAlbumArt(
            artworkUrl = track.thumbnailUrl,
            isPlaying = isPlaying,
            sleeveSize = 44.dp,
            rotationSeconds = 6,
            cornerRadius = 8.dp,
        )
        Spacer(Modifier.width(if (isPlaying) 22.dp else 12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(track.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = AccentGreen)
            Spacer(Modifier.width(10.dp))
        } else {
            IconButton(onClick = onTogglePlay) {
                Icon(
                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Play/Pause",
                    tint = TextPrimary,
                )
            }
        }
        IconButton(onClick = onNext) {
            Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = TextPrimary)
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
            lyricsListState.animateScrollToItem((activeLyricIdx - 1).coerceAtLeast(0))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark),
    ) {
        AmbientBackdrop(artworkUrl = track?.thumbnailUrl)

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
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = TextPrimary, modifier = Modifier.size(30.dp))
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
                sleeveSize = 208.dp,
                rotationSeconds = 9,
                cornerRadius = 16.dp,
            )

            Spacer(Modifier.height(18.dp))

            Text(
                track?.title ?: "Nothing playing",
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

            Spacer(Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x18FFFFFF))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (lyrics.isEmpty()) {
                    Text("No synced lyrics available for this track.", color = TextMuted, fontSize = 13.sp)
                } else {
                    LazyColumn(
                        state = lyricsListState,
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(vertical = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        itemsIndexed(lyrics) { idx, line ->
                            val isActive = idx == activeLyricIdx
                            Text(
                                text = line.text,
                                color = if (isActive) Color.White else Color(0x77FFFFFF),
                                fontSize = if (isActive) 19.sp else 15.sp,
                                fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = line.timeSecs != null) {
                                        line.timeSecs?.let { PlaybackEngine.seekTo((it * 1000f).toLong()) }
                                    }
                                    .padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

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

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onAddToPlaylist) {
                    Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null, tint = TextMuted)
                    Spacer(Modifier.width(6.dp))
                    Text("Add to Playlist", color = TextMuted, fontSize = 13.sp)
                }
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

package com.music.bitchord.minimal

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil3.compose.AsyncImage
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                MinimalApp()
            }
        }
    }
}

@Composable
private fun rememberController(): MediaController? {
    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }

    DisposableEffect(context) {
        val token = SessionToken(
            context,
            ComponentName(context, MinimalPlaybackService::class.java),
        )
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            { controller = runCatching { future.get() }.getOrNull() },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            MediaController.releaseFuture(future)
            controller = null
        }
    }
    return controller
}

@Composable
private fun MinimalApp() {
    val context = LocalContext.current
    val controller = rememberController()
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { 2 })
    val currentPage = pagerState.currentPage

    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var localFolder by remember { mutableStateOf(MinimalSettings.localMusicTree(context)) }
    var downloadFolder by remember { mutableStateOf(MinimalSettings.downloadTree(context)) }
    var localSongs by remember { mutableStateOf<List<LocalSong>>(emptyList()) }
    var localLoading by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var localQuery by rememberSaveable { mutableStateOf("") }
    var localRescan by remember { mutableStateOf(0) }
    var pendingDownload by remember { mutableStateOf<Triple<String, String, String>?>(null) }

    var isPlaying by remember { mutableStateOf(false) }
    var current by remember { mutableStateOf<MediaItem?>(null) }
    var queue by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var queueIndex by remember { mutableStateOf(0) }
    val progress = remember { PlaybackProgress() }
    var playerError by remember { mutableStateOf<String?>(null) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val localFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            MinimalSettings.setLocalMusicTree(context, uri)
            localRescan = 0
            localFolder = uri
        }
    }

    val downloadFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            MinimalSettings.setDownloadTree(context, uri)
            downloadFolder = uri
        }
    }

    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = pendingDownload
        pendingDownload = null
        if (granted && pending != null) {
            MinimalDownloadService.start(
                context,
                pending.first,
                pending.second,
                pending.third,
                downloadFolder,
            )
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Never auto-scan on launch or tab switch. Show the last cached scan for
    // the selected folder instantly; only the Rescan button rescans the tree.
    LaunchedEffect(localFolder, localRescan) {
        val folder = localFolder
        if (folder == null) {
            localSongs = emptyList()
            localError = null
            localLoading = false
            return@LaunchedEffect
        }
        if (localRescan == 0) {
            localError = null
            localLoading = false
            localSongs = withContext(Dispatchers.IO) {
                LocalMusicRepository.loadCached(context, folder)
            }
            return@LaunchedEffect
        }
        localLoading = true
        localError = null
        try {
            val songs = withContext(Dispatchers.IO) {
                LocalMusicRepository.scanTree(context, folder).also {
                    LocalMusicRepository.saveCached(context, folder, it)
                }
            }
            localSongs = songs
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            localError = e.message ?: "Could not scan local music folder"
        } finally {
            localLoading = false
        }
    }

    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose { }
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                current = mediaItem
                queueIndex = c.currentMediaItemIndex.coerceAtLeast(0)
                playerError = null
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                queue = snapshotQueue(c)
                queueIndex = c.currentMediaItemIndex.coerceAtLeast(0)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) playerError = null
            }

            override fun onPlayerError(e: PlaybackException) {
                playerError = e.message ?: "Playback failed"
            }
        }
        c.addListener(listener)
        current = c.currentMediaItem
        isPlaying = c.isPlaying
        queue = snapshotQueue(c)
        queueIndex = c.currentMediaItemIndex.coerceAtLeast(0)
        onDispose { c.removeListener(listener) }
    }

    // Only the small player and player controls read this holder, so the
    // search list and queue are not recomposed on every position tick.
    LaunchedEffect(controller, isPlaying) {
        while (true) {
            val c = controller
            if (c != null) {
                progress.positionMs = c.currentPosition.coerceAtLeast(0L)
                progress.durationMs = c.duration.takeIf { it > 0L } ?: 0L
            }
            delay(if (isPlaying) 500L else 1000L)
        }
    }

    fun search() {
        val q = query.trim()
        if (q.isEmpty() || loading) return
        scope.launch {
            loading = true
            error = null
            val result = withContext(Dispatchers.IO) {
                Innertube.ensureVisitorData()
                YtMusicRepository.search(q, SearchFilter.SONGS)
            }
            result.onSuccess { rows ->
                results = rows.mapNotNull { row ->
                    when (row) {
                        is SearchResult.Track -> row.song
                        is SearchResult.TopTrack -> row.song
                        is SearchResult.Browse -> null
                    }
                }.distinctBy { it.videoId }
                if (results.isEmpty()) error = "No songs found"
            }.onFailure {
                if (it is CancellationException) throw it
                error = it.message ?: "Search failed"
            }
            loading = false
        }
    }

    fun startDownload(videoId: String, title: String, artist: String) {
        if (Build.VERSION.SDK_INT < 29 &&
            downloadFolder == null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = Triple(videoId, title, artist)
            writePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            MinimalDownloadService.start(context, videoId, title, artist, downloadFolder)
        }
    }

    fun play(list: List<MediaItem>, index: Int) {
        val c = controller ?: return
        queue = list
        queueIndex = index
        c.setMediaItems(list, index, 0L)
        c.prepare()
        c.play()
    }

    val currentYoutubeId = current
        ?.takeIf { it.localConfiguration?.uri?.scheme == "bitchord" }
        ?.mediaId

    if (showSettings) {
        SettingsScreen(
            localFolder = localFolder,
            downloadFolder = downloadFolder,
            onChooseLocal = { localFolderLauncher.launch(localFolder) },
            onClearLocal = {
                localFolder?.let { uri ->
                    runCatching {
                        context.contentResolver.releasePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                }
                MinimalSettings.setLocalMusicTree(context, null)
                localRescan = 0
                localFolder = null
            },
            onChooseDownload = { downloadFolderLauncher.launch(downloadFolder) },
            onClearDownload = {
                downloadFolder?.let { uri ->
                    runCatching {
                        context.contentResolver.releasePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }
                }
                MinimalSettings.setDownloadTree(context, null)
                downloadFolder = null
            },
            onBack = { showSettings = false },
        )
        return
    }

    if (showNowPlaying) {
        BackHandler { showNowPlaying = false }
        NowPlayingScreen(
            item = current,
            isPlaying = isPlaying,
            progress = progress,
            queue = queue,
            queueIndex = queueIndex,
            error = playerError ?: error,
            downloadVideoId = currentYoutubeId,
            onBack = { showNowPlaying = false },
            onPrevious = { controller?.seekToPreviousMediaItem() },
            onToggle = {
                val c = controller
                if (c != null) {
                    if (c.isPlaying) c.pause() else c.play()
                }
            },
            onNext = { controller?.seekToNextMediaItem() },
            onSeek = { controller?.seekTo(it) },
            onSelectQueue = { index ->
                val c = controller
                if (c != null) {
                    c.seekTo(index, 0L)
                    c.play()
                }
            },
            onDownload = currentYoutubeId?.let { id ->
                {
                    val metadata = current?.mediaMetadata
                    startDownload(
                        id,
                        metadata?.title?.toString().orEmpty(),
                        metadata?.artist?.toString().orEmpty(),
                    )
                }
            },
        )
        return
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 4.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TabRow(
                    selectedTabIndex = currentPage,
                    modifier = Modifier.weight(1f),
                ) {
                    Tab(
                        selected = currentPage == 0,
                        onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                        text = { Text("YouTube") },
                    )
                    Tab(
                        selected = currentPage == 1,
                        onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                        text = { Text("Local") },
                    )
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Settings")
                }
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f),
            ) { page ->
                if (page == 0) {
                    YouTubePage(
                        query = query,
                        onQueryChange = { query = it },
                        results = results,
                        loading = loading,
                        error = error,
                        onSearch = { search() },
                        onPlay = { list, index -> play(list.map { it.toMediaItem() }, index) },
                        onDownload = { song ->
                            startDownload(song.videoId, song.title, song.artist)
                        },
                    )
                } else {
                    LocalPage(
                        localFolder = localFolder,
                        localSongs = localSongs,
                        localLoading = localLoading,
                        localError = localError,
                        localQuery = localQuery,
                        onLocalQueryChange = { localQuery = it },
                        onRescan = { if (!localLoading) localRescan++ },
                        onOpenSettings = { showSettings = true },
                        onPlay = { list, index -> play(list.map { it.toMediaItem() }, index) },
                    )
                }
            }

            current?.let { item ->
                MiniPlayer(
                    item = item,
                    isPlaying = isPlaying,
                    progress = progress,
                    downloadVideoId = currentYoutubeId,
                    onOpen = { showNowPlaying = true },
                    onToggle = {
                        val c = controller
                        if (c != null) {
                            if (c.isPlaying) c.pause() else c.play()
                        }
                    },
                    onNext = { controller?.seekToNextMediaItem() },
                    onDownload = currentYoutubeId?.let { id ->
                        {
                            val metadata = item.mediaMetadata
                            startDownload(
                                id,
                                metadata.title?.toString().orEmpty(),
                                metadata.artist?.toString().orEmpty(),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun YouTubePage(
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<Song>,
    loading: Boolean,
    error: String?,
    onSearch: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    onDownload: (Song) -> Unit,
) {
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    fun closeSearch() {
        focusManager.clearFocus()
        searchOpen = false
    }

    BackHandler(enabled = searchOpen) { closeSearch() }
    LaunchedEffect(searchOpen) {
        if (searchOpen) focusRequester.requestFocus()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (searchOpen) {
                SearchBarRow(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = "Search YouTube Music",
                    focusRequester = focusRequester,
                    onSearch = onSearch,
                    onClose = { closeSearch() },
                )
            }

            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            error?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                itemsIndexed(results, key = { _, song -> song.videoId }) { index, song ->
                    TrackRow(
                        title = song.title,
                        artist = song.artist,
                        artwork = song.thumbnailUrl,
                        durationText = song.durationText,
                        onClick = { onPlay(results, index) },
                        trailing = {
                            DownloadButtonFor(
                                videoId = song.videoId,
                                onClick = { onDownload(song) },
                            )
                        },
                    )
                }
            }
        }

        if (!searchOpen) {
            FloatingCircleButton(
                icon = Icons.Rounded.Search,
                contentDescription = "Search",
                onClick = { searchOpen = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 32.dp),
            )
        }
    }
}

@Composable
private fun LocalPage(
    localFolder: Uri?,
    localSongs: List<LocalSong>,
    localLoading: Boolean,
    localError: String?,
    localQuery: String,
    onLocalQueryChange: (String) -> Unit,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
    onPlay: (List<LocalSong>, Int) -> Unit,
) {
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    fun closeSearch() {
        focusManager.clearFocus()
        searchOpen = false
    }

    BackHandler(enabled = searchOpen) { closeSearch() }
    LaunchedEffect(searchOpen) {
        if (searchOpen) focusRequester.requestFocus()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (localFolder == null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No local music folder selected")
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Choose a folder in Settings to scan only that folder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onOpenSettings) {
                        Text("Open Settings")
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                if (searchOpen) {
                    SearchBarRow(
                        value = localQuery,
                        onValueChange = onLocalQueryChange,
                        placeholder = "Filter local music",
                        focusRequester = focusRequester,
                        onClose = { closeSearch() },
                    )
                }

                if (localLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                localError?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                val filtered = if (localQuery.isBlank()) {
                    localSongs
                } else {
                    localSongs.filter {
                        it.title.contains(localQuery, ignoreCase = true) ||
                            it.artist.contains(localQuery, ignoreCase = true)
                    }
                }

                if (filtered.isEmpty() && !localLoading && localError == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "No local music found. Tap Rescan to scan this folder.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(bottom = 136.dp),
                    ) {
                        itemsIndexed(filtered, key = { _, song -> song.key }) { index, song ->
                            TrackRow(
                                title = song.title,
                                artist = song.artist,
                                artwork = song.artworkUri,
                                durationText = if (song.durationMs > 0L) formatTime(song.durationMs) else null,
                                onClick = { onPlay(filtered, index) },
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 32.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FloatingCircleButton(
                    icon = Icons.Rounded.Refresh,
                    contentDescription = "Rescan local music",
                    onClick = onRescan,
                )
                if (!searchOpen) {
                    FloatingCircleButton(
                        icon = Icons.Rounded.Search,
                        contentDescription = "Search local music",
                        onClick = { searchOpen = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchBarRow(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    focusRequester: FocusRequester,
    onClose: () -> Unit,
    onSearch: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .weight(1f)
                .height(40.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(focusRequester)
                    .padding(horizontal = 14.dp),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
        if (onSearch != null) {
            IconButton(
                onClick = onSearch,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = "Search",
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        IconButton(
            onClick = onClose,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "Close search",
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun FloatingCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        tonalElevation = 6.dp,
        modifier = modifier.size(64.dp),
    ) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

@Composable
private fun TrackRow(
    title: String,
    artist: String,
    artwork: Any?,
    durationText: String?,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = artwork,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = artist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        durationText?.let {
            Text(text = it, style = MaterialTheme.typography.labelSmall)
        }
        trailing()
    }
}

@Composable
private fun DownloadButton(
    state: MinimalDownloads.State?,
    onClick: () -> Unit,
) {
    when (state) {
        is MinimalDownloads.State.Downloading -> {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                )
            }
        }
        is MinimalDownloads.State.Done -> {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = "Downloaded",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        is MinimalDownloads.State.Failed -> {
            IconButton(onClick = onClick) {
                Icon(
                    Icons.Rounded.Error,
                    contentDescription = "Retry download",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
        null -> {
            IconButton(onClick = onClick) {
                Icon(Icons.Rounded.Download, contentDescription = "Download")
            }
        }
    }
}

@Composable
private fun DownloadButtonFor(
    videoId: String,
    onClick: () -> Unit,
) {
    val downloads by MinimalDownloads.states.collectAsState()
    DownloadButton(state = downloads[videoId], onClick = onClick)
}

@Composable
private fun MiniPlayer(
    item: MediaItem,
    isPlaying: Boolean,
    progress: PlaybackProgress,
    downloadVideoId: String?,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onDownload: (() -> Unit)?,
) {
    Surface(
        tonalElevation = 3.dp,
        modifier = Modifier.pointerInput(Unit) {
            var total = 0f
            detectVerticalDragGestures(
                onDragStart = { total = 0f },
                onVerticalDrag = { _, dragAmount -> total += dragAmount },
                onDragEnd = { if (total < -80f) onOpen() },
            )
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = item.mediaMetadata.artworkUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = item.displayTitle(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = item.displayArtist(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MiniProgressText(progress)
            }
            if (downloadVideoId != null && onDownload != null) {
                DownloadButtonFor(videoId = downloadVideoId, onClick = onDownload)
            }
            IconButton(onClick = onToggle) {
                Icon(
                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next")
            }
        }
    }
}

@Composable
private fun MiniProgressText(progress: PlaybackProgress) {
    Text(
        text = "${formatTime(progress.positionMs)} / ${formatTime(progress.durationMs)}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NowPlayingScreen(
    item: MediaItem?,
    isPlaying: Boolean,
    progress: PlaybackProgress,
    queue: List<MediaItem>,
    queueIndex: Int,
    error: String?,
    downloadVideoId: String?,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSelectQueue: (Int) -> Unit,
    onDownload: (() -> Unit)?,
) {
    val nextTitle = queue.getOrNull(queueIndex + 1)?.displayTitle()

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var total = 0f
                        detectVerticalDragGestures(
                            onDragStart = { total = 0f },
                            onVerticalDrag = { _, dragAmount -> total += dragAmount },
                            onDragEnd = { if (total > 80f) onBack() },
                        )
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        "Now Playing",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(12.dp))

                AsyncImage(
                    model = item?.mediaMetadata?.artworkUri,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(200.dp)
                        .clip(RoundedCornerShape(16.dp)),
                )

                Spacer(Modifier.height(12.dp))

                Text(
                    text = item?.displayTitle().orEmpty(),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = item?.displayArtist().orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (nextTitle != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Next: $nextTitle",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            PlayerControls(
                itemKey = item?.mediaId,
                progress = progress,
                isPlaying = isPlaying,
                downloadVideoId = downloadVideoId,
                onDownload = onDownload,
                onPrevious = onPrevious,
                onToggle = onToggle,
                onNext = onNext,
                onSeek = onSeek,
            )

            error?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (queue.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Up next",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${queueIndex + 1} / ${queue.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    itemsIndexed(queue, key = { index, queued -> "${queued.mediaId}:$index" }) { index, queued ->
                        TrackRow(
                            title = queued.displayTitle(),
                            artist = queued.displayArtist(),
                            artwork = queued.mediaMetadata.artworkUri,
                            durationText = null,
                            onClick = { onSelectQueue(index) },
                            trailing = {
                                if (index == queueIndex) {
                                    Icon(
                                        Icons.Rounded.PlayArrow,
                                        contentDescription = "Now playing",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerControls(
    itemKey: String?,
    progress: PlaybackProgress,
    isPlaying: Boolean,
    downloadVideoId: String?,
    onDownload: (() -> Unit)?,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SeekSection(
            itemKey = itemKey,
            progress = progress,
            onSeek = onSeek,
        )

        Spacer(Modifier.height(8.dp))

        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                IconButton(onClick = onPrevious) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous")
                }
                IconButton(onClick = onToggle) {
                    Icon(
                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(40.dp),
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next")
                }
            }
            if (downloadVideoId != null && onDownload != null) {
                Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                    DownloadButtonFor(videoId = downloadVideoId, onClick = onDownload)
                }
            }
        }
    }
}

@Composable
private fun SeekSection(
    itemKey: String?,
    progress: PlaybackProgress,
    onSeek: (Long) -> Unit,
) {
    var dragValue by remember(itemKey) { mutableStateOf<Float?>(null) }
    val positionMs = progress.positionMs
    val durationMs = progress.durationMs
    val max = durationMs.coerceAtLeast(1L).toFloat()
    val shown = dragValue ?: positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L)).toFloat()

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(formatTime(shown.toLong()), style = MaterialTheme.typography.labelSmall)
            Text(formatTime(durationMs), style = MaterialTheme.typography.labelSmall)
        }
        Slider(
            value = shown.coerceIn(0f, max),
            onValueChange = { dragValue = it },
            valueRange = 0f..max,
            onValueChangeFinished = {
                dragValue?.let { onSeek(it.toLong()) }
                dragValue = null
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SettingsScreen(
    localFolder: Uri?,
    downloadFolder: Uri?,
    onChooseLocal: () -> Unit,
    onClearLocal: () -> Unit,
    onChooseDownload: () -> Unit,
    onClearDownload: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    BackHandler(onBack = onBack)
    val localLabel = remember(localFolder) { folderLabel(context, localFolder) }
    val downloadLabel = remember(downloadFolder) { folderLabel(context, downloadFolder) }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                }
                Text("Settings", style = MaterialTheme.typography.titleLarge)
            }

            Spacer(Modifier.height(20.dp))

            FolderSetting(
                title = "Local music folder",
                description = "Only this folder is scanned for local music.",
                label = localLabel,
                onChoose = onChooseLocal,
                onClear = if (localFolder != null) onClearLocal else null,
            )

            Spacer(Modifier.height(24.dp))

            FolderSetting(
                title = "Download folder",
                description = "Downloaded tracks are saved here. If not selected, Music/BitChord is used.",
                label = downloadLabel,
                onChoose = onChooseDownload,
                onClear = if (downloadFolder != null) onClearDownload else null,
            )
        }
    }
}

@Composable
private fun FolderSetting(
    title: String,
    description: String,
    label: String,
    onChoose: () -> Unit,
    onClear: (() -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Surface(
            tonalElevation = 2.dp,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onChoose) {
                    Text("Choose")
                }
            }
        }
        if (onClear != null) {
            TextButton(onClick = onClear) {
                Text("Clear")
            }
        }
    }
}

private fun folderLabel(context: Context, uri: Uri?): String {
    if (uri == null) return "Not selected"
    val name = runCatching { DocumentFile.fromTreeUri(context, uri)?.name }.getOrNull()
    return name?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "Selected folder"
}

private class PlaybackProgress {
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
}

private fun snapshotQueue(controller: MediaController): List<MediaItem> =
    (0 until controller.mediaItemCount).mapNotNull { controller.getMediaItemAt(it) }

private fun MediaItem.displayTitle(): String =
    mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() } ?: mediaId

private fun MediaItem.displayArtist(): String =
    mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }.orEmpty()

private fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(videoId)
    .setUri(Uri.parse("bitchord://watch?v=$videoId"))
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setArtworkUri(thumbnailUrl?.let { Uri.parse(it) })
            .build(),
    )
    .build()

private fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
